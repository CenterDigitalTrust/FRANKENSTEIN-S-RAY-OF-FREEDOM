"""Генератор ресурсов Логотипа_организации (задача 29.4, Требование 24.1-24.4).

Запуск из корня проекта (нужны Python 3 и Pillow: ``pip install Pillow``)::

    python tools/make_logo_assets.py
    python tools/make_logo_assets.py --source "путь/к/новому/логотипу.jpg"

По умолчанию исходник: ``лого ,фото и видео/LOGO.jfif`` (папка в .gitignore, не коммитится).

Что делает скрипт:
- копирует только пиксели исходника в новое изображение (``Image.frombytes``) с пустым ``info``,
  поэтому EXIF, XMP, C2PA (JUMBF в APP11), ICC-профиль и прочие метаданные исходника не переносятся;
- обрезает пустые поля вокруг рисунка до квадрата (с небольшим запасом);
- берёт цвет фона адаптивного значка как среднее краевых пикселей исходника
  и пишет его в ``app/src/main/res/values/ic_launcher_colors.xml``;
- создаёт в ``:app`` передний план адаптивного значка 108 dp (квадрат логотипа вписан в круг 66 dp),
  обычные значки 48 dp (``ic_launcher.png`` и ``ic_launcher_round.png``) для mdpi..xxxhdpi
  и XML ``mipmap-anydpi-v26/ic_launcher*.xml``;
- создаёт в ``:ui`` ``drawable-nodpi/companion_logo.png`` 512x512;
- сохраняет PNG без аргументов ``exif``, ``icc_profile``, ``dpi`` и ``pnginfo`` и после записи
  проверяет, что в каждом файле только блоки IHDR, PLTE, tRNS, IDAT, IEND.
"""

from __future__ import annotations

import argparse
import math
import struct
import sys
from pathlib import Path

from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
DEFAULT_SOURCE = ROOT / "лого ,фото и видео" / "LOGO.jfif"
APP_RES = ROOT / "app" / "src" / "main" / "res"
UI_RES = ROOT / "ui" / "src" / "main" / "res"

# Плотности экрана и множители dp -> px (все пять поддерживаются minSdk 33 приложения).
DENSITIES = {"mdpi": 1.0, "hdpi": 1.5, "xhdpi": 2.0, "xxhdpi": 3.0, "xxxhdpi": 4.0}

ADAPTIVE_CANVAS_DP = 108
SAFE_CIRCLE_DP = 66
LEGACY_DP = 48
LEGACY_SHAPE_DP = 44  # видимая фигура обычного значка (поля 2 dp, как в шаблонах Android Studio)
LEGACY_CORNER_DP = 8
UI_LOGO_PX = 512

# Пиксель считается частью рисунка, если отличается от цвета фона больше порога по какому-либо каналу.
CONTENT_THRESHOLD = 48
CROP_MARGIN = 0.06  # запас вокруг рисунка, доля стороны квадрата
SUPERSAMPLE = 4  # фигуры обычных значков рисуются крупнее и уменьшаются для сглаживания краёв

ALLOWED_CHUNKS = {b"IHDR", b"PLTE", b"tRNS", b"IDAT", b"IEND"}
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


def pixels_only(img: Image.Image) -> Image.Image:
    """Новое изображение из одних пикселей: info пустой, метаданные не переносятся."""
    mode = "RGBA" if img.mode == "RGBA" else "RGB"
    data = img.convert(mode).tobytes()
    return Image.frombytes(mode, img.size, data)


def edge_colour(img: Image.Image) -> tuple[int, int, int]:
    w, h = img.size
    px = img.load()
    edge = [px[x, 0] for x in range(w)] + [px[x, h - 1] for x in range(w)]
    edge += [px[0, y] for y in range(h)] + [px[w - 1, y] for y in range(h)]
    n = len(edge)
    return tuple(round(sum(p[i] for p in edge) / n) for i in range(3))


def content_square(img: Image.Image, bg: tuple[int, int, int]) -> Image.Image:
    """Квадрат вокруг рисунка без лишних пустых полей."""
    w, h = img.size
    mask = Image.new("L", img.size)
    src = img.load()
    dst = mask.load()
    for y in range(h):
        for x in range(w):
            r, g, b = src[x, y]
            if max(abs(r - bg[0]), abs(g - bg[1]), abs(b - bg[2])) > CONTENT_THRESHOLD:
                dst[x, y] = 255
    box = mask.getbbox()
    if box is None:
        return img
    left, top, right, bottom = box
    side = max(right - left, bottom - top)
    side = min(min(w, h), math.ceil(side * (1 + 2 * CROP_MARGIN)))
    cx, cy = (left + right) / 2, (top + bottom) / 2
    x0 = int(round(min(max(cx - side / 2, 0), w - side)))
    y0 = int(round(min(max(cy - side / 2, 0), h - side)))
    return pixels_only(img.crop((x0, y0, x0 + side, y0 + side)))


def resized(img: Image.Image, size: int) -> Image.Image:
    return pixels_only(img.resize((size, size), Image.LANCZOS))


