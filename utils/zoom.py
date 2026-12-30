"""Crop in source pixels before inference or display."""
from io import BytesIO

from PIL import Image


def zoom_frame(data, view):
    factor, x, y = view
    with Image.open(BytesIO(data)) as photo:
        width, height = photo.size
        target = (640, 480) if width >= 640 else (320, 240)
        if factor == 1 and photo.size == target:
            return data
        scale = round(min(width / 4, height / 3) / factor)
        w, h = 4 * scale, 3 * scale
        left = round((width - w) * (x + 100) / 200)
        top = round((height - h) * (y + 100) / 200)
        crop = photo.crop((left, top, left + w, top + h))
        if crop.size != target:
            crop = crop.resize(target, Image.Resampling.LANCZOS)
        out = BytesIO()
        crop.save(out, 'JPEG', quality=95)
        return out.getvalue()
