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
    import ctypes
    command = (f"/c netsh advfirewall firewall delete rule name={RULE} & "
               f"netsh advfirewall firewall add rule name={RULE} dir=in action=allow "
               f"protocol=UDP localport={port} profile=any remoteip=localsubnet")
    ctypes.windll.shell32.ShellExecuteW.restype = ctypes.c_void_p
    result = ctypes.windll.shell32.ShellExecuteW(None, "runas", "cmd.exe", command, None, 0)
    if (result or 0) <= 32:
        return "Permissão de administrador não concedida. A regra do Firewall não foi criada."
    return f"Regra do Firewall solicitada para a UDP {port} na rede local. Se aceitou o aviso, tente conectar de novo."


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
