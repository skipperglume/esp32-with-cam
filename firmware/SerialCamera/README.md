# ESP32-EYE serial camera

Use [serial_camera.ipynb](../../serial_camera.ipynb) for a live JPEG preview over the USB serial cable. The board runs one firmware at a time. Flashing SerialCamera replaces VirtualMic or EyeUSB. Close any serial monitor and stop the microphone before uploading.

From the repository root, build and upload with PlatformIO.

```bash
.buildenv/bin/pio run -d firmware/SerialCamera
.buildenv/bin/pio run -d firmware/SerialCamera -t upload --upload-port /dev/ttyUSB0
```

Open the notebook from the project root and run all cells. Select the USB port, then click **Start preview**. Choose QVGA (320 × 240) for speed or VGA (640 × 480) for detail. Lower JPEG quality numbers preserve more detail and usually increase transfer time. **Save JPEG** writes the displayed frame to `captures/`. Stop finishes the pending request and closes the port.

The sketch includes [EyeUSB](../EyeUSB/EyeUSB.ino) from the neighboring folder. Keep both folders and the shared camera header in `firmware/shared/` together. It changes the firmware identifier to `SerialCamera 1` and the baud rate to 921600. The notebook verifies the identifier with `INFO SYSTEM`, applies camera settings and repeatedly sends `SNAP`. Each reply contains a JPEG byte count followed by that many binary bytes. At 8N1 the serial link carries at most 92,160 bytes/s before command and capture overhead. FPS varies with scene detail.

This preview runs in Jupyter. It does not register a Linux webcam device.

## Live controls

Expand each section to change image settings, exposure and gain, color correction or orientation during preview. Disable **Auto exposure** or **Auto gain** to use its manual slider. Upload the updated build for the sensor commands `SET HORIZONTAL_FLIP 0|1` and `SET VERTICAL_FLIP 0|1`. The previous build still supports preview with both flips off.

Enter a name and click **Save preset** to write the controls to `presets/serial_camera/<name>.json`. Saving under an existing name replaces that file. Pick a name and click **Load preset** to apply it. **Reset defaults** restores the starting controls without changing the USB port or deleting presets.
