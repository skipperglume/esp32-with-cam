package local.eye;

import androidx.activity.ComponentActivity;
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

public final class Viewer extends ComponentActivity {
    static final String DUAL = "local.eye.DUAL";
    private PhoneFeed phone;
    private LinearLayout espPane;
    private android.app.AlertDialog settingsDialog;
    private LinearLayout root, heading, tools;
    private HorizontalScrollView bar, strip;
    private UsbSetup setup;
    private volatile Mode mode = Mode.NONE;
    private Button inference;
    private FramePhoto photo;
    private ImageView image;
    private TextView status;
    private Button resolution;
    private Button start;

    private final Playback playback = new Playback();
    private Button pause, next, json, last;
    private LinearLayout hybridTools, confidenceRow;
    private YoloConfidence yoloConfidence;
    private int threshold = 50;
    private String frameStats;
    private HybridFaces.Result source;
    private CheckBox esp, androidBoxes, scores, auto;
    private HybridFaces.Result shown, latest;
    private volatile boolean saving;
    private int savedCount;
    private static final int WRITE_PAIR = 816;

    private void selectMode(Mode selected) {
        if (playback.paused()) setPaused(false);
        mode = selected;
        yoloConfidence.select(selected);
        confidenceRow.setVisibility(selected == Mode.HYBRID ? android.view.View.VISIBLE : android.view.View.GONE);
        hybridTools.setVisibility(selected == Mode.HYBRID ? android.view.View.VISIBLE : android.view.View.GONE);
        if (selected != Mode.HYBRID) auto.setChecked(false);
    }

