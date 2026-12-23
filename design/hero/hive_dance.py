# The hive at work, as one loop for the READMEs: workers fly out and home, one does the waggle dance, the queen looks on.
# The same figures as in the app, built by ../bees/bees.py; only their places and their wings move here.
#
# Run:  blender -b --factory-startup -P hive_dance.py -- OUT_DIR [--size 1200x480] [--frames 96] [--samples 24] [--dance] [--cycles] [--test]
import math
import os
import sys

import bpy
from mathutils import Vector

HERE = os.path.dirname(os.path.abspath(__file__))
BEES = os.path.join(HERE, '..', 'bees', 'bees.py')
source = open(BEES).read()
exec(compile(source[: source.rindex('\nmain()')], BEES, 'exec'))   # every builder of bees.py, without its own main()

argv = sys.argv[sys.argv.index('--') + 1:]
OUT, opt = argv[0], argv[1:]


def value(key, default):
    return opt[opt.index(key) + 1] if key in opt else default


W, H = (int(v) for v in value('--size', '1200x480').split('x'))
FRAMES = int(value('--frames', '96'))
SAMPLES = int(value('--samples', '24'))
TEST = '--test' in opt
BEAT = 3                          # frames for one wing beat: a bee's wings are a blur


def grouped(name, build):
    """Builds one figure and puts all of it under one empty, so the whole figure can fly."""
    before = set(bpy.data.objects)
    result = build()
    root = bpy.data.objects.new(name, None)
    bpy.context.scene.collection.objects.link(root)
    for o in set(bpy.data.objects) - before:
        if o is not root and o.parent is None:
            o.parent = root
    return root, result


def beat_wings(hinges, phase=0.0, reach=30, sway=8):
    for f in range(0, FRAMES + 2):
        s = math.sin(TAU * (f / BEAT + phase))
        for hinge, lean, opened, side in hinges:
            hinge.rotation_euler = (math.radians(opened + reach * s) * side, 0, math.radians(lean - sway * s))
            hinge.keyframe_insert('rotation_euler', frame=f)


def fly(root, path, size, tilt=0.0):
    """path(t) -> (x, y), t in [0, 1) for one loop. The bee faces where she flies, and leans a little into it."""
    for f in range(0, FRAMES + 2):
        t = (f % FRAMES) / FRAMES
        x, y = path(t)
        nx, ny = path((t + 0.004) % 1.0)
        dx, dy = nx - x, ny - y
        face = 1 if dx >= 0 else -1
        root.location = (x, y, 0.5)
        root.scale = (size * face, size, size)
        root.rotation_euler = (0, 0, math.atan2(dy, abs(dx) + 1e-6) * face * 0.7 + tilt)
        root.keyframe_insert('location', frame=f)
        root.keyframe_insert('scale', frame=f)
        root.keyframe_insert('rotation_euler', frame=f)


def smooth(t):
    return t * t * (3 - 2 * t)


# ------------------------------------------------------------------------------------------------- the paths, all loops
GATE = (-2.55, -1.05)


def out_and_home(t):
    """Out of the gate, a wide round over the meadow, and home again."""
    a = TAU * t
    # Leaves the gate at t = 0 and is back at t = 1: a loop that goes out to the right and comes home over the dome.
    return (GATE[0] + 2.2 * (1 - math.cos(a)) / 2 * 1.6 + 0.25 * math.sin(a), GATE[1] + 1.15 * math.sin(a) + 0.2 * (1 - math.cos(a)))


def far_round(t):
    a = TAU * t + 2.2
    return (0.2 + 2.6 * math.cos(a), -0.05 + 0.45 * math.sin(2 * a))


def to_the_flowers(t):
    a = TAU * t
    return (3.85 + 0.6 * math.cos(a), -0.95 + 0.25 * math.sin(2 * a))


DANCE = (1.65, -0.95)


