# EyeWHO · On-device face detection over USB

This standalone test uses the classic [ESP-WHO](https://github.com/espressif/esp-who) two-stage human face detector via the ESP-DL libraries shipped with Arduino-ESP32 2.0.17. It uses the original ESP32 target and the shared ESP32-EYE camera pin configuration. It does not require the current ESP-WHO framework checkout. MSR01 proposes regions and MNP01 refines them into boxes and landmarks. This is face detection only. There is no enrollment or identity matching.

## Flash and test

Close any other camera session. Uploading replaces the running application. From the repository root run

```bash
.buildenv/bin/pio run -d firmware/EyeWHO -t upload --upload-port /dev/ttyUSB0
.buildenv/bin/pio device monitor -p /dev/ttyUSB0 -b 921600 --eol LF
```

Type **DETECT** and press Enter. Each request returns one JSON line. Try an empty scene and then a well-lit face near the camera. A count of zero is a valid result. Use **INFO SYSTEM**, **INFO MEMORY** or **INFO CAMERA** for diagnostics. Exit the monitor with Ctrl+C before using Python.

## View or save the image

Open [eye_who.ipynb](../../eye_who.ipynb) with the project .venv and run all cells. Select the USB port and click **Capture once** or **Start live**. Expand **ESP32 reply** for the JSON. **Stop** releases the port after the current request. **Save frame** saves the displayed pair. Turning **Auto-save faces** on starts live capture if idle. Turning it off leaves preview running. The last saved detection remains visible below the preview. While enabled it saves an annotated PNG and matching JSON for every positive frame in `captures/eyewho/faces/`. Alternatively this command prints JSON and saves the original JPEG, matching JSON and annotated PNG under `captures/eyewho/`.

```bash
.venv/bin/python -m utils.eye_who --port /dev/ttyUSB0
```

## Wire format

Send one ASCII command ending in LF. **DETECT JPEG** replies with a JSON line followed by exactly `jpeg_bytes` binary bytes without a trailing delimiter. Use a binary reader for this command. **DETECT** sends only JSON with `jpeg_bytes` set to zero. A line beginning with ERR indicates failure.

Use **SET SIZE QVGA** (320 × 240, default) or **SET SIZE VGA** (640 × 480), or select the matching Resolution button in the notebook during preview. Both modes use 320 × 240 inference. The board decodes VGA at half size into RGB565 and doubles box and landmark coordinates for the original JPEG. QVGA uses RGB888. VGA can reduce FPS due to the larger JPEG. The JPEG stays unchanged. Python draws the reported boxes and landmarks on a separate copy.

| Field | Meaning |
|---|---|
| frame | Request sequence since boot |
| inference_us | Time for both detection stages in microseconds, excluding capture, decoding and USB transfer |
| count | Number of returned faces, capped at five |
| score | Detector score |
| box | Left, top, right, bottom in original image pixels |
| landmarks | Pairs of x and y coordinates in image pixels |

The monitor and notebook share one serial port. No Wi-Fi, GPU or laptop inference is required.
