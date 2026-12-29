"""TimingRTOS host protocol. Importing this module never opens a serial port."""
import csv
from datetime import datetime
import json
from pathlib import Path
import re
from threading import Event, Thread
import time

import serial

ROOT = Path(__file__).resolve().parents[1]
PRESETS = ROOT / "presets/timing"
# Insertion order matches Config::parse in experiment.h.
FIELDS = {
    "clock": ["delay", "periodic", "software", "esp_timer", "hardware"],
    "period_ms": (1, 1000), "deadline_ms": (1, 5000), "frequency_hz": (0.1, 100),
    "amplitude": (1, 1000), "noise": (0, 100),
    "algorithm": ["identity", "average", "rms", "variance", "taylor", "pi", "fir"],
    "window": (1, 64), "iterations": (0, 100000), "service_ms": (0, 1000),
    "capacity": (1, 500), "policy": ["block", "drop_newest", "drop_oldest", "latest"],
    "load_pct": (0, 95), "producer_priority": (1, 5), "consumer_priority": (1, 5),
    "load_priority": (1, 5), "producer_core": ["0", "1", "auto"],
    "consumer_core": ["0", "1", "auto"], "load_core": ["0", "1", "auto"],
    "duration_s": (1, 120), "producer_work_ms": (0, 50)
}
DEFAULTS = dict(zip(FIELDS, ("periodic", 10, 8, 2.0, 100, 0, "average", 8, 0, 0, 50,
                             "drop_newest", 0, 3, 2, 1, "1", "1", "1", 10, 2)))
STATS = ("elapsed_us generated processed dropped skipped misses trace_lost jitter_sum_us "
         "max_jitter_us depth high_water load_blocks free_heap producer_stack "
         "consumer_stack load_stack").split()
COLUMNS = {
    "P": "seq start_us scheduled_us jitter_us depth signal".split(),
    "C": "seq finish_us wait_us work_us late output".split(),
    "STAT": STATS, "END": STATS,
}


def encode(settings):
    if settings.keys() != FIELDS.keys():
        raise ValueError("Expected one value for each TimingRTOS setting")
    values = []
    for key, spec in FIELDS.items():
        v = settings[key]
        if isinstance(spec, list):
            values.append(spec.index(v))
        else:
            if type(v) not in (int, float) or not spec[0] <= v <= spec[1]:
                raise ValueError(f"{key} outside {spec}")
            raw = v * 10 if key == "frequency_hz" else v
            if int(raw) != raw:
                raise ValueError(f"Invalid increment for {key}")
            values.append(int(raw))
    if values[1] * values[3] >= 5000:
        raise ValueError("Use a signal frequency below half the scheduled sample rate")
    if settings["policy"] == "latest" and settings["capacity"] != 1:
        raise ValueError("Latest requires a queue of one")
    return ("START " + " ".join(map(str, values)) + "\n").encode()


def save_preset(name, config):
    encode(config)
    if not re.fullmatch(r"[A-Za-z][A-Za-z0-9_-]{0,47}", name):
        raise ValueError("Start with a letter. Use letters, digits, - or _")
    PRESETS.mkdir(parents=True, exist_ok=True)
    with (PRESETS / (name + ".json")).open("x") as f:
        json.dump(config, f, indent=2)
        f.write("\n")


def parse(line):
    kind, *raw = line.split(",")
    if kind not in COLUMNS or len(raw) != len(COLUMNS[kind]):
        raise ValueError(f"Unexpected serial response {line[:100]}")
    return {"kind": kind, **{k: (float(v) if k in ("signal", "output") else int(v))
                             for k, v in zip(COLUMNS[kind], raw)}}


