# The celebration: an agent has finished. The four workers dance in a ring around their queen (bees have such a dance, the
# round dance), and fireworks in the colours of honey, wax and flowers open behind them; the last one opens as a honeycomb.
# The same characters as in bees.py, modelled and rendered from code.
#
# Run:  blender -b --factory-startup -P dance.py -- OUT_DIR --pass bees|sky [--width 864] [--samples 48] [--frames 0,36,72]
# Then: film.py puts the two passes together, film.swift writes the film with transparency.
import math
import os
import sys

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import bpy
from mathutils import Vector

import bees as B

FPS, FRAMES = 30, 96                                                # 3.2 seconds, the length of dance.m4a
TALL, WIDE = 11.5, 9.2                                              # what the camera sees, in the units of a bee
BEAT = 0.45                                                         # the strong notes of dance.m4a: 0.04, 0.49, 0.94, 1.39
FLOOR = -1.75                                                       # the middle of the ring
KINDS = ('scout', 'builder', 'rover', 'veteran')


def ease(a, b, t):
    return B.step(a, b, t)


# ---------------------------------------------------------------------------------------------- the dancers
def build_dancer(who):
    """A worker who faces the person, both arms up. Every part that moves hangs on a pivot of its own."""
    me = B.WORKERS[who]
    yaw, face = 54, 34
    root = B.pivot('Root')
    hop = B.pivot('Hop', root)
    turn = B.pivot('Turn', hop, rot=(0, -yaw, 0))
    body = B.pivot('Body', turn, rot=(0, 0, 24))
    tail = B.abdomen(body, (-0.18, 0.02, 0), 52, 1.66, 0.50, me['bands'], *me['tone'])
    B.fur('Fur', body, (0.08, 0.10, 0), 0.45, 620, 0.20, *me['fur'])
    neck = B.pivot('Neck', turn, body.matrix_basis @ Vector((0.70, 0.20, 0)))
    lid = (min(0.92, me['lid'][0] + 0.18), *me['lid'][1:])
    h = B.head(neck, (0, 0, 0), 0.41, face, me['tone'], lid, chin=5, gaze=0.0, brow=me['brow'])
    B.antennae(h, 0.41, face, me['ant'][0], me['ant'][1])
    dark = B.clay('Leg', B.CHOC, rough=0.5)
    arms = []
    for shoulder, elbow, hand in (((0.40, -0.10, 0.80), (0.42, 0.02, 0.12), (0.62, 0.52, 0.12)),
                                  ((-0.08, -0.16, 0.80), (-0.44, 0.04, 0.10), (-0.66, 0.52, 0.10))):
        arm = B.pivot('Arm', hop, shoulder)
        B.leg(arm, (0, 0, 0), elbow, hand, 0.042, dark)
        B.ball('Hand', hand, (0.066,) * 3, dark, arm, seg=32)
        arms.append(arm)
    legs = []
    for side in (1, -1):
        hip = B.pivot('Hip', body, (-0.02, -0.30, 0.24 * side))
        B.leg(hip, (0, 0, 0), (-0.08, -0.32, 0.10 * side), (0.12, -0.56, 0.04 * side), 0.038, dark)
        legs.append(hip)
    # A bandage moves with its leg, every other mark with the body.
    me['mark'](dict(body=legs[0] if who == 'veteran' else body, head=h, r=0.41, face=face, shin=((-0.08, -0.32, 0.10), (0.12, -0.56, 0.04))))
    wings = []
    for i, (ln, wd, lean, opened) in enumerate(((1.56, 0.50, 34, 52), (1.16, 0.38, 62, 60))):
        for side in (1, -1):
            nicks = me.get('nicks', ()) if i == 0 and side == 1 else ()
            wings.append((B.wing('Wing', body, (0.04 - 0.16 * i, 0.44, 0.14 * side), ln, wd, lean, opened, side, nicks), lean, opened, side))
    return dict(root=root, hop=hop, turn=turn, body=body, tail=tail, neck=neck, arms=arms, legs=legs, wings=wings)


