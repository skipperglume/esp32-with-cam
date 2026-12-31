"""Export the repository's two YOLO26 checkpoints and check the Android tensor contract."""
import os
from pathlib import Path
import shutil
import tempfile

os.environ["YOLO_AUTOINSTALL"] = "false"
import numpy as np
import onnxruntime as ort
from ultralytics import YOLO
from ultralytics.utils import ASSETS
from PIL import Image, ImageOps

root = Path(__file__).resolve().parent
assets = root / "app/src/main/assets"
assets.mkdir(parents=True, exist_ok=True)
sample = ImageOps.pad(Image.open(ASSETS / "bus.jpg").convert("RGB"), (640, 640), color=(114, 114, 114))
pixels = np.asarray(sample, dtype=np.float32).transpose(2, 0, 1)[None] / 255
for name, width in [("yolo26n", 6), ("yolo26n-pose", 57)]:
    with tempfile.TemporaryDirectory() as tmp:
        checkpoint = shutil.copy(root.parents[1] / "models/yolo" / (name + ".pt"), tmp)
        model = YOLO(checkpoint)
        path = model.export(format="onnx", imgsz=640, end2end=True, opset=17, simplify=False, device="cpu")
        session = ort.InferenceSession(str(path), providers=["CPUExecutionProvider"])
        output, = session.run(None, {"images": pixels})
        assert output.ndim == 3 and output.shape[0] == 1 and output.shape[2] == width, output.shape
        people = output[0, (output[0, :, 4] >= .25) & (output[0, :, 5] == 0)]
        assert len(people) and np.isfinite(people).all()
        if width == 57:
            assert (people[:, 8::3] > .5).any()
        print(name, output.shape, len(people), "people")
        shutil.copy(path, assets / (name + ".onnx"))
        if width == 6:
            (assets / "classes.txt").write_text("".join(model.names[i] + "\n" for i in range(len(model.names))))
