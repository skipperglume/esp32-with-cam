"""Nonblocking VirtualMic session for Jupyter."""
from collections import deque
from threading import Event, Lock, Thread
import math
from time import monotonic

import numpy as np

from firmware.VirtualMic.bridge import stream


class VirtualMic:
    def __init__(self):
        self._lock = Lock()
        self._audio = deque(maxlen=250)  # Five seconds of 20 ms frames
        self._stop = Event()
        self._worker = None
        self.status = "Idle"
        self._reset()

    def _reset(self):
        with self._lock:
            self._audio.clear()
        self.startup = ()
        self.frames = self.dropped = 0
        self.peak_db = -96.0

    @property
    def running(self):
        return self._worker is not None and self._worker.is_alive()

    def start(self, port):
        if self.running:
            raise RuntimeError("Stop the current stream first")
        self._reset()
        self._stop.clear()
        self._started = self._last_stage = monotonic()
        self.status = "Opening serial port"
        self._worker = Thread(target=self._run, args=(port,), daemon=True)
        self._worker.start()

    def _stage(self, name):
        now = monotonic()
        self.startup += ((name, (now - self._last_stage) * 1000, (now - self._started) * 1000),)
        self._last_stage = now
        self.status = name

    def _run(self, port):
        try:
            stream(port, self._stop, self._frame, self._stage)
            self.status = "Stopped"
        except Exception as error:
            self.status = f"Error: {error}"
        finally:
            self.peak_db = -96.0

    def _frame(self, data, sent):
        with self._lock:
            self._audio.append(data)
        self.frames += 1
        self.dropped += int(not sent)
        peak = np.abs(np.frombuffer(data, dtype="<i2").astype(np.int32)).max()
        self.peak_db = max(-96, 20 * math.log10(max(1, peak) / 32768), self.peak_db - 1)
        if not self._stop.is_set():
            self.status = "Live · ESP32-EYE-Microphone"

    def samples(self):
        """Snapshot the latest input as normalized mono samples."""
        with self._lock:
            blocks = tuple(self._audio)
        return np.frombuffer(b"".join(blocks), dtype="<i2") / 32768.0

    def stop(self):
        if self.running:
            self.status = "Stopping"
            self._stop.set()
            self._worker.join(timeout=4)


class SpectrumView:
    """Reuse the figure between updates. Render outside the serial reader."""
    def __init__(self):
        from matplotlib.figure import Figure
        from matplotlib.backends.backend_agg import FigureCanvasAgg

        self.fig = Figure(figsize=(10, 5), dpi=95, facecolor="#fafafa")
        self.canvas = FigureCanvasAgg(self.fig)
        self.fig.subplots_adjust(left=.095, right=.88, bottom=.12, top=.92, hspace=.35)
        fft, waterfall = self.fig.subplots(2, 1, sharex=True)
        self.line, = fft.plot([], [], color="#087e86", lw=1)
        fft.set(xlim=(0, 8000), ylim=(-110, 0), ylabel="Amplitude (dBFS)")
        fft.set_title("FFT · latest 80 ms", loc="left")
        fft.tick_params(labelbottom=False)
        fft.grid(alpha=.2)
        self.image = waterfall.imshow(np.full((250, 641), -120.), origin="lower",
            extent=(-6.25, 8006.25, -5, 0), aspect="auto", interpolation="nearest",
            cmap="magma", vmin=-100, vmax=0)
        waterfall.set(xlim=(0, 8000), xlabel="Frequency (Hz)", ylabel="Time (s)")
        waterfall.set_title("Waterfall · newest at top", loc="left")
        self.fig.colorbar(self.image, cax=self.fig.add_axes([.90, .12, .016, .34]),
                          label="dBFS")

    def render(self, samples, frequency_range=(0, 8000)):
        from io import BytesIO
        from utils.microphone import spectrogram

        # Label each slice by its end time. Each frame adds one row.
        recent = samples[-80000:]
        history = np.zeros(80000 + 960)
        if recent.size:
            history[-recent.size:] = recent
        _, freq, levels = spectrogram(history, 16000, size=1280, hop=320)
        self.line.axes.set_xlim(*frequency_range)  # Shared with the waterfall
        self.line.set_data(freq, levels[:, -1])
        self.image.set_data(levels.T)
        output = BytesIO()
        self.canvas.print_png(output)
        return output.getvalue()