def build_dancing_queen():
    before = set(bpy.data.objects)
    wings = B.build_queen()
    new = [o for o in bpy.data.objects if o not in before]
    root = B.pivot('QueenRoot')
    hop = B.pivot('QueenHop', root)
    for o in new:
        if o.parent is None:
            o.parent = hop
    head = next(o for o in new if o.name.startswith('Head'))
    tail = next(o for o in new if o.name.startswith('Tail'))
    return dict(root=root, hop=hop, head=head, tail=tail, wings=wings)


def rad(*degrees):
    return tuple(math.radians(d) for d in degrees)


def key(o, frame, **values):
    for what, value in values.items():
        setattr(o, what, value)
        o.keyframe_insert(what, frame=frame)


def flap(wings, frame, phase, reach):
    s = math.sin(B.TAU * (frame / 5 + phase))
    for hinge, lean, opened, side in wings:
        key(hinge, frame, rotation_euler=(math.radians(opened + reach * s) * side, 0, math.radians(lean - 8 * s)))


def dance(dancers, queen):
    for f in range(-1, FRAMES + 2):
        t = f / FPS
        swing = math.sin(math.pi * (t - 0.04) / BEAT)                        # left on one beat, right on the next
        lift = abs(swing)
        come, go = ease(-0.1, 0.50, t), ease(2.72, 3.2, t)
        last = ease(1.72, 1.90, t)                                  # the last pose: arms up, a jump
        leap = math.sin(math.pi * min(1, max(0, (t - 1.76) / 0.55)))
        for i, bee in enumerate(dancers):
            way = -1 if i % 2 else 1
            angle = math.radians(45 + 90 * i) + B.TAU * 0.75 * ease(-0.3, 1.95, t)
            near = math.cos(angle)                                  # 1 = in front of the queen, -1 = behind her
            wide = 1 + 1.5 * (1 - come) + 0.32 * last + 1.7 * go     # in the last pose nobody stands behind the queen
            size = (0.98 + 0.10 * near) * (0.35 + 0.65 * come) * (1 - 0.45 * go)
            at = (2.80 * math.sin(angle) * wide, FLOOR - 1.75 * near * (wide - 0.22 * last) + 5.0 * go * (0.6 + 0.4 * way) - 2.5 * (1 - come), 2.6 * near)
            key(bee['root'], f, location=at, scale=(size,) * 3)
            key(bee['hop'], f, location=(0, 0.30 * lift * (1 - last) + 0.75 * leap, 0), rotation_euler=rad(0, 0, 9 * swing * way * (1 - 0.6 * last)),
                scale=(1.0 + 0.05 * (1 - lift), 0.95 + 0.07 * lift, 1.0))
            key(bee['turn'], f, rotation_euler=rad(0, -54 + 17 * swing * way, 0))
            wag = math.sin(B.TAU * t / BEAT * 1.5 + i)              # the waggle: three times for two beats
            key(bee['tail'], f, rotation_euler=rad(0, 15 * wag, 52 + 13 * wag))
            key(bee['neck'], f, rotation_euler=rad(0, 0, -8 * swing * way))
            for k, arm in enumerate(bee['arms']):
                out = 1 if k == 0 else -1
                key(arm, f, rotation_euler=rad(0, 0, (-10 + 24 * swing * way) * (1 - last) * out + 14 * out * last * (1 + 0.4 * math.sin(16 * t))))
            for k, hip in enumerate(bee['legs']):
                key(hip, f, rotation_euler=rad(0, 0, 20 * swing * (1 if k else -1)))
            flap(bee['wings'], f, i * 0.23, 18)
        up = ease(-0.1, 0.45, t)
        key(queen['root'], f, location=(0.35, FLOOR + 0.35 - 6.5 * (1 - up) + 7.5 * go, 0), scale=(1.12 * (1 - 0.35 * go),) * 3)
        key(queen['hop'], f, location=(0, 0.13 * lift + 0.45 * leap, 0), rotation_euler=rad(0, 0, 4.5 * swing))
        key(queen['head'], f, rotation_euler=rad(0, 0, 7 - 5 * swing))
        key(queen['tail'], f, rotation_euler=rad(0, 5 * swing, 46 + 5 * swing))
        flap(queen['wings'], f, 0.5, 9)


