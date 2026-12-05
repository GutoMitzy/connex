import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path
from urllib.error import HTTPError
from urllib.request import Request, urlopen

REPO = "GutoMitzy/connex"
NAME = "ConneX-Windows.exe"


def version(tag):
    match = re.fullmatch(r"v(\d+)\.(\d+)\.(\d+)-prototipo", tag)
    return tuple(map(int, match.groups())) if match else ()


def download():
    current = version((Path(sys._MEIPASS) / "VERSION").read_text().strip())
    request = Request(f"https://api.github.com/repos/{REPO}/releases?per_page=100",
                      headers={"User-Agent": "ConneX-Updater", "Accept": "application/vnd.github+json", "Cache-Control": "no-cache"})
    with urlopen(request, timeout=15) as response:
        releases = json.load(response)
    for release in sorted(releases, key=lambda r: version(r["tag_name"]), reverse=True):
        tag = release["tag_name"]
        if release["draft"] or version(tag) <= current:
            continue
        asset = next((a for a in release["assets"] if a["name"] == NAME), None)
        if not asset:
            continue
        url = f"https://github.com/{REPO}/releases/download/{tag}/{NAME}"
        path = None
        try:
            with urlopen(url, timeout=30) as response, tempfile.NamedTemporaryFile(
                    dir=Path(sys.executable).parent, prefix=".connex-", suffix=".tmp", delete=False) as out:
                path = Path(out.name)
                digest = hashlib.sha256()
                while chunk := response.read(65536):
                    digest.update(chunk)
                    out.write(chunk)
            if asset.get("digest") != "sha256:" + digest.hexdigest() or path.stat().st_size != asset["size"]:
                raise ValueError("Arquivo recebido inválido")
            return path, tag
        except Exception:
            if path:
                path.unlink(missing_ok=True)
            raise
    return None


def install(path):
    command = """
$ErrorActionPreference = 'Stop'
Wait-Process -Id ([int]$env:CONNEX_PID) -ErrorAction SilentlyContinue
$bak = $env:CONNEX_NEW + '.bak'
[IO.File]::Replace($env:CONNEX_NEW, $env:CONNEX_EXE, $bak)
try { Start-Process -FilePath $env:CONNEX_EXE }
catch { [IO.File]::Replace($bak, $env:CONNEX_EXE, $null); throw }
Remove-Item -LiteralPath $bak
"""
    powershell = Path(os.environ["SystemRoot"]) / "System32/WindowsPowerShell/v1.0/powershell.exe"
    subprocess.Popen([str(powershell), "-NoProfile", "-NonInteractive", "-Command", command],
                     env={**os.environ, "CONNEX_PID": str(os.getpid()), "CONNEX_NEW": str(path),
                          "CONNEX_EXE": sys.executable, "PYINSTALLER_RESET_ENVIRONMENT": "1"},
                     creationflags=subprocess.CREATE_NO_WINDOW)
