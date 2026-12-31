// Original ESP32-EYE onboard I2S microphone. Arduino-ESP32 2.0.17.
// Send INFO MIC, MIC LEVEL or MIC RECORD 1 through MIC RECORD 30 with LF.
#include <Arduino.h>
#include "../shared/EyeMicrophone.h"
#include "../shared/AudioMetrics.h"
#include <math.h>

#ifndef MIC_BAUD
#define MIC_BAUD 921600
#endif

constexpr int MAX_FRAMES = 32000 / 50;
using Mic = EyeMicrophone<MAX_FRAMES>;
static Mic mic;
static Mic::Config config;
static uint8_t pcm[4 * MAX_FRAMES];
static int outputBits = 16;

static bool fitsSerial(int rate, int bits) {
  // 50 packets/s, reserve 20 header bytes each. UART 8N1 uses ten bits/byte.
  return rate * (bits / 8) + 50 * 20 <= MIC_BAUD / 10;
}
static esp_err_t micStatus;
static Mic::Channel selected = Mic::LEFT_SLOT;
static const char *names[] = {"LEFT", "RIGHT", "BOTH"};

static void info() {
  Serial.printf("{\"firmware\":\"EyeMic\",\"baud\":%d,\"rate\":%d,"
                "\"format\":\"S%dLE\",\"channels\":1,\"status\":\"%s\","
                "\"dma_frames\":%d,\"block_frames\":%d,\"port\":%d,\"channel\":\"%s\"}\n",
                MIC_BAUD, config.sampleRate, outputBits, esp_err_to_name(micStatus), Mic::dmaFor(config.sampleRate), Mic::framesFor(config.sampleRate), config.port, names[selected]);
}

// Keep both 32-bit slots in DMA. Select the mono output in software.
static void measure(int seconds, bool stats, bool dump) {
  if (seconds && selected == Mic::BOTH_SLOTS) {
    Serial.println("ERR select LEFT or RIGHT for mono recording");
    return;
  }
  const int blockFrames = Mic::framesFor(config.sampleRate);
  const int width = outputBits / 8;
  const int blocks = seconds ? seconds * (config.sampleRate / blockFrames) : (dump ? 1 : 10);
  AudioMetrics metrics[2];
  const int first = selected == Mic::RIGHT_SLOT ? 1 : 0;
  const int last = selected == Mic::LEFT_SLOT ? 0 : 1;
  for (int i = -10; i < blocks; ++i) {
    if (mic.readRaw() != ESP_OK) {
      Serial.println("ERR microphone read");
      return;
    }
    if (i < 0 || dump) continue;  // Drain stale DMA blocks before sampling.
    if (seconds) {
      if (!mic.packLE(pcm, width, selected)) {
        Serial.println("ERR microphone read");
        return;
      }
      Serial.printf("PCM %d %u\n", i, (unsigned)(blockFrames * width));
      Serial.write(pcm, blockFrames * width);
    } else {
      for (int ch = first; ch <= last; ++ch)
        for (int j = 0; j < blockFrames; ++j)
          metrics[ch].update(mic.sample(j, ch), mic.word(j, ch));
    }
  }
  if (seconds) {
    Serial.printf("END %d\n", blocks);
    return;
  }
  if (selected == Mic::BOTH_SLOTS) Serial.print("{");
  for (int ch = first; ch <= last; ++ch) {
    if (selected == Mic::BOTH_SLOTS) Serial.printf("%s\"%s\":", ch ? "," : "", names[ch]);
    if (dump) {
      Serial.print("{\"raw\":[");
      for (int j = 0; j < 32; ++j)
        Serial.printf("%s%ld", j ? "," : "", (long)mic.word(j, ch));
      Serial.print("]}");
    } else {
      const auto &m = metrics[ch];
      Serial.printf("{\"rms\":%.2f,\"peak\":%d", m.rms(), m.peak);
      if (stats) Serial.printf(",\"min\":%d,\"max\":%d,\"nonzero\":%d,\"raw_nonzero\":%d,\"samples\":%d",
                               m.low, m.high, m.nonzero, m.rawNonzero, m.samples);
      Serial.print("}");
    }
  }
  if (selected == Mic::BOTH_SLOTS) Serial.print("}");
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
    if (!fitsSerial(config.sampleRate, bits)) {
      Serial.println("ERR reduce sample rate before increasing bit depth");
      return;
    }
    outputBits = bits;
    info();
  } else if (line.startsWith("MIC RATE ") || line == "MIC PORT 0" || line == "MIC PORT 1") {
    int rate = config.sampleRate;
    i2s_port_t next = config.port;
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
    if (rate != config.sampleRate || next != config.port || micStatus != ESP_OK) {
      if (mic.end() != ESP_OK) {
        Serial.println("ERR cannot release microphone");
        return;
      }
      config.port = next;
      config.sampleRate = rate;
      micStatus = mic.begin(config);
    }
    info();
  } else if (micStatus != ESP_OK) {
    Serial.println("ERR microphone unavailable");
  } else if (line == "MIC CHANNEL LEFT" || line == "MIC CHANNEL RIGHT" || line == "MIC CHANNEL BOTH") {
    selected = line.endsWith("LEFT") ? Mic::LEFT_SLOT : line.endsWith("RIGHT") ? Mic::RIGHT_SLOT : Mic::BOTH_SLOTS;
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
  micStatus = mic.begin(config);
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
