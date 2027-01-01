package com.ujjwal.copysync;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;

/** Images on their way through the clipboard. Other apps can read only the one they are given. */
public class Images extends ContentProvider {
    static final long MAX = 50_000_000;
    private static final String NAME = "in-[0-9a-f-]{36}";

    private static File dir(Context c) {
        File d = new File(c.getCacheDir(), "images");
        d.mkdirs();
        return d;
    }

    static File create(Context c, String kind) { return new File(dir(c), kind + "-" + UUID.randomUUID()); }

    static Uri uri(File f) { return Uri.parse("content://com.ujjwal.copysync.images/" + f.getName()); }

    /** Deletes earlier images from the Mac. */
    static void keepOnly(Context c, File keep) {
        File[] all = dir(c).listFiles();
        if (all != null) for (File f : all) if (f.getName().startsWith("in-") && !f.equals(keep)) f.delete();
    }

    /** Deletes images left over if the app was stopped while sending. */
    static void clearUnsent(Context c) {
        File[] all = dir(c).listFiles();
        if (all != null) for (File f : all) if (f.getName().startsWith("out-")) f.delete();
    }

    /** Returns the size, or -1 if it is over the limit. */
    static long copy(InputStream in, File to, long limit) throws IOException {
        if (in == null) throw new IOException("nothing to read");
        long n = 0;
        try (OutputStream o = new FileOutputStream(to)) {
            byte[] b = new byte[65536];
            for (int r; (r = in.read(b)) != -1; ) {
                if ((n += r) > limit) return -1;
                o.write(b, 0, r);
            }
        }
        return n;
    }

    private File file(Uri u) {
        String n = u.getLastPathSegment();
        return n != null && n.matches(NAME) ? new File(dir(getContext()), n) : null;
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri u) { return "image/png"; }

    @Override public ParcelFileDescriptor openFile(Uri u, String mode) throws FileNotFoundException {
        File f = file(u);
        if (f == null || !"r".equals(mode)) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri u, String[] cols, String s, String[] a, String o) {
        File f = file(u);
        String[] c = cols != null ? cols : new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor r = new MatrixCursor(c);
        if (f == null || !f.exists()) return r;
        Object[] row = new Object[c.length];
        for (int i = 0; i < c.length; i++) {
            if (c[i].equals(OpenableColumns.DISPLAY_NAME)) row[i] = "Image from Mac.png";
            else if (c[i].equals(OpenableColumns.SIZE)) row[i] = f.length();
        }
        r.addRow(row);
        return r;
    }

    @Override public Uri insert(Uri u, ContentValues v) { return null; }
    @Override public int delete(Uri u, String s, String[] a) { return 0; }
    @Override public int update(Uri u, ContentValues v, String s, String[] a) { return 0; }
}
