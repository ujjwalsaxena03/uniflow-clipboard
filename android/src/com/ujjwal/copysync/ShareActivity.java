package com.ujjwal.copysync;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.ScaleDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.webkit.MimeTypeMap;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;

/** The Share menu entry: a small window, styled like the app's page, that sends files to the Mac's Downloads folder. */
public class ShareActivity extends Activity {
    private FlowView flow;
    private TextView title, message, name, amount;
    private View card;
    private ProgressBar bar;
    private TextView button;
    private String total = "";
    private volatile Channel ch;
    private volatile boolean cancelled;
    private long bytes;      // sent so far, in all files

    /** Before 1.0.4 this was a choice, and Android remembers it. Now it is always in the Share menu. */
    static void always(Context c) {
        ComponentName me = new ComponentName(c, ShareActivity.class);
        PackageManager p = c.getPackageManager();
        if (p.getComponentEnabledSetting(me) != PackageManager.COMPONENT_ENABLED_STATE_DEFAULT)
            p.setComponentEnabledSetting(me, PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, PackageManager.DONT_KILL_APP);
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable box(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(getColor(color));
        d.setCornerRadius(dp(radius));
        return d;
    }
    private TextView text(LinearLayout into, float size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setTextSize(size);
        v.setTextColor(getColor(color));
        if (bold) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        v.setLineSpacing(0, 1.12f);
        into.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setTitle("Send to your Mac");
        setFinishOnTouchOutside(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ScrollView scroll = new ScrollView(this);      // for very large text, or a phone on its side
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setBackground(box(R.color.page, 28));
        scroll.setClipToOutline(true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(26), dp(20), dp(14));
        scroll.addView(root);
        flow = new FlowView(this);
        root.addView(flow, new LinearLayout.LayoutParams(-1, dp(98)));
        title = text(root, 24, R.color.ink, true);
        title.setPadding(0, dp(16), 0, dp(4));
        title.setAccessibilityHeading(true);
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        message = text(root, 15, R.color.soft, false);

        LinearLayout c = new LinearLayout(this), row = new LinearLayout(this), words = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(box(R.color.card, 20));
        c.setPadding(dp(18), dp(16), dp(18), dp(18));
        row.setGravity(Gravity.CENTER_VERTICAL);
        ImageView i = new ImageView(this);
        i.setImageResource(R.drawable.ic_file);
        i.setImageTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        i.setBackground(box(R.color.tint, 12));
        i.setPadding(dp(9), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40), dp(40));
        p.rightMargin = dp(14);
        row.addView(i, p);
        words.setOrientation(LinearLayout.VERTICAL);
        name = text(words, 16, R.color.ink, true);
        name.setSingleLine();
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        amount = text(words, 14, R.color.soft, false);
        amount.setFontFeatureSettings("tnum");
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
        c.addView(row);
        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LayerDrawable fill = new LayerDrawable(new Drawable[] {box(R.color.tint, 3), new ScaleDrawable(box(R.color.accent, 3), Gravity.START, 1, -1)});
        fill.setId(0, android.R.id.background);
        fill.setId(1, android.R.id.progress);
        bar.setProgressDrawable(fill);
        bar.setIndeterminateTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        bar.setMinHeight(dp(6));
        bar.setMaxHeight(dp(6));
        p = new LinearLayout.LayoutParams(-1, dp(6));
        p.topMargin = dp(16);
        c.addView(bar, p);
        p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(18);
        root.addView(c, p);
        card = c;
        card.setVisibility(View.GONE);

        button = text(root, 16, R.color.accent, true);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(dp(52));
        ((LinearLayout.LayoutParams) button.getLayoutParams()).topMargin = dp(10);
        button.setOnClickListener(v -> finish());
        button.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View h, android.view.accessibility.AccessibilityNodeInfo n) {
                super.onInitializeAccessibilityNodeInfo(h, n);
                n.setClassName("android.widget.Button");
            }
        });
        press("Cancel", false);
        title.setText("Looking for your Mac…");
        message.setText("This takes a few seconds.");
        flow.set(false, true);
        setContentView(scroll);
        fit();
        Intent in = getIntent();
        new Thread(() -> send(in), "share").start();
    }
    private void press(String s, boolean main) {
        button.setText(s);
        button.setTextColor(getColor(main ? R.color.on_accent : R.color.accent));
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(getColor(R.color.ink) & 0x22FFFFFF), main ? box(R.color.accent, 16) : null, box(R.color.ink, 16)));
    }
    private void fit() {
        getWindow().setLayout(Math.min(getResources().getDisplayMetrics().widthPixels - dp(32), dp(420)), WindowManager.LayoutParams.WRAP_CONTENT);
    }
    @Override public void onConfigurationChanged(Configuration c) { super.onConfigurationChanged(c); fit(); }

    @Override protected void onDestroy() {
        cancelled = true;
        Channel c = ch;
        if (c != null) new Thread(c::close).start();
        super.onDestroy();
    }

    private void done(String m, boolean ok) {
        runOnUiThread(() -> {
            if (isDestroyed()) return;
            title.setText(ok ? "Sent" : "Not sent");
            message.setText(m);
            flow.set(ok, false);
            bar.setIndeterminate(false);
            bar.setProgress(1000);
            if (!ok) bar.setVisibility(View.GONE); else if (!total.isEmpty()) amount.setText(total);
            press("Done", true);
            ((LinearLayout.LayoutParams) button.getLayoutParams()).topMargin = dp(18);
            ((LinearLayout.LayoutParams) button.getLayoutParams()).bottomMargin = dp(6);
            button.requestLayout();
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (ok) title.postDelayed(this::finish, 1500);
        });
    }

    private String size(long n) { return Formatter.formatShortFileSize(this, n); }

    /** Shows the file, and how much of it has been sent. */
    private void file(String n, long size, String count) {
        runOnUiThread(() -> {
            card.setVisibility(View.VISIBLE);
            name.setText(n);
            amount.setText((size > 0 ? size(size) : "") + (size > 0 && !count.isEmpty() ? " · " : "") + count);
            total = amount.getText().toString();
            amount.setVisibility(amount.length() > 0 ? View.VISIBLE : View.GONE);
            bar.setIndeterminate(false);
            bar.setProgress(0);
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
        if (files.isEmpty()) file("Shared text.txt", 0, "");
        else {
            String[] first = {null};
            long size = describe(files.get(0), first);
            file(first[0], size, files.size() > 1 ? "1 of " + files.size() : "");
        }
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
                    one(c, name[0], size, in, files.size() > 1 ? (sent + 1) + " of " + files.size() : "");
                }
                sent++;
            }
            Log2.add("SENT " + sent + (sent == 1 ? " file" : " files") + " (" + bytes / 1024 + " KB) to your Mac");
            done(sent == 1 ? "It's in your Mac's Downloads folder." : "All " + sent + " files are in your Mac's Downloads folder.", true);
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
        file(name, size, count);
        runOnUiThread(() -> {
            title.setText("Sending to your Mac");
            message.setText("Keep this open until it's done.");
            flow.send();
            bar.setIndeterminate(size <= 0);
        });
        long[] shown = {0}, last = {0};
        Transfer.send(c, new SecureRandom().nextLong(), 0, 'F', size, name, in, n -> {
            bytes += n - last[0];
            last[0] = n;
            long now = SystemClock.uptimeMillis();
            if (size <= 0 || now - shown[0] < 100) return;
            shown[0] = now;
            runOnUiThread(() -> {
                bar.setProgress((int) (Math.min(n, size) * 1000 / size));
                amount.setText(size(Math.min(n, size)) + " of " + size(size) + (count.isEmpty() ? "" : " · " + count));
            });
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
