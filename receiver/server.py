import secrets
import select
import socket
import time

from .protocol import ACK, GRANT, HELLO, INPUT, NEUTRAL, ZERO, Frame, decode

TIMEOUT = 0.250


class Bridge:
    def __init__(self, key, apply, log=print):
        self.key = key
        self.apply = apply
        self.log = log
        self.owner = None
        self.client = self.session = ZERO
        self.sequence = 0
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
            self.change(NEUTRAL)
            self.owner = None
            self.log("Sinal interrompido. Controle em repouso.")

    def receive(self, data, peer, now):
        self.expire(now)
        self.datagrams += 1
        frame = decode(data, self.key)
        if frame is None:
            self.rejected += 1
            return
        if frame.kind == HELLO and frame.session == ZERO and frame.sequence == 0:
            if self.owner is None:
                self.owner, self.client = peer, frame.client
                self.session = secrets.token_bytes(8)
                self.sequence = self.received = self.missing = 0
                self.last_seen = now
                self.log(f"Celular {peer[0]} encontrado. Aguardando as entradas do controle.")
            if peer == self.owner and frame.client == self.client:
                return Frame(GRANT, self.client, self.session).encode(self.key)
            return
        if (frame.kind != INPUT or peer != self.owner or frame.client != self.client
                or frame.session != self.session or frame.sequence < self.sequence):
            return
        if frame.sequence == self.sequence:
            if self.received and frame.state == self.state:
                return Frame(ACK, self.client, self.session, self.sequence).encode(self.key)
            return
        self.change(frame.state)
        if not self.received:
            self.log(f"Recebendo de {peer[0]}.")
        self.missing += frame.sequence - self.sequence - 1
        self.received += 1
        self.sequence, self.last_seen = frame.sequence, now
        return Frame(ACK, self.client, self.session, self.sequence).encode(self.key)


def serve(socks, bridge, stop):
    """Atende um ou mais sockets UDP; cada resposta sai pelo socket que recebeu."""
    socks = list(socks) if isinstance(socks, (list, tuple)) else [socks]
    try:
        while not stop.is_set():
            ready = select.select(socks, [], [], .025)[0]
            if not ready:
                bridge.expire(time.monotonic())
                continue
            for sock in ready:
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
        bridge.change(NEUTRAL)
