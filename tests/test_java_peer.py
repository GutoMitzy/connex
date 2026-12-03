import os
import shutil
import socket
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path
from receiver.protocol import NEUTRAL, INPUT, HELLO, decode
from receiver.server import Bridge, serve
from receiver.settings import network_choices

ROOT = Path(__file__).resolve().parents[1]
JAVA = ROOT / "android/app/src/main/java/dev/connex/pad"


class LossyBridge(Bridge):
    def receive(self, data, peer, now):
        frame = decode(data, self.key)
        if frame and frame.kind == HELLO and not getattr(self, "lost_hello", False):
            self.lost_hello = True
            return None
        if frame and frame.kind == INPUT and frame.sequence == 3 and not getattr(self, "lost", False):
            self.lost = True
            return None
        reply = super().receive(data, peer, now)
        if frame and frame.kind == INPUT and frame.sequence == 7 and not getattr(self, "lost_ack", False):
            self.lost_ack = True
            return None
        return reply


class AndroidInterop(unittest.TestCase):
    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "JDK não encontrado")
    def test_android_client_with_python_receiver(self):
        self.exercise_peer("127.0.0.1")

    @unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "JDK não encontrado")
    def test_selected_lan_interface(self):
        lan = next((ip for ip in network_choices().values() if ip != "127.0.0.1"), None)
        if lan is None:
            self.skipTest("Nenhuma interface LAN ativa")
        self.exercise_peer(lan)

    def exercise_peer(self, host):
        states = []
        with tempfile.TemporaryDirectory() as build, socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
            sources = [JAVA / (name + ".java") for name in ("Wire", "Link", "Mapping")]
            subprocess.run(["javac", "-encoding", "UTF-8", "-d", build, *sources, ROOT / "tests/AndroidPeer.java"], check=True, timeout=45)
            sock.bind((host, 0))
            stop = threading.Event()
            bridge = LossyBridge(bytes(range(16)), states.append, lambda _: None)
            worker = threading.Thread(target=serve, args=(sock, bridge, stop))
            worker.start()
            try:
                subprocess.run(["java","-cp",build,"dev.connex.pad.AndroidPeer",str(sock.getsockname()[1]), host], check=True, timeout=10)
            finally:
                stop.set()
                worker.join(2)
            self.assertEqual(bridge.motion_time, 1234567)
            self.assertEqual(states, [(0x1011,-32768,32767,-123,456,255,0), NEUTRAL] * 50)