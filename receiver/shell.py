"""Integração com o Windows: ícone nítido, bandeja do sistema e regra de firewall."""
import base64
import io
import sys
from pathlib import Path

APP_ID = "GutoMitzy.ConneX"
RULE = "ConneX-UDP"


def icon_path():
    base = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parents[1]))
    return base / "dist/branding/connex.ico"


def prepare_process():
    """Deve rodar antes de criar a janela: separa o ícone do Python e evita ícones borrados."""
    if sys.platform != "win32":
        return
    import ctypes
    try:
        ctypes.windll.shell32.SetCurrentProcessExplicitAppUserModelID(APP_ID)
    except Exception:
        pass
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)  # sem isso o Windows amplia o ícone de 32 px
    except Exception:
        try:
            ctypes.windll.user32.SetProcessDPIAware()
        except Exception:
            pass


def icon_frames():
    """Todos os tamanhos do .ico como imagens RGBA, do maior para o menor."""
    from PIL import Image
    path = icon_path()
    if not path.is_file():
        return []
    with Image.open(path) as ico:
        sizes = sorted(ico.info.get("sizes") or {ico.size}, reverse=True)
        return [ico.ico.getimage(size).convert("RGBA") for size in sizes]


def set_window_icon(root):
    """Define o ícone da janela e da barra de tarefas com resolução adequada ao DPI."""
    try:
        import tkinter as tk
        photos = []
        for frame in icon_frames():
            buffer = io.BytesIO()
            frame.save(buffer, "PNG")
            photos.append(tk.PhotoImage(data=base64.b64encode(buffer.getvalue())))
        if photos:
            root.iconphoto(True, *photos)
            root._connex_icons = photos
    except Exception:
        pass
    if sys.platform != "win32" or not icon_path().is_file():
        return
    try:
        import ctypes
        from ctypes import c_int, c_size_t, c_uint, c_void_p, c_wchar_p
        user32 = ctypes.windll.user32
        user32.GetParent.argtypes, user32.GetParent.restype = [c_void_p], c_void_p
        user32.LoadImageW.argtypes = [c_void_p, c_wchar_p, c_uint, c_int, c_int, c_uint]
        user32.LoadImageW.restype = c_void_p
        user32.SendMessageW.argtypes = [c_void_p, c_uint, c_size_t, c_void_p]
        user32.SendMessageW.restype = c_void_p
        root.update_idletasks()
        hwnd = user32.GetParent(root.winfo_id()) or root.winfo_id()
        # WM_SETICON: ICON_BIG usa SM_CXICON (barra de tarefas), ICON_SMALL usa SM_CXSMICON (título).
        for kind, metric in ((1, 11), (0, 49)):
            size = user32.GetSystemMetrics(metric)
            handle = user32.LoadImageW(None, str(icon_path()), 1, size, size, 0x10)  # IMAGE_ICON, LR_LOADFROMFILE
            if handle:
                user32.SendMessageW(hwnd, 0x80, kind, handle)
    except Exception:
        pass


def allow_firewall(port):
    """Pede elevação (UAC) e libera a UDP da porta somente para a sub-rede local."""
    if sys.platform != "win32":
        return "Disponível apenas no Windows."
    import os
    import subprocess
    if not isinstance(port, int) or not 1 <= port <= 65535:
        raise ValueError("Porta UDP inválida")
    powershell = str(Path(os.environ["SystemRoot"]) / "System32" / "WindowsPowerShell" / "v1.0" / "powershell.exe")
    exe = str(Path(sys.executable).resolve()).replace("'", "''")
    script = f"""
$ErrorActionPreference = 'Stop'
try {{
    $spec = @{{Protocol='UDP'; LocalPort={port}; RemoteAddress='LocalSubnet'; Direction='Inbound'; Action='Allow'; Profile='Any'; Enabled='True'}}
    if (Get-NetFirewallRule -Name '{RULE}' -PolicyStore PersistentStore -ErrorAction SilentlyContinue) {{
        Set-NetFirewallRule -Name '{RULE}' -PolicyStore PersistentStore @spec
    }} else {{
        New-NetFirewallRule -Name '{RULE}' -DisplayName '{RULE}' -PolicyStore PersistentStore @spec | Out-Null
    }}
    $rule = Get-NetFirewallRule -Name '{RULE}' -PolicyStore ActiveStore
    if ($rule.Enabled -ne 'True' -or $rule.Action -ne 'Allow') {{ exit 2 }}
    $exe = '{exe}'
    if ([IO.Path]::GetFileName($exe) -ieq 'ConneX-Windows.exe') {{
        $blocks = Get-NetFirewallRule -PolicyStore PersistentStore -DisplayName 'ConneX-Windows.exe' -ErrorAction SilentlyContinue
        foreach ($block in $blocks) {{
            if ($block.Enabled -ne 'True' -or $block.Direction -ne 'Inbound' -or $block.Action -ne 'Block') {{ continue }}
            $app = $block | Get-NetFirewallApplicationFilter
            $filter = $block | Get-NetFirewallPortFilter
            if ([Environment]::ExpandEnvironmentVariables($app.Program) -ieq $exe -and
                $filter.Protocol -in @('UDP','17') -and $filter.LocalPort -in @('Any','{port}')) {{
                Disable-NetFirewallRule -PolicyStore PersistentStore -Name $block.Name
            }}
        }}
    }}
    exit 0
}} catch {{ exit 1 }}
"""
    encoded = base64.b64encode(script.encode("utf-16-le")).decode("ascii")
    launcher = ("try { $p = Start-Process -FilePath (Join-Path $PSHOME 'powershell.exe') "
                f"-ArgumentList '-NoProfile -NonInteractive -EncodedCommand {encoded}' "
                "-Verb RunAs -WindowStyle Hidden -Wait -PassThru -ErrorAction Stop; exit $p.ExitCode "
                "} catch { exit 3 }")
    try:
        result = subprocess.run([powershell, "-NoProfile", "-NonInteractive", "-Command", launcher],
                                creationflags=subprocess.CREATE_NO_WINDOW, check=False)
    except OSError:
        return "O Windows não conseguiu iniciar o utilitário do Firewall."
    if result.returncode == 3:
        return "A elevação não foi concluída. O Windows não confirmou a regra."
    if result.returncode != 0:
        return "Falha ao criar ou confirmar a regra ativa no Firewall do Windows."
    return f"Regra de entrada UDP {port} confirmada no Firewall do Windows para a sub-rede local."


class Tray:
    """Ícone na bandeja do Windows (pystray). Os callbacks rodam em outra thread."""

    def __init__(self, title, on_open, on_quit):
        self.title, self.on_open, self.on_quit = title, on_open, on_quit
        self.icon = None

    def show(self):
        """Mostra o ícone. Retorna False se a bandeja não estiver disponível."""
        if self.icon is not None:
            return True
        try:
            import pystray
            import pystray._win32  # noqa: F401  (garante o backend dentro do executável)
            from PIL import Image
            frames = icon_frames()
            if not frames:
                return False
            image = frames[0].resize((64, 64), Image.LANCZOS)
            menu = pystray.Menu(
                pystray.MenuItem("Abrir ConneX", lambda *_: self.on_open(), default=True),
                pystray.MenuItem("Sair", lambda *_: self.on_quit()))
            self.icon = pystray.Icon("ConneX", image, self.title, menu)
            self.icon.run_detached()
            return True
        except Exception:
            self.icon = None
            return False

    def hide(self):
        icon, self.icon = self.icon, None
        if icon is not None:
            try:
                icon.stop()
            except Exception:
                pass