from collections import deque
from datetime import datetime
from pathlib import Path
from tkinter import filedialog, messagebox
import webbrowser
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
from .settings import auto_pairing_enabled, network_choices, pairing_key, recreate_pairing_key, set_auto_pairing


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
    # Keep the viewport independent of the requested size of its children.
    viewport = tk.Canvas(root, highlightthickness=0)
    scrollbar = ttk.Scrollbar(root, orient="vertical", command=viewport.yview)
    viewport.configure(yscrollcommand=scrollbar.set)
    viewport.grid(row=0, column=0, sticky="nsew")
    scrollbar.grid(row=0, column=1, sticky="ns")
    root.columnconfigure(0, weight=1)
    root.rowconfigure(0, weight=1)
    panel = ttk.Frame(viewport, padding=12)
    item = viewport.create_window(0, 0, anchor="nw", window=panel)
    panel.columnconfigure(0, weight=1)
    connection = ttk.LabelFrame(panel, text="Conexão", padding=12)
    connection.columnconfigure(0, weight=1)
    connection.grid(row=0, column=0, sticky="new")
    details = ttk.LabelFrame(panel, text="Estado do receptor", padding=12)
    details.columnconfigure(0, weight=1)
    wide = None

    def resize(event):
        nonlocal wide
        viewport.itemconfigure(item, width=event.width)
        side_by_side = event.width >= 740 * scale
        if wide != side_by_side:
            wide = side_by_side
            panel.columnconfigure(1, weight=int(wide))
            details.grid(row=int(not wide), column=int(wide), sticky="new",
                         padx=(8 if wide else 0, 0), pady=(0 if wide else 8, 0))

    viewport.bind("<Configure>", resize)
    panel.bind("<Configure>", lambda _: viewport.configure(scrollregion=viewport.bbox(item)))
    root.bind("<MouseWheel>", lambda e: viewport.yview_scroll(-int(e.delta / 120), "units"))
    min_width = min(int(390 * scale), root.winfo_screenwidth())
    max_height = max(200, root.winfo_screenheight() - int(100 * scale))
    root.minsize(min_width, min(max_height, int(270 * scale)))
    root.geometry(f"{min(int(800 * scale), root.winfo_screenwidth())}x{min(int(340 * scale), max_height)}")

    def fit_pairing():
        root.update_idletasks()
        height = min(max_height, panel.winfo_reqheight())
        if root.state() == "normal" and height > root.winfo_height():
            root.geometry(f"{root.winfo_width()}x{height}")

    status = tk.StringVar(value="Inicializando receptor…")
    ttk.Label(connection, text="Conectar o celular", font=("Segoe UI", 16)).grid(sticky="w")
    ttk.Label(connection, text="Escolha a interface do PC conectada à rede do celular.").grid(sticky="w")
    choices = network_choices()
    ips = list(choices)
    address = tk.StringVar(value=ips[0])
    chooser = ttk.Combobox(connection, values=ips, textvariable=address, state="readonly", width=35)
    chooser.grid(sticky="ew", pady=5)
    rotate = threading.Event()
    if auto_pairing_enabled():
        rotate.set()
    key = recreate_pairing_key() if rotate.is_set() else pairing_key()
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
        root.after_idle(fit_pairing)
    ttk.Checkbutton(connection, text="Exibir chave e QR para parear",
                    variable=pairing_visible, command=toggle_pairing).grid(sticky="w")
    toggle_pairing()
    ttk.Label(details, textvariable=status, wraplength=340).grid(sticky="w")
    stats = ttk.Label(details)
    stats.grid(sticky="w")
    hint = tk.StringVar()
    ttk.Label(details, textvariable=hint, wraplength=340).grid(sticky="w", pady=(4, 0))
    stop = threading.Event()
    history = deque(maxlen=5000)
    def timestamp():
        return datetime.now().astimezone().isoformat(timespec="milliseconds")

    def record_status(*_):
        history.append(f"{timestamp()} {status.get()}")

    status.trace_add("write", record_status)
    def export_log():
        target = filedialog.asksaveasfilename(parent=root, title="Exportar diagnóstico",
                    defaultextension=".txt", initialfile="ConneX-diagnostico.txt",
                    filetypes=[("Texto", "*.txt")])
        if not target:
            return
        lines = list(history)
        if bridge:
            lines.append(f"{timestamp()} UDP total={bridge.datagrams} recusados={bridge.rejected} "
                         f"entradas_na_sessão={bridge.received} lacunas_na_sessão={bridge.missing}")
        try:
            Path(target).write_text("\n".join(lines) + "\n", encoding="utf-8-sig")
            status.set("Diagnóstico exportado.")
        except OSError as exc:
            status.set(f"Falha ao exportar diagnóstico: {exc}")

    ttk.Button(details, text="Exportar logs (.txt)", command=export_log).grid(sticky="w")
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
                serve(socks, bridge, halt, motion=True)
            except Exception as exc:
                messages.put(f"Receptor interrompido: {exc}")
            finally:
                for sock in socks:
                    sock.close()
        listener["stop"], listener["worker"] = halt, threading.Thread(target=receive, daemon=True)
        listener["worker"].start()
        status.set(f"{mode} · escutando em {ip}:{PORT}, aguardando o celular.")

    def next_key():
        if not rotate.is_set():
            return bridge.key
        new_key = recreate_pairing_key()
        actions.put("pairing_changed")
        return new_key

    def manual_rotation():
        nonlocal key, bridge
        if bridge is None:
            return
        if bridge.owner and not messagebox.askyesno("Recriar chave", "Encerrar a sessão atual e recriar a chave?", parent=root):
            return
        stop_listening()
        try:
            key = recreate_pairing_key()
            bridge = Bridge(key, sink, messages.put, next_key)
            toggle_pairing()
        except OSError as exc:
            status.set(f"Falha ao gravar a chave: {exc}")
            messages.put(status.get())
        finally:
            start_listening()

    automatic = tk.BooleanVar(value=rotate.is_set())
    def change_rotation():
        enabled = automatic.get()
        try:
            set_auto_pairing(enabled)
        except OSError as exc:
            automatic.set(rotate.is_set())
            status.set(f"Falha ao salvar preferência: {exc}")
            return
        if enabled:
            rotate.set()
        else:
            rotate.clear()

    ttk.Button(connection, text="Recriar chave", command=manual_rotation).grid(sticky="w")
    ttk.Checkbutton(connection, text="Sempre recriar chave em novas conexões",
                    variable=automatic, command=change_rotation).grid(sticky="w")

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
        bridge = Bridge(key, sink, messages.put, next_key)
        start_listening()
    except Exception as exc:
        status.set(f"Falha ao iniciar: {exc}. Verifique o ViGEmBus, as dependências e a porta UDP.")
    if sys.platform == "win32":
        def configure_firewall():
            firewall_button.state(["disabled"])
            status.set("Aguardando o resultado do Firewall do Windows.")
            def apply_rule():
                try:
                    messages.put(shell.allow_firewall(PORT))
                finally:
                    actions.put("firewall_done")
            threading.Thread(target=apply_rule, daemon=True).start()

        firewall_button = ttk.Button(details, text="Liberar a porta UDP no Firewall.", command=configure_firewall)
        firewall_button.grid(sticky="w", pady=(8, 0))

    private_release = False
    pending = None
    if sys.platform == "win32" and getattr(sys, "frozen", False):
        from . import update

        def check_release():
            update_button.state(["disabled"])
            def fetch():
                try:
                    actions.put(("update", update.download(), None))
                except update.HTTPError as error:
                    if error.code == 404:
                        actions.put("private_release")
                    else:
                        actions.put(("update", None, str(error)))
                except Exception as error:
                    actions.put(("update", None, str(error)))
            threading.Thread(target=fetch, daemon=True).start()

        def update_click():
            if private_release:
                check_release()
            elif pending is None:
                check_release()
            elif bridge and bridge.owner:
                status.set("Encerre a conexão do controle para instalar a atualização.")
            else:
                try:
                    update.install(pending[0])
                except OSError as error:
                    status.set(str(error))
                    return
                close()

        update_button = ttk.Button(details, text="Verificar atualizações", command=update_click)
        update_button.grid(sticky="w")
        root.after(100, check_release)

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
            return ("Nenhum pacote UDP chegou. Confira se o celular usa o mesmo Wi-Fi, se o destino no app é o IPv4 deste PC "
                    "e libere a porta no Firewall (botão abaixo).")
        if bridge.rejected == bridge.datagrams:
            return "Chegam pacotes, mas a chave não confere. Refaça o pareamento pelo QR ou digite a chave atual."
        return "Celular encontrado. Aguardando as entradas do controle."

    def refresh():
        nonlocal key, pending, private_release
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
            if action == "pairing_changed":
                key = bridge.key
                toggle_pairing()
                status.set("Chave recriada. Leia o novo QR para conectar.")
            elif action == "private_release":
                private_release = True
                update_button.state(["!disabled"])
                update_button.configure(text="Verificar releases novamente")
                status.set("GitHub retornou HTTP 404. Tente novamente.")
            elif isinstance(action, tuple) and action[0] == "update":
                private_release = False
                _, pending, error = action
                update_button.state(["!disabled"])
                update_button.configure(text=("Instalar " + pending[1]) if pending else
                                        ("Falha · verificar novamente" if error else "Versão atual · verificar novamente"))
                if error:
                    status.set("Falha ao verificar atualização: " + error)
            elif action == "firewall_done":
                firewall_button.state(["!disabled"])
            elif action == "show":
                restore()
            elif action == "quit":
                close()
                return
        if bridge:
            b, lx, ly, rx, ry, lt, rt = bridge.state
            stats.configure(text=f"Datagramas {bridge.datagrams} · recusados {bridge.rejected}\n"
                            f"Motion DSU: {bridge.motion_server.counter if bridge.motion_server else 0} amostras\n"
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