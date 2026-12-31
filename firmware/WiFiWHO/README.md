# WiFiWHO · Compare two face detectors on one JPEG

This original ESP32-EYE build combines the [EyeWHO detector](../shared/FaceDetector.h) with the [WiFiCamera TCP server](../shared/WiFiServerEye.h). The Android app uses bundled [ML Kit face detection](https://developers.google.com/ml-kit/vision/face-detection/android) offline. Both detectors locate faces without identifying people.

## Run

1. Close serial clients. Flash from the repository root. This replaces the existing firmware and uses the 3 MB huge_app layout on 4 MB flash. It has no second OTA application slot. Back up any files in flash storage before switching layouts.
2. Install the [Android app](../../applications/EyeCameraAndroid/README.md) version 1.3 or later.
3. Press lowercase **i** in the serial monitor at 115200 baud or use Connect USB in the app to obtain the Wi-Fi credentials. The firmware shares the WiFiCamera NVS settings. Connect only the phone to ESP32-EYE Wi-Fi and stay connected without internet.
4. Choose **Open ESP32-EYE → Mode → Hybrid faces → Start**. Try an empty scene and then a close, well-lit face. Save captures using the viewer's photo button.

```bash
.buildenv/bin/pio run -d firmware/WiFiWHO -t upload --upload-port /dev/ttyUSB0
.buildenv/bin/pio device monitor -p /dev/ttyUSB0 -b 115200
```

## Interpretation

Green solid boxes and dots come from the ESP32 MSR01 and MNP01 stages. Blue dashed boxes and dots come from Android. Landmark sets can differ. The app displays both counts, detector timings and end-to-end FPS. ESP timing covers the two inference stages. Android timing covers input construction, task dispatch and completion. Neither includes Wi-Fi transfer. Initial calls may be slower. Agreement alone cannot establish accuracy.

The viewer supports QVGA (320 × 240) and VGA (640 × 480). ESP-WHO always processes 320 × 240 and scales its coordinates for VGA. Android processes the full JPEG. Regular SNAP, settings and Android YOLO modes remain available.

## Protocol

TCP port 3333 accepts one client. INFO SYSTEM returns firmware WiFiWHO 1. Send SET SIZE QVGA or SET SIZE VGA before DETECT or DETECT JPEG. The [EyeWHO response format](../EyeWHO/README.md) uses one JSON line, then exactly jpeg_bytes original JPEG bytes when requested. A no-face result still has an image. Android waits for both detectors before drawing or requesting the next frame. The existing WiFiCamera Python notebook checks its original firmware ID and is not a WiFiWHO client.
