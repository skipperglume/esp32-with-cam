#pragma once
// Host-only stand-in for the Arduino ESP32 I2S calls used in EyeMicrophone.h.
#include <cassert>
using esp_err_t = int;
using i2s_mode_t = int;
enum i2s_port_t { I2S_NUM_0, I2S_NUM_1 };
enum { ESP_OK, ESP_ERR_INVALID_STATE, ESP_ERR_INVALID_ARG, ESP_ERR_TIMEOUT };
enum { I2S_MODE_MASTER=1, I2S_MODE_RX=2, I2S_BITS_PER_SAMPLE_32BIT=32,
       I2S_CHANNEL_FMT_RIGHT_LEFT, I2S_COMM_FORMAT_STAND_I2S, I2S_PIN_NO_CHANGE=-1 };
struct i2s_config_t {
  int mode, sample_rate, bits_per_sample, channel_format, communication_format;
  int dma_buf_count, dma_buf_len;
};
struct i2s_pin_config_t { int mck_io_num, data_out_num, bck_io_num, ws_io_num, data_in_num; };
static i2s_config_t installedConfig;
static bool active, badPins, shortRead;
int i2s_driver_install(i2s_port_t, i2s_config_t *cfg, int, void *) {
  assert(!active);
  active = true;
  installedConfig = *cfg;
  return ESP_OK;
}
int i2s_driver_uninstall(i2s_port_t) {
  assert(active);
  active = false;
  return ESP_OK;
}
int i2s_set_pin(i2s_port_t, i2s_pin_config_t *pins) {
  assert(pins->bck_io_num == 26 && pins->ws_io_num == 32 && pins->data_in_num == 33);
  return badPins ? ESP_ERR_INVALID_ARG : ESP_OK;
}
int i2s_read(i2s_port_t, int32_t *raw, size_t bytes, size_t *count, int) {
  assert(active && bytes == size_t(installedConfig.sample_rate / 50) * 8);
  for (size_t i = 0; i < bytes/8; ++i) {
    raw[2*i] = int32_t(0x80001234u);
    raw[2*i+1] = 0x7fff0000;
  }
  *count = shortRead ? bytes - 8 : bytes;
  return ESP_OK;
}
