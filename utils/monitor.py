"""Listen for startup messages without sending commands."""
import argparse
import time
from utils.diagnose import connect

if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port")
    parser.add_argument("--seconds", type=float, default=15)
    args = parser.parse_args()
    with connect(args.port) as link:
        print("Listening at 115200 baud. Press RST for boot messages.")
        end = time.monotonic() + args.seconds
        while time.monotonic() < end:
            print(link.readline(512).decode(errors="replace"), end="", flush=True)
