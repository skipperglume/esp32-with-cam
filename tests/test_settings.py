import unittest
from unittest.mock import Mock, call
from utils.esp32eye import ESP32Eye


class SettingsTest(unittest.TestCase):
    def setUp(self):
        self.eye = ESP32Eye()
        self.eye._link = Mock()
        self.eye._query = Mock()

    def test_commands(self):
        self.eye.configure(contrast=-1, saturation=2, white_balance=True,
                           awb_gain=True, wb_mode=0, exposure=300, gain=5,
                           lens_correction=False)
        self.assertEqual(self.eye._query.call_args_list, [
            call("SET CONTRAST -1"), call("SET SATURATION 2"),
            call("SET WHITE_BALANCE 1"), call("SET AWB_GAIN 1"),
            call("SET WB_MODE 0"), call("SET AUTO_EXPOSURE 0"),
            call("SET EXPOSURE 300"), call("SET AUTO_GAIN 0"),
            call("SET GAIN 5"), call("SET LENS_CORRECTION 0"), call("INFO CAMERA")
        ])

    def test_invalid_before_write(self):
        for options in [dict(saturation=3), dict(gain=31), dict(contrast=True),
                        dict(auto_exposure=True, exposure=300), dict(wb_mode=5)]:
            with self.assertRaises(ValueError):
                self.eye.configure(size="VGA", **options)
        self.eye._query.assert_not_called()
