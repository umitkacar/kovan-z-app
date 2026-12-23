# Objects in the look of the bees: honey, wax, wood and soft clay, rounded like something made by hand. For the help page, the
# cards of the README, the stores and the Android app. Built from code like bees.py, no model or texture file goes in.
#
# Run:  blender -b --factory-startup -P design/bees/objects.py -- OUT_DIR [--only phone,...] [--size 1024] [--samples 128]
import math
import os
import sys

import bpy
from mathutils import Vector

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from bees import CHOC, GOLD, TAU, WOOD, ball, clay, mesh, pivot, put, setup_scene, tube

CREAM, HONEY, WAX, CORAL, LEAF, NIGHT = '#FFF3DC', '#F79200', '#FFC44A', '#E8583A', '#5FAE5B', '#221709'


def outline(width, height, radius, n=14):
    """A rectangle with round corners, counter-clockwise."""
    pts = []
    for cx, cy, start in ((1, 1, 0), (-1, 1, 90), (-1, -1, 180), (1, -1, 270)):
        for i in range(n + 1):
            a = math.radians(start + 90 * i / n)
            pts.append((cx * (width / 2 - radius) + radius * math.cos(a), cy * (height / 2 - radius) + radius * math.sin(a)))
    return pts


def hexagon(radius, soft=0.2, n=10, turn=30):
    pts = []
    for k in range(6):
        a, b, c = (Vector((radius * math.cos(math.radians(turn + 60 * (k + d))), radius * math.sin(math.radians(turn + 60 * (k + d))))) for d in (-1, 0, 1))
        s, e = b + (a - b) * soft, b + (c - b) * soft
        pts += [tuple((1 - t) ** 2 * s + 2 * (1 - t) * t * b + t * t * e) for t in (i / (n - 1) for i in range(n))]
    return pts


def plate(name, pts, depth, mat, parent=None, soft=0.05, loc=(0, 0, 0), rot=(0, 0, 0)):
    """A flat shape with a thickness and round edges. The edges are a modifier, so they can still be changed."""
    n = len(pts)
    verts = [(x, y, z) for z in (-depth / 2, depth / 2) for x, y in pts]
    faces = [tuple(range(n))[::-1], tuple(range(n, 2 * n))] + [(k, (k + 1) % n, n + (k + 1) % n, n + k) for k in range(n)]
    o = put(name, mesh(name, verts, faces), mat, parent)
    o.location, o.rotation_euler = loc, tuple(math.radians(r) for r in rot)
    if soft:
        bv = o.modifiers.new('Round edges', 'BEVEL')
        bv.width, bv.segments, bv.limit_method, bv.angle_limit = soft, 6, 'ANGLE', math.radians(50)
    wn = o.modifiers.new('Smooth light', 'WEIGHTED_NORMAL')
    wn.keep_sharp = True
    return o


def build_phone():
    """A phone that shows a hive of agents: three cells at work and one that calls."""
    turn = pivot('Turn', rot=(-8, 24, -6))
    plate('Case', outline(1.30, 2.56, 0.26), 0.22, clay('Case', WOOD, rough=0.38, coat=0.5), turn, 0.075)
    plate('Glass', outline(1.14, 2.40, 0.19), 0.03, clay('Glass', NIGHT, rough=0.16, coat=0.8), turn, 0.012, (0, 0, 0.115))
    plate('Island', outline(0.34, 0.09, 0.044), 0.02, clay('Island', '#000000', rough=0.2), turn, 0.006, (0, 1.05, 0.135))
    wax, call = clay('Cell', WAX, rough=0.3, coat=0.5, sss=0.15, glow=0.18), clay('Calling cell', CORAL, rough=0.3, coat=0.5, glow=0.25)
    r = 0.235
    for i, (x, y) in enumerate(((-0.235, 0.50), (0.235, 0.50), (0, 0.095), (-0.47, 0.095), (0.47, 0.095), (-0.235, -0.31), (0.235, -0.31))):
        if abs(x) < 0.4:
            plate('Cell', hexagon(r), 0.09, call if i == 2 else wax, turn, 0.03, (x, y, 0.17))
    plate('Button', outline(0.84, 0.25, 0.12), 0.07, clay('Button', HONEY, rough=0.2, coat=0.8, glow=0.1), turn, 0.03, (0, -0.80, 0.16))


