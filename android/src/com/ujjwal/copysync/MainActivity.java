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

/** The only screen: the connection, the next step if there is one, and the options. Made to fit without scrolling. */
public class MainActivity extends Activity {
    private static final Typeface BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final String UPDATED = "03 Jan, 2027";      // change with each release, here and in mac/Window.swift
    private static final String BLUETOOTH = "You can copy texts. Use Wi-Fi or a hotspot for images and files as well.";
    private LinearLayout step, links;
    private FlowView flow;
    private TextView title, sub, log;
    private Switch notify, bluetooth;
    private TextView bluetoothText;
    private View bluetoothRow, bluetoothLine;
    private long asked;                 // when the Mac was last told about Bluetooth
    private boolean inSettings;         // gone to allow Bluetooth there
    private TextView lastText;          // the smaller text of the last option made
    private Pairing pairing;
    private boolean typing, binding;
    private TextView openText;          // the open row in the last card, if any
    private View openArrow;
    private String linked = "none";     // what the connect options were last built for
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
    private Switch option(ViewGroup into, String name, String what) {
        LinearLayout r = row(into), c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        r.addView(c, new LinearLayout.LayoutParams(0, -2, 1));
        text(c, name, 16, R.color.ink, true);
        lastText = text(c, what, 14, R.color.soft, false);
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
    private TextView note(TextView v, int icon, int size) {
        Drawable d = getDrawable(icon).mutate();
        d.setTint(getColor(R.color.accent));
        d.setBounds(0, 0, dp(size), dp(size));
        v.setCompoundDrawablesRelative(d, null, null, null);
        v.setCompoundDrawablePadding(dp(8));
        v.setGravity(Gravity.CENTER_VERTICAL);
        return v;
    }
    /** A row that opens below itself. Opening one closes the other. */
    private TextView drawer(ViewGroup into, String name) {
        LinearLayout r = row(into);
        r.setBackground(touch(null, 0));
        TextView n = text(r, name, 16, R.color.ink, false);
        n.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        ImageView arrow = new ImageView(this);
        arrow.setImageResource(R.drawable.ic_down);
        arrow.setImageTintList(ColorStateList.valueOf(getColor(R.color.soft)));
        r.addView(arrow, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView body = text(into, "", 14, R.color.soft, false);
        body.setPadding(dp(18), 0, dp(18), dp(16));
        body.setVisibility(View.GONE);
        r.setOnClickListener(v -> {
            boolean open = body.getVisibility() == View.GONE;
            if (openText != null) { openText.setVisibility(View.GONE); openArrow.animate().rotation(0); }
            openText = open ? body : null;
            openArrow = open ? arrow : null;
            if (!open) return;
            body.setVisibility(View.VISIBLE);
            arrow.animate().rotation(180);
            body.post(() -> body.requestRectangleOnScreen(new android.graphics.Rect(0, 0, 1, Math.min(body.getHeight(), dp(160)))));
        });
        return body;
    }
    /** A smaller, quieter button. */
    private TextView quiet(ViewGroup into, String s, boolean outlined, Runnable act) {
        TextView v = text(into, s, 15, R.color.accent, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(44));
        v.setPadding(dp(12), 0, dp(12), 0);
        GradientDrawable edge = null;
        if (outlined) { edge = box(R.color.page, 14); edge.setStroke(dp(1), getColor(R.color.line)); }
        v.setBackground(touch(edge, 14));
        v.setOnClickListener(x -> act.run());
        return v;
    }
    private void accessibility() {
        String me = new ComponentName(this, CopyService.class).flattenToString();
        Bundle a = new Bundle();
        a.putString(":settings:fragment_args_key", me);      // points out our row on most phones
        open(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).putExtra(":settings:fragment_args_key", me).putExtra(":settings:show_fragment_args", a));
    }
    /** Makes one word of a paragraph green and tappable. */
    private void link(TextView t, String s, String word, Runnable go) {
        android.text.SpannableString all = new android.text.SpannableString(s);
        int at = s.indexOf(word);
        all.setSpan(new android.text.style.ClickableSpan() {
            @Override public void onClick(View v) { go.run(); }
            @Override public void updateDrawState(android.text.TextPaint p) { p.setColor(getColor(R.color.accent)); p.setFakeBoldText(true); }
        }, at, at + word.length(), 0);
        t.setText(all);
        t.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        t.setHighlightColor(0);
    }
    private void open(Intent i) {
        try { startActivity(i); } catch (ActivityNotFoundException | SecurityException e) { Log2.add("This phone has no page for that"); }
    }

    // ---- the page
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ShareActivity.always(this);
        ScrollView s = new ScrollView(this);
        s.setFitsSystemWindows(true);
        s.setVerticalScrollBarEnabled(false);
        s.setFillViewport(true);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(20), dp(14), dp(20), dp(8));
        s.addView(page);

