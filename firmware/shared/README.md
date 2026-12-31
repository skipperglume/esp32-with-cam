# Shared ESP32-EYE firmware components

Each PlatformIO project builds its own firmware. Include these headers by relative path and keep the shared directory next to the projects.

| Component | Purpose |
|---|---|
| [EyeMicrophone.h](EyeMicrophone.h) | Own one I²S input and a fixed-size buffer of interleaved words |
| [AudioMetrics.h](AudioMetrics.h) | Accumulate PCM statistics over a caller-defined window |
| [EyeCamera.h](EyeCamera.h) | Initialize the camera and handle shared image commands |

## Microphone acquisition

The microphone uses GPIO 26 for BCLK, 32 for WS and 33 for input. The default configuration uses I²S port 1, 16 kHz, a 250 ms timeout and eight DMA buffers. Each frame has two 32-bit slots. Use the left slot for the onboard microphone.

```cpp
#include "../shared/EyeMicrophone.h"

using Mic = EyeMicrophone<320>;
static Mic mic;
static int16_t pcm[320];

void setup() {
  Serial.begin(115200);
  Mic::Config cfg;
  if (mic.begin(cfg) != ESP_OK) Serial.println("ERR microphone");
}

void loop() {
  if (!mic.isRunning()) { delay(100); return; }
  if (mic.readPCM16(pcm) != ESP_OK) {
    mic.end();
    return;
  }
  // Process 320 signed mono samples here.
}
```

Call `end()` before changing the port or sample rate, check its return value, and call `begin(config)` with the new configuration. A single task owns the driver. If several tasks need audio, distribute completed blocks from the owner. The driver has no internal mutex.

The template argument is the maximum number of stereo frames in a 20 ms application block. The driver reserves eight bytes per frame in the object, so declare it at file scope. The I²S driver allocates DMA buffers separately. At 32 kHz two DMA buffers supply each read to stay below 4,092 bytes per DMA buffer.

| Sample rate | Application frames | DMA frames | Bytes per DMA buffer |
|---:|---:|---:|---:|
| 8000 | 160 | 160 | 1280 |
| 16000 | 320 | 320 | 2560 |
| 24000 | 480 | 480 | 3840 |
| 32000 | 640 | 320 | 2560 |

- `readRaw()` fills one application block. A short read returns ESP_ERR_TIMEOUT. Only consume data after success.
- `word(i, slot)` and `sample(i, slot)` access the current block without reading again. Use indices below `framesFor(rate)` and slots 0 or 1. The default is left. For BOTH, iterate the two slots separately.
- `sample()` retains the signed upper 16 bits. `packLE(out, width, slot)` writes the upper 2, 3 or 4 bytes per mono sample in little-endian order and rejects insufficient space.
- `readPCM16(out, slot)` performs a new read and converts a mono block into the supplied array.
- `AudioMetrics::update(sample, rawWord)` tracks low, high, absolute peak, sample count, energy and distinct PCM and raw nonzero counts. Read `rms()` before calling `reset()` for the next window.

## Project responsibilities

[EyeMic](../EyeMic/EyeMic.ino) controls serial bandwidth, channel selection, diagnostics and recordings. [VirtualMic](../VirtualMic/VirtualMic.ino) owns streaming, keepalive and shutdown. [EyeSR](../EyeSR/EyeSR.ino) uses a 500 ms read timeout and carries incomplete WakeNet chunks between blocks. Its metrics reset after one second of samples independently of inference.

## Verification from the repository root

```bash
pio run -d firmware/EyeMic -e mic -e mic460
pio run -d firmware/VirtualMic
pio run -d firmware/EyeSR
g++ -std=c++11 -Wall -Wextra -Werror -Itests/mic -Ifirmware/shared tests/mic/test.cpp -o /tmp/eye-mic-test
/tmp/eye-mic-test
.venv/bin/python -m unittest discover -s tests
```

The C++ test uses a simulated I²S driver. For a live check, flash each project separately. Check EyeMic with MIC STATS and MIC RECORD, VirtualMic with Start and Stop in the notebook, and EyeSR with a spoken wake phrase.
