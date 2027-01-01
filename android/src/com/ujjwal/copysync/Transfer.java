package com.ujjwal.copysync;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.function.LongConsumer;

/** Sends one image or file over its own connection. The steps are listed in mac/Transfer.swift. */
final class Transfer {
    /** The Mac said no, with a reason worth showing. */
    static final class Refused extends IOException {
        Refused(String m) { super(m); }
    }

    /** Returns once the Mac has confirmed it has everything. size may be -1 if unknown. */
    static void send(Channel c, long id, long age, char kind, long size, String name, InputStream in, LongConsumer progress)
            throws IOException, GeneralSecurityException {
        byte[] n = name.getBytes(StandardCharsets.UTF_8);
        c.send('B', ByteBuffer.allocate(25 + n.length).putLong(id).putLong(age).put((byte) kind).putLong(size).put(n).array());
        expect(c, 'R');
        byte[] buf = new byte[Channel.CHUNK];
        long total = 0;
        for (int r; (r = in.read(buf)) != -1; ) {
            if (r == 0) continue;
            c.send('D', r == buf.length ? buf : Arrays.copyOf(buf, r));
            total += r;
            if (progress != null) progress.accept(total);
        }
        c.send('E', ByteBuffer.allocate(8).putLong(total).array());
        expect(c, 'A');
    }

    private static void expect(Channel c, char type) throws IOException, GeneralSecurityException {
        Channel.Frame f = c.receive();
        if (f.type == 'X') throw new Refused(new String(f.data, StandardCharsets.UTF_8));
        if (f.type != type) throw new IOException("unexpected reply");
    }
}
