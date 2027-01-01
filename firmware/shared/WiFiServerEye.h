#pragma once
#include <WiFi.h>
#include <sys/socket.h>
#include <errno.h>
#include <Preferences.h>
#ifdef EYE_FACE
#include "FaceDetector.h"
#else
#include "EyeCamera.h"
#endif

WiFiServer server(3333);
WiFiClient client;
String line;
String network;
char password[17];
uint32_t lastInput;

void printConnection() {
  Serial.printf("USB ROTATE 1\nSSID: %s\nPassword: %s\nCamera: %s:3333\n",
                network.c_str(), password, WiFi.softAPIP().toString().c_str());
}

bool saveNewPassword(Preferences &prefs, char (&value)[17]) {
  const char alphabet[] = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  for (int i = 0; i < 16; ++i) value[i] = alphabet[esp_random() & 31];
  value[16] = 0;
  return prefs.putString("password", value) == 16;
}

// Serial only. The TCP command parser never calls this handler.
void handleUsb() {
  static const char command[] = "ROTATE WIFI\n";
  static size_t pos = 0;
  static uint32_t last = 0;
  if (!Serial.available()) return;
  int ch = Serial.read();
  if (millis() - last > 1000) pos = 0;
  last = millis();
  if (ch == 'i') printConnection();
  if (ch != command[pos]) {
    pos = 0;
    return;
  }
  if (++pos != sizeof(command) - 1) return;
  pos = 0;
  Preferences prefs;
  char next[17];
  bool saved = prefs.begin("wifi-camera", false) && saveNewPassword(prefs, next);
  prefs.end();
  if (!saved) {
    Serial.println("ERR USB ROTATE");
    return;
  }
  // Start the AP with the persisted password before reporting new details.
  Serial.flush();
  ESP.restart();
}

void setup() {
  Serial.begin(115200);
#ifdef EYE_FACE
  initFaceCamera();
#else
  initEyeCamera();
#endif
  if (statusCode != ESP_OK) {
    Serial.printf("ERR camera init 0x%x\n", statusCode);
    for (;;) delay(1000);
  }
  WiFi.onEvent([](WiFiEvent_t event) {
    if (event == ARDUINO_EVENT_WIFI_AP_STACONNECTED) Serial.println("Wi-Fi station joined");
    if (event == ARDUINO_EVENT_WIFI_AP_STAIPASSIGNED) Serial.println("DHCP address assigned");
    if (event == ARDUINO_EVENT_WIFI_AP_STADISCONNECTED) Serial.println("Wi-Fi station left");
  });
  WiFi.mode(WIFI_AP);
  network = "ESP32-EYE-" + String((uint32_t)ESP.getEfuseMac(), HEX);
  Preferences prefs;
  if (!prefs.begin("wifi-camera", false)) {
    Serial.println("ERR cannot open Wi-Fi preferences");
    for (;;) delay(1000);
  }
  if (prefs.getString("password", password, sizeof(password)) == 0) {
    if (!saveNewPassword(prefs, password)) {
      Serial.println("ERR cannot save Wi-Fi password");
      for (;;) delay(1000);
    }
  }
  prefs.end();
  if (!WiFi.softAP(network.c_str(), password, 1, false, 1)) {
    Serial.println("ERR Wi-Fi AP failed");
    for (;;) delay(1000);
  }
  server.begin();
  printConnection();
}

void loop() {
  handleUsb();
  if (client.fd() < 0) {
    client = server.available();
    if (!client) { delay(5); return; }
    Serial.println("Camera TCP client connected");
    client.setNoDelay(true);
    lastInput = millis();
    line = "";
  }
  if (!client.available()) {
    // A one-byte peek distinguishes a clean TCP close from a temporarily idle socket.
    char byte;
    int n = recv(client.fd(), &byte, 1, MSG_PEEK | MSG_DONTWAIT);
    if (n == 0 || (n < 0 && errno != EAGAIN && errno != EWOULDBLOCK && errno != EINTR)) {
      Serial.println("Camera TCP client disconnected");
      client.stop();
      return;
    }
  }
  if (millis() - lastInput > 30000) {
    Serial.println("Camera TCP idle timeout");
    client.stop();
    return;
  }
  while (client.available()) {
    int ch = client.read();
    lastInput = millis();
    if (ch == '\n') {
      if (line != "SNAP") Serial.printf("RX %s\n", line.c_str());
#ifdef EYE_FACE
      if (line == "DETECT JPEG" || line == "DETECT") {
        detectFaces(client, line == "DETECT JPEG");
      } else
#endif
      {
        eyeCommand(client, line);
      }
      lastInput = millis();
      line = "";
      return;
    }
    if (ch == '\r') continue;
    if (ch < 32 || ch > 126 || line.length() >= 96) {
      Serial.printf("Invalid command byte %d at %u\n", ch, line.length());
      client.stop();
      return;
    }
    line += (char)ch;
  }
  delay(1);
}
