# ESP32-EYE over USB

[WiFiWHO](firmware/WiFiWHO/README.md) compares ESP32 and Android face detection on the same JPEG over Wi-Fi.

[Shared firmware components](firmware/shared/README.md) documents microphone acquisition, audio statistics and build checks.

Try [EyeWHO](firmware/EyeWHO/README.md) for on-device USB face detection and [eye_who.ipynb](eye_who.ipynb) for paired images and results.

Try [EyeSR](firmware/EyeSR/README.md) for offline wake-word recognition on the ESP32-EYE with live serial results.

For direct phone preview without a laptop, see [Eye Camera for Android](applications/EyeCameraAndroid/README.md).

For wireless preview and local object detection or pose, see [WiFiCamera setup](firmware/WiFiCamera/README.md) and [wifi_camera_yolo.ipynb](wifi_camera_yolo.ipynb).

For live USB camera preview and snapshots, see [SerialCamera](firmware/SerialCamera/README.md) and [serial_camera.ipynb](serial_camera.ipynb).

For calls on Linux, see [VirtualMic](firmware/VirtualMic/README.md) for the standalone streaming firmware and use [virtual_microphone.ipynb](virtual_microphone.ipynb) to control the PipeWire bridge.

See [EyeUSB](firmware/EyeUSB/README.md) for camera firmware, build instructions and the USB command reference.

Try [TimingRTOS](rtos/TimingRTOS/README.md) to compare five clocks, queue policies and task priorities in a [Jupyter dashboard](timing_rtos.ipynb).

Try [PiRTOS](rtos/PiRTOS/README.md) for a standalone FreeRTOS lesson on scheduling and dual-core computation.

For microphone-only firmware, see [EyeMic](firmware/EyeMic/README.md). It has a separate PlatformIO project and runs at 921600 or 460800 baud.

Run from this folder on the laptop. Python runs on the laptop. The original ESP32-EYE needs compatible firmware to send images through its USB serial bridge.

```bash
python3 -m venv .venv
source .venv/bin/activate
python -m pip install -r requirements.txt
python -m utils.diagnose
```

## Serial permissions

On this laptop /dev/ttyUSB0 belongs to dialout. To grant only your account temporary access until unplugging, run the following after confirming the port.

```bash
sudo setfacl -m "u:$USER:rw" /dev/ttyUSB0
python -m utils.diagnose
python -m utils.monitor --port /dev/ttyUSB0 --seconds 20
```

Press RST while listening to inspect boot messages. Opening a port may also reset the board. Close other serial monitors before capture or upload. If the firmware already reports ESP32-EYE is ready, skip uploading.

## Troubleshoot serial timeouts and busy ports on Linux

If a notebook reports `TimeoutError: No reply to INFO CAMERA`, a capture times out waiting for a JPEG header, or an upload reports `Device or resource busy`, check whether another program has the serial port open. Two readers can split the incoming bytes, so a monitor may receive part or all of a reply intended for Python.

Run either command in a separate terminal while the problem is happening. Substitute the port shown by `python -m utils.diagnose` if it differs.

```bash
fuser -v /dev/ttyUSB0
lsof /dev/ttyUSB0
```

- `fuser -v` gives a quick list of processes using the device. Look at `USER`, the process ID (`PID`), and `COMMAND` to identify a monitor or Python process.
- `lsof` lists open file handles for the device. Each row shows the command, PID, user, and file descriptor (`FD`). For example, `3u` means descriptor 3 is open for reading and writing. Compare PIDs to see whether multiple programs have the port open.

Both commands only inspect the port. If you see `pio` running the serial monitor, press **Ctrl+C** in its terminal. For a Python session, exit the `with eye:` block or close its serial connection. Check the port again, then retry the failed cell or upload.

