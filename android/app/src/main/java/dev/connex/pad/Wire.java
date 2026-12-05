package dev.connex.pad;

import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

final class Wire {
    static final int HELLO = 1, GRANT = 2, INPUT = 3, ACK = 4, DISCONNECT = 6;
    static final int SIZE = 57, BODY = 41;
    static final int[] NEUTRAL = new int[7];
    private static final int MAGIC = 0x434e5831;
    private final Mac mac;

    Wire(byte[] key) throws GeneralSecurityException {
        mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
    }

    static byte[] hexKey(String value) {
        if (!value.matches("[0-9a-fA-F]{32}")) throw new IllegalArgumentException("A chave precisa ter 32 dígitos hexadecimais.");
        byte[] bytes = new byte[16];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(value.substring(i*2, i*2+2), 16);
        return bytes;
    }

    byte[] encode(int kind, long client, long session, long sequence, int[] state) {
        ByteBuffer buf = ByteBuffer.allocate(SIZE);
        buf.putInt(MAGIC).put((byte)kind).putLong(client).putLong(session).putLong(sequence);
        for (int i = 0; i < 5; i++) buf.putShort((short)state[i]);
        buf.put((byte)state[5]).put((byte)state[6]);
        mac.update(buf.array(), 0, BODY);
        buf.put(mac.doFinal(), 0, SIZE - BODY);
        return buf.array();
    }

    byte[] motion(long client, long session, long micros, float[] axes) {
        ByteBuffer buf = ByteBuffer.allocate(69);
        buf.putInt(MAGIC).put((byte)5).putLong(client).putLong(session).putLong(micros);
        for (float axis : axes) buf.putFloat(axis);
        mac.update(buf.array(), 0, buf.position());
        buf.put(mac.doFinal(), 0, 16);
        return buf.array();
    }

    ByteBuffer reply(byte[] bytes, int length, long client) {
        if (length != SIZE) return null;
        mac.update(bytes, 0, BODY);
        if (!MessageDigest.isEqual(Arrays.copyOf(mac.doFinal(), SIZE-BODY), Arrays.copyOfRange(bytes, BODY, SIZE))) return null;
        ByteBuffer buf = ByteBuffer.wrap(bytes);
        if (buf.getInt(0) != MAGIC || buf.getLong(5) != client) return null;
        return buf;
    }
}