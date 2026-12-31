#include <initializer_list>
#include "EyeMicrophone.h"
#include "AudioMetrics.h"
#include <cstring>

int main() {
  using Mic = EyeMicrophone<640>;
  Mic mic;
  Mic::Config cfg;
  assert(mic.readRaw() == ESP_ERR_INVALID_STATE);
  badPins = true;
  assert(mic.begin(cfg) != ESP_OK && !active);
  badPins = false;
  for (int rate : {8000, 16000, 24000, 32000}) {
    cfg.sampleRate = rate;
    assert(mic.begin(cfg) == ESP_OK && mic.isRunning());
    assert(mic.begin(cfg) == ESP_ERR_INVALID_STATE);
    assert(installedConfig.dma_buf_len == (rate == 32000 ? 320 : rate/50));
    int16_t pcm[640];
    assert(mic.readPCM16(pcm) == ESP_OK && pcm[rate/50-1] == -32768);
    assert(mic.readPCM16(pcm, Mic::RIGHT_SLOT) == ESP_OK && pcm[0] == 32767);
    assert(mic.readPCM16(pcm, Mic::BOTH_SLOTS) == ESP_ERR_INVALID_ARG);
    uint8_t bytes[640*4], tiny[2];
    const uint8_t expected[] = {0x34, 0x12, 0, 0x80};
    for (int w = 2; w <= 4; ++w) {
      assert(!mic.packLE(tiny, w, Mic::LEFT_SLOT));
      assert(mic.packLE(bytes, w, Mic::LEFT_SLOT));
      assert(!memcmp(bytes + (rate/50-1)*w, expected + 4-w, w));
    }
    shortRead = true;
    assert(mic.readRaw() == ESP_ERR_TIMEOUT);
    shortRead = false;
    assert(mic.end() == ESP_OK && !active);
  }
  EyeMicrophone<320> small;
  EyeMicrophone<320>::Config invalid;
  invalid.sampleRate = 32000;
  assert(small.begin(invalid) == ESP_ERR_INVALID_ARG);
  AudioMetrics m;
  m.update(-32768, INT32_MIN);
  m.update(0, 1);
  assert(m.peak == 32768 && m.low == -32768 && m.high == 0);
  assert(m.nonzero == 1 && m.rawNonzero == 2 && m.rms() == sqrt(536870912.0));
  m.reset();
  assert(m.samples == 0 && m.rms() == 0 && m.peak == 0);
}