        text(page, "Uniflow Clipboard", 17, R.color.ink, true);
        text(page, "", 14, R.color.soft, false);
        TextView about = (TextView) page.getChildAt(1);
        about.setText("Copy and paste text, images, files between your Android and Mac");
        about.setMaxLines(1);      // always one line: the letters shrink a little on narrow screens
        about.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(26)));
        about.setGravity(Gravity.CENTER_VERTICAL);
        about.setAutoSizeTextTypeUniformWithConfiguration(dp(8), dp(14), 1, android.util.TypedValue.COMPLEX_UNIT_PX);
        flow = new FlowView(this);
        flow.things = true;
        LinearLayout.LayoutParams f = new LinearLayout.LayoutParams(-1, dp(98));
        f.topMargin = dp(18);
        page.addView(flow, f);
        title = text(page, "", 28, R.color.ink, true);
        title.setPadding(0, dp(12), 0, dp(2));
        title.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        title.setAccessibilityHeading(true);
        sub = text(page, "", 16, R.color.soft, false);
        step = card(page);
        ((LinearLayout.LayoutParams) step.getLayoutParams()).topMargin = dp(16);
        step.setPadding(dp(20), dp(16), dp(20), dp(10));
        links = new LinearLayout(this);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(14);
        page.addView(links, lp);

        note(text(page, "Data is never stored on a server. Ensure devices are on the same network or connected via Bluetooth.", 14, R.color.soft, false), R.drawable.ic_info, 18)
                .setPadding(dp(4), dp(14), 0, dp(6));

        LinearLayout c = card(page);
        notify = option(c, "Tell me when a file arrives", "Shows a notification you can tap to open the file.");
        notify.setOnCheckedChangeListener((v, on) -> { if (!binding) askToNotify(); });
        if (Near.offered(this)) {
            bluetooth = option(c, "Use Bluetooth when Wi-Fi isn't available", BLUETOOTH);
            bluetoothText = text((ViewGroup) lastText.getParent(), "", 14, R.color.accent, true);
            bluetoothText.setPadding(0, dp(6), 0, dp(4));
            bluetoothText.setOnClickListener(v -> bluetoothTap());
            bluetoothRow = c.getChildAt(c.getChildCount() - 1);
            bluetoothLine = c.getChildAt(c.getChildCount() - 2);
            bluetooth.setOnCheckedChangeListener((v, on) -> { if (!binding) setBluetooth(on); });
        }

        log = drawer(c, "Recent activity");
        link(drawer(c, "Other apps not opening?"), "Some high-security apps, like banking apps, may not open due to Uniflow. To fix this, disable Uniflow Clipboard under Accessibility ↗ in Settings. You can also set up an accessibility shortcut like volume buttons to quickly toggle Uniflow on or off.", "Accessibility ↗", this::accessibility);
        page.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));      // keeps the last lines at the bottom

        TextView by = text(page, "Built by Ujjwal ↗", 15, R.color.accent, true);
        LinearLayout.LayoutParams bp = (LinearLayout.LayoutParams) by.getLayoutParams();
        bp.width = -2;
        bp.gravity = Gravity.CENTER_HORIZONTAL;
        bp.topMargin = dp(8);
        by.setMinHeight(dp(34));
        by.setGravity(Gravity.CENTER);
        by.setPadding(dp(14), 0, dp(14), 0);
        by.setBackground(touch(null, 14));
        by.setContentDescription("Built by Ujjwal. Opens ujjwalsaxena.com");
        by.setOnClickListener(v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://ujjwalsaxena.com"))));
        float small = getResources().getConfiguration().screenWidthDp < 390 ? 10.5f : 12;      // one line on narrow phones too
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER);
        page.addView(foot, new LinearLayout.LayoutParams(-1, -2));
        TextView code = text(foot, "v" + version() + " ↗", small, R.color.accent, true);
        code.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
        code.setMinHeight(dp(30));
        code.setGravity(Gravity.CENTER);
        code.setPadding(dp(6), 0, dp(5), 0);
        code.setBackground(touch(null, 12));
        code.setContentDescription("Version " + version() + ". Opens GitHub");
        code.setOnClickListener(v -> open(new Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ujjwalsaxena03/uniflow-clipboard"))));
        text(foot, "• last updated: " + UPDATED + " • private and encrypted", small, R.color.soft, false).setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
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
    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == 2 && Near.allowed(this)) { setBluetooth(true); return; }
        show();
    }

    private void setBluetooth(boolean on) {
        SharedPreferences p = Sync.prefs(this);
        if (on && !Near.allowed(this)) {
            int asked = p.getInt("askedBluetooth", 0);
            if (asked < 2) {
                p.edit().putInt("askedBluetooth", asked + 1).apply();
                requestPermissions(Near.PERMISSIONS, 2);
            } else {
                inSettings = true;
                open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            }
            show();      // off until it is allowed
            return;
        }
        p.edit().putBoolean("bluetooth", on).putBoolean("tellBluetooth", true).apply();
        Sync.settle(this);
        Sync live = CopyService.sync;
        if (live != null) {
            live.tellBluetooth();
            asked = android.os.SystemClock.elapsedRealtime();
            title.postDelayed(this::show, 4100);
            if (!on && Sync.near) title.postDelayed(live::reset, 500); else live.wake();      // after the Mac has been told
        }
        if (on && !Near.radioOn(this)) radio();
        show();
    }
    /** Android asks the person; an app can't turn Bluetooth on by itself. */
    private void radio() { open(new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)); }

    /** The next step of the one-time setup, or null once Bluetooth is ready or if it was turned off after that. */
    private String bluetoothNext() {
        SharedPreferences p = Sync.prefs(this);
        boolean done = p.getBoolean("bluetoothDone", false);
        if (!Near.wanted(this)) return done ? null : "One-time setup needed over Wi-Fi. Set up now ›";
        if (!Near.radioOn(this)) return "Turn on Bluetooth on your phone ›";
        switch (p.getString("macBluetooth", "")) {
            case "ready": return null;
            case "ask": return "Now click Allow on your Mac";
            case "denied": return "On your Mac, allow Uniflow in System Settings → Privacy & Security → Bluetooth";
            case "off": return "Turn on Bluetooth on your Mac";
            case "switch": return "Turn on Bluetooth in Uniflow on your Mac";
            default:
                if (!Sync.up || Sync.near) return "Turn on Bluetooth in Uniflow on your Mac";
                // the Mac answers at once, unless its version doesn't know about Bluetooth
                return android.os.SystemClock.elapsedRealtime() - asked < 4000 ? "Now check your Mac" : "Update Uniflow on your Mac to use this";
        }
    }
    private void bluetoothStatus() {
        SharedPreferences p = Sync.prefs(this);
        Sync.settle(this);
        String next = bluetoothNext();
        bluetoothText.setVisibility(next == null ? View.GONE : View.VISIBLE);
        if (next != null && !next.contentEquals(bluetoothText.getText())) bluetoothText.setText(next);
        if (!Sync.watched || !p.getBoolean("bluetoothNews", false)) return;
        p.edit().remove("bluetoothNews").apply();
        android.widget.Toast.makeText(this, "You're all set. You can now copy texts without Wi-Fi.", android.widget.Toast.LENGTH_LONG).show();
    }
    private void bluetoothTap() {
        if (!Near.wanted(this)) setBluetooth(true); else if (!Near.radioOn(this)) radio(); else setBluetooth(true);
    }

    private void startPairing() {
        typing = false;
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
        boolean near = Near.wanted(this), radio = near && Near.radioOn(this);
        flow.set(Sync.up && pairing == null, looking);

        if (pairing != null || !paired || typing) {
            title.setText("Connect your Mac");
            sub.setText("You only do this once.");
        } else if (!detect) {
            title.setText("Almost there");
            sub.setText("Paired with " + name + ".");
        } else if (Sync.up && Sync.near) {
            title.setText("Connected over Bluetooth");
            sub.setText("You can copy texts. For images and files, connect both devices to the same Wi-Fi or hotspot.");
        } else if (Sync.up) {
            title.setText("Connected");
            sub.setText("Anything you copy is ready to paste on " + name + ", and the other way round.");
        } else {
            title.setText("Waiting for your Mac");
            sub.setText(!near ? "It connects by itself when " + name + " is awake and on the same Wi-Fi or hotspot."
                    : radio && !p.getString("macBluetooth", "").equals("ready") ? "Connect both to the same Wi-Fi or hotspot, or turn on Bluetooth in Uniflow on " + name + " too."
                    : radio ? "Connect both to the same Wi-Fi or hotspot, or keep " + name + " awake and nearby for Bluetooth."
                    : "Connect both to the same Wi-Fi or hotspot, or turn on Bluetooth to copy texts.");
        }

        // rebuilt only when it changes, so taps and typing are never interrupted
        String want = typing ? "type" : pairing != null ? "pair " + pairing.state + pairing.digits + pairing.slow + pairing.macs.size()
                : !paired ? "start" : !detect ? "detect" : !battery ? "battery"
                : Sync.up && !Sync.near && Near.offered(this) && !near && !p.getBoolean("bluetoothAsked", false) ? "bluetooth" : "";
        if (!want.equals(shown)) {
            shown = want;
            step.removeAllViews();
            step.setVisibility(want.isEmpty() ? View.GONE : View.VISIBLE);
            if (!want.isEmpty() && openText != null) {      // so the next step fits on the screen
                openText.setVisibility(View.GONE);
                openArrow.setRotation(0);
                openText = null;
            }
            if (typing) typeStep(); else if (pairing != null) pairStep(); else if (!paired) startStep(); else if (!detect) detectStep(); else if (!battery) batteryStep(); else if (want.equals("bluetooth")) bluetoothStep();
            if (bluetoothRow != null) {      // the card asks the same
                bluetoothRow.setVisibility(want.equals("bluetooth") ? View.GONE : View.VISIBLE);
                bluetoothLine.setVisibility(bluetoothRow.getVisibility());
            }
        }
        // ways to connect, only when they help
        String ways = !want.isEmpty() ? "" : Sync.up ? "other" : near && !radio ? "radio" : "again";
        if (!ways.equals(linked)) {
            linked = ways;
            links.removeAllViews();
            links.setVisibility(ways.isEmpty() ? View.GONE : View.VISIBLE);
            if (ways.equals("other")) {
                TextView o = quiet(links, "Connect to a different Mac", false, this::startPairing);
                o.setLayoutParams(new LinearLayout.LayoutParams(-2, -2));
                o.setPadding(dp(4), 0, dp(8), 0);
            } else if (ways.equals("radio")) {
                quiet(links, "Turn on Bluetooth", true, this::radio).setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
            } else if (ways.equals("again")) {
                quiet(links, "Connect again", true, this::startPairing).setLayoutParams(new LinearLayout.LayoutParams(0, -1, 1));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(0, -1, 1);
                tp.leftMargin = dp(10);
                quiet(links, "Type pairing code", true, this::typeCode).setLayoutParams(tp);
            }
        }
        binding = true;
        notify.setChecked(getSystemService(NotificationManager.class).areNotificationsEnabled());
        if (bluetooth != null) { bluetooth.setChecked(near); bluetoothStatus(); }
        binding = false;
        String events = Log2.text();
        android.text.SpannableString all = new android.text.SpannableString("Shows today's activity only.\n\n" + (events.isEmpty() ? "Nothing yet." : events));
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\([^)\\n]*\\)").matcher(all);
        while (m.find()) all.setSpan(new android.text.style.RelativeSizeSpan(.85f), m.start(), m.end(), 0);
        log.setText(all);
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
        button(step, "Type pairing code", false, this::typeCode);
    }
    private void typeCode() { stopPairing(); typing = true; show(); }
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
        button(step, "Open Accessibility settings", true, this::accessibility);
        text(step, "If Android says it's a restricted setting, open App settings, tap ⋮ and choose Allow restricted settings. Then come back here.", 14, R.color.soft, false).setPadding(0, dp(16), 0, 0);
        button(step, "App settings", false, () -> open(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()))));
    }
    private void batteryStep() {
        say(3, "Keep it running", "Lets Android keep the connection open when the app is closed.");
        button(step, "Allow in the background", true, () -> open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
        button(step, "Skip", false, () -> { Sync.prefs(this).edit().putBoolean("noBattery", true).apply(); show(); });
    }
    /** Asked once, while there is Wi-Fi, because that is the easy time to set it up. */
    private void bluetoothStep() {
        say(0, "Want it to work without Wi-Fi too?", "Set up Bluetooth now, and you can still copy texts when there's no Wi-Fi, like on a flight. It's easiest to do while you're on Wi-Fi.");
        button(step, "Set up Bluetooth", true, () -> { Sync.prefs(this).edit().putBoolean("bluetoothAsked", true).apply(); setBluetooth(true); });
        button(step, "Skip for now", false, () -> { Sync.prefs(this).edit().putBoolean("bluetoothAsked", true).apply(); show(); });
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
            Sync.newCode(this, c).remove("host").remove("mac").apply();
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
        if (inSettings && Near.allowed(this)) setBluetooth(true);
        inSettings = false;
        if (live != null) live.wake();      // check the link now, or look for the Mac at once
        show();
    }
    @Override protected void onPause() { Log2.onChange = null; Sync.watched = false; super.onPause(); }
    @Override protected void onDestroy() { stopPairing(); super.onDestroy(); }
}
