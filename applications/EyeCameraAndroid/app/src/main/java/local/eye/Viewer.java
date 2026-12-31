package local.eye;

import android.app.Activity;
import android.graphics.*;
import android.net.*;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.widget.*;
import java.io.IOException;
import java.net.*;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import org.json.JSONObject;

public final class Viewer extends Activity {
    private UsbSetup setup;
    private enum Mode { NONE, POSE, DETECTION }
    private volatile Mode mode = Mode.NONE;
    private Button inference;
    private ImageView image;
    private TextView status;
    private Button start;
    private Button settings;
    private CameraSettings panel;
    private final ConcurrentLinkedQueue<String> commands = new ConcurrentLinkedQueue<>();
    private volatile Socket current;
    private volatile String size = "VGA";

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff0c151c);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            v.setPadding(dp(16)+insets.getSystemWindowInsetLeft(), dp(8)+insets.getSystemWindowInsetTop(),
                         dp(16)+insets.getSystemWindowInsetRight(), dp(8)+insets.getSystemWindowInsetBottom());
            return insets;
        });
        TextView title = new TextView(this);
        title.setTextSize(20);
        title.setTextColor(0xff77e4cf);
        LinearLayout heading = new LinearLayout(this);
        title.setText("ESP32-EYE");
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        inference = new Button(this);
        inference.setText("Mode: None");
        String[] choices = {"None", "Pose estimation", "Detection"};
        inference.setOnClickListener(v -> new android.app.AlertDialog.Builder(this)
                .setTitle("Detection mode")
                .setSingleChoiceItems(choices, mode.ordinal(), (dialog, index) -> {
                    mode = Mode.values()[index];
                    inference.setText("Mode: " + choices[index]);
                    dialog.dismiss();
                }).show());
        heading.addView(inference);
        root.addView(heading);
        setup = new UsbSetup(this);
        Button usb = new Button(this);
        usb.setText("Connect USB");
        usb.setOnClickListener(v -> setup.connect());
        LinearLayout tools = new LinearLayout(this);
        tools.addView(usb, new LinearLayout.LayoutParams(0, -2, 1));
        settings = new Button(this);
        settings.setText("Settings");
        settings.setEnabled(false);
        settings.setOnClickListener(v -> showSettings(!panel.isShown()));
        tools.addView(settings, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(tools);
        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(Color.BLACK);
        image.setContentDescription("Camera preview");
        root.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
        panel = new CameraSettings(this, commands);
        root.addView(panel, new LinearLayout.LayoutParams(-1, 0, 1));
        status = new TextView(this);
        status.setText("Join ESP32-EYE Wi-Fi, then tap Start.");
        status.setPadding(0, dp(8), 0, dp(8));
        status.setTextColor(Color.WHITE);
        root.addView(status);
        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        start = new Button(this);
        start.setText("Start");
        start.setOnClickListener(v -> {
            if (current == null) connect();
            else stop("Stopped");
        });
        controls.addView(start, new LinearLayout.LayoutParams(0, -2, 1));
        Button resolution = new Button(this);
        resolution.setText("VGA 640 × 480");
        resolution.setOnClickListener(v -> {
            size = size.equals("VGA") ? "QVGA" : "VGA";
            resolution.setText(size.equals("VGA") ? "VGA 640 × 480" : "QVGA 320 × 240");
        });
        controls.addView(resolution, new LinearLayout.LayoutParams(0, -2, 2));
        root.addView(controls);
        setContentView(root);
    }

    private void showSettings(boolean visible) {
        panel.setVisibility(visible ? android.view.View.VISIBLE : android.view.View.GONE);
        settings.setText(visible ? "Done" : "Settings");
    }

    private void connect() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        // Prefer the Wi-Fi network even if Android uses cellular data for internet.
        for (Network network : manager.getAllNetworks()) {
            NetworkCapabilities caps = manager.getNetworkCapabilities(network);
            if (caps == null || !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) continue;
            Socket socket = new Socket();
            current = socket;
            start.setText("Stop");
            status.setText("Connecting to 192.168.4.1 …");
            image.setKeepScreenOn(true);
            new Thread(() -> stream(network, socket), "camera").start();
            return;
        }
        status.setText("No Wi-Fi connection. Join the ESP32-EYE network first.");
    }

    private void stream(Network network, Socket socket) {
        Yolo model = null;
        String stage = "Wi-Fi";
        try (Socket connection = socket) {
            network.bindSocket(connection);
            connection.connect(new InetSocketAddress("192.168.4.1", 3333), 5000);
            connection.setSoTimeout(6000);
            connection.setTcpNoDelay(true);
            CameraLink camera = new CameraLink(connection.getInputStream(), connection.getOutputStream());
            stage = "INFO SYSTEM";
            if (!"WiFiCamera 1".equals(new JSONObject(camera.command(stage)).optString("firmware")))
                throw new IOException("Expected WiFiCamera 1");
            String active = "";
            long began = SystemClock.elapsedRealtime();
            int count = 0;
            boolean first = true;
            while (current == socket) {
                String requested = size;
                if (!requested.equals(active)) {
                    stage = "SET SIZE " + requested;
                    if (!requested.equals(new JSONObject(camera.command(stage)).optString("size")))
                        throw new IOException("Resolution change failed");
                    active = requested;
                }
                if (first) {
                    first = false;
                    stage = "INFO CAMERA";
                    JSONObject state = new JSONObject(camera.command(stage));
                    runOnUiThread(() -> {
                        if (current != socket) return;
                        try {
                            panel.populate(state);
                            settings.setEnabled(true);
                        } catch (org.json.JSONException error) {
                            Toast.makeText(this, "Incomplete camera settings", Toast.LENGTH_LONG).show();
                        }
                    });
                }
                String change;
                synchronized (commands) {
                    change = current == socket ? commands.poll() : null;
                }
                if (change != null) {
                    stage = change;
                    camera.command(change);
                }
                stage = "SNAP";
                byte[] jpeg = camera.frame();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
                if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 640 || bounds.outHeight > 480)
                    throw new IOException("Unexpected frame dimensions");
                Mode selected = mode;
                BitmapFactory.Options decode = new BitmapFactory.Options();
                decode.inMutable = selected != Mode.NONE;
                Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, decode);
                if (frame == null) throw new IOException("JPEG decode failed");
                try {
                    if (model != null && (selected == Mode.NONE || model.pose != (selected == Mode.POSE))) {
                        model.close();
                        model = null;
                    }
                    if (selected != Mode.NONE) {
                        if (model == null) model = new Yolo(getAssets(), selected == Mode.POSE);
                        if (current == socket && mode == selected) model.annotate(frame);
                    }
                } catch (Exception | LinkageError error) {
                    android.util.Log.e("Viewer", "Inference unavailable", error);
                    runOnUiThread(() -> {
                        if (current != socket || mode != selected) return;
                        mode = Mode.NONE;
                        inference.setText("Mode: None");
                        Toast.makeText(this, "Model unavailable. Inference turned off.", Toast.LENGTH_LONG).show();
                    });
                    continue;
                }
                double fps = ++count * 1000.0 / Math.max(1, SystemClock.elapsedRealtime() - began);
                String stats = String.format(Locale.US, "%d × %d   ·   %.1f FPS   ·   %,d bytes",
                        frame.getWidth(), frame.getHeight(), fps, jpeg.length);
                CountDownLatch displayed = new CountDownLatch(1);
                runOnUiThread(() -> {
                    if (current == socket && mode == selected) {
                        image.setImageBitmap(frame);
                        status.setText(stats);
                    }
                    displayed.countDown();
                });
                displayed.await();
            }
        } catch (Exception error) {
            String message = stage + " · " + error;
            runOnUiThread(() -> { if (current == socket) stop(message); });
        } finally {
            if (model != null) {
                try { model.close(); } catch (Exception ignored) {}
            }
        }
    }

    private void stop(String message) {
        Socket socket = current;
        synchronized (commands) {
            current = null;
            commands.clear();
        }
        showSettings(false);
        settings.setEnabled(false);
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        image.setKeepScreenOn(false);
        start.setText("Start");
        status.setText(message);
    }

    @Override protected void onDestroy() {
        setup.close();
        super.onDestroy();
    }

    @Override protected void onStop() {
        stop("Stopped");
        image.setImageDrawable(null);
        super.onStop();
    }
}
