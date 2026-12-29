# TimingRTOS on the ESP32-EYE

Can a task wake up on time while its results arrive late? Generate a sine wave on the board, send samples through a FreeRTOS queue and measure when a second task finishes each calculation. A third task creates adjustable CPU competition. No camera, microphone or external sensor is needed.

## Flash once

Use the original dual-core ESP32-EYE and a data USB cable. Uploading replaces the running application. From the repository root on Linux or macOS run

```bash
python3 -m venv .buildenv
.buildenv/bin/python -m pip install platformio
.buildenv/bin/pio run -d rtos/TimingRTOS
.buildenv/bin/pio device list
.buildenv/bin/pio run -d rtos/TimingRTOS -t upload --upload-port /dev/ttyUSB0
```

Replace the example port with your device. The project pins Espressif32 6.12.0 and uses the Arduino framework with the ESP-WROVER-KIT board profile. If upload stalls at Connecting, hold BOOT, tap RESET and release BOOT when writing begins.

## Run an experiment

Use Python 3.10 or newer on the computer connected to the board.

```bash
python3 -m venv .venv
.venv/bin/python -m pip install -r requirements.txt
.venv/bin/jupyter lab
```

1. Close any serial monitor. Open [timing_rtos.ipynb](../../timing_rtos.ipynb), run the code cell and select or type the USB port.
2. Select **02_periodic**, click **Load preset**, then **Start**. The first run lasts ten seconds. **Stop** ends it early.
3. Click **Export CSV** before starting another run. Each export creates a timestamped directory under `timing_results/` containing settings.json, producer.csv, consumer.csv and statistics.csv.
4. Repeat with **01_delay**. Compare the gap between actual and scheduled starts. The producer waits an extra 2 ms per sample to simulate work. A relative delay adds that time to each cycle. An absolute schedule aims for the next 10 ms boundary.
5. Edit controls and use **Save preset** with a new name starting with a letter. Local presets live alongside the [17 examples](../../presets/timing) and are ignored by Git. **Reset** restores the default controls. Changing experiments requires no reflash.

## What to compare

| Presets | Experiment | Look for |
| --- | --- | --- |
| 01–05 | Relative delay, vTaskDelayUntil, FreeRTOS software timer, esp_timer and hardware timer | Compare drift, interval jitter and skipped periods. |
| 06–08, 14 | CPU load, priority changes and separate cores | Can the producer preempt the load task? Check consumer misses too. |
| 09–13 | Slow consumer, bigger queue, drop oldest, latest only and blocking | A bigger queue can reduce drops while increasing wait time. |
| 15 | Short deadline | Count late completions even when the queue stays small. |
| 16 | Noisy signal | Compare raw values with filtered output and vary the window. |
| 17 | Combined stress | Reduce one source of work per run to find the bottleneck. |

FreeRTOS delays and software timers use scheduler ticks. A software timer callback runs in the timer service task. The ESP timer uses a microsecond time base and the hardware timer signals from an interrupt. All three timer modes wake the producer through a binary semaphore. Multiple pulses can merge while it is busy. The timestamps measure task execution, so even a precise timer can show jitter.

**Processing.** Choose identity, moving average, RMS, population variance, triangular FIR, a Taylor approximation of sine on normalized input or a Leibniz estimate of π using 100 terms per window unit. The π calculation ignores the signal. Keep frequency below half the nominal sample rate. Iterations add CPU work, while service time suspends the consumer. Producer work simulates a delay before enqueueing.

**Queues.** Blocking waits for space. Drop newest preserves the backlog. Drop oldest makes room for fresh input. Latest keeps only one pending sample. The consumer may already be processing another sample.

**CPU.** Higher numbers mean higher task priority. Pin each task to core 0 or 1 or allow automatic scheduling. Load percentage requests a busy fraction of a 20 ms cycle. Preemption changes actual work. Compare load_blocks across equal durations as a measure of completed background work. This is not a CPU utilization meter.

## Read the measurements

Times are in microseconds relative to the board's experiment start. Join producer and consumer rows by seq, since serial arrival order can differ.

- **Jitter** equals the interval between consecutive starts minus the target period. The first value is zero. **Drift** is start_us minus scheduled_us.
- **Wait** includes simulated producer work, blocking and queue residence. **Work** includes processing, service delay and preemption.
- **Late** means finish_us exceeded scheduled_us plus the deadline. With a 10 ms scheduled start and an 8 ms deadline, a finish at 18.5 ms misses by 0.5 ms.
- **Skipped** counts whole periods bypassed by scheduled modes. Relative delay retains the original timeline to expose drift. **Dropped** counts discarded queue samples. **Misses** counts late completed results. Pending samples can remain at shutdown.
- **Trace lost** counts omitted telemetry records. Use final END counters for totals when plots have gaps. High water tracks observed queue depth. Stack readings indicate minimum remaining task stack space.

## Serial checks and troubleshooting

For a standalone check close the notebook connection and run

```bash
.buildenv/bin/pio device monitor -d rtos/TimingRTOS --port /dev/ttyUSB0
```

Send newline-terminated `INFO` at 921600 baud. Expect `TimingRTOS 1 IDLE`. Send `START` for defaults or `STOP` during a run. BEGIN precedes producer (P), consumer (C) and periodic STAT rows. END closes the run. [timing_rtos.py](../../utils/timing_rtos.py) defines the field order and encodes custom START commands.

If the board is busy, wait for END or reset it. For missing ports check the data cable and USB serial permissions. For incomplete traces increase the period or reduce background work. Restart the Jupyter kernel after changing Python dependencies. Run ` .venv/bin/python -m unittest discover` from the repository root for offline tests. Hardware timing must be measured on the board.
