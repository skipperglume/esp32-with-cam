"""Receive a bounded EyeMic recording using the repo's existing pyserial dependency."""
import argparse
import json
import time
import wave
from pathlib import Path

import serial


def query(port, command):
    port.write((command + "\n").encode("ascii"))
    reply = port.readline().strip()
    if not reply.startswith(b"{"):
        raise IOError(f"{command}: {reply!r}. Check EyeMic firmware and baud rate.")
    result = json.loads(reply)
    if result.get("status", "ESP_OK") != "ESP_OK":
        raise IOError(f"{command}: {result}")
    return result


RATES = (8000, 16000, 24000, 32000)


def configure_rate(port, sample_rate):
    if sample_rate not in RATES or (sample_rate > 16000 and port.baudrate < 921600):
        raise ValueError("Choose 8 or 16 kHz at 460800 baud, or up to 32 kHz at 921600")
    info = query(port, "INFO MIC")
    if info.get("firmware") != "EyeMic":
        raise IOError("Expected EyeMic firmware")
    if info.get("rate") != sample_rate:
        info = query(port, f"MIC RATE {sample_rate}")
    expected = dict(rate=sample_rate, format="S16LE", channels=1, baud=port.baudrate)
    if any(info.get(k) != v for k, v in expected.items()):
        raise IOError(f"Unexpected microphone configuration: {info}")
    return info


def receive(port, seconds, sample_rate=16000):
    block_bytes = 2 * (sample_rate // 50)
    port.write(f"MIC RECORD {seconds}\n".encode())
    data = bytearray()
    for index in range(seconds * 50):
        header = port.readline().strip()
        if header != f"PCM {index} {block_bytes}".encode():
            raise IOError(f"Unexpected audio header at block {index}: {header!r}")
        block = port.read(block_bytes)
        if len(block) != block_bytes:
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
    parser.add_argument("--i2s-port", type=int, choices=(0, 1))
    parser.add_argument("--channel", choices=("LEFT", "RIGHT"))
    parser.add_argument("--sample-rate", type=int, choices=RATES, default=16000)
    args = parser.parse_args()
    if args.output.exists():
        parser.error("Choose a new --output path to avoid overwriting a recording")
    with serial.Serial(args.port, args.baud, timeout=3, write_timeout=3) as port:
        time.sleep(2)  # Opening the serial port can reset the board.
        port.reset_input_buffer()
        configure_rate(port, args.sample_rate)
        if args.i2s_port is not None:
            query(port, f"MIC PORT {args.i2s_port}")
        if args.channel:
            query(port, f"MIC CHANNEL {args.channel}")
        print(f"Recording {args.seconds} seconds…", flush=True)
        data = receive(port, args.seconds, args.sample_rate)
    with args.output.open("xb") as stream, wave.open(stream, "wb") as wav:
        wav.setparams((1, 2, args.sample_rate, 0, "NONE", "not compressed"))
        wav.writeframes(data)
    print(args.output)


if __name__ == "__main__":
    main()
