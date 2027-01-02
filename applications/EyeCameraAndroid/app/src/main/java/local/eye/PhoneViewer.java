package local.eye;

import android.os.Bundle;
import android.widget.LinearLayout;
import androidx.activity.ComponentActivity;

public final class PhoneViewer extends ComponentActivity {
    private FramePhoto photo;
    private PhoneFeed feed;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        photo = new FramePhoto(this);
        feed = new PhoneFeed(this, state, photo, false);
        LinearLayout root = feed.root;
        root.setBackgroundColor(0xff0c151c);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            view.setPadding(pad + insets.getSystemWindowInsetLeft(), pad + insets.getSystemWindowInsetTop(),
                    pad + insets.getSystemWindowInsetRight(), pad + insets.getSystemWindowInsetBottom());
            return insets;
        });
        setContentView(root);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        feed.save(state);
        super.onSaveInstanceState(state);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        photo.permissionResult(request, results);
    }

}
