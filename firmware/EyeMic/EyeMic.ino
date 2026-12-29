// Original ESP32-EYE onboard I2S microphone. Arduino-ESP32 2.0.17.
// Send INFO MIC, MIC LEVEL or MIC RECORD 1 through MIC RECORD 30 with LF.
#include <Arduino.h>
#include <driver/i2s.h>
#include <math.h>

#ifndef MIC_BAUD
#define MIC_BAUD 921600
#endif

static i2s_port_t micPort = I2S_NUM_1;
constexpr int MAX_FRAMES = 32000 / 50;
static int SAMPLE_RATE = 16000;
static int blockFrames = SAMPLE_RATE / 50;  // 20 ms per serial packet
static int DMA_BLOCK = blockFrames;
constexpr int BCLK_PIN = 26, WS_PIN = 32, DATA_PIN = 33;
static int32_t raw[2 * MAX_FRAMES];
static uint8_t pcm[4 * MAX_FRAMES];
static int outputBits = 16;

static bool fitsSerial(int rate, int bits) {
  // 50 packets/s, reserve 20 header bytes each. UART 8N1 uses ten bits/byte.
  return rate * (bits / 8) + 50 * 20 <= MIC_BAUD / 10;
}
static esp_err_t micStatus;
enum Channel { LEFT_SLOT, RIGHT_SLOT, BOTH_SLOTS };
static Channel selected = LEFT_SLOT;
static const char *names[] = {"LEFT", "RIGHT", "BOTH"};

static esp_err_t beginMic() {
  i2s_config_t cfg = {};
  cfg.mode = (i2s_mode_t)(I2S_MODE_MASTER | I2S_MODE_RX);
  cfg.sample_rate = SAMPLE_RATE;
  cfg.bits_per_sample = I2S_BITS_PER_SAMPLE_32BIT;
  cfg.channel_format = I2S_CHANNEL_FMT_RIGHT_LEFT;
  cfg.communication_format = I2S_COMM_FORMAT_STAND_I2S;
  cfg.dma_buf_count = 8;
  // Two 32-bit slots per frame. Split large packets across two DMA buffers.
  blockFrames = SAMPLE_RATE / 50;
  DMA_BLOCK = blockFrames * 8 > 4092 ? blockFrames / 2 : blockFrames;
  cfg.dma_buf_len = DMA_BLOCK;

  i2s_pin_config_t pins = {};
  pins.mck_io_num = I2S_PIN_NO_CHANGE;
  pins.bck_io_num = BCLK_PIN;
  pins.ws_io_num = WS_PIN;
  pins.data_out_num = I2S_PIN_NO_CHANGE;
  pins.data_in_num = DATA_PIN;
  esp_err_t err = i2s_driver_install(micPort, &cfg, 0, nullptr);
  if (err != ESP_OK) return err;
  err = i2s_set_pin(micPort, &pins);
  if (err != ESP_OK) i2s_driver_uninstall(micPort);
  return err;
}

static bool readBlock() {
  size_t count = 0;
  if (i2s_read(micPort, raw, blockFrames * 2 * sizeof(raw[0]), &count, pdMS_TO_TICKS(250)) != ESP_OK ||
      count != blockFrames * 2 * sizeof(raw[0])) return false;
  return true;
}

static void info() {
  Serial.printf("{\"firmware\":\"EyeMic\",\"baud\":%d,\"rate\":%d,"
                "\"format\":\"S%dLE\",\"channels\":1,\"status\":\"%s\","
                "\"dma_frames\":%d,\"block_frames\":%d,\"port\":%d,\"channel\":\"%s\"}\n",
                MIC_BAUD, SAMPLE_RATE, outputBits, esp_err_to_name(micStatus), DMA_BLOCK, blockFrames, micPort, names[selected]);
}

