package local.eye;

import android.Manifest;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.os.Bundle;
import android.util.Size;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.resolutionselector.ResolutionSelector;
import androidx.camera.core.resolutionselector.ResolutionStrategy;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

final class PhoneFeed implements androidx.lifecycle.DefaultLifecycleObserver {
    final LinearLayout root;
    private final ComponentActivity host;
    private final java.util.function.Consumer<Bitmap> display;
    private long began;
    private int frames;
    private boolean firstFrame;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final ImageAnalysis analysis = new ImageAnalysis.Builder()
            .setResolutionSelector(new ResolutionSelector.Builder()
                    .setResolutionStrategy(new ResolutionStrategy(new Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build();
    private ImageView preview;
    private TextView status;
    private Button selector;
    private volatile Mode mode = Mode.NONE;
    private volatile boolean active;
    private YoloConfidence confidence;
    private Yolo model; // Worker thread only.

    PhoneFeed(ComponentActivity host, Bundle state, FramePhoto photo, boolean dual) {
        this.host = host;
        display = dual ? photo::displayPhone : photo::display;
        if (state != null) mode = Mode.valueOf(state.getString("mode", "NONE"));
        root = new LinearLayout(host);
        root.setOrientation(LinearLayout.VERTICAL);
        confidence = new YoloConfidence(host, frame -> {
            preview.setImageBitmap(frame);
            display.accept(frame);
        });
        confidence.select(mode);
        selector = Mode.button(host, false, () -> mode, selected -> {
            mode = selected;
            confidence.select(mode);
        });
        LinearLayout controls = new LinearLayout(host);
        controls.addView(selector, new LinearLayout.LayoutParams(0, -2, 3));
        controls.addView(photo.button, new LinearLayout.LayoutParams(0, -2, dual ? 3 : 2));
        root.addView(controls);
        preview = new ImageView(host);
        preview.setContentDescription("Live phone camera");
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(Color.BLACK);
        root.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        status = new TextView(host);
        status.setTextColor(0xff77e4cf);
        status.setText("Opening phone camera…");
        root.addView(status);
        root.addView(confidence);
        host.getLifecycle().addObserver(this);

        if (host.checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            host.finish();
            return;
        }
        com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider> provider = ProcessCameraProvider.getInstance(host);
        provider.addListener(() -> {
            if (host.isFinishing() || host.isDestroyed()) return;
            try {
                ProcessCameraProvider cameras = provider.get();
                CameraSelector lens = cameras.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                        ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
                analysis.setAnalyzer(worker, this::process);
                cameras.bindToLifecycle(host, lens, analysis);
            } catch (Exception error) {
                status.setText("Unable to open the phone camera.");
                selector.setEnabled(false);
            }
        }, ContextCompat.getMainExecutor(host));
    }

    private void process(ImageProxy proxy) {
        Mode selected = mode;
        try (ImageProxy image = proxy) {
            if (!active || pending.get()) return;
            Bitmap raw = image.toBitmap();
            Matrix rotation = new Matrix();
            rotation.setRotate(image.getImageInfo().getRotationDegrees());
            Bitmap upright = Bitmap.createBitmap(raw, 0, 0, raw.getWidth(), raw.getHeight(), rotation, true);
            if (model != null && (selected == Mode.NONE || model.pose != (selected == Mode.POSE)))
                releaseModel();
            if (selected != Mode.NONE) {
                if (model == null) model = new Yolo(host.getAssets(), selected == Mode.POSE);
                if (!active || selected != mode) return;

            }
            Yolo.Result detection = selected == Mode.NONE ? null : model.detect(upright);
            Bitmap frame = upright;
            pending.set(true);
            host.runOnUiThread(() -> {
                pending.set(false);
                if (!active || selected != mode) return;
                if (detection != null) confidence.show(detection);
                else {
                    preview.setImageBitmap(frame);
                    display.accept(frame);
                }
                preview.setKeepScreenOn(true);
                long elapsed = android.os.SystemClock.elapsedRealtime() - began;
                frames++;
                if (firstFrame || elapsed >= 1000) {
                    firstFrame = false;
                    status.setText("Phone  ·  " + frame.getWidth() + " × " + frame.getHeight()
                            + (elapsed >= 1000 ? "  ·  " + Math.round(frames * 1000f / elapsed) + " FPS" : ""));
                    if (elapsed >= 1000) {
                        frames = 0;
                        began = android.os.SystemClock.elapsedRealtime();
                    }
                }
            });
        } catch (Exception | LinkageError error) {
            releaseModel();
            host.runOnUiThread(() -> {
                if (!active || selected != mode) return;
                if (selected == Mode.NONE) {
                    analysis.clearAnalyzer();
                    status.setText("Cannot read camera frames. Reopen the camera to retry.");
                } else {
                    mode = Mode.NONE;
                    confidence.select(mode);
                    selector.setText("Mode: None");
                    Toast.makeText(host, "Inference unavailable. Returning to preview.", Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private void releaseModel() {
        if (model == null) return;
        try { model.close(); } catch (Exception ignored) {}
        model = null;
    }

    void save(Bundle state) {
        state.putString("mode", mode.name());
    }

    void rotate(int rotation) {
        analysis.setTargetRotation(rotation);
    }

    @Override public void onStart(androidx.lifecycle.LifecycleOwner owner) {
        firstFrame = true;
        active = true;
        frames = 0;
        began = android.os.SystemClock.elapsedRealtime();
    }

    @Override public void onStop(androidx.lifecycle.LifecycleOwner owner) {
        display.accept(null);
        active = false;
        preview.setKeepScreenOn(false);
        preview.setImageDrawable(null);
        worker.execute(this::releaseModel);
    }

    @Override public void onDestroy(androidx.lifecycle.LifecycleOwner owner) {
        analysis.clearAnalyzer();
        worker.shutdown();
    }
}
