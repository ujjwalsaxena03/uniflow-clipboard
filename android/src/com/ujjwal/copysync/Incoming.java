package com.ujjwal.copysync;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.widget.Toast;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Files from the Mac, saved in Downloads. The steps are listed in mac/Send.swift. */
final class Incoming {
    private final Context ctx;
    private final ExecutorService work = Executors.newSingleThreadExecutor();   // its own, so text and images never wait
    private volatile Channel ch;
    private long asked;      // the last file requested, so a repeated offer is not fetched twice

    Incoming(Context ctx) {
        this.ctx = ctx;
        work.execute(() -> {      // left unfinished if Android stopped the app during a transfer
            String old = Sync.prefs(ctx).getString("partial", "");
            if (!old.isEmpty()) discard(Uri.parse(old));
        });
    }

    private void partial(Uri u) { Sync.prefs(ctx).edit().putString("partial", u == null ? "" : u.toString()).commit(); }

    private void discard(Uri u) {
        try { ctx.getContentResolver().delete(u, null, null); } catch (RuntimeException e) { /* already gone */ }
        partial(null);
    }

    void stop() {
        work.shutdownNow();
        Channel c = ch;
        if (c != null) new Thread(c::close).start();
    }

    /** F id size name */
    void offered(String host, byte[] d) {
        if (d.length <= 16 || work.isShutdown()) return;
        ByteBuffer b = ByteBuffer.wrap(d);
        long id = b.getLong(), size = b.getLong();
        String name = safeName(new String(d, 16, d.length - 16, StandardCharsets.UTF_8));
        work.execute(() -> fetch(host, id, size, name));
    }

    private void fetch(String host, long id, long size, String name) {
        if (id == asked) return;
        ContentResolver cr = ctx.getContentResolver();
        Uri uri = null;
        PowerManager.WakeLock awake = ctx.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "copysync:file");
        awake.acquire(60 * 60_000L);
        try (Channel c = Channel.open(host, Sync.prefs(ctx).getString("code", ""), Channel.BULK, 2000, 4000)) {
            ch = c;
            asked = id;
            if (size < 0 || Environment.getExternalStorageDirectory().getUsableSpace() - size < 50_000_000) {
                refuse(c, id, "Not enough space on your phone");
                Log2.add("FAILED: not enough space for a file from your Mac");
                return;
            }
            String ext = name.contains(".") ? name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT) : "";
            String type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
            if (type == null) type = "application/octet-stream";
            ContentValues v = new ContentValues();
            v.put(MediaStore.Downloads.DISPLAY_NAME, name);
            v.put(MediaStore.Downloads.MIME_TYPE, type);
            v.put(MediaStore.Downloads.IS_PENDING, 1);    // hidden until it is complete
            uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
            if (uri == null) throw new IOException("cannot save");
            partial(uri);
            c.send('G', ByteBuffer.allocate(8).putLong(id).array());
            long total = 0;
            try (OutputStream o = cr.openOutputStream(uri)) {
                for (Channel.Frame f = c.receive(); ; f = c.receive()) {
                    if (f.type == 'E' && ByteBuffer.wrap(f.data).getLong() == total) break;
                    if (f.type != 'D') throw new IOException("unexpected data");
                    o.write(f.data);
                    total += f.data.length;
                }
            }
            v.clear();
            v.put(MediaStore.Downloads.IS_PENDING, 0);
            cr.update(uri, v, null, null);
            partial(null);
            Uri saved = uri;
            uri = null;      // complete, so keep it whatever happens next
            Log2.add("RECEIVED a file (" + total / 1024 + " KB) from your Mac, saved in Downloads");
            tell(saved, type, name);
            c.send('A', ByteBuffer.allocate(8).putLong(id).array());
        } catch (Exception e) {
            if (!work.isShutdown()) Log2.add("A file from your Mac did not arrive");
        } finally {
            ch = null;
            if (uri != null) discard(uri);
            if (awake.isHeld()) awake.release();
        }
    }

    private static void refuse(Channel c, long id, String why) throws Exception {
        byte[] w = why.getBytes(StandardCharsets.UTF_8);
        c.send('X', ByteBuffer.allocate(8 + w.length).putLong(id).put(w).array());
    }

    /** A plain, visible name of a length every phone accepts. Android itself adds (1) if it is taken. */
    static String safeName(String n) {
        StringBuilder b = new StringBuilder();
        n.codePoints().filter(c -> !Character.isISOControl(c))
                .forEach(c -> b.appendCodePoint("/\\:*?\"<>|".indexOf(c) >= 0 ? '-' : c));
        String s = b.toString().replaceFirst("^[. ]+", "").trim();
        int dot = s.lastIndexOf('.');
        String ext = dot > 0 && s.length() - dot <= 20 ? s.substring(dot) : "", base = s.substring(0, s.length() - ext.length());
        while ((base + ext).getBytes(StandardCharsets.UTF_8).length > 200) base = base.substring(0, base.offsetByCodePoints(base.length(), -1));
        return base.isEmpty() ? "File from Mac" + ext : base + ext;
    }

    private void tell(Uri uri, String type, String name) {
        try (Cursor q = ctx.getContentResolver().query(uri, new String[] {MediaStore.Downloads.DISPLAY_NAME}, null, null, null)) {
            if (q != null && q.moveToFirst()) name = q.getString(0);
        } catch (RuntimeException e) {
            // keep the name we asked for
        }
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        if (!nm.areNotificationsEnabled()) {
            String n = name;
            new Handler(Looper.getMainLooper()).post(() -> Toast.makeText(ctx, n + " saved in Downloads", Toast.LENGTH_LONG).show());
            return;
        }
        nm.createNotificationChannel(new NotificationChannel("files", "Files from your Mac", NotificationManager.IMPORTANCE_DEFAULT));
        Intent open = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
        Intent all = new Intent(android.app.DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int id = uri.hashCode(), once = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        nm.notify(id, new Notification.Builder(ctx, "files")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(name)
                .setContentText("From your Mac. Tap to open.")
                .setContentIntent(PendingIntent.getActivity(ctx, id, open, once))
                .addAction(new Notification.Action.Builder(null, "Show in Downloads", PendingIntent.getActivity(ctx, 0, all, once)).build())
                .setAutoCancel(true)
                .build());
    }
}
