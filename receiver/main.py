import argparse
import queue
import socket
import sys
import threading
import tkinter as tk
from tkinter import ttk
from urllib.parse import urlencode

from . import shell
from .gamepad import Xbox
from .protocol import PORT
from .server import Bridge, serve
from .settings import network_choices, pairing_key


def open_sockets(ip):
    """Escuta no IPv4 escolhido (as respostas saem com esse endereço) e no loopback para testes locais."""
    socks = []
    for target in dict.fromkeys((ip, "127.0.0.1")):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            sock.bind((target, PORT))
        except OSError:
            sock.close()
            if target == ip:
                for opened in socks:
                    opened.close()
                raise
            continue
        socks.append(sock)
    return socks


def main():
    parser = argparse.ArgumentParser(description="Receptor ConneX")
    parser.add_argument("--diagnostico", action="store_true", help="receber sem driver")
    args = parser.parse_args()
    shell.prepare_process()
    root = tk.Tk()
    root.title("ConneX · Receptor Windows")
    shell.set_window_icon(root)
    scale = max(1.0, root.winfo_fpixels("1i") / 96)
    panel = ttk.Frame(root, padding=18)
    root.columnconfigure(0, weight=1)
    root.rowconfigure(0, weight=1)
    root.minsize(int(340 * scale), int(320 * scale))
    panel.grid(sticky="nsew")
    panel.columnconfigure(0, weight=1)
    connection = ttk.LabelFrame(panel, text="Conexão", padding=12)
    connection.columnconfigure(0, weight=1)
    connection.grid(row=0, column=0, sticky="new")
    details = ttk.LabelFrame(panel, text="Estado do receptor", padding=12)
    details.columnconfigure(0, weight=1)
    details.grid(row=1, column=0, sticky="new", pady=(8, 0))
    def resize(event):
        wide = event.width >= 740 * scale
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
    ttk.Label(connection, text="Escolha a interface do PC conectada à rede do celular.").grid(sticky="w")
    choices = network_choices()
    ips = list(choices)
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
        uri = "connex://pair?" + urlencode(dict(host=choices[address.get()], key=key.hex()))
        matrix = qrcode.QRCode(border=4)
        matrix.add_data(uri)
        rows = matrix.get_matrix()
        img = tk.PhotoImage(width=len(rows), height=len(rows))
        img.put(" ".join("{" + " ".join("black" if x else "white" for x in row) + "}" for row in rows))
        qr.image = img.zoom(4)
        qr.configure(image=qr.image)
    pairing_visible = tk.BooleanVar(value=False)
    def toggle_pairing():
        if pairing_visible.get():
            secret.set(key.hex())
            show_qr()
            qr.grid()
        else:
            secret.set("")
            qr.grid_remove()
        root.after_idle(lambda: root.minsize(int(340 * scale), panel.winfo_reqheight()))
    ttk.Checkbutton(connection, text="Exibir chave e QR para parear",
                    variable=pairing_visible, command=toggle_pairing).grid(sticky="w")
    toggle_pairing()
    ttk.Label(details, textvariable=status, wraplength=340).grid(sticky="w")
    stats = ttk.Label(details)
    stats.grid(sticky="w")
    hint = tk.StringVar()
    ttk.Label(details, textvariable=hint, wraplength=340).grid(sticky="w", pady=(4, 0))
    stop = threading.Event()
    messages = queue.Queue()
    actions = queue.Queue()
    bridge = None
    listener = {"stop": None, "worker": None}

    def stop_listening():
        if listener["stop"]:
            listener["stop"].set()
        if listener["worker"]:
            listener["worker"].join(1)
        listener["stop"] = listener["worker"] = None

    def start_listening(*_):
        stop_listening()
        ip = choices[address.get()]
        try:
            socks = open_sockets(ip)
        except OSError as exc:
            status.set(f"Não foi possível abrir a UDP {PORT} em {ip}: {exc}. Feche outra instância do ConneX.")
            return
        halt = threading.Event()

        def receive():
            try:
                serve(socks, bridge, halt)
            except Exception as exc:
                messages.put(f"Receptor interrompido: {exc}")
            finally:
                for sock in socks:
                    sock.close()
        listener["stop"], listener["worker"] = halt, threading.Thread(target=receive, daemon=True)
        listener["worker"].start()
        status.set(f"{mode} · escutando em {ip}:{PORT}, aguardando o celular.")

    def select_address(*_):
        show_qr()
        if bridge:
            start_listening()
    chooser.bind("<<ComboboxSelected>>", select_address)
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
        start_listening()
    except Exception as exc:
        status.set(f"Falha ao iniciar: {exc}. Verifique o ViGEmBus, as dependências e a porta UDP.")
    if sys.platform == "win32":
        ttk.Button(details, text="Liberar a porta UDP no Firewall…",
                   command=lambda: status.set(shell.allow_firewall(PORT))).grid(sticky="w", pady=(8, 0))

    tray = shell.Tray("ConneX", lambda: actions.put("show"), lambda: actions.put("quit"))
    def to_tray():
        if root.state() == "iconic" and tray.show():
            root.withdraw()
    def minimized(event):
        if event.widget is root and root.state() == "iconic":
            root.after_idle(to_tray)
    root.bind("<Unmap>", minimized)

    def restore():
        tray.hide()
        root.deiconify()
        root.state("normal")
        root.lift()
        root.focus_force()

    def advice():
        if not bridge or bridge.received:
            return ""
        if not bridge.datagrams:
            return ("Nenhum pacote UDP chegou. Confira se o celular usa o mesmo Wi-Fi, se o IPv4 acima é o dele "
                    "e libere a porta no Firewall (botão abaixo).")
        if bridge.rejected == bridge.datagrams:
            return "Chegam pacotes, mas a chave não confere. Refaça o pareamento pelo QR ou digite a chave atual."
        return "Celular encontrado. Aguardando as entradas do controle."

    def refresh():
        while True:
            try:
                status.set(messages.get_nowait())
            except queue.Empty:
                break
        while True:
            try:
                action = actions.get_nowait()
            except queue.Empty:
                break
            if action == "show":
                restore()
            elif action == "quit":
                close()
                return
        if bridge:
            b, lx, ly, rx, ry, lt, rt = bridge.state
            stats.configure(text=f"Datagramas {bridge.datagrams} · recusados {bridge.rejected}\n"
                            f"Pacotes {bridge.received} · lacunas {bridge.missing}\n"
                            f"Botões {b:04X} · LT {lt} · RT {rt}\nE ({lx}, {ly}) · D ({rx}, {ry})")
            hint.set(advice())
        root.after(120, refresh)

    def close():
        stop.set()
        tray.hide()
        stop_listening()
        root.destroy()
    root.protocol("WM_DELETE_WINDOW", close)
    refresh()
    root.mainloop()


if __name__ == "__main__":
    main()
