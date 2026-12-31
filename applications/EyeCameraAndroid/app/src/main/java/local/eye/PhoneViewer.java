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

public final class PhoneViewer extends ComponentActivity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final AtomicBoolean pending = new AtomicBoolean();
    private final ImageAnalysis analysis = new ImageAnalysis.Builder()
            .setResolutionSelector(new ResolutionSelector.Builder()
                    .setResolutionStrategy(new ResolutionStrategy(new Size(640, 480),
                            ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build())
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build();
    private FramePhoto photo;
    private ImageView preview;
    private TextView status;
    private Button selector;
    private volatile Mode mode = Mode.NONE;
    private volatile boolean active;
    private YoloConfidence confidence;
    private Yolo model; // Worker thread only.

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        photo = new FramePhoto(this);
        if (state != null) mode = Mode.valueOf(state.getString("mode", "NONE"));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff0c151c);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(pad + insets.getSystemWindowInsetLeft(), pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(), pad + insets.getSystemWindowInsetBottom());
            return insets;
        });
        confidence = new YoloConfidence(this, frame -> {
            preview.setImageBitmap(frame);
            photo.display(frame);
        });
        confidence.select(mode);
        selector = Mode.button(this, () -> mode, selected -> {
            mode = selected;
            confidence.select(mode);
        });
        LinearLayout controls = new LinearLayout(this);
        controls.addView(selector, new LinearLayout.LayoutParams(0, -2, 3));
        controls.addView(photo.button, new LinearLayout.LayoutParams(0, -2, 2));
        root.addView(controls);
        preview = new ImageView(this);
        preview.setContentDescription("Live phone camera");
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackgroundColor(Color.BLACK);
        root.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        status = new TextView(this);
        status.setTextColor(0xff77e4cf);
        status.setText("Opening phone camera…");
        root.addView(status);
        root.addView(confidence);
        setContentView(root);

        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            finish();
            return;
        }
        com.google.common.util.concurrent.ListenableFuture<ProcessCameraProvider> provider = ProcessCameraProvider.getInstance(this);
        provider.addListener(() -> {
            if (isFinishing() || isDestroyed()) return;
            try {
                ProcessCameraProvider cameras = provider.get();
                CameraSelector lens = cameras.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                        ? CameraSelector.DEFAULT_BACK_CAMERA : CameraSelector.DEFAULT_FRONT_CAMERA;
                analysis.setAnalyzer(worker, this::process);
                cameras.bindToLifecycle(this, lens, analysis);
            } catch (Exception error) {
                status.setText("Unable to open the phone camera.");
                selector.setEnabled(false);
            }
        }, ContextCompat.getMainExecutor(this));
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
                if (model == null) model = new Yolo(getAssets(), selected == Mode.POSE);
                if (!active || selected != mode) return;

            }
            Yolo.Result detection = selected == Mode.NONE ? null : model.detect(upright);
            Bitmap frame = upright;
            pending.set(true);
            runOnUiThread(() -> {
                pending.set(false);
                if (!active || selected != mode) return;
                if (detection != null) confidence.show(detection);
                else {
                    preview.setImageBitmap(frame);
                    photo.display(frame);
                }
                preview.setKeepScreenOn(true);
                status.setText("Phone camera   ·   " + frame.getWidth() + " × " + frame.getHeight());
            });
        } catch (Exception | LinkageError error) {
            releaseModel();
            runOnUiThread(() -> {
                if (!active || selected != mode) return;
                if (selected == Mode.NONE) {
                    analysis.clearAnalyzer();
                    status.setText("Cannot read camera frames. Reopen the camera to retry.");
                } else {
                    mode = Mode.NONE;
                    confidence.select(mode);
                    selector.setText("Mode: None");
                    Toast.makeText(this, "Inference unavailable. Returning to preview.", Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private void releaseModel() {
        if (model == null) return;
        try { model.close(); } catch (Exception ignored) {}
        model = null;
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putString("mode", mode.name());
        super.onSaveInstanceState(state);
    }

    @Override protected void onStart() {
        super.onStart();
        active = true;
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        photo.permissionResult(request, results);
    }

    @Override protected void onStop() {
        photo.display(null);
        active = false;
        preview.setKeepScreenOn(false);
        preview.setImageDrawable(null);
        worker.execute(this::releaseModel);
        super.onStop();
    }

    @Override protected void onDestroy() {
        analysis.clearAnalyzer();
        super.onDestroy();
        worker.shutdown();
    }
}
