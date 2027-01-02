package local.eye;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.Button;
import java.util.function.Consumer;
import java.util.function.Supplier;

enum Mode {
    NONE("None"), POSE("Pose estimation"), DETECTION("Detection"), HYBRID("Hybrid faces");

    final String label;

    Mode(String label) {
        this.label = label;
    }

    static Button button(Context context, boolean allowHybrid, Supplier<Mode> current, Consumer<Mode> select) {
        Button button = new Button(context);
        String[] labels = allowHybrid
                ? new String[]{NONE.label, POSE.label, DETECTION.label, HYBRID.label}
                : new String[]{NONE.label, POSE.label, DETECTION.label};
        button.setText("Mode: " + current.get().label);
        button.setOnClickListener(v -> new AlertDialog.Builder(v.getContext())
                .setTitle("Detection mode")
                .setSingleChoiceItems(labels, current.get().ordinal(), (dialog, index) -> {
                    Mode mode = values()[index];
                    select.accept(mode);
                    button.setText("Mode: " + mode.label);
                    dialog.dismiss();
                }).show());
        return button;
    }
}