// Keep both 32-bit slots in DMA. Select the mono output in software.
static void measure(int seconds, bool stats, bool dump) {
  if (seconds && selected == BOTH_SLOTS) {
    Serial.println("ERR select LEFT or RIGHT for mono recording");
    return;
  }
  const int width = outputBits / 8;
  const int blocks = seconds ? seconds * (SAMPLE_RATE / blockFrames) : (dump ? 1 : 10);
  struct Metrics {
    int low = INT16_MAX, high = INT16_MIN, peak = 0, nonzero = 0, rawNonzero = 0;
    double squares = 0;
  } metrics[2];
  const int first = selected == RIGHT_SLOT ? 1 : 0;
  const int last = selected == LEFT_SLOT ? 0 : 1;
  for (int i = -10; i < blocks; ++i) {
    if (!readBlock()) {
      Serial.println("ERR microphone read");
      return;
    }
    if (i < 0 || dump) continue;  // Drain stale DMA blocks before sampling.
    for (int ch = first; ch <= last; ++ch) {
      auto &m = metrics[ch];
      for (int j = 0; j < blockFrames; ++j) {
        const int32_t word = raw[2*j + ch];
        const int sample = word >> 16;
        if (seconds) {
          // Drop low bits, then pack the retained bytes little-endian.
          uint32_t bits = static_cast<uint32_t>(word) >> (32 - outputBits);
          for (int k = 0; k < width; ++k)
            pcm[j * width + k] = static_cast<uint8_t>(bits >> (8 * k));
          continue;
        }
        m.low = min(m.low, sample);
        m.high = max(m.high, sample);
        m.peak = max(m.peak, abs(sample));
        m.squares += (double)sample * sample;
        m.nonzero += sample != 0;
        m.rawNonzero += word != 0;
      }
    }
    if (seconds) {
      Serial.printf("PCM %d %u\n", i, (unsigned)(blockFrames * width));
      Serial.write(pcm, blockFrames * width);
    }
  }
  if (seconds) {
    Serial.printf("END %d\n", blocks);
    return;
  }
  if (selected == BOTH_SLOTS) Serial.print("{");
  for (int ch = first; ch <= last; ++ch) {
    if (selected == BOTH_SLOTS) Serial.printf("%s\"%s\":", ch ? "," : "", names[ch]);
    if (dump) {
      Serial.print("{\"raw\":[");
      for (int j = 0; j < 32; ++j)
        Serial.printf("%s%ld", j ? "," : "", (long)raw[2*j + ch]);
      Serial.print("]}");
    } else {
      const auto &m = metrics[ch];
      Serial.printf("{\"rms\":%.2f,\"peak\":%d", sqrt(m.squares / (blocks * blockFrames)), m.peak);
      if (stats) Serial.printf(",\"min\":%d,\"max\":%d,\"nonzero\":%d,\"raw_nonzero\":%d,\"samples\":%d",
                               m.low, m.high, m.nonzero, m.rawNonzero, blocks * blockFrames);
      Serial.print("}");
    }
  }
  if (selected == BOTH_SLOTS) Serial.print("}");
  Serial.print("\n");
}

static void command(const String &line) {
  if (line == "INFO MIC") {
    info();
  } else if (line.startsWith("MIC BITS ")) {
    String value = line.substring(9);
    int bits = value.toInt();
    if (value != String(bits) || (bits != 16 && bits != 24 && bits != 32)) {
      Serial.println("ERR bits must be 16, 24 or 32");
      return;
    }
    if (!fitsSerial(SAMPLE_RATE, bits)) {
      Serial.println("ERR reduce sample rate before increasing bit depth");
      return;
    }
    outputBits = bits;
    info();
  } else if (line.startsWith("MIC RATE ") || line == "MIC PORT 0" || line == "MIC PORT 1") {
    int rate = SAMPLE_RATE;
    i2s_port_t next = micPort;
    if (line.startsWith("MIC RATE ")) {
      String value = line.substring(9);
      rate = value.toInt();
      if (value != String(rate) || (rate != 8000 && rate != 16000 && rate != 24000 && rate != 32000)) {
        Serial.println("ERR rate must be 8000, 16000, 24000 or 32000");
        return;
      }
      if (!fitsSerial(rate, outputBits)) {
        Serial.println("ERR rate and bit depth exceed serial bandwidth");
        return;
      }
    } else {
      next = line.endsWith("0") ? I2S_NUM_0 : I2S_NUM_1;
    }
    if (rate != SAMPLE_RATE || next != micPort || micStatus != ESP_OK) {
      if (micStatus == ESP_OK && i2s_driver_uninstall(micPort) != ESP_OK) {
        Serial.println("ERR cannot release microphone");
        return;
      }
      micPort = next;
      SAMPLE_RATE = rate;
      micStatus = beginMic();
    }
    info();
  } else if (micStatus != ESP_OK) {
    Serial.println("ERR microphone unavailable");
  } else if (line == "MIC CHANNEL LEFT" || line == "MIC CHANNEL RIGHT" || line == "MIC CHANNEL BOTH") {
    selected = line.endsWith("LEFT") ? LEFT_SLOT : line.endsWith("RIGHT") ? RIGHT_SLOT : BOTH_SLOTS;
    info();
  } else if (line == "MIC LEVEL" || line == "MIC RAW" || line == "MIC STATS") {
    measure(0, line == "MIC STATS", line == "MIC RAW");
  } else if (line.startsWith("MIC RECORD ")) {
    String value = line.substring(11);
    long seconds = value.toInt();
    if (seconds < 1 || seconds > 30 || value != String(seconds)) {
      Serial.println("ERR duration must be 1..30 seconds");
      return;
    }
    measure((int)seconds, false, false);
  } else {
    Serial.println("ERR unknown microphone command");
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
