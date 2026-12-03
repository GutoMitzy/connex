import argparse
from pathlib import Path
import sys
import queue
import socket
import threading
import tkinter as tk
from tkinter import ttk
from urllib.parse import urlencode

from .gamepad import Xbox
from .protocol import PORT
from .server import Bridge, serve
from .settings import addresses, pairing_key


def main():
    parser = argparse.ArgumentParser(description="Receptor ConneX")
    parser.add_argument("--diagnostico", action="store_true", help="receber sem driver")
    args = parser.parse_args()
    root = tk.Tk()
    root.title("ConneX · Receptor Windows")
    panel = ttk.Frame(root, padding=18)
    icon = Path(__file__).resolve().parents[1] / "dist/branding/connex.ico"
    if sys.platform == "win32" and icon.is_file():
        root.iconbitmap(default=str(icon))
    root.columnconfigure(0, weight=1)
    root.rowconfigure(0, weight=1)
    root.minsize(340, 320)
    panel.grid(sticky="nsew")
    panel.columnconfigure(0, weight=1)
    connection = ttk.LabelFrame(panel, text="Conexão", padding=12)
    connection.columnconfigure(0, weight=1)
    connection.grid(row=0, column=0, sticky="new")
    details = ttk.LabelFrame(panel, text="Estado do receptor", padding=12)
    details.columnconfigure(0, weight=1)
    details.grid(row=1, column=0, sticky="new", pady=(8, 0))
    def resize(event):
        wide = event.width >= 740
        panel.columnconfigure(1, weight=int(wide))
        details.grid_configure(row=0 if wide else 1, column=int(wide),
                               padx=(8 if wide else 0, 0), pady=(0 if wide else 8, 0))
        for group in (connection, details):
            for widget in group.winfo_children():
                if isinstance(widget, ttk.Label):
                    widget.configure(wraplength=max(200, group.winfo_width()-32))
    panel.bind("<Configure>", resize)
    status = tk.StringVar(value="Inicializando receptor…")
    ttk.Label(connection, text="Conectar o celular", font=("Segoe UI", 16)).grid(sticky="w")
    ttk.Label(connection, text="Selecione o IPv4 da rede usada pelo Android.").grid(sticky="w")
    ips = addresses()
    address = tk.StringVar(value=ips[0])
    chooser = ttk.Combobox(connection, values=ips, textvariable=address, state="readonly", width=35)
    chooser.grid(sticky="ew", pady=5)
    key = pairing_key()
    ttk.Label(connection, text=f"Porta UDP {PORT} · Chave de pareamento").grid(sticky="w")
    secret = tk.StringVar()
    ttk.Entry(connection, textvariable=secret, state="readonly", width=38).grid(sticky="ew")
    qr = ttk.Label(connection)
    qr.grid(pady=6)

    def show_qr(*_):
        try:
            import qrcode
        except ImportError:
            qr.configure(text="Digite o IP e a chave no app.")
            return
        uri = "connex://pair?" + urlencode(dict(host=address.get(), key=key.hex()))
        matrix = qrcode.QRCode(border=4)
        matrix.add_data(uri)
        rows = matrix.get_matrix()
        img = tk.PhotoImage(width=len(rows), height=len(rows))
        img.put(" ".join("{" + " ".join("black" if x else "white" for x in row) + "}" for row in rows))
        qr.image = img.zoom(4)
        qr.configure(image=qr.image)
    chooser.bind("<<ComboboxSelected>>", show_qr)
    pairing_visible = tk.BooleanVar(value=False)
    def toggle_pairing():
        if pairing_visible.get():
            secret.set(key.hex())
            show_qr()
            qr.grid()
        else:
            secret.set("")
            qr.grid_remove()
        root.after_idle(lambda: root.minsize(340, panel.winfo_reqheight()))
    ttk.Checkbutton(connection, text="Exibir chave e QR para parear",
                    variable=pairing_visible, command=toggle_pairing).grid(sticky="w")
    toggle_pairing()
    ttk.Label(details, textvariable=status, wraplength=340).grid(sticky="w")
    stats = ttk.Label(details)
    stats.grid(sticky="w")
    stop = threading.Event()
    messages = queue.Queue()
    bridge = None
    worker = None
    try:
        mode = "Diagnóstico"
        sink = lambda state: None
        if not args.diagnostico:
            try:
                sink = Xbox()
                mode = "Xbox 360 virtual"
            except Exception as driver_error:
                mode = f"Diagnóstico · Xbox indisponível ({driver_error})"
        ttk.Label(details, text=mode, wraplength=340).grid(sticky="w")
        bridge = Bridge(key, sink, messages.put)
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.bind(("0.0.0.0", PORT))

        def receive():
            try:
                with sock:
                    serve(sock, bridge, stop)
            except Exception as exc:
                messages.put(f"Receptor interrompido: {exc}")
        worker = threading.Thread(target=receive, daemon=True)
        worker.start()
        status.set(f"{mode} · aguardando o celular.")
    except Exception as exc:
        status.set(f"Falha ao iniciar: {exc}. Verifique o ViGEmBus, as dependências e a porta UDP.")

    def refresh():
        while True:
            try:
                status.set(messages.get_nowait())
            except queue.Empty:
                break
        if bridge:
            b, lx, ly, rx, ry, lt, rt = bridge.state
            stats.configure(text=f"Pacotes {bridge.received} · lacunas {bridge.missing}\n"
                            f"Botões {b:04X} · LT {lt} · RT {rt}\nE ({lx}, {ly}) · D ({rx}, {ry})")
        root.after(120, refresh)

    def close():
        stop.set()
        if worker:
            worker.join(1)
        root.destroy()
    root.protocol("WM_DELETE_WINDOW", close)
    refresh()
    root.mainloop()


if __name__ == "__main__":
    main()
