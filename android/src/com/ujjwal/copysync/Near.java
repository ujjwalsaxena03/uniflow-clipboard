package com.ujjwal.copysync;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.BluetoothSocket;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanFilter;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/** Finds the Mac over Bluetooth, for text only, when there is no Wi-Fi. The steps are described in mac/Bluetooth.swift. */
final class Near {
    static final String[] PERMISSIONS = {"android.permission.BLUETOOTH_SCAN", "android.permission.BLUETOOTH_CONNECT"};

    private Near() { }

    /** Android 12 and newer. Before that, looking for Bluetooth devices needs access to the location. */
    static boolean offered(Context c) {
        return Build.VERSION.SDK_INT >= 31 && c.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE);
    }
    static boolean allowed(Context c) {
        for (String p : PERMISSIONS) if (c.checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }
    /** The switch in the app, which also needs Android's permission. */
    static boolean wanted(Context c) { return offered(c) && Sync.prefs(c).getBoolean("bluetooth", false) && allowed(c); }

    private static BluetoothAdapter adapter(Context c) {
        BluetoothManager m = c.getSystemService(BluetoothManager.class);
        return m == null ? null : m.getAdapter();
    }
    static boolean radioOn(Context c) {
        BluetoothAdapter a = adapter(c);
        return a != null && a.isEnabled();
    }

    /** Connects to the Mac if it is close enough, or returns null. Blocking. */
    static Channel connect(Context ctx, String code, BooleanSupplier go) {
        BluetoothGatt gatt = null;
        BluetoothSocket s = null;
        try {
            if (!wanted(ctx) || !radioOn(ctx)) return null;
            byte[] psk = MessageDigest.getInstance("SHA-256").digest(("copysync-v1:" + code).getBytes(StandardCharsets.UTF_8));
            Mac h = Mac.getInstance("HmacSHA256");
            h.init(new SecretKeySpec(psk, "HmacSHA256"));
            ByteBuffer b = ByteBuffer.wrap(h.doFinal("bluetooth-v1".getBytes(StandardCharsets.UTF_8)));
            UUID service = new UUID(b.getLong(), b.getLong()), number = new UUID(b.getLong(), b.getLong());

            BluetoothDevice mac = find(adapter(ctx), service, go);
            if (mac == null) return null;
            CompletableFuture<Integer> psm = new CompletableFuture<>();
            gatt = mac.connectGatt(ctx, false, new Reader(service, number, psm), BluetoothDevice.TRANSPORT_LE);
            if (gatt == null) return null;
            s = mac.createInsecureL2capChannel(wait(psm, 24, go));      // what it carries is encrypted by Channel
            BluetoothSocket sock = s;
            BluetoothGatt g = gatt;
            return Channel.near(sock, () -> {
                try { sock.close(); } catch (IOException ignored) { }
                g.close();
            }, code, go);
        } catch (Exception e) {
            android.util.Log.i("CopySync", "Bluetooth: " + e);
            if (s != null) try { s.close(); } catch (IOException ignored) { }
            if (gatt != null) try { gatt.close(); } catch (SecurityException ignored) { }
            return null;
        }
    }

    private static BluetoothDevice find(BluetoothAdapter a, UUID service, BooleanSupplier go) throws Exception {
        BluetoothLeScanner scanner = a.getBluetoothLeScanner();
        if (scanner == null) return null;
        CompletableFuture<BluetoothDevice> found = new CompletableFuture<>();
        ScanCallback cb = new ScanCallback() {
            @Override public void onScanResult(int type, ScanResult r) { found.complete(r.getDevice()); }
            @Override public void onScanFailed(int error) { found.completeExceptionally(new IOException("search failed " + error)); }
        };
        scanner.startScan(Collections.singletonList(new ScanFilter.Builder().setServiceUuid(new ParcelUuid(service)).build()),
                new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        try {
            return wait(found, 16, go);
        } catch (TimeoutException e) {
            return null;
        } finally {
            if (a.isEnabled()) scanner.stopScan(cb);
        }
    }

    /** Waits that many half seconds, or until go says it is not needed any more. */
    private static <T> T wait(CompletableFuture<T> f, int halves, BooleanSupplier go) throws Exception {
        for (int i = 0; i < halves && go.getAsBoolean(); i++) {
            try { return f.get(500, TimeUnit.MILLISECONDS); } catch (TimeoutException e) { /* keep waiting */ }
        }
        throw new TimeoutException();
    }

    /** Reads the channel number the Mac is listening on. */
    private static final class Reader extends BluetoothGattCallback {
        private final UUID service, number;
        private final CompletableFuture<Integer> psm;
        Reader(UUID service, UUID number, CompletableFuture<Integer> psm) { this.service = service; this.number = number; this.psm = psm; }

        private void fail(String why) { psm.completeExceptionally(new IOException(why)); }

        @Override public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            try {
                if (state == BluetoothProfile.STATE_CONNECTED) { if (!g.discoverServices()) fail("no services"); }
                else if (state == BluetoothProfile.STATE_DISCONNECTED) fail("disconnected " + status);
            } catch (SecurityException e) { fail("not allowed"); }
        }
        @Override public void onServicesDiscovered(BluetoothGatt g, int status) {
            try {
                BluetoothGattService s = g.getService(service);
                BluetoothGattCharacteristic c = s == null ? null : s.getCharacteristic(number);
                if (c == null || !g.readCharacteristic(c)) fail("not the Mac " + status);
            } catch (SecurityException e) { fail("not allowed"); }
        }
        private void got(byte[] v, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS || v == null || v.length != 2) fail("unreadable " + status);
            else psm.complete(ByteBuffer.wrap(v).getShort() & 0xFFFF);
        }
        @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v, int status) { got(v, status); }      // Android 13 and newer
        @Deprecated @Override public void onCharacteristicRead(BluetoothGatt g, BluetoothGattCharacteristic c, int status) { got(c.getValue(), status); }
    }
}
