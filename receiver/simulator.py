"""Cliente sintético para o receptor real ou de diagnóstico."""
import argparse
import getpass
import secrets
import socket
import time
from .protocol import ACK, GRANT, HELLO, INPUT, NEUTRAL, PORT, Frame, decode
from .settings import pairing_key


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--ask-key", action="store_true", help="solicitar a chave do PC remoto sem eco")
    args = parser.parse_args()
    key = bytes.fromhex(getpass.getpass("Chave do receptor: ").strip()) if args.ask_key else pairing_key()
    client = secrets.token_bytes(8)
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.connect((args.host, PORT))
        sock.settimeout(1)
        sock.send(Frame(HELLO, client).encode(key))
        grant = decode(sock.recv(256), key)
        if not grant or grant.kind != GRANT or grant.client != client:
            raise SystemExit("Pareamento falhou.")
        delays = []
        phases = [NEUTRAL, (0x1000, 0, 16000, 0, 0, 255, 0),
                  (0x2000, 0, 0, -22000, 0, 0, 255), NEUTRAL]
        for i in range(1, 81):
            state = phases[(i-1)//20]
            start = time.perf_counter()
            sock.send(Frame(INPUT, client, grant.session, i, state).encode(key))
            ack = decode(sock.recv(256), key)
            if not ack or ack.kind != ACK or ack.sequence != i or ack.session != grant.session or ack.client != client:
                raise SystemExit("Confirmação inválida.")
            delays.append(1000*(time.perf_counter()-start))
            time.sleep(.035)
        print(f"80 estados confirmados. RTT mediano {sorted(delays)[39]:.2f} ms; P95 {sorted(delays)[75]:.2f} ms.")


if __name__ == "__main__":
    main()
