package com.ujjwal.copysync;

import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import java.io.DataInputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Finds the Mac and gets the pairing code from it. The steps are described in mac/Pairing.swift. */
final class Pairing {
    enum State { SEARCHING, CHOOSE, CONFIRM, WAITING, DONE, FAILED }

    private static final int PORT = Channel.PORT + 10;
    private final Context ctx;
    private final Runnable changed;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private volatile Socket socket;
    private final Object gate = new Object();
    private boolean confirmed;     // guarded by gate
    private String chosen;         // guarded by gate

    /** For the screen; changed on the main thread only. */
    State state = State.SEARCHING;
    String digits = "", mac = "", problem = "";
    boolean slow;                  // nothing found on the first look
    Map<String, String> macs = new TreeMap<>();   // address to name

    Pairing(Context ctx, Runnable changed) {
        this.ctx = ctx.getApplicationContext();
        this.changed = changed;
        new Thread(this::run, "pairing").start();
    }

    void cancel() {
        cancelled = true;
        synchronized (gate) { gate.notifyAll(); }
        Socket s = socket;
        if (s != null) new Thread(() -> { try { s.close(); } catch (IOException e) { /* closed */ } }).start();
    }
    void choose(String host) { synchronized (gate) { chosen = host; gate.notifyAll(); } }
    void confirm() {
        synchronized (gate) { confirmed = true; gate.notifyAll(); }
        if (state == State.CONFIRM) { state = State.WAITING; changed.run(); }
    }

    private void show(Runnable r) { ui.post(() -> { if (!cancelled) { r.run(); changed.run(); } }); }
    private void fail(String why) {
        if (!cancelled) Log2.add("Pairing stopped: " + why);
        show(() -> { problem = why; state = State.FAILED; });
    }

    private void run() {
        try {
            long until = System.nanoTime() + 180_000_000_000L;
            Map<String, String> found;
            while ((found = look()).isEmpty()) {
                if (cancelled) return;
                if (System.nanoTime() > until) { fail("No Mac was found. Check that both are on the same Wi-Fi or hotspot."); return; }
                show(() -> slow = true);
                Thread.sleep(700);
            }
            String host = found.keySet().iterator().next();
            if (found.size() > 1) {
                Map<String, String> all = found;
                show(() -> { macs = all; state = State.CHOOSE; });
                synchronized (gate) { while (chosen == null && !cancelled) gate.wait(); host = chosen; }
            }
            if (!cancelled) pair(host);
        } catch (InterruptedException e) {
            // cancelled
        } catch (Exception e) {
            fail("The connection to your Mac was lost, or it said no.");
        }
    }

