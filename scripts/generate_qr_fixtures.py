#!/usr/bin/env python3
import gzip
import struct
import subprocess
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app" / "src" / "test" / "resources" / "qr"

FIXTURES = [
    ("v1_l", "HELLO", 1, "L", 12),
    ("v5_h", "ACCESS-1970-01-01", 5, "H", 10),
    ("url_v8_q", "https://example.com/access?token=abcdef123&date=19700101", 8, "Q", 8),
    ("gate_v9_m", "Access 01 Jan 1970 / Gate 5", 9, "M", 8),
    ("unicode_v9_m", "Access 01 Jan 1970 / ทางเข้า 5", 9, "M", 8),
    (
        "pass_v12_h",
        "BUILDING-A / FLOOR-64 / TEMP-PASS-1337 / VALID 01 JAN 1970",
        12,
        "H",
        8,
    ),
]

def qr_modules(payload, version, level):
    result = subprocess.run(
        [
            "qrencode",
            "-t",
            "ASCII",
            "-v",
            str(version),
            "-l",
            level,
            "-m",
            "4",
            "--strict-version",
            "-o",
            "-",
            "--",
            payload,
        ],
        check=True,
        stdout=subprocess.PIPE,
    )
    lines = result.stdout.decode("ascii").splitlines()
    modules = []
    for line in lines:
        if not line:
            continue
        if len(line) % 2 != 0:
            raise RuntimeError("Unexpected qrencode ASCII output")
        row = []
        for i in range(0, len(line), 2):
            chunk = line[i:i + 2]
            row.append(1 if chunk.strip() == "##" else 0)
        modules.append(row)
    if not modules:
        raise RuntimeError("Empty QR output")
    width = len(modules[0])
    if len(modules) != width or any(len(row) != width for row in modules):
        raise RuntimeError("Non-square QR output")
    return modules

def scale_modules(modules, scale):
    size = len(modules) * scale
    out = bytearray([255]) * (size * size)
    for y, row in enumerate(modules):
        for x, dark in enumerate(row):
            if not dark:
                continue
            for py in range(y * scale, (y + 1) * scale):
                start = py * size + x * scale
                out[start:start + scale] = b"\x00" * scale
    return size, bytes(out)

def write_gray_gz(name, width, height, pixels):
    path = OUT / (name + ".gray.gz")
    raw = struct.pack(">II", width, height) + pixels
    with open(path, "wb") as fh:
        with gzip.GzipFile(filename="", mode="wb", fileobj=fh, mtime=0) as gz:
            gz.write(raw)
    print(f"{path.relative_to(ROOT)}: {width}x{height}, {path.stat().st_size} bytes")

def build_photo_ticket(qr):
    width, height = 1200, 1600
    image = Image.new("L", (width, height), 42)
    draw = ImageDraw.Draw(image)
    for y in range(height):
        value = 36 + (y * 16) // height
        draw.line([(0, y), (width, y)], fill=value)
    draw.rounded_rectangle((140, 220, 1060, 1380), radius=26, fill=232)
    draw.rectangle((295, 430, 905, 1040), fill=255)
    image.paste(qr, (352, 487))
    draw.text((190, 300), "TEMPORARY PASS", fill=95)
    draw.text((190, 1110), "Scan at the gate", fill=95)
    return image.tobytes()

def main():
    OUT.mkdir(parents=True, exist_ok=True)
    for name, payload, version, level, scale in FIXTURES:
        modules = qr_modules(payload, version, level)
        size, pixels = scale_modules(modules, scale)
        write_gray_gz(name, size, size, pixels)
        if name == "v5_h":
            photo = build_photo_ticket(Image.frombytes("L", (size, size), pixels))
            write_gray_gz("photo_ticket", 1200, 1600, photo)

if __name__ == "__main__":
    main()
