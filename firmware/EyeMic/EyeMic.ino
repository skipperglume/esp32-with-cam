// Original ESP32-EYE onboard I2S microphone. Arduino-ESP32 2.0.17.
// Send INFO MIC, MIC LEVEL or MIC RECORD 1 through MIC RECORD 30 with LF.
#include <Arduino.h>
#include <driver/i2s.h>
#include <math.h>

#ifndef MIC_BAUD
#define MIC_BAUD 921600
#endif

constexpr i2s_port_t MIC_PORT = I2S_NUM_1;
constexpr int RATE = 16000;
constexpr int BLOCK = 320;  // 20 ms
constexpr int BCLK_PIN = 26, WS_PIN = 32, DATA_PIN = 33;
static int32_t raw[BLOCK];
static int16_t pcm[BLOCK];
static esp_err_t micStatus;

static esp_err_t beginMic() {
  i2s_config_t cfg = {};
  cfg.mode = (i2s_mode_t)(I2S_MODE_MASTER | I2S_MODE_RX);
  cfg.sample_rate = RATE;
  cfg.bits_per_sample = I2S_BITS_PER_SAMPLE_32BIT;
  cfg.channel_format = I2S_CHANNEL_FMT_ONLY_LEFT;
  cfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
  cfg.dma_buf_count = 8;
  cfg.dma_buf_len = BLOCK;

  i2s_pin_config_t pins = {};
  pins.mck_io_num = I2S_PIN_NO_CHANGE;
  pins.bck_io_num = BCLK_PIN;
  pins.ws_io_num = WS_PIN;
  pins.data_out_num = I2S_PIN_NO_CHANGE;
  pins.data_in_num = DATA_PIN;
  esp_err_t err = i2s_driver_install(MIC_PORT, &cfg, 0, nullptr);
  if (err != ESP_OK) return err;
  err = i2s_set_pin(MIC_PORT, &pins);
  if (err != ESP_OK) i2s_driver_uninstall(MIC_PORT);
  return err;
}

static bool readBlock() {
  size_t count = 0;
  if (i2s_read(MIC_PORT, raw, sizeof(raw), &count, pdMS_TO_TICKS(250)) != ESP_OK ||
      count != sizeof(raw)) return false;
  // Take the most significant 16 bits of each signed left-channel sample.
  for (int i = 0; i < BLOCK; ++i) pcm[i] = raw[i] >> 16;
  return true;
}

static void measure(int seconds) {
  // Drain any pre-command DMA data before measuring or recording.
  for (int i = 0; i < 10; ++i) {
    if (!readBlock()) {
      Serial.println("ERR microphone read");
      return;
    }
  }
  const int blocks = seconds ? seconds * (RATE / BLOCK) : 10;
  double squares = 0;
  int peak = 0;
  for (int i = 0; i < blocks; ++i) {
    if (!readBlock()) {
      Serial.println("ERR microphone read");
      return;
    }
    if (seconds) {
      // Frame each block so errors are always between complete PCM payloads.
      Serial.printf("PCM %d %u\n", i, (unsigned)sizeof(pcm));
      Serial.write((const uint8_t *)pcm, sizeof(pcm));
    } else {
      for (int16_t sample : pcm) {
        const int magnitude = abs((int)sample);
        if (magnitude > peak) peak = magnitude;
        squares += (double)sample * sample;
      }
    }
  }
  if (seconds) {
    Serial.printf("END %d\n", blocks);
  } else {
    const double rms = sqrt(squares / (blocks * BLOCK));
    Serial.printf("{\"rms\":%.2f,\"peak\":%d}\n", rms, peak);
  }
}

static void command(const String &line) {
  if (line == "INFO MIC") {
    Serial.printf("{\"firmware\":\"EyeMic\",\"baud\":%d,\"rate\":%d,"
                  "\"format\":\"S16LE\",\"channels\":1,\"status\":\"%s\"}\n",
                  MIC_BAUD, RATE, esp_err_to_name(micStatus));
  } else if (micStatus != ESP_OK) {
    Serial.println("ERR microphone unavailable");
  } else if (line == "MIC LEVEL") {
    measure(0);
  } else if (line.startsWith("MIC RECORD ")) {
    String value = line.substring(11);
    long seconds = value.toInt();
    if (seconds < 1 || seconds > 30 || value != String(seconds)) {
      Serial.println("ERR duration must be 1..30 seconds");
      return;
    }
    measure((int)seconds);
  } else {
    Serial.println("ERR use INFO MIC, MIC LEVEL or MIC RECORD 1..30");
  }
}

void setup() {
  Serial.begin(MIC_BAUD);
  micStatus = beginMic();
  Serial.printf("EyeMic %s at %d baud\n", esp_err_to_name(micStatus), MIC_BAUD);
}

void loop() {
  static char line[48];
  static size_t length = 0;
  int ch = Serial.read();
  if (ch < 0) {
    delay(2);
  } else if (ch == '\n') {
    if (length == sizeof(line)) Serial.println("ERR command too long");
    else if (length) {
      line[length] = 0;
      command(String(line));
    }
    length = 0;
  } else if (ch != '\r' && length < sizeof(line)) {
    line[length++] = (char)ch;
  }
}
