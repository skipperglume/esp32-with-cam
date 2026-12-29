# EyeMic · original ESP32-EYE

Standalone microphone firmware. No camera initialization, Wi-Fi or external wiring. The onboard I²S microphone uses I²S1 with BCLK GPIO26, WS GPIO32 and data GPIO33. The sketch reads both 32-bit slots and takes the upper 16 bits of the selected slot (default LEFT) and sends mono signed little-endian PCM at 16 kHz by default. Only a recording command transmits audio.

## Microphone firmware parameters

| Firmware parameter | Physical meaning |
| --- | --- |
| `SAMPLE_RATE = 16000` | Sampling frequency of 16,000 Hz per channel |
| `DMA_BLOCK (default 320)` | Frames per DMA buffer |
| `I2S_BITS_PER_SAMPLE_32BIT` | Width of each I²S time slot (32 bits) |
| `I2S_CHANNEL_FMT_RIGHT_LEFT` | Acquisition of both I²S time slots in each frame |
| `word >> 16` | Retains the upper 16 bits of the selected sample for mono PCM |
| `MIC_BAUD = 921600` | Default serial communication speed with the laptop, in baud |
| `dma_buf_count = 8` | Number of DMA buffers |
| `dma_buf_len = DMA_BLOCK` | Length of each DMA buffer in I²S frames |

At the default rate, each frame carries two 32-bit slots, so the bit clock runs at 16,000 × 2 × 32 = 1.024 MHz. The firmware selects one slot for mono recording. Keeping its upper 16 bits leaves the sampling frequency at 16 kHz.

## Change sampling rate

After flashing once, choose **Rate (Hz)** in the notebook or send `MIC RATE 32000` over serial. Reset restores 16000 Hz. INFO MIC reports rate, dma_frames and block_frames. The Python recorder applies the requested rate each time it opens the port and writes it into the WAV header.

| Rate (Hz) | DMA frames | Frames per 20 ms packet | PCM bytes per packet | Baud |
|---:|---:|---:|---:|---|
| 8000 | 160 | 160 | 320 | either |
| 16000 | 320 | 320 | 640 | either |
| 24000 | 480 | 480 | 960 | 921600 |
| 32000 | 320 | 640 | 1280 | 921600 |

Each stereo DMA frame occupies eight bytes. At 32 kHz, the firmware combines two 10 ms buffers to keep each below 4092 bytes. This table assumes 16-bit mono at 50 packets per second. Check MIC STATS while speaking to verify microphone response at each rate.

```bash
.venv/bin/python firmware/EyeMic/record.py --sample-rate 32000 --output mic32.wav
```

## Record at different bit depths

[Open the quantization notebook](../../microphone_quantization.ipynb) for bit activity, aligned waveforms and quantization error. Use the demo offline or flash this sketch and set source to "record". The best comparison uses a single 32-bit capture and derives all reduced depths from it.

| Command | Signed little-endian mono payload | Bytes per packet at 16 kHz |
|---|---|---:|
| `MIC BITS 16` | Upper 16 bits, default on reset | 640 |
| `MIC BITS 24` | Upper 24 bits packed in three bytes | 960 |
| `MIC BITS 32` | All four bytes of the selected slot | 1280 |

Send `MIC BITS 32` followed by `MIC RECORD 5` on the same connection. INFO MIC reports S16LE, S24LE or S32LE. MIC RAW keeps its short JSON preview. LEVEL and STATS keep their 16-bit scale. Output depth leaves I²S timing unchanged. To change both parameters manually, reduce the rate or depth first to stay within the serial limit.

| Baud | 16-bit rates (kHz) | 24-bit rates (kHz) | 32-bit rates (kHz) |
|---|---|---|---|
| 921600 | 8, 16, 24, 32 | 8, 16, 24 | 8, 16 |
| 460800 | 8, 16 | 8 | 8 |

```bash
.venv/bin/python firmware/EyeMic/record.py --bits 32 --sample-rate 16000 --seconds 5 --output words.wav
```

## Build and flash

Use the [repository setup](../../README.md) to create the PlatformIO and Python environments. Run these commands from the **repository root**. Close monitors and notebooks using the serial port. Uploading replaces the running application.

```bash
.buildenv/bin/pio run -d firmware/EyeUSB -d firmware/EyeMic -e mic
.buildenv/bin/pio run -d firmware/EyeUSB -d firmware/EyeMic -e mic -t upload --upload-port /dev/ttyUSB0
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

Commands end in LF. Send only one at a time. `MIC RECORD N` accepts integer seconds from 1 through 30. After draining stale buffers, the device sends 50 blocks per second. Each starts with `PCM index byte_count\n` (index starts at zero), then exactly byte_count binary bytes (640 at 16 kHz and 16 bits). Read by length because samples can contain newlines. The final line is `END block_count\n`. Errors start with `ERR`. The default 32,000 bytes/s audio payload plus framing fits both configured rates. Block counts detect framing problems but cannot guarantee uninterrupted acquisition.

To restore camera firmware, run `.buildenv/bin/pio run -d firmware/EyeUSB -e eye -t upload --upload-port /dev/ttyUSB0` from the repository root and reconnect at 115200 baud.

## Explore recordings in Jupyter

From the repository root, install the dependencies and open [microphone.ipynb](../../microphone.ipynb).

```bash
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/jupyter lab microphone.ipynb
```

Run All with the default demo to hear two test tones and inspect the waveform, FFT and spectrogram. Set `source = "file"` and edit `wav_path` to open an existing mono 16-, 24- or 32-bit integer PCM WAV. For a live capture, flash EyeMic, close the serial monitor, then set `source = "record"` and choose 1–30 seconds. Each run saves a new WAV under recordings/. Use 460800 baud for mic460.

For button-based recording, leave the initial source on demo and run the notebook. In **Record and play an ESP32 clip**, select the port, baud and duration, then click **Record clip**. Replay from the inline player and rerun sections 2–4 to update the plots.

## Diagnose silent audio

Flash the new sketch and restart the microphone notebook kernel. **Compare ports** samples both slots on each I²S port while **Inspect** uses your selection. All commands below return one JSON line. Send one command at a time.

| Command | Response |
|---|---|
| `INFO MIC` | Driver status, active port and channel, mono WAV format |
| `MIC PORT 0`, `MIC PORT 1` | Reconfigure the peripheral on the same pins and report status |
| `MIC CHANNEL LEFT`, `MIC CHANNEL RIGHT` | Select one slot for diagnostics and recording |
| `MIC CHANNEL BOTH` | Return independent LEFT and RIGHT results for each diagnostic |
| `MIC RAW` | 32 signed, unshifted DMA words per selected slot |
| `MIC LEVEL` | RMS and peak of 16-bit PCM over 200 ms |
| `MIC STATS` | PCM min, max, RMS, peak, nonzero count and raw nonzero count over 200 ms per slot |

LEVEL, STATS and RAW use separate acquisition windows. BOTH reads the two slots simultaneously within each window. If raw_nonzero is positive while nonzero is zero, the upper 16 bits contain no signal. Check for changes while speaking. Slot labels assume left-first DMA ordering. Reset restores port 1 and LEFT. BOTH is for diagnostics only. Select a single channel to record. For example, to test the right slot on port 0 from the repository root:

```bash
.venv/bin/python firmware/EyeMic/record.py --i2s-port 0 --channel RIGHT --output right0.wav
```
