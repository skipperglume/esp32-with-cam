"""Measure single-image YOLO prediction latency in a fresh process."""
import argparse
import json
from pathlib import Path
from statistics import median
from time import perf_counter


def benchmark(device, weights, images, repeats=10):
    import torch
    from PIL import Image
    from ultralytics import YOLO

    gpu = device == "cuda:0"
    if gpu and not torch.cuda.is_available():
        raise RuntimeError(f"CUDA unavailable with PyTorch {torch.__version__}. See README.md.")
    model = YOLO(str(weights))
    model.to(device)
    inputs = []
    for path in images:
        with Image.open(path) as photo:
            inputs.append(photo.convert("RGB"))

    def predict(image):
        result = model.predict(image, device=device, imgsz=640, rect=False,
                               conf=.25, verbose=False)[0]
        if str(result.boxes.data.device) != device:
            raise RuntimeError(f"Unexpected result device {result.boxes.data.device}")
        return result

    for _ in range(3):
        for image in inputs:
            predict(image)
    timings = []
    for _ in range(repeats):
        predictions = []
        for image in inputs:
            if gpu:
                torch.cuda.synchronize()
            start = perf_counter()
            result = predict(image)
            if gpu:
                torch.cuda.synchronize()
            timings.append((perf_counter() - start) * 1000)
            predictions.append([result.names[int(i)] for i in result.boxes.cls.tolist()])
    if "bus" not in predictions[0] or not all("person" in p for p in predictions):
        raise AssertionError(predictions)
    return dict(device=device, hardware=torch.cuda.get_device_name(0) if gpu else "CPU",
                median_ms=median(timings), fps=1000 * len(timings) / sum(timings),
                samples=len(timings), detections=predictions)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("device", choices=["cpu", "cuda:0"])
    parser.add_argument("weights", type=Path)
    parser.add_argument("images", nargs=2, type=Path)
    args = parser.parse_args()
    print(json.dumps(benchmark(args.device, args.weights, args.images)))
