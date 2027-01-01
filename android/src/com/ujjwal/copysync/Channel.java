package com.ujjwal.copysync;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** One encrypted connection to the Mac. The format is described in mac/Wire.swift. */
final class Channel implements Closeable {
    static final int PORT = 8766, MAX = 400_000, CHUNK = 256 * 1024;
    /** What we say about ourselves: a session that can do images and files, or a connection for one transfer. */
    static final String SESSION = "3", BULK = "bulk";

    static final class Frame {
        final char type;
        final byte[] data;
        Frame(char type, byte[] data) { this.type = type; this.data = data; }
    }

    final String host;
    /** False for the first Mac version, which only does text. */
    boolean modern;
    private final Socket s = new Socket();
    private DataInputStream in;
    private SecretKeySpec tx, rx;
    private long txN, rxN;

    private Channel(String host) { this.host = host; }

    /** Returns only if the other side proved it knows the pairing code. */
    static Channel open(String host, String code, String hello, int connectMs, int replyMs) throws IOException, GeneralSecurityException {
        Channel c = new Channel(host);
        try {
            c.s.connect(new InetSocketAddress(host, PORT), connectMs);
            c.s.setSoTimeout(replyMs);
            c.s.setTcpNoDelay(true);
            c.in = new DataInputStream(c.s.getInputStream());
            byte[] theirs = new byte[16], mine = new byte[16];
            c.in.readFully(theirs);
            new SecureRandom().nextBytes(mine);
            byte[] psk = MessageDigest.getInstance("SHA-256").digest(("copysync-v1:" + code).getBytes(StandardCharsets.UTF_8));
            c.tx = key(psk, "phone>mac", theirs, mine);
            c.rx = key(psk, "mac>phone", theirs, mine);
            c.s.getOutputStream().write(mine);
            c.send('H', hello.getBytes(StandardCharsets.UTF_8));
            Frame hi = c.receive();
            if (hi.type != 'H') throw new IOException("unexpected reply");
            c.modern = new String(hi.data, StandardCharsets.UTF_8).equals("2");
            c.s.setSoTimeout(hello.equals(BULK) ? 90_000 : 0);   // macOS may be asking about Downloads
            return c;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            c.close();
            throw e;
        }
    }

    private static SecretKeySpec key(byte[] psk, String dir, byte[] mac, byte[] phone) throws GeneralSecurityException {
        Mac h = Mac.getInstance("HmacSHA256");
        h.init(new SecretKeySpec(psk, "HmacSHA256"));
        h.update(dir.getBytes(StandardCharsets.UTF_8));
        h.update(mac);
        h.update(phone);
        return new SecretKeySpec(h.doFinal(), "AES");
    }

    private static Cipher cipher(int mode, SecretKeySpec k, long n) throws GeneralSecurityException {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, k, new GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(n).array()));
        return c;
    }

    synchronized void send(char type, byte[] data) throws IOException, GeneralSecurityException {
        byte[] plain = ByteBuffer.allocate(1 + data.length).put((byte) type).put(data).array();
        byte[] ct = cipher(Cipher.ENCRYPT_MODE, tx, txN++).doFinal(plain);
        s.getOutputStream().write(ByteBuffer.allocate(4 + ct.length).putInt(ct.length).put(ct).array());
    }

    /** Only one thread may read. */
    Frame receive() throws IOException, GeneralSecurityException {
        int n = in.readInt();
        if (n <= 16 || n > MAX + 64) throw new IOException("bad length");
        byte[] d = new byte[n];
        in.readFully(d);
        byte[] p = cipher(Cipher.DECRYPT_MODE, rx, rxN++).doFinal(d);
        return new Frame((char) p[0], Arrays.copyOfRange(p, 1, p.length));
    }

    @Override public void close() {
        try { s.close(); } catch (IOException ignored) { }
    }
}
