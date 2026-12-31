package local.eye;

import android.content.Context;
import android.widget.*;
import java.util.Locale;
import java.util.Queue;
import org.json.JSONException;
import org.json.JSONObject;

/** UI changes are consumed by the stream thread between JPEG requests. */
final class CameraSettings extends ScrollView {
    private final LinearLayout rows;
    private final Queue<String> commands;

    CameraSettings(Context context, Queue<String> commands) {
        super(context);
        this.commands = commands;
        rows = new LinearLayout(context);
        rows.setOrientation(LinearLayout.VERTICAL);
        addView(rows);
        setVisibility(GONE);
    }

    void populate(JSONObject state) throws JSONException {
        rows.removeAllViews();
        slider(state, "brightness", "Brightness", -2, 2);
        slider(state, "contrast", "Contrast", -2, 2);
        slider(state, "saturation", "Saturation", -2, 2);
        slider(state, "quality", "JPEG quality (lower is better)", 10, 40);
        CheckBox exposure = toggle(state, "auto_exposure", "Auto exposure");
        manual(exposure, slider(state, "exposure", "Exposure", 0, 1200));
        CheckBox gain = toggle(state, "auto_gain", "Auto gain");
        manual(gain, slider(state, "gain", "Gain", 0, 30));
        toggle(state, "white_balance", "White balance");
        toggle(state, "awb_gain", "AWB gain");
        slider(state, "wb_mode", "White balance mode", 0, 4,
                "Automatic", "Sunny", "Cloudy", "Office", "Home");
        toggle(state, "lens_correction", "Lens correction");
        toggle(state, "horizontal_flip", "Horizontal flip");
        toggle(state, "vertical_flip", "Vertical flip");
        scrollTo(0, 0);
    }

    private void manual(CheckBox automatic, SeekBar bar) {
        bar.setEnabled(!automatic.isChecked());
        automatic.setOnClickListener(v -> bar.setEnabled(!automatic.isChecked()));
    }

    private void send(String key, int value) {
        commands.add("SET " + key.toUpperCase(Locale.ROOT) + " " + value);
    }

    private CheckBox toggle(JSONObject state, String key, String title) throws JSONException {
        CheckBox box = new CheckBox(getContext());
        box.setText(title);
        box.setChecked(state.getInt(key) != 0);
        box.setOnCheckedChangeListener((v, checked) -> send(key, checked ? 1 : 0));
        rows.addView(box);
        return box;
    }

    private SeekBar slider(JSONObject state, String key, String title, int min, int max,
                           String... labels) throws JSONException {
        TextView label = new TextView(getContext());
        rows.addView(label);
        SeekBar bar = new SeekBar(getContext());
        bar.setMax(max - min);
        bar.setProgress(state.getInt(key) - min);
        bar.setContentDescription(title);
        bar.setMinimumHeight(Math.round(48 * getResources().getDisplayMetrics().density));
        SeekBar.OnSeekBarChangeListener listener = new SeekBar.OnSeekBarChangeListener() {
            private boolean dragging;

            @Override public void onProgressChanged(SeekBar view, int position, boolean user) {
                String value = labels.length == 0 ? Integer.toString(position + min) : labels[position];
                label.setText(title + "   " + value);
                if (user && !dragging) send(key, position + min);
            }

            @Override public void onStartTrackingTouch(SeekBar view) {
                dragging = true;
            }

            @Override public void onStopTrackingTouch(SeekBar view) {
                dragging = false;
                send(key, view.getProgress() + min);
            }
        };
        bar.setOnSeekBarChangeListener(listener);
        listener.onProgressChanged(bar, bar.getProgress(), false);
        rows.addView(bar);
        return bar;
    }
}
