import unittest
import numpy as np
from utils.microphone import spectrum, spectrogram


class MicrophoneTest(unittest.TestCase):
    def test_frequency_and_level(self):
        for n in (16000, 16001):
            x = 0.5 * np.sin(2 * np.pi * 500 * np.arange(n) / n) + 0.1
            f, db = spectrum(x, n)
            self.assertAlmostEqual(f[db.argmax()], 500)
            self.assertAlmostEqual(db.max(), -6.02, places=2)

    def test_time_order(self):
        t = np.arange(16000) / 16000
        x = np.concatenate([np.sin(2*np.pi*hz*t) for hz in (500, 1000)])
        centers, f, db = spectrogram(x, 16000)
        self.assertAlmostEqual(centers[0], 0.016)
        self.assertEqual(list(f[db[:, [0, -1]].argmax(axis=0)]), [500, 1000])

    def test_silence(self):
        self.assertTrue(np.all(spectrum(np.zeros(512), 16000)[1] == -120))


class DiagnosticTest(unittest.TestCase):
    def test_port_and_channel_commands(self):
        import json
        from unittest.mock import Mock, call
        from utils.microphone import inspect_mic
        for port in (0, 1):
            for channel in ("LEFT", "RIGHT", "BOTH"):
                link = Mock()
                stats = {"raw_nonzero": 3200, "nonzero": 0}
                if channel == "BOTH":
                    stats = {"LEFT": stats, "RIGHT": {"nonzero": 45}}
                link.readline.side_effect = [b'{}', b'{}', b'{}', json.dumps(stats).encode(), b'{}']
                self.assertEqual(inspect_mic(link, port, channel)["stats"], stats)
                self.assertEqual(link.write.call_args_list, [
                    call(f"MIC PORT {port}\n".encode()), call(f"MIC CHANNEL {channel}\n".encode()),
                    call(b"MIC LEVEL\n"), call(b"MIC STATS\n"), call(b"MIC RAW\n")])

    def test_error(self):
        from unittest.mock import Mock
        from utils.microphone import query
        link = Mock()
        link.readline.return_value = b"ERR microphone unavailable\n"
        with self.assertRaisesRegex(IOError, "microphone unavailable"):
            query(link, "MIC RAW")


class RateTest(unittest.TestCase):
    def test_recordings(self):
        import json
        import tempfile
        from pathlib import Path
        from unittest.mock import patch
        from utils.microphone import record, load_wav
        for rate in (8000, 16000, 24000, 32000):
            with tempfile.TemporaryDirectory() as folder, patch("utils.microphone.Path", return_value=Path(folder)), \
                    patch("utils.microphone.serial.Serial") as serial, patch("utils.microphone.time.sleep"):
                link = serial.return_value.__enter__.return_value
                link.baudrate = 921600
                def info(hz):
                    return json.dumps(dict(firmware="EyeMic", rate=hz, baud=921600,
                                           channels=1, format="S16LE")).encode()
                size = rate // 50 * 2
                replies = [info(16000)] + ([info(rate)] if rate != 16000 else [])
                link.readline.side_effect = replies + [
                    f"PCM {i} {size}".encode() for i in range(50)] + [b"END 50"]
                link.read.return_value = bytes(size)
                hz, samples = load_wav(record(1, sample_rate=rate))
                self.assertEqual((hz, len(samples)), (rate, rate))
                if rate != 16000:
                    link.write.assert_any_call(f"MIC RATE {rate}\n".encode())

    def test_baud_limit(self):
        from firmware.EyeMic.record import configure_rate
        from unittest.mock import Mock
        with self.assertRaises(ValueError):
            configure_rate(Mock(baudrate=460800), 32000)


class BitDepthTest(unittest.TestCase):
    def test_signed_packets_and_wav(self):
        import json
        import tempfile
        from pathlib import Path
        from unittest.mock import patch, call
        from utils.microphone import record, read_pcm, load_wav
        for bits in (16, 24, 32):
            with tempfile.TemporaryDirectory() as folder, patch("utils.microphone.Path", return_value=Path(folder)), \
                    patch("utils.microphone.serial.Serial") as serial, patch("utils.microphone.time.sleep"):
                port = serial.return_value.__enter__.return_value
                port.baudrate = 921600
                def info(n):
                    return json.dumps(dict(firmware="EyeMic", rate=16000, baud=921600,
                                           channels=1, format=f"S{n}LE")).encode()
                limit = 1 << (bits - 1)
                values = [-limit, -1, 0, limit-1] * 80
                packet = b"".join(v.to_bytes(bits//8, "little", signed=True) for v in values)
                port.read.return_value = packet
                port.readline.side_effect = ([info(16)] + ([info(bits)] if bits != 16 else [])
                    + [f"PCM {i} {len(packet)}".encode() for i in range(50)] + [b"END 50"])
                path = record(1, bits=bits)
                if bits != 16:
                    port.write.assert_has_calls([call(f"MIC BITS {bits}\n".encode()), call(b"MIC RECORD 1\n")])
                rate, depth, words = read_pcm(path)
                self.assertEqual((rate, depth), (16000, bits))
                np.testing.assert_array_equal(words, values*50)
                np.testing.assert_array_equal(load_wav(path)[1], words.astype(float)/limit)

    def test_reject_excess_bandwidth(self):
        from firmware.EyeMic.record import configure_rate
        from unittest.mock import Mock
        for baud, rate, bits in [(460800, 16000, 24), (921600, 24000, 32), (921600, 32000, 24)]:
            link = Mock(baudrate=baud)
            with self.assertRaises(ValueError):
                configure_rate(link, rate, bits)
            link.write.assert_not_called()
