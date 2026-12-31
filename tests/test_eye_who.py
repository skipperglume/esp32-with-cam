import io
import json
import tempfile
import unittest
from unittest.mock import Mock, patch

from PIL import Image
from utils.eye_who import capture, request, save


class TestEyeWHO(unittest.TestCase):
    def setUp(self):
        buffer = io.BytesIO()
        Image.new("RGB", (320, 240)).save(buffer, "JPEG")
        self.data = buffer.getvalue()
        self.link = Mock()
        self.link.read.return_value = self.data
        self.result = dict(frame=1, width=320, height=240, count=0, faces=[],
                           jpeg_bytes=len(self.data), inference_us=1000)
        self.header = json.dumps(self.result).encode() + b"\r\n"
        self.link.readline.return_value = self.header

    @patch("utils.eye_who.serial.Serial")
    def test_empty(self, serial):
        serial.return_value.__enter__.return_value = self.link
        self.link.readline.side_effect = [b"boot\n", b'{"firmware":"EyeWHO 1"}\n', self.header]
        self.assertEqual(capture(), (self.result, self.data))
        self.link.write.assert_called_with(b"DETECT JPEG\n")

    def test_pair(self):
        self.result.update(count=1, faces=[dict(score=.91, box=[10,20,90,120], landmarks=[[50,60]])])
        self.link.readline.return_value = json.dumps(self.result).encode() + b"\n"
        with tempfile.TemporaryDirectory() as folder:
            path = save(*request(self.link), folder)
            self.assertEqual(path.read_bytes(), self.data)
            self.assertEqual(json.loads(path.with_suffix(".json").read_text()), self.result)
            with Image.open(path.with_suffix(".annotated.png")) as image:
                self.assertEqual(image.getpixel((50,60)), (255,255,0))

    def test_truncated(self):
        self.link.read.return_value = self.data[:-2]
        with self.assertRaises(ValueError):
            request(self.link)

    def test_board_error(self):
        self.link.readline.return_value = b"ERR capture failed\n"
        with self.assertRaises(RuntimeError):
            request(self.link)

    def test_select_vga(self):
        from utils.eye_who import set_size
        self.link.readline.return_value = b'{"size":"VGA"}\n'
        set_size(self.link, "VGA")
        self.link.write.assert_called_once_with(b"SET SIZE VGA\n")
        with self.assertRaises(RuntimeError):
            set_size(self.link, "QVGA")
        with self.assertRaises(ValueError):
            set_size(self.link, "UXGA")
