package com.myriam.sayobridge;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Toast;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity implements BridgeService.Listener {

    private static final int REQ_PERMS = 1;

    private Spinner deviceSpinner;
    private EditText portInput;
    private TextView statusText;
    private TextView buttonText;
    private TextView logText;
    private final List<String> addresses = new ArrayList<>();
    private SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("sayo", MODE_PRIVATE);
        setContentView(buildUi());
        requestNeededPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        BridgeService.listener = this;
        onStatus(BridgeService.lastStatus);
        loadPairedDevices();
    }

    @Override
    protected void onPause() {
        BridgeService.listener = null;
        super.onPause();
    }

    // ---------------------------------------------------------------- UI

    private ScrollView buildUi() {
        int pad = dp(20);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);
        root.setBackgroundColor(Color.rgb(18, 18, 28));

        TextView title = text("Sayo Bridge", 26, Color.WHITE);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        root.addView(text("HC-05 button → Geometry Dash (Sayo Button mod)", 14, Color.LTGRAY));

        root.addView(space());
        root.addView(text("1. Paired device (pair the HC-05 in Bluetooth settings first, PIN 1234)", 14, Color.WHITE));
        deviceSpinner = new Spinner(this);
        root.addView(deviceSpinner, matchWrap());

        root.addView(space());
        root.addView(text("2. Port (must match the mod setting)", 14, Color.WHITE));
        portInput = new EditText(this);
        portInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        portInput.setTextColor(Color.WHITE);
        portInput.setText(String.valueOf(prefs.getInt("port", 47800)));
        root.addView(portInput, matchWrap());

        root.addView(space());
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        Button start = new Button(this);
        start.setText("Start");
        start.setOnClickListener(v -> startBridge());
        Button stop = new Button(this);
        stop.setText("Stop");
        stop.setOnClickListener(v -> stopService(new Intent(this, BridgeService.class)));
        Button refresh = new Button(this);
        refresh.setText("Refresh");
        refresh.setOnClickListener(v -> loadPairedDevices());
        LinearLayout.LayoutParams w = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        row.addView(start, w);
        row.addView(stop, new LinearLayout.LayoutParams(w));
        row.addView(refresh, new LinearLayout.LayoutParams(w));
        root.addView(row, matchWrap());

        root.addView(space());
        statusText = text("Stopped", 15, Color.rgb(140, 200, 255));
        root.addView(statusText);

        root.addView(space());
        buttonText = text("BUTTON: up", 32, Color.GRAY);
        buttonText.setGravity(Gravity.CENTER);
        buttonText.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(buttonText, matchWrap());

        root.addView(space());
        root.addView(text("3. Open Geometry Dash through the Geode launcher. "
                + "Leave this app running in the background.", 14, Color.LTGRAY));

        root.addView(space());
        LinearLayout logRow = new LinearLayout(this);
        logRow.setOrientation(LinearLayout.HORIZONTAL);
        TextView logTitle = text("Log", 16, Color.WHITE);
        logTitle.setTypeface(Typeface.DEFAULT_BOLD);
        logRow.addView(logTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button copy = new Button(this);
        copy.setText("Copy log");
        copy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("Sayo Bridge log", BridgeService.getLog()));
            Toast.makeText(this, "Log copied", Toast.LENGTH_SHORT).show();
        });
        logRow.addView(copy);
        root.addView(logRow, matchWrap());

        logText = text("", 12, Color.rgb(200, 200, 200));
        logText.setTypeface(Typeface.MONOSPACE);
        logText.setTextIsSelectable(true);
        logText.setBackgroundColor(Color.rgb(30, 30, 44));
        logText.setPadding(dp(8), dp(8), dp(8), dp(8));
        root.addView(logText, matchWrap());

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(18, 18, 28));
        scroll.addView(root);
        return scroll;
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    private TextView space() {
        TextView t = new TextView(this);
        t.setHeight(dp(14));
        return t;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ------------------------------------------------------------- logic

    private void requestNeededPermissions() {
        List<String> perms = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!perms.isEmpty()) requestPermissions(perms.toArray(new String[0]), REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        loadPairedDevices();
    }

    private boolean hasBluetoothPermission() {
        return Build.VERSION.SDK_INT < 31
                || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    private void loadPairedDevices() {
        List<String> names = new ArrayList<>();
        addresses.clear();

        BluetoothManager bm = (BluetoothManager) getSystemService(BLUETOOTH_SERVICE);
        BluetoothAdapter adapter = bm != null ? bm.getAdapter() : null;

        if (adapter == null) {
            names.add("No Bluetooth on this device");
        } else if (!hasBluetoothPermission()) {
            names.add("Allow the Bluetooth permission first");
        } else if (!adapter.isEnabled()) {
            names.add("Turn Bluetooth on, then tap Refresh");
        } else {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            String saved = prefs.getString("address", "");
            int select = 0;
            for (BluetoothDevice d : bonded) {
                String name = d.getName() != null ? d.getName() : "(no name)";
                if (addresses.isEmpty() || d.getAddress().equals(saved)
                        || (saved.isEmpty() && name.toUpperCase().contains("HC-0"))) {
                    select = addresses.size();
                }
                names.add(name + "  (" + d.getAddress() + ")");
                addresses.add(d.getAddress());
            }
            if (names.isEmpty()) names.add("No paired devices — pair the HC-05 first");
            setSpinner(names);
            deviceSpinner.setSelection(Math.min(select, names.size() - 1));
            return;
        }
        setSpinner(names);
    }

    private void setSpinner(List<String> names) {
        ArrayAdapter<String> a = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, names);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        deviceSpinner.setAdapter(a);
    }

    private void startBridge() {
        if (!hasBluetoothPermission()) {
            requestNeededPermissions();
            return;
        }
        int i = deviceSpinner.getSelectedItemPosition();
        if (i < 0 || i >= addresses.size()) {
            onStatus("Pick your HC-05 first");
            return;
        }
        int port;
        try {
            port = Integer.parseInt(portInput.getText().toString().trim());
        } catch (NumberFormatException e) {
            port = 47800;
        }
        String address = addresses.get(i);
        prefs.edit().putString("address", address).putInt("port", port).apply();

        Intent intent = new Intent(this, BridgeService.class)
                .putExtra(BridgeService.EXTRA_ADDRESS, address)
                .putExtra(BridgeService.EXTRA_PORT, port);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent);
        else startService(intent);
    }

    // ------------------------------------------------- service callbacks

    @Override
    public void onStatus(String status) {
        runOnUiThread(() -> {
            statusText.setText(status);
            if (logText != null) logText.setText(BridgeService.getLog());
        });
    }

    @Override
    public void onButton(boolean down) {
        runOnUiThread(() -> {
            buttonText.setText(down ? "BUTTON: DOWN" : "BUTTON: up");
            buttonText.setTextColor(down ? Color.rgb(120, 255, 140) : Color.GRAY);
        });
    }
}
