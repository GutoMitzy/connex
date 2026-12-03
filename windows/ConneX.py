import sys
from multiprocessing import freeze_support
from tkinter import messagebox


def run():
    if "--verificar-pacote" in sys.argv:
        import ctypes
        import tkinter as tk
        from pathlib import Path
        import pystray
        import pystray._win32
        import qrcode
        from receiver import shell
        dll = Path(sys._MEIPASS) / "vgamepad/win/vigem/client/x64/ViGEmClient.dll"
        ctypes.CDLL(str(dll))
        qr = qrcode.QRCode()
        qr.add_data("connex")
        assert qr.get_matrix()
        assert shell.icon_frames(), "Ícone ConneX ausente no pacote."
        tk.Tk().destroy()
        return
    if "--simular" in sys.argv:
        sys.argv.remove("--simular")
        from receiver.simulator import main
    else:
        from receiver.main import main
    main()


if __name__ == "__main__":
    freeze_support()
    interactive = not any(arg in sys.argv for arg in ("--simular", "--verificar-pacote"))
    try:
        run()
    except Exception as exc:
        if interactive:
            messagebox.showerror("ConneX", str(exc))
        raise
