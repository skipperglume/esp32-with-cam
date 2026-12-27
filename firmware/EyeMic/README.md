# EyeMic · original ESP32-EYE

Standalone microphone firmware. No camera initialization, Wi-Fi or external wiring. The onboard I²S microphone uses I²S1 with BCLK GPIO26, WS GPIO32 and data GPIO33. The sketch takes the upper 16 bits of left-channel 32-bit slots and sends mono signed little-endian PCM at 16 kHz. Only a recording command transmits audio.

## Build and flash

Use the [repository setup](../../README.md) to create the PlatformIO and Python environments. Run these commands from the **repository root**. Close monitors and notebooks using the serial port. Uploading replaces the running application.

```bash
.buildenv/bin/pio run -d firmware/EyeMic -e mic
.buildenv/bin/pio run -d firmware/EyeMic -e mic -t upload --upload-port /dev/ttyUSB0
.buildenv/bin/pio device monitor -d firmware/EyeMic -e mic --port /dev/ttyUSB0
```

The default runtime rate is **921600 baud, 8N1**. For a less demanding connection, substitute `mic460` for `mic` in all three commands and reflash. That build uses **460800 baud**. Both use 460800 for uploading. The original bootloader may briefly print unreadable text at reset.

Alternatively open EyeMic.ino in Arduino IDE with the ESP32 Wrover Module profile and Arduino-ESP32 2.0.17. Set the monitor to 921600 with newline endings. To use the fallback in the IDE change the default MIC_BAUD in the sketch.

## Check the signal

Send `INFO MIC` followed by Enter. Expect JSON with status ESP_OK. This checks driver setup. Send `MIC LEVEL` several times in quiet conditions and again while speaking. RMS and peak are raw sample magnitudes over 200 ms. Check that they respond to sound. Constant zero or full-scale readings warrant checking the board variant, microphone channel and sample alignment.

## Record on the laptop

Exit the monitor with Ctrl+C. Choose a new output filename for each take.

```bash
.venv/bin/python firmware/EyeMic/record.py --port /dev/ttyUSB0 --seconds 5 --output mic.wav
```

Add `--baud 460800` for mic460. Play the file locally and check for audible speech and dropouts. The receiver uses PySerial and Python's wave module. If a transfer fails, wait for the requested duration to finish or reset the board before retrying.

## Wire format

Commands end in LF. Send only one at a time. `MIC RECORD N` accepts integer seconds from 1 through 30. After draining stale buffers, the device sends 50 blocks per second. Each starts with `PCM index 640\n` (index starts at zero), then exactly 640 binary bytes. Read by length because samples can contain newlines. The final line is `END block_count\n`. Errors start with `ERR`. The 32,000 bytes/s audio payload plus framing fits both configured rates. Block counts detect framing problems but cannot guarantee uninterrupted acquisition.

To restore camera firmware, run `.buildenv/bin/pio run -e eye -t upload --upload-port /dev/ttyUSB0` from the repository root and reconnect at 115200 baud.
