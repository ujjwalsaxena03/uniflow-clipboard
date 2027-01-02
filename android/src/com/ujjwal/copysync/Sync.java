package com.ujjwal.copysync;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Collections;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

/** Keeps one connection to the Mac open and moves copied text over it, both ways. */
final class Sync {
    /** Marks clips this app wrote, so they are never sent back. */
    static final String FROM_MAC = "CopySync from Mac";
    private static final int[] WAIT = {2, 3, 5, 8, 13, 20, 30};
    static volatile String status = "Copy detection is off";
    static volatile boolean up;      // connected right now
    static volatile boolean near;    // and over Bluetooth, for text only
    static volatile boolean watched; // the app is open, so keep trying without long waits

    private static final class Clip {
        final long id = new SecureRandom().nextLong(), at;
        final String text;
        final File image;      // or null for text
        int tries;
        Clip(String text, File image, long at) { this.text = text; this.image = image; this.at = at; }
    }

    private final Context ctx;
    private final Runnable beforeWrite;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService out = Executors.newSingleThreadExecutor();
    private final Object gate = new Object();
    private boolean kicked;                 // guarded by gate
    private volatile boolean running = true;
    private volatile Channel ch;
    private volatile int resets;            // changed only on the main thread
    private volatile Clip pending;          // newest phone copy the Mac has not confirmed
    private volatile long lastFrame, lastRemote, lastAt;   // lastAt: when the newest copy on either device was made
    private final ExecutorService bulk = Executors.newSingleThreadExecutor();
    private volatile Set<String> nets = Collections.emptySet();
    private final Incoming files;

