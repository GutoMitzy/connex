package dev.connex.pad;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.PortUnreachableException;
import java.nio.ByteBuffer;
import java.net.DatagramSocket;
import java.net.DatagramPacket;
import java.net.SocketTimeoutException;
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
        notifyAll();
    }

    private float[] motionValues;
    private long motionTime;

    synchronized void motion(long micros, float[] values) {
        motionValues = values.clone();
        motionTime = micros;
        notifyAll();
    }

    private synchronized byte[] takeMotion(Wire wire, long client, long session) {
        if (motionValues == null) return null;
        byte[] packet = wire.motion(client, session, motionTime, motionValues);
        motionValues = null;
        return packet;
    }

    synchronized void finish() { running = false; notifyAll(); }

    private synchronized void waitForInput(long millis) throws InterruptedException {
        if (running && pending.isEmpty() && motionValues == null && millis > 0) wait(millis);
    }

    private synchronized int[] next(boolean heartbeat) {
        if (!pending.isEmpty()) return pending.removeFirst();
        return heartbeat ? latest : null;
    }

    private synchronized void keepLatest() { pending.clear(); pending.add(latest); }
    private static long ms() { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime()); }

    @Override public void run() {
        try (DatagramSocket socket = new DatagramSocket()) {
            binder.bind(socket);
            socket.connect(new InetSocketAddress(host, port));
            Wire wire = new Wire(key);
            long client = new SecureRandom().nextLong();
            long session = 0, seq = 0, lastReply = 0, lastSend = -1000, lastDisplay = -1000;
            byte[] awaiting = null;
            long[] times = new long[256];
            byte[] buffer = new byte[1024];
            DatagramPacket incoming = new DatagramPacket(buffer, buffer.length);
            long previousSession = 0;
            while (running) {
                long now = ms();
                if (session != 0 && now-lastReply >= 1500) {
                    session = 0;
                    status = "Sem confirmação. Reconectando…";
                }
                try {
                    if (session == 0 && now-lastSend >= 100) {
                        status = "Aguardando confirmação: " + socket.getLocalAddress().getHostAddress()
                                + " → " + host + ":" + port + ". Confira o contador de datagramas no PC.";
                        send(socket, wire.encode(Wire.HELLO, client, 0, 0, Wire.NEUTRAL));
                        lastSend = now;
                    } else if (session != 0) {
                        byte[] motionPacket = takeMotion(wire, client, session);
                        if (motionPacket != null) send(socket, motionPacket);
                        if (awaiting == null) {
                            int[] state = next(now-lastSend >= 45);
                            if (state != null) {
                                seq++;
                                times[(int)(seq & 255)] = System.nanoTime();
                                awaiting = wire.encode(Wire.INPUT, client, session, seq, state);
                                send(socket, awaiting);
                                lastSend = now;
                            }
                        } else if (now-lastSend >= 12) {
                            send(socket, awaiting);
                            lastSend = now;
                        }
                    }
                    if (session != 0 && awaiting == null) {
                        waitForInput(45 - (ms() - lastSend));
                        continue;
                    }
                    int deadline = session == 0 ? 100 : 12;
                    socket.setSoTimeout((int)Math.max(1, deadline - (ms() - lastSend)));
                    incoming.setLength(buffer.length);
                    try {
                        socket.receive(incoming);
                    } catch (SocketTimeoutException timeout) {
                        continue;
                    }
                    ByteBuffer reply = wire.reply(buffer, incoming.getLength(), client);
                    if (reply == null) continue;
                    int kind = reply.get(4);
                    long id = reply.getLong(13);
                    if (kind == Wire.GRANT && session == 0 && id != 0) {
                        session = id;
                        if (previousSession != id) seq = 0;
                        previousSession = id;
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
                } catch (PortUnreachableException e) {
                    session = 0;
                    status = "PC sem resposta. Verifique o receptor e o firewall.";
                    Thread.sleep(80);
                }
            }
            if (session != 0) send(socket, wire.encode(Wire.DISCONNECT, client, session, seq+1, Wire.NEUTRAL));
        } catch (Exception e) {
            if (running) status = "Falha de rede: " + e.getClass().getSimpleName() + " · " + e.getMessage();
        }
    }

    private static void send(DatagramSocket socket, byte[] bytes) throws IOException {
        socket.send(new DatagramPacket(bytes, bytes.length));
    }
}