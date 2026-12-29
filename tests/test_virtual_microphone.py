import unittest
from unittest.mock import Mock, patch

from firmware.VirtualMic.bridge import frames


class VirtualMicTest(unittest.TestCase):
    def test_binary_frames_and_keepalive(self):
        link = Mock()
        link.readline.side_effect = [b"PCM 0 640\n", b"PCM 1 640\n", b"PCM 3 640\n"]
        link.read.return_value = b"\n\x00" * 320
        with patch("firmware.VirtualMic.bridge.time.monotonic", side_effect=[0, 0, 1, 1, 1]):
            stream = frames(link)
            self.assertEqual(next(stream), link.read.return_value)
            self.assertEqual(next(stream), link.read.return_value)
            link.write.assert_called_once_with(b"PING\n")
            with self.assertRaisesRegex(IOError, "frame 2"):
                next(stream)

    def test_short_frame(self):
        link = Mock()
        link.readline.return_value = b"PCM 0 640\n"
        link.read.return_value = bytes(639)
        with self.assertRaisesRegex(IOError, "Truncated"):
            next(frames(link))

    def test_notebook_session(self):
        from threading import Event
        from utils.virtual_microphone import VirtualMic
        ready = Event()

        def simulated(port, stop, callback, stage):
            callback(b"\x00\x80" * 320, False)
            ready.set()
            stop.wait(3)

        with patch("utils.virtual_microphone.stream", simulated):
            mic = VirtualMic()
            mic.start("test")
            self.assertTrue(ready.wait(2))
            self.assertEqual((mic.frames, mic.dropped, mic.peak_db), (1, 1, 0))
            with self.assertRaises(RuntimeError):
                mic.start("test")
            mic.stop()
            self.assertFalse(mic.running)
            self.assertEqual(mic.status, "Stopped")

    def test_fft_and_waterfall(self):
        import numpy as np
        from utils.virtual_microphone import SpectrumView, VirtualMic
        mic = VirtualMic()
        for hz in (500, 1000):
            block = (16384*np.sin(2*np.pi*hz*np.arange(320)/16000)).astype("<i2")
            for _ in range(150):
                mic._frame(block.tobytes(), True)
        samples = mic.samples()
        self.assertEqual(len(samples), 80000)
        view = SpectrumView()
        self.assertTrue(view.render(samples).startswith(b"\x89PNG"))
        f, db = view.line.get_data()
        self.assertEqual(f[db.argmax()], 1000)
        self.assertAlmostEqual(db.max(), -6.02, places=2)
        rows = view.image.get_array()
        self.assertEqual(f[rows[10].argmax()], 500)
        self.assertEqual(f[rows[-1].argmax()], 1000)
        view.render(samples, (250, 1250))
        for artist in (view.line, view.image):
            self.assertEqual(artist.axes.get_xlim(), (250, 1250))

    def test_ready_handshake(self):
        from threading import Event
        from firmware.VirtualMic.bridge import wait_ready
        ready = b"VirtualMic 1 IDLE 16000 S16LE MONO\n"
        for replies, probes in [([ready], 1), ([b"boot\n", ready], 2)]:
            link = Mock(timeout=1)
            link.readline.side_effect = replies
            with patch("firmware.VirtualMic.bridge.time.monotonic",
                       side_effect=[0, 0, 0, .101, .101, .102]):
                self.assertTrue(wait_ready(link, Event()))
            self.assertEqual(link.write.call_count, probes)
            self.assertEqual(link.timeout, 1)
        with self.assertRaises(TimeoutError):
            wait_ready(link, Event(), timeout=0)
        stop = Event()
        stop.set()
        self.assertFalse(wait_ready(link, stop))
