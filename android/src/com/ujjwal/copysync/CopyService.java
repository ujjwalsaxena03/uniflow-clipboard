package com.ujjwal.copysync;

import android.accessibilityservice.AccessibilityService;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.PixelFormat;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Android only lets the focused app read the clipboard. When something looks like a copy, this
 * puts up an invisible 1-pixel window, takes focus for a moment, reads the clip and removes it.
 */
public class CopyService extends AccessibilityService {
    private final Handler ui = new Handler(Looper.getMainLooper());
    static volatile Sync sync;
    private static CopyService owner;
    private BroadcastReceiver screen;
    private ConnectivityManager.NetworkCallback nets;
    private long ownPopupUntil;
    private WindowManager wm;
    private ClipboardManager cm;
    private View probe;
    private int popupId = -1, lates;
    private final Map<Integer, long[]> asked = new HashMap<>();   // other system windows: times asked, and when last
    private long lastClip = -1, lastLook;
    private String why = "";
    private int tries;
    private final Runnable recheck = () -> { if (popupId == -1) checkPopup(); };
    private final Runnable look = () -> look(true);
    private final Runnable late = () -> { if (probe == null) look(false); };

    @Override protected void onServiceConnected() {
        // Android can connect the service again without ending it first, for example during an update.
        // Two running at once would keep taking the connection from each other.
        if (owner != null) owner.shutDown();
        owner = this;
        ShareActivity.always(this);
        wm = getSystemService(WindowManager.class);
        cm = getSystemService(ClipboardManager.class);
        sync = new Sync(getApplicationContext(), () -> ownPopupUntil = SystemClock.uptimeMillis() + 1000);
        screen = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { Sync s = sync; if (s != null) s.wake(); Log2.changed(); }
        };
        IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
        f.addAction(Intent.ACTION_USER_PRESENT);
        f.addAction(android.bluetooth.BluetoothAdapter.ACTION_STATE_CHANGED);
        registerReceiver(screen, f);
        nets = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network n) { Sync s = sync; if (s != null) s.wake(); }
            @Override public void onLost(Network n) { Sync s = sync; if (s != null) s.wake(); }
        };
        getSystemService(ConnectivityManager.class).registerNetworkCallback(new NetworkRequest.Builder().build(), nets);
        Log2.add("Copy detection is on");
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {
        switch (e.getEventType()) {
            case AccessibilityEvent.TYPE_VIEW_CLICKED:
                if (isCopyLabel(e.getContentDescription())) { trigger("button", 150)   /* let the app write the clip first */; return; }
                for (CharSequence t : e.getText()) if (isCopyLabel(t)) { trigger("button", 150)   /* let the app write the clip first */; return; }
                break;
            case AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED:
                // a second copy while the popup is still up only changes its contents;
                // it also animates for a moment after a copy, which is not a new copy
                if (popupId == -1 || e.getWindowId() != popupId) break;
                long since = SystemClock.uptimeMillis() - lastLook;
                if (since > 800) { lates = 0; popup(); }
                else if (lates < 1 && !ui.hasCallbacks(late)) {
                    // or it was a new copy, on a slow phone, so look once more when it is quiet
                    lates++;
                    ui.postDelayed(late, 850 - since);
                }
                break;
            default:
                checkPopup();
                // a new window is often announced before its contents can be read, so look again
                ui.removeCallbacks(recheck);
                if (popupId == -1) for (int ms : new int[] {100, 300, 700, 1400}) ui.postDelayed(recheck, ms);
        }
    }

    private static boolean isCopyLabel(CharSequence c) {
        if (c == null || c.length() > 30) return false;
        String s = c.toString().trim().toLowerCase(Locale.ROOT);
        return s.equals("copy") || s.equals("cut") || s.startsWith("copy ") || s.equals("copied");
    }

    /**
     * Looks for the system's "copied" popup by its fixed id, so this works in every language.
     * Asking a window for its contents is slow while it animates, so each one is asked a few times
     * and then only now and again. The popup is then recognised by its window number.
     */
    private void checkPopup() {
        Set<Integer> open = new HashSet<>();
        for (AccessibilityWindowInfo w : getWindows()) {
            int id = w.getId();
            open.add(id);
            if (popupId != -1 || w.getType() != AccessibilityWindowInfo.TYPE_SYSTEM) continue;
            long now = SystemClock.uptimeMillis();
            long[] a = asked.computeIfAbsent(id, k -> new long[2]);
            if (a[0] >= 5 && now - a[1] < 2000) continue;   // probably not the popup, but never given up for good
            AccessibilityNodeInfo r = w.getRoot();
            if (r == null || r.getChildCount() == 0) continue;   // not ready yet
            if ("com.android.systemui".contentEquals(r.getPackageName() == null ? "" : r.getPackageName())
                    && !r.findAccessibilityNodeInfosByViewId("com.android.systemui:id/clipboard_ui").isEmpty()) {
                popupId = id;
                popup();
            } else {
                a[0]++;
                a[1] = now;
            }
        }
        asked.keySet().retainAll(open);
        if (!open.contains(popupId)) popupId = -1;
    }

    private void popup() {
        long now = SystemClock.uptimeMillis();
        if (now >= ownPopupUntil) { trigger("popup", 0); return; }
        // right after something arrives from the Mac the popup is ours, but a copy made in that moment looks the same
        ui.removeCallbacks(late);
        ui.postDelayed(late, ownPopupUntil - now + 50);
    }

    private void trigger(String reason, int delay) {
        if (probe != null) return;
        why = reason;
        tries = 0;
        ui.removeCallbacks(look);
        ui.postDelayed(look, delay);
    }

    private void look(boolean retry) {
        if (probe != null) return;
        lastLook = SystemClock.uptimeMillis();
        View v = new View(this) {
            @Override public void onWindowFocusChanged(boolean focused) {
                if (focused && probe == this) { boolean got = read(); close(this); if (!got && retry) ui.postDelayed(() -> look(false), 400); }
            }
        };
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(1, 1,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                // focusable, but leaves the other app's keyboard alone
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.setTitle("CopySyncProbe");
        probe = v;
        try { wm.addView(v, lp); } catch (RuntimeException ex) { probe = null; Log2.add("MISSED: could not open the window"); return; }
        // never hold on to focus: while this window has it, the other app does not
        ui.postDelayed(() -> {
            if (probe != v) return;
            close(v);
            if (tries++ < 3) ui.postDelayed(() -> look(retry), 250);
            else Log2.add("MISSED: no focus (" + why + ")");
        }, 500);
    }

    private void close(View v) {
        if (probe != v) return;
        probe = null;
        wm.removeView(v);
    }

    /** False if there was nothing new to read. */
    private boolean read() {
        ClipDescription d = cm.getPrimaryClipDescription();
        if (d == null || d.getTimestamp() == lastClip) return false;
        long stamp = d.getTimestamp();
        if (Sync.FROM_MAC.contentEquals(d.getLabel() == null ? "" : d.getLabel())) { lastClip = stamp; return true; }
        if (d.getExtras() != null && d.getExtras().getBoolean("android.content.extra.IS_SENSITIVE")) {
            lastClip = stamp;
            Log2.add("Skipped: marked as sensitive");
            return true;
        }
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return false;
        lastClip = stamp;
        String after = " (" + why + ", " + (System.currentTimeMillis() - stamp) + " ms after copy)";
        Uri uri = clip.getItemAt(0).getUri();
        if (uri != null && "content".equals(uri.getScheme())) {
            String type = d.hasMimeType("image/*") ? "image/" : getContentResolver().getType(uri);
            if (type != null && type.startsWith("image/")) {
                Log2.add("CAUGHT an image" + after);
                sync.offerImage(uri);
                return true;
            }
        }
        CharSequence t = clip.getItemAt(0).getText();
        if (t == null || t.length() == 0) { Log2.add("Skipped: not text or an image"); return true; }
        String text = t.toString();
        Log2.add("CAUGHT " + text.length() + " characters" + after);
        sync.offer(text);
        return true;
    }

    @Override public void onInterrupt() { }

    private void shutDown() {
        if (owner != this) return;
        owner = null;
        ui.removeCallbacksAndMessages(null);
        if (probe != null) close(probe);
        unregisterReceiver(screen);
        getSystemService(ConnectivityManager.class).unregisterNetworkCallback(nets);
        sync.stop();
        sync = null;
        popupId = -1;
        asked.clear();
        Log2.add("Copy detection is off");
    }

    @Override public void onDestroy() {
        shutDown();
        super.onDestroy();
    }
}
