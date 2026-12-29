#include <WiFi.h>
#define EYE_NAME "WiFiCamera 1"
#include "../shared/EyeCamera.h"

WiFiServer server(3333);
WiFiClient client;
String line;
String network;
char password[17];
uint32_t lastInput;

void printConnection() {
  Serial.printf("SSID: %s\nPassword: %s\nCamera: %s:3333\n",
                network.c_str(), password, WiFi.softAPIP().toString().c_str());
}

void setup() {
  Serial.begin(115200);
  initEyeCamera();
  if (statusCode != ESP_OK) {
    Serial.printf("ERR camera init 0x%x\n", statusCode);
    for (;;) delay(1000);
  }
  WiFi.mode(WIFI_AP);
  network = "ESP32-EYE-" + String((uint32_t)ESP.getEfuseMac(), HEX);
  const char alphabet[] = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
  for (int i = 0; i < 16; ++i) password[i] = alphabet[esp_random() & 31];
  if (!WiFi.softAP(network.c_str(), password, 1, false, 1)) {
    Serial.println("ERR Wi-Fi AP failed");
    for (;;) delay(1000);
  }
  server.begin();
  printConnection();
}

void loop() {
  if (Serial.available() && Serial.read() == 'i') printConnection();
  if (!client || !client.connected()) {
    client = server.available();
    if (!client) { delay(5); return; }
    client.setNoDelay(true);
    lastInput = millis();
    line = "";
  }
  if (millis() - lastInput > 30000) { client.stop(); return; }
  while (client.available()) {
    int ch = client.read();
    lastInput = millis();
    if (ch == '\n') {
      eyeCommand(client, line);
      line = "";
      return;
    }
    if (ch == '\r') continue;
    if (ch < 32 || ch > 126 || line.length() >= 96) {
      client.stop();
      return;
    }
    line += (char)ch;
  }
  delay(1);
}
