"""List USB serial devices without opening them."""
import os
import sys
import serial
from serial.tools import list_ports


def devices():
    return [p for p in list_ports.comports() if p.vid is not None]


def connect(port=None):
    if not port:
        candidates = [p.device for p in devices() if (p.vid, p.pid) == (0x10c4, 0xea60)]
        if len(candidates) != 1:
            raise RuntimeError("Specify a port explicitly. Run python -m utils.diagnose to list devices.")
        port = candidates[0]
    link = serial.Serial(baudrate=115200, timeout=0.25, write_timeout=2)
    link.dtr = link.rts = False
    link.port = port
    link.open()
    return link


if __name__ == "__main__":
    print("Python", sys.version.split()[0], "pySerial", serial.VERSION)
    ports = devices()
    if not ports:
        print("No USB serial devices found. Check the data cable and USB passthrough.")
    for p in ports:
        print(p.device, p.description, f"{p.vid:04x}:{p.pid:04x}")
        if sys.platform.startswith("linux") and not os.access(p.device, os.R_OK | os.W_OK):
            print("  Access denied. See README.md for serial permissions.")
