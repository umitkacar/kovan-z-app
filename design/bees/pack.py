#!/usr/bin/env python3
"""Turn the renders of bees.py into the app's picture catalog, and check the numbers that BeeArt.swift uses.

    pack.py RENDERS CATALOG [--quality 82]     write CATALOG (Bees.xcassets) as HEIC with transparency (macOS sips)
    pack.py --check RENDERS BeeArt.swift       every picture is there, no two are the same, and the gate's numbers in the
                                               Swift file are those of the renders
Needs Pillow and numpy.
"""
import hashlib
import json
import re
import subprocess
import sys
import tempfile
from pathlib import Path

import numpy as np
from PIL import Image

SIZES = {'queen': 640, 'hive-front': 960, 'hive-back': 480, 'gate': 960, 'cell': 360, 'flower': 300, '': 380}  # '' = the workers and their load


KINDS = ('scout', 'rover', 'builder', 'veteran')
BEATS = 4


def expected():
    """The names BeeArt.swift can ask for."""
    beat = [str(i) for i in range(BEATS)]
    names = [f'{k}-{p}' for k in KINDS for p in beat + ['still', 'blink', 'rest'] + [f'call-{q}' for q in beat + ['still', 'blink']]]
    names += [f'queen-{p}' for p in beat + ['still', 'blink', 'asleep']]
    return set(names) | {'load', 'hive-front', 'hive-back', 'gate', 'cell', 'flower-daisy', 'flower-violet'}


def side_for(name):
    return next(v for k, v in SIZES.items() if name.startswith(k))


def shrink(path, side):
    """Area resize on premultiplied colour, so that no dark fringe appears at the soft edges."""
    a = np.asarray(Image.open(path).convert('RGBA'), dtype=np.float32) / 255
    a[..., :3] *= a[..., 3:]
    parts = [np.asarray(Image.fromarray(a[..., c]).resize((side, side), Image.LANCZOS)) for c in range(4)]
    out = np.clip(np.stack(parts, axis=-1), 0, 1)
    alpha = out[..., 3:]
    out[..., :3] = np.where(alpha > 1e-4, out[..., :3] / np.maximum(alpha, 1e-4), 0)
    return Image.fromarray((np.clip(out, 0, 1) * 255 + 0.5).astype(np.uint8), 'RGBA')


def pack(renders, catalog, quality):
    info = {'info': {'author': 'xcode', 'version': 1}}
    catalog.mkdir(parents=True, exist_ok=True)
    (catalog / 'Contents.json').write_text(json.dumps(info, indent=2) + '\n')
    total = 0
    with tempfile.TemporaryDirectory() as tmp:
        for src in sorted(renders.glob('*.png')):
            name, folder = src.stem, catalog / f'{src.stem}.imageset'
            folder.mkdir(exist_ok=True)
            small = Path(tmp) / src.name
            shrink(src, side_for(name)).save(small)
            target = folder / f'{name}.heic'
            subprocess.run(['sips', '-s', 'format', 'heic', '-s', 'formatOptions', str(quality), str(small), '--out', str(target)],
                           check=True, capture_output=True)
            contents = {'images': [{'filename': target.name, 'idiom': 'universal'}], **info, 'properties': {'compression-type': 'lossy'}}
            (folder / 'Contents.json').write_text(json.dumps(contents, indent=2) + '\n')
            total += target.stat().st_size
    print(f'{len(list(catalog.glob("*.imageset")))} pictures, {total / 1024:.0f} KB')


def hole(path):
    """The see-through hole of the gate as (x, y, width, height) in unit space."""
    a = np.asarray(Image.open(path).convert('RGBA'))[..., 3] / 255
    n = a.shape[0]
    x, y = n // 2, (int(n * 0.752) if 'hive' in path.name else n // 2)
    assert a[y, x] < 0.5, f'{path.name}: no hole at the gate'

    def edge(line, start, way):
        i = start
        while line[i] < 0.5:
            i += way
        lo, hi = line[i - way], line[i]
        return i - way + way * (0.5 - lo) / max(1e-6, hi - lo) + 0.5
    left, right = edge(a[y], x, -1), edge(a[y], x, 1)
    mid = int((left + right) / 2)
    top, bottom = edge(a[:, mid], y, -1), edge(a[:, mid], y, 1)
    y2 = int((top + bottom) / 2)
    left, right = edge(a[y2], mid, -1), edge(a[y2], mid, 1)
    return [v / n for v in (left, top, right - left, bottom - top)]


def check(renders, swift):
    text = Path(swift).read_text()
    rects = [[float(v) for v in m] for m in re.findall(r'CGRect\(x: ([\d.]+), y: ([\d.]+), width: ([\d.]+), height: ([\d.]+)\)', text)]
    hive, gate = hole(renders / 'hive-front.png'), hole(renders / 'gate.png')
    # The close-up shows the same hole larger: that gives its place on the hive picture.
    k = hive[2] / gate[2]
    close = [hive[0] - gate[0] * k, hive[1] - gate[1] * k, k, k]
    found = {p.stem: hashlib.sha256(p.read_bytes()).hexdigest() for p in renders.glob('*.png')}
    missing, extra = sorted(expected() - set(found)), sorted(set(found) - expected())
    same = {}
    for name, digest in found.items():
        same.setdefault(digest, []).append(name)
    twins = [sorted(v) for v in same.values() if len(v) > 1]       # a worker must stay herself in every pose
    print(f'{len(found)} pictures; missing {missing or "none"}; unknown {extra or "none"}; identical {twins or "none"}')
    bad = bool(missing or extra or twins)
    for label, want, have in (('HiveArt.gate', hive, rects[0]), ('HiveArt.closeUp', close, rects[1]), ('GateArt.gate', gate, rects[2])):
        off = max(abs(w - h) for w, h in zip(want, have))
        bad += off > 0.002
        print(f"{'ok  ' if off <= 0.002 else 'OFF '} {label}: measured {', '.join(f'{v:.4f}' for v in want)}; file {have}")
    return 1 if bad else 0


if __name__ == '__main__':
    if sys.argv[1] == '--check':
        sys.exit(check(Path(sys.argv[2]), sys.argv[3]))
    q = int(sys.argv[sys.argv.index('--quality') + 1]) if '--quality' in sys.argv else 82
    pack(Path(sys.argv[1]), Path(sys.argv[2]), q)
