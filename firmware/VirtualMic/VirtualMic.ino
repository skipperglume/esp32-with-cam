// Standalone ESP32-EYE microphone for the Linux PipeWire bridge.
#include <Arduino.h>
#include <driver/i2s.h>

constexpr int SAMPLE_RATE = 16000;
constexpr int DMA_BLOCK = SAMPLE_RATE / 50;
constexpr i2s_port_t PORT = I2S_NUM_1;
static int32_t raw[2 * DMA_BLOCK];
static int16_t pcm[DMA_BLOCK];
static bool streaming = false;
static uint32_t lastPing;
static uint32_t sequence;

static void stopStream() {
  if (streaming) i2s_driver_uninstall(PORT);
  streaming = false;
}

static bool startStream() {
  i2s_config_t cfg = {};
  cfg.mode = (i2s_mode_t)(I2S_MODE_MASTER | I2S_MODE_RX);
  cfg.sample_rate = SAMPLE_RATE;
  cfg.bits_per_sample = I2S_BITS_PER_SAMPLE_32BIT;
  cfg.channel_format = I2S_CHANNEL_FMT_RIGHT_LEFT;
  cfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
  cfg.dma_buf_count = 8;
  cfg.dma_buf_len = DMA_BLOCK;

  i2s_pin_config_t pins = {};
  pins.mck_io_num = pins.data_out_num = I2S_PIN_NO_CHANGE;
  pins.bck_io_num = 26;
  pins.ws_io_num = 32;
  pins.data_in_num = 33;
  if (i2s_driver_install(PORT, &cfg, 0, nullptr) != ESP_OK) return false;
  if (i2s_set_pin(PORT, &pins) != ESP_OK) {
    i2s_driver_uninstall(PORT);
    return false;
  }
  lastPing = millis();
  sequence = 0;
  streaming = true;
  return true;
}

static void command(const String &line) {
  if (line == "MIC STREAM STOP") {
    stopStream();
    Serial.println("STOPPED");
  } else if (line == "MIC STREAM STATUS") {
    Serial.printf("VirtualMic 1 %s 16000 S16LE MONO\n", streaming ? "ACTIVE" : "IDLE");
  } else if (line == "MIC STREAM START" && !streaming) {
    Serial.println(startStream() ? "STARTED" : "ERR I2S init");
  } else if (line == "PING" && streaming) {
    lastPing = millis();
  } else {
    Serial.println("ERR command");
  }
}

void setup() {
  Serial.begin(921600);
}

void loop() {
  static String line;
  while (Serial.available()) {
    char ch = Serial.read();
    if (ch == '\n') {
      command(line);
      line = "";
    } else if (ch != '\r' && line.length() < 48) {
      line += ch;
    }
  }
  if (!streaming) {
    delay(2);
    return;
  }
  // Release the microphone if the laptop bridge exits unexpectedly.
  if (millis() - lastPing > 3000) {
    stopStream();
    Serial.println("STOPPED");
    return;
  }
  size_t count = 0;
  if (i2s_read(PORT, raw, sizeof(raw), &count, pdMS_TO_TICKS(250)) != ESP_OK ||
      count != sizeof(raw)) {
    stopStream();
    Serial.println("ERR I2S read");
    return;
  }
  for (int i = 0; i < DMA_BLOCK; ++i) pcm[i] = raw[2*i] >> 16;
  Serial.printf("PCM %lu 640\n", (unsigned long)sequence++);
  Serial.write((const uint8_t *)pcm, sizeof(pcm));
}
