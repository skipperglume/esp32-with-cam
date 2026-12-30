"""Python client for EyeUSB 2. Use a with block for repeated sampling."""
import json
import time
from contextlib import contextmanager

from utils.capture import request_frame, save_frame
from utils.diagnose import connect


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

    def configure(self, *, size=None, quality=None, brightness=None,
                  contrast=None, saturation=None, white_balance=None,
                  awb_gain=None, wb_mode=None, auto_exposure=None, exposure=None,
                  auto_gain=None, gain=None, lens_correction=None,
                  horizontal_flip=None, vertical_flip=None):
        """Apply settings in order. Manual exposure and gain disable automation."""
        if size is not None and size not in ("VGA", "QVGA", "UXGA"):
            raise ValueError("size must be VGA, QVGA or UXGA")
        if exposure is not None:
            if auto_exposure:
                raise ValueError("Manual exposure conflicts with auto_exposure")
            auto_exposure = False
        if gain is not None:
            if auto_gain:
                raise ValueError("Manual gain conflicts with auto_gain")
            auto_gain = False
        commands = [] if size is None else [f"SET SIZE {size}"]
        for key, value, low, high in (
            ("QUALITY", quality, 10, 40),
            ("BRIGHTNESS", brightness, -2, 2),
            ("CONTRAST", contrast, -2, 2),
            ("SATURATION", saturation, -2, 2),
            ("WHITE_BALANCE", white_balance, 0, 1),
            ("AWB_GAIN", awb_gain, 0, 1),
            ("WB_MODE", wb_mode, 0, 4),
            ("AUTO_EXPOSURE", auto_exposure, 0, 1),
            ("EXPOSURE", exposure, 0, 1200),
            ("AUTO_GAIN", auto_gain, 0, 1),
            ("GAIN", gain, 0, 30),
            ("HORIZONTAL_FLIP", horizontal_flip, 0, 1),
            ("VERTICAL_FLIP", vertical_flip, 0, 1),
            ("LENS_CORRECTION", lens_correction, 0, 1),
        ):
            if value is None:
                continue
            if high == 1 and isinstance(value, bool):
                value = int(value)
            if type(value) is not int or not low <= value <= high:
                raise ValueError(f"{key} requires an integer from {low} to {high}")
            commands.append(f"SET {key} {value}")
        with self._session():
            for command in commands:
                self._query(command)
            return self.camera_info()

    def capture(self, directory="captures"):
        with self._session() as link:
            link.timeout = 0.25
            return save_frame(request_frame(link), directory)
