package local.eye;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.widget.*;
import java.util.function.Consumer;

/** UI-thread control. Keep the original frame so lowering the cutoff restores boxes. */
final class YoloConfidence extends LinearLayout {
    private final SeekBar slider;
    private final Consumer<Bitmap> display;
    private Yolo.Result current;

    YoloConfidence(Context context, Consumer<Bitmap> display) {
        super(context);
        this.display = display;
        TextView label = new TextView(context);
        label.setTextColor(Color.WHITE);
        addView(label);
        slider = new SeekBar(context);
        slider.setContentDescription("Minimum YOLO confidence percent");
        slider.setMin(1);
        slider.setMax(100);
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar bar, int percent, boolean user) {
                label.setText("YOLO ≥ " + percent + "%");
                if (current != null) show(current);
            }
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
        });
        slider.setProgress(25);
        addView(slider, new LayoutParams(0, -2, 1));
    }

    void select(Mode mode) {
        current = null;
        setVisibility(mode == Mode.POSE || mode == Mode.DETECTION ? VISIBLE : GONE);
    }

    void show(Yolo.Result result) {
        current = result;
        display.accept(result.render(slider.getProgress() / 100f));
    }
}
