package local.eye;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import java.io.*;
import java.nio.charset.StandardCharsets;

final class DetectionStore {
    private static Uri create(ContentResolver resolver, String name, String type) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        values.put(MediaStore.MediaColumns.MIME_TYPE, type);
        Uri collection;
        String directory = Environment.DIRECTORY_DOWNLOADS + "/Eye Camera";
        if (Build.VERSION.SDK_INT >= 29) {
            collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            values.put(MediaStore.MediaColumns.RELATIVE_PATH, directory);
            values.put(MediaStore.MediaColumns.IS_PENDING, 1);
        } else {
            collection = MediaStore.Files.getContentUri("external");
            File folder = new File(Environment.getExternalStorageDirectory(), directory);
            if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("Cannot create folder");
            values.put(MediaStore.MediaColumns.DATA, new File(folder, name).getAbsolutePath());
        }
        Uri uri = resolver.insert(collection, values);
        if (uri == null) throw new IOException("Cannot create " + name);
        return uri;
    }

    static void save(ContentResolver resolver, HybridFaces.Result result) throws Exception {
        String base = "Face_" + System.currentTimeMillis() + "_" + result.meta.getLong("frame");
        Uri image = create(resolver, base + ".png", "image/png");
        Uri json = null;
        try {
            json = create(resolver, base + ".json", "application/json");
            try (OutputStream out = resolver.openOutputStream(image)) {
                if (out == null || !result.render(true, true, true).compress(Bitmap.CompressFormat.PNG, 100, out))
                    throw new IOException("Cannot write image");
            }
            try (OutputStream out = resolver.openOutputStream(json)) {
                if (out == null) throw new IOException("Cannot write JSON");
                out.write(result.report().toString(2).getBytes(StandardCharsets.UTF_8));
            }
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues ready = new ContentValues();
                ready.put(MediaStore.MediaColumns.IS_PENDING, 0);
                if (resolver.update(image, ready, null, null) != 1 || resolver.update(json, ready, null, null) != 1)
                    throw new IOException("Cannot publish detection");
            }
        } catch (Exception e) {
            resolver.delete(image, null, null);
            if (json != null) resolver.delete(json, null, null);
            throw e;
        }
    }
}
