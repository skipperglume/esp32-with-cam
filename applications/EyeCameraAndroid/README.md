# Eye Camera for Android

This native viewer connects directly to the ESP32-EYE over Wi-Fi. It displays one JPEG at a time using the existing WiFiCamera TCP protocol. ESP32 frames stay in memory. Both live viewers can save the displayed frame.

## Save a photo

Select a mode and tap **Take photo** once the desired result appears. The gallery album **Pictures/Eye Camera** contains the JPEG at preview resolution, including any visible detection labels, boxes or pose joints. **None** saves a plain frame. Android 8 and 9 require storage permission to save.

## Inspect ESP32 frames (v1.3)

Swipe the control rows horizontally for more buttons. In landscape the preview stays beside a scrollable panel. **Pause** freezes the displayed frame. **Next frame** requests one new image while paused. **Resume** restarts continuous capture. A periodic INFO CAMERA request keeps the socket open while paused. Changing mode resumes playback.

In **Hybrid faces** the following controls are available.

- **ESP-WHO** and **Android** independently show boxes and landmarks. Change them while paused to inspect the same pixels. **Scores** shows ESP-WHO confidence percentages. ML Kit does not supply an equivalent face score.
- **ESP-WHO ≥** filters green boxes, landmarks, counts and saved ESP-WHO data from 50% to 100%, including the selected score. Drag while paused to review the same frame. Changing the threshold resets Last detection to the current qualifying frame or clears it. At 50% either detector can trigger saving and Last detection. Above 50% a qualifying ESP-WHO face is required. Blue Android results remain independent. The JSON button always shows the original unfiltered metadata.
- **JSON** opens the ESP32 metadata for the frame visible at the time of the tap. **Last detection** opens a snapshot of the latest positive frame with both overlays and its ESP32 JSON. It stays available through empty frames until the next session or leaving the viewer.
- **Auto-save** starts off. Enable it to save one PNG with both overlays and a matching JSON with ESP32 metadata and Android boxes for each qualifying displayed frame. Display toggles do not affect these files. Look in **Download/Eye Camera**. The counter reports completed pairs. Saving can reduce FPS and fill storage quickly. Stop or leave hybrid mode to disable it.
- **Take photo** saves the displayed view with your current overlay choices to Pictures.

## Both cameras

Join the ESP32-EYE Wi-Fi network and tap **Open both cameras**. Grant phone camera access. The phone preview appears above the ESP32 preview in portrait and on the left in landscape. Each has its own **Mode** button and starts with inference off. Use **Settings** beside the ESP32 mode to adjust the board after it connects. Tap **Start** to reconnect after a disconnect.

**Take both photos** saves the two displayed frames with overlays in Pictures/Eye Camera. The filenames share a timestamp and end in _Phone.jpg and _ESP32.jpg. The cameras expose independently, so the two images can differ slightly in time.

## Detection modes

For **Hybrid faces**, flash [WiFiWHO](../../firmware/WiFiWHO/README.md) and choose **Open ESP32-EYE → Mode → Hybrid faces → Start**. Green solid boxes are ESP-WHO and blue dashed boxes are Android ML Kit. The app compares one VGA or QVGA JPEG at a time. Update WiFiWHO before using VGA. Both models run offline. Regular WiFiCamera firmware supports the other modes.

Tap **Mode** in either live viewer. **None** is the default and skips inference. **Detection** draws labeled boxes. **Pose estimation** draws people and visible joints. Both run locally on the phone with ONNX Runtime. Inference runs before displaying each frame and may lower the frame rate.

On ESP32-EYE, VGA (640 × 480) is the default. QVGA (320 × 240) uses less bandwidth but has less detail. Both are scaled proportionally and padded to 640 × 640 for YOLO26. Boxes and joints are mapped back to the original frame. On both cameras, the **YOLO ≥** slider sets the minimum detection or person score from 1% to 100% (default 25%). A score equal to the cutoff passes. Changing it redraws the displayed frame, even when paused. Individual pose joints still require 50% confidence.

The exported models and class labels are included in app/src/main/assets. To regenerate from the repository's models/yolo checkpoints, run export_models.py with the project's Python environment plus onnx and onnxruntime. The script tests both exports using the Ultralytics bus sample.

## Live phone camera

