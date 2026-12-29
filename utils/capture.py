"""Request one JPEG from the EyeUSB sketch."""
import argparse
from datetime import datetime
from io import BytesIO
from pathlib import Path
import time

from PIL import Image
from utils.diagnose import connect


def request_frame(link):
    link.reset_input_buffer()
    link.write(b"SNAP\n")
    deadline = time.monotonic() + 5
    while time.monotonic() < deadline:
        line = link.readline(256).strip()
        if line.startswith(b"ERR "):
            raise RuntimeError(line.decode(errors="replace"))
        if line.startswith(b"JPEG "):
            size = int(line[5:])
            if not 0 < size <= 512000:
                raise ValueError("Invalid frame length")
            break
    else:
        raise TimeoutError("No JPEG header. Check firmware and port with python -m utils.monitor.")
    link.timeout = 3 + size * 12 / link.baudrate
    data = link.read(size)
    if len(data) != size or not data.endswith(b"\xff\xd9"):
        raise ValueError("Incomplete JPEG")
    with Image.open(BytesIO(data), formats=["JPEG"]) as photo:
        photo.load()
    return data


def capture(port=None, directory="captures"):
    with connect(port) as link:
        time.sleep(2)  # Some USB bridges reset the board when opened.
        data = request_frame(link)
    return save_frame(data, directory)


def save_frame(data, directory):
    folder = Path(directory)
    folder.mkdir(parents=True, exist_ok=True)
    path = folder / datetime.now().strftime("eye_%Y%m%d_%H%M%S_%f.jpg")
    with path.open("xb") as file:
        file.write(data)
    return path


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port")
    parser.add_argument("--directory", default="captures")
    args = parser.parse_args()
    print(capture(args.port, args.directory))
