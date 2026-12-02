import os
import secrets
import socket
from pathlib import Path


def pairing_key():
    root = Path(os.environ.get("LOCALAPPDATA") or Path.home()) / "ConneX"
    root.mkdir(exist_ok=True)
    path = root / "pairing.key"
    try:
        with path.open("x", encoding="ascii") as stream:
            stream.write(secrets.token_hex(16))
    except FileExistsError:
        pass
    key = bytes.fromhex(path.read_text(encoding="ascii").strip())
    if len(key) != 16:
        raise ValueError(f"Chave inválida em {path}. Renomeie o arquivo e reinicie.")
    return key


def addresses():
    ips = {info[4][0] for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET)}
    return sorted(ip for ip in ips if not ip.startswith("127.")) or ["127.0.0.1"]
