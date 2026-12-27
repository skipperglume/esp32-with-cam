#include "esp_camera.h"

esp_err_t statusCode;

void setup() {
  Serial.begin(115200);
  pinMode(13, INPUT_PULLUP);
  pinMode(14, INPUT_PULLUP);
  camera_config_t c = {};
  c.pin_pwdn = c.pin_reset = -1;
  c.pin_xclk = 4;
  c.pin_sccb_sda = 18;
  c.pin_sccb_scl = 23;
  c.pin_d0 = 34;
  c.pin_d1 = 13;
  c.pin_d2 = 14;
  c.pin_d3 = 35;
  c.pin_d4 = 39;
  c.pin_d5 = 38;
  c.pin_d6 = 37;
  c.pin_d7 = 36;
  c.pin_vsync = 5;
  c.pin_href = 27;
  c.pin_pclk = 25;
  c.ledc_channel = LEDC_CHANNEL_0;
  c.ledc_timer = LEDC_TIMER_0;
  c.xclk_freq_hz = 20000000;
  c.pixel_format = PIXFORMAT_JPEG;
  c.frame_size = FRAMESIZE_VGA;
  c.jpeg_quality = 12;
  c.fb_count = 1;
  c.fb_location = CAMERA_FB_IN_PSRAM;
  statusCode = esp_camera_init(&c);
  if (statusCode == ESP_OK) Serial.println("ESP32-EYE is ready");
  else Serial.printf("ERR camera init 0x%x\n", statusCode);
}

void loop() {
  if (!Serial.available()) {
    delay(5);
    return;
  }
  String command = Serial.readStringUntil('\n');
  command.trim();
  if (command == "INFO SYSTEM") {
    uint8_t mac[6];
    esp_efuse_mac_get_default(mac);
    Serial.printf("{\"firmware\":\"EyeUSB 2\",\"chip\":\"%s\",\"revision\":%u,"
                  "\"cores\":%u,\"cpu_mhz\":%u,\"flash_bytes\":%u,\"flash_hz\":%u,"
                  "\"sdk\":\"%s\",\"sketch_bytes\":%u,\"free_sketch_bytes\":%u,"
                  "\"mac\":\"%02x:%02x:%02x:%02x:%02x:%02x\",\"uptime_ms\":%u}\n",
                  ESP.getChipModel(), ESP.getChipRevision(), ESP.getChipCores(),
                  ESP.getCpuFreqMHz(), ESP.getFlashChipSize(), ESP.getFlashChipSpeed(),
                  ESP.getSdkVersion(), ESP.getSketchSize(), ESP.getFreeSketchSpace(),
                  mac[0], mac[1], mac[2], mac[3], mac[4], mac[5], millis());
    return;
  }
  if (command == "INFO MEMORY") {
    Serial.printf("{\"heap_bytes\":%u,\"free_heap_bytes\":%u,\"min_free_heap_bytes\":%u,"
                  "\"psram_bytes\":%u,\"free_psram_bytes\":%u,\"min_free_psram_bytes\":%u}\n",
                  ESP.getHeapSize(), ESP.getFreeHeap(), ESP.getMinFreeHeap(),
                  ESP.getPsramSize(), ESP.getFreePsram(), ESP.getMinFreePsram());
    return;
  }
  if (command == "INFO CAMERA" || command.startsWith("SET ")) {
    if (statusCode != ESP_OK) {
      Serial.printf("ERR camera init 0x%x\n", statusCode);
      return;
    }
    sensor_t *cameraSensor = esp_camera_sensor_get();
    if (command.startsWith("SET ")) {
      int result = -1;
      int value;
      char extra;
      if (command == "SET SIZE VGA" || command == "SET SIZE QVGA") {
        result = cameraSensor->set_framesize(cameraSensor, command.endsWith("QVGA") ? FRAMESIZE_QVGA : FRAMESIZE_VGA);
      } else if (sscanf(command.c_str(), "SET QUALITY %d%c", &value, &extra) == 1
                 && value >= 10 && value <= 40) {
        result = cameraSensor->set_quality(cameraSensor, value);
      } else if (sscanf(command.c_str(), "SET BRIGHTNESS %d%c", &value, &extra) == 1
                 && value >= -2 && value <= 2) {
        result = cameraSensor->set_brightness(cameraSensor, value);
      }
      if (result != 0) {
        Serial.println("ERR invalid or unsupported setting");
        return;
      }
    }
    Serial.printf("{\"status\":\"ESP_OK\",\"pid\":\"0x%x\",\"format\":\"JPEG\","
                  "\"size\":\"%s\",\"quality\":%u,\"brightness\":%d}\n",
                  cameraSensor->id.PID, cameraSensor->status.framesize == FRAMESIZE_QVGA ? "QVGA" : "VGA",
                  cameraSensor->status.quality, cameraSensor->status.brightness);
    return;
  }
  if (command == "INFO") {
    Serial.printf("PSRAM bytes=%u free=%u camera=%s PID=0x%x\n",
                  ESP.getPsramSize(), ESP.getFreePsram(), esp_err_to_name(statusCode),
                  statusCode == ESP_OK ? esp_camera_sensor_get()->id.PID : 0);
    return;
  }
  if (command != "SNAP") return;
  if (statusCode != ESP_OK) {
    Serial.printf("ERR camera init 0x%x\n", statusCode);
    return;
  }
  // Release the queued exposure so the next frame is current.
  camera_fb_t *frame = esp_camera_fb_get();
  if (frame) esp_camera_fb_return(frame);
  frame = esp_camera_fb_get();
  if (!frame) {
    Serial.println("ERR capture failed");
    return;
  }
  Serial.printf("JPEG %u\n", (unsigned)frame->len);
  Serial.write(frame->buf, frame->len);
  esp_camera_fb_return(frame);
}
