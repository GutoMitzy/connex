package dev.connex.pad;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.nio.ByteBuffer;
import java.nio.channels.DatagramChannel;
import java.nio.channels.SelectionKey;
import java.nio.channels.Selector;
import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

/** One network thread owns the socket, sequence and HMAC. UI only posts snapshots. */
final class Link extends Thread {
    private final String host;
    private final int port;
    private final byte[] key;
    private final ArrayDeque<int[]> pending = new ArrayDeque<>();
    private int[] latest = Wire.NEUTRAL;
    private volatile Selector selector;
    private volatile boolean running = true;
    volatile String status = "Procurando o receptor…";

    interface SocketBinder { void bind(java.net.DatagramSocket socket) throws IOException; }
    private final SocketBinder binder;

    Link(String host, int port, byte[] key) { this(host, port, key, socket -> {}); }

    Link(String host, int port, byte[] key, SocketBinder binder) {
        super("ConneX-UDP");
        this.binder = binder;
        this.host = host;
        this.port = port;
        this.key = key;
    }

    synchronized void publish(int[] state) {
        if (Arrays.equals(latest, state)) return;
        latest = state.clone();
        int[] tail = pending.peekLast();
        if (tail != null && tail[0] == state[0] && tail[5] == state[5] && tail[6] == state[6]) pending.removeLast();
        if (pending.size() >= 4096) {
            status = "Fila de entrada cheia. Reconecte para iniciar outra sessão.";
            finish();
            return;
        }
        pending.add(latest);
        wake();
    }

    void finish() { running = false; wake(); }
    private void wake() {
        Selector current = selector;
        if (current != null) current.wakeup();
    }

    private synchronized int[] next(boolean heartbeat) {
        if (!pending.isEmpty()) return pending.removeFirst();
        return heartbeat ? latest : null;
    }

    private synchronized void keepLatest() { pending.clear(); pending.add(latest); }
    private static long ms() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()); }

    @Override public void run() {
        try (Selector poll = Selector.open(); DatagramChannel socket = DatagramChannel.open()) {
            selector = poll;
            binder.bind(socket.socket());
            socket.configureBlocking(false);
            socket.connect(new InetSocketAddress(host, port));
            socket.register(poll, SelectionKey.OP_READ);
            Wire wire = new Wire(key);
            long client = new SecureRandom().nextLong();
            long session = 0, seq = 0, lastReply = 0, lastSend = -1000, lastDisplay = -1000;
            byte[] awaiting = null;
            long[] times = new long[256];
            ByteBuffer incoming = ByteBuffer.allocate(1024);
            while (running) {
                long now = ms();
                if (session != 0 && now-lastReply >= 500) {
                    session = 0;
                    status = "Sem confirmação. Reconectando…";
                }
                try {
                    if (session == 0 && now-lastSend >= 100) {
                        status = "Aguardando resposta autenticada. Confira IPv4, chave e UDP 28761 na rede privada.";
                        socket.write(ByteBuffer.wrap(wire.encode(Wire.HELLO, client, 0, 0, Wire.NEUTRAL)));
                        lastSend = now;
                    } else if (session != 0) {
                        if (awaiting == null) {
                            int[] state = next(now-lastSend >= 45);
                            if (state != null) {
                                seq++;
                                times[(int)(seq & 255)] = System.nanoTime();
                                awaiting = wire.encode(Wire.INPUT, client, session, seq, state);
                                socket.write(ByteBuffer.wrap(awaiting));
                                lastSend = now;
                            }
                        } else if (now-lastSend >= 12) {
                            socket.write(ByteBuffer.wrap(awaiting));
                            lastSend = now;
                        }
                    }
                    poll.select(awaiting == null ? 45 : 12);
                    poll.selectedKeys().clear();
                    incoming.clear();
                    for (int n = 0; n < 64 && socket.read(incoming) > 0; n++) {
                        ByteBuffer reply = wire.reply(incoming.array(), incoming.position(), client);
                        incoming.clear();
                        if (reply == null) continue;
                        int kind = reply.get(4);
                        long id = reply.getLong(13);
                        if (kind == Wire.GRANT && session == 0 && id != 0) {
                            session = id;
                            seq = 0;
                            awaiting = null;
                            lastReply = ms();
                            keepLatest();
                        } else if (kind == Wire.ACK && session != 0 && id == session) {
                            long confirmed = reply.getLong(21);
                            if (confirmed != seq || awaiting == null) continue;
                            awaiting = null;
                            lastReply = ms();
                            if (lastReply-lastDisplay >= 200) {
                                double rtt = (System.nanoTime()-times[(int)(confirmed & 255)])/1e6;
                                status = String.format(Locale.getDefault(), "Conectado · RTT %.1f ms", rtt);
                                lastDisplay = lastReply;
                            }
                        }
                    }
                } catch (PortUnreachableException e) {
                    session = 0;
                    status = "PC sem resposta. Verifique o receptor e o firewall.";
                    Thread.sleep(80);
                }
            }
            if (session != 0) socket.write(ByteBuffer.wrap(wire.encode(Wire.INPUT, client, session, seq+1, Wire.NEUTRAL)));
        } catch (Exception e) {
            if (running) status = "Falha de rede: " + e.getMessage();
        } finally {
            selector = null;
        }
    }
}
