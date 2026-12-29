import io
import unittest
from unittest.mock import patch

from PIL import Image

from utils.serial_camera import SerialCamera


class CameraTest(unittest.TestCase):
    @patch("utils.serial_camera.serial.Serial")
    def test_preview(self, serial):
        link = serial.return_value
        buf = io.BytesIO()
        Image.new("RGB", (320, 240)).save(buf, "JPEG")
        data = buf.getvalue()
        link.readline.side_effect = [
            b"boot\n", b'{"firmware":"SerialCamera 1"}\n',
            b'{"size":"QVGA"}\n', b'{"size":"QVGA"}\n',
            f"JPEG {len(data)}\n".encode(),
        ]
        link.read.return_value = data
        with SerialCamera("test") as camera:
            self.assertEqual(camera.configure(size="QVGA")["size"], "QVGA")
            self.assertEqual(camera.frame(), data)
        link.write.assert_called_with(b"SNAP\n")
        link.close.assert_called_once()

    @patch("utils.serial_camera.serial.Serial")
    def test_wrong_firmware(self, serial):
        link = serial.return_value
        link.readline.return_value = b'{"firmware":"EyeUSB 2.1"}\n'
        with self.assertRaises(RuntimeError):
            with SerialCamera("test"):
                self.fail()
        link.close.assert_called_once()

    def test_controls(self):
        from tempfile import TemporaryDirectory
        from utils.camera_controls import CameraControls
        with TemporaryDirectory() as folder:
            controls = CameraControls(folder)
            fields = controls.fields
            self.assertTrue(fields["gain"].disabled)
            self.assertNotIn("exposure", controls.settings())
            fields["auto_gain"].value = False
            self.assertFalse(fields["gain"].disabled)
            fields["gain"].value = 12
            fields["vertical_flip"].value = True
            controls.name.value = "Indoor"
            controls.save(None)
            controls.reset(None)
            self.assertEqual(controls.values(), controls.defaults)
            controls.load(None)
            self.assertEqual(controls.settings()["gain"], 12)
            self.assertTrue(controls.settings()["vertical_flip"])
            with self.assertRaises(ValueError):
                controls.apply(dict(controls.defaults, gain=99))
            self.assertEqual(controls.settings()["gain"], 12)
