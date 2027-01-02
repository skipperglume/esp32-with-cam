# WiFiCamera for ESP32-EYE

The board hosts a private 2.4 GHz access point. The laptop requests one JPEG at a time over TCP and runs detection or pose locally. No router, cloud service or laptop server is required. USB supplies power and is used for flashing and connection details.

## 1. Prepare the laptop

Before switching networks, install the [project and YOLO dependencies](../../README.md#yolo-sample-images). Run [yolo.ipynb](../../yolo.ipynb) for detection or [yolo_pose.ipynb](../../yolo_pose.ipynb) for pose to cache the weights. The notebook expects `models/yolo/yolo26n.pt` and `models/yolo/yolo26n-pose.pt` respectively. Camera-only preview needs only the base project requirements.

## 2. Flash the board

Stop any serial camera or microphone session. Uploading replaces the running firmware. From the repository root run these commands or select the wificamera environment in PlatformIO.

```bash
.buildenv/bin/pio run -d firmware/WiFiCamera -t upload --upload-port /dev/ttyUSB0
.buildenv/bin/pio device monitor -p /dev/ttyUSB0 -b 115200
# For executing commands like: ROTATE WIFI
.buildenv/bin/pio device monitor -p /dev/ttyUSB0 -b 115200 --eol LF --echo
```

Press lowercase **i** in the serial monitor to print the current SSID, password and address. On first boot the firmware saves a new password in nonvolatile storage (NVS). It survives resets. Forget the previous network on the laptop once when upgrading from the version that changed passwords on every boot. Keep the board powered. If the monitor shows a camera initialization error, check that the board is an ESP32-EYE with working PSRAM.

## 3. Connect and preview

1. Join the printed **ESP32-EYE-…** network on the laptop. Stay connected when Linux reports no internet. Only one Wi-Fi station can join. Keep the password private. TCP has no additional authentication or encryption.
2. Open [wifi_camera_yolo.ipynb](../../wifi_camera_yolo.ipynb) at the repository root and run all cells with the project .venv kernel.
3. Enter the printed IP address without the port (normally `192.168.4.1`). Select **Camera only** and **Start** to verify the picture.
4. Click **Stop**, choose **YOLO26n detection** or **YOLO26n pose**, select **cuda:0** for the NVIDIA GPU or **cpu**, and start again. The notebook processes each JPEG locally before asking for the next one.
5. Adjust exposure, colors, flips or resolution during preview. Camera presets are shared with SerialCamera. **Save original** saves the unannotated JPEG in `captures/`.

If the board resets, stop the notebook, reconnect using the saved password and restart the preview. If the client times out, verify the Wi-Fi network and camera IP. Close any other camera client. The firmware releases an idle connection after 30 seconds.

## Protocol

The server listens on TCP port 3333. Use one client and one outstanding request. The shared [camera implementation](../shared/EyeCamera.h) handles the [EyeUSB commands](../EyeUSB/README.md). Each ASCII command ends in a newline. INFO SYSTEM identifies WiFiCamera 1. SNAP returns a JPEG header containing the byte count followed by exactly that many binary bytes. The client closes the socket on exit. A disconnected laptop leaves the board waiting for a new connection.

## Connection diagnostics

Keep the serial monitor open at 115200 baud. Press **i** to get the current credentials without resetting the board. Avoid sharing the password in logs.

| Last message | What to check next |
|---|---|
| Camera address only | Forget the old network, enter the current password and disconnect other stations. |
| Wi-Fi station joined | Wait for DHCP. Check that the laptop uses automatic IPv4 configuration. |
| DHCP address assigned | Check the laptop address with `ip -4 addr` and test `ping -c 3 192.168.4.1`. Then start Camera only in the notebook. |
| Camera TCP client connected | The notebook reached the board. Check its status for capture or inference errors. |
| Wi-Fi station left | Check whether Linux switched back to a network with internet access. |

If boot messages repeat without pressing reset or reopening the monitor, try a short USB cable and a direct laptop USB port.
