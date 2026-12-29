# EyeUSB 2.1

[EyeUSB.ino](EyeUSB.ino) runs on the original ESP32-EYE. It captures JPEG photos into PSRAM and sends them to Python over USB serial at 115200 baud. The [PlatformIO configuration](platformio.ini) uses the ESP-WROVER-KIT build profile with the camera pins defined in the sketch.

## Build and upload

Run these commands from the **repository root** after [setting up the Python environments](../../README.md). Check the port and replace `/dev/ttyUSB0` if necessary.

```bash
.venv/bin/python -m utils.diagnose
.buildenv/bin/pio run -d firmware/EyeUSB
```

The build produces `firmware/EyeUSB/.pio/build/eye/firmware.bin`. Close any serial monitor or notebook holding the port. Uploading replaces the running application, including EyeMic or an RTOS experiment.

```bash
.buildenv/bin/pio run -d firmware/EyeUSB -t upload --upload-port /dev/ttyUSB0
.venv/bin/python -m utils.camera_info --port /dev/ttyUSB0
```

Check for `camera=ESP_OK` and nonzero PSRAM. For timeouts, see [serial troubleshooting](../../README.md#troubleshoot-serial-timeouts-and-busy-ports-on-linux).

## Take a photo

```bash
.venv/bin/python -m utils.capture --port /dev/ttyUSB0
```

Open [capture.ipynb](../../capture.ipynb) to display photos or [diagnostics.ipynb](../../diagnostics.ipynb) to inspect the board and try camera settings. Opening the port can reset the board. Apply settings and capture in one session.

```python
from utils.esp32eye import ESP32Eye

with ESP32Eye("/dev/ttyUSB0") as eye:
    print(eye.configure(size="VGA", quality=12, brightness=0))
    print(eye.capture())
```

## Serial command reference

Send one newline-terminated command at a time. Errors begin with `ERR`.

| Command | Response or accepted values |
|---|---|
| `INFO` | Plain-text PSRAM and camera status |
| `INFO SYSTEM`, `INFO MEMORY`, `INFO CAMERA` | JSON report for the requested subsystem |
| `SET SIZE` | VGA (640 × 480) or QVGA (320 × 240) |
| `SET QUALITY` | 10–40, lower values give less JPEG compression |
| `SET BRIGHTNESS`, `SET CONTRAST`, `SET SATURATION` | −2 to 2 |
| `SET WHITE_BALANCE`, `SET AWB_GAIN`, `SET AUTO_EXPOSURE`, `SET AUTO_GAIN`, `SET LENS_CORRECTION` | 0 or 1 |
| `SET WB_MODE` | 0–4 |
| `SET EXPOSURE`, `SET GAIN` | 0–1200 and 0–30 respectively |
| `SNAP` | A line containing `JPEG` and the byte count, then exactly that many binary bytes |

Append a space and value to each setting, for example `SET SIZE QVGA`. Successful changes return the camera settings as JSON. Disable automatic exposure or gain before setting its manual value. The Python client handles this automatically.
