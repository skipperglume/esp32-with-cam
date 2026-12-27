// PiRTOS: compare scheduling and parallelism on a dual-core ESP32.
// No camera, microphone, Wi-Fi or PSRAM required.
#include <Arduino.h>
#include <esp_timer.h>
#include <freertos/FreeRTOS.h>
#include <freertos/task.h>
#include <freertos/queue.h>
#include <math.h>

constexpr int64_t PERIOD_US = 10000;  // 10 ms makes short delays visible.
constexpr double REFERENCE = 3.141592653589793;
uint32_t terms = 500000;
bool useFloat = false;

struct Job {
  uint32_t first, end;  // Half-open interval: first included, end excluded.
  bool singlePrecision;
};

struct Result {
  double sum;
  int core;
};

struct Beat {
  int64_t next;
  int64_t worst = 0;
  uint32_t served = 0;
  uint32_t skipped = 0;
};

QueueHandle_t inbox[2];
QueueHandle_t results;

// Leibniz: pi / 4 = 1 - 1/3 + 1/5 - 1/7 + ...
// Use the original index for the sign even when a worker starts mid-series.
struct Series {
  template <typename T>
  static T partialSum(uint32_t first, uint32_t end) {
    T sum = 0;
    for (uint32_t k = first; k < end; ++k) {
      sum += ((k & 1) ? T(-1) : T(1)) / T(2 * k + 1);
      // Allow idle tasks to run on long jobs. Include this cost in every mode.
      if ((k & 65535U) == 65535U) vTaskDelay(1);
    }
    return sum;
  }
};

double calculate(Job job) {
  if (job.singlePrecision) return Series::partialSum<float>(job.first, job.end);
  return Series::partialSum<double>(job.first, job.end);
}

void worker(void *arg) {
  QueueHandle_t jobs = static_cast<QueueHandle_t>(arg);
  for (;;) {
    Job job;
    // Block without burning CPU until the controller sends a calculation.
    xQueueReceive(jobs, &job, portMAX_DELAY);
    Result result = {calculate(job), xPortGetCoreID()};
    xQueueSend(results, &result, portMAX_DELAY);
  }
}

// Serve at most one overdue beat. Count the other elapsed slots as skipped.
void heartbeat(Beat &beat, int64_t now) {
  if (now < beat.next) return;
  int64_t late = now - beat.next;
  if (late > beat.worst) beat.worst = late;
  uint32_t skipped = late / PERIOD_US;
  beat.skipped += skipped;
  ++beat.served;
  beat.next += (skipped + 1) * PERIOD_US;
}

// The Arduino loop task runs at higher priority than both workers.
// Mode 0 does its own math. Mode 1 delegates to a worker on the same core.
// Mode 2 sends disjoint halves to workers on different cores.
int64_t benchmark(int mode) {
  const char *names[] = {"SEQUENTIAL", "RTOS_SINGLE", "RTOS_DUAL"};
  Job full = {0, terms, useFloat};
  int here = xPortGetCoreID();
  double sum = 0;
  unsigned coreMask = 0;
  Beat beat;
  int64_t start = esp_timer_get_time();
  beat.next = start + PERIOD_US;
  if (mode == 0) {
    sum = calculate(full);
    coreMask = 1U << here;
  } else {
    if (mode == 1) {
      xQueueSend(inbox[here], &full, portMAX_DELAY);
    } else {
      Job left = {0, terms / 2, useFloat};
      Job right = {terms / 2, terms, useFloat};
      xQueueSend(inbox[0], &left, portMAX_DELAY);
      xQueueSend(inbox[1], &right, portMAX_DELAY);
    }
    int remaining = mode;
    while (remaining > 0) {
      Result result;
      // Waiting for one tick lets the worker run. When the wait expires,
      // FreeRTOS can preempt the worker to service the heartbeat.
      if (xQueueReceive(results, &result, 1) == pdTRUE) {
        sum += result.sum;
        coreMask |= 1U << result.core;
        --remaining;
      }
      heartbeat(beat, esp_timer_get_time());
    }
  }
  const int64_t finish = esp_timer_get_time();
  heartbeat(beat, finish);
  const int64_t elapsed = finish - start;
  double pi = 4.0 * sum;
  // Print only after timing to exclude slow serial output.
  Serial.printf("%s cores=%s pi=%.12f error=%.3e time_us=%lld terms_s=%.0f "
                "beats=%u skipped=%u max_late_us=%lld\n",
                names[mode], coreMask == 3 ? "0+1" : (coreMask == 2 ? "1" : "0"),
                pi, fabs(pi - REFERENCE), (long long)elapsed,
                terms * 1e6 / (elapsed ? elapsed : 1), beat.served, beat.skipped,
                (long long)beat.worst);
  return elapsed;
}

void runComparison() {
  Serial.printf("\nN=%u precision=%s heartbeat_us=%lld\n", terms,
                useFloat ? "float" : "double", (long long)PERIOD_US);
  int64_t single = 0;
  for (int mode = 0; mode < 3; ++mode) {
    delay(50);
    int64_t elapsed = benchmark(mode);
    if (mode == 1) single = elapsed;
    if (mode == 2 && elapsed > 0) {
      double speedup = double(single) / elapsed;
      Serial.printf("RTOS_SINGLE / RTOS_DUAL = %.3fx, efficiency = %.1f%%\n",
                    speedup, 50.0 * speedup);
    }
  }
}

void setup() {
  Serial.begin(921600);
  delay(800);
  results = xQueueCreate(2, sizeof(Result));
  for (int core = 0; core < 2; ++core) {
    inbox[core] = xQueueCreate(1, sizeof(Job));
    if (!results || !inbox[core] ||
        xTaskCreatePinnedToCore(worker, core ? "Pi1" : "Pi0", 4096,
                                inbox[core], 1, nullptr, core) != pdPASS) {
      Serial.println("ERROR: cannot start both workers. Use a dual-core ESP32.");
      for (;;) delay(1000);
    }
  }
  vTaskPrioritySet(nullptr, 2);
  runComparison();
  Serial.println("Commands: RUN | N 500000 | FLOAT | DOUBLE (send LF)");
}

void loop() {
  if (!Serial.available()) {
    delay(10);
    return;
  }
  String line = Serial.readStringUntil('\n');
  line.trim();
  line.toUpperCase();
  if (line == "RUN") {
    runComparison();
  } else if (line == "FLOAT" || line == "DOUBLE") {
    useFloat = line == "FLOAT";
    Serial.println("Precision updated. Send RUN.");
  } else if (line.startsWith("N ")) {
    String value = line.substring(2);
    long n = value.toInt();
    if (n < 100 || n > 10000000 || String(n) != value) {
      Serial.println("Use N 100 through N 10000000");
      return;
    }
    terms = n;
    Serial.println("Term count updated. Send RUN.");
  } else {
    Serial.println("Commands: RUN | N 500000 | FLOAT | DOUBLE");
  }
}
