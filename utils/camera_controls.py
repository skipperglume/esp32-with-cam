"""Live SerialCamera controls and named JSON presets."""
import json
from pathlib import Path
import re

import ipywidgets as w


class CameraControls:
    def __init__(self, directory="presets/serial_camera"):
        self.directory = Path(directory)
        self.fields = {}
        panels = []

        def group(title):
            panels.append(w.Accordion(children=[w.VBox()], titles=[title], selected_index=0))

        def add(key, widget):
            self.fields[key] = widget
            panels[-1].children[0].children += (widget,)

        def slider(key, title, low, high, value=0):
            add(key, w.IntSlider(description=title, min=low, max=high, value=value,
                                 continuous_update=False, style={"description_width": "110px"}))

        def toggle(key, title, value=True):
            add(key, w.Checkbox(description=title, value=value))

        group("1. Image settings")
        add("size", w.Dropdown(description="Resolution", options={
            "QVGA (320 × 240 pixels)": "QVGA", "VGA (640 × 480 pixels)": "VGA",
            "UXGA (1600 × 1200 → VGA)": "UXGA"}))
        slider("quality", "JPEG quality", 10, 40, 16)
        slider("brightness", "Brightness", -2, 2)
        slider("contrast", "Contrast", -2, 2)
        slider("saturation", "Saturation", -2, 2)
        group("2. Exposure and gain")
        toggle("auto_exposure", "Auto exposure")
        slider("exposure", "Exposure", 0, 1200, 300)
        toggle("auto_gain", "Auto gain")
        slider("gain", "Gain", 0, 30, 5)
        for key in ("exposure", "gain"):
            w.dlink((self.fields["auto_" + key], "value"), (self.fields[key], "disabled"))
        group("3. Color correction")
        toggle("white_balance", "White balance")
        toggle("awb_gain", "AWB gain")
        add("wb_mode", w.Dropdown(description="WB mode", options={
            "Automatic": 0, "Sunny": 1, "Cloudy": 2, "Office": 3, "Home": 4}))
        toggle("lens_correction", "Lens correction")
        group("4. Image orientation")
        toggle("horizontal_flip", "Horizontal flip", False)
        toggle("vertical_flip", "Vertical flip", False)

        group("5. Notebook zoom and pan")
        add("zoom", w.ToggleButtons(description="Zoom", options={
            "1×": 1.0, "2×": 2.0, "2.5×": 2.5, "4×": 4.0}))
        slider("pan_x", "Left ↔ right", -100, 100)
        slider("pan_y", "Up ↔ down", -100, 100)
        reset_view = w.Button(description="Reset view")
        reset_view.on_click(self.reset_view)
        panels[-1].children[0].children += (reset_view,)

        self.defaults = self.values()
        self.name = w.Combobox(description="Preset", placeholder="Choose or enter a name")
        self.refresh_names()
        self.message = w.Label()
        buttons = []
        for label, action in [("Reset defaults", self.reset), ("Save preset", self.save),
                              ("Load preset", self.load)]:
            button = w.Button(description=label)
            button.on_click(action)
            buttons.append(button)
        self.widget = w.VBox([*panels, self.name, w.HBox(buttons), self.message])

    def values(self):
        return {key: field.value for key, field in self.fields.items()}

    view_keys = ("zoom", "pan_x", "pan_y")

    def view(self):
        return tuple(self.fields[k].value for k in self.view_keys)

    def reset_view(self, _):
        for key in self.view_keys:
            self.fields[key].value = self.defaults[key]

    def settings(self):
        values = self.values()
        for key in self.view_keys:
            del values[key]
        for key in ("exposure", "gain"):
            if values["auto_" + key]:
                del values[key]
        return values

    def refresh_names(self):
        self.name.options = sorted(p.stem for p in self.directory.glob("*.json"))

    def path(self):
        name = self.name.value.strip()
        if not re.fullmatch(r"[\w -]{1,64}", name):
            raise ValueError("Use 1–64 letters, digits, spaces, underscores or hyphens.")
        return self.directory / (name + ".json")

    def apply(self, values):
        if isinstance(values, dict) and values.keys() == self.defaults.keys() - set(self.view_keys):
            values = {**self.defaults, **values}
        if not isinstance(values, dict) or values.keys() != self.defaults.keys():
            raise ValueError("Preset fields do not match this camera.")
        for key, value in values.items():
            field = self.fields[key]
            if (type(value) is not type(self.defaults[key])
                    or isinstance(field, w.IntSlider) and not field.min <= value <= field.max
                    or isinstance(field, (w.Dropdown, w.ToggleButtons)) and value not in field._options_values):
                raise ValueError(f"Invalid preset value for {key}")
        for key, value in values.items():
            self.fields[key].value = value

    def reset(self, _):
        self.apply(self.defaults)
        self.message.value = "Defaults restored"

    def save(self, _):
        try:
            path = self.path()
            self.directory.mkdir(parents=True, exist_ok=True)
            path.write_text(json.dumps(self.values(), indent=2) + "\n", encoding="utf-8")
            self.refresh_names()
            self.message.value = f"Saved {path}"
        except (OSError, ValueError) as error:
            self.message.value = str(error)

    def load(self, _):
        try:
            path = self.path()
            self.apply(json.loads(path.read_text(encoding="utf-8")))
            self.message.value = f"Loaded {path}"
        except (OSError, ValueError) as error:
            self.message.value = str(error)