# ---------------------------------------------------------------------------------------------- the fireworks
GOLD, HONEY, CREAM, VIOLET, TEAL = '#FFC23A', '#FF9A0A', '#FFE9B0', '#A98BFA', '#2FC4BE'
# when, where, how wide, how many, two colours, shape
# The three that sound are at 0.95, 1.39 and 1.85; the small ones between them are only for the eye.
BURSTS = [(0.95, (-2.5, 3.0), 1.95, 170, GOLD, HONEY, 'ball'), (1.20, (0.0, 4.4), 1.20, 90, TEAL, CREAM, 'ball'),
          (1.39, (2.5, 3.2), 1.95, 170, VIOLET, CREAM, 'ball'), (1.85, (0.0, 3.1), 2.45, 0, GOLD, HONEY, 'comb'),
          (2.05, (-3.4, 1.5), 1.10, 90, VIOLET, CREAM, 'ball'), (2.15, (3.5, 1.4), 1.10, 90, TEAL, GOLD, 'ball')]
LIFE = 1.20


def directions(shape, count):
    if shape == 'comb':
        out = []
        small = 0.36                                                # seven cells: one in the middle, six around it
        centres = [(0, 0)] + [(small * math.sqrt(3) * math.cos(math.radians(60 * k)), small * math.sqrt(3) * math.sin(math.radians(60 * k))) for k in range(6)]
        for cx, cy in centres:
            for k in range(6):
                a, b = math.radians(30 + 60 * k), math.radians(90 + 60 * k)
                for j in range(5):
                    q = j / 5
                    out.append(Vector((cx + small * ((1 - q) * math.cos(a) + q * math.cos(b)), cy + small * ((1 - q) * math.sin(a) + q * math.sin(b)), 0)))
        return out
    out = []
    for i in range(count):
        y = 1 - 2 * (i + 0.5) / count
        a = i * 2.399963
        r = math.sqrt(1 - y * y)
        v = Vector((r * math.cos(a), y, r * math.sin(a)))
        out.append(v * (1.0 if i % 3 else 0.62))
    return out


def sparks(t):
    """Everything that shines at the time t: [(head, tail, radius, colour at the head, colour at the tail)]."""
    out = []
    for when, (x, y), wide, count, one, two, shape in BURSTS:
        rise = (t - when) / 0.50 + 1                                # half a second on the way up
        if 0 < rise < 1:
            def path(q, x=x, y=y):
                return Vector((x * (0.55 + 0.45 * q) + 0.05 * math.sin(20 * q), -6 + (y + 6) * (1 - (1 - q) ** 1.8), -4))
            out.append((path(rise), path(max(0, rise - 0.16)), 0.055, B.lin('#FFF6DC'), B.lin(HONEY)))
        age = t - when
        if not 0 <= age < (LIFE if shape != 'comb' else 1.40):
            continue
        # A honeycomb stands for a moment before it falls, so that it can be read.
        fall = 0.55 if shape != 'comb' else 0.22

        def place(d, a, x=x, y=y, wide=wide, fall=fall, shape=shape):
            far = 1 - math.exp(-(6.5 if shape == 'comb' else 4.4) * a)
            return Vector((x, y, -4)) + d * wide * far - Vector((0, fall * a * a, 0))
        for i, d in enumerate(directions(shape, count)):
            wild = math.sin(i * 12.9898 + when * 7) * 43758.5453
            wild -= math.floor(wild)
            life = LIFE * (0.66 + 0.34 * wild) if shape != 'comb' else 1.30 + 0.10 * wild
            left = 1 - age / life
            if left <= 0:
                continue
            twinkle = 1 if left > 0.45 else 0.55 + 0.45 * math.sin(40 * t + 9 * i)
            size = (0.050 if shape == 'comb' else 0.044) * min(1, left * (2.2 if shape != 'comb' else 3.6)) * twinkle * (0.8 + 0.4 * wild)
            tone = B.lin(one if i % 3 else two)
            hot = B.mix(tone, B.lin('#FFF3D0'), 0.8 * max(0, 1 - age / 0.25))
            trail = 0.24 if shape != 'comb' else 0.07
            out.append((place(d, age), place(d, max(0, age - trail)), size, hot, tone))
        if age < 0.14:                                              # the flash
            out.append((Vector((x, y, -4)), Vector((x, y, -4)), 0.20 * (1 - age / 0.14) + 0.03, B.lin('#FFF3D0'), B.lin('#FFF3D0')))
    return out


