// Original ESP32-EYE, built-in I2S microphone, ESP-SR WakeNet5.
#include <Arduino.h>
#include "../shared/EyeMicrophone.h"
#include "../shared/AudioMetrics.h"
#include <esp_wn_models.h>

// ESP-SR v1.9.5 uses this callback to look up the single compiled-in
// ESP32 coefficient table (see src/model_path.c). Keep the table opaque.
extern "C" {
  struct CoeffTable;
  extern const CoeffTable get_coeff_hilexin_wn5;
  const CoeffTable *srmodel_get_model_coeff(char *) { return &get_coeff_hilexin_wn5; }
}

constexpr char MODEL[] = "wn5_hilexin";
constexpr int SAMPLE_RATE = 16000, DMA_BLOCK = 320;
static EyeMicrophone<DMA_BLOCK> mic;
const esp_wn_iface_t *wake;
model_iface_data_t *model;
int chunk;
int16_t *pcm;


void fail(const char *message) {
  Serial.printf("ERR %s\n", message);
  for (;;) delay(1000);
}

void setup() {
  Serial.begin(115200);
  Serial.printf("\nEyeSR | ESP-SR 1.9.5 | %s | PSRAM %u bytes\n", MODEL, ESP.getPsramSize());
  wake = esp_wn_handle_from_name(MODEL);
  if (!wake) fail("WakeNet model unavailable");
  model = wake->create(MODEL, DET_MODE_90);
  if (!model) fail("WakeNet initialization");
  chunk = wake->get_samp_chunksize(model);
  if (chunk <= 0 || chunk > SAMPLE_RATE || wake->get_samp_rate(model) != SAMPLE_RATE)
    fail("Unexpected WakeNet audio format");
  pcm = (int16_t *)malloc(chunk * sizeof(int16_t));
  if (!pcm) fail("PCM allocation");

  EyeMicrophone<DMA_BLOCK>::Config config;
  config.sampleRate = SAMPLE_RATE;
  config.timeoutMs = 500;
  esp_err_t err = mic.begin(config);
  if (err != ESP_OK) fail(esp_err_to_name(err));
  Serial.printf("READY | LEFT | %d Hz | %d samples per inference | say Hi Lexin\n", SAMPLE_RATE, chunk);
}

void loop() {
  static int used = 0;
  static uint32_t hits = 0, worstUs = 0;
  static AudioMetrics metrics;
  if (mic.readRaw() != ESP_OK) fail("I2S microphone read");
  for (int i = 0; i < DMA_BLOCK; ++i) {
    // Match EyeMic's tested LEFT slot. Preserve partial inference chunks.
    int16_t sample = mic.sample(i);
    pcm[used++] = sample;
    metrics.update(sample, mic.word(i));
    if (used == chunk) {
      used = 0;
      uint32_t start = micros();
      int result = wake->detect(model, pcm);
      worstUs = max(worstUs, (uint32_t)(micros() - start));
      if (result > 0) {
        ++hits;
        Serial.printf("WAKE | t=%lu ms | Hi Lexin | id=%d | hits=%u\n", millis(), result, hits);
      }
    }
  }
  if (metrics.samples >= SAMPLE_RATE) {
    Serial.printf("MIC | rms=%.1f | peak=%d | max_inference_us=%u | hits=%u%s\n",
                  metrics.rms(), metrics.peak, worstUs, hits, metrics.peak ? "" : " | SILENT");
    metrics.reset();
    worstUs = 0;
  }
}
