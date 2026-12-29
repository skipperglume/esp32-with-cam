import io
import tempfile
import unittest
from unittest.mock import MagicMock, patch
from PIL import Image
from utils.capture import capture, request_frame


class CameraTest(unittest.TestCase):
    def setUp(self):
        buf = io.BytesIO()
        Image.new("RGB", (640, 480), "green").save(buf, "JPEG")
        self.data = buf.getvalue()
        self.link = MagicMock(baudrate=115200)
        self.link.readline.side_effect = [b"boot\n", b"JPEG %d\n" % len(self.data)]
        self.link.read.return_value = self.data

    def test_save(self):
        with tempfile.TemporaryDirectory() as folder, patch("utils.capture.connect") as port, patch("utils.capture.time.sleep"):
            port.return_value.__enter__.return_value = self.link
            path = capture(directory=folder)
            self.assertEqual(path.read_bytes(), self.data)
            self.link.write.assert_called_once_with(b"SNAP\n")

    def test_short(self):
        self.link.read.return_value = self.data[:-1]
        with self.assertRaises(ValueError):
            request_frame(self.link)

    def test_camera_error(self):
        self.link.readline.side_effect = [b"ERR camera init\n"]
        with self.assertRaisesRegex(RuntimeError, "camera init"):
            request_frame(self.link)
