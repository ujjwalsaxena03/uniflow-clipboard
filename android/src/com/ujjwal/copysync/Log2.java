package com.ujjwal.copysync;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Recent events for the screen and logcat. Never pass clipboard contents here. */
final class Log2 {
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    static volatile Runnable onChange;

    static void add(String m) {
        android.util.Log.i("CopySync", m);
        synchronized (lines) {
            lines.addFirst(new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date()) + "  " + m);
            while (lines.size() > 60) lines.removeLast();
        }
        changed();
    }

    static void changed() {
        Runnable r = onChange;
        if (r != null) r.run();
    }

    static String text() {
        synchronized (lines) { return String.join("\n", lines); }
    }
}
