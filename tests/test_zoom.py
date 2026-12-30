from io import BytesIO
import unittest

from PIL import Image

from utils.camera_controls import CameraControls
from utils.zoom import zoom_frame


class ZoomTests(unittest.TestCase):
    def test_views(self):
        for size in [(320, 240), (640, 480), (1600, 1200)]:
            source = Image.new("RGB", size, "black")
            source.paste("white", (size[0]//2, size[1]//2, *size))
            data = BytesIO()
            source.save(data, "JPEG")
            for zoom in (1, 2, 2.5, 4):
                for pan in (-100, 0, 100):
                    frame = zoom_frame(data.getvalue(), (zoom, pan, pan))
                    with Image.open(BytesIO(frame)) as image:
                        self.assertEqual(image.size, min(size, (640, 480)))
                        if zoom > 1 and pan:
                            center = image.getpixel((image.width//2, image.height//2))
                            self.assertEqual(center[0] > 128, pan > 0)

    def test_presets(self):
        controls = CameraControls()
        old = {k:v for k,v in controls.values().items() if k not in controls.view_keys}
        controls.apply(dict(controls.defaults, size="UXGA", zoom=2.5, pan_y=100))
        self.assertEqual(controls.view(), (2.5, 0, 100))
        self.assertFalse(set(controls.view_keys).intersection(controls.settings()))
        controls.apply(old)
        self.assertEqual(controls.view(), (1, 0, 0))
