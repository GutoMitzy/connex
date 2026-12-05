import socket
import threading
import unittest
from unittest.mock import Mock
from receiver.gamepad import Xbox
from receiver.protocol import *
from receiver.server import Bridge, serve

KEY = bytes(range(16))
CLIENT = b"android!"
PEER = ("127.0.0.1", 10001)
PRESSED = (0x1011, -32768, 32767, -123, 456, 255, 0)


class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.states = []
        self.bridge = Bridge(KEY, self.states.append, lambda _: None)
        self.hello = Frame(HELLO, CLIENT).encode(KEY)
        self.grant = decode(self.bridge.receive(self.hello, PEER, 0), KEY)

    def packet(self, seq, state=PRESSED):
        return Frame(INPUT, CLIENT, self.grant.session, seq, state).encode(KEY)

    def test_disconnect_rotates_before_next_hello(self):
        replacement = bytes(reversed(KEY))
        self.bridge.next_pairing_key = lambda: replacement
        goodbye = Frame(DISCONNECT, CLIENT, self.grant.session, 1).encode(KEY)
        self.bridge.receive(goodbye, PEER, .01)
        self.assertIsNone(self.bridge.receive(self.hello, PEER, .02))
        hello = Frame(HELLO, CLIENT).encode(replacement)
        self.assertEqual(decode(self.bridge.receive(hello, PEER, .03), replacement).kind, GRANT)

    def test_rotate_only_after_session_expires(self):
        new_key = bytes(reversed(KEY))
        self.bridge.next_pairing_key = Mock(return_value=new_key)
        self.bridge.receive(self.packet(1), PEER, .1)
        self.bridge.expire(.5)
        self.bridge.next_pairing_key.assert_not_called()
        self.assertIsNotNone(self.bridge.receive(self.packet(2), PEER, .6))
        self.assertIsNone(self.bridge.receive(self.hello, PEER, 2.7))
        hello = Frame(HELLO, CLIENT).encode(new_key)
        self.assertEqual(decode(self.bridge.receive(hello, PEER, 2.8), new_key).kind, GRANT)
        self.bridge.next_pairing_key.assert_called_once_with()

    def test_authentication_and_malformed(self):
        raw = self.packet(1)
        for data in (raw[:-1], raw+b"!", bytes(len(raw)), raw[:-1]+bytes([raw[-1]^1]),
                     Frame(INPUT, CLIENT, self.grant.session, 1, PRESSED).encode(bytes(16))):
            self.assertIsNone(self.bridge.receive(data, PEER, .1))
        self.assertEqual(self.states, [])

    def test_wrong_session_peer_and_out_of_order(self):
        self.assertIsNone(self.bridge.receive(self.packet(2), ("127.0.0.1", 3), .02))
        wrong = Frame(INPUT, CLIENT, ZERO, 1, PRESSED).encode(KEY)
        self.assertIsNone(self.bridge.receive(wrong, PEER, .03))
        reply = self.bridge.receive(self.packet(2), PEER, .04)
        self.assertEqual(decode(reply, KEY), Frame(ACK, CLIENT, self.grant.session, 2))
        for seq in (2, 1):
            self.assertIsNone(self.bridge.receive(self.packet(seq, NEUTRAL), PEER, .05))
        self.assertEqual(self.states, [PRESSED])
        self.assertEqual(self.bridge.missing, 1)

    def test_full_snapshot_repairs_lost_release(self):
        self.bridge.receive(self.packet(1), PEER, .01)
        self.bridge.receive(self.packet(3, NEUTRAL), PEER, .09)
        self.assertEqual(self.states, [PRESSED, NEUTRAL])

    def test_short_gap_preserves_session_and_duplicate_does_not_press_again(self):
        self.bridge.receive(self.packet(1), PEER, .01)
        self.bridge.expire(.30)
        self.assertIsNotNone(self.bridge.receive(self.packet(1), PEER, .31))
        self.assertEqual(self.states, [PRESSED, NEUTRAL])
        self.assertIsNotNone(self.bridge.receive(self.packet(2), PEER, .32))
        self.assertEqual(self.states, [PRESSED, NEUTRAL, PRESSED])
        self.bridge.expire(2.33)
        self.assertIsNone(self.bridge.owner)

    def test_timeout_reconnect_and_old_frame(self):
        self.bridge.receive(self.packet(1), PEER, .01)
        self.assertIsNone(self.bridge.receive(self.hello, ("127.0.0.1", 3), .12))
        self.bridge.expire(.27)
        self.assertEqual(self.states, [PRESSED, NEUTRAL])
        new = decode(self.bridge.receive(self.hello, PEER, .28), KEY)
        self.assertNotEqual(new.session, self.grant.session)
        self.assertIsNone(self.bridge.receive(self.packet(2), PEER, .29))
        self.assertIsNotNone(self.bridge.receive(Frame(INPUT, CLIENT, new.session, 1, PRESSED).encode(KEY), PEER, .3))

    def test_duplicate_hello_keeps_session_and_sequence(self):
        self.bridge.receive(self.packet(1), PEER, .01)
        self.assertEqual(decode(self.bridge.receive(self.hello, PEER, .1), KEY), self.grant)
        self.assertEqual(decode(self.bridge.receive(self.packet(1), PEER, .12), KEY).kind, ACK)

    def test_timeout_on_junk_traffic(self):
        self.bridge.receive(self.packet(1), PEER, .01)
        self.bridge.receive(b"truncated", PEER, .3)
        self.assertEqual(self.states, [PRESSED, NEUTRAL])

    def test_retry_after_lost_ack_applies_each_edge_once(self):
        for seq in range(1, 101):
            value = PRESSED if seq % 2 else NEUTRAL
            packet = self.packet(seq, value)
            now = seq * .005
            self.bridge.receive(packet, PEER, now)
            reply = self.bridge.receive(packet, PEER, now + .001)
            self.assertIsNotNone(reply)
            self.assertEqual(decode(reply, KEY).sequence, seq)
        self.assertEqual(self.states, [PRESSED, NEUTRAL] * 50)

    def test_device_reports(self):
        dev = Mock()
        Xbox(dev)(PRESSED)
        dev.reset.assert_called_once_with()
        dev.press_button.assert_called_once_with(button=PRESSED[0])
        dev.left_joystick.assert_called_once_with(x_value=-32768, y_value=32767)
        dev.right_joystick.assert_called_once_with(x_value=-123, y_value=456)
        dev.left_trigger.assert_called_once_with(value=255)
        dev.right_trigger.assert_called_once_with(value=0)
        dev.update.assert_called_once_with()

    def test_real_udp_loopback(self):
        states = []
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as server, socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as client:
            server.bind(("127.0.0.1", 0))
            client.connect(server.getsockname())
            client.settimeout(2)
            stop = threading.Event()
            thread = threading.Thread(target=serve, args=(server, Bridge(KEY, states.append, lambda _: None), stop))
            thread.start()
            try:
                client.send(self.hello)
                grant = decode(client.recv(128), KEY)
                for i, state in enumerate((PRESSED, NEUTRAL, PRESSED), 1):
                    client.send(Frame(INPUT, CLIENT, grant.session, i, state).encode(KEY))
                    self.assertEqual(decode(client.recv(128), KEY).sequence, i)
            finally:
                stop.set()
                thread.join(2)
            self.assertFalse(thread.is_alive())
            self.assertEqual(states, [PRESSED, NEUTRAL, PRESSED, NEUTRAL])


