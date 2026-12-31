#pragma once
#include <Arduino.h>
#include <driver/i2s.h>

// One owner per I2S peripheral. Frames contain two interleaved 32-bit slots.
template <size_t Capacity>
class EyeMicrophone {
public:
  enum Channel { LEFT_SLOT, RIGHT_SLOT, BOTH_SLOTS };
  struct Config {
    i2s_port_t port = I2S_NUM_1;
    int sampleRate = 16000;
    int timeoutMs = 250;
  };

  EyeMicrophone() = default;
  EyeMicrophone(const EyeMicrophone&) = delete;
  EyeMicrophone& operator=(const EyeMicrophone&) = delete;

  static constexpr int framesFor(int rate) { return rate / 50; }
  static constexpr int dmaFor(int rate) {
    return framesFor(rate) > 4092 / 8 ? framesFor(rate) / 2 : framesFor(rate);
  }

  bool isRunning() const { return installed && ready; }

  esp_err_t end() {
    if (!installed) return ESP_OK;
    esp_err_t err = i2s_driver_uninstall(config.port);
    if (err == ESP_OK) installed = ready = false;
    return err;
  }

  esp_err_t begin(const Config &next) {
    if (installed) return ESP_ERR_INVALID_STATE;
    const int rate = next.sampleRate;
    if ((rate != 8000 && rate != 16000 && rate != 24000 && rate != 32000) ||
        framesFor(rate) > (int)Capacity || dmaFor(rate) * 8 > 4092 ||
        (next.port != I2S_NUM_0 && next.port != I2S_NUM_1) ||
        next.timeoutMs <= 0) return ESP_ERR_INVALID_ARG;
    config = next;
    i2s_config_t cfg = {};
    cfg.mode = (i2s_mode_t)(I2S_MODE_MASTER | I2S_MODE_RX);
    cfg.sample_rate = rate;
    cfg.bits_per_sample = I2S_BITS_PER_SAMPLE_32BIT;
    cfg.channel_format = I2S_CHANNEL_FMT_RIGHT_LEFT;
    cfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
    cfg.dma_buf_count = 8;
    cfg.dma_buf_len = dmaFor(rate);
    i2s_pin_config_t pins = {};
    pins.mck_io_num = pins.data_out_num = I2S_PIN_NO_CHANGE;
    pins.bck_io_num = 26;
    pins.ws_io_num = 32;
    pins.data_in_num = 33;
    esp_err_t err = i2s_driver_install(config.port, &cfg, 0, nullptr);
    if (err != ESP_OK) return err;
    installed = true;
    err = i2s_set_pin(config.port, &pins);
    if (err != ESP_OK) {
      end();
      return err;
    }
    ready = true;
    return ESP_OK;
  }

  esp_err_t readRaw() {
    if (!isRunning()) return ESP_ERR_INVALID_STATE;
    size_t bytes = 0;
    const size_t expected = framesFor(config.sampleRate) * 2 * sizeof(raw[0]);
    esp_err_t err = i2s_read(config.port, raw, expected, &bytes, pdMS_TO_TICKS(config.timeoutMs));
    if (err != ESP_OK) return err;
    return bytes == expected ? ESP_OK : ESP_ERR_TIMEOUT;
  }

  // Access the last successful read. BOTH is a request to iterate both slots.
  int32_t word(size_t frame, int slot = LEFT_SLOT) const { return raw[2 * frame + slot]; }
  int16_t sample(size_t frame, int slot = LEFT_SLOT) const { return word(frame, slot) >> 16; }

  template <size_t N>
  esp_err_t readPCM16(int16_t (&out)[N], Channel slot = LEFT_SLOT) {
    const int frames = framesFor(config.sampleRate);
    if (slot == BOTH_SLOTS || frames > (int)N) return ESP_ERR_INVALID_ARG;
    esp_err_t err = readRaw();
    if (err != ESP_OK) return err;
    for (int i = 0; i < frames; ++i) out[i] = sample(i, slot);
    return ESP_OK;
  }

  // EyeMic validates 16, 24 or 32 bits before selecting the byte width.
  template <size_t N>
  bool packLE(uint8_t (&out)[N], int width, Channel slot) const {
    if (slot == BOTH_SLOTS || width < 2 || width > 4 ||
        framesFor(config.sampleRate) * width > (int)N) return false;
    uint8_t *dest = out;
    for (int i = 0; i < framesFor(config.sampleRate); ++i) {
      uint32_t bits = static_cast<uint32_t>(word(i, slot)) >> (32 - 8 * width);
      for (int k = 0; k < width; ++k) *dest++ = bits >> (8 * k);
    }
    return true;
  }

private:
  Config config;
  bool installed = false, ready = false;
  int32_t raw[2 * Capacity];
};
