"""Receive a matched face detection and JPEG from EyeWHO over USB."""
import argparse
from datetime import datetime
from pathlib import Path
from contextlib import contextmanager
from io import BytesIO
import json
import time

from PIL import Image, ImageDraw
import serial

from utils.capture import save_frame


def set_size(link, size):
    if size not in ("QVGA", "VGA"):
        raise ValueError("Choose QVGA or VGA")
    link.timeout = 3
    link.write(f"SET SIZE {size}\n".encode())
    line = link.readline(2048)
    if not line.startswith(b"{") or json.loads(line).get("size") != size:
        raise RuntimeError(f"Could not select {size}. Upload the updated EyeWHO firmware.")


def request(link):
    link.timeout = 15
    link.write(b"DETECT JPEG\n")
    header = link.readline(4096)
    if not header.endswith(b"\n"):
        raise TimeoutError("Incomplete EyeWHO reply")
    if header.startswith(b"ERR "):
        raise RuntimeError(header.decode(errors="replace").strip())
    result = json.loads(header)
    size = result["jpeg_bytes"]
    if not 0 < size <= 512000 or result["count"] != len(result["faces"]):
        raise ValueError("Invalid detection metadata")
    data = link.read(size)
    if len(data) != size or not data.endswith(b"\xff\xd9"):
        raise ValueError("Incomplete JPEG")
    with Image.open(BytesIO(data), formats=["JPEG"]) as image:
        if image.size != (result["width"], result["height"]):
            raise ValueError("JPEG and detection dimensions differ")
        image.load()
    return result, data


@contextmanager
def session(port="/dev/ttyUSB0"):
    with serial.Serial(port, 921600, timeout=.4, write_timeout=2, exclusive=True) as link:
        deadline = time.monotonic() + 6
        while time.monotonic() < deadline:
            link.write(b"INFO SYSTEM\n")
            while time.monotonic() < deadline:
                line = link.readline(1024)
                if not line:
                    break
                if line.startswith(b"ERR "):
                    raise RuntimeError(line.decode(errors="replace").strip())
                if line.startswith(b'{"firmware"'):
                    if json.loads(line)["firmware"] != "EyeWHO 1":
                        raise RuntimeError("Flash EyeWHO first")
                    yield link
                    return
        raise TimeoutError("No EyeWHO response. Close the serial monitor and check the port.")


def capture(port="/dev/ttyUSB0"):
    with session(port) as link:
        return request(link)


def annotate(result, data):
    with Image.open(BytesIO(data)) as original:
        image = original.convert("RGB")
    draw = ImageDraw.Draw(image)
    for face in result["faces"]:
        x, y, right, bottom = face["box"]
        draw.rectangle((x, y, right, bottom), outline="lime", width=2)
        draw.text((x, max(0, y-14)), f"{face['score']:.0%}", fill="white",
                  stroke_width=1, stroke_fill="black")
        for px, py in face["landmarks"]:
            draw.ellipse((px-2, py-2, px+2, py+2), fill="yellow")
    return image


def save_detection(result, data, directory="captures/eyewho/faces"):
    """Save one matching PNG/JSON pair per positive frame."""
    if not result["faces"]:
        return None
    folder = Path(directory)
    folder.mkdir(parents=True, exist_ok=True)
    name = datetime.now().strftime("face_%Y%m%d_%H%M%S_%f")
    path = folder / f"{name}_{result['frame']}.png"
    image = annotate(result, data)
    with path.open("xb") as stream:
        try:
            image.save(stream, format="PNG")
            with path.with_suffix(".json").open("x", encoding="utf-8") as metadata:
                json.dump(result, metadata, indent=2)
        except Exception:
            path.unlink(missing_ok=True)
            raise
    return path


def save(result, data, directory="captures/eyewho"):
    path = save_frame(data, directory)
    path.with_suffix(".json").write_text(json.dumps(result, indent=2))
    annotate(result, data).save(path.with_suffix(".annotated.png"))
    return path


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", default="/dev/ttyUSB0")
    result, data = capture(parser.parse_args().port)
    print(json.dumps(result, indent=2))
    print(save(result, data))
