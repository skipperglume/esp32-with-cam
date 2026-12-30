#pragma once
#include <Arduino.h>
#include "esp_camera.h"

static esp_err_t statusCode;

static void initEyeCamera() {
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
  c.frame_size = FRAMESIZE_UXGA;  // Reserve a full-resolution JPEG buffer in PSRAM.
  c.jpeg_quality = 12;
  c.fb_count = 1;
  c.fb_location = CAMERA_FB_IN_PSRAM;
  statusCode = esp_camera_init(&c);
  if (statusCode == ESP_OK) {
    sensor_t *sensor = esp_camera_sensor_get();
    if (!sensor || sensor->set_framesize(sensor, FRAMESIZE_VGA)) statusCode = ESP_FAIL;
  }
}

static void eyeCommand(Stream &output, String command) {
  command.trim();
  if (command == "INFO SYSTEM") {
    uint8_t mac[6];
    esp_efuse_mac_get_default(mac);
    output.printf("{\"firmware\":\"" EYE_NAME "\",\"chip\":\"%s\",\"revision\":%u,"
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
    output.printf("{\"heap_bytes\":%u,\"free_heap_bytes\":%u,\"min_free_heap_bytes\":%u,"
                  "\"psram_bytes\":%u,\"free_psram_bytes\":%u,\"min_free_psram_bytes\":%u}\n",
                  ESP.getHeapSize(), ESP.getFreeHeap(), ESP.getMinFreeHeap(),
                  ESP.getPsramSize(), ESP.getFreePsram(), ESP.getMinFreePsram());
    return;
  }
  if (command == "INFO CAMERA" || command.startsWith("SET ")) {
    if (statusCode != ESP_OK) {
      output.printf("ERR camera init 0x%x\n", statusCode);
      return;
    }
    sensor_t *cameraSensor = esp_camera_sensor_get();
    if (command.startsWith("SET ")) {
      int result = -1;
      if (command == "SET SIZE UXGA" || command == "SET SIZE VGA" || command == "SET SIZE QVGA") {
        result = cameraSensor->set_framesize(cameraSensor, command.endsWith("UXGA") ? FRAMESIZE_UXGA :
                                             command.endsWith("QVGA") ? FRAMESIZE_QVGA : FRAMESIZE_VGA);
      } else {
        struct Control {
          const char *name;
          int low, high;
          int (*apply)(sensor_t *, int);
        };
        const Control controls[] = {
          {"QUALITY", 10, 40, cameraSensor->set_quality},
          {"BRIGHTNESS", -2, 2, cameraSensor->set_brightness},
          {"CONTRAST", -2, 2, cameraSensor->set_contrast},
          {"SATURATION", -2, 2, cameraSensor->set_saturation},
          {"WHITE_BALANCE", 0, 1, cameraSensor->set_whitebal},
          {"AWB_GAIN", 0, 1, cameraSensor->set_awb_gain},
          {"WB_MODE", 0, 4, cameraSensor->set_wb_mode},
          {"AUTO_EXPOSURE", 0, 1, cameraSensor->set_exposure_ctrl},
          {"EXPOSURE", 0, 1200, cameraSensor->set_aec_value},
          {"AUTO_GAIN", 0, 1, cameraSensor->set_gain_ctrl},
          {"GAIN", 0, 30, cameraSensor->set_agc_gain},
          {"HORIZONTAL_FLIP", 0, 1, cameraSensor->set_hmirror},
          {"VERTICAL_FLIP", 0, 1, cameraSensor->set_vflip},
          {"LENS_CORRECTION", 0, 1, cameraSensor->set_lenc},
        };
        char name[24], extra;
        long value;
        if (sscanf(command.c_str(), "SET %23s %ld%c", name, &value, &extra) == 2) {
          for (const auto &control : controls) {
            if (strcmp(name, control.name) == 0 && control.apply &&
                value >= control.low && value <= control.high) {
              result = control.apply(cameraSensor, value);
              break;
            }
          }
        }
      }
      if (result != 0) {
        output.println("ERR invalid or unsupported setting");
        return;
      }
    }
    const auto &state = cameraSensor->status;
    output.printf("{\"status\":\"ESP_OK\",\"pid\":\"0x%x\",\"format\":\"JPEG\","
                  "\"size\":\"%s\",\"quality\":%u,\"brightness\":%d,"
                  "\"contrast\":%d,\"saturation\":%d,\"white_balance\":%u,"
                  "\"awb_gain\":%u,\"wb_mode\":%u,\"auto_exposure\":%u,"
                  "\"exposure\":%u,\"auto_gain\":%u,\"gain\":%u,\"lens_correction\":%u,\"horizontal_flip\":%u,\"vertical_flip\":%u}\n",
                  cameraSensor->id.PID, state.framesize == FRAMESIZE_UXGA ? "UXGA" :
                  state.framesize == FRAMESIZE_QVGA ? "QVGA" : "VGA",
                  state.quality, state.brightness, state.contrast, state.saturation,
                  state.awb, state.awb_gain, state.wb_mode, state.aec,
                  state.aec_value, state.agc, state.agc_gain, state.lenc,
                  state.hmirror, state.vflip);
    return;
  }
  if (command == "INFO") {
    output.printf("PSRAM bytes=%u free=%u camera=%s PID=0x%x\n",
                  ESP.getPsramSize(), ESP.getFreePsram(), esp_err_to_name(statusCode),
                  statusCode == ESP_OK ? esp_camera_sensor_get()->id.PID : 0);
    return;
  }
  if (command != "SNAP") return;
  if (statusCode != ESP_OK) {
    output.printf("ERR camera init 0x%x\n", statusCode);
    return;
  }
  // Release the queued exposure so the next frame is current.
  camera_fb_t *frame = esp_camera_fb_get();
  if (frame) esp_camera_fb_return(frame);
  frame = esp_camera_fb_get();
  if (!frame) {
    output.println("ERR capture failed");
    return;
  }
  output.printf("JPEG %u\n", (unsigned)frame->len);
  output.write(frame->buf, frame->len);
  esp_camera_fb_return(frame);
}