    Sync(Context ctx, Runnable beforeWrite) {
        this.ctx = ctx;
        this.beforeWrite = beforeWrite;
        files = new Incoming(ctx);
        bulk.execute(() -> Images.clearUnsent(ctx));
        new Thread(this::run, "sync").start();
    }

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("cfg", Context.MODE_PRIVATE); }

    private static void setStatus(String s) { status = s; Log2.changed(); }

    /** Something may have changed (screen on, network, new code): check the link or look for the Mac now. */
    void wake() {
        synchronized (gate) { kicked = true; gate.notifyAll(); }
        Channel c = ch;
        if (c == null) return;
        long asked = SystemClock.elapsedRealtime();
        post(c, 'K', new byte[0]);
        ui.postDelayed(() -> { if (ch == c && lastFrame < asked) c.close(); }, c.near ? 20_000 : 3000);
    }

    /** Tells the Mac whether to be ready for Bluetooth, when that changed or is still wanted. It answers with 'w', see handle. */
    void tellBluetooth() {
        Channel c = ch;
        if (c == null || !Near.offered(ctx)) return;
        boolean want = Near.wanted(ctx), changed = prefs(ctx).getBoolean("tellBluetooth", false);
        if (!changed && !want) return;
        prefs(ctx).edit().remove("tellBluetooth").apply();
        post(c, 'W', (!want ? "0" : changed ? "1" : "2").getBytes(StandardCharsets.UTF_8));
    }
    private void macBluetooth(String state) {
        prefs(ctx).edit().putString("macBluetooth", state).apply();
        settle(ctx);
        Log2.changed();
    }
    /** Notes when the one-time setup is complete on both devices. */
    static void settle(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getBoolean("bluetoothDone", false) || !p.getString("macBluetooth", "").equals("ready") || !Near.wanted(c) || !Near.radioOn(c)) return;
        p.edit().putBoolean("bluetoothDone", true).putBoolean("bluetoothNews", true).apply();
    }
    /** Another Mac has to be set up again. */
    static SharedPreferences.Editor newCode(Context c, String code) {
        SharedPreferences.Editor e = prefs(c).edit().putString("code", code);
        return code.equals(prefs(c).getString("code", "")) ? e : e.remove("bluetoothDone").remove("macBluetooth").remove("bluetoothNews");
    }

    /** Start over, for example with a new pairing code. */
    void reset() {
        resets++;
        Channel c = ch;
        if (c != null) c.close();
        wake();
    }

    void offer(String text) {
        if (text.getBytes(StandardCharsets.UTF_8).length > MAX) { Log2.add("Not sent: the text is too long"); return; }
        offer(new Clip(text, null, SystemClock.elapsedRealtime()));
    }

    private void offer(Clip c) {
        lastAt = c.at;
        pending = c;
        if (ch != null) flush(); else { Log2.add("Waiting for your Mac"); wake(); }
    }

    /** Reads the copied image now, because access to it can end with the next copy. */
    void offerImage(Uri uri) {
        long at = SystemClock.elapsedRealtime();
        lastAt = at;
        pending = null;
        bulk.execute(() -> {
            File f = null;
            try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
                f = Images.create(ctx, "out");
                long n = Images.copy(in, f, Images.MAX);
                if (n <= 0) { Log2.add(n < 0 ? "Not sent: the image is too large" : "Not sent: the image is empty"); f.delete(); return; }
                if (lastAt == at) offer(new Clip("", f, at)); else f.delete();
            } catch (Exception e) {
                if (f != null) f.delete();
                Log2.add("Could not read the copied image");
            }
        });
    }

    private static final int MAX = Channel.MAX;

    void stop() {
        running = false;
        up = near = false;
        ui.removeCallbacksAndMessages(null);
        reset();
        out.shutdown();
        bulk.shutdownNow();
        files.stop();
        setStatus("Copy detection is off");
    }

    private void post(Channel c, char type, byte[] d) {
        if (out.isShutdown()) return;
        out.execute(() -> { try { c.send(type, d); } catch (Exception e) { c.close(); } });
    }

    private void flush() {
        Channel c = ch;
        Clip p = pending;
        if (c == null || p == null) return;
        if (p.image != null && c.near) return;      // it goes when there is Wi-Fi
        if (p.image != null) { if (!bulk.isShutdown()) bulk.execute(() -> sendImage(c, p)); return; }
        byte[] t = p.text.getBytes(StandardCharsets.UTF_8);
        post(c, 'T', ByteBuffer.allocate(16 + t.length).putLong(p.id)
                .putLong(SystemClock.elapsedRealtime() - p.at).put(t).array());
        ui.postDelayed(() -> { if (pending == p && ch == c) c.close(); }, c.near ? 10_000 + t.length / 2 : 4000);   // reconnects and resends
    }

    private void sendImage(Channel session, Clip p) {
        if (pending != p || ch != session) return;
        if (!session.modern) { Log2.add("Update Uniflow Clipboard on your Mac to send images"); pending = null; return; }
        try (Channel b = Channel.open(session.host, prefs(ctx).getString("code", ""), Channel.BULK, 2000, 4000);
             InputStream in = new FileInputStream(p.image)) {
            Transfer.send(b, p.id, SystemClock.elapsedRealtime() - p.at, 'I', p.image.length(), "", in, null);
            Log2.add("SENT an image (" + p.image.length() / 1024 + " KB) to your Mac");
            if (pending == p) pending = null;
            p.image.delete();
        } catch (Exception e) {
            if (pending != p) { p.image.delete(); return; }
            if (++p.tries < 3) ui.postDelayed(this::flush, 2000);
            else { pending = null; p.image.delete(); Log2.add("FAILED: the image could not be sent"); }
        }
    }

    /** The Mac offered an image: fetch it, then put it on the clipboard unless something newer was copied. */
    private void fetchImage(Channel session, long id, long at) {
        File f = null;
        try (Channel b = Channel.open(session.host, prefs(ctx).getString("code", ""), Channel.BULK, 2000, 4000)) {
            if (id == lastRemote || at < lastAt) { post(session, 'A', ByteBuffer.allocate(8).putLong(id).array()); return; }
            f = Images.create(ctx, "in");
            b.send('G', ByteBuffer.allocate(8).putLong(id).array());
            long total = 0;
            try (OutputStream o = new FileOutputStream(f)) {
                for (Channel.Frame x = b.receive(); ; x = b.receive()) {
                    if (x.type == 'E' && ByteBuffer.wrap(x.data).getLong() == total) break;
                    if (x.type != 'D' || (total += x.data.length) > Images.MAX) throw new IOException("bad image");
                    o.write(x.data);
                }
            }
            b.send('A', ByteBuffer.allocate(8).putLong(id).array());
            lastRemote = id;
            File done = f;
            long kb = total / 1024;
            ui.post(() -> {
                if (at < lastAt) { Log2.add("Kept the newer copy"); done.delete(); return; }
                lastAt = at;
                pending = null;
                try {
                    beforeWrite.run();
                    ctx.getSystemService(ClipboardManager.class).setPrimaryClip(
                            new ClipData(FROM_MAC, new String[] {"image/png"}, new ClipData.Item(Images.uri(done))));
                    Images.keepOnly(ctx, done);
                    Log2.add("RECEIVED an image (" + kb + " KB) from your Mac");
                } catch (RuntimeException e) {
                    Log2.add("Could not put the Mac's image on the clipboard");
                }
            });
        } catch (Exception e) {
            if (f != null) f.delete();
            Log2.add("An image from your Mac did not arrive");
        }
    }

    private void run() {
        int fails = 0;
        Channel next = null;      // Wi-Fi, found while using Bluetooth
        while (running) {
            String code = prefs(ctx).getString("code", "");
            synchronized (gate) { kicked = false; }
            nets = prefixes();
            Channel c = next;
            next = null;
            if (c == null && !code.isEmpty()) {
                if (ch == null && fails == 0) setStatus("Looking for your Mac…");
                c = connect(ctx, code, Channel.SESSION, () -> running);
                // give up on Bluetooth as soon as the phone joins a network or gets a new code
                Set<String> was = nets;
                int round = resets;
                if (c == null && running) c = Near.connect(ctx, code, () -> running && round == resets && prefixes().equals(was));
                if (c == null && running && (round != resets || !prefixes().equals(was))) { fails = 0; continue; }
            }
            if (c == null) {
                setStatus(code.isEmpty() ? "Enter the pairing code" : "Can't reach your Mac on this network");
                // with the screen off, wait for it to come on instead of searching
                boolean on = ctx.getSystemService(PowerManager.class).isInteractive();
                if (pause(on && !code.isEmpty() ? watched ? 2 : WAIT[Math.min(fails, WAIT.length - 1)] : 600)) fails = 0; else fails++;
                continue;
            }
            long began = lastFrame = SystemClock.elapsedRealtime();
            ch = c;
            near = c.near;
            up = true;
            setStatus("Connected to your Mac");
            Log2.add(c.near ? "Connected over Bluetooth" : "Connected to your Mac");
            if (c.near) macBluetooth("ready"); else tellBluetooth();
            flush();
            Better better = c.near ? new Better(c, code) : null;
            try {
                while (running) handle(c, c.receive());
            } catch (Exception e) {
                // closed, or the network went away
            }
            ch = null;
            if (better != null) next = better.finish();
            if (running && next == null) up = near = false;
            c.close();
            if (next != null) { fails = 0; continue; }
            if (running) Log2.add("Disconnected from your Mac");
            // A paused Mac hangs up at once. Without a wait, this would reconnect many times a second.
            if (SystemClock.elapsedRealtime() - began >= 3000) fails = 0;
            else if (pause(watched ? 2 : WAIT[Math.min(fails, WAIT.length - 1)])) fails = 0;
            else fails++;
        }
    }

    /** While on Bluetooth, looks for the Mac on Wi-Fi now and then, and ends the Bluetooth session once it is there. */
    private final class Better extends Thread {
        private final Channel using;
        private final String code;
        private volatile boolean over;
        private volatile Channel found;
        Better(Channel using, String code) { super("better"); this.using = using; this.code = code; start(); }

        @Override public void run() {
            Set<String> seen = prefixes();
            long last = SystemClock.elapsedRealtime();
            int tries = 0;
            while (!over && running) {
                synchronized (gate) { try { gate.wait(3000); } catch (InterruptedException e) { return; } }
                Set<String> now = prefixes();
                boolean moved = !now.equals(seen), due = SystemClock.elapsedRealtime() - last >= 20_000;
                if (over || now.isEmpty() || !moved && !due) { if (now.isEmpty()) seen = now; continue; }
                if (!moved && !ctx.getSystemService(PowerManager.class).isInteractive()) continue;
                last = SystemClock.elapsedRealtime();
                seen = now;
                String host = prefs(ctx).getString("host", "");
                Channel c = null;
                // mostly only where the Mac was last seen; the whole network when it is new, and every two minutes
                if (moved || ++tries % 6 == 0) c = connect(ctx, code, Channel.SESSION, () -> running && !over);
                else if (!host.isEmpty()) try { c = Channel.open(host, code, Channel.SESSION, 1500, 2500); } catch (Exception e) { /* not yet */ }
                if (c != null) { found = c; using.close(); return; }
            }
        }
        /** The Wi-Fi connection, if there is one. */
        Channel finish() {
            over = true;
            synchronized (gate) { gate.notifyAll(); }
            try { join(8000); } catch (InterruptedException e) { /* go on */ }
            return found;
        }
    }

    /** True if woken early, by wake() or by joining or starting a network (such as the hotspot). */
    private boolean pause(int seconds) {
        long end = SystemClock.elapsedRealtime() + seconds * 1000L;
        synchronized (gate) {
            while (running && !kicked) {
                long left = end - SystemClock.elapsedRealtime();
                if (left <= 0) return false;
                try { gate.wait(Math.min(left, 3000)); } catch (InterruptedException e) { return true; }
                if (!kicked && !prefixes().equals(nets)) return true;
            }
            return true;
        }
    }

    private void handle(Channel c, Channel.Frame f) {
        lastFrame = SystemClock.elapsedRealtime();
        if (f.type == 'A' && f.data.length == 8) {
            Clip p = pending;
            if (p != null && p.id == ByteBuffer.wrap(f.data).getLong()) {
                pending = null;
                Log2.add("SENT " + p.text.length() + " characters to your Mac");
            }
        } else if (f.type == 'I' && f.data.length == 24) {
            gotOffer(c, f.data);
        } else if (f.type == 'w') {
            macBluetooth(new String(f.data, StandardCharsets.UTF_8));
        } else if (f.type == 'F') {
            files.offered(c.host, f.data);
        } else if (f.type == 'T' && f.data.length > 16) {
            ByteBuffer b = ByteBuffer.wrap(f.data);
            long id = b.getLong(), at = SystemClock.elapsedRealtime() - b.getLong();
            if (id == lastRemote) {
                // resent after a lost reply
            } else if (at < lastAt) {
                Log2.add("Kept the newer copy");
            } else {
                String text = new String(f.data, 16, f.data.length - 16, StandardCharsets.UTF_8);
                pending = null;
                lastAt = at;
                ui.post(() -> write(text));
            }
            lastRemote = id;
            post(c, 'A', ByteBuffer.allocate(8).putLong(id).array());
        }
    }

    private void gotOffer(Channel c, byte[] d) {
        ByteBuffer b = ByteBuffer.wrap(d);
        long id = b.getLong(), at = SystemClock.elapsedRealtime() - b.getLong();
        if (!bulk.isShutdown()) bulk.execute(() -> fetchImage(c, id, at));
    }

    private void write(String text) {
        try {
            beforeWrite.run();
            ctx.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(FROM_MAC, text));
            Log2.add("RECEIVED " + text.length() + " characters from your Mac");
        } catch (RuntimeException e) {
            Log2.add("Could not put the Mac's text on the clipboard");
        }
    }

    /** Connects to the Mac where it was last seen, or looks for it. Blocking. */
    static Channel connect(Context ctx, String code, String hello, BooleanSupplier wanted) {
        String host = prefs(ctx).getString("host", "");
        if (!host.isEmpty()) {
            try { return Channel.open(host, code, hello, 1500, 2500); } catch (Exception e) { /* search instead */ }
        }
        Channel c = search(code, hello, wanted);
        if (c != null) prefs(ctx).edit().putString("host", c.host).apply();
        return c;
    }

    /**
     * Every local network the phone is on, including its own hotspot. Asking Android for the
     * "active" network would return mobile data while the hotspot is on, so list them all.
     */
    static Set<String> prefixes() {
        Set<String> r = new TreeSet<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                String name = n.getName();
                if (!n.isUp() || n.isLoopback() || name.startsWith("rmnet") || name.startsWith("ccmni")
                        || name.startsWith("tun") || name.startsWith("dummy")) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (!(a instanceof Inet4Address) || !a.isSiteLocalAddress()) continue;
                    String ip = a.getHostAddress();
                    r.add(ip.substring(0, ip.lastIndexOf('.') + 1));
                }
            }
        } catch (Exception e) {
            // none listed
        }
        return r;
    }

    private static Channel search(String code, String hello, BooleanSupplier wanted) {
        Set<String> nets = prefixes();
        if (nets.isEmpty()) return null;
        ExecutorService pool = Executors.newFixedThreadPool(64);
        AtomicBoolean done = new AtomicBoolean();
        try {
            ExecutorCompletionService<Channel> cs = new ExecutorCompletionService<>(pool);
            int n = 0;
            for (String p : nets) for (int i = 1; i < 255; i++) {
                String ip = p + i;
                cs.submit(() -> {
                    if (done.get()) return null;
                    try {
                        Channel c = Channel.open(ip, code, hello, 600, 1500);
                        if (done.compareAndSet(false, true)) return c;
                        c.close();
                    } catch (Exception e) { /* not the Mac */ }
                    return null;
                });
                n++;
            }
            while (n-- > 0 && wanted.getAsBoolean()) {
                Channel c = cs.take().get();
                if (c != null) return c;
            }
        } catch (Exception e) {
            // interrupted
        } finally {
            pool.shutdown();
        }
        return null;
    }
}
