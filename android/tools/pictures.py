"""Makes the pictures of the Android app from those of the iPhone app and from design/icon.

    python3 -m pip install pillow pillow-heif
    python3 android/tools/pictures.py

Android's resource compiler does not take HEIC, so each picture becomes WebP. The icon is the same scene as
design/icon/render-icon.swift, in the two layers of an adaptive icon: the cells behind, the queen in front.
"""

import math
from pathlib import Path

import pillow_heif
from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parents[2]
BEES = ROOT / "ios" / "KovanApp" / "Bees.xcassets"
OUT = ROOT / "android" / "app" / "src" / "main" / "res" / "drawable-nodpi"
WORKERS = ("scout", "rover", "builder", "veteran")
PICTURES = [f"{w}-{pose}" for w in WORKERS for pose in ("still", "call-still", "rest", "0", "1", "2", "3", "blink", "call-0", "call-1", "call-2", "call-3", "call-blink")] + [
    "queen-still", "queen-asleep", "queen-0", "queen-1", "queen-2", "queen-3", "queen-blink", "gate", "hive-back", "hive-front", "flower-daisy", "flower-violet", "load"]

# The icon is drawn in the units of render-icon.swift, where 1024 is the whole picture. Of the 108 dp of a layer a
# launcher shows the middle 72 at most, in a shape of its own: the scene is a little smaller, so that a circle keeps
# the antennae, and the layers go on beyond it.
SIZE, SMALLER = 432, 0.85
UNIT = SIZE / (1024 * 108 / 72) * SMALLER


def at(x: float, y: float, scale: float = 1) -> tuple[float, float]:
    return ((x - 512) * UNIT + SIZE / 2) * scale, ((y - 512) * UNIT + SIZE / 2) * scale


def cell(cx: float, cy: float, radius: float, corner: float, scale: int) -> list[tuple[float, float]]:
    """A pointy-top hexagon; each corner is a short curve."""
    corners = [(cx + radius * math.sin(i * math.pi / 3), cy - radius * math.cos(i * math.pi / 3)) for i in range(6)]
    cut, points = corner / math.sqrt(3), []
    for i, (x, y) in enumerate(corners):
        ends = []
        for ox, oy in (corners[i - 1], corners[(i + 1) % 6]):
            ends.append((x + (ox - x) * cut / radius, y + (oy - y) * cut / radius))
        for t in (k / 8 for k in range(9)):
            points.append(at((1 - t) ** 2 * ends[0][0] + 2 * t * (1 - t) * x + t * t * ends[1][0],
                             (1 - t) ** 2 * ends[0][1] + 2 * t * (1 - t) * y + t * t * ends[1][1], scale))
    return points


def mix(a: tuple, b: tuple, t: float) -> tuple:
    return tuple(round(p + (q - p) * min(1, max(0, t))) for p, q in zip(a, b))


def background() -> Image.Image:
    s = 3
    full = SIZE * s
    image = Image.new("RGB", (1, full))
    for y in range(full):
        image.putpixel((0, y), mix((0x6B, 0x3F, 0x0C), (0x2A, 0x1A, 0x08), y / full))
    image = image.resize((full, full)).convert("RGBA")
    center, radius = (540, 520), 404
    step = radius * math.sqrt(3) + 26

    def layer(draw) -> None:
        nonlocal image
        over = Image.new("RGBA", image.size)
        draw(ImageDraw.Draw(over))
        image = Image.alpha_composite(image, over)

    for i in range(6):
        wax = cell(center[0] + step * math.cos(i * math.pi / 3), center[1] + step * math.sin(i * math.pi / 3), radius, 62, s)
        layer(lambda d: d.polygon(wax, fill=(0xF5, 0xA6, 0x23, 26)))
        layer(lambda d: d.line(wax + wax[:2], fill=(0xF5, 0xA6, 0x23, 97), width=round(7 * UNIT * s), joint="curve"))
    honey = cell(*center, radius, 62, s)
    shine = Image.new("RGBA", image.size, (0xFF, 0xB0, 0x2E, 0))
    ImageDraw.Draw(shine).polygon(honey, fill=(0xFF, 0xB0, 0x2E, 140))
    image = Image.alpha_composite(image, shine.filter(ImageFilter.GaussianBlur(60 * UNIT * s)))
    # Pale in the middle, so that her head stands out from it.
    mask = Image.new("L", image.size)
    ImageDraw.Draw(mask).polygon(honey, fill=255)
    colors = ((0xFF, 0xF6, 0xD6), (0xFF, 0xD2, 0x57), (0xEE, 0x9A, 0x12))
    wax = Image.new("RGBA", image.size, colors[2] + (255,))
    draw, (x, y) = ImageDraw.Draw(wax), at(540, 470, s)
    for r in range(round(470 * UNIT * s), 0, -1):
        t = max(0, (r / (UNIT * s) - 60) / 410) * 2
        draw.ellipse((x - r, y - r, x + r, y + r), fill=mix(colors[0], colors[1], t) if t < 1 else mix(colors[1], colors[2], t - 1))
    image.paste(wax, (0, 0), mask)
    layer(lambda d: d.line((edge := cell(*center, radius - 9, 56, s)) + edge[:2], fill=(0xFF, 0xFB, 0xEA, 150), width=round(14 * UNIT * s), joint="curve"))
    return image.convert("RGB").resize((SIZE, SIZE), Image.LANCZOS)


def foreground() -> Image.Image:
    queen = Image.open(ROOT / "design" / "icon" / "queen-portrait.heic").convert("RGBA")
    side = round(1180 * UNIT)
    layer = Image.new("RGBA", (SIZE, SIZE))
    x, y = at(-138, -14)
    layer.alpha_composite(queen.resize((side, side), Image.LANCZOS), (round(x), round(y)))
    return layer


def main() -> None:
    pillow_heif.register_heif_opener()
    OUT.mkdir(parents=True, exist_ok=True)
    for name in PICTURES:
        picture = Image.open(BEES / f"{name}.imageset" / f"{name}.heic").convert("RGBA")
        picture.save(OUT / f"{name.replace('-', '_')}.webp", quality=88, method=6, exact=False)
    background().save(OUT / "ic_launcher_background.webp", quality=92, method=6)
    foreground().save(OUT / "ic_launcher_foreground.webp", quality=92, method=6)


if __name__ == "__main__":
    main()
