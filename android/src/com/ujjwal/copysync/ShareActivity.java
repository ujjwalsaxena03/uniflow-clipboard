package com.ujjwal.copysync;

import android.app.Activity;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/** The Share menu entry: a small window that sends files to the Mac's Downloads folder. */
public class ShareActivity extends Activity {
    private TextView label;
    private ProgressBar bar;
    private Button button;
    private volatile Channel ch;
    private volatile boolean cancelled;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Send to your Mac");
        setFinishOnTouchOutside(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad / 2, pad, pad / 2);
        label = new TextView(this);
        label.setTextSize(16);
        label.setText("Looking for your Mac…");
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setIndeterminate(true);
        button = new Button(this);
        button.setText("Cancel");
        button.setAllCaps(false);
        button.setOnClickListener(v -> finish());
        root.addView(label);
        root.addView(bar);
        root.addView(button);
        setContentView(root);
        getWindow().setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        Intent i = getIntent();
        new Thread(() -> send(i), "share").start();
    }

    @Override protected void onDestroy() {
        cancelled = true;
        Channel c = ch;
        if (c != null) new Thread(c::close).start();
        super.onDestroy();
    }

    private void done(String m, boolean ok) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            label.setText(m);
            bar.setIndeterminate(false);
            bar.setProgress(ok ? 1000 : 0);
            button.setText("Done");
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (ok) label.postDelayed(this::finish, 1500);
        });
    }

    @SuppressWarnings("deprecation")
    private static List<Uri> uris(Intent i) {
        List<Uri> r = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())) {
            List<Uri> many = i.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (many != null) r.addAll(many);
        } else {
            Uri one = i.getParcelableExtra(Intent.EXTRA_STREAM);
            if (one != null) r.add(one);
        }
        // Only content the sharing app handed over. A file:// or own-app address could be used
        // to trick this app into sending its own private files.
        r.removeIf(u -> u == null || !"content".equals(u.getScheme()) || u.getAuthority() == null
                || u.getAuthority().endsWith("com.ujjwal.copysync.images"));
        return r;
    }

    private void send(Intent i) {
        String code = Sync.prefs(this).getString("code", "");
        if (code.isEmpty()) { done("Open Uniflow Clipboard and connect to your Mac first.", false); return; }
        List<Uri> files = uris(i);
        CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (files.isEmpty() && (text == null || text.length() == 0)) { done("There is nothing here that can be sent.", false); return; }
        int sent = 0;
        try (Channel c = Sync.connect(getApplicationContext(), code, Channel.BULK, () -> !cancelled)) {
            ch = c;
            if (cancelled) return;
            if (c == null) { done("Can't reach your Mac. Check that both are on the same Wi-Fi or hotspot.", false); return; }
            if (!c.modern) { done("Update Uniflow Clipboard on your Mac to send files.", false); return; }
            if (files.isEmpty()) {
                byte[] d = text.toString().getBytes(StandardCharsets.UTF_8);
                one(c, "Shared text.txt", d.length, new ByteArrayInputStream(d), "");
                sent = 1;
            }
            for (Uri u : files) {
                String[] name = {null};
                long size = describe(u, name);
                try (InputStream in = getContentResolver().openInputStream(u)) {
                    if (in == null) throw new java.io.IOException("cannot open");
                    one(c, name[0], size, in, files.size() > 1 ? " (" + (sent + 1) + " of " + files.size() + ")" : "");
                }
                sent++;
            }
            Log2.add("SENT " + sent + (sent == 1 ? " file" : " files") + " to your Mac");
            done(sent == 1 ? "Sent. It's in your Mac's Downloads folder." : sent + " files sent. They're in your Mac's Downloads folder.", true);
        } catch (Transfer.Refused e) {
            fail(sent, files.size(), e.getMessage());
        } catch (Exception e) {
            fail(sent, files.size(), "Sending stopped before it finished");
        }
    }

    private void fail(int sent, int of, String why) {
        Log2.add((cancelled ? "Sharing was cancelled" : "FAILED to share: " + why) + (of > 1 ? " (" + sent + " of " + of + " sent)" : ""));
        if (!cancelled) done(why + "." + (of > 1 ? " " + sent + " of " + of + " files were sent." : ""), false);
    }

    private void one(Channel c, String name, long size, InputStream in, String count) throws Exception {
        runOnUiThread(() -> {
            label.setText("Sending " + name + count);
            bar.setIndeterminate(size <= 0);
            bar.setProgress(0);
        });
        long[] shown = {0};
        Transfer.send(c, new SecureRandom().nextLong(), 0, 'F', size, name, in, n -> {
            long now = SystemClock.uptimeMillis();
            if (size <= 0 || now - shown[0] < 100) return;
            shown[0] = now;
            runOnUiThread(() -> bar.setProgress((int) (Math.min(n, size) * 1000 / size)));
        });
    }

    /** Fills in a file name and returns the size, or -1 if the sharing app does not say. */
    private long describe(Uri u, String[] name) {
        long size = -1;
        try (Cursor q = getContentResolver().query(u, new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (q != null && q.moveToFirst()) {
                int n = q.getColumnIndex(OpenableColumns.DISPLAY_NAME), s = q.getColumnIndex(OpenableColumns.SIZE);
                if (n >= 0) name[0] = q.getString(n);
                if (s >= 0 && !q.isNull(s)) size = q.getLong(s);
            }
        } catch (RuntimeException e) {
            // some apps do not answer; fall back below
        }
        // some apps report a wrong size, so prefer the real one
        try (AssetFileDescriptor a = getContentResolver().openAssetFileDescriptor(u, "r")) {
            if (a != null) size = a.getLength() >= 0 ? a.getLength() : -1;
        } catch (Exception e) {
            size = -1;
        }
        if (name[0] == null || name[0].trim().isEmpty()) {
            String ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(getContentResolver().getType(u));
            name[0] = "File from phone" + (ext == null ? "" : "." + ext);
        }
        return size;
    }
}
