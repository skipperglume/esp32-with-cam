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
import java.util.concurrent.CountDownLatch;
import org.json.JSONObject;

public final class Viewer extends Activity {
    private ImageView image;
    private TextView status;
    private Button start;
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
        title.setText("ESP32-EYE   /   Wi-Fi camera");
        title.setTextSize(20);
        title.setTextColor(0xff77e4cf);
        root.addView(title);
        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(Color.BLACK);
        image.setContentDescription("Camera preview");
        root.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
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
            while (current == socket) {
                String requested = size;
                if (!requested.equals(active)) {
                    stage = "SET SIZE " + requested;
                    if (!requested.equals(new JSONObject(camera.command(stage)).optString("size")))
                        throw new IOException("Resolution change failed");
                    active = requested;
                }
                stage = "SNAP";
                byte[] jpeg = camera.frame();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
                if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 640 || bounds.outHeight > 480)
                    throw new IOException("Unexpected frame dimensions");
                Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
                if (frame == null) throw new IOException("JPEG decode failed");
                double fps = ++count * 1000.0 / Math.max(1, SystemClock.elapsedRealtime() - began);
                String stats = String.format(Locale.US, "%d × %d   ·   %.1f FPS   ·   %,d bytes",
                        frame.getWidth(), frame.getHeight(), fps, jpeg.length);
                CountDownLatch displayed = new CountDownLatch(1);
                runOnUiThread(() -> {
                    if (current == socket) {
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
        }
    }

    private void stop(String message) {
        Socket socket = current;
        current = null;
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        image.setKeepScreenOn(false);
        start.setText("Start");
        status.setText(message);
    }

    @Override protected void onStop() {
        stop("Stopped");
        image.setImageDrawable(null);
        super.onStop();
    }
}
