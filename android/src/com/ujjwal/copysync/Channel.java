package com.ujjwal.copysync;

import android.bluetooth.BluetoothSocket;
import android.os.SystemClock;
import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Timer;
import java.util.TimerTask;
import java.util.function.BooleanSupplier;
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
    /** Over Bluetooth: slow, and only for text. */
    final boolean near;
    private final Closeable link;
    private DataInputStream in;
    private OutputStream out;
    private SecretKeySpec tx, rx;
    private long txN, rxN;

    private Channel(String host, boolean near, Closeable link) { this.host = host; this.near = near; this.link = link; }

    /** Returns only if the other side proved it knows the pairing code. */
    static Channel open(String host, String code, String hello, int connectMs, int replyMs) throws IOException, GeneralSecurityException {
        Socket s = new Socket();
        Channel c = new Channel(host, false, s);
        try {
            s.connect(new InetSocketAddress(host, PORT), connectMs);
            s.setSoTimeout(replyMs);
            s.setTcpNoDelay(true);
            c.greet(s.getInputStream(), s.getOutputStream(), code, hello);
            s.setSoTimeout(hello.equals(BULK) ? 90_000 : 0);   // macOS may be asking about Downloads
            return c;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            c.close();
            throw e;
        }
    }

    /** The same over a Bluetooth socket, which has no time limits of its own. */
    static Channel near(BluetoothSocket s, Closeable link, String code, BooleanSupplier go) throws IOException, GeneralSecurityException {
        Channel c = new Channel("", true, link);
        Timer t = new Timer(true);
        long end = SystemClock.elapsedRealtime() + 15_000;
        t.schedule(new TimerTask() { @Override public void run() { if (!go.getAsBoolean() || SystemClock.elapsedRealtime() > end) c.close(); } }, 500, 500);
        try {
            s.connect();
            c.greet(new BufferedInputStream(s.getInputStream(), 8192), s.getOutputStream(), code, SESSION);
            return c;
        } catch (IOException | GeneralSecurityException | RuntimeException e) {
            c.close();
            throw e;
        } finally {
            t.cancel();
        }
    }

    private void greet(InputStream from, OutputStream to, String code, String hello) throws IOException, GeneralSecurityException {
        in = new DataInputStream(from);
        out = to;
        byte[] theirs = new byte[16], mine = new byte[16];
        in.readFully(theirs);
        new SecureRandom().nextBytes(mine);
        byte[] psk = MessageDigest.getInstance("SHA-256").digest(("copysync-v1:" + code).getBytes(StandardCharsets.UTF_8));
        tx = key(psk, "phone>mac", theirs, mine);
        rx = key(psk, "mac>phone", theirs, mine);
        out.write(mine);
        send('H', hello.getBytes(StandardCharsets.UTF_8));
        Frame hi = receive();
        if (hi.type != 'H') throw new IOException("unexpected reply");
        modern = new String(hi.data, StandardCharsets.UTF_8).equals("2");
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
        out.write(ByteBuffer.allocate(4 + ct.length).putInt(ct.length).put(ct).array());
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
        try { link.close(); } catch (IOException ignored) { }
    }
}
