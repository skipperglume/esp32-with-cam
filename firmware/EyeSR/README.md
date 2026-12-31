# EyeSR · On-board wake-word test

Say **Hi, Lexin** (approximately “Hi, luh-sheen”). This is a fixed wake-word detector for the original ESP32-EYE. It cannot transcribe arbitrary speech or classify sounds like claps. No Wi-Fi, Python or laptop inference is involved. Serial carries only diagnostics and detections.

## Build and run

Close other serial clients. Flashing replaces the current camera or microphone firmware. From the repository root run

```bash
pio run -d firmware/EyeSR
pio run -d firmware/EyeSR -t upload --upload-port /dev/ttyUSB0
pio device monitor -p /dev/ttyUSB0 -b 115200
```

Alternatively open this folder in PlatformIO and select **Upload and Monitor**. Press RST once if you missed the startup log. Use Ctrl+C to exit the monitor.

On first build, `esp_sr.py` downloads six ESP32 files from [Espressif ESP-SR v1.9.5](https://github.com/espressif/esp-sr/tree/v1.9.5) into the ignored `.pio/sr` folder. It pins the revision and checks each file against `esp_sr.sha256`. The [WakeNet5 model](https://github.com/espressif/esp-sr/blob/v1.9.5/include/esp32/esp_wn_models.h) is linked into the application. No model partition is needed.

## Listening test

1. Wait for READY. Listen in a quiet room for ten seconds and note the baseline RMS and hit count.
2. Speak normally near the microphone. RMS and peak should rise. Ordinary words should usually leave the hit count unchanged.
3. Say “Hi, Lexin” five times with a short pause between attempts. Count the WAKE lines. Repeat at a greater distance to compare.

Illustrative output with example values

```text
MIC | rms=6.2 | peak=34 | max_inference_us=8500 | hits=0
WAKE | t=4321 ms | Hi Lexin | id=1 | hits=1
MIC | rms=361.0 | peak=2872 | max_inference_us=8800 | hits=1
```

- **MIC** summarizes each 16,000 samples. RMS and peak are signed PCM magnitude measurements in digital counts. SILENT means an entire window of zeros.
- **WAKE** reports time since boot, the model's word ID and cumulative detections. The ID is not a confidence score.
- **max_inference_us** is the slowest detection call in the window. Compare it with the chunk time in microseconds, computed as the READY sample count times 1,000,000 divided by 16,000.
- If the level stays zero, check the board and microphone using EyeMic. If levels move but there are no hits, try a quieter room and vary pronunciation and distance. An ERR stops processing until reset.

## Signal path

The same left slot used by EyeMic is read on I²S port 1 (BCLK 26, WS 32, data 33). Each 20 ms DMA block contains 320 pairs of 32-bit words. The firmware keeps the upper 16 bits of the left word and assembles contiguous mono chunks of the length requested by WakeNet. Inference uses DET_MODE_90 and the raw PCM without an acoustic front end.
