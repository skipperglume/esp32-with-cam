#pragma once
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>

// Serial field order is shared with timing_rtos.py. Frequency uses tenths of Hz.
struct Config {
  int clock=1, period=10, deadline=8, hz10=20, amplitude=100, noise=0;
  int algorithm=1, window=8, iterations=0, service=0, capacity=50, policy=1;
  int load=0, producerPriority=3, consumerPriority=2, loadPriority=1;
  int producerCore=1, consumerCore=1, loadCore=1, duration=10, producerWork=2;

  bool parse(const char *text) {
    int *fields[] = {&clock,&period,&deadline,&hz10,&amplitude,&noise,&algorithm,
      &window,&iterations,&service,&capacity,&policy,&load,&producerPriority,
      &consumerPriority,&loadPriority,&producerCore,&consumerCore,&loadCore,
      &duration,&producerWork};
    const int low[] = {0,1,1,1,1,0,0,1,0,0,1,0,0,1,1,1,0,0,0,1,0};
    const int high[] = {4,1000,5000,1000,1000,100,6,64,100000,1000,500,3,95,5,5,5,2,2,2,120,50};
    for (unsigned i=0; i<sizeof(fields)/sizeof(fields[0]); ++i) {
      char *end;
      long value = strtol(text, &end, 10);
      if (end == text || value < low[i] || value > high[i] ||
          (*end && *end != ' ')) return false;
      *fields[i] = value;
      text = end;
    }
    return !*text && hz10 * period < 5000 && (policy != 3 || capacity == 1);
  }
};

struct Sample {
  uint32_t seq, due, start;
  float value;
};

struct Filter {
  float ring[64] = {};
  int count=0, pos=0;

  float process(float x, const Config &cfg) {
    ring[pos] = x;
    pos = (pos+1) % cfg.window;
    if (count < cfg.window) ++count;
    if (cfg.algorithm == 0) return x;
    if (cfg.algorithm == 4) { // Sine approximation on a normalized input
      float y=x/cfg.amplitude, z=y*y;
      return y*(1-z/6+z*z/120-z*z*z/5040);
    }
    if (cfg.algorithm == 5) { // Leibniz partial sum
      double sum=0;
      for (int i=0; i<cfg.window*100; ++i) sum += (i&1 ? -1.0 : 1.0)/(2*i+1);
      return 4*sum;
    }
    float sum=0, squares=0, weighted=0;
    for (int i=0; i<count; ++i) {
      float v=ring[(pos+cfg.window-1-i)%cfg.window];
      sum += v;
      squares += v*v;
      weighted += (count-i)*v;
    }
    float mean=sum/count;
    if (cfg.algorithm == 2) return sqrtf(squares/count);
    if (cfg.algorithm == 3) return fmaxf(0, squares/count-mean*mean);
    if (cfg.algorithm == 6) return 2*weighted/(count*(count+1));
    return mean;
  }
};
