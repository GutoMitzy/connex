import hashlib
import hmac
import math
import socket
import struct
import unittest
import zlib

from receiver import dsu
from receiver.protocol import Frame, HELLO, MOTION, decode
from receiver.server import Bridge


class MotionTest(unittest.TestCase):
    def test_session_to_local_emulator(self):
        key, client = bytes(range(16)), bytes(range(8))
        peer = ("127.0.0.1", 54321)
        bridge = Bridge(key, lambda _: None, lambda _: None)
        grant = decode(bridge.receive(Frame(HELLO, client).encode(key), peer, 1), key)
        out = dsu.MotionServer(port=0)
        self.addCleanup(out.sock.close)
        bridge.motion_server = out
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as emulator:
            emulator.settimeout(1)
            req = bytearray(dsu.packet(dsu.DATA, bytes(8), 42))
            req[:4] = b"DSUC"
            req[8:12] = bytes(4)
            struct.pack_into("<I", req, 8, zlib.crc32(req))
            emulator.sendto(req, out.sock.getsockname())
            out.request(1)
            body = MOTION.pack(b"CNX1", 5, client, grant.session, 1234, 0, 0, 9.80665, math.pi, 0, 0)
            frame = body + hmac.digest(key, body, hashlib.sha256)[:16]
            bridge.receive(frame, ("127.0.0.1", 11), 1.01)
            bridge.receive(frame[:-1] + bytes([frame[-1] ^ 1]), peer, 1.02)
            self.assertEqual(out.counter, 0)
            bridge.receive(frame, peer, 1.03)
            data, _ = emulator.recvfrom(512)
            self.assertEqual((len(data), data[:4]), (100, b"DSUS"))
            self.assertEqual(struct.unpack_from("<I", data, 8)[0], zlib.crc32(data[:8]+bytes(4)+data[12:]))
            stamp, ax, ay, az, pitch, yaw, roll = struct.unpack_from("<Q6f", data, 68)
            self.assertEqual(stamp, 1234)
            self.assertAlmostEqual(ay, 1)
            self.assertAlmostEqual(pitch, 180, places=4)
            bridge.receive(frame, peer, 1.04)
            bridge.receive(frame, peer, 2)
            self.assertEqual(out.counter, 1)