def build_computer():
    """A small computer with a prompt in its window."""
    turn = pivot('Turn', rot=(14, -24, 3))
    shell, dark = clay('Shell', CREAM, rough=0.42, coat=0.25), clay('Window', NIGHT, rough=0.16, coat=0.8)
    lid = pivot('Hinge', turn, (0, -0.52, -0.34), (-9, 0, 0))
    plate('Lid', outline(2.44, 1.62, 0.17), 0.13, shell, lid, 0.05, (0, 0.83, 0))
    plate('Window', outline(2.22, 1.40, 0.09), 0.03, dark, lid, 0.01, (0, 0.83, 0.066))
    honey = clay('Prompt', HONEY, rough=0.3, coat=0.4, glow=0.45)
    tube('Prompt', [(-0.86, 1.18, 0.11), (-0.68, 1.04, 0.11), (-0.86, 0.90, 0.11)], 0.042, honey, lid, order=2)
    plate('Cursor', outline(0.13, 0.25, 0.03), 0.05, clay('Cursor', CREAM, glow=0.6), lid, 0.015, (-0.40, 1.04, 0.10))
    for y, w, col in ((0.66, 1.30, WAX), (0.44, 0.86, LEAF)):
        plate('Line', outline(w, 0.085, 0.04), 0.035, clay('Line', col, rough=0.4, glow=0.3), lid, 0.014, (-0.92 + w / 2, y, 0.095))
    plate('Base', outline(2.56, 1.50, 0.18), 0.15, shell, turn, 0.055, (0, -0.60, 0.36), (-90, 0, 0))
    key = clay('Key', WOOD, rough=0.5, coat=0.2)
    for row in range(3):
        for k in range(9):
            plate('Key', outline(0.19, 0.16, 0.045), 0.05, key, turn, 0.018, (-0.92 + 0.23 * k, -0.515, 0.02 + 0.21 * row), (-90, 0, 0))
    plate('Touch', outline(0.72, 0.34, 0.07), 0.02, clay('Touch', '#E9D6B4', rough=0.35), turn, 0.008, (0, -0.522, 0.82), (-90, 0, 0))


def build_padlock():
    """Honey behind a lock: only your own phone gets in."""
    turn = pivot('Turn', rot=(-6, 24, 0))
    gold = clay('Shackle', GOLD, rough=0.18, coat=0.5, metal=0.8)
    arch = [(-0.52, -0.25, 0), (-0.52, 0.50, 0)] + [(-0.52 * math.cos(math.pi * i / 12), 0.58 + 0.52 * math.sin(math.pi * i / 12), 0) for i in range(13)] + [(0.52, 0.50, 0), (0.52, -0.25, 0)]
    tube('Shackle', arch, 0.125, gold, turn)
    plate('Body', hexagon(1.04, 0.28), 0.62, clay('Wax', WAX, rough=0.34, coat=0.5, sss=0.2), turn, 0.17, (0, -0.42, 0))
    plate('Plate', hexagon(0.70, 0.28), 0.10, clay('Honey', HONEY, rough=0.08, coat=1.0, sss=0.3, glow=0.06), turn, 0.045, (0, -0.42, 0.31))
    dark = clay('Keyhole', CHOC, rough=0.6)
    ball('Keyhole', (0, -0.32, 0.365), (0.15, 0.15, 0.03), dark, turn)
    plate('Keyhole slot', [(-0.055, 0.0), (-0.105, -0.36), (0.105, -0.36), (0.055, 0.0)], 0.05, dark, turn, 0.02, (0, -0.36, 0.365))


