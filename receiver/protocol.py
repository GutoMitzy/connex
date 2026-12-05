"""Frames ConneX v1. All integers are big-endian."""
import math
import hashlib
import hmac
import struct
from dataclasses import dataclass

MAGIC = b"CNX1"
HELLO, GRANT, INPUT, ACK = range(1, 5)
DISCONNECT = 6
PORT = 28761
FRAME = struct.Struct("!4sB8s8sQHhhhhBB")
TAG_SIZE = 16
ZERO = bytes(8)
NEUTRAL = (0,) * 7
BUTTON_MASK = 0xF7FF  # XInput buttons excluding Guide and reserved bits


@dataclass(frozen=True)
class Frame:
    kind: int
    client: bytes
    session: bytes = ZERO
    sequence: int = 0
    state: tuple = NEUTRAL

    def encode(self, key):
        body = FRAME.pack(MAGIC, self.kind, self.client, self.session,
                          self.sequence, *self.state)
        return body + hmac.digest(key, body, hashlib.sha256)[:TAG_SIZE]


def decode(data, key):
    if len(data) != FRAME.size + TAG_SIZE:
        return None
    body, tag = data[:-TAG_SIZE], data[-TAG_SIZE:]
    if not hmac.compare_digest(hmac.digest(key, body, "sha256")[:TAG_SIZE], tag):
        return None
    magic, kind, client, session, seq, *state = FRAME.unpack(body)
    if magic != MAGIC or kind not in (HELLO, GRANT, INPUT, ACK, DISCONNECT):
        return None
    if state[0] & ~BUTTON_MASK:
        return None
    return Frame(kind, client, session, seq, tuple(state))

MOTION = struct.Struct("!4sB8s8sQ6f")


def decode_motion(data, key):
    if len(data) != MOTION.size + TAG_SIZE:
        return None
    body = data[:-TAG_SIZE]
    if not hmac.compare_digest(hmac.digest(key, body, "sha256")[:TAG_SIZE], data[-TAG_SIZE:]):
        return None
    magic, kind, client, session, micros, *axes = MOTION.unpack(body)
    if magic != MAGIC or kind != 5 or not all(math.isfinite(v) and abs(v) < 1e6 for v in axes):
        return None
    return client, session, micros, axes