Choose **Open phone camera** and allow camera access. The live preview uses the back camera when available, otherwise the front camera. Both phone-only and dual mode require native 640 × 480 CameraX frames. Preview, inference and saved frames keep the sensor orientation, so the image may appear sideways in portrait. Rotating the screen changes the layout only. If VGA is unavailable the phone feed reports an error. Tap **Mode** to change models. No ESP32 connection is needed.

## Test a still photo

Choose **Take test photo**. The app checks for camera hardware and a capture app. Take a picture and confirm it in the system camera. **Capture passed** means the viewer decoded a real photo. Check the preview, dimensions and file size. Try cancelling and taking another picture.

The app requests a full-size photo using a temporary URI grant. It keeps one temporary file in its private cache and replaces it on the next attempt. It does not publish to the gallery. The camera app controls the capture itself. This checks still capture. It does not test continuous CameraX access.

## Adjust the live image

After starting the ESP32 stream, tap **Settings**. Scroll below the preview and release a slider to send its value. Switch off auto exposure or auto gain to enable its manual slider. Lower JPEG quality numbers give higher image quality. Tap **Done** to expand the preview. The app reads current sensor values on connection.

## Set up Wi-Fi over USB

Connect the powered WiFiCamera or WiFiWHO board to a USB host capable phone with an OTG data cable. In **Open ESP32-EYE**, tap **Connect USB** and grant access. The app sends lowercase **i** at 115200 baud. **Copy password** puts the password on the clipboard without closing the dialog.

With updated firmware, **Generate new Wi-Fi password** appears in the USB details dialog. Confirm once and keep USB attached. The app sends `ROTATE WIFI` followed by LF over serial only. The board saves a new random password and restarts, disconnecting Wi-Fi clients. The SSID stays the same. The app checks for a changed password on the same SSID. If interrupted, use **Connect USB** again to read the current password. If Android still uses the old password, forget the saved network before reconnecting. Older firmware supports reading credentials only.

Choose **Connect Wi-Fi**. On Android 11 and newer, approve saving the network. On older phones, copy the password first and select the printed network in Wi-Fi settings. If Android does not switch automatically, select the network manually. Disconnect the laptop from the board first. Keep the board powered, accept the no-internet connection, close the dialog and tap **Start**.

## Connect to ESP32-EYE manually

1. Install the app on Android 8 or later. Power the board with [WiFiCamera firmware](../../firmware/WiFiCamera/README.md). Press **i** in the serial monitor at 115200 baud to read its Wi-Fi credentials.
2. Stop the laptop notebook and **disconnect the laptop from ESP32-EYE Wi-Fi**. The access point allows one station. Disable auto-connect for that network on the laptop if it keeps reconnecting.
3. On Android, join the printed ESP32-EYE network and choose to stay connected without internet. Choose **Open ESP32-EYE** and tap **Start**. Use Back to return to the chooser. The app binds its TCP socket to Wi-Fi even when cellular data is active.
4. Tap the resolution button to switch between VGA and QVGA. The readout shows received dimensions, average frames per second and the latest compressed JPEG size. Rotate for landscape. Stop closes the socket and freezes the last image. Leaving the app closes the socket and clears the image.

If the connection fails, check the stage in the status message. Wi-Fi means the app could not reach 192.168.4.1 on port 3333. INFO SYSTEM checks firmware identity. SET SIZE changes the sensor resolution. SNAP requests one image. After a board reset or network change, reconnect and tap Start again.

The ESP32 hosts both the Wi-Fi access point and the TCP server. The phone initiates the connection and requests JPEGs. No phone server or router is required.

## Build from source

Open this directory in Android Studio with Android SDK 35 and the bundled JDK. From a terminal use the project wrapper and a full JDK. Adjust the Android Studio path below if needed.

```bash
export JAVA_HOME="$HOME/Downloads/android-studio-rabbit3-patch1-linux/android-studio/jbr"
"$JAVA_HOME/bin/javac" -version
./gradlew :app:assembleDebug
```

The APK is in `app/build/outputs/apk/debug/app-debug.apk`. Use `./gradlew` to avoid picking up an older system Gradle.

Run the standalone protocol test with a JDK.

```bash
mkdir -p build/test
javac -d build/test app/src/main/java/local/eye/CameraLink.java tests/LinkTest.java
java -cp build/test local.eye.LinkTest
```




To make the IDE accessible from the command line, please add '/home/skipper/Downloads/android-studio-rabbit3-patch1-linux/android-studio/bin' to the $PATH variable and use 'studio' to run commands.