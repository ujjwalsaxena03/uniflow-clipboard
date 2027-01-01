package com.ujjwal.copysync;

import android.app.Activity;
import android.app.NotificationManager;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import java.util.Locale;
import java.util.Map;

/** The only screen: the connection, the next step if there is one, what the app does, and its options. */
public class MainActivity extends Activity {
    private static final Typeface BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final String UPDATED = "01 Jan, 2027";      // change with each release, here and in mac/Window.swift
    private LinearLayout step;
    private FlowView flow;
    private TextView title, sub, log;
    private Switch share, notify;
    private Pairing pairing;
    private boolean typing, binding;
    private String shown = "none";      // what the step card was last built for

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    // ---- building blocks
    private LinearLayout column(ViewGroup into) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        into.addView(l, new LinearLayout.LayoutParams(-1, -2));
        return l;
    }
    private GradientDrawable box(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(getColor(color));
        d.setCornerRadius(dp(radius));
        return d;
    }
    private Drawable touch(Drawable d, float radius) {
        return new RippleDrawable(ColorStateList.valueOf(getColor(R.color.ink) & 0x22FFFFFF), d, box(R.color.ink, radius));
    }
    private LinearLayout card(ViewGroup into) {
        LinearLayout l = column(into);
        l.setBackground(box(R.color.card, 20));
        l.setClipToOutline(true);
        ((LinearLayout.LayoutParams) l.getLayoutParams()).topMargin = dp(12);
        return l;
    }
    private TextView text(ViewGroup into, String s, float size, int color, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(getColor(color));
        if (bold) v.setTypeface(BOLD);
        v.setLineSpacing(0, 1.12f);
        into.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }
    private void heading(ViewGroup into, String s) {
        TextView v = text(into, s, 15, R.color.soft, true);
        v.setPadding(dp(4), dp(28), 0, 0);
        v.setAccessibilityHeading(true);
    }
    private void button(ViewGroup into, String s, boolean main, Runnable act) {
        TextView v = text(into, s, 16, main ? R.color.on_accent : R.color.accent, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(52));
        v.setBackground(touch(main ? box(R.color.accent, 16) : null, 16));
        ((LinearLayout.LayoutParams) v.getLayoutParams()).topMargin = dp(main ? 16 : 4);
        v.setOnClickListener(x -> act.run());
        v.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override public void onInitializeAccessibilityNodeInfo(View h, android.view.accessibility.AccessibilityNodeInfo i) {
                super.onInitializeAccessibilityNodeInfo(h, i);
                i.setClassName("android.widget.Button");
            }
        });
    }
    private LinearLayout row(ViewGroup into) {
        if (into.getChildCount() > 0) {
            View l = new View(this);
            l.setBackgroundColor(getColor(R.color.line));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, Math.max(1, dp(.7f)));
            p.leftMargin = p.rightMargin = dp(18);
            into.addView(l, p);
        }
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setMinimumHeight(dp(56));
        r.setPadding(dp(18), dp(13), dp(18), dp(13));
        into.addView(r, new LinearLayout.LayoutParams(-1, -2));
        return r;
    }
    private void feature(ViewGroup into, int icon, String name, String what) {
        LinearLayout r = row(into);
        ImageView i = new ImageView(this);
        i.setImageResource(icon);
        i.setImageTintList(ColorStateList.valueOf(getColor(R.color.accent)));
        i.setBackground(box(R.color.tint, 12));
        i.setPadding(dp(9), dp(9), dp(9), dp(9));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(40), dp(40));
        p.rightMargin = dp(14);
        r.addView(i, p);
        LinearLayout c = column(r);
        text(c, name, 16, R.color.ink, true);
        text(c, what, 14, R.color.soft, false);
    }
    private Switch option(ViewGroup into, String name, String what) {
        LinearLayout r = row(into), c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        r.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        text(c, name, 16, R.color.ink, true);
        text(c, what, 14, R.color.soft, false);
        Switch s = new Switch(this);
        s.setContentDescription(name);
        // drawn here, because phone makers' own switches can be almost invisible when off
        android.graphics.drawable.StateListDrawable track = new android.graphics.drawable.StateListDrawable();
        GradientDrawable yes = box(R.color.accent, 15), no = box(R.color.card, 15);
        no.setStroke(dp(2), getColor(R.color.soft));
        yes.setSize(dp(50), dp(30));
        no.setSize(dp(50), dp(30));
        track.addState(new int[] {android.R.attr.state_checked}, yes);
        track.addState(new int[] {}, no);
        GradientDrawable knob = box(R.color.card, 15);
        knob.setColor(new ColorStateList(new int[][] {{android.R.attr.state_checked}, {}}, new int[] {getColor(R.color.on_accent), getColor(R.color.soft)}));
        knob.setSize(dp(18), dp(18));
        s.setTrackDrawable(track);
        android.graphics.drawable.LayerDrawable thumb = new android.graphics.drawable.LayerDrawable(new Drawable[] {knob});
        thumb.setLayerInset(0, dp(6), dp(6), dp(6), dp(6));
        thumb.setPaddingMode(android.graphics.drawable.LayerDrawable.PADDING_MODE_STACK);   // or the track shrinks to the knob
        s.setThumbDrawable(thumb);
        s.setTrackTintList(null);
        s.setThumbTintList(null);
        s.setShowText(false);
        s.setSwitchMinWidth(dp(50));
        s.setBackground(null);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.leftMargin = dp(14);
        r.addView(s, p);
        r.setBackground(touch(null, 0));
        r.setOnClickListener(v -> s.toggle());
        return s;
    }
    private void link(ViewGroup into, String name, Runnable act) {
        LinearLayout r = row(into);
        r.setBackground(touch(null, 0));
        r.setOnClickListener(v -> act.run());
        text(r, name, 16, R.color.ink, false);
    }
    private void open(Intent i) {
        try { startActivity(i); } catch (ActivityNotFoundException | SecurityException e) { Log2.add("This phone has no page for that"); }
    }

    // ---- the page
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView s = new ScrollView(this);
        s.setFitsSystemWindows(true);
        s.setVerticalScrollBarEnabled(false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(18), dp(20), dp(20));
        s.addView(page);

        text(page, "Uniflow Clipboard", 17, R.color.ink, true);
        text(page, "Copy and paste text, images, files between your Android and Mac", 15, R.color.soft, false).setPadding(0, dp(4), 0, 0);
        flow = new FlowView(this);
        LinearLayout.LayoutParams f = new LinearLayout.LayoutParams(-1, dp(98));
        f.topMargin = dp(26);
        page.addView(flow, f);
        title = text(page, "", 28, R.color.ink, true);
        title.setPadding(0, dp(18), 0, dp(4));
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        title.setAccessibilityHeading(true);
        sub = text(page, "", 16, R.color.soft, false);
        step = card(page);
        ((LinearLayout.LayoutParams) step.getLayoutParams()).topMargin = dp(20);
        step.setPadding(dp(20), dp(20), dp(20), dp(14));

        TextView safe = text(page, "Private and encrypted. Data is sent over Wi-Fi, so make sure both devices are on the same network.", 14, R.color.soft, false);
        Drawable lock = getDrawable(R.drawable.ic_lock).mutate();
        lock.setTint(getColor(R.color.accent));
        lock.setBounds(0, 0, dp(18), dp(18));
        safe.setCompoundDrawablesRelative(lock, null, null, null);
        safe.setCompoundDrawablePadding(dp(8));
        safe.setGravity(Gravity.CENTER_VERTICAL);
        safe.setPadding(dp(4), dp(22), 0, 0);

        heading(page, "What it does");
        LinearLayout c = card(page);
        feature(c, R.drawable.ic_text, "Texts", "Copy on your phone and paste on your Mac, or the other way round.");
        feature(c, R.drawable.ic_image, "Images", "Copy a picture on one and paste it on the other.");
        feature(c, R.drawable.ic_file, "Files", "Send files between your phone and Mac. They're saved in Downloads.");

        heading(page, "Options");
        c = card(page);
        share = option(c, "Send files from the Share menu", "Adds Uniflow Clipboard when you tap Share. Leave it off if Quick Share already reaches your Mac.");
        ComponentName sc = new ComponentName(this, ShareActivity.class);
        share.setOnCheckedChangeListener((v, on) -> { if (!binding) getPackageManager().setComponentEnabledSetting(sc,
                on ? PackageManager.COMPONENT_ENABLED_STATE_ENABLED : PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP); });
        notify = option(c, "Tell me when a file arrives", "Shows a notification you can tap to open the file.");
        notify.setOnCheckedChangeListener((v, on) -> { if (!binding) askToNotify(); });

        heading(page, "Help");
        c = card(page);
        link(c, "Connect to a Mac again", () -> { typing = false; startPairing(); s.smoothScrollTo(0, 0); });
        link(c, "Type the pairing code instead", () -> { stopPairing(); typing = true; show(); s.smoothScrollTo(0, 0); });
        link(c, "App settings", () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
        link(c, "Recent activity", () -> log.setVisibility(log.getVisibility() == View.GONE ? View.VISIBLE : View.GONE));
        log = text(c, "", 13, R.color.soft, false);
        log.setPadding(dp(18), 0, dp(18), dp(18));
        log.setVisibility(View.GONE);

        TextView by = text(page, "Built by Ujjwal ↗", 15, R.color.accent, true);
        LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) by.getLayoutParams();
        bp.width = -2;
        bp.gravity = Gravity.CENTER_HORIZONTAL;
        bp.topMargin = dp(16);
        by.setMinHeight(dp(48));
        by.setGravity(Gravity.CENTER);
        by.setPadding(dp(14), 0, dp(14), 0);
        by.setBackground(touch(null, 14));
        by.setContentDescription("Built by Ujjwal. Opens ujjwalsaxena.com");
        by.setOnClickListener(v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://ujjwalsaxena.com"))));
        TextView version = text(page, "v" + version() + " • last updated: " + UPDATED, 12, R.color.soft, false);
        version.setGravity(Gravity.CENTER);
        TextView code = text(page, "View on GitHub ↗", 12, R.color.accent, true);
        LinearLayout.LayoutParams cp = (LinearLayout.LayoutParams) code.getLayoutParams();
        cp.width = -2;
        cp.gravity = Gravity.CENTER_HORIZONTAL;
        code.setMinHeight(dp(44));
        code.setGravity(Gravity.CENTER);
        code.setPadding(dp(14), 0, dp(14), 0);
        code.setBackground(touch(null, 14));
        code.setContentDescription("View on GitHub. Opens the browser");
        code.setOnClickListener(v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ujjwalsaxena03/uniflow-clipboard"))));
        setContentView(s);
    }

    private String version() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (PackageManager.NameNotFoundException e) { return ""; }
    }

    private void askToNotify() {
        SharedPreferences p = Sync.prefs(this);
        boolean canAsk = Build.VERSION.SDK_INT >= 33 && p.getInt("asked", 0) < 2
                && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED;
        // Android stops asking after two refusals, and only its own page can turn them off
        if (canAsk) {
            p.edit().putInt("asked", p.getInt("asked", 0) + 1).apply();
            requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 1);
        } else open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
    }
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) { show(); }

    private void startPairing() {
        stopPairing();
        pairing = new Pairing(this, this::show);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        show();
    }
    private void stopPairing() {
        if (pairing != null) pairing.cancel();
        pairing = null;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private boolean detecting() {
        String on = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        ComponentName me = new ComponentName(this, CopyService.class);
        if (on != null) for (String one : on.split(":")) if (me.equals(ComponentName.unflattenFromString(one))) return true;
        return CopyService.sync != null;
    }

    private void show() {
        SharedPreferences p = Sync.prefs(this);
        if (pairing != null && pairing.state == Pairing.State.DONE) stopPairing();
        String mac = p.getString("mac", ""), name = mac.isEmpty() ? "your Mac" : mac;
        boolean paired = !p.getString("code", "").isEmpty(), detect = detecting();
        boolean battery = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()) || p.getBoolean("noBattery", false);
        boolean looking = pairing != null && pairing.state == Pairing.State.SEARCHING;
        flow.set(Sync.up && pairing == null, looking);

        if (pairing != null || !paired || typing) {
            title.setText("Connect your Mac");
            sub.setText("You only do this once.");
        } else if (!detect) {
            title.setText("Almost there");
            sub.setText("Paired with " + name + ".");
        } else if (Sync.up) {
            title.setText("Connected");
            sub.setText("Anything you copy is ready to paste on " + name + ", and the other way round.");
        } else {
            title.setText("Waiting for your Mac");
            sub.setText("It connects by itself when " + name + " is awake and on the same Wi-Fi or hotspot.");
        }

        // rebuilt only when it changes, so taps and typing are never interrupted
        String want = typing ? "type" : pairing != null ? "pair " + pairing.state + pairing.digits + pairing.slow + pairing.macs.size()
                : !paired ? "start" : !detect ? "detect" : !battery ? "battery" : "";
        if (!want.equals(shown)) {
            shown = want;
            step.removeAllViews();
            step.setVisibility(want.isEmpty() ? View.GONE : View.VISIBLE);
            if (typing) typeStep(); else if (pairing != null) pairStep(); else if (!paired) startStep(); else if (!detect) detectStep(); else if (!battery) batteryStep();
        }
        binding = true;
        share.setChecked(getPackageManager().getComponentEnabledSetting(new ComponentName(this, ShareActivity.class)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED);
        notify.setChecked(getSystemService(NotificationManager.class).areNotificationsEnabled());
        binding = false;
        log.setText(Log2.text().isEmpty() ? "Nothing yet." : "Your text is never shown here.\n\n" + Log2.text());
    }

    // ---- the next step
    private void say(int n, String head, String body) {
        if (n > 0) text(step, "Step " + n + " of 3", 14, R.color.accent, true).setPadding(0, 0, 0, dp(4));
        text(step, head, 20, R.color.ink, true);
        text(step, body, 15, R.color.soft, false).setPadding(0, dp(6), 0, 0);
    }
    private void startStep() {
        say(1, "Pair with your Mac", "Open Uniflow Clipboard on your Mac. Both devices need to be on the same Wi-Fi or hotspot.");
        button(step, "Connect to my Mac", true, this::startPairing);
        step.addView(new View(this), new LinearLayout.LayoutParams(1, dp(6)));
    }
    private void pairStep() {
        Runnable stop = () -> { stopPairing(); show(); };
        switch (pairing.state) {
            case SEARCHING:
                say(0, "Looking for your Mac…", pairing.slow ? "Not found yet. On your Mac, click the Uniflow icon in the menu bar and choose Pair a Phone." : "This takes a few seconds.");
                button(step, "Cancel", false, stop);
                break;
            case CHOOSE:
                say(0, "Which Mac is yours?", "More than one is waiting to pair.");
                for (Map.Entry<String, String> m : pairing.macs.entrySet()) button(step, m.getValue(), true, () -> pairing.choose(m.getKey()));
                button(step, "Cancel", false, stop);
                break;
            case CONFIRM:
                say(0, "Is this number on your Mac?", "Check that " + pairing.mac + " shows the same one.");
                TextView n = text(step, pairing.digits.substring(0, 3) + " " + pairing.digits.substring(3), 44, R.color.ink, true);
                n.setGravity(Gravity.CENTER);
                n.setPadding(0, dp(14), 0, 0);
                n.setFontFeatureSettings("tnum");
                button(step, "Yes, it matches", true, pairing::confirm);
                button(step, "No, cancel", false, stop);
                break;
            case WAITING:
                say(0, "Now confirm on your Mac", "Click Connect on " + pairing.mac + ".");
                button(step, "Cancel", false, stop);
                break;
            case FAILED:
                say(0, "That didn't work", pairing.problem);
                button(step, "Try again", true, this::startPairing);
                button(step, "Cancel", false, stop);
                break;
            default:
        }
    }
    private void detectStep() {
        say(2, "Let it notice when you copy", "Android only allows this through Accessibility. Uniflow Clipboard uses it to spot a copy and for nothing else. It does not record your screen.\n\nIn the list, open Uniflow Clipboard and turn it on.");
        button(step, "Open Accessibility settings", true, () -> {
            String me = new ComponentName(this, CopyService.class).flattenToString();
            Bundle a = new Bundle();
            a.putString(":settings:fragment_args_key", me);      // points out our row on most phones
            open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", me).putExtra(":settings:show_fragment_args", a));
        });
        text(step, "If Android says it's a restricted setting, open App settings, tap ⋮ and choose Allow restricted settings. Then come back here.", 14, R.color.soft, false).setPadding(0, dp(16), 0, 0);
        button(step, "App settings", false, () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
    }
    private void batteryStep() {
        say(3, "Keep it running", "Lets Android keep the connection open when the app is closed.");
        button(step, "Allow in the background", true, () -> open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
        button(step, "Skip", false, () -> { Sync.prefs(this).edit().putBoolean("noBattery", true).apply(); show(); });
    }
    private void typeStep() {
        say(0, "Type the pairing code", "On your Mac, open Uniflow Clipboard and choose Show pairing code.");
        EditText e = new EditText(this);
        e.setHint("26 letters and numbers");
        e.setSingleLine();
        e.setTextSize(17);
        e.setTextColor(getColor(R.color.ink));
        e.setHintTextColor(getColor(R.color.soft));
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        e.setBackground(box(R.color.page, 14));
        e.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(16);
        step.addView(e, p);
        TextView bad = text(step, "", 14, R.color.warn, false);
        button(step, "Save", true, () -> {
            String c = e.getText().toString().replace(" ", "").toLowerCase(Locale.ROOT);
            if (c.length() != 26) { bad.setText("The code has 26 letters and numbers. You typed " + c.length() + "."); return; }
            Sync.prefs(this).edit().putString("code", c).remove("host").remove("mac").apply();
            Log2.add("Pairing code saved");
            Sync live = CopyService.sync;
            if (live != null) live.reset();
            typing = false;
            getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(e.getWindowToken(), 0);
            show();
        });
        button(step, "Cancel", false, () -> { typing = false; show(); });
    }

    @Override protected void onResume() {
        super.onResume();
        Log2.onChange = () -> runOnUiThread(this::show);
        Sync.watched = true;
        Sync live = CopyService.sync;
        if (live != null) live.wake();      // check the link now, or look for the Mac at once
        show();
    }
    @Override protected void onPause() { Log2.onChange = null; Sync.watched = false; super.onPause(); }
    @Override protected void onDestroy() { stopPairing(); super.onDestroy(); }
}