def waggle(t):
    """The waggle dance: a straight run that wiggles, a loop back on one side, the run again, a loop on the other side."""
    run, cx, cy, r = 0.95, DANCE[0], DANCE[1], 0.36
    q, half = (t * 2) % 1.0, int(t * 2)
    side = 1 if half == 0 else -1
    if q < 0.5:                                                   # the waggle run, to the right and up
        u = q / 0.5
        x = cx - run / 2 + run * u
        y = cy + 0.10 * math.sin(TAU * u * 7) + 0.18 * (u - 0.5)
        return (x, y)
    u = (q - 0.5) / 0.5                                           # back round, in a half circle
    a = math.pi * smooth(u)
    return (cx + run / 2 * math.cos(a), cy + side * r * math.sin(a) + 0.18 * (0.5 - u) * 0)


def main():
    close = '--dance' in opt   # only the dancer on her comb, close
    sc = setup_scene(max(W, H), SAMPLES, 2.6 if close else 9.0, (DANCE[0], DANCE[1] - 0.05) if close else (0.4, -0.1))
    sc.render.resolution_x, sc.render.resolution_y = W, H
    sc.render.film_transparent = True   # the ground and the words are laid under it afterwards
    sc.world.node_tree.nodes['Background'].inputs['Color'].default_value = lin('#FBF1DC')
    sc.world.node_tree.nodes['Background'].inputs['Strength'].default_value = 0.9
    if '--cycles' not in opt:
        for engine in ('BLENDER_EEVEE', 'BLENDER_EEVEE_NEXT'):
            try:
                sc.render.engine = engine
                break
            except TypeError:
                continue
        sc.eevee.taa_render_samples = SAMPLES
    sc.render.use_motion_blur = True
    sc.render.motion_blur_shutter = 0.5
    sc.frame_start, sc.frame_end = 0, FRAMES - 1
    sc.render.fps = 24

    hive, _ = grouped('Hive', lambda: build_hive('front'))
    hive.location, hive.scale = (-2.55, -0.35, -1.0), (0.8, 0.8, 0.8)
    queen, wings = grouped('Queen', build_queen)
    queen.location, queen.scale = (-1.25, 0.75, 1.2), (0.30, 0.30, 0.30)
    beat_wings(wings, reach=6, sway=2)                            # she only stirs her wings
    for i, (x, petals, petal, turn) in enumerate(((3.35, 8, '#FFF7E6', 0), (3.95, 5, '#A98BFA', 18), (4.5, 8, '#FFF7E6', 30))):
        flower, _ = grouped(f'Flower{i}', lambda petals=petals, petal=petal, turn=turn: build_flower(petals=petals, petal=petal, turn_by=turn))
        flower.location, flower.scale = (x, -1.62 + 0.06 * i, -0.5), (0.30, 0.30, 0.30)

    trips = (('scout', out_and_home, 0.0), ('rover', far_round, 0.33), ('builder', waggle, 0.6), ('veteran', to_the_flowers, 0.15))
    for who, path, phase in trips:
        root, wings = grouped(who, lambda who=who: build_worker(who))
        beat_wings(wings, phase)
        fly(root, path, 0.21 if who != 'builder' else 0.23)

    # A piece of comb under the dancer: she dances on the wax, as bees do.
    comb = clay('Comb', '#D9A85A', rough=0.7, alpha=0.75)
    for q in range(-2, 3):
        for rr in range(-1, 2):
            x = DANCE[0] + 0.30 * (q + (rr % 2) * 0.5); y = DANCE[1] - 0.05 + 0.26 * rr
            if abs(q + (rr % 2) * 0.5) > 2.1: continue
            pts = [Vector((x + 0.15 * math.cos(math.radians(30 + 60 * k)), y + 0.15 * math.sin(math.radians(30 + 60 * k)), -0.7)) for k in range(6)]
            tube('Cell', pts, 0.022, comb, cyclic=True, order=2)
    # The figure of the dance, drawn lightly on the wax where she dances.
    pts = [Vector((*waggle(i / 160), -0.4)) for i in range(160)]
    tube('Dance', pts, 0.012, clay('Trail', '#E8A33A', alpha=0.55, glow=0.4), cyclic=True)

    os.makedirs(OUT, exist_ok=True)
    frames = [0, FRAMES // 3] if TEST else range(FRAMES)
    for f in frames:
        sc.frame_set(f)
        sc.render.filepath = os.path.join(OUT, f'f{f:03d}.png')
        bpy.ops.render.render(write_still=True)
        print('FRAME', f, flush=True)


main()
