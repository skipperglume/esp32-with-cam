# Eye Camera for Android

This native viewer connects directly to the ESP32-EYE over Wi-Fi. It displays one JPEG at a time using the existing WiFiCamera TCP protocol. ESP32 frames stay in memory. This version does not run YOLO or save photos.

## Test the phone camera

Choose **Open phone camera** without connecting the ESP32. The app checks for camera hardware and a capture app. Take a picture and confirm it in the system camera. **Capture passed** means the viewer decoded a real photo. Check the preview, dimensions and file size. Try cancelling and taking another picture.

The app requests a full-size photo using a temporary URI grant. It keeps one temporary file in its private cache and replaces it on the next attempt. It does not publish to the gallery. The camera app controls the capture itself. This checks still capture. It does not test continuous CameraX access.

## Connect to ESP32-EYE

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