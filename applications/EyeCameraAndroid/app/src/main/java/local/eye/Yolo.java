package local.eye;

import android.content.res.AssetManager;
import android.graphics.*;
import ai.onnxruntime.*;
import java.io.*;
import java.nio.*;
import java.util.*;

/** One stream-thread session, loaded only when the viewer enables inference. */
final class Yolo implements AutoCloseable {
    private static final int SIZE = 640, AREA = SIZE * SIZE;
    private static final int[][] BONES = {
        {0,1},{0,2},{1,3},{2,4},{5,6},{5,7},{7,9},{6,8},{8,10},
        {5,11},{6,12},{11,12},{11,13},{13,15},{12,14},{14,16}
    };
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final Bitmap input = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
    private final int[] pixels = new int[AREA];
    private final FloatBuffer rgb = ByteBuffer.allocateDirect(AREA * 12)
            .order(ByteOrder.nativeOrder()).asFloatBuffer();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final List<String> names = new ArrayList<>();
    final boolean pose;

    Yolo(AssetManager assets, boolean pose) throws IOException, OrtException {
        this.pose = pose;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(assets.open("classes.txt")))) {
            String name;
            while ((name = reader.readLine()) != null) names.add(name);
        }
        try (InputStream stream = assets.open(pose ? "yolo26n-pose.onnx" : "yolo26n.onnx");
             OrtSession.SessionOptions options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            byte[] data = new byte[stream.available()];
            new DataInputStream(stream).readFully(data);
            session = env.createSession(data, options);
        }
    }

    Result detect(Bitmap frame) throws OrtException {
        int w = frame.getWidth(), h = frame.getHeight();
        float scale = SIZE / (float) Math.max(w, h);
        float dx = (SIZE - w * scale) / 2, dy = (SIZE - h * scale) / 2;
        input.eraseColor(Color.rgb(114, 114, 114));
        new Canvas(input).drawBitmap(frame, null, new RectF(dx, dy, SIZE - dx, SIZE - dy), paint);
        input.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        for (int i = 0; i < AREA; i++) {
            int p = pixels[i];
            rgb.put(i, Color.red(p) / 255f);
            rgb.put(i + AREA, Color.green(p) / 255f);
            rgb.put(i + 2 * AREA, Color.blue(p) / 255f);
        }
        try (OnnxTensor tensor = OnnxTensor.createTensor(env, rgb, new long[]{1, 3, SIZE, SIZE});
             OrtSession.Result result = session.run(Collections.singletonMap("images", tensor))) {
            float[][] rows = ((float[][][]) result.get(0).getValue())[0];
            for (float[] row : rows) {
                // End-to-end YOLO26 returns pixel xyxy, confidence, class and optional keypoints.
                for (int k = 0; k < 4; k += 2) {
                    row[k] = (row[k] - dx) / scale;
                    row[k+1] = (row[k+1] - dy) / scale;
                }
                for (int k = 6; k < row.length; k += 3) {
                    row[k] = (row[k] - dx) / scale;
                    row[k+1] = (row[k+1] - dy) / scale;
                }
            }
            return new Result(frame, rows, names, pose);
        }
    }

    static final class Result {
        private final Bitmap original;
        private final float[][] rows;
        private final List<String> names;
        private final boolean pose;

        Result(Bitmap original, float[][] rows, List<String> names, boolean pose) {
            this.original = original;
            this.rows = rows;
            this.names = names;
            this.pose = pose;
        }

        Bitmap render(float threshold) {
            Bitmap frame = original.copy(Bitmap.Config.ARGB_8888, true);
            Canvas canvas = new Canvas(frame);
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            for (float[] row : rows) {
                if (row[4] >= threshold)
                    draw(canvas, row, frame.getWidth() / 640f, paint, names, pose);
            }
            return frame;
        }
    }

    private static void draw(Canvas canvas, float[] r, float unit, Paint paint, List<String> names, boolean pose) {
        paint.setStrokeWidth(3 * unit);
        paint.setColor(0xff77e4cf);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRect(r[0], r[1], r[2], r[3], paint);
        paint.setStyle(Paint.Style.FILL);
        if (pose) {
            paint.setColor(Color.YELLOW);
            for (int[] bone : BONES) {
                int a = 6 + 3 * bone[0], b = 6 + 3 * bone[1];
                if (r[a+2] >= .5f && r[b+2] >= .5f)
                    canvas.drawLine(r[a], r[a+1], r[b], r[b+1], paint);
            }
            paint.setColor(Color.MAGENTA);
            for (int i = 6; i < r.length; i += 3)
                if (r[i+2] >= .5f) canvas.drawCircle(r[i], r[i+1], 4 * unit, paint);
        }
        String label = names.get((int) r[5]) + " " + Math.round(100 * r[4]) + "%";
        paint.setTextSize(20 * unit);
        float width = paint.measureText(label) + 8 * unit;
        float x = Math.max(0, Math.min(r[0], canvas.getWidth() - width));
        float y = Math.max(25 * unit, r[1]);
        paint.setColor(0xdd08151c);
        canvas.drawRect(x, y - 25 * unit, x + width, y, paint);
        paint.setColor(Color.WHITE);
        canvas.drawText(label, x + 4 * unit, y - 5 * unit, paint);
    }

    @Override public void close() throws OrtException {
        session.close();
    }
}
