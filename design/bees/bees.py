# The KOVAN app's characters, modelled and rendered from code: four workers, the queen, the hive, a honey cell, flowers.
# Real bee anatomy (furry thorax, waist, pointed abdomen) with large, live eyes. The queen is warm and kind; each worker is
# a person of her own. Soft clay under one warm key light. No image, texture or model file goes in.
#
# Run:  blender -b --factory-startup -P bees.py -- OUT_DIR [--only scout,rover,builder,veteran,call,queen,load,hive,cell,flower,portrait]
#                                          [--size 1024] [--samples 128] [--poses-only] [--quick]
import math
import os
import sys

import bmesh
import bpy
from mathutils import Matrix, Vector

CHOC, WING, WING_EDGE = '#3B2212', '#DDE6F2', '#8FA3C0'
GOLD, STRAW, WOOD = '#F0B73A', '#EFA52C', '#8A5427'
AMBER = '#F0830A'
TAU = 2 * math.pi


# ---------------------------------------------------------------------------------------------- scene and materials
def lin(h):
    c = [int(h.lstrip('#')[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    return tuple(x / 12.92 if x <= 0.04045 else ((x + 0.055) / 1.055) ** 2.4 for x in c) + (1.0,)


def mix(a, b, t):
    t = max(0.0, min(1.0, t))
    return tuple(x + (y - x) * t for x, y in zip(a, b))


def step(a, b, x):
    t = max(0.0, min(1.0, (x - a) / (b - a)))
    return t * t * (3 - 2 * t)


def setup_scene(size, samples, scale, center=(0, 0)):
    """Looks straight down -Z: image right is +X, image up is +Y, towards the viewer is +Z."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    sc = bpy.context.scene
    sc.render.engine = 'CYCLES'
    prefs = bpy.context.preferences.addons['cycles'].preferences
    sc.cycles.device = 'CPU'
    for kind in ('OPTIX', 'CUDA', 'METAL'):
        try:
            prefs.compute_device_type = kind
            prefs.get_devices()
        except TypeError:
            continue
        if any(d.type == kind for d in prefs.devices):
            for d in prefs.devices:
                d.use = d.type != 'CPU'
            sc.cycles.device = 'GPU'
            break
    sc.cycles.samples = samples
    sc.cycles.use_denoising = True
    sc.render.resolution_x = sc.render.resolution_y = size
    sc.render.film_transparent = True
    sc.render.image_settings.file_format = 'PNG'
    sc.render.image_settings.color_mode = 'RGBA'
    sc.view_settings.view_transform = 'Standard'

    sc.world = bpy.data.worlds.new('World')
    sc.world.use_nodes = True
    bg = sc.world.node_tree.nodes['Background']
    bg.inputs['Color'].default_value = (1, 1, 1, 1)
    bg.inputs['Strength'].default_value = 0.46

    cam = bpy.data.cameras.new('Cam')
    cam.type = 'ORTHO'
    cam.ortho_scale = scale
    co = bpy.data.objects.new('Cam', cam)
    co.location = (center[0], center[1], 12)
    sc.collection.objects.link(co)
    sc.camera = co

    def area(name, loc, width, power, color=(1, 1, 1)):
        ld = bpy.data.lights.new(name, 'AREA')
        ld.size, ld.energy, ld.color = width, power, color
        lo = bpy.data.objects.new(name, ld)
        lo.location = loc
        lo.rotation_euler = (-Vector(loc).normalized()).to_track_quat('-Z', 'Y').to_euler()
        sc.collection.objects.link(lo)

    area('Key', (-2.5, 2.8, 5.0), 4.0, 350, (1.0, 0.97, 0.92))
    area('Fill', (3.0, -2.0, 4.0), 5.0, 120)
    # From behind and above: a thin light edge that lifts the figure off a dark background.
    area('Rim', (1.5, 4.0, -3.0), 3.0, 170, (1.0, 0.93, 0.82))
    return sc


def clay(name, hexcol=None, rough=0.48, coat=0.12, alpha=1.0, glow=0.0, sss=0.0, metal=0.0, trans=0.0):
    """Soft clay. Without a colour it takes the mesh's own 'Col' attribute."""
    m = bpy.data.materials.new(name)
    m.use_nodes = True
    nt = m.node_tree
    p = nt.nodes['Principled BSDF']
    if hexcol:
        p.inputs['Base Color'].default_value = lin(hexcol)
    else:
        a = nt.nodes.new('ShaderNodeAttribute')
        a.attribute_name = 'Col'
        nt.links.new(a.outputs['Color'], p.inputs['Base Color'])
    p.inputs['Roughness'].default_value = rough
    p.inputs['Coat Weight'].default_value = coat
    p.inputs['Alpha'].default_value = alpha
    p.inputs['Metallic'].default_value = metal
    p.inputs['Transmission Weight'].default_value = trans
    if sss:
        p.inputs['Subsurface Weight'].default_value = sss
        p.inputs['Subsurface Radius'].default_value = (0.4, 0.2, 0.08)
        p.inputs['Subsurface Scale'].default_value = 0.12
    if glow:
        p.inputs['Emission Color'].default_value = lin(hexcol or '#FFFFFF')
        p.inputs['Emission Strength'].default_value = glow
    return m


# ---------------------------------------------------------------------------------------------- shapes
def put(name, data, mat=None, parent=None):
    o = bpy.data.objects.new(name, data)
    bpy.context.scene.collection.objects.link(o)
    if mat:
        data.materials.append(mat)
    if parent:
        o.parent = parent
    return o


def pivot(name, parent=None, loc=(0, 0, 0), rot=(0, 0, 0)):
    e = bpy.data.objects.new(name, None)
    bpy.context.scene.collection.objects.link(e)
    e.location, e.rotation_euler = loc, tuple(math.radians(r) for r in rot)
    if parent:
        e.parent = parent
    return e


def mesh(name, verts, faces, colors=None):
    me = bpy.data.meshes.new(name)
    me.from_pydata([tuple(v) for v in verts], [], faces)
    me.polygons.foreach_set('use_smooth', [True] * len(me.polygons))
    if colors:
        at = me.color_attributes.new(name='Col', type='FLOAT_COLOR', domain='POINT')
        at.data.foreach_set('color', [c for col in colors for c in col])
    me.update()
    return me


def grid_faces(rows, around, closed=True):
    span = around if closed else around - 1
    return [(i * around + k, i * around + (k + 1) % around, (i + 1) * around + (k + 1) % around, (i + 1) * around + k)
            for i in range(rows - 1) for k in range(span)]


def revolve(name, prof, around=128, color=None, warp=None):
    """A body of revolution along X. prof = [(x, radius)] from tail to nose; both ends are closed by one point."""
    verts, cols = [], []
    for x, r in prof:
        for k in range(around):
            a = TAU * k / around
            v = Vector((x, r * math.cos(a), r * math.sin(a)))
            if color:
                cols.append(color(v))
            verts.append(warp(v) if warp else v)
    faces = grid_faces(len(prof), around)
    for ring, nose in ((0, False), (len(prof) - 1, True)):
        c = Vector((prof[ring][0], 0, 0))
        if color:
            cols.append(color(c))
        verts.append(warp(c) if warp else c)
        b = ring * around
        for k in range(around):
            t = (b + k, b + (k + 1) % around, len(verts) - 1)
            faces.append(t if nose else t[::-1])
    return mesh(name, verts, faces, cols or None)


def oval_profile(center, half, radius, n=120, bump=None):
    out = []
    for i in range(1, n):
        u = -math.cos(math.pi * i / n)
        r = radius * math.sqrt(1 - u * u)
        x = center + half * u
        out.append((x, r * (bump(x) if bump else 1)))
    return out


def ball(name, loc, radii, mat, parent=None, axes=None, color=None, seg=64):
    """An ellipsoid. axes = (right, up, out) as unit vectors; default is the world's."""
    bm = bmesh.new()
    bmesh.ops.create_uvsphere(bm, u_segments=seg, v_segments=seg // 2, radius=1.0)
    m3 = Matrix(axes).transposed() if axes else Matrix.Identity(3)
    verts = [m3 @ Vector((v.co.x * radii[0], v.co.y * radii[1], v.co.z * radii[2])) for v in bm.verts]
    faces = [[v.index for v in f.verts] for f in bm.faces]
    bm.free()
    o = put(name, mesh(name, verts, faces, [color(v) for v in verts] if color else None), mat, parent)
    o.location = loc
    return o


def tube(name, pts, radius, mat, parent=None, order=4, cyclic=False):
    cu = bpy.data.curves.new(name, 'CURVE')
    cu.dimensions, cu.bevel_depth, cu.bevel_resolution, cu.resolution_u = '3D', radius, 10, 32
    cu.use_fill_caps = True
    sp = cu.splines.new('NURBS')
    sp.points.add(len(pts) - 1)
    for p, co in zip(sp.points, pts):
        p.co = (*co, 1)
    sp.use_endpoint_u, sp.order_u, sp.use_cyclic_u = not cyclic, min(order, len(pts)), cyclic
    return put(name, cu, mat, parent)


def clay_blob(name, balls, mat, parent=None, voxel=0.018, relax=10):
    """Balls [(x, y, z, r)] melted into one smooth body."""
    mb = bpy.data.metaballs.new(name)
    mb.threshold, mb.resolution = 0.6, 0.03
    for x, y, z, r in balls:
        e = mb.elements.new()
        e.co, e.radius = (x, y, z), r
    o = bpy.data.objects.new(name, mb)
    bpy.context.scene.collection.objects.link(o)
    bpy.context.view_layer.update()
    me = bpy.data.meshes.new_from_object(o.evaluated_get(bpy.context.evaluated_depsgraph_get()))
    bpy.data.objects.remove(o)
    me.materials.clear()
    n = put(name + 'Mesh', me, mat, parent)
    rm = n.modifiers.new('Remesh', 'REMESH')
    rm.mode, rm.voxel_size, rm.use_smooth_shade = 'VOXEL', voxel, True
    sm = n.modifiers.new('Relax', 'SMOOTH')
    sm.factor, sm.iterations = 0.6, relax
    return n


# ---------------------------------------------------------------------------------------------- parts of a bee
def sphere_dir(az, el):
    a, e = math.radians(az), math.radians(el)
    return Vector((math.cos(a) * math.cos(e), math.sin(e), math.sin(a) * math.cos(e)))


def fur(name, parent, center, r, count, length, base, tip, sweep=(-0.06, -0.05, 0.0), thick=0.046, stretch=(1, 1, 1)):
    """Stop-motion fur: many soft tufts on a ball, darker at the root."""
    verts, faces, cols, around, rings = [], [], [], 7, 5
    lo, hi = lin(base), lin(tip)
    core = clay(name + 'Core', base, rough=0.9, coat=0.0)
    o = ball(name + 'Core', center, tuple(r * 0.93 * k for k in stretch), core, parent)
    for i in range(count):
        y = 1 - 2 * (i + 0.5) / count
        a = i * 2.399963
        d = Vector((math.sqrt(1 - y * y) * math.cos(a), y, math.sqrt(1 - y * y) * math.sin(a)))
        wild = math.sin(i * 12.9898) * 43758.5453
        wild -= math.floor(wild)
        long = length * (0.72 + 0.56 * wild)
        root = Vector((d.x * stretch[0], d.y * stretch[1], d.z * stretch[2])) * r * 0.88
        u = d.orthogonal().normalized()
        w = d.cross(u)
        first = len(verts)
        for j in range(rings):
            t = j / rings
            mid = root + d * long * t + Vector(sweep) * t * t * 1.6 + u * (wild - 0.5) * 0.10 * t
            fat = thick * (1 - t) ** 0.7
            for k in range(around):
                b = TAU * k / around
                verts.append(mid + (u * math.cos(b) + w * math.sin(b)) * fat)
                cols.append(mix(lo, hi, t * 1.15))
        verts.append(root + d * long + Vector(sweep) * 1.6)
        cols.append(hi)
        for j in range(rings - 1):
            for k in range(around):
                faces.append((first + j * around + k, first + j * around + (k + 1) % around,
                              first + (j + 1) * around + (k + 1) % around, first + (j + 1) * around + k))
        last = first + (rings - 1) * around
        faces += [(last + k, last + (k + 1) % around, len(verts) - 1) for k in range(around)]
    f = put(name, mesh(name, verts, faces, cols), clay(name, rough=0.85, coat=0.0, sss=0.12), parent)
    f.location = center
    return o


def head(parent, center, r, face, base, lid, up_tilt=2, closed=False, eye=(0.225, 0.415), spread=20, chin=0.0,
         gaze=0.10, brow=None, sweet=False):
    """A head with large live eyes: white, a dark pupil, a catch-light.
    face = degrees from the flight direction (+X) towards the viewer (+Z). lid = (height, slant, arch) of the upper lid in eye
    units: a lower, straighter lid is surer of herself. brow = (lift, slant). sweet = lashes, warm cheeks, an even smile."""
    h = pivot('Head', parent, center, (0, 0, chin))
    lo = lin(base[1])
    cheeks = [sphere_dir(face + s * (spread + 15), up_tilt - 24) for s in (-1, 1)]

    def paint(v):
        c = mix(lin(base[0]), lo, step(0.45, -1.0, v.y / r) * 0.8)
        if sweet:
            for k in cheeks:
                c = mix(c, lin('#F2683C'), 0.55 * step(0.955, 0.995, v.normalized().dot(k)))
        return c
    ball('Skull', (0, 0, 0), (r, r * 0.98, r), clay('Skull', coat=0.18, sss=0.08), h, seg=128, color=paint)
    white, dark = clay('Eye', '#FFFFFF', rough=0.25, coat=0.5, glow=0.10), clay('Line', CHOC, rough=0.5)
    iris, spark = clay('Pupil', '#170A05', rough=0.45, coat=0.12), clay('Spark', '#FFFFFF', rough=0.3, glow=1.0)
    skin = clay('Lid', base[0], rough=0.48, coat=0.18)
    ew, eh, bulge, thin = eye[0] * r, eye[1] * r, 0.050, r / 0.38
    for s in (-1, 1):
        n = sphere_dir(face + s * spread, up_tilt)
        right = Vector((0, 1, 0)).cross(n).normalized()            # image right; the nose is at +s
        up = n.cross(right)
        at = n * (r - 0.012)
        height, slant, arch = (-0.26, 0.0, 0.0) if closed else lid

        def line(u):
            return (height - slant * s * u / ew - arch * (u / ew) ** 2) * eh

        def cut(name, mat, grow, depth, keep):
            bm = bmesh.new()
            bmesh.ops.create_uvsphere(bm, u_segments=72, v_segments=48, radius=1.0)
            verts = []
            for v in bm.verts:
                u, w = v.co.x * ew * grow, v.co.y * eh * grow
                verts.append(at + right * u + up * keep(w, line(u)) + n * v.co.z * depth)
            faces = [[v.index for v in f.verts] for f in bm.faces]
            bm.free()
            put(name, mesh(name, verts, faces), mat, h)

        def spot(name, mat, cu, cv, ru, rv, lift):
            """A thin round patch that follows the curve of the eye and ends at the lid."""
            verts, around, rings = [], 48, 12
            for i in range(rings + 1):
                for k in range(around):
                    a, q = TAU * k / around, i / rings
                    u = (cu + ru * q * math.cos(a)) * ew
                    w = min((cv + rv * q * math.sin(a)) * eh, line(u) - 0.004)
                    z = bulge * math.sqrt(max(0.0, 1 - (u / ew) ** 2 - (w / eh) ** 2))
                    verts.append(at + right * u + up * w + n * (z + lift * (1 - 0.6 * q * q)))
            put(name, mesh(name, verts, grid_faces(rings + 1, around)), mat, h)
        if not closed:
            cut('Eye', white, 1.0, bulge, min)
            cut('Lid', skin, 1.05, 0.038, lambda w, edge: edge + max(0.0, w - edge) * 0.42)
            spot('Pupil', iris, gaze, -0.06, 0.60, 0.62, 0.007)
            spot('Spark', spark, gaze + 0.20, 0.20, 0.20, 0.20, 0.014)
            spot('Glint', spark, gaze - 0.22, -0.34, 0.09, 0.09, 0.013)
        reach = ew * (1.0 if closed else 1.06)
        sag, out = (0.22 * eh, 0.014) if closed else (0.0, 0.046)
        us = [reach * k / 5 for k in range(-5, 6)]
        if sweet and not closed:                                   # short at the nose: a kind look, never a frown
            us = [s * ew * (-1.06 + 1.66 * k / 10) for k in range(11)]
        tube('Lash', [at + right * u + up * (line(u) - sag * (1 - (u / reach) ** 2)) + n * (out - 0.30 * u * u / r) for u in us],
             (0.0165 if sweet or closed else 0.0145) * thin, dark, h)
        if sweet:
            for k, (du, dv) in enumerate(((0.36, 0.30), (0.46, 0.10), (0.44, -0.10))):
                u = -s * ew * (0.86 + 0.10 * k)
                a = at + right * u + up * (line(u) - (sag * 0.2 if closed else 0)) + n * (out - 0.30 * u * u / r)
                tip = a + (right * (-s * du) + up * dv) * ew * 1.25 - n * 0.02
                tube('Curl', [a, (a + tip) / 2 - up * 0.012, tip], 0.0105 * thin, dark, h, order=3)
        elif brow and not closed:
            lift, tilt = brow
            tube('Brow', [at + right * u + up * (eh * (1.16 + lift) - tilt * s * u - 0.55 * u * u / ew) + n * (0.030 - 0.42 * u * u / r - 0.05)
                          for u in (ew * 0.95 * k / 4 for k in range(-4, 5))], 0.019 * thin, dark, h)
    pts = []
    for i in range(9):
        t = i / 8
        if sweet:
            pts.append(sphere_dir(face + 15 - 30 * t, up_tilt - 30 - 9 * math.sin(math.pi * t)) * (r + 0.004))
        else:                                                      # one corner higher than the other
            pts.append(sphere_dir(face + 13 - 28 * t, -31 - 6 * math.sin(math.pi * t) + 9 * t ** 2.2) * (r + 0.004))
    tube('Smile', pts, 0.0165 * thin, dark, h)
    for p in (pts[0], pts[-1]):
        ball('Corner', p, (0.0165 * thin,) * 3, dark, h, seg=24)
    return h


def antennae(h, r, face, length=0.52, spread=22, bend=1.0, tip=CHOC, el=60):
    dark = clay('Antenna', CHOC, rough=0.5)
    club = clay('Club', tip, rough=0.45, coat=0.2)
    fwd = sphere_dir(face * 0.55, 0)
    for s in (-1, 1):
        root = sphere_dir(face + s * spread, el) * (r * 0.97)
        side = sphere_dir(face + s * 90, 0)
        elbow = root + Vector((0, length * 0.58, 0)) + side * 0.05 - fwd * 0.02
        end = elbow + fwd * length * 0.60 * bend + Vector((0, length * 0.20, 0)) + side * 0.07
        tube('Scape', [root - Vector((0, 0.03, 0)), root + Vector((0, length * 0.36, 0)), elbow - Vector((0, 0.03, 0)),
                       elbow + fwd * 0.06, end], 0.024, dark, h, order=3)
        d = (end - elbow).normalized()
        u = d.orthogonal().normalized()
        ball('Club', end, (0.044, 0.044, 0.078), club, h, axes=(u, d.cross(u), d), seg=32)


def abdomen(parent, root, down, length, fat, bands, front, back, curl=0.10, point=1.40):
    """From the waist to the sting: widest at a third, then a long taper. bands = [(from, to)] along it, 0..1."""
    prof = []
    n = 170
    for i in range(1, n):
        t = 0.5 - 0.5 * math.cos(math.pi * i / n)
        k = (0.34 - t) / 0.40 if t < 0.34 else (t - 0.34) / 0.66
        r = fat * (1 - k * k) ** (0.5 if t < 0.34 else point)
        r *= 1 + 0.030 * sum(step(a - 0.02, a + 0.02, t) * step(b + 0.02, b - 0.02, t) for a, b in bands)
        prof.append((-t * length, max(r, 0.004)))
    prof.reverse()

    def paint(v):
        t = -v.x / length
        c = mix(lin(front), lin(back), step(0.0, 1.0, t))
        c = mix(c, lin(back), step(0.10, -0.55, v.y) * 0.55)
        for a, b in bands:
            c = mix(c, lin(CHOC), step(a - 0.008, a + 0.008, t) * step(b + 0.008, b - 0.008, t))
        return mix(c, lin(CHOC), step(0.915, 0.93, t))

    def warp(v):
        t = -v.x / length
        return Vector((v.x, v.y - curl * t * t, v.z))
    p = pivot('Tail', parent, root, (0, 0, down))
    put('Abdomen', revolve('Abdomen', prof, color=paint, warp=warp), clay('Abdomen', rough=0.42, coat=0.28, sss=0.06), p)
    return p


def wing(name, parent, root, length, width, lean, open_deg, side, nicks=()):
    """A blade: straight leading edge, full trailing edge, pointed tip, with veins. nicks = [(place, depth)] in the trailing edge."""
    def lead(t):
        return 0.10 * width * math.sin(math.pi * t)

    def trail(t):
        w = width * math.sin(math.pi * t ** 1.30) ** 0.72 if 0 < t < 1 else 0.0
        for at, deep in nicks:
            w *= 1 - deep * max(0.0, 1 - abs(t - at) / 0.055)
        return -w
    rows, cols, verts = 90, 14, []
    for i in range(rows):
        t = 0.004 + 0.992 * i / (rows - 1)
        a, b = lead(t), trail(t)
        for k in range(cols):
            q = k / (cols - 1)
            verts.append((a + (b - a) * q, t * length, 0.05 * math.sin(math.pi * q) * math.sin(math.pi * t)))
    hinge = pivot(name + 'Hinge', parent, root)
    hinge.rotation_mode = 'YXZ'
    hinge.rotation_euler = (math.radians(open_deg) * side, 0, math.radians(lean))
    sheet = put(name, mesh(name, verts, grid_faces(rows, cols, closed=False)),
                clay(name, WING, rough=0.22, coat=0.6, alpha=0.62), hinge)
    so = sheet.modifiers.new('Thick', 'SOLIDIFY')
    so.thickness, so.offset = 0.022, 0
    edge = clay(name + 'Edge', WING_EDGE, rough=0.4, coat=0.3)
    ts = [i / 60 for i in range(61)]
    tube(name + 'Rim', [(lead(t), t * length, 0) for t in ts] + [(trail(t), t * length, 0) for t in ts[-2:0:-1]], 0.019, edge, hinge,
         order=2 if nicks else 4, cyclic=True)
    for start, end, q in ((0.06, 0.88, 0.22), (0.10, 0.78, 0.50), (0.16, 0.60, 0.76)):
        pts = []
        for i in range(8):
            t = start + (end - start) * i / 7
            x = lead(t) + (trail(t) - lead(t)) * q * (0.35 + 0.65 * i / 7)
            pts.append((x, t * length, 0.030 * math.sin(math.pi * t)))
        tube(name + 'Vein', pts, 0.0095, edge, hinge)
    return hinge


def leg(parent, hip, knee, foot, radius=0.036, mat=None):
    m = mat or clay('Leg', CHOC, rough=0.5)
    for a, b, r in ((hip, knee, radius * 1.15), (knee, foot, radius * 0.92)):
        tube('Leg', [a, tuple((x + y) / 2 for x, y in zip(a, b)), b], r, m, parent, order=2)
        ball('Joint', b, (r * 1.12,) * 3, m, parent, seg=24)
    ball('Joint', hip, (radius * 1.15,) * 3, m, parent, seg=24)


def ribbon(name, parent, path, width, mat):
    """A strip of cloth along `path` [(point, across)]."""
    rows, cols, verts = len(path), 9, []
    for p, across in path:
        for k in range(cols):
            verts.append(Vector(p) + Vector(across).normalized() * width * (k / (cols - 1) - 0.5))
    o = put(name, mesh(name, verts, grid_faces(rows, cols, closed=False)), mat, parent)
    so = o.modifiers.new('Thick', 'SOLIDIFY')
    so.thickness, so.offset = 0.030, 0
    sb = o.modifiers.new('Soft', 'SUBSURF')
    sb.render_levels = 2
    return o


def honey_drop(parent, center, size):
    prof = []
    for i in range(1, 80):
        t = i / 80                                                 # 0 = round bottom, 1 = tip
        prof.append((t * 1.75 - 0.8, 0.80 * math.sin(math.pi * t ** 0.62) ** 1.05 * (1 - 0.30 * t)))
    o = put('Drop', revolve('Drop', prof), clay('Honey', '#F79200', rough=0.08, coat=1.0, sss=0.35, glow=0.08), parent)
    o.scale, o.location, o.rotation_euler = (size,) * 3, center, (0, 0, math.radians(90))
    return o


# ---------------------------------------------------------------------------------------------- the four workers
def goggles(bee):
    h, r, face = bee['head'], bee['r'], bee['face']
    strap, frame = clay('Strap', '#5A3A20', rough=0.6), clay('Frame', '#7A4A22', rough=0.35, coat=0.4)
    glass = clay('Glass', '#FFB648', rough=0.05, coat=1.0, glow=0.10)
    axis = sphere_dir(face, 46 - 90)                               # the strap lies on the plane through the lenses
    u = axis.orthogonal().normalized()
    w = axis.cross(u)
    tube('Strap', [(u * math.cos(TAU * i / 40) + w * math.sin(TAU * i / 40)) * (r * 1.02) for i in range(40)], 0.032, strap, h, cyclic=True)
    for s in (-1, 1):
        n = sphere_dir(face + s * 22, 47)
        right = Vector((0, 1, 0)).cross(n).normalized()
        up = n.cross(right)
        at = n * (r + 0.035)
        tube('Ring', [at + (right * math.cos(TAU * i / 32) + up * math.sin(TAU * i / 32)) * 0.118 for i in range(32)], 0.034, frame, h, cyclic=True)
        ball('Lens', at, (0.110, 0.110, 0.045), glass, h, axes=(right, up, n), seg=48)


def scarf(bee):
    body, cloth = bee['body'], clay('Scarf', '#1C9A97', rough=0.75, coat=0.0, sss=0.1)
    c, axis = Vector((0.46, 0.13, 0)), Vector((0.92, 0.30, 0)).normalized()
    u = Vector((-axis.y, axis.x, 0))
    ring = [c + (u * math.cos(TAU * i / 36) * 0.38 + Vector((0, 0, 1)) * math.sin(TAU * i / 36) * 0.40) for i in range(36)]
    tube('Wrap', ring, 0.092, cloth, body, cyclic=True)
    for lift, long, z, turn in ((0.52, 1.34, 0.44, 0.0), (0.30, 1.06, 0.58, 1.1)):
        path = []
        for i in range(26):
            t = i / 25
            p = (0.36 - long * t, 0.34 + lift * t ** 0.7 + 0.12 * math.sin(5.0 * t + turn) * t, z + 0.10 * math.sin(3.4 * t + turn) + 0.14 * math.sin(math.pi * t))
            path.append((p, (0.15, 1.0, 0.45 * math.sin(4.0 * t + turn))))
        ribbon('End', body, path, 0.21, cloth)
    ball('Knot', (0.42, 0.28, 0.46), (0.105, 0.115, 0.09), cloth, body, seg=48)


def pouch(bee):
    body, hide = bee['body'], clay('Hide', '#7B4A20', rough=0.55, coat=0.15)
    c, axis = Vector((0.08, 0.10, 0)), Vector((0.70, 0.72, 0.0)).normalized()
    u = Vector((-axis.y, axis.x, 0))
    ring = [c + (u * math.cos(TAU * i / 48) * 0.60 + Vector((0, 0, 1)) * math.sin(TAU * i / 48) * 0.60) for i in range(48)]
    path = [(p, axis) for p in ring + ring[:1]]
    ribbon('Belt', body, path, 0.13, hide)
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    me = bpy.data.meshes.new('Bag')
    bm.to_mesh(me)
    bm.free()
    bag = put('Bag', me, hide, body)
    bag.location, bag.scale, bag.rotation_euler = (0.32, -0.36, 0.52), (0.40, 0.32, 0.20), (0, math.radians(-14), math.radians(6))
    bv = bag.modifiers.new('Soft', 'BEVEL')
    bv.width, bv.segments = 0.055, 6
    ball('Flap', (0.32, -0.27, 0.62), (0.205, 0.115, 0.035), clay('Flap', '#5F3716', rough=0.55, coat=0.15), body, seg=48)
    ball('Clasp', (0.33, -0.37, 0.655), (0.040, 0.040, 0.026), clay('Clasp', GOLD, rough=0.2, coat=0.6, metal=0.5), body, seg=32)


def bandage(bee):
    cloth = clay('Cloth', '#F3E9D6', rough=0.8, coat=0.0)
    a, b = bee['shin']
    a, b = Vector(a), Vector(b)
    for k in range(4):
        p = a + (b - a) * (0.30 + 0.12 * k)
        d = (b - a).normalized()
        u = d.orthogonal().normalized()
        ball('Wrap', p, (0.056, 0.056, 0.030), cloth, bee['body'], axes=(u, d.cross(u), d), seg=32)


# Tone (front, back), dark bands along the abdomen, fur (root, tip), lid (height, slant, arch), brow (lift, slant), antennae (length, spread), her own mark.
WORKERS = {
    'scout': dict(tone=('#F7AC1E', '#D9760C'), bands=[(0.20, 0.33), (0.46, 0.58), (0.70, 0.80)], fur=('#8A4410', '#EE8E1C'),
                  lid=(0.74, 0.06, 0.20), brow=None, ant=(0.52, 22), mark=goggles),
    'rover': dict(tone=('#F3CB72', '#C48A2C'), bands=[(0.16, 0.24), (0.36, 0.50), (0.66, 0.76)], fur=('#8E5A24', '#F0C889'),
                  lid=(0.82, 0.02, 0.28), brow=(0.18, 0.02), ant=(0.60, 28), mark=scarf),
    'builder': dict(tone=('#EC7F16', '#B14A08'), bands=[(0.17, 0.25), (0.33, 0.41), (0.49, 0.57), (0.65, 0.73), (0.80, 0.87)],
                    fur=('#4A2712', '#A2561F'), lid=(0.66, 0.10, 0.12), brow=(0.10, 0.16), ant=(0.44, 20), mark=pouch),
    'veteran': dict(tone=('#CF9416', '#8E5A0C'), bands=[(0.18, 0.36), (0.44, 0.52), (0.62, 0.80)], fur=('#6B5A48', '#CDBFA8'),
                    lid=(0.52, 0.03, 0.14), brow=(0.16, 0.00), ant=(0.48, 24), mark=bandage, nicks=[(0.62, 0.42), (0.78, 0.30)]),
}


def build_worker(who='scout', rest=False, closed=False, call=False):
    me = WORKERS[who]
    yaw, face = (54, 34) if call else (30, 44)
    turn = pivot('Turn', rot=(0, -yaw, 0))                         # the head comes towards the viewer
    body = pivot('Body', turn, rot=(0, 0, 24 if call else 4))
    abdomen(body, (-0.18, 0.02, 0), 52 if call else 32, 1.66, 0.50, me['bands'], *me['tone'])
    fur('Fur', body, (0.08, 0.10, 0), 0.45, 620, 0.20, *me['fur'])
    neck = pivot('Neck', turn, body.matrix_basis @ Vector((0.70, 0.20, 0)))
    lid = (min(0.92, me['lid'][0] + 0.18), *me['lid'][1:]) if call else me['lid']
    h = head(neck, (0, 0, 0), 0.41, face, me['tone'], lid, closed=closed, chin=0 if rest else 5, gaze=0.0 if call else 0.12, brow=me['brow'])
    antennae(h, 0.41, face, me['ant'][0], me['ant'][1])
    dark = clay('Leg', CHOC, rough=0.5)
    shin = ((0.16, -0.72, 0.40), (0.02, -1.00, 0.36))
    if call:
        # One arm waves beside her head, placed in the picture itself.
        leg(None, (0.40, -0.10, 0.80), (0.80, -0.14, 0.92), (0.93, 0.36, 0.92), 0.042, dark)
        ball('Hand', (0.93, 0.36, 0.92), (0.066,) * 3, dark, seg=32)
        leg(None, (-0.05, -0.22, 0.80), (-0.36, -0.42, 0.88), (-0.18, -0.62, 0.86), 0.042, dark)
        for side in (1, -1):
            leg(body, (-0.02, -0.30, 0.24 * side), (-0.10, -0.62, 0.34 * side), (0.10, -0.86, 0.28 * side), 0.038, dark)
        shin = ((-0.10, -0.62, 0.34), (0.10, -0.86, 0.28))
    else:
        tuck = 0.16 if rest else 0.0
        for side in (-1, 1):
            z = 0.24 * side
            leg(body, (0.30, -0.24, z), (0.52, -0.46 + tuck, z * 1.5), (0.44, -0.74 + tuck, z * 1.4), 0.038, dark)
            leg(body, (0.08, -0.32, z), (0.16, -0.72 + tuck, z * 1.65), (0.02, -1.00 + tuck, z * 1.5), 0.038, dark)
            leg(body, (-0.14, -0.26, z), (-0.30, -0.56 + tuck, z * 1.9), (-0.66, -0.70 + tuck, z * 1.9), 0.038, dark)
        shin = ((0.16, -0.72 + tuck, 0.40), (0.02, -1.00 + tuck, 0.36))
    me['mark'](dict(body=body, head=h, r=0.41, face=face, shin=shin))
    pairs = [(1.56, 0.50, 74, 13), (1.16, 0.38, 92, 17)] if rest else [(1.56, 0.50, 34, 52), (1.16, 0.38, 62, 60)] if call \
        else [(1.56, 0.50, 30, 22), (1.16, 0.38, 60, 28)]
    hinges = []
    for i, (ln, wd, lean, opened) in enumerate(pairs):
        for side in (1, -1):
            nicks = me.get('nicks', ()) if i == 0 and side == 1 else ()
            hinges.append((wing('Wing', body, (0.04 - 0.16 * i, 0.44, 0.14 * side), ln, wd, lean, opened, side, nicks), lean, opened, side))
    return hinges


def build_load():
    """The drop a worker brings home: a picture of its own in the worker's frame, laid over any worker."""
    turn = pivot('Turn', rot=(0, -30, 0))
    body = pivot('Body', turn, rot=(0, 0, 4))
    honey_drop(body, (0.20, -1.02, 0.36), 0.30)
    return []


def build_queen(asleep=False, closed=False):
    turn = pivot('Turn', rot=(0, -40, 0))
    body = pivot('Body', turn, rot=(0, 0, 14))
    tone = ('#F8AC28', '#D9760F')
    abdomen(body, (-0.22, 0.00, 0), 46, 2.10, 0.55, [(0.15, 0.23), (0.31, 0.39), (0.47, 0.55), (0.62, 0.69), (0.76, 0.82)], *tone, curl=0.16)
    # The mantle: two layers of long cream fur over chest and shoulders.
    fur('Mantle', body, (0.10, 0.10, 0), 0.54, 760, 0.30, '#C9A878', '#FFF6E4', sweep=(-0.10, -0.10, 0), thick=0.056)
    fur('Collar', body, (0.36, 0.20, 0), 0.40, 420, 0.22, '#D9BE93', '#FFFDF6', sweep=(-0.05, -0.08, 0), thick=0.050)
    neck = pivot('Neck', turn, body.matrix_basis @ Vector((0.84, 0.42, 0)))
    r = 0.53
    h = head(neck, (0, 0, 0), r, 38, tone, (0.94, -0.13, 0.60), closed=closed or asleep, chin=7, gaze=0.06, sweet=True, eye=(0.235, 0.44))
    antennae(h, r, -2, 0.52, 15, bend=1.5, el=44)

    crown = pivot('Crown', h, (-0.12, 0.440, 0.02), (7, 0, 14))
    gold = clay('Gold', GOLD, rough=0.20, coat=0.5, metal=0.75)
    n, base, top, front_az = 5, 0.285, 0.365, math.radians(50)
    for y, fat in ((0.02, 0.030), (0.085, 0.020)):
        tube('Band', [((base + 0.10 * y) * math.cos(TAU * i / 48), y, (base + 0.10 * y) * math.sin(TAU * i / 48)) for i in range(48)], fat, gold, crown, cyclic=True)
    rows, around, verts = 22, 240, []
    for i in range(rows):
        t = i / (rows - 1)
        for k in range(around):
            a = TAU * k / around
            c = abs(((n * (a - front_az) / TAU) % 1.0) - 0.5) * 2         # 1 at a point, 0 between two
            peak = 0.12 + 0.27 * c ** 1.25
            q = base + (top - base) * (t * peak / 0.39)
            verts.append((q * math.cos(a), 0.01 + t * peak, q * math.sin(a)))
    wall = put('Wall', mesh('Wall', verts, grid_faces(rows, around)), gold, crown)
    so = wall.modifiers.new('Thick', 'SOLIDIFY')
    so.thickness, so.offset = 0.034, 0
    for k in range(n):
        a = front_az + TAU * k / n
        ball('Point', (top * math.cos(a), 0.43, top * math.sin(a)), (0.058,) * 3, gold, crown, seg=40)

    dark = clay('Leg', CHOC, rough=0.5)
    for side in (-1, 1):
        z = 0.26 * side
        leg(body, (0.34, -0.26, z), (0.62, -0.56, z * 1.4), (0.50, -0.92, z * 1.3), 0.038, dark)
        leg(body, (0.10, -0.36, z), (0.24, -0.84, z * 1.5), (0.06, -1.20, z * 1.4), 0.038, dark)
        leg(body, (-0.12, -0.30, z), (-0.20, -0.74, z * 1.8), (-0.52, -1.02, z * 1.8), 0.038, dark)
    hinges = []
    for i, (ln, wd, lean, opened) in enumerate([(2.05, 0.60, 44, 24), (1.52, 0.46, 72, 30)]):
        if asleep:
            lean, opened = lean + 34, opened - 12
        for side in (1, -1):
            hinges.append((wing('Wing', body, (0.00 - 0.18 * i, 0.50, 0.18 * side), ln, wd, lean, opened, side), lean, opened, side))
    return hinges


# ---------------------------------------------------------------------------------------------- hive, cell, flowers
def build_hive(layer='front'):
    stand = pivot('Stand', rot=(11, 0, 0))
    small, n = 0.215, 7
    # Ring centres on a round dome (a superellipse), so the top is full and soft, never a point.
    ys = [-0.98 + 0.315 * i for i in range(n)]

    def big(y):
        t = max(0.0, (y + 0.42) / 1.62)
        return 1.17 * (1 - t ** 2.5) ** (1 / 2.1) if y > -0.42 else 1.17 - 0.16 * ((-0.42 - y) / 0.56) ** 2
    rows, around = 220, 40
    for i, y in enumerate(ys):
        verts, cols = [], []
        c0, c1 = lin(STRAW), lin('#CF7A12')
        for a in range(rows):
            th = TAU * a / rows
            for b in range(around):
                ph = TAU * b / around
                twist = math.sin(28 * th + 2.0 * ph)               # a rope of straw
                r = small * (1 + 0.028 * twist)
                verts.append(((big(y) + r * math.cos(ph)) * math.cos(th), y + r * 0.90 * math.sin(ph),
                              (big(y) + r * math.cos(ph)) * math.sin(th)))
                cols.append(mix(c0, c1, 0.28 * (0.5 - 0.5 * twist) + 0.45 * step(0.2, -1.0, math.sin(ph))))
        faces = [(a * around + b, a * around + (b + 1) % around, ((a + 1) % rows) * around + (b + 1) % around, ((a + 1) % rows) * around + b)
                 for a in range(rows) for b in range(around)]
        put('Ring', mesh('Ring', verts, faces, cols), clay('Ring', rough=0.6, coat=0.05, sss=0.08), stand)
    ball('Core', (0, -0.02, 0), (1.12, 1.18, 1.12), clay('Core', '#8A4A12', rough=0.8), stand)

    # Honey over the crown of the dome, with a few slow drops.
    glossy = clay('Honey', '#F58A00', rough=0.08, coat=1.0, sss=0.30, glow=0.06)

    def skin(y):
        return big(min(y, 1.05)) + small * 0.86
    balls = [(0, 1.12, 0, 0.50)]
    for ring_y, step_deg, r in ((1.10, 45, 0.40), (1.02, 30, 0.34)):
        for az in range(0, 360, step_deg):
            a, d = math.radians(az), (0.30 if ring_y > 1.05 else 0.56)
            balls.append((d * math.cos(a), ring_y, d * math.sin(a), r))
    for az, low, fat in ((168, 0.30, 0.20), (138, 0.62, 0.22), (112, 0.06, 0.23), (84, 0.60, 0.21), (58, 0.22, 0.22), (30, 0.56, 0.21), (6, 0.16, 0.20)):
        a, y = math.radians(az), 0.98
        while y > low:
            balls.append((skin(y) * math.cos(a), y, skin(y) * math.sin(a), fat))
            y -= 0.07
        balls.append((skin(low) * math.cos(a), low - 0.03, skin(low) * math.sin(a), fat * 1.35))
    clay_blob('Glaze', balls, glossy, stand)

    front, gy, gw, gh = 1.40, -0.60, 0.43, 0.46
    frame = [(gw * math.cos(TAU * i / 48), gy + gh * math.sin(TAU * i / 48), front) for i in range(48)]
    tube('Frame', frame, 0.10, clay('Frame', WOOD, rough=0.55, coat=0.1), stand, cyclic=True)
    light = clay('Inside', rough=1.0, coat=0.0)
    p = light.node_tree.nodes['Principled BSDF']
    light.node_tree.links.new(light.node_tree.nodes['Attribute'].outputs['Color'], p.inputs['Emission Color'])
    p.inputs['Emission Strength'].default_value = 0.75
    p.inputs['Base Color'].default_value = (0, 0, 0, 1)
    inside = ball('Inside', (0, gy, front - 0.02), (gw, gh, 0.05), light, stand, seg=128,
                  color=lambda v: mix(lin('#FFA726'), lin('#2A1204'), step(-0.02, 0.44, math.hypot(v.x, v.y + 0.20))))
    if layer == 'back':
        for o in bpy.context.scene.objects:
            o.hide_render = o.type in ('MESH', 'CURVE') and o is not inside
    else:
        inside.is_holdout = True                                   # a see-through hole: a bee can pass behind the frame
    bm = bmesh.new()
    bmesh.ops.create_cube(bm, size=1.0)
    me = bpy.data.meshes.new('Board')
    bm.to_mesh(me)
    bm.free()
    board = put('Board', me, clay('Board', WOOD, rough=0.55, coat=0.1), stand)
    board.location, board.scale = (0, -1.13, front + 0.10), (1.16, 0.15, 0.62)
    bv = board.modifiers.new('Soft', 'BEVEL')
    bv.width, bv.segments = 0.06, 6
    if layer == 'back':
        board.hide_render = True
    return []


def build_flower(petals=8, petal='#FFF7E6', heart='#F9A51A', turn_by=0):
    stem = clay('Stem', '#5FAE5B', rough=0.55, sss=0.1)
    tube('Stalk', [(0.10, -1.30, -0.1), (0.02, -0.80, -0.1), (0.0, -0.2, -0.1), (0, 0.42, -0.1)], 0.055, stem)
    for side, y in ((1, -0.78), (-1, -0.98)):
        leaf = ball('Leaf', (0.27 * side + 0.05, y + 0.14, 0), (0.29, 0.115, 0.05), stem, seg=48)
        leaf.rotation_euler = (0, 0, math.radians(34 * side))
    top = pivot('Top', loc=(0, 0.50, 0), rot=(-16, 12, turn_by))
    white = clay('Petal', petal, rough=0.5, sss=0.15)
    for k in range(petals):
        a = TAU * k / petals
        p = ball('Petal', (0.42 * math.cos(a), 0.42 * math.sin(a), 0), (0.29, 0.165, 0.075), white, top, seg=48)
        p.rotation_euler = (0, 0, a)
    ball('Heart', (0, 0, 0.09), (0.25, 0.25, 0.15), clay('Heart', heart, coat=0.2, sss=0.1), top)
    return []


def build_cell():
    def corner_path(radius, z, n=16, soft=0.22):
        pts = []
        for k in range(6):
            a0, a1, a2 = (math.radians(30 + 60 * (k + d)) for d in (-1, 0, 1))
            prev, cur, nxt = (Vector((radius * math.cos(a), radius * math.sin(a), z)) for a in (a0, a1, a2))
            s, e = cur + (prev - cur) * soft, cur + (nxt - cur) * soft
            for i in range(n):
                t = i / (n - 1)
                pts.append((1 - t) ** 2 * s + 2 * (1 - t) * t * cur + t * t * e)
        return pts
    tube('Wax', corner_path(0.86, 0.0), 0.15, clay('Wax', '#FFC44A', rough=0.5, coat=0.1, sss=0.2), cyclic=True, order=3)
    rows, verts = 40, []
    edge = corner_path(0.86, 0.0)
    for i in range(rows):
        s = 1 - i / rows
        verts += [Vector((p.x * s, p.y * s, 0.16 * (1 - s ** 6) - 0.02)) for p in edge]
    verts.append(Vector((0, 0, 0.14)))
    faces = grid_faces(rows, len(edge)) + [((rows - 1) * len(edge) + k, (rows - 1) * len(edge) + (k + 1) % len(edge), len(verts) - 1)
                                           for k in range(len(edge))]
    put('Fill', mesh('Fill', verts, faces), clay('Fill', '#FF9E00', rough=0.07, coat=1.0, sss=0.35, glow=0.12))
    return []


# ---------------------------------------------------------------------------------------------- render
def flap(hinges, frames, reach=26, sway=8):
    """One wing beat over `frames`, keyed so that Cycles blurs the moving wings."""
    for f in range(-1, frames + 2):
        s = math.sin(TAU * f / frames)
        for hinge, lean, opened, side in hinges:
            hinge.rotation_euler = (math.radians(opened + reach * s) * side, 0, math.radians(lean - sway * s))
            hinge.keyframe_insert('rotation_euler', frame=f)


def main():
    argv = sys.argv[sys.argv.index('--') + 1:]
    out, opt = argv[0], argv[1:]

    def value(key, default):
        return opt[opt.index(key) + 1] if key in opt else default
    quick = '--quick' in opt
    size, samples = int(value('--size', 512 if quick else 1024)), int(value('--samples', 48 if quick else 160))
    frames = int(value('--frames', 4))
    only = value('--only', 'scout,rover,builder,veteran,call,queen,load,hive,cell,flower').split(',')
    os.makedirs(out, exist_ok=True)

    def shot(name):
        bpy.context.scene.render.filepath = os.path.join(out, name + '.png')
        bpy.ops.render.render(write_still=True)
        print('RENDERED', name, flush=True)

    def loop(name, build, scale, center, **poses):
        """The wing beat (blurred by Cycles), then single poses with the wings at rest: still, blink, rest, asleep."""
        if '--poses-only' not in opt:
            sc = setup_scene(size, samples, scale, center)
            flap(build(), frames)
            sc.render.use_motion_blur, sc.render.motion_blur_shutter = True, 0.45
            for f in range(1 if quick else frames):
                sc.frame_set(f)
                shot(f'{name}-{f}')
        for label, args in {'still': {}, 'blink': dict(closed=True), **poses}.items():
            setup_scene(size, samples, scale, center)
            build(**args)
            shot(f'{name}-{label}')

    side_view, call_view, queen_view = (3.40, (-0.13, 0.30)), (3.40, (-0.10, -0.06)), (4.20, (-0.12, -0.20))
    for who in WORKERS:
        if who in only:
            loop(who, lambda who=who, **k: build_worker(who, **k), *side_view, rest=dict(rest=True, closed=True))
        if 'call' in only or f'{who}-call' in only:
            loop(f'{who}-call', lambda who=who, **k: build_worker(who, call=True, **k), *call_view)
    if 'load' in only:
        setup_scene(size, samples, *side_view)
        build_load()
        shot('load')
    if 'queen' in only:
        loop('queen', build_queen, *queen_view, asleep=dict(asleep=True))
    if 'portrait' in only:                                         # head and shoulders, for the app icon; not in the catalog
        setup_scene(size, samples, 2.20, (0.42, 0.60))
        build_queen()
        shot('queen-portrait')
    if 'hive' in only:
        for name, layer, scale, center in (('hive-front', 'front', 3.5, (0, 0.03)), ('hive-back', 'back', 3.5, (0, 0.03)),
                                           ('gate', 'front', 1.5, (0, -0.86))):
            setup_scene(size, samples, scale, center)
            build_hive(layer)
            shot(name)
    if 'cell' in only:
        setup_scene(size, samples, 2.3)
        build_cell()
        shot('cell')
    if 'flower' in only:
        for name, args in (('flower-daisy', {}), ('flower-violet', dict(petals=5, petal='#A98BFA', turn_by=18))):
            setup_scene(size, samples, 2.9, (0.05, -0.16))
            build_flower(**args)
            shot(name)


if __name__ == '__main__':
    main()
