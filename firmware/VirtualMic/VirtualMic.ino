// Standalone ESP32-EYE microphone for the Linux PipeWire bridge.
#include <Arduino.h>
#include "../shared/EyeMicrophone.h"

constexpr int SAMPLE_RATE = 16000;
constexpr int DMA_BLOCK = SAMPLE_RATE / 50;
static EyeMicrophone<DMA_BLOCK> mic;
static int16_t pcm[DMA_BLOCK];
static bool streaming = false;
static uint32_t lastPing;
static uint32_t sequence;

static void stopStream() {
  mic.end();
  streaming = false;
}

static bool startStream() {
  EyeMicrophone<DMA_BLOCK>::Config config;
  config.sampleRate = SAMPLE_RATE;
  if (mic.begin(config) != ESP_OK) return false;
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
  if (mic.readPCM16(pcm) != ESP_OK) {
    stopStream();
    Serial.println("ERR I2S read");
    return;
  }
  Serial.printf("PCM %lu 640\n", (unsigned long)sequence++);
  Serial.write((const uint8_t *)pcm, sizeof(pcm));
}
