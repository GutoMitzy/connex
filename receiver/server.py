from .dsu import MotionServer
from .protocol import decode_motion
import secrets
import select
import socket
import time

from .protocol import DISCONNECT, ACK, GRANT, HELLO, INPUT, NEUTRAL, ZERO, Frame, decode

TIMEOUT = 0.250


class Bridge:
    def __init__(self, key, apply, log=print, next_pairing_key=None):
        self.key = key
        self.next_pairing_key = next_pairing_key
        self.apply = apply
        self.log = log
        self.owner = None
        self.client = self.session = ZERO
        self.sequence = 0
        self.motion_server = None
        self.motion_time = 0
        self.interrupted = False
        self.last_seen = 0.
        self.state = NEUTRAL
        self.received = self.missing = 0
        self.datagrams = self.rejected = 0

    def change(self, state):
        if self.state != state:
            self.apply(state)
            self.state = state

    def expire(self, now):
        if self.owner is not None and now - self.last_seen >= TIMEOUT:
            if not self.interrupted:
                self.log(f"Sem entrada nova por {(now - self.last_seen)*1000:.0f} ms. Controle em repouso.")
                self.interrupted = True
            self.change(NEUTRAL)
        if self.owner is not None and now - self.last_seen >= 2.0:
            self.end_session()
            self.log(f"Sessão expirada. Entradas={self.received}, lacunas={self.missing}, recusados acumulados={self.rejected}.")

    def end_session(self):
        self.change(NEUTRAL)
        if self.next_pairing_key is not None:
            self.key = self.next_pairing_key()
        self.owner = None

    def receive(self, data, peer, now):
        self.expire(now)
        self.datagrams += 1
        if data[:5] == b"CNX1\x05":
            sample = decode_motion(data, self.key)
            if sample is None:
                self.rejected += 1
            elif now - self.last_seen < TIMEOUT and peer == self.owner and sample[:2] == (self.client, self.session) and sample[2] > self.motion_time:
                self.motion_time = sample[2]
                if self.motion_server:
                    self.motion_server.publish(sample[2], sample[3], now)
            return
        frame = decode(data, self.key)
        if frame is None:
            self.rejected += 1
            return
        if frame.kind == HELLO and frame.session == ZERO and frame.sequence == 0:
            if self.owner is None or (peer == self.owner and frame.client == self.client and now - self.last_seen >= TIMEOUT):
                self.interrupted = False
                self.motion_time = 0
                self.owner, self.client = peer, frame.client
                self.session = secrets.token_bytes(8)
                self.sequence = self.received = self.missing = 0
                self.last_seen = now
                self.log(f"Celular {peer[0]} encontrado. Aguardando as entradas do controle.")
            if peer == self.owner and frame.client == self.client:
                return Frame(GRANT, self.client, self.session).encode(self.key)
            return
        if frame.kind == DISCONNECT:
            if (peer == self.owner and frame.client == self.client and frame.session == self.session
                    and frame.sequence > self.sequence):
                self.end_session()
                self.log("Sessão encerrada pelo celular.")
            return
        if (frame.kind != INPUT or peer != self.owner or frame.client != self.client
                or frame.session != self.session or frame.sequence < self.sequence):
            return
        if frame.sequence == self.sequence:
            if self.received and frame.state == self.last_input:
                return Frame(ACK, self.client, self.session, self.sequence).encode(self.key)
            return
        if self.interrupted:
            self.log(f"Entrada retomada após {(now - self.last_seen)*1000:.0f} ms na mesma sessão.")
            self.interrupted = False
        self.last_input = frame.state
        self.change(frame.state)
        if not self.received:
            self.log(f"Recebendo de {peer[0]}.")
        self.missing += frame.sequence - self.sequence - 1
        self.received += 1
        self.sequence, self.last_seen = frame.sequence, now
        return Frame(ACK, self.client, self.session, self.sequence).encode(self.key)


def serve(socks, bridge, stop, motion=False):
    """Atende um ou mais sockets UDP; cada resposta sai pelo socket que recebeu."""
    socks = list(socks) if isinstance(socks, (list, tuple)) else [socks]
    if motion:
        try:
            bridge.motion_server = MotionServer()
            socks = [*socks, bridge.motion_server.sock]
        except OSError as exc:
            bridge.log(f"Saída DSU indisponível em 127.0.0.1:26760: {exc}")
    try:
        while not stop.is_set():
            ready = select.select(socks, [], [], .025)[0]
            if not ready:
                bridge.expire(time.monotonic())
                continue
            for sock in ready:
                if bridge.motion_server and sock is bridge.motion_server.sock:
                    bridge.motion_server.request(time.monotonic())
                    bridge.expire(time.monotonic())
                    continue
                try:
                    data, peer = sock.recvfrom(1024)
                except (socket.timeout, BlockingIOError, ConnectionResetError):
                    bridge.expire(time.monotonic())
                    continue
                reply = bridge.receive(data, peer, time.monotonic())
                if reply:
                    try:
                        sock.sendto(reply, peer)
                    except ConnectionResetError:
                        pass
    finally:
        if bridge.motion_server:
            bridge.motion_server.sock.close()
            bridge.motion_server = None
        bridge.change(NEUTRAL)