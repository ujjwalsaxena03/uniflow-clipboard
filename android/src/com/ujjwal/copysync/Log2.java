package com.ujjwal.copysync;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Today's events for the screen, and logcat. Never pass clipboard contents here. */
final class Log2 {
    private static final ArrayDeque<String[]> lines = new ArrayDeque<>();
    static volatile Runnable onChange;

    private static String now(String f) { return new SimpleDateFormat(f, Locale.US).format(new Date()); }

    static void add(String m) {
        android.util.Log.i("CopySync", m);
        synchronized (lines) {
            lines.addFirst(new String[] {now("yyyy-MM-dd"), now("HH:mm") + "  ", m});
            while (lines.size() > 200) lines.removeLast();
        }
        changed();
    }

    static void changed() {
        Runnable r = onChange;
        if (r != null) r.run();
    }

    /** " (98 KB)", " (2.1 MB)" or " (330 characters)", from the numbers in the event. */
    private static String size(String m) {
        java.util.regex.Matcher kb = java.util.regex.Pattern.compile("\\((\\d+) KB\\)").matcher(m), n = java.util.regex.Pattern.compile("(\\d+) characters").matcher(m);
        if (kb.find()) {
            long k = Long.parseLong(kb.group(1));
            return k < 1 ? " (under 1 KB)" : k < 1000 ? " (" + k + " KB)" : String.format(Locale.US, k < 1024000 ? " (%.1f MB)" : " (%.1f GB)", k < 1024000 ? k / 1024.0 : k / 1048576.0);
        }
        return !n.find() ? "" : n.group(1).equals("1") ? " (1 character)" : " (" + n.group(1) + " characters)";
    }

    /** The same event in everyday words, or null if it only matters for finding faults. */
    private static String plain(String m) {
        if (m.startsWith("CAUGHT") || m.startsWith("Kept the newer")) return null;
        if (m.startsWith("Copy detection is on")) return "Uniflow is on";
        if (m.startsWith("Copy detection is off")) return "Uniflow was turned off";
        if (m.startsWith("MISSED")) return "Missed a copy. Please copy it again";
        if (m.startsWith("Waiting for your Mac")) return "Will send when your Mac connects";
        if (m.startsWith("Skipped: marked")) return "Not sent: marked as private";
        if (m.startsWith("Skipped: not text")) return "Not sent: not text or an image";
        if (m.startsWith("SENT an image")) return "Sent an image to your Mac" + size(m);
        if (m.startsWith("SENT") && m.contains("characters")) return "Sent text to your Mac" + size(m);
        if (m.startsWith("SENT")) return "Sent" + m.substring(4).replaceAll(" \\(.*?\\)", "") + size(m);
        if (m.startsWith("RECEIVED an image")) return "Got an image from your Mac" + size(m);
        if (m.startsWith("RECEIVED a file")) return "Got a file from your Mac" + size(m);
        if (m.startsWith("RECEIVED")) return "Got text from your Mac" + size(m);
        if (m.startsWith("FAILED to share: ")) return "File not sent: " + m.substring(17);
        if (m.startsWith("FAILED: the image")) return "Couldn't send the image";
        if (m.startsWith("FAILED: not enough space")) return "Not enough space for a file from your Mac";
        if (m.startsWith("Could not")) return "Couldn't" + m.substring(9);
        return m;
    }

    static String text() {
        String today = now("yyyy-MM-dd");
        StringBuilder s = new StringBuilder();
        synchronized (lines) {
            lines.removeIf(l -> !l[0].equals(today));
            for (String[] l : lines) {
                String m = plain(l[2]);
                if (m != null) s.append(s.length() > 0 ? "\n" : "").append(l[1]).append(m);
            }
        }
        return s.toString();
    }
}
