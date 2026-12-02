package com.myriam.sayobridge;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import java.io.InputStream;
import java.lang.reflect.Method;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.util.UUID;

/**
 * Keeps a Bluetooth (SPP) connection to the HC-05 open and forwards every
 * 'D' (pressed) / 'U' (released) byte to the Geode mod at 127.0.0.1:port (UDP).
 */
public class BridgeService extends Service {

    public static final String EXTRA_ADDRESS = "address";
    public static final String EXTRA_PORT = "port";

    private static final UUID SPP_UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");
    private static final String CHANNEL_ID = "sayo_bridge";
    private static final int NOTIF_ID = 1;

    /** UI callback, set by MainActivity while it is visible. */
    public interface Listener {
        void onStatus(String status);
        void onButton(boolean down);
    }

    public static volatile Listener listener;
    public static volatile String lastStatus = "Stopped";
    public static volatile boolean running = false;
    private static volatile String currentAddress = null;

    // ---- on-screen log (last 40 lines) ----
    private static final java.util.ArrayDeque<String> LOG = new java.util.ArrayDeque<>();

    public static void log(String line) {
        String t = new java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                .format(new java.util.Date());
        synchronized (LOG) {
            LOG.addLast(t + "  " + line);
            while (LOG.size() > 40) LOG.removeFirst();
        }
        Listener l = listener;
        if (l != null) l.onStatus(lastStatus);
    }

    public static String getLog() {
        StringBuilder sb = new StringBuilder();
        synchronized (LOG) {
            for (String s : LOG) sb.append(s).append('\n');
        }
        return sb.toString();
    }

    private volatile Thread worker;

    private boolean alive() {
        return running && Thread.currentThread() == worker;
    }
    private volatile BluetoothSocket socket;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        String address = intent.getStringExtra(EXTRA_ADDRESS);
        int port = intent.getIntExtra(EXTRA_PORT, 47800);

        startInForeground();

        if (running && worker != null && address != null && address.equals(currentAddress)) {
            log("Start pressed again - already running, keeping current connection");
            return START_REDELIVER_INTENT;
        }
        currentAddress = address;
        log("Start: device " + address + ", port " + port);

        stopWorker();
        running = true;
        worker = new Thread(() -> runLoop(address, port), "sayo-bridge");
        worker.start();
        return START_REDELIVER_INTENT;
    }

    @Override
    public void onDestroy() {
        running = false;
        currentAddress = null;
        stopWorker();
        log("Stopped by user");
        setStatus("Stopped");
        super.onDestroy();
    }

    private void stopWorker() {
        BluetoothSocket s = socket;
        if (s != null) {
            try { s.close(); } catch (Exception ignored) { }
        }
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }

    // ---------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private void runLoop(String address, int port) {
        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;
        if (adapter == null) {
            setStatus("This device has no Bluetooth");
            return;
        }

        DatagramSocket udp;
        InetAddress local;
        try {
            udp = new DatagramSocket();
            local = InetAddress.getByName("127.0.0.1");
        } catch (Exception e) {
            setStatus("Network error: " + e.getMessage());
            return;
        }

        byte[] one = new byte[1];
        DatagramPacket packet = new DatagramPacket(one, 1, local, port);

        while (alive()) {
            try {
                if (!adapter.isEnabled()) {
                    setStatus("Turn Bluetooth on…");
                    sleep(1500);
                    continue;
                }
                BluetoothDevice device = adapter.getRemoteDevice(address);
                setStatus("Connecting to " + device.getName() + "…");
                // cancelDiscovery() needs BLUETOOTH_SCAN on Android 12+; we never
                // start a scan ourselves, so just skip it if not allowed.
                try { adapter.cancelDiscovery(); } catch (SecurityException ignored) { }

                BluetoothSocket s = connect(device);
                socket = s;
                setStatus("Connected to " + device.getName() + " → port " + port);
                log("CONNECTED");

                one[0] = 'H';
                udp.send(packet);

                InputStream in = s.getInputStream();
                while (alive()) {
                    int b = in.read();
                    if (b < 0) { log("HC-05 closed the connection"); break; }
                    if (b == 'D' || b == 'U') {
                        one[0] = (byte) b;
                        udp.send(packet);
                        Listener l = listener;
                        if (l != null) l.onButton(b == 'D');
                    }
                }
            } catch (Exception e) {
                if (alive()) {
                    log("Connection lost/failed: " + e);
                    setStatus("Disconnected, retrying… (" + e.getMessage() + ")");
                }
            } finally {
                // Never leave jump held down if the connection drops.
                try { one[0] = 'U'; udp.send(packet); } catch (Exception ignored) { }
                BluetoothSocket s = socket;
                socket = null;
                if (s != null) try { s.close(); } catch (Exception ignored) { }
            }
            sleep(2000);
        }
        udp.close();
    }

    /**
     * Tries 3 ways to open the serial (SPP) link, closing every failed socket
     * before the next try so the HC-05 is never left half-connected.
     */
    @SuppressLint("MissingPermission")
    private BluetoothSocket connect(BluetoothDevice device) throws Exception {
        Exception last = null;
        for (int attempt = 0; attempt < 3 && alive(); attempt++) {
            BluetoothSocket s = null;
            try {
                if (attempt == 0) {
                    s = device.createRfcommSocketToServiceRecord(SPP_UUID);
                } else if (attempt == 1) {
                    s = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
                } else {
                    // Some HC-05 clones only accept a direct channel-1 connection.
                    Method m = device.getClass().getMethod("createRfcommSocket", int.class);
                    s = (BluetoothSocket) m.invoke(device, 1);
                }
                socket = s;          // lets Stop abort a connect in progress
                log("Try " + (attempt + 1) + "/3 " + NAMES[attempt] + "...");
                s.connect();
                log("Try " + (attempt + 1) + " OK");
                return s;
            } catch (Exception e) {
                last = e;
                log("Try " + (attempt + 1) + " failed: " + e);
                socket = null;
                if (s != null) {
                    try { s.close(); } catch (Exception ignored) { }
                }
                sleep(400);
            }
        }
        throw last != null ? last : new Exception("stopped");
    }

    private static final String[] NAMES = {"secure", "insecure", "channel 1"};

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    private void setStatus(String status) {
        lastStatus = status;
        Listener l = listener;
        if (l != null) l.onStatus(status);
        updateNotification(status);
    }

    // ---------------------------------------------------------------------

    private Notification buildNotification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(new NotificationChannel(
                        CHANNEL_ID, "Sayo Bridge", NotificationManager.IMPORTANCE_LOW));
            }
            b = new Notification.Builder(this, CHANNEL_ID);
        } else {
            b = new Notification.Builder(this);
        }
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return b.setContentTitle("Sayo Bridge")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentIntent(open)
                .setOngoing(true)
                .build();
    }

    private void startInForeground() {
        Notification n = buildNotification("Starting…");
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE);
        } else {
            startForeground(NOTIF_ID, n);
        }
    }

    private void updateNotification(String text) {
        if (!running) return;
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        try { nm.notify(NOTIF_ID, buildNotification(text)); } catch (Exception ignored) { }
    }
}
