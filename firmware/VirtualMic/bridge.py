"""Forward VirtualMic frames to a temporary PipeWire Pulse source."""
import argparse
from contextlib import contextmanager
import os
import signal
import subprocess
import tempfile
import time
from threading import Event

import serial


@contextmanager
def pipe_source():
    with tempfile.TemporaryDirectory(dir=os.getenv("XDG_RUNTIME_DIR")) as folder:
        path = os.path.join(folder, "audio")
        os.mkfifo(path, 0o600)
        module = subprocess.check_output([
            "pactl", "load-module", "module-pipe-source",
            "source_name=esp32_eye", "source_properties=device.description=ESP32-EYE-Microphone",
            f"file={path}", "format=s16le", "rate=16000", "channels=1",
        ], text=True).strip()
        try:
            fd = os.open(path, os.O_WRONLY | os.O_NONBLOCK)
            try:
                yield fd
            finally:
                os.close(fd)
        finally:
            subprocess.run(["pactl", "unload-module", module], check=True)


def expect(link, command, expected):
    link.write(command + b"\n")
    reply = link.readline(96).strip()
    if reply != expected:
        raise IOError(f"Expected {expected!r}, got {reply!r}. Check VirtualMic firmware and port.")


def frames(link):
    sequence = 0
    ping = time.monotonic()
    while True:
        if time.monotonic() - ping >= 1:
            link.write(b"PING\n")
            ping = time.monotonic()
        header = link.readline(96).strip()
        if header != f"PCM {sequence} 640".encode():
            raise IOError(f"Expected audio frame {sequence}, got {header!r}")
        data = link.read(640)
        if len(data) != 640:
            raise IOError("Truncated audio frame")
        yield data
        sequence = (sequence + 1) & 0xffffffff


def wait_ready(link, stop, timeout=3.0):
    """Probe at 100 ms intervals while ignoring boot messages."""
    original = link.timeout
    deadline = time.monotonic() + timeout
    last = b""
    try:
        link.reset_input_buffer()
        while not stop.is_set():
            now = time.monotonic()
            if now >= deadline:
                raise TimeoutError(
                    f"VirtualMic did not become ready in {timeout:g} s. "
                    f"Last reply {last!r}. Check firmware and USB port."
                )
            link.write(b"MIC STREAM STATUS\n")
            until = min(deadline, now + 0.1)
            while not stop.is_set() and (remaining := until - time.monotonic()) > 0:
                link.timeout = remaining
                reply = link.readline(96).strip()
                if reply == b"VirtualMic 1 IDLE 16000 S16LE MONO":
                    return True
                if reply:
                    last = reply
        return False
    finally:
        link.timeout = original


def stream(port, stop, on_frame, on_stage=lambda name: None):
    """Run until stop is set. Notify the caller of each frame and FIFO write."""
    with serial.Serial(port, 921600, timeout=1, write_timeout=1, exclusive=True) as link:
        on_stage("Serial port opened")
        if not wait_ready(link, stop) or stop.is_set():
            return
        on_stage("ESP32 ready")
        with pipe_source() as fd:
            on_stage("PipeWire registered")
            if stop.is_set():
                return
            # Discard any delayed replies from earlier probes.
            link.reset_input_buffer()
            try:
                expect(link, b"MIC STREAM START", b"STARTED")

                on_stage("Stream acknowledged")
                first = True
                for data in frames(link):
                    if first:
                        on_stage("First audio frame")
                        first = False
                    if stop.is_set():
                        break
                    try:
                        written = os.write(fd, data)
                    except BlockingIOError:
                        # Keep draining serial even when the audio source is idle.
                        written = 0
                    on_frame(data, written == len(data))
            finally:
                link.write(b"MIC STREAM STOP\n")
                link.flush()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", default="/dev/ttyUSB0")
    args = parser.parse_args()
    def report(data, sent):
        if not report.live:
            print("Live: ESP32-EYE-Microphone. Press Ctrl+C to stop.", flush=True)
            report.live = True

    report.live = False
    stream(args.port, Event(), report)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, signal.default_int_handler)
    try:
        main()
    except KeyboardInterrupt:
        pass
