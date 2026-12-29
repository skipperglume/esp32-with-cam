"""Query EyeUSB without taking a photo."""
import argparse
import time
from utils.diagnose import connect


def camera_info(port=None):
    with connect(port) as link:
        time.sleep(2)
        link.reset_input_buffer()
        link.write(b"INFO\n")
        deadline = time.monotonic() + 5
        while time.monotonic() < deadline:
            line = link.readline(256)
            if line.startswith(b"PSRAM "):
                return line.decode().strip()
    raise TimeoutError("EyeUSB did not answer INFO. Check firmware and port.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port")
    print(camera_info(parser.parse_args().port))
