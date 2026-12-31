#define EYE_NAME "EyeWHO 1"
#include "../shared/FaceDetector.h"

void setup() {
  Serial.begin(921600);
  initFaceCamera();
  if (statusCode != ESP_OK) Serial.printf("ERR camera %s\n", esp_err_to_name(statusCode));
  else Serial.println("EyeWHO ready | DETECT for text | DETECT JPEG for binary");
}

void loop() {
  if (!Serial.available()) { delay(2); return; }
  String command = Serial.readStringUntil('\n');
  command.trim();
  if (command == "DETECT" || command == "DETECT JPEG") detectFaces(Serial, command == "DETECT JPEG");
  else if (command.startsWith("INFO") || command == "SET SIZE VGA" || command == "SET SIZE QVGA") eyeCommand(Serial, command);
  else Serial.println("ERR use SET SIZE VGA/QVGA, INFO SYSTEM, INFO CAMERA, DETECT or DETECT JPEG");
}
