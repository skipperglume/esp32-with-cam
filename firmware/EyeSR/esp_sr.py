"""Fetch the original ESP32 subset of Espressif ESP-SR v1.9.5."""
from pathlib import Path
from hashlib import sha256
from urllib.request import urlopen

Import("env")
root = Path(env.subst("$PROJECT_DIR"))
cache = root / ".pio" / "sr"
cache.mkdir(parents=True, exist_ok=True)
revision = "8e2601e838fc6e16689654fb2361aaa2785cc653"
libs = []
for line in (root / "esp_sr.sha256").read_text().splitlines():
    digest, name = line.split()
    dest = cache / name
    kind = "include" if name.endswith(".h") else "lib"
    if not dest.exists() or sha256(dest.read_bytes()).hexdigest() != digest:
        url = f"https://raw.githubusercontent.com/espressif/esp-sr/{revision}/{kind}/esp32/{name}"
        print("Downloading ESP-SR", name)
        with urlopen(url, timeout=90) as response:
            data = response.read()
        if sha256(data).hexdigest() != digest:
            raise ValueError(f"Bad ESP-SR download: {name}")
        dest.write_bytes(data)
    if kind == "lib":
        libs.append(name[3:-2])
env.Append(CPPPATH=[str(cache)], LIBPATH=[str(cache)], LIBS=libs)
