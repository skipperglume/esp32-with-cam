#pragma once
#include <stdint.h>
#include <math.h>

struct AudioMetrics {
  int low = INT16_MAX, high = INT16_MIN, peak = 0;
  int nonzero = 0, rawNonzero = 0, samples = 0;
  uint64_t energy = 0;

  void update(int16_t value, int32_t rawWord) {
    const int sample = value;
    const int magnitude = sample < 0 ? -sample : sample;
    if (sample < low) low = sample;
    if (sample > high) high = sample;
    if (magnitude > peak) peak = magnitude;
    energy += sample * sample;
    nonzero += sample != 0;
    rawNonzero += rawWord != 0;
    ++samples;
  }

  double rms() const { return samples ? sqrt((double)energy / samples) : 0; }
  void reset() { *this = AudioMetrics{}; }
};
