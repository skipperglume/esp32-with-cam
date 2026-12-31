package local.eye;

import android.graphics.*;
import android.os.SystemClock;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.face.*;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.json.*;

final class HybridFaces implements AutoCloseable {
    private final FaceDetector detector = FaceDetection.getClient(new FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL).build());

    Result detect(Bitmap frame, JSONObject meta) throws Exception {
        JSONArray faces = meta.getJSONArray("faces");
        if (frame.getWidth() != meta.getInt("width") || frame.getHeight() != meta.getInt("height")
                || faces.length() != meta.getInt("count") || faces.length() > 5)
            throw new JSONException("Invalid WiFiWHO metadata");

        // Both detectors see the original pixels. Only draw after the Android task completes.
        long begin = SystemClock.elapsedRealtimeNanos();
        List<Face> androidFaces = Tasks.await(detector.process(InputImage.fromBitmap(frame, 0)),
                10, TimeUnit.SECONDS);
        double ms = (SystemClock.elapsedRealtimeNanos() - begin) / 1e6;
        return new Result(frame, meta, androidFaces, ms, 50);
    }

    static final class Result {
        final Bitmap original;
        final JSONObject meta;
        final List<Face> androidFaces;
        final String stats;
        final boolean positive;

        final int threshold;
        final double androidMs;

        Result filtered(int percent) throws JSONException {
            JSONArray faces = meta.getJSONArray("faces");
            JSONArray kept = new JSONArray();
            for (int i = 0; i < faces.length(); i++) {
                JSONObject face = faces.getJSONObject(i);
                if (face.getDouble("score") >= percent / 100.0) kept.put(face);
            }
            JSONObject filtered = new JSONObject(meta.toString())
                    .put("faces", kept).put("count", kept.length());
            return new Result(original, filtered, androidFaces, androidMs, percent);
        }

        Result(Bitmap original, JSONObject meta, List<Face> androidFaces, double ms, int percent) throws JSONException {
            threshold = percent;
            androidMs = ms;
            this.original = original;
            this.meta = meta;
            this.androidFaces = androidFaces;
            int count = meta.getInt("count");
            positive = count > 0 || (percent == 50 && !androidFaces.isEmpty());
            stats = String.format(Locale.US, "\nGreen ESP-WHO  %d faces · %.1f ms\nBlue Android  %d faces · %.1f ms",
                    count, meta.getLong("inference_us") / 1000.0, androidFaces.size(), ms);
        }

        JSONObject report() throws JSONException {
            JSONArray boxes = new JSONArray();
            for (Face face : androidFaces) {
                Rect r = face.getBoundingBox();
                boxes.put(new JSONArray().put(r.left).put(r.top).put(r.right).put(r.bottom));
            }
            return new JSONObject().put("esp_min_percent", threshold).put("esp_who", meta).put("android_boxes", boxes);
        }

        Bitmap render(boolean showEsp, boolean showAndroid, boolean scores) throws JSONException {
            if (!showEsp && !showAndroid) return original;
            Bitmap frame = original.copy(Bitmap.Config.ARGB_8888, true);
            JSONArray faces = meta.getJSONArray("faces");
            Canvas canvas = new Canvas(frame);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.GREEN);
            paint.setStrokeWidth(2);
            for (int i = 0; showEsp && i < faces.length(); i++) {
                JSONObject face = faces.getJSONObject(i);
                JSONArray b = face.getJSONArray("box");
                paint.setStyle(Paint.Style.STROKE);
                canvas.drawRect(b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3), paint);
                paint.setStyle(Paint.Style.FILL);
                if (scores && face.has("score")) {
                    paint.setTextSize(frame.getWidth() / 26f);
                    float y = Math.max(paint.getTextSize(), b.getInt(1) - 2);
                    String label = String.format(Locale.US, "%.0f%%", face.getDouble("score") * 100);
                    float x = Math.min(b.getInt(0), frame.getWidth() - paint.measureText(label));
                    paint.setColor(Color.BLACK);
                    canvas.drawText(label, x + 1, y + 1, paint);
                    paint.setColor(Color.GREEN);
                    canvas.drawText(label, x, y, paint);
                }
                JSONArray points = face.getJSONArray("landmarks");
                for (int j = 0; j < points.length(); j++) {
                    JSONArray p = points.getJSONArray(j);
                    canvas.drawCircle(p.getInt(0), p.getInt(1), 2, paint);
                }
            }
            paint.setColor(Color.rgb(45, 165, 255));
            if (showAndroid) for (Face face : androidFaces) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setPathEffect(new DashPathEffect(new float[]{5, 3}, 0));
                canvas.drawRect(face.getBoundingBox(), paint);
                paint.setPathEffect(null);
                paint.setStyle(Paint.Style.FILL);
                for (FaceLandmark landmark : face.getAllLandmarks()) {
                    PointF p = landmark.getPosition();
                    canvas.drawCircle(p.x, p.y, 1.5f, paint);
                }
            }
            return frame;
        }
    }

    @Override public void close() { detector.close(); }
}
