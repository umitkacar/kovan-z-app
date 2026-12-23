"""Cards for the README: one object of design/bees/objects.py, a title and one line. 1200 x 400, shown at half size."""
import sys
from PIL import Image, ImageDraw, ImageFont, ImageFilter
objects, out = sys.argv[1], sys.argv[2]
CARDS = {
    'start':   ('phone',    {'en': ('Start in ten minutes', 'Scan one code, compare six digits.'), 'tr': ('On dakikada başlayın', 'Bir kod okutun, altı rakamı karşılaştırın.')}),
    'answer':  ('question', {'en': ('Answer with one tap', 'Allow or deny, with the whole command.'), 'tr': ('Tek dokunuşla yanıtlayın', 'Komutu okuyun, izin verin ya da reddedin.')}),
    'private': ('padlock',  {'en': ('Yours alone', 'No account, nobody in between.'), 'tr': ('Yalnız sizin', 'Hesap yok, arada kimse yok.')}),
    'build':   ('computer', {'en': ('Build it yourself', 'Open source, every picture made from code.'), 'tr': ('Kendiniz derleyin', 'Açık kaynak; her resim koddan yapıldı.')}),
}
def font(size, weight):
    f = ImageFont.truetype('/System/Library/Fonts/SFNSRounded.ttf', size); f.set_variation_by_name(weight); return f
title, line = font(54, 'Heavy'), font(32, 'Medium')
W, H = 1200, 400
for key, (obj, words) in CARDS.items():
    for lang, (t, l) in words.items():
        card = Image.new('RGBA', (W, H), (0, 0, 0, 0)); d = ImageDraw.Draw(card)
        shadow = Image.new('RGBA', (W, H), (0, 0, 0, 0)); ImageDraw.Draw(shadow).rounded_rectangle((20, 26, W - 20, H - 14), 56, fill=(120, 72, 10, 70))
        card.alpha_composite(shadow.filter(ImageFilter.GaussianBlur(10)))
        ground = Image.new('RGBA', (W, H), (0, 0, 0, 0)); gd = ImageDraw.Draw(ground)
        for y in range(H):
            k = y / H; gd.line([(0, y), (W, y)], fill=tuple(int(a + (b - a) * k) for a, b in zip((255, 248, 232), (250, 230, 188))) + (255,))
        mask = Image.new('L', (W, H), 0); ImageDraw.Draw(mask).rounded_rectangle((16, 12, W - 16, H - 24), 56, fill=255)
        card.paste(ground, (0, 0), mask); d.rounded_rectangle((16, 12, W - 16, H - 24), 56, outline=(222, 168, 72, 255), width=4)
        pic = Image.open(f'{objects}/{obj}.png').convert('RGBA'); pic.thumbnail((330, 330))
        card.alpha_composite(pic, (40, (H - 12 - pic.height) // 2))
        d.text((400, 112), t, font=title, fill=(44, 33, 19)); d.text((402, 200), l, font=line, fill=(107, 84, 52))
        card.save(f'{out}/card-{key}-{lang}.png', optimize=True)