class Run:
    """One reader drains serial independently of notebook plotting."""
    def __init__(self, port, settings):
        self.command = encode(settings)
        self.port, self.settings = port, settings.copy()
        self.rows = []
        self.cancel = Event()
        self.state = "Connecting"
        self.thread = Thread(target=self._read, daemon=True)

    def start(self):
        self.thread.start()
        return self

    def stop(self):
        self.cancel.set()

    def _read(self):
        try:
            with serial.Serial(self.port, 921600, timeout=.5, write_timeout=2) as link:
                if self.cancel.wait(2):
                    self.state = "Cancelled"
                    return
                link.reset_input_buffer()
                link.write(b"INFO\n")
                if link.readline().strip() != b"TimingRTOS 1 IDLE":
                    raise RuntimeError("Expected idle TimingRTOS. Check firmware, port and other readers.")
                link.write(self.command)
                if link.readline().strip() != b"BEGIN":
                    raise RuntimeError("Board did not acknowledge START")
                self.state = "Running"
                end = time.monotonic() + self.settings["duration_s"] + 8
                sent = False
                pending = b""
                while time.monotonic() < end:
                    if self.cancel.is_set() and not sent:
                        link.write(b"STOP\n")
                        sent = True
                        self.state = "Stopping"
                    chunk = link.read(min(link.in_waiting or 1, 8192))
                    lines = (pending + chunk).split(b"\n")
                    pending = lines.pop()
                    if len(pending) > 1024:
                        raise ValueError("Unframed serial data")
                    for line in lines:
                        row = parse(line.decode().strip())
                        self.rows.append(row)
                        if row["kind"] == "END":
                            self.state = "Stopped" if sent else "Complete"
                            return
                raise TimeoutError("Missing END. Reset the ESP32 and retry.")
        except Exception as exc:
            self.state = f"Error — {exc}"

    def export(self, base=ROOT / "timing_results"):
        folder = base / datetime.now().strftime("%Y%m%d_%H%M%S_%f")
        folder.mkdir(parents=True)
        (folder / "settings.json").write_text(json.dumps(self.settings, indent=2))
        rows = self.rows.copy()
        for filename, kind in (("producer", "P"), ("consumer", "C"), ("statistics", "STAT")):
            with (folder / (filename + ".csv")).open("w", newline="") as f:
                out = csv.DictWriter(f, fieldnames=["kind"] + COLUMNS[kind])
                out.writeheader()
                out.writerows(r for r in rows if r["kind"] == kind or
                              (kind == "STAT" and r["kind"] == "END"))
        return folder


def summary(rows):
    import numpy as np
    stats = next((r for r in reversed(rows) if r["kind"] in ("STAT", "END")), {})
    p = [r for r in rows if r["kind"] == "P"]
    if len(p) < 2:
        return "Waiting for two samples…"
    j = np.array([r["jitter_us"] for r in p[1:]])
    span = p[-1]["start_us"] - p[0]["start_us"]
    rate = (p[-1]["seq"] - p[0]["seq"]) * 1e6 / max(1, span)
    error = p[-1]["start_us"] - p[-1]["scheduled_us"]
    lines = [f"{rate:.2f} Hz   ·   Last schedule error {error:+,} µs",
             f"Interval jitter (µs)   mean |J| {abs(j).mean():.1f}   SD {j.std():.1f}"
             f"   |J| p95 {np.percentile(abs(j),95):.0f}   p99 {np.percentile(abs(j),99):.0f}"]
    if stats:
        s = stats
        lines += [f"Generated {s['generated']}   processed {s['processed']}   dropped {s['dropped']}"
                  f"   skipped {s['skipped']}   late {s['misses']}",
                  f"Max |J| {s['max_jitter_us']} µs   queued {s['depth']}   peak observed {s['high_water']}"
                  f"   free heap {s['free_heap']} B   load blocks {s['load_blocks']}"]
        if s["kind"] == "END":
            lines.append("Stack minimum free (B)   " + "   ".join(
                f"{key} {s[key+'_stack']}" for key in ("producer","consumer","load")))
        if s["trace_lost"]:
            lines.append(f"Warning — {s['trace_lost']} trace rows lost. Plots and percentiles are partial.")
    return "\n".join(lines)


def chart(rows, cfg):
    from matplotlib.figure import Figure
    from io import BytesIO
    fig = Figure(figsize=(10, 5.2), layout="constrained")
    signal, jitter, queue, latency = fig.subplots(2, 2).flat
    p = [r for r in rows if r["kind"] == "P"]
    c = [r for r in rows if r["kind"] == "C"]
    t = [r["start_us"]/1e6 for r in p]
    signal.plot(t, [r["signal"] for r in p], color="#16867a", label="Input", lw=1)
    if c:
        signal.plot([r["finish_us"]/1e6 for r in c], [r["output"] for r in c],
                    color="#d45c20", label="Output at finish", lw=1)
    signal.legend(fontsize=8, loc="upper right")
    signal.set(title="Signal", xlabel="Seconds")
    jitter.plot(t, [r["jitter_us"] for r in p], color="#7653b8")
    jitter.set(title="Interval jitter (µs)", xlabel="Seconds")
    queue.step(t, [100*r["depth"]/cfg["capacity"] for r in p], color="#16867a")
    queue.set(title="Queue occupancy (%)", ylim=(-3,103), xlabel="Seconds")
    if c:
        latency.hist([r["wait_us"]/1000 for r in c[-600:]], bins=24, color="#345a91")
    latency.set(title="Start-to-consumer latency", xlabel="Milliseconds", ylabel="Samples")
    for ax in (signal, jitter, queue):
        ax.set_xlim(0, cfg["duration_s"])
    for ax in (signal,jitter,queue,latency):
        ax.grid(alpha=.18)
    buf = BytesIO()
    fig.savefig(buf, format="png", dpi=96)
    return buf.getvalue()
