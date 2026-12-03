package dev.connex.pad;

public class AndroidPeer {
    public static void main(String[] args) throws Exception {
        if (Mapping.stick(0, -1, 1, .05f, false) != 0
                || Mapping.stick(.02f, -1, 1, .05f, false) != 0
                || Mapping.stick(-1, -1, 1, 0, true) != 32767
                || Mapping.stick(1, -1, 1, 0, true) != -32768
                || Mapping.trigger(1, 0, 1) != 255 || Mapping.hat(-1, 1) != 6)
            throw new AssertionError("Normalização incorreta");
        Link link = new Link(args.length > 1 ? args[1] : "127.0.0.1", Integer.parseInt(args[0]), Wire.hexKey("000102030405060708090a0b0c0d0e0f"));
        link.start();
        try {
            long start = System.nanoTime();
            while (!link.status.startsWith("Conectado") && System.nanoTime()-start < 5_000_000_000L) Thread.sleep(10);
            if (!link.status.startsWith("Conectado")) throw new AssertionError(link.status);
            link.motion(1234567L, new float[]{0, 0, 9.80665f, 1, 2, 3});
            for (int i=0; i<50; i++) {
                link.publish(new int[]{0x1011,-32768,32767,-123,456,255,0});
                link.publish(Wire.NEUTRAL);
            }
            Thread.sleep(2000);
        } finally {
            link.finish();
            link.join(2000);
        }
        if (link.isAlive()) throw new AssertionError("Thread de rede não encerrou");
    }
}