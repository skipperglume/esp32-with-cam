"""SerialCamera preview using the EyeUSB command set."""
import json
import time

import serial

from utils.capture import request_frame
from utils.esp32eye import ESP32Eye


class SerialCamera(ESP32Eye):
    def __enter__(self):
        if self._link is not None:
            raise RuntimeError("Session already open")
        link = serial.Serial(self.port or "/dev/ttyUSB0", 921600, timeout=.2,
                             write_timeout=1, exclusive=True)
        try:
            link.reset_input_buffer()
            deadline = time.monotonic() + 4
            while time.monotonic() < deadline:
                link.write(b"INFO SYSTEM\n")
                line = link.readline(1024).strip()
                if line.startswith(b"ERR camera"):
                    raise RuntimeError(line.decode(errors="replace"))
                if line.startswith(b'{"firmware"'):
                    if json.loads(line)["firmware"] != "SerialCamera 1":
                        raise RuntimeError("Flash SerialCamera before starting preview")
                    self._link = link
                    return self
            raise TimeoutError("No SerialCamera reply. Check the port and firmware.")
        except BaseException:
            link.close()
            raise

    def frame(self):
        """Return one validated JPEG without writing to disk."""
        with self._session() as link:
            link.timeout = .25
            return request_frame(link)