class DiagnosticsTests(unittest.TestCase):
    def test_counters_and_pairing_log(self):
        logs = []
        bridge = Bridge(KEY, lambda _: None, logs.append)
        self.assertIsNone(bridge.receive(b"lixo", PEER, 0))
        wrong = Frame(HELLO, CLIENT).encode(bytes(16))
        self.assertIsNone(bridge.receive(wrong, PEER, .01))
        self.assertEqual((bridge.datagrams, bridge.rejected), (2, 2))
        self.assertIsNotNone(bridge.receive(Frame(HELLO, CLIENT).encode(KEY), PEER, .02))
        self.assertEqual((bridge.datagrams, bridge.rejected), (3, 2))
        self.assertTrue(any("127.0.0.1" in line for line in logs))

    def test_serve_replies_from_the_socket_that_received(self):
        states, stop = [], threading.Event()
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as a, socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as b:
            a.bind(("127.0.0.1", 0))
            b.bind(("127.0.0.1", 0))
            worker = threading.Thread(target=serve, args=([a, b], Bridge(KEY, states.append, lambda _: None), stop))
            worker.start()
            try:
                with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as client:
                    client.settimeout(1)
                    for target in (a, b):
                        client.sendto(Frame(HELLO, CLIENT).encode(KEY), target.getsockname())
                        data, origin = client.recvfrom(256)
                        self.assertEqual(origin, target.getsockname())
                        self.assertEqual(decode(data, KEY).kind, GRANT)
            finally:
                stop.set()
                worker.join(2)