    /** Asks every address on every network this phone is on, at the same time. */
    private Map<String, String> look() throws InterruptedException {
        Map<String, String> r = java.util.Collections.synchronizedMap(new TreeMap<>());
        ExecutorService pool = Executors.newFixedThreadPool(96);
        for (String p : Sync.prefixes()) for (int i = 1; i < 255; i++) {
            String ip = p + i;
            pool.execute(() -> {
                if (cancelled) return;
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(ip, PORT), 700);
                    s.setSoTimeout(1500);
                    r.put(ip, hello(new DataInputStream(s.getInputStream())));
                } catch (IOException e) { /* not a Mac that is waiting */ }
            });
        }
        pool.shutdown();
        pool.awaitTermination(15, TimeUnit.SECONDS);
        return new TreeMap<>(r);
    }

    private static String hello(DataInputStream in) throws IOException {
        if (!new String(get(in, 8), StandardCharsets.UTF_8).equals("UNIFLOW1")) throw new IOException("not Uniflow");
        return new String(get(in, 160), StandardCharsets.UTF_8);
    }
    private static byte[] get(DataInputStream in, int limit) throws IOException {
        int n = in.readUnsignedShort();
        if (n == 0 || n > limit) throw new IOException("bad length");
        byte[] d = new byte[n];
        in.readFully(d);
        return d;
    }
    private static void put(Socket s, byte[] d) throws IOException {
        s.getOutputStream().write(ByteBuffer.allocate(2 + d.length).putShort((short) d.length).put(d).array());
    }
    private static byte[] join(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        ByteBuffer b = ByteBuffer.allocate(n);
        for (byte[] p : parts) b.put(p);
        return b.array();
    }
    private static byte[] fixed(BigInteger v) {   // exactly 32 bytes
        byte[] b = v.toByteArray(), r = new byte[32];
        int n = Math.min(32, b.length);
        System.arraycopy(b, b.length - n, r, 32 - n, n);
        return r;
    }
    private static byte[] sha(byte[] d) throws Exception { return MessageDigest.getInstance("SHA-256").digest(d); }
    private static byte[] seal(int mode, byte[] key, int n, byte[] d) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        byte[] nonce = new byte[12];
        nonce[11] = (byte) n;
        c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
        return c.doFinal(d);
    }

    private void pair(String host) throws Exception {
        try (Socket s = new Socket()) {
            socket = s;
            s.connect(new InetSocketAddress(host, PORT), 2000);
            s.setSoTimeout(5000);
            DataInputStream in = new DataInputStream(s.getInputStream());
            String name = hello(in);
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair k = g.generateKeyPair();
            ECPublicKey pub = (ECPublicKey) k.getPublic();
            byte[] nonce = new byte[16];
            new SecureRandom().nextBytes(nonce);
            byte[] mine = join(new byte[] {4}, fixed(pub.getW().getAffineX()), fixed(pub.getW().getAffineY()), nonce, phoneName(ctx).getBytes(StandardCharsets.UTF_8));
            byte[] promise = sha(mine);
            put(s, promise);
            byte[] theirs = get(in, 81);
            if (theirs.length != 81 || theirs[0] != 4) throw new IOException("bad key");
            put(s, mine);
            ECPoint w = new ECPoint(new BigInteger(1, Arrays.copyOfRange(theirs, 1, 33)), new BigInteger(1, Arrays.copyOfRange(theirs, 33, 65)));
            if (!onCurve(pub, w)) throw new IOException("bad key");
            PublicKey other = KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(w, pub.getParams()));
            KeyAgreement a = KeyAgreement.getInstance("ECDH");
            a.init(k.getPrivate());
            a.doPhase(other, true);
            byte[] all = sha(join("uniflow-pair-1".getBytes(StandardCharsets.UTF_8), promise, theirs, mine, name.getBytes(StandardCharsets.UTF_8)));
            Mac h = Mac.getInstance("HmacSHA256");
            h.init(new SecretKeySpec(a.generateSecret(), "HmacSHA256"));
            h.update("uniflow-key".getBytes(StandardCharsets.UTF_8));
            byte[] key = h.doFinal(all);
            String number = String.format(java.util.Locale.US, "%06d", Long.remainderUnsigned(ByteBuffer.wrap(all).getLong(), 1_000_000));
            show(() -> { digits = number; mac = name; state = State.CONFIRM; });

            s.setSoTimeout(130_000);
            String code = new String(seal(Cipher.DECRYPT_MODE, key, 1, get(in, 64)), StandardCharsets.UTF_8);
            if (code.length() != 26) throw new IOException("bad code");
            synchronized (gate) {     // never trust the Mac before the person has compared the numbers
                long end = System.nanoTime() + 110_000_000_000L;
                while (!confirmed && !cancelled && System.nanoTime() < end) gate.wait(1000);
                if (!confirmed || cancelled) throw new IOException("not confirmed");
            }
            put(s, seal(Cipher.ENCRYPT_MODE, key, 2, "ok".getBytes(StandardCharsets.UTF_8)));
            Sync.prefs(ctx).edit().putString("code", code).putString("host", host).putString("mac", name).apply();
            Log2.add("Paired with your Mac");
            show(() -> {
                state = State.DONE;
                Sync live = CopyService.sync;
                if (live != null) live.reset();
            });
        } finally {
            socket = null;
        }
    }

    /** y² = x³ + ax + b, so a made-up key cannot leak anything about ours. */
    private static boolean onCurve(ECPublicKey like, ECPoint w) {
        BigInteger p = ((java.security.spec.ECFieldFp) like.getParams().getCurve().getField()).getP(), x = w.getAffineX(), y = w.getAffineY();
        if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0) return false;
        BigInteger right = x.pow(3).add(like.getParams().getCurve().getA().multiply(x)).add(like.getParams().getCurve().getB()).mod(p);
        return y.pow(2).mod(p).equals(right);
    }

    private static String phoneName(Context c) {
        String n = Settings.Global.getString(c.getContentResolver(), "device_name");
        if (n == null || n.trim().isEmpty()) n = Build.MODEL;
        return n.length() > 40 ? n.substring(0, n.offsetByCodePoints(0, Math.min(39, n.codePointCount(0, n.length())))) : n;
    }
}
