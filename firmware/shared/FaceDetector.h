#pragma once
#include <Arduino.h>
#include "img_converters.h"
#include "human_face_detect_msr01.hpp"
#include "human_face_detect_mnp01.hpp"
#include "EyeCamera.h"

static uint8_t *rgb;
static uint32_t sequence;

static void initFaceCamera() {
  initEyeCamera();
  if (statusCode == ESP_OK) {
    sensor_t *sensor = esp_camera_sensor_get();
    if (sensor->set_framesize(sensor, FRAMESIZE_QVGA)) statusCode = ESP_FAIL;
  }
  if (statusCode == ESP_OK) {
    rgb = (uint8_t *)ps_malloc(320 * 240 * 3);
    if (!rgb) statusCode = ESP_ERR_NO_MEM;
  }
}

static void detectFaces(Stream &output, bool sendImage) {
  if (statusCode != ESP_OK) {
    output.printf("ERR camera %s\n", esp_err_to_name(statusCode));
    return;
  }
  // Release the queued exposure, then hold the new JPEG through transmission.
  camera_fb_t *frame = esp_camera_fb_get();
  if (frame) esp_camera_fb_return(frame);
  frame = esp_camera_fb_get();
  if (!frame) { output.println("ERR capture failed"); return; }
  const bool vga = frame->width == 640 && frame->height == 480;
  const bool qvga = frame->width == 320 && frame->height == 240;
  const int scale = vga ? 2 : 1;
  // Decode VGA at half size directly into the existing PSRAM buffer.
  if ((!vga && !qvga) || frame->format != PIXFORMAT_JPEG ||
      !(vga ? jpg2rgb565(frame->buf, frame->len, rgb, JPG_SCALE_2X)
            : fmt2rgb888(frame->buf, frame->len, frame->format, rgb))) {
    esp_camera_fb_return(frame);
    output.println("ERR expected decodable VGA or QVGA JPEG");
    return;
  }
  static HumanFaceDetectMSR01 proposals(0.1F, 0.5F, 10, 0.2F);
  static HumanFaceDetectMNP01 refine(0.5F, 0.3F, 5);
  uint32_t start = micros();
  auto *rgb565 = reinterpret_cast<uint16_t *>(rgb);
  auto &candidates = vga ? proposals.infer(rgb565, {240, 320, 3})
                         : proposals.infer(rgb, {240, 320, 3});
  auto &faces = vga ? refine.infer(rgb565, {240, 320, 3}, candidates)
                    : refine.infer(rgb, {240, 320, 3}, candidates);
  uint32_t elapsed = micros() - start;
  output.printf("{\"frame\":%u,\"width\":%u,\"height\":%u,\"inference_us\":%u,"
                "\"jpeg_bytes\":%u,\"count\":%u,\"faces\":[",
                ++sequence, (unsigned)frame->width, (unsigned)frame->height, elapsed, sendImage ? (unsigned)frame->len : 0U, (unsigned)faces.size());
  bool first = true;
  for (const auto &face : faces) {
    output.printf("%s{\"score\":%.4f,\"box\":[%d,%d,%d,%d],\"landmarks\":[",
                  first ? "" : ",", face.score, scale * face.box[0], scale * face.box[1], scale * face.box[2], scale * face.box[3]);
    first = false;
    for (size_t i = 0; i + 1 < face.keypoint.size(); i += 2)
      output.printf("%s[%d,%d]", i ? "," : "", scale * face.keypoint[i], scale * face.keypoint[i+1]);
    output.print("]}");
  }
  output.println("]}");
  if (sendImage) output.write(frame->buf, frame->len);
  esp_camera_fb_return(frame);
}
