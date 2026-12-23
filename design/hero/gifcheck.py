"""Flicker check on a finished GIF. The holes are found as compose.py finds them (empty, not reachable from the border);
each hole (a comb cell, the gate) is measured at its middle over the frames where no bee covers that middle."""
import sys
from PIL import Image, ImageSequence, ImageDraw
import numpy as np
gif, full = sys.argv[1], sys.argv[2]
G = [np.asarray(f.convert('L'), float) for f in ImageSequence.Iterator(Image.open(gif))]
gh, gw = G[0].shape
a0 = Image.open(f'{full}/f000.png').split()[3]; W, H = a0.size
out = a0.point(lambda v: 255 if v < 24 else 0)
for x in range(0, W, 20):
    for y in (0, H - 1):
        if out.getpixel((x, y)) == 255: ImageDraw.floodfill(out, (x, y), 128)
for y in range(0, H, 20):
    for x in (0, W - 1):
        if out.getpixel((x, y)) == 255: ImageDraw.floodfill(out, (x, y), 128)
hole = np.asarray(out) == 255; seen = np.zeros_like(hole); holes = []
for y0, x0 in zip(*np.where(hole)):
    if seen[y0, x0]: continue
    stack = [(y0, x0)]; seen[y0, x0] = True; pts = []
    while stack:
        y, x = stack.pop(); pts.append((y, x))
        for dy, dx in ((1, 0), (-1, 0), (0, 1), (0, -1)):
            yy, xx = y + dy, x + dx
            if 0 <= yy < H and 0 <= xx < W and hole[yy, xx] and not seen[yy, xx]: seen[yy, xx] = True; stack.append((yy, xx))
    ys, xs = np.array(pts).T; holes.append((len(pts), int(xs.mean()), int(ys.mean())))
A = [np.asarray(Image.open(f'{full}/f{i:03d}.png').split()[3]) for i in range(len(G))]
rows = []
for n, x, y in holes:
    if n < 40: continue
    gx, gy = int(x * gw / W), int(y * gh / H)
    v = [G[i][gy, gx] for i in range(len(G)) if A[i][y-3:y+4, x-3:x+4].max() < 24]
    steps = [abs(b - a) for a, b in zip(v, v[1:])]
    rows.append((x, y, n, len(v), int(max(v) - min(v)) if v else None, int(max(steps)) if steps else None))
for r in sorted(rows): print('hole at %4d,%3d size %5d frames %2d  range %s  biggest step %s' % r)
