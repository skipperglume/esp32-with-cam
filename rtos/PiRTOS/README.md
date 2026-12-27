# PiRTOS · Can a busy ESP32 keep time?

The [sketch](PiRTOS.ino) estimates π three times while a heartbeat is due every 10 ms. Look at **skipped** first, then compare **time_us**. The first comparison tests responsiveness. The second tests parallel computing.

## Run it

Use the original dual-core ESP32-EYE and a data USB cable. Follow the [root setup](../../README.md) for PlatformIO. Close notebooks and monitors using the serial port. Uploading replaces the running application. The camera and microphone are unused.

From the repository root, adjust the device name as needed.

```bash
.buildenv/bin/pio run -d rtos/PiRTOS
.buildenv/bin/pio run -d rtos/PiRTOS -t upload --upload-port /dev/ttyUSB0
.buildenv/bin/pio device monitor -d rtos/PiRTOS --port /dev/ttyUSB0
```

The monitor uses 921600 baud. If using Arduino IDE, open PiRTOS.ino with the ESP32 Wrover Module profile, Arduino-ESP32 2.0.17 and newline endings. Press RST or send `RUN` if you missed the first report.

## What happens at startup?

Each mode evaluates the same 500,000 terms using double precision. Term k is (+1 or −1) / (2k + 1), alternating signs from positive at k = 0. Multiply the sum by four. Expect about **3.141590654**. The true value differs by about 0.000002 because this series converges slowly.

| Mode | Who does the math? | What happens to the heartbeat? |
| --- | --- | --- |
| SEQUENTIAL | The Arduino loop task | It only checks for overdue beats after finishing. |
| RTOS_SINGLE | One worker on the loop task's core | The controller wakes at least once per queue timeout to check time, subject to scheduling delays. |
| RTOS_DUAL | Two workers on separate cores | The controller checks time while waiting for both partial results. |

Arduino already uses FreeRTOS in all three modes. A **task** is a function the scheduler can pause and resume. Each worker sleeps on its own **queue** until a job arrives. The controller waits up to one scheduler tick for a result. While it waits, a worker can run. When the controller wakes, priority 2 lets it preempt a priority 1 worker on the same core. The two workers never modify a shared sum.

The heartbeat is a software counter. No LED is needed. The schedule starts fresh for each run. If a check occurs at 35 ms with the first beat due at 10 ms, one beat is serviced 25 ms late and two more are counted as skipped. The next beat is due at 40 ms.

## Try three experiments

Send one line at a time. Settings persist until reset. Wait for a run to finish before sending another command.

1. Send `RUN` five times. Compare SEQUENTIAL and RTOS_SINGLE for timing. Compare RTOS_SINGLE and RTOS_DUAL for speed. Use the median times.
2. Send `N 100`, then `RUN`. Repeat with `N 500000` and `N 1000000`. Valid counts range from 100 to 10000000. A run under 10 ms has no heartbeat due. Queue overhead can dominate short runs.
3. Send `FLOAT`, then `RUN`. Compare error and throughput with `DOUBLE` followed by `RUN`. Float uses 32-bit partial sums. The final reduction uses double. Splitting changes rounding order.

## Read the report

- **cores** identifies the math cores. **pi** and **error** give the estimate and its absolute difference from a double-precision reference.
- **time_us** measures elapsed microseconds on the ESP32, including queue coordination and scheduling. Serial printing, worker creation and pauses between runs are excluded. **terms_s** is the number of terms per second.
- **beats** counts serviced slots. **skipped** counts missed additional slots. **max_late_us** is the largest delay from the oldest due slot. Compare runs of similar duration or calculate skipped / (beats + skipped) when the denominator is positive.
- **Speedup** divides RTOS_SINGLE time by RTOS_DUAL time. A value above 1 means both cores finished sooner. **Efficiency** is speedup divided by two as a percentage.

Every 65,536 terms the calculation pauses one tick so idle tasks can run. These pauses, background tasks and timer resolution affect the results. This is a scheduling experiment, not a pure CPU benchmark.
