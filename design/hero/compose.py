"""Lays the rendered frames over the ground of the hive, with the name and one sentence."""
import sys, glob, math
import numpy as np
from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageChops
src, out, lang = sys.argv[1], sys.argv[2], sys.argv[3]
WORDS = {
 'app-en': ('Hive-Z', 'Your coding agents, one hive.', 'One look at the queen: who works, who is done, who needs you.'),
 'app-tr': ('Kovan-Z', 'Kod yazan ajanlarınız, tek kovanda.', 'Kraliçeye bir bakış: kim çalışıyor, kim bitirdi, kim sizi bekliyor.'),
 'kovan-en': ('Kovan-Z', 'One terminal for your coding agents.', 'Find the pane that waits for you, answer it, follow it to review.'),
 'kovan-tr': ('Kovan-Z', 'Kod yazan ajanlarınız için tek terminal.', 'Sizi bekleyen paneli bulun, yanıtlayın, incelemeye dek izleyin.'),
}
name, line, sub = WORDS[lang]
files = sorted(glob.glob(src + '/f*.png')); W, H = Image.open(files[0]).size
ground = Image.new('RGB', (W, H))
d = ImageDraw.Draw(ground)
for y in range(H):
    t = y / H; c = tuple(int(a + (b - a) * t) for a, b in zip((255, 246, 224), (246, 222, 170)))
    d.line([(0, y), (W, y)], fill=c)
hexes = Image.new('RGBA', (W, H), (0, 0, 0, 0)); hd = ImageDraw.Draw(hexes); R = 34
for row in range(-1, H // int(R * 1.5) + 2):
    for col in range(-1, W // int(R * 1.732) + 2):
        cx = col * R * 1.732 + (row % 2) * R * 0.866; cy = row * R * 1.5
        hd.polygon([(cx + R * math.cos(math.radians(30 + 60 * k)), cy + R * math.sin(math.radians(30 + 60 * k))) for k in range(6)], outline=(214, 160, 60, 38), width=2)
ground = Image.alpha_composite(ground.convert('RGBA'), hexes)
def font(size, weight):
    f = ImageFont.truetype('/System/Library/Fonts/SFNSRounded.ttf', size); f.set_variation_by_name(weight); return f
f1, f2, f3 = font(int(H * 0.16), 'Heavy'), font(int(H * 0.06), 'Semibold'), font(int(H * 0.04), 'Medium')
words = Image.new('RGBA', (W, H), (0, 0, 0, 0)); wd = ImageDraw.Draw(words); x0 = int(W * 0.47)
for f, txt, y, col in ((f1, name, 0.07, (44, 33, 19)), (f2, line, 0.27, (107, 70, 20)), (f3, sub, 0.37, (120, 98, 70))):
    try: wd.text((x0, int(H * y)), txt, font=f, fill=col, stroke_width=0, embedded_color=False)
    except TypeError: wd.text((x0, int(H * y)), txt, font=f, fill=col)
# The words lie over the bees, with a soft halo of the ground, so a bee that flies by never hides a letter.
halo = words.split()[3].filter(ImageFilter.MaxFilter(7)).filter(ImageFilter.GaussianBlur(4))
halo = Image.merge('RGBA', (*Image.new('RGB', (W, H), (255, 244, 220)).split(), halo.point(lambda v: int(v * 0.85))))


def inside_of_holes(alpha):
    """What the render left empty inside the figures. The gate of the hive is a holdout: a hole that the app fills with its
    own picture of the inside. Here it gets the warm light of the inside."""
    out = alpha.point(lambda v: 255 if v < 24 else 0)
    for x in range(0, W, 40):                                         # the empty space around the figures, from every border
        for y in (0, H - 1):
            if out.getpixel((x, y)) == 255: ImageDraw.floodfill(out, (x, y), 128)
    for y in range(0, H, 40):
        for x in (0, W - 1):
            if out.getpixel((x, y)) == 255: ImageDraw.floodfill(out, (x, y), 128)
    return out.point(lambda v: 255 if v == 255 else 0)
# The light inside is made once, at fixed places, and only cut by the holes of each frame: a bee that flies by never moves it.
# The gate gets the warm light of the inside, the comb one flat honey colour. Smaller holes (inside a bee) keep the ground.
gate_box, comb_box = (int(W * 0.13), int(H * 0.66), int(W * 0.21), int(H * 0.86)), (int(W * 0.51), int(H * 0.58), int(W * 0.77), int(H * 0.90))
in_gate = Image.new('L', (W, H), 0); ImageDraw.Draw(in_gate).rectangle(gate_box, fill=255)
# A place is lit where it is empty in many frames: the opening of the gate (a bee passes through it) and the cells of the comb.
# A hole that a bee makes for a moment (between her legs) is empty in few frames and keeps the ground.
count = np.zeros((H, W))
for p in files:
    count += np.asarray(inside_of_holes(Image.open(p).split()[3])) / 255
in_comb = np.zeros((H, W), bool); in_comb[comb_box[1]:comb_box[3], comb_box[0]:comb_box[2]] = True
in_g = np.asarray(in_gate) > 0
lit = (in_g & (count >= 0.05 * len(files))) | (in_comb & (count >= 0.3 * len(files)))
gate = Image.fromarray((lit * 255).astype('uint8')).filter(ImageFilter.MaxFilter(5))
places = gate
gate = Image.fromarray(((lit & in_g) * 255).astype('uint8'))
box = gate.getbbox()
inside = Image.new('RGBA', (W, H), (232, 146, 15, 255)); ld = ImageDraw.Draw(inside)
cx, cy = (box[0] + box[2]) / 2, (box[1] + box[3]) / 2 + (box[3] - box[1]) * 0.25
rad = max(box[2] - box[0], box[3] - box[1]) * 0.75
ld.rectangle((box[0] - 10, box[1] - 10, box[2] + 10, box[3] + 10), fill=(42, 18, 4, 255))
for k in range(24, 0, -1):
    t = k / 24; c = tuple(int(a + (b - a) * (1 - t)) for a, b in zip((42, 18, 4), (255, 167, 38)))
    ld.ellipse((cx - rad * t, cy - rad * t * 0.9, cx + rad * t, cy + rad * t * 0.9), fill=c + (255,))
print('gate', box, 'comb', comb_box, file=sys.stderr)

for i, p in enumerate(files):
    fr = Image.open(p).convert('RGBA')
    shadow = Image.new('RGBA', fr.size, (0, 0, 0, 0)); a = fr.split()[3].point(lambda v: int(v * 0.18))
    shadow.putalpha(a); shadow = shadow.filter(ImageFilter.GaussianBlur(8))
    hole = ImageChops.multiply(inside_of_holes(fr.split()[3]).filter(ImageFilter.MaxFilter(5)), places)   # under the soft rim too
    im = ground.copy(); im.alpha_composite(shadow, (6, 10))
    light = inside.copy(); light.putalpha(hole); im.alpha_composite(light)
    im.alpha_composite(fr); im.alpha_composite(halo); im.alpha_composite(words)
    im.convert('RGB').save(f'{out}/c{i:03d}.png')
print(len(files))