    private Button action(LinearLayout row, String label, Runnable callback) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> callback.run());
        row.addView(button);
        return button;
    }

    private CheckBox toggle(String text, boolean checked) {
        CheckBox box = new CheckBox(this);
        box.setText(text);
        box.setChecked(checked);
        hybridTools.addView(box);
        box.setOnCheckedChangeListener((v, on) -> redraw());
        return box;
    }

    private void redraw() {
        if (source == null) return;
        shown = null;
        try {
            shown = source.filtered(threshold);
            status.setText(frameStats + shown.stats);
            Bitmap view = shown.render(esp.isChecked(), androidBoxes.isChecked(), scores.isChecked());
            image.setImageBitmap(view);
            photo.display(view);
        } catch (org.json.JSONException e) {
            status.setText("Invalid face coordinates");
        }
    }

    private void inspect(HybridFaces.Result result, boolean preview) {
        if (result == null) return;
        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(8), dp(16), dp(8));
        scroll.addView(body);
        TextView text = new TextView(this);
        text.setTextIsSelectable(true);
        try {
            if (preview) {
                ImageView still = new ImageView(this);
                still.setAdjustViewBounds(true);
                still.setImageBitmap(result.render(true, true, true));
                body.addView(still, new LinearLayout.LayoutParams(-1, -2));
            }
            text.setText(result.meta.toString(2));
        } catch (org.json.JSONException error) {
            text.setText(error.toString());
        }
        body.addView(text);
        new android.app.AlertDialog.Builder(this).setTitle(preview ? "Last detection" : "ESP-WHO JSON")
                .setView(scroll).setPositiveButton("Close", null).show();
    }

    private void setPaused(boolean value) {
        playback.pause(value);
        pause.setText(value ? "Resume" : "Pause");
        next.setEnabled(value);
    }

    private void addHybridControls() {
        strip = new HorizontalScrollView(this);
        hybridTools = new LinearLayout(this);
        strip.addView(hybridTools);

        esp = toggle("ESP-WHO", true);
        androidBoxes = toggle("Android", true);
        scores = toggle("Scores", true);
        auto = toggle("Auto-save", false);
        auto.setOnCheckedChangeListener((v, on) -> {
            if (on && android.os.Build.VERSION.SDK_INT < 29 &&
                    checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                auto.setChecked(false);
                requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, WRITE_PAIR);
                return;
            }
            saving = on;
            if (on) Toast.makeText(this, "Every positive frame → Download/Eye Camera", Toast.LENGTH_LONG).show();
        });
        json = action(hybridTools, "JSON", () -> inspect(source, false));
        last = action(hybridTools, "Last detection", () -> inspect(latest, true));
        json.setEnabled(false);
        last.setEnabled(false);
        yoloConfidence = new YoloConfidence(this, frame -> {
            image.setImageBitmap(frame);
            photo.display(frame);
        });
        confidenceRow = new LinearLayout(this);
        TextView label = new TextView(this);
        label.setTextColor(Color.WHITE);
        label.setText("ESP-WHO ≥ 50%");
        confidenceRow.addView(label);
        SeekBar slider = new SeekBar(this);
        slider.setContentDescription("Minimum ESP-WHO confidence percent");
        slider.setMax(50);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                threshold = 50 + progress;
                label.setText("ESP-WHO ≥ " + threshold + "%");
                redraw();
                latest = shown != null && shown.positive ? shown : null;
                last.setEnabled(latest != null);
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        confidenceRow.addView(slider, new LinearLayout.LayoutParams(0, -2, 1));
        selectMode(mode);
    }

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
        boolean dual = getIntent().getBooleanExtra(DUAL, false);
        photo = new FramePhoto(this, dual);
        if (dual) phone = new PhoneFeed(this, state, photo, true);
        root = new LinearLayout(this);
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
        heading = new LinearLayout(this);
        title.setText("ESP32-EYE");
        heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        inference = Mode.button(this, true, () -> mode, this::selectMode);
        if (!dual) heading.addView(inference);

        setup = new UsbSetup(this);
        Button usb = new Button(this);
        usb.setText("Connect USB");
        usb.setOnClickListener(v -> setup.connect());
        tools = new LinearLayout(this);
        if (!dual) tools.addView(usb, new LinearLayout.LayoutParams(0, -2, 1));
        settings = new Button(this);
        settings.setText("Settings");
        settings.setEnabled(false);
        settings.setOnClickListener(v -> showSettings(!panel.isShown()));
        if (!dual) tools.addView(settings, new LinearLayout.LayoutParams(0, -2, 1));
        if (!dual) tools.addView(photo.button, new LinearLayout.LayoutParams(0, -2, 1));

        image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setBackgroundColor(Color.BLACK);
        image.setContentDescription("Camera preview");

        panel = new CameraSettings(this, commands);

        status = new TextView(this);
        status.setText("Join ESP32-EYE Wi-Fi, then tap Start.");
        status.setPadding(0, dp(8), 0, dp(8));
        status.setTextColor(Color.WHITE);

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        start = new Button(this);
        start.setText("Start");
        start.setOnClickListener(v -> {
            if (current == null) connect();
            else stop("Stopped");
        });
        if (!dual) controls.addView(start);
        resolution = new Button(this);
        resolution.setText("VGA 640 × 480");
        resolution.setTextSize(12);
        resolution.setOnClickListener(v -> {
            size = size.equals("VGA") ? "QVGA" : "VGA";
            resolution.setText(size.equals("VGA") ? "VGA 640 × 480" : "QVGA 320 × 240");
        });
        controls.addView(resolution);


        pause = action(controls, "Pause", () -> setPaused(!playback.paused()));
        next = action(controls, "Next frame", () -> {
            next.setEnabled(false);
            playback.next();
        });
        pause.setEnabled(false);
        next.setEnabled(false);

        bar = new HorizontalScrollView(this);

        bar.addView(controls);

        addHybridControls();
        if (dual) {
            espPane = new LinearLayout(this);
            espPane.setOrientation(LinearLayout.VERTICAL);
            LinearLayout actions = new LinearLayout(this);
            for (Button button : new Button[]{inference, settings, start}) {
                button.setTextSize(12);
                button.setMinWidth(0);
                button.setMinimumWidth(0);
                button.setPadding(dp(3), 0, dp(3), 0);
                actions.addView(button, new LinearLayout.LayoutParams(0, -2,
                        button == inference ? 1.6f : 1f));
            }
            espPane.addView(actions);
            espPane.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
            status.setPadding(0, 0, 0, 0);
            status.setMaxLines(2);
            espPane.addView(status);
            espPane.addView(yoloConfidence);
            espPane.addView(confidenceRow);
            espPane.addView(strip);
            controls.addView(usb, new LinearLayout.LayoutParams(-2, -2));
            settingsDialog = new android.app.AlertDialog.Builder(this)
                    .setTitle("ESP32-EYE settings")
                    .setView(panel)
                    .setPositiveButton("Done", null).create();
            panel.setVisibility(android.view.View.VISIBLE);
            settings.setOnClickListener(v -> settingsDialog.show());
            espPane.addView(bar);
        }
        arrange(getResources().getConfiguration());
        setContentView(root);
        if (dual && !isFinishing()) connect();
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config) {
        super.onConfigurationChanged(config);
        arrange(config);
        if (phone != null) phone.rotate(getWindowManager().getDefaultDisplay().getRotation());
    }

    private void arrange(android.content.res.Configuration config) {
        if (phone != null) {
            boolean landscape = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
            root.removeAllViews();
            root.setOrientation(landscape ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
            for (LinearLayout pane : new LinearLayout[]{phone.root, espPane}) {
                root.addView(pane, landscape ? new LinearLayout.LayoutParams(0, -1, 1)
                        : new LinearLayout.LayoutParams(-1, 0, 1));
            }
            return;
        }
        for (android.view.View v : new android.view.View[]{heading, tools, image, panel, status, bar, strip, confidenceRow, yoloConfidence}) {
            if (v.getParent() != null) ((android.view.ViewGroup)v.getParent()).removeView(v);
        }
        root.removeAllViews();
        boolean wide = config.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        root.setOrientation(wide ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        LinearLayout controls = root;
        if (wide) {
            root.addView(image, new LinearLayout.LayoutParams(0, -1, 1));
            controls = new LinearLayout(this);
            controls.setOrientation(LinearLayout.VERTICAL);
            ScrollView sidebar = new ScrollView(this);
            sidebar.addView(controls);
            root.addView(sidebar, new LinearLayout.LayoutParams(0, -1, 1));
        }
        controls.addView(heading);
        controls.addView(tools);
        if (!wide) root.addView(image, new LinearLayout.LayoutParams(-1, 0, 1));
        controls.addView(panel, wide ? new LinearLayout.LayoutParams(-1, -2)
                                     : new LinearLayout.LayoutParams(-1, 0, 1));
        controls.addView(status);
        controls.addView(bar);
        controls.addView(strip);
        controls.addView(confidenceRow);
        controls.addView(yoloConfidence);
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
            savedCount = 0;
            auto.setText("Auto-save");
            yoloConfidence.select(mode);
            latest = source = shown = null;
            json.setEnabled(false);
            last.setEnabled(false);
            image.setImageDrawable(null);
            photo.display(null);
            status.setText("Connecting to 192.168.4.1 …");
            image.setKeepScreenOn(true);
            new Thread(() -> stream(network, socket), "camera").start();
            return;
        }
        status.setText("No Wi-Fi connection. Join the ESP32-EYE network first.");
    }

    private void stream(Network network, Socket socket) {
        Yolo model = null;
        HybridFaces hybrid = null;
        String stage = "Wi-Fi";
        try (Socket connection = socket) {
            network.bindSocket(connection);
            connection.connect(new InetSocketAddress("192.168.4.1", 3333), 5000);
            connection.setSoTimeout(15000);
            connection.setTcpNoDelay(true);
            CameraLink camera = new CameraLink(connection.getInputStream(), connection.getOutputStream());
            stage = "INFO SYSTEM";
            String firmware = new JSONObject(camera.command(stage)).getString("firmware");
            boolean supportsFaces = "WiFiWHO 1".equals(firmware);
            if (!supportsFaces && !"WiFiCamera 1".equals(firmware))
                throw new IOException("Expected WiFiCamera or WiFiWHO");
            String active = "";
            long began = SystemClock.elapsedRealtime();
            int count = 0;
            boolean first = true;
            long keepAlive = began;
            while (current == socket) {
                long ticket = playback.request();
                if (ticket < 0) {
                    long now = SystemClock.elapsedRealtime();
                    if (now - keepAlive >= 10000) {
                        stage = "INFO CAMERA";
                        camera.command(stage);
                        keepAlive = now;
                    }
                    Thread.sleep(50);
                    began += SystemClock.elapsedRealtime() - now;
                    continue;
                }
                Yolo.Result predictions = null;
                Mode selected = mode;
                boolean compare = selected == Mode.HYBRID;
                if (compare && !supportsFaces)
                    throw new IOException("Hybrid faces requires WiFiWHO firmware");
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
                stage = compare ? "DETECT JPEG" : "SNAP";
                JSONObject metadata = compare ? new JSONObject(camera.command(stage)) : null;
                byte[] jpeg = compare ? camera.readJpeg(metadata.getInt("jpeg_bytes")) : camera.frame();
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
                if (bounds.outWidth < 1 || bounds.outHeight < 1 || bounds.outWidth > 640 || bounds.outHeight > 480)
                    throw new IOException("Unexpected frame dimensions");
                BitmapFactory.Options decode = new BitmapFactory.Options();
                decode.inMutable = selected != Mode.NONE;
                Bitmap frame = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, decode);
                if (frame == null) throw new IOException("JPEG decode failed");
                HybridFaces.Result detection = null;
                try {
                    if (hybrid != null && !compare) {
                        hybrid.close();
                        hybrid = null;
                    }
                    if (model != null && (compare || selected == Mode.NONE || model.pose != (selected == Mode.POSE))) {
                        model.close();
                        model = null;
                    }
                    if (compare) {
                        if (hybrid == null) hybrid = new HybridFaces();
                        detection = hybrid.detect(frame, metadata);
                    } else if (selected != Mode.NONE) {
                        if (model == null) model = new Yolo(getAssets(), selected == Mode.POSE);
                        if (current == socket && mode == selected) predictions = model.detect(frame);
                    }
                } catch (Exception | LinkageError error) {
                    android.util.Log.e("Viewer", "Inference unavailable", error);
                    runOnUiThread(() -> {
                        if (current != socket || mode != selected) return;
                        selectMode(Mode.NONE);
                        inference.setText("Mode: None");
                        Toast.makeText(this, "Model unavailable. Inference turned off.", Toast.LENGTH_LONG).show();
                    });
                    continue;
                }
                final Yolo.Result yolo = predictions;
                final HybridFaces.Result result = detection;
                final HybridFaces.Result[] persist = {null};
                double fps = ++count * 1000.0 / Math.max(1, SystemClock.elapsedRealtime() - began);
                String stats = String.format(Locale.US, "%d × %d   ·   %.1f FPS   ·   %,d bytes",
                        frame.getWidth(), frame.getHeight(), fps, jpeg.length);
                CountDownLatch displayed = new CountDownLatch(1);
                runOnUiThread(() -> {
                    if (current == socket && mode == selected && playback.accept(ticket)) {
                        source = result;
                        shown = null;
                        frameStats = stats;
                        json.setEnabled(result != null);
                        pause.setEnabled(true);
                        next.setEnabled(playback.paused());
                        status.setText(phone == null ? stats : "ESP32  ·  " + stats);
                        if (yolo != null) yoloConfidence.show(yolo);
                        else if (result == null) {
                            image.setImageBitmap(frame);
                            photo.display(frame);
                        } else {
                            redraw();
                            if (shown != null && shown.positive) {
                                latest = shown;
                                last.setEnabled(true);
                                if (saving) persist[0] = shown;
                            }
                        }
                    }
                    displayed.countDown();
                });
                displayed.await();
                // Apply backpressure instead of accumulating unbounded bitmaps.
                if (persist[0] != null) {
                    try {
                        DetectionStore.save(getContentResolver(), persist[0]);
                        runOnUiThread(() -> {
                            if (current == socket) auto.setText("Auto-save (" + (++savedCount) + ")");
                        });
                    } catch (Exception error) {
                        runOnUiThread(() -> {
                            if (current != socket) return;
                            auto.setChecked(false);
                            Toast.makeText(this, "Auto-save failed: " + error.getMessage(), Toast.LENGTH_LONG).show();
                        });
                    }
                }
            }
        } catch (Exception error) {
            String message = stage + " · " + error;
            runOnUiThread(() -> { if (current == socket) stop(message); });
        } finally {
            if (hybrid != null) hybrid.close();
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
        setPaused(false);
        pause.setEnabled(false);
        auto.setChecked(false);
        if (phone == null) showSettings(false);
        else {
            settingsDialog.dismiss();
            photo.display(null);
        }
        settings.setEnabled(false);
        if (socket != null) {
            try { socket.close(); } catch (IOException ignored) {}
        }
        image.setKeepScreenOn(false);
        start.setText("Start");
        status.setText(message);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        if (phone != null) phone.save(state);
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        setup.close();
        super.onDestroy();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == WRITE_PAIR) {
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED
                    && mode == Mode.HYBRID) auto.setChecked(true);
        } else photo.permissionResult(request, results);
    }

    @Override protected void onStop() {
        photo.display(null);
        stop("Stopped");
        yoloConfidence.select(mode);
        latest = source = shown = null;
        json.setEnabled(false);
        last.setEnabled(false);
        image.setImageDrawable(null);
        super.onStop();
    }
}