def build_question():
    """What an agent asks."""
    turn = pivot('Turn', rot=(-6, -20, 4))
    body = clay('Bubble', CORAL, rough=0.36, coat=0.45, sss=0.12)
    plate('Bubble', outline(2.30, 1.80, 0.62, 20), 0.52, body, turn, 0.19, (0, 0.22, 0))
    tail = [(-0.34, 0.30), (-0.50, -0.34)] + [(-0.42 + 0.10 * math.cos(math.radians(a)), -0.40 + 0.10 * math.sin(math.radians(a))) for a in range(200, 331, 13)] + [(0.40, 0.30)]
    plate('Tail', tail, 0.40, body, turn, 0.10, (-0.40, -0.72, 0))
    white = clay('Mark', CREAM, rough=0.35, coat=0.4, glow=0.08)
    hook = [(-0.33, 0.52), (-0.32, 0.76), (0.0, 0.88), (0.34, 0.74), (0.34, 0.46), (0.10, 0.28), (0.0, 0.14), (0.0, -0.06)]
    tube('Mark', [(x, y, 0.32) for x, y in hook], 0.115, white, turn)
    ball('Dot', (0, -0.33, 0.32), (0.135,) * 3, white, turn)


def build_bell():
    """The queen calls."""
    turn = pivot('Turn', rot=(-10, 0, -14))
    honey, gold = clay('Honey', '#F9A51A', rough=0.14, coat=0.9, sss=0.25), clay('Gold', GOLD, rough=0.2, coat=0.5, metal=0.75)
    prof = [(0.02, 1.02), (0.22, 1.00), (0.40, 0.90), (0.52, 0.72), (0.58, 0.44), (0.64, 0.10), (0.74, -0.24), (0.92, -0.52), (1.02, -0.66),
            (1.00, -0.76), (0.90, -0.78), (0.78, -0.66), (0.60, -0.30), (0.02, -0.20)]
    around, verts = 96, []
    for r, y in prof:
        verts += [(r * math.cos(TAU * k / around), y, r * math.sin(TAU * k / around)) for k in range(around)]
    faces = [(i * around + k, (i + 1) * around + k, (i + 1) * around + (k + 1) % around, i * around + (k + 1) % around)[::-1]
             for i in range(len(prof) - 1) for k in range(around)]
    shell = put('Bell', mesh('Bell', verts, faces), honey, turn)
    sub = shell.modifiers.new('Smooth', 'SUBSURF')
    sub.levels = sub.render_levels = 2
    tube('Ring', [(0.17 * math.cos(TAU * i / 24), 1.16 + 0.17 * math.sin(TAU * i / 24), 0) for i in range(24)], 0.065, gold, turn, cyclic=True)
    tube('Band', [(0.735 * math.cos(TAU * i / 48), -0.20, 0.735 * math.sin(TAU * i / 48)) for i in range(48)], 0.045, gold, turn, cyclic=True)
    ball('Clapper', (0, -0.94, 0.10), (0.24,) * 3, clay('Clapper', CHOC, rough=0.4, coat=0.3), turn)


