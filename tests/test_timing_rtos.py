import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch, Mock

import utils.timing_rtos as t


class TimingTests(unittest.TestCase):
    def test_presets(self):
        presets = list(t.PRESETS.glob('[0-9]*.json'))
        self.assertGreaterEqual(len(presets), 17)
        for file in presets:
            self.assertEqual(len(t.encode(json.loads(file.read_text())).split()), 22)
        for change in (dict(policy='latest'), dict(frequency_hz=50), dict(period_ms=0)):
            with self.assertRaises(ValueError):
                t.encode({**t.DEFAULTS, **change})

    @patch('serial.Serial')
    def test_run(self, serial):
        link = serial.return_value.__enter__.return_value
        link.readline.side_effect = [b'TimingRTOS 1 IDLE\n', b'BEGIN\n']
        link.in_waiting = 256
        link.read.side_effect = [b'P,1,10010,10000,10,1,2.5\nC,1,12',
                                 b'010,1900,100,0,2.5\nP,2,20000,20000,0,1,4\n',
                                 ('END,' + ','.join(['21000','2','1']+['0']*13)+'\n').encode()]
        run = t.Run('mock', t.DEFAULTS)
        run.cancel.wait = Mock(return_value=False)
        run._read()
        self.assertEqual(run.state, 'Complete')
        self.assertEqual(run.rows[1]['finish_us'], 12010)
        self.assertTrue(t.summary(run.rows))
        self.assertTrue(t.chart(run.rows, run.settings).startswith(b'\x89PNG'))
        with tempfile.TemporaryDirectory() as temp:
            folder = run.export(Path(temp))
            self.assertEqual(len(list(folder.glob('*.csv'))), 3)
            self.assertEqual(json.loads((folder/'settings.json').read_text()), t.DEFAULTS)
