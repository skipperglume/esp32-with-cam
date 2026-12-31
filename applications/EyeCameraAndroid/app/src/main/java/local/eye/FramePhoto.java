package local.eye;

import android.Manifest;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.widget.Button;
import android.widget.Toast;
import java.io.IOException;
import java.io.OutputStream;

final class FramePhoto {
    private static final int WRITE_PHOTO = 815;
    private static final String DIRECTORY = Environment.DIRECTORY_PICTURES + "/Eye Camera";
    private final Activity activity;
    final Button button;
    private Bitmap displayed;
    private Bitmap pending;

    FramePhoto(Activity activity) {
        this.activity = activity;
        button = new Button(activity);
        button.setText("Take photo");
        button.setEnabled(false);
        button.setOnClickListener(v -> {
            // Each preview frame is a new bitmap. Keep this one through permission and encoding.
            pending = displayed;
            button.setEnabled(false);
            if (Build.VERSION.SDK_INT < 29 && activity.checkSelfPermission(
                    Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                activity.requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, WRITE_PHOTO);
            } else save();
        });
    }

    void display(Bitmap frame) {
        displayed = frame;
        button.setEnabled(frame != null && pending == null);
    }

    void permissionResult(int request, int[] grants) {
        if (request != WRITE_PHOTO || pending == null) return;
        if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) save();
        else finish("Storage permission is required to save this photo.");
    }

    private void save() {
        Bitmap frame = pending;
        new Thread(() -> {
            try {
                write(activity.getContentResolver(), frame);
                activity.runOnUiThread(() -> finish("Photo saved to " + DIRECTORY));
            } catch (IOException | RuntimeException error) {
                android.util.Log.e("FramePhoto", "Cannot save photo", error);
                activity.runOnUiThread(() -> finish("Could not save photo. Check available storage."));
            }
        }, "save-photo").start();
    }

    private void finish(String message) {
        pending = null;
        button.setEnabled(displayed != null);
        Toast.makeText(activity.getApplicationContext(), message, Toast.LENGTH_SHORT).show();
    }

    private static void write(ContentResolver resolver, Bitmap frame) throws IOException {
        String name = "Eye_" + System.currentTimeMillis() + ".jpg";
        ContentValues values = new ContentValues();
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        values.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
        if (Build.VERSION.SDK_INT >= 29) {
            values.put(MediaStore.Images.Media.RELATIVE_PATH, DIRECTORY);
            values.put(MediaStore.Images.Media.IS_PENDING, 1);
        } else {
            java.io.File folder = new java.io.File(Environment.getExternalStorageDirectory(), DIRECTORY);
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create album");
            values.put(MediaStore.Images.Media.DATA, new java.io.File(folder, name).getAbsolutePath());
        }
        Uri uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
        if (uri == null) throw new IOException("Cannot create photo");
        try {
            try (OutputStream out = resolver.openOutputStream(uri)) {
                if (out == null || !frame.compress(Bitmap.CompressFormat.JPEG, 95, out))
                    throw new IOException("JPEG encoding failed");
            }
            if (Build.VERSION.SDK_INT >= 29) {
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                if (resolver.update(uri, values, null, null) != 1) throw new IOException("Cannot publish photo");
            }
        } catch (IOException | RuntimeException error) {
            resolver.delete(uri, null, null);
            throw error;
        }
    }
}
