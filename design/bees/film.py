#!/usr/bin/env python3
"""Put the two passes of dance.py together: the fireworks with their glow behind, the bees in front, and a soft end.

    film.py RENDERS OUT [--on light|dark]     OUT gets one PNG with transparency for every frame that both passes have;
                                              with --on it lies on the app's own background, for looking at it
Needs Pillow and numpy.
"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image

FRAMES = 96
PAGES = {'light': (0xFB, 0xF6, 0xEC), 'dark': (0x15, 0x11, 0x0A)}


def read(path):
    """Colours multiplied with their cover, 0..1."""
    a = np.asarray(Image.open(path).convert('RGBA'), dtype=np.float32) / 255
    a = a.copy()
    a[..., :3] *= a[..., 3:]
    return a


def soft(a, radius):
    """A Gaussian blur, near enough: three times the mean of a window, along both sides."""
    half = max(1, round(radius))
    for axis in (0, 1) * 3:
        pad = [(half + 1, half) if i == axis else (0, 0) for i in range(3)]
        run = np.cumsum(np.pad(a, pad), axis=axis, dtype=np.float64)
        n = a.shape[axis]
        a = ((np.take(run, range(2 * half + 1, 2 * half + 1 + n), axis) - np.take(run, range(n), axis)) / (2 * half + 1)).astype(np.float32)
    return a


def glow(sky):
    """Light around each spark: near and strong, and far and faint. It covers a little too, so that it also shows on a light page."""
    wide = sky.shape[1]
    halo = 1.5 * soft(sky, wide * 0.0055) + 1.6 * soft(sky, wide * 0.018)
    halo = np.clip(halo, 0, 0.75)
    return over(sky, halo)


def over(front, back):
    return front + back * (1 - front[..., 3:])


def main():
    renders, out = Path(sys.argv[1]), Path(sys.argv[2])
    page = PAGES[sys.argv[sys.argv.index('--on') + 1]] if '--on' in sys.argv else None
    out.mkdir(parents=True, exist_ok=True)
    names = sorted({p.name for p in (renders / 'bees').glob('*.png')} & {p.name for p in (renders / 'sky').glob('*.png')})
    for name in names:
        n = int(name[:3])
        whole = over(read(renders / 'bees' / name), glow(read(renders / 'sky' / name)))
        whole = whole * min(1.0, (FRAMES - 1 - n) / 9, (n + 1) / 3)
        if page:
            back = np.ones_like(whole) * np.array([*(c / 255 for c in page), 1], dtype=np.float32)
            Image.fromarray((np.clip(over(whole, back), 0, 1)[..., :3] * 255 + 0.5).astype(np.uint8)).save(out / name)
        else:
            cover = whole[..., 3:]
            plain = np.where(cover > 1e-4, whole[..., :3] / np.maximum(cover, 1e-4), 0)
            Image.fromarray((np.clip(np.concatenate([plain, cover], axis=-1), 0, 1) * 255 + 0.5).astype(np.uint8), 'RGBA').save(out / name)
    print(len(names), 'frames')


main()
