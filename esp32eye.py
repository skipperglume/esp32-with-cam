"""Python client for EyeUSB 2. Use a with block for repeated sampling."""
import json
import time
from contextlib import contextmanager

from capture import request_frame, save_frame
from diagnose import connect


class ESP32Eye:
    def __init__(self, port=None):
        self.port = port
        self._link = None

    def __enter__(self):
        if self._link is not None:
            raise RuntimeError("Session already open")
        self._link = connect(self.port)
        time.sleep(2)  # CP2102N can reset the board when the port opens.
        return self

    def __exit__(self, *exc):
        self._link.close()
        self._link = None

    @contextmanager
    def _session(self):
        if self._link is None:
            with self:
                yield self._link
        else:
            yield self._link

    def _query(self, command):
        with self._session() as link:
            link.timeout = 0.5
            link.reset_input_buffer()
            link.write((command + "\n").encode())
            deadline = time.monotonic() + 4
            while time.monotonic() < deadline:
                line = link.readline(1024).strip()
                if line.startswith(b"ERR "):
                    raise RuntimeError(line.decode(errors="replace"))
                if line.startswith(b"{"):
                    return json.loads(line)
            raise TimeoutError(f"No reply to {command}. Check EyeUSB 2 firmware and port.")

    def system_info(self):
        return self._query("INFO SYSTEM")

    def memory_info(self):
        return self._query("INFO MEMORY")

    def camera_info(self):
        return self._query("INFO CAMERA")

    def configure(self, *, size=None, quality=None, brightness=None):
        if size is not None and size not in ("VGA", "QVGA"):
            raise ValueError("size must be VGA or QVGA")
        for value, low, high in ((quality, 10, 40), (brightness, -2, 2)):
            if value is not None and (type(value) is not int or not low <= value <= high):
                raise ValueError(f"Expected an integer from {low} to {high}")
        with self._session():
            for key, value in (("SIZE", size), ("QUALITY", quality), ("BRIGHTNESS", brightness)):
                if value is not None:
                    self._query(f"SET {key} {value}")
            return self.camera_info()

    def capture(self, directory="captures"):
        with self._session() as link:
            link.timeout = 0.25
            return save_frame(request_frame(link), directory)
