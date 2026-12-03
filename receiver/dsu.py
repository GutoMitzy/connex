"""Local Cemuhook motion output, one controller in slot zero."""
import math
import secrets
import socket
import struct
import zlib

VERSION, INFO, DATA = range(0x100000, 0x100003)
MAC = bytes.fromhex("02434e580001")


def packet(kind, payload, server):
    buf = bytearray(struct.pack("<4sHHIII", b"DSUS", 1001, len(payload) + 4, 0, server, kind) + payload)
    struct.pack_into("<I", buf, 8, zlib.crc32(buf))
    return buf


class MotionServer:
    def __init__(self, port=26760):
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            self.sock.bind(("127.0.0.1", port))
        except OSError:
            self.sock.close()
            raise
        self.server = secrets.randbits(32)
        self.clients = {}
        self.counter = 0
        self.last_sample = float("-inf")

    def port_info(self, active):
        return bytes((0, 2 if active else 0, 2, 2)) + MAC + bytes((0xef,))

    def send(self, kind, payload, peer):
        try:
            self.sock.sendto(packet(kind, payload, self.server), peer)
        except OSError:
            pass

    def request(self, now):
        try:
            data, peer = self.sock.recvfrom(512)
        except OSError:
            return
        if len(data) < 20:
            return
        magic, ver, size, crc, _, kind = struct.unpack_from("<4sHHIII", data)
        if (magic != b"DSUC" or ver != 1001 or size != len(data)-16
                or crc != zlib.crc32(data[:8] + bytes(4) + data[12:])):
            return
        body = data[20:]
        if kind == VERSION:
            self.send(kind, struct.pack("<H", 1001), peer)
        elif kind == INFO and len(body) >= 5:
            count, = struct.unpack_from("<I", body)
            if 1 <= count <= 4 and len(body) == 4 + count and 0 in body[4:]:
                self.send(kind, self.port_info(now - self.last_sample < .25) + bytes(1), peer)
        elif kind == DATA and len(body) == 8:
            flags, slot = body[:2]
            if flags & ~3 or (flags & 1 and slot) or (flags & 2 and body[2:] != MAC):
                return
            self.clients = {addr: end for addr, end in self.clients.items() if end > now}
            if peer in self.clients or len(self.clients) < 32:
                self.clients[peer] = now + 5

    def publish(self, micros, axes, now):
        self.last_sample = now
        self.counter = (self.counter + 1) & 0xffffffff
        ax, ay, az, gx, gy, gz = axes
        payload = bytearray(80)
        payload[:11] = self.port_info(True)
        payload[11] = 1
        struct.pack_into("<I", payload, 12, self.counter)
        payload[20:24] = bytes([128]) * 4
        struct.pack_into("<Q6f", payload, 48, micros, ax/9.80665, az/9.80665, -ay/9.80665,
                         math.degrees(gx), math.degrees(gz), -math.degrees(gy))
        for addr, end in list(self.clients.items()):
            if now < end:
                self.send(DATA, payload, addr)
            else:
                del self.clients[addr]
