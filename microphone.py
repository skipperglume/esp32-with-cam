"""EyeMic WAV input and Hann-windowed amplitude spectra."""
from datetime import datetime
from pathlib import Path
import time
import serial
from firmware.EyeMic.record import query, receive, configure_rate
from contextlib import contextmanager
import wave

import numpy as np


@contextmanager
def mic_session(port="/dev/ttyUSB0", baud=921600, sample_rate=16000, bits=16):
    """Keep the serial connection open across I2S changes and reads."""
    with serial.Serial(port, baud, timeout=3, write_timeout=3) as link:
        time.sleep(2)
        link.reset_input_buffer()
        configure_rate(link, sample_rate, bits)
        yield link


def inspect_mic(link, i2s_port, channel):
    query(link, f"MIC PORT {i2s_port}")
    info = query(link, f"MIC CHANNEL {channel}")
    return {"info": info, "level": query(link, "MIC LEVEL"),
            "stats": query(link, "MIC STATS"), "raw": query(link, "MIC RAW")}


def record(seconds=5, port="/dev/ttyUSB0", baud=921600, i2s_port=None, channel=None, sample_rate=16000, bits=16):
    if type(seconds) is not int or not 1 <= seconds <= 30:
        raise ValueError("Choose 1–30 seconds")
    if channel not in (None, "LEFT", "RIGHT"):
        raise ValueError("Select LEFT or RIGHT for mono recording")
    with mic_session(port, baud, sample_rate, bits) as link:
        if i2s_port is not None:
            query(link, f"MIC PORT {i2s_port}")
        if channel:
            query(link, f"MIC CHANNEL {channel}")
        data = receive(link, seconds, sample_rate, bits)
    folder = Path("recordings")
    folder.mkdir(exist_ok=True)
    path = folder / datetime.now().strftime("mic_%Y%m%d_%H%M%S_%f.wav")
    with path.open("xb") as stream, wave.open(stream, "wb") as wav:
        wav.setparams((1, bits // 8, sample_rate, 0, "NONE", "not compressed"))
        wav.writeframes(data)
    return path


def read_pcm(path):
    """Return sample rate, stored bit depth and signed integer samples."""
    with wave.open(str(path), "rb") as wav:
        width = wav.getsampwidth()
        if wav.getnchannels() != 1 or width not in (2, 3, 4):
            raise ValueError("Choose mono 16-, 24- or 32-bit integer PCM.")
        rate, count = wav.getframerate(), wav.getnframes()
        data = wav.readframes(count)
    if len(data) != count * width or count < 4:
        raise ValueError("Empty, too short or truncated WAV file.")
    if width == 3:
        lo, mid, hi = np.frombuffer(data, np.uint8).reshape(-1, 3).astype(np.int32).T
        words = lo | (mid << 8) | (hi << 16)
        samples = (words ^ 0x800000) - 0x800000
    else:
        samples = np.frombuffer(data, dtype=f"<i{width}")
    return rate, 8 * width, samples


def load_wav(path):
    rate, bits, samples = read_pcm(path)
    return rate, samples.astype(np.float64) / (1 << (bits - 1))


def spectrum(samples, rate):
    """Single-sided peak amplitude in dBFS, per row for stacked frames."""
    n = samples.shape[-1]
    window = np.hanning(n)
    centered = samples - samples.mean(axis=-1, keepdims=True)
    amplitude = np.abs(np.fft.rfft(centered * window)) / window.sum()
    # DC and the even-length Nyquist bin have no negative-frequency partner.
    amplitude[..., 1:(n + 1) // 2] *= 2
    return np.fft.rfftfreq(n, 1 / rate), 20 * np.log10(np.maximum(amplitude, 1e-6))


def spectrogram(samples, rate, size=512, hop=128):
    if len(samples) < size:
        samples = np.pad(samples, (0, size - len(samples)))
    frames = np.lib.stride_tricks.sliding_window_view(samples, size)[::hop]
    frequencies, levels = spectrum(frames, rate)
    centers = (np.arange(len(frames)) * hop + size / 2) / rate
    return centers, frequencies, levels.T