def sky_mesh(t):
    """Each spark is a drop: a round head and a tail that runs out along its way."""
    verts, faces, cols, around = [], [], [], 8
    for head, tail, r, hot, tone in sparks(t):
        d = head - tail
        long = d.length
        d = d.normalized() if long > 1e-4 else Vector((0, 1, 0))
        u = d.orthogonal().normalized()
        w = d.cross(u)
        first = len(verts)
        shape = [(r * math.sin(math.radians(e)), r * math.cos(math.radians(e)), 0.0) for e in (78, 50, 24, 0)]
        shape += [(-(long + r) * q, r * (1 - q) ** 0.8 * 0.9, q) for q in (0.2, 0.45, 0.7, 0.92)]
        for ahead, thick, back in shape:
            for k in range(around):
                a = B.TAU * k / around
                verts.append(head + d * ahead + (u * math.cos(a) + w * math.sin(a)) * thick)
                cols.append(B.mix(hot, tone, back * 1.6))
        faces += [(first + a, first + b, first + c, first + e) for a, b, c, e in B.grid_faces(len(shape), around)]
        verts.append(head + d * r)
        cols.append(hot)
        faces += [(first + (k + 1) % around, first + k, len(verts) - 1) for k in range(around)]
    return B.mesh('Sky', verts, faces, cols) if verts else None


def light_material():
    m = bpy.data.materials.new('Light')
    m.use_nodes = True
    nt = m.node_tree
    nt.nodes.clear()
    a, e, o = (nt.nodes.new(k) for k in ('ShaderNodeAttribute', 'ShaderNodeEmission', 'ShaderNodeOutputMaterial'))
    a.attribute_name = 'Col'
    nt.links.new(a.outputs['Color'], e.inputs['Color'])
    nt.links.new(e.outputs['Emission'], o.inputs['Surface'])
    return m


# ---------------------------------------------------------------------------------------------- render
def main():
    argv = sys.argv[sys.argv.index('--') + 1:]
    out, opt = argv[0], argv[1:]

    def value(name, default):
        return opt[opt.index(name) + 1] if name in opt else default
    what, width, samples = value('--pass', 'bees'), int(value('--width', 864)), int(value('--samples', 48))
    frames = [int(f) for f in value('--frames', '').split(',') if f] or list(range(FRAMES))
    folder = os.path.join(out, what)
    os.makedirs(folder, exist_ok=True)

    sc = B.setup_scene(width, samples if what == 'bees' else 8, TALL)
    sc.render.resolution_x, sc.render.resolution_y = width, round(width * TALL / WIDE)
    sc.render.fps = FPS
    big = 2.6                                                       # the lamps of one bee, moved back for a whole ring
    for o in sc.objects:
        if o.type == 'LIGHT':
            o.location *= big
            o.data.size *= big
            o.data.energy *= big * big
    if what == 'bees':
        sc.render.use_persistent_data = True
        dance([build_dancer(k) for k in KINDS], build_dancing_queen())
        sc.render.use_motion_blur, sc.render.motion_blur_shutter = True, 0.40
    else:
        sc.cycles.use_denoising = False
        shine = light_material()
        sky = B.put('Sky', B.mesh('Empty', [(0, 0, -50)], []), shine)
    for f in frames:
        name = os.path.join(folder, f'{f:03d}.png')
        if os.path.exists(name):                                    # a render that was stopped goes on where it was
            continue
        if what == 'sky':
            old, new = sky.data, sky_mesh(f / FPS) or B.mesh('Empty', [(0, 0, -50)], [])
            new.materials.append(shine)
            sky.data = new
            bpy.data.meshes.remove(old)
        sc.frame_set(f)
        sc.render.filepath = name
        bpy.ops.render.render(write_still=True)
        print('RENDERED', what, f, flush=True)


if __name__ == '__main__':
    main()
