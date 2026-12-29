from contextlib import contextmanager
from io import BytesIO
import socket
from threading import Thread
import unittest
from unittest.mock import patch

from PIL import Image

from utils.wifi_camera import WiFiCamera


@contextmanager
def camera_server(jpeg, header=None):
    client, server = socket.socketpair()
    client.settimeout(5)
    commands = []

    def serve():
        with server, server.makefile("rb") as stream:
            for command in stream:
                commands.append(command.strip())
                if command == b"INFO SYSTEM\n":
                    server.sendall(b'{"firmware":"WiFiCamera 1"}\n')
                elif command == b"SNAP\n":
                    server.sendall(header or f"JPEG {len(jpeg)}\n".encode())
                    if jpeg:
                        server.sendall(jpeg[:50])
                        server.sendall(jpeg[50:])
                else:
                    server.sendall(b'{"status":"ESP_OK"}\n')

    worker = Thread(target=serve, daemon=True)
    worker.start()
    try:
        with patch("utils.wifi_camera._connect", return_value=client):
            yield commands
    finally:
        client.close()
        worker.join(timeout=2)


class WiFiTest(unittest.TestCase):
    def test_multiple_frames(self):
        data = BytesIO()
        Image.new("RGB", (320, 240)).save(data, "JPEG")
        with camera_server(data.getvalue()) as commands, WiFiCamera() as camera:
            camera.configure(size="VGA", gain=5)
            self.assertEqual(camera.frame(), data.getvalue())
            self.assertEqual(camera.frame(), data.getvalue())
            self.assertIn(b"SET AUTO_GAIN 0", commands)
            self.assertIn(b"SET GAIN 5", commands)

    def test_invalid_length(self):
        with camera_server(b"", b"JPEG 9999999\n"), WiFiCamera() as camera:
            with self.assertRaises(ValueError):
                camera.frame()
