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

    String annotate(Bitmap frame, JSONObject meta) throws Exception {
        JSONArray faces = meta.getJSONArray("faces");
        if (frame.getWidth() != meta.getInt("width") || frame.getHeight() != meta.getInt("height")
                || faces.length() != meta.getInt("count") || faces.length() > 5)
            throw new JSONException("Invalid WiFiWHO metadata");

        // Both detectors see the original pixels. Only draw after the Android task completes.
        long begin = SystemClock.elapsedRealtimeNanos();
        List<Face> androidFaces = Tasks.await(detector.process(InputImage.fromBitmap(frame, 0)),
                10, TimeUnit.SECONDS);
        double ms = (SystemClock.elapsedRealtimeNanos() - begin) / 1e6;
        Canvas canvas = new Canvas(frame);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.GREEN);
        paint.setStrokeWidth(2);
        for (int i = 0; i < faces.length(); i++) {
            JSONObject face = faces.getJSONObject(i);
            JSONArray b = face.getJSONArray("box");
            paint.setStyle(Paint.Style.STROKE);
            canvas.drawRect(b.getInt(0), b.getInt(1), b.getInt(2), b.getInt(3), paint);
            paint.setStyle(Paint.Style.FILL);
            JSONArray points = face.getJSONArray("landmarks");
            for (int j = 0; j < points.length(); j++) {
                JSONArray p = points.getJSONArray(j);
                canvas.drawCircle(p.getInt(0), p.getInt(1), 2, paint);
            }
        }
        paint.setColor(Color.rgb(45, 165, 255));
        for (Face face : androidFaces) {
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
        return String.format(Locale.US, "\nGreen ESP-WHO  %d faces · %.1f ms\nBlue Android  %d faces · %.1f ms",
                faces.length(), meta.getLong("inference_us") / 1000.0, androidFaces.size(), ms);
    }

    @Override public void close() { detector.close(); }
}