No process listed means no visible holder was found at that moment. If the timeout persists, check the device path, serial permissions, and installed firmware. A `Permission denied` error is covered under [Serial permissions](#serial-permissions).

## Build and upload with PlatformIO

For the original ESP32-EYE, run these commands from the project directory. The upload replaces the installed application. Close any serial monitor first.

```bash
python3 -m venv .buildenv
.buildenv/bin/pip install platformio esptool
.buildenv/bin/esptool --port /dev/ttyUSB0 flash-id
.buildenv/bin/pio run -d firmware/EyeUSB
.buildenv/bin/pio run -d firmware/EyeUSB -t upload --upload-port /dev/ttyUSB0
.venv/bin/python -m utils.camera_info
```

The INFO response shows the PSRAM capacity visible to Arduino, free PSRAM, camera initialization result and sensor ID. Expect ESP_OK and a nonzero PSRAM size. The WROVER build profile enables PSRAM and the sketch sets the ESP32-EYE camera pins.

## Alternative Arduino IDE upload

Uploading replaces the running application. Preserve your current firmware first if you need it. For the original ESP32-EYE only, open firmware/EyeUSB/EyeUSB.ino in Arduino IDE with Espressif's esp32 board package 3.x. Select ESP32 Wrover Module with PSRAM enabled and the detected port, then upload. Check for ESP32-EYE is ready using `python -m utils.monitor`. The sketch uses [Espressif's ESP_EYE pin mapping](https://github.com/espressif/arduino-esp32/blob/master/libraries/ESP32/examples/Camera/CameraWebServer/camera_pins.h).

## Take photos

```bash
python -m utils.capture --port /dev/ttyUSB0
jupyter lab capture.ipynb
```

Either interface saves timestamped 640 × 480 JPEGs in captures/. Allow several seconds per image. The sketch accepts SNAP followed by a newline at 115200 baud and returns a JPEG length line followed by binary data. Other firmware may use a different protocol. No Wi-Fi is required.

### TESTS: Run the offline camera, microphone and RTOS tests in [tests/](tests/) from the project root.

```bash
.venv/bin/python -m unittest discover
```

## EyeUSB 2 diagnostics

Open diagnostics.ipynb from the project root. Run All prints device information including the MAC address, samples memory for five seconds and saves one QVGA photo before restoring the original settings. Keep executed copies private if they contain sensitive images or identifiers.

```python
from utils.esp32eye import ESP32Eye

with ESP32Eye("/dev/ttyUSB0") as eye:
    print(eye.system_info())
    print(eye.memory_info())
    print(eye.camera_info())
    eye.configure(size="QVGA", quality=16, brightness=1)
    print(eye.capture())
```

Opening the USB port can reset the board. Keep changes and capture inside the same with block. Standalone calls open and close the port individually. Settings return to VGA, quality 12 and brightness 0 on reset. Use VGA (640 × 480) or QVGA (320 × 240), JPEG quality 10–40 (lower means less compression) and brightness −2 through 2.

INFO SYSTEM, INFO MEMORY and INFO CAMERA return one JSON line each. SET SIZE, SET QUALITY and SET BRIGHTNESS take one space-separated value and return the camera report. Errors start with ERR. The original INFO and SNAP commands remain available.

## How the USB connection works

The laptop sends commands over USB serial at 115200 baud. On the ESP32-EYE, [EyeUSB.ino](firmware/EyeUSB/EyeUSB.ino) initializes the camera once per boot in `setup()`. Each pass through `loop()` checks for a command and handles it if one is available.

```text
              LAPTOP                               ESP32-EYE
┌───────────────────────────────────┐    ┌─────────────────────────────┐
│ diagnostics.ipynb   capture.ipynb │    │         EyeUSB.ino          │
│         │                 │       │    │             │               │
│         ▼                 ▼       │    │             ▼               │
│    esp32eye.py ───► capture.py    │    │          setup()            │
│         │                 │       │    │             │               │
│         └────────┬────────┘       │    │             ▼               │
│                  ▼                │    │          loop() ◄────────┐  │
│             diagnose.py           │    │             │            │  │
│                  │                │    │             ▼            │  │
│                  ▼                │ USB│      Read command        │  │
│               pySerial ◄──────────┼───►│      Send response       │  │
│                                   │    │             ↕            │  │
│                                   │    │      Camera / memory ────┘  │
└───────────────────────────────────┘    └─────────────────────────────┘
```

[diagnostics.ipynb](diagnostics.ipynb) uses [esp32eye.py](utils/esp32eye.py) for device queries, settings and capture. [capture.ipynb](capture.ipynb) calls [capture.py](utils/capture.py) directly. Both paths share the JPEG reader and use [diagnose.py](utils/diagnose.py) to open the serial port.

## How a USB snapshot travels to disk

The example below shows a 10,026-byte photo. Each command and header ends with a newline (`\n`). The number in the header tells Python exactly how many binary bytes to read. It varies with the scene and camera settings.

```text
Python on laptop                         ESP32-EYE
     │                                       │
     │──────────── SNAP\n ──────────────────►│
     │                                       │ Discard queued frame
     │                                       │ Acquire fresh JPEG in PSRAM
     │◄─────────── JPEG 10026\n ─────────────│
     │◄─────────── 10026 binary bytes ───────│
     │                                       │ Release frame buffer
     │ Validate JPEG                         │ Wait for next command
     │ Save to captures/                     │
     ▼ Return file path                      │
```

If the camera fails, the firmware sends an `ERR` line instead of a JPEG header. Python checks the received length and decodes the JPEG before saving it, so an incomplete transfer does not create a photo file.

## Adjust a saved photo

Open [color_balance.ipynb](color_balance.ipynb) to compare the latest JPEG with an adjusted preview. Tune black and white points, gamma, RGB gains and saturation. Export is optional and saves a separate PNG. No serial connection or firmware changes are needed.

## EyeUSB 2.1 color and exposure controls

Upload the updated firmware before using the new controls. Restart the notebook kernel to reload `utils.esp32eye`.

```python
from utils.esp32eye import ESP32Eye
from IPython.display import Image, display

with ESP32Eye("/dev/ttyUSB0") as eye:
    print(eye.configure(contrast=1, saturation=1, white_balance=True,
                        awb_gain=True, wb_mode=0, auto_exposure=True, auto_gain=True))
    display(Image(filename=str(eye.capture())))
```

| Python option | Accepted values |
|---|---|
| contrast, saturation | −2 to 2 |
| white_balance, awb_gain, auto_exposure, auto_gain, lens_correction | True or False |
| wb_mode | 0 for automatic, 1–4 for sensor presets |
| exposure | 0–1200 in sensor units |
| gain | 0–30 in sensor units |

Python disables the corresponding automatic control before setting manual exposure or gain. For direct serial use, send `SET AUTO_EXPOSURE 0` before `SET EXPOSURE 300`, for example. All setting names use uppercase on the wire and switches use 0 or 1. INFO CAMERA reports driver settings, which may differ from instantaneous values chosen by automatic controls.

## Microphone analysis

Open [microphone.ipynb](microphone.ipynb) for audio playback, waveform, FFT and spectrogram plots. The demo and WAV file modes run offline. USB recording requires [EyeMic firmware](firmware/EyeMic/README.md), which replaces the camera application when flashed.

## YOLO sample images

Open [yolo.ipynb](yolo.ipynb) with the project .venv kernel and run all cells. The test uses CPU inference on the bundled bus and Zidane photos. No ESP32 connection is needed. The first run downloads YOLO26n weights if missing.

To install the optional dependencies in a fresh project environment after installing requirements.txt, run the following from the repository root.

```bash
uv pip install --python .venv/bin/python --torch-backend cpu -r requirements-yolo.txt
```

### Separate CPU and NVIDIA GPU benchmarks

For this project's RTX 5090 Laptop GPU setup, install the CUDA 13.2 builds in the same environment. They also support CPU inference.

```bash
uv pip install --python .venv/bin/python --torch-backend cu132 'torch==2.16.0+cu132' 'torchvision==0.29.2+cu132'
```

Restart the notebook kernel after switching builds. Run the imports, weights and **Benchmark setup** cells in [yolo.ipynb](yolo.ipynb). Run **CPU only** and **NVIDIA GPU only** independently, then compare their median times. Each cell launches a fresh process and checks the output device. The GPU test needs access to NVIDIA device files. Each test predicts one image at a time and excludes model loading and warm-up. These rates measure prediction on the two bundled images, excluding camera acquisition and display.

### Browse yoga photos

Run [yolo_pose.ipynb](yolo_pose.ipynb) with the same environment. The **Image** slider selects one file from `yolo_image_tests/`. Toggle the skeleton and boxes or adjust the person confidence threshold. YOLO26n-pose weights are cached in `models/yolo/`. The notebook uses the GPU when available and falls back to CPU.




### 3D cases:


https://www.printables.com/model/1693346-esp-eye-case

https://github.com/cloofsiu/c9-omni-r2/blob/main/cad/C9-Omni-R2-Enclosure-Rev8.1.step