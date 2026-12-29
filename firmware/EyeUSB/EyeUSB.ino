#include "esp_camera.h"
#ifndef EYE_BAUD
#define EYE_BAUD 115200
#define EYE_NAME "EyeUSB 2.1"
#endif

#include "../shared/EyeCamera.h"

void setup() {
  Serial.begin(EYE_BAUD);
  initEyeCamera();
  if (statusCode == ESP_OK) Serial.println("ESP32-EYE is ready");
  else Serial.printf("ERR camera init 0x%x\n", statusCode);
}

void loop() {
  if (!Serial.available()) {
    delay(5);
    return;
  }
  String command = Serial.readStringUntil('\n');
  eyeCommand(Serial, command);
}
