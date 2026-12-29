# VirtualMic for ESP32-EYE

This independent PlatformIO project streams the onboard microphone to a temporary Linux PipeWire input. Use [EyeMic](../EyeMic/README.md) for WAV recording and diagnostics. Only one application runs on the board at a time.

## Build and run

Use the [repository setup](../../README.md) to create the Python and PlatformIO environments. Run these commands from the repository root with PipeWire, pipewire-pulse and pactl available. Close serial monitors and notebooks using the port.

```bash
.buildenv/bin/pio run -d firmware/VirtualMic
```

The next command replaces the installed firmware. Adjust the device path if needed.

```bash
.buildenv/bin/pio run -d firmware/VirtualMic -t upload --upload-port /dev/ttyUSB0
```

For interactive control, open [virtual_microphone.ipynb](../../virtual_microphone.ipynb) in the repository kernel. Run All and click **Start microphone**. The meter shows serial input levels and **Check input** checks Linux registration. Click **Stop** before closing. Use only one bridge at a time.

Start the bridge as your desktop user. The microphone goes live when the bridge starts, even if the call application is muted. The bridge writes no recordings.

```bash
.venv/bin/python firmware/VirtualMic/bridge.py --port /dev/ttyUSB0
```

Select **ESP32-EYE-Microphone** (source name `esp32_eye`) in the call application's input settings. Test the input meter before joining a call. Keep the terminal open. Ctrl+C stops the stream and removes the temporary input. After an abrupt termination, wait three seconds for the board to stop. If a stale source remains, identify its module ID using `pactl list short modules` and unload only that ID with `pactl unload-module ID`.

## Protocol

The sketch boots idle. I²S1 uses GPIO26 for BCLK, GPIO32 for WS and GPIO33 for data. The bridge receives the upper 16 bits of the left slot at 16 kHz over 921600 baud. Commands use LF endings.

| Command | Behavior |
|---|---|
| `MIC STREAM STATUS` | Report VirtualMic version, IDLE or ACTIVE, and format |
| `MIC STREAM START` | Initialize I²S and reply STARTED |
| `PING` | Keep streaming for another three seconds |
| `MIC STREAM STOP` | Release I²S and reply STOPPED |

Each 20 ms packet has a `PCM index 640` line and 640 bytes of signed little-endian mono PCM. The bridge checks packet order and drops packets if the PipeWire FIFO is full. There is no clock drift compensation or automatic gain adjustment.

## Restore EyeMic

Stop the bridge first, then upload the independent recording firmware.

```bash
.buildenv/bin/pio run -d firmware/EyeMic -e mic -t upload --upload-port /dev/ttyUSB0
```
