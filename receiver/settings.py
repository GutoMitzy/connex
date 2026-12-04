import ipaddress
import psutil
import os
import secrets
import tempfile
import socket
from pathlib import Path


def pairing_directory():
    root = Path(os.environ.get("LOCALAPPDATA") or Path.home()) / "ConneX"
    root.mkdir(exist_ok=True)
    return root


def pairing_key():
    path = pairing_directory() / "pairing.key"
    try:
        with path.open("x", encoding="ascii") as stream:
            stream.write(secrets.token_hex(16))
    except FileExistsError:
        pass
    key = bytes.fromhex(path.read_text(encoding="ascii").strip())
    if len(key) != 16:
        raise ValueError(f"Chave inválida em {path}. Renomeie o arquivo e reinicie.")
    return key


def recreate_pairing_key():
    directory = pairing_directory()
    key = secrets.token_bytes(16)
    with tempfile.NamedTemporaryFile(dir=directory, delete=False) as stream:
        temporary = Path(stream.name)
    try:
        temporary.write_text(key.hex(), encoding="ascii")
        os.replace(temporary, directory / "pairing.key")
    finally:
        temporary.unlink(missing_ok=True)
    return key


def auto_pairing_enabled():
    return (pairing_directory() / "rotate-on-disconnect").is_file()


def set_auto_pairing(enabled):
    path = pairing_directory() / "rotate-on-disconnect"
    if enabled:
        path.touch()
    else:
        path.unlink(missing_ok=True)


def network_choices():
    """List active LAN interfaces using the same address ranges accepted by Android."""
    stats = psutil.net_if_stats()
    choices = []
    allowed = tuple(map(ipaddress.ip_network, ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16")))
    for name, entries in psutil.net_if_addrs().items():
        if name not in stats or not stats[name].isup:
            continue
        for entry in entries:
            if entry.family != socket.AF_INET:
                continue
            if any(ipaddress.ip_address(entry.address) in subnet for subnet in allowed):
                choices.append((name, entry.address))
    choices.sort(key=lambda pair: (any(word in pair[0].lower() for word in ("vethernet", "virtual", "vpn", "wsl")), pair))
    return {f"{name} ({ip})": ip for name, ip in choices} or {"Somente este PC (loopback)": "127.0.0.1"}


def addresses():
    return list(network_choices().values())
