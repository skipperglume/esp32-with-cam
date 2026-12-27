"""Receive a bounded EyeMic recording using the repo's existing pyserial dependency."""
import argparse
import json
import time
import wave
from pathlib import Path

import serial


def receive(port, seconds):
    port.write(f"MIC RECORD {seconds}\n".encode())
    data = bytearray()
    for index in range(seconds * 50):
        header = port.readline().strip()
        if header != f"PCM {index} 640".encode():
            raise IOError(f"Unexpected audio header at block {index}: {header!r}")
        block = port.read(640)
        if len(block) != 640:
            raise IOError("Truncated audio block")
        data.extend(block)
    if port.readline().strip() != f"END {seconds * 50}".encode():
        raise IOError("Missing end marker")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", default="/dev/ttyUSB0")
    parser.add_argument("--baud", type=int, choices=(921600, 460800), default=921600)
    parser.add_argument("--seconds", type=int, choices=range(1, 31), default=5)
    parser.add_argument("--output", type=Path, default=Path("mic.wav"))
    args = parser.parse_args()
    if args.output.exists():
        parser.error("Choose a new --output path to avoid overwriting a recording")
    with serial.Serial(args.port, args.baud, timeout=3, write_timeout=3) as port:
        time.sleep(2)  # Opening the serial port can reset the board.
        port.reset_input_buffer()
        port.write(b"INFO MIC\n")
        reply = port.readline()
        if not reply.startswith(b"{"):
            raise IOError(f"Check firmware and baud rate. Received {reply!r}")
        info = json.loads(reply)
        expected = dict(firmware="EyeMic", status="ESP_OK", rate=16000,
                        channels=1, format="S16LE", baud=args.baud)
        if any(info.get(k) != v for k, v in expected.items()):
            raise IOError(f"Unexpected microphone configuration: {info}")
        print(f"Recording {args.seconds} seconds…", flush=True)
        data = receive(port, args.seconds)
    with args.output.open("xb") as stream, wave.open(stream, "wb") as wav:
        wav.setparams((1, 2, 16000, 0, "NONE", "not compressed"))
        wav.writeframes(data)
    print(args.output)


if __name__ == "__main__":
    main()