def build_house():
    """At home: over your own Wi-Fi."""
    turn = pivot('Turn', rot=(16, -32, 0))
    wall, roof, wood = clay('Wall', CREAM, rough=0.5, coat=0.15), clay('Roof', HONEY, rough=0.16, coat=0.8, sss=0.2), clay('Door', WOOD, rough=0.5, coat=0.2)
    plate('Walls', [(-0.80, -0.95), (0.80, -0.95), (0.80, 0.18), (0.0, 0.86), (-0.80, 0.18)], 1.30, wall, turn, 0.06)
    for side in (-1, 1):
        plate('Roof', outline(1.32, 1.66, 0.10), 0.19, roof, turn, 0.075, (0.49 * side, 0.61, 0), (90, 0, -40.4 * side))
    plate('Door', outline(0.42, 0.72, 0.20), 0.08, wood, turn, 0.03, (0.0, -0.60, 0.66))
    ball('Knob', (0.12, -0.62, 0.715), (0.035,) * 3, clay('Knob', GOLD, rough=0.2, metal=0.8), turn, seg=24)
    light = clay('Window', WAX, rough=0.25, coat=0.6, glow=0.5)
    plate('Window', hexagon(0.19), 0.06, light, turn, 0.02, (0, 0.20, 0.66))
    plate('Side window', hexagon(0.24), 0.06, light, turn, 0.02, (0.81, -0.35, 0.0), (0, 90, 0))
    plate('Chimney', outline(0.26, 0.60, 0.05), 0.26, wood, turn, 0.04, (0.42, 0.98, -0.25))


def build_note():
    """Sounds and music."""
    turn = pivot('Turn', rot=(-6, 22, 6))
    honey = clay('Honey', HONEY, rough=0.12, coat=0.95, sss=0.3, glow=0.05)
    for x, y in ((-0.72, -0.84), (0.58, -0.60)):
        head = ball('Head', (x, y, 0), (0.45, 0.33, 0.29), honey, turn)
        head.rotation_euler = (0, 0, math.radians(20))
    tube('Stem', [(-0.38, -0.80, 0), (-0.38, 0.86, 0)], 0.075, honey, turn, order=2)
    tube('Stem', [(0.92, -0.56, 0), (0.92, 1.10, 0)], 0.075, honey, turn, order=2)
    plate('Beam', [(-0.44, 0.58), (1.02, 0.82), (1.02, 1.20), (-0.44, 0.96)], 0.25, honey, turn, 0.085)


def build_stop():
    """Stop what she is doing."""
    turn = pivot('Turn', rot=(-6, -22, 0))
    plate('Sign', hexagon(1.25, 0.24, turn=0), 0.36, clay('Coral', CORAL, rough=0.32, coat=0.55, sss=0.1), turn, 0.13)
    plate('Rim', hexagon(1.02, 0.24, turn=0), 0.08, clay('Rim', CREAM, rough=0.35, coat=0.4), turn, 0.03, (0, 0, 0.18))
    plate('Field', hexagon(0.93, 0.24, turn=0), 0.08, clay('Field', '#D94527', rough=0.3, coat=0.6), turn, 0.03, (0, 0, 0.205))
    plate('Square', outline(0.76, 0.76, 0.15), 0.16, clay('Square', CREAM, rough=0.3, coat=0.5, glow=0.08), turn, 0.055, (0, 0, 0.28))


OBJECTS = {
    'phone': (build_phone, 3.1, (0, 0)), 'computer': (build_computer, 3.3, (0, -0.02)), 'padlock': (build_padlock, 3.1, (0, -0.10)),
    'question': (build_question, 3.1, (0, -0.10)), 'bell': (build_bell, 2.9, (0, 0.12)), 'house': (build_house, 3.1, (0, 0.10)),
    'note': (build_note, 3.0, (0.1, 0.06)), 'stop': (build_stop, 3.0, (0, 0)),
}


def main():
    argv = sys.argv[sys.argv.index('--') + 1:]
    out, opt = argv[0], argv[1:]

    def value(key, default):
        return opt[opt.index(key) + 1] if key in opt else default
    os.makedirs(out, exist_ok=True)
    for name in value('--only', ','.join(OBJECTS)).split(','):
        build, scale, center = OBJECTS[name]
        setup_scene(int(value('--size', 1024)), int(value('--samples', 128)), scale, center)
        build()
        bpy.context.scene.render.filepath = os.path.join(out, name + '.png')
        bpy.ops.render.render(write_still=True)
        print('RENDERED', name, flush=True)


if __name__ == '__main__':
    main()
