"""One outstanding request per TCP session, with local YOLO inference."""
import json
import socket
from io import BytesIO
from pathlib import Path
from time import perf_counter

from PIL import Image
from utils.zoom import zoom_frame

from utils.capture import save_frame
from utils.esp32eye import ESP32Eye


def _connect(address):
    sock = socket.create_connection(address, timeout=5)
    sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
    return sock


class WiFiCamera(ESP32Eye):
    def __init__(self, host="192.168.4.1", port=3333):
        super().__init__(port)
        self.host = host
        self.stage = "TCP connect"

    def __enter__(self):
        if self._link is not None:
            raise RuntimeError("Session already open")
        with _connect((self.host, self.port)) as sock:
            self._link = sock.makefile("rwb")
        try:
            if self.system_info().get("firmware") != "WiFiCamera 1":
                raise RuntimeError("Expected WiFiCamera firmware")
            return self
        except BaseException:
            self.__exit__()
            raise

    def _command(self, command):
        self.stage = command
        self._link.write((command + "\n").encode())
        self._link.flush()
        line = self._link.readline(2048)
        if not line.endswith(b"\n"):
            raise ConnectionError("Camera disconnected or sent an incomplete header")
        if line.startswith(b"ERR "):
            raise RuntimeError(line.decode(errors="replace").strip())
        return line.strip()

    def _query(self, command):
        with self._session():
            return json.loads(self._command(command))

    def frame(self):
        with self._session() as link:
            tag, _, length = self._command("SNAP").partition(b" ")
            if tag != b"JPEG" or not length.isdigit() or not 0 < int(length) <= 512000:
                raise ValueError("Invalid JPEG header")
            self.stage = f"Receiving {int(length)} JPEG bytes"
            data = link.read(int(length))
            if len(data) != int(length) or not data.endswith(b"\xff\xd9"):
                raise ValueError("Incomplete JPEG")
            with Image.open(BytesIO(data), formats=["JPEG"]) as image:
                image.load()
            return data

    def capture(self, directory="captures"):
        return save_frame(self.frame(), directory)


def preview_worker(host, weights, device, session):
    """Update a single latest-frame slot. No widget calls from this thread."""
    camera = None
    try:
        model = None
        if weights:
            path = Path(weights)
            if not path.is_file():
                raise FileNotFoundError(f"Missing local weights: {path}")
            from ultralytics import YOLO
            model = YOLO(str(path))
            model.to(device)
        camera = WiFiCamera(host)
        with camera:
            previous = {}
            count = 0
            started = perf_counter()
            while not session["stop"].is_set():
                settings, confidence, view = session["options"]
                changes = {k: v for k, v in settings.items() if previous.get(k) != v}
                if changes:
                    camera.configure(**changes)
                    previous = settings
                begin = perf_counter()
                raw = camera.frame()
                camera.stage = "Local image processing"
                received = perf_counter()
                clean = shown = zoom_frame(raw, view)
                detail = "Raw JPEG"
                if model is not None:
                    with Image.open(BytesIO(clean)) as photo:
                        result = model.predict(photo.convert("RGB"), device=device, conf=confidence,
                                               imgsz=640, verbose=False)[0].cpu()
                    elapsed = (perf_counter() - received) * 1000
                    detail = f"{len(result.boxes)} detections · prediction {elapsed:.1f} ms"
                    output = BytesIO()
                    Image.fromarray(result.plot()[:, :, ::-1]).save(output, "JPEG", quality=90)
                    shown = output.getvalue()
                count += 1
                fps = count / (perf_counter() - started)
                session["latest"] = (count, raw, shown,
                    f"{settings['size']} · {view[0]:g}× · {fps:.1f} FPS · {len(raw):,} bytes · capture + transfer + check "
                    f"{(received - begin)*1000:.1f} ms · {detail}", clean)
    except Exception as error:
        stage = camera.stage if camera is not None else "Model loading"
        session["status"] = f"Error · {stage} · {error}"
    finally:
        session["done"].set()
