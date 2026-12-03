import ipaddress
import psutil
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