def feathered(logo: Image.Image, feather_px: int) -> Image.Image:
    """Логотип RGBA с плавно прозрачными краями, чтобы граница с фоновым слоем не была видна."""
    size = logo.width
    alpha = Image.new("L", (size, size))
    a = alpha.load()
    for y in range(size):
        for x in range(size):
            d = min(x, y, size - 1 - x, size - 1 - y)
            a[x, y] = 255 if d >= feather_px else int(255 * (d + 1) / (feather_px + 1))
    out = logo.convert("RGBA")
    out.putalpha(alpha)
    return pixels_only(out)


def adaptive_foreground(logo: Image.Image, scale: float) -> Image.Image:
    canvas = round(ADAPTIVE_CANVAS_DP * scale)
    # Квадрат, вписанный в круг диаметром 66 dp: сторона 66 / sqrt(2).
    side = math.floor(SAFE_CIRCLE_DP * scale / math.sqrt(2))
    fg = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    part = feathered(resized(logo, side), max(1, round(side * 0.03)))
    offset = (canvas - side) // 2
    fg.alpha_composite(part, (offset, offset))  # paste с маской смешал бы края с чёрным прозрачным фоном
    return pixels_only(fg)


def legacy_icon(logo: Image.Image, bg: tuple[int, int, int], scale: float, round_shape: bool) -> Image.Image:
    size = round(LEGACY_DP * scale)
    big = size * SUPERSAMPLE
    shape = LEGACY_SHAPE_DP * scale * SUPERSAMPLE
    m = (big - shape) / 2
    mask = Image.new("L", (big, big), 0)
    draw = ImageDraw.Draw(mask)
    if round_shape:
        draw.ellipse((m, m, big - m - 1, big - m - 1), fill=255)
        logo_side = shape / math.sqrt(2)  # квадрат логотипа вписан в круг
    else:
        r = LEGACY_CORNER_DP * scale * SUPERSAMPLE
        draw.rounded_rectangle((m, m, big - m - 1, big - m - 1), radius=r, fill=255)
        logo_side = shape - 2 * r * (1 - 1 / math.sqrt(2))  # углы логотипа не выходят за скругления
    layer = Image.new("RGBA", (big, big), bg + (255,))
    side = int(logo_side)
    part = resized(logo, side)
    off = (big - side) // 2
    layer.paste(part, (off, off))
    layer.putalpha(mask)
    return pixels_only(layer.resize((size, size), Image.LANCZOS))


def save_png(img: Image.Image, path: Path) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    pixels_only(img).save(path, "PNG", optimize=True)
    check_chunks(path)


def check_chunks(path: Path) -> None:
    data = path.read_bytes()
    if not data.startswith(PNG_SIGNATURE):
        raise SystemExit(f"{path}: not a PNG")
    pos = len(PNG_SIGNATURE)
    while pos < len(data):
        (length,) = struct.unpack(">I", data[pos:pos + 4])
        kind = data[pos + 4:pos + 8]
        if kind not in ALLOWED_CHUNKS:
            raise SystemExit(f"{path}: forbidden chunk {kind!r}")
        pos += 12 + length
        if kind == b"IEND":
            break


def write_text(path: Path, text: str) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8", newline="\n")


ADAPTIVE_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- Сгенерировано tools/make_logo_assets.py (задача 29.4, Требование 24.1). -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@mipmap/ic_launcher_foreground" />
</adaptive-icon>
"""

COLORS_XML = """<?xml version="1.0" encoding="utf-8"?>
<!-- Сгенерировано tools/make_logo_assets.py: среднее краевых пикселей логотипа (задача 29.4). -->
<resources>
    <color name="ic_launcher_background">{colour}</color>
</resources>
"""


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--source", type=Path, default=DEFAULT_SOURCE)
    args = parser.parse_args()
    if not args.source.is_file():
        sys.exit(f"source not found: {args.source}")

    with Image.open(args.source) as src:
        img = pixels_only(src)
    bg = edge_colour(img)
    colour = "#{:02X}{:02X}{:02X}".format(*bg)
    logo = content_square(img, bg)

    for name, scale in DENSITIES.items():
        folder = APP_RES / f"mipmap-{name}"
        save_png(adaptive_foreground(logo, scale), folder / "ic_launcher_foreground.png")
        save_png(legacy_icon(logo, bg, scale, round_shape=False), folder / "ic_launcher.png")
        save_png(legacy_icon(logo, bg, scale, round_shape=True), folder / "ic_launcher_round.png")

    write_text(APP_RES / "mipmap-anydpi-v26" / "ic_launcher.xml", ADAPTIVE_XML)
    write_text(APP_RES / "mipmap-anydpi-v26" / "ic_launcher_round.xml", ADAPTIVE_XML)
    write_text(APP_RES / "values" / "ic_launcher_colors.xml", COLORS_XML.format(colour=colour))
    save_png(resized(logo, UI_LOGO_PX), UI_RES / "drawable-nodpi" / "companion_logo.png")

    print(f"background {colour}, logo crop {logo.width}x{logo.width} px from {img.width}x{img.height}")


if __name__ == "__main__":
    main()
