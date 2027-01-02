package local.eye;

import android.app.Activity;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.media.ExifInterface;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.*;
import java.io.*;

public final class Home extends Activity {
    private static final int CAPTURE = 41;
    private static final int GRANTS = Intent.FLAG_GRANT_READ_URI_PERMISSION
            | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private TextView status;
    private ImageView preview;
    private Button phone;
    private boolean captured;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xff0c151c);
        int pad = Math.round(18 * getResources().getDisplayMetrics().density);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(pad + insets.getSystemWindowInsetLeft(), pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(), pad + insets.getSystemWindowInsetBottom());
            return insets;
        });
        TextView title = new TextView(this);
        title.setText("Eye Camera  /  Choose a source");
        title.setTextColor(0xff77e4cf);
        title.setTextSize(21);
        root.addView(title);
        phone = new Button(this);
        phone.setText("Take test photo");
        phone.setOnClickListener(v -> openPhone(43));
        root.addView(phone);
        Button live = new Button(this);
        live.setText("Open phone camera");
        live.setOnClickListener(v -> openPhone(42));
        root.addView(live);
        Button esp = new Button(this);
        esp.setText("Open ESP32-EYE");
        esp.setOnClickListener(v -> startActivity(new Intent(this, Viewer.class)));
        root.addView(esp);
        Button both = new Button(this);
        both.setText("Open both cameras");
        both.setOnClickListener(v -> openPhone(44));
        root.addView(both);
        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        root.addView(status);
        preview = new ImageView(this);
        preview.setContentDescription("Phone camera test photo");
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        root.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);

        PackageManager pm = getPackageManager();
        boolean hardware = pm.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY);
        boolean available = new Intent(MediaStore.ACTION_IMAGE_CAPTURE).resolveActivity(pm) != null;
        live.setEnabled(hardware);
        both.setEnabled(hardware);
        phone.setEnabled(hardware && available);
        status.setText(!hardware ? "No camera hardware reported." : !available
                ? "Camera detected, but no camera app is available."
                : "Open either camera and tap Mode for pose estimation or object detection.");
        if (state != null && state.getBoolean("captured")) showPhoto();
    }

    private void openPhone(int request) {
        if (checkSelfPermission(android.Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, request);
        } else if (request == 44) {
            startActivity(new Intent(this, Viewer.class).putExtra(Viewer.DUAL, true));
        } else if (request == 42) {
            startActivity(new Intent(this, PhoneViewer.class));
        } else {
            capture();
        }
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != 42 && request != 43 && request != 44) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) openPhone(request);
        else status.setText("Allow camera access in app settings to use the phone camera.");
    }

    private void capture() {
        File file = PhotoProvider.photo(this);
        if (file.exists() && !file.delete()) {
            status.setText("Could not prepare the test photo.");
            return;
        }
        captured = false;
        preview.setImageDrawable(null);
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        intent.putExtra(MediaStore.EXTRA_OUTPUT, PhotoProvider.URI);
        intent.setClipData(ClipData.newRawUri("Test photo", PhotoProvider.URI));
        intent.addFlags(GRANTS);
        try {
            startActivityForResult(intent, CAPTURE);
        } catch (ActivityNotFoundException | SecurityException error) {
            revokeUriPermission(PhotoProvider.URI, GRANTS);
            status.setText("Camera unavailable. Check your camera app and privacy settings.");
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != CAPTURE) return;
        revokeUriPermission(PhotoProvider.URI, GRANTS);
        if (result == RESULT_OK) showPhoto();
        else {
            PhotoProvider.photo(this).delete();
            status.setText("Capture cancelled. Tap Open phone camera to retry.");
        }
    }

    private void showPhoto() {
        File file = PhotoProvider.photo(this);
        String path = file.getPath();
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, opts);
        int width = opts.outWidth, height = opts.outHeight;
        opts.inSampleSize = 1;
        while (Math.max(width, height) / opts.inSampleSize > 1600) opts.inSampleSize *= 2;
        opts.inJustDecodeBounds = false;
        Bitmap bitmap = BitmapFactory.decodeFile(path, opts);
        if (bitmap == null) {
            status.setText("No readable photo returned. Try another camera app.");
            return;
        }
        try {
            ExifInterface exif = new ExifInterface(path);
            Matrix transform = new Matrix();
            switch (exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                case 2: transform.setScale(-1, 1); break;
                case 3: transform.setRotate(180); break;
                case 4: transform.setScale(1, -1); break;
                case 5: transform.setRotate(90); transform.postScale(-1, 1); break;
                case 6: transform.setRotate(90); break;
                case 7: transform.setRotate(270); transform.postScale(-1, 1); break;
                case 8: transform.setRotate(270); break;
            }
            bitmap = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), transform, true);
        } catch (IOException ignored) { /* Keep the unrotated preview. */ }
        captured = true;
        preview.setImageBitmap(bitmap);
        status.setText("Capture passed · " + width + " × " + height + " · " + file.length() + " bytes");
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("captured", captured);
        super.onSaveInstanceState(state);
    }
}
