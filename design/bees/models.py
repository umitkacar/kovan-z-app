# The characters and objects as models that a person can open and change: one .blend each, one library with all of them, and
# .glb for other 3D programs (Windows 3D Builder, web viewers, game engines). Made from bees.py and objects.py, so the files
# can be made again at any time; what a person changes in a .blend stays in that file and does not come back into the code.
#
# In each file: a collection with the name of the figure, an empty of the same name that moves the whole figure, below it
# parts with plain names (Head, Wing, Crown ...), curves and modifiers that are still live, one light set and a camera.
# The wings of queen and workers beat (frames 1 to 24, endless).
#
# Run:  blender -b --factory-startup -P design/bees/models.py -- OUT_DIR [--only queen,scout,...] [--preview 512]
import math
import os
import re
import sys

import bpy

if os.environ.get('HOME') != '/tmp':          # Blender writes the home folder of its user into every .blend
    os.execve(bpy.app.binary_path, sys.argv, {**os.environ, 'HOME': '/tmp'})

sys.dont_write_bytecode = True
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bees
import objects

BEAT = 6                                       # pictures for one beat of the wings, at 24 a second
FIGURES = {
    'Queen': (lambda: bees.build_queen(), 4.20, (-0.12, -0.20)),
    'Scout': (lambda: bees.build_worker('scout'), 3.40, (-0.13, 0.30)),
    'Rover': (lambda: bees.build_worker('rover'), 3.40, (-0.13, 0.30)),
    'Builder': (lambda: bees.build_worker('builder'), 3.40, (-0.13, 0.30)),
    'Veteran': (lambda: bees.build_worker('veteran'), 3.40, (-0.13, 0.30)),
    'Hive': (lambda: bees.build_hive(), 3.5, (0, 0.03)),
    'Honey cell': (lambda: bees.build_cell(), 2.3, (0, 0)),
    'Daisy': (lambda: bees.build_flower(), 2.9, (0.05, -0.16)),
    'Violet': (lambda: bees.build_flower(petals=5, petal='#A98BFA', turn_by=18), 2.9, (0.05, -0.16)),
    **{name.capitalize(): (build, scale, center) for name, (build, scale, center) in objects.OBJECTS.items()},
}


def file_name(name):
    return name.lower().replace(' ', '-')


def beat(hinges):
    """The wings go on for ever: one beat in keys, repeated by the curves."""
    for f in range(BEAT + 1):
        s = math.sin(bees.TAU * f / BEAT)
        for hinge, lean, opened, side in hinges:
            hinge.rotation_euler = (math.radians(opened + 26 * s) * side, 0, math.radians(lean - 8 * s))
            hinge.keyframe_insert('rotation_euler', frame=f + 1)
    for hinge, *_ in hinges:
        moves = hinge.animation_data
        for curve in moves.action.layers[0].strips[0].channelbag(moves.action_slot).fcurves:
            curve.modifiers.new('CYCLES')


def figure(name):
    """Builds one figure into its own collection, upright (Z is up), below one empty that moves all of it."""
    scene = bpy.context.scene
    before = set(bpy.data.objects)
    stuff = set(bpy.data.materials)
    hinges = FIGURES[name][0]()
    new = [o for o in bpy.data.objects if o not in before]
    for o in new:
        o.is_holdout = False                   # the hole of the hive is a trick for the app's pictures
        o.hide_render = False
        if o.name.startswith('Inside'):        # its glow came from the colours of the mesh, which .glb does not know
            nodes, links = o.data.materials[0].node_tree.nodes, o.data.materials[0].node_tree.links
            skin = nodes['Principled BSDF']
            links.remove(skin.inputs['Emission Color'].links[0])
            links.new(nodes['Attribute'].outputs['Color'], skin.inputs['Base Color'])
            skin.inputs['Emission Color'].default_value, skin.inputs['Emission Strength'].default_value = bees.lin('#FF9A1F'), 0.12
    if hinges:
        beat(hinges)
    group = bpy.data.collections.new(name)
    scene.collection.children.link(group)
    root = bpy.data.objects.new(name, None)
    root.empty_display_type, root.empty_display_size = 'CIRCLE', 1.3
    root.rotation_euler = (math.radians(90), 0, 0)
    group.objects.link(root)
    for o in new:
        for c in list(o.users_collection):
            c.objects.unlink(o)
        group.objects.link(o)
        if o.parent is None:
            o.parent = root
        o.name = f'{name} · {re.sub(r"[.][0-9]+$", "", o.name)}'
        if o.data:
            o.data.name = o.name
    for m in set(bpy.data.materials) - stuff:
        m.name = f'{name} · {re.sub(r"[.][0-9]+$", "", m.name)}'
    return group, root


def stage(name, size, samples=48):
    """Light and camera of the app's pictures, turned with the figure so that Z is up."""
    scene = bees.setup_scene(size, samples, FIGURES[name][1], FIGURES[name][2])
    turn = bpy.data.objects.new('Studio', None)
    turn.rotation_euler = (math.radians(90), 0, 0)
    scene.collection.objects.link(turn)
    for o in list(scene.collection.objects):
        if o.type in ('LIGHT', 'CAMERA'):
            o.parent = turn
    scene.render.fps, scene.frame_start, scene.frame_end = 24, 1, 24
    return scene


def save(path):
    bpy.context.preferences.filepaths.save_version = 0
    bpy.ops.wm.save_as_mainfile(filepath=path, compress=True)


def main():
    argv = sys.argv[sys.argv.index('--') + 1:]
    out, opt = os.path.abspath(argv[0]), argv[1:]
    names = [n for n in FIGURES if '--only' not in opt or file_name(n) in opt[opt.index('--only') + 1].split(',')]
    size = int(opt[opt.index('--preview') + 1]) if '--preview' in opt else 0
    for folder in ('blend', 'glb', 'pictures'):
        os.makedirs(os.path.join(out, folder), exist_ok=True)
    for name in names:
        scene = stage(name, size or 1024)
        group, root = figure(name)
        scene.frame_set(1)
        save(os.path.join(out, 'blend', file_name(name) + '.blend'))
        for o in group.objects:                # the .glb is for looking at it anywhere: fewer triangles in the tubes
            if o.type == 'CURVE':
                o.data.resolution_u, o.data.bevel_resolution = 6, 2
        bpy.ops.object.select_all(action='DESELECT')
        for o in group.objects:
            o.select_set(True)
        bpy.ops.export_scene.gltf(filepath=os.path.join(out, 'glb', file_name(name) + '.glb'), use_selection=True, export_apply=True,
                                  export_animations=True, export_force_sampling=True, export_yup=True)
        if size:
            bpy.ops.wm.open_mainfile(filepath=os.path.join(out, 'blend', file_name(name) + '.blend'))
            scene = bpy.context.scene          # the picture shows the file as it was saved
            scene.render.filepath = os.path.join(out, 'pictures', file_name(name) + '.png')
            bpy.ops.render.render(write_still=True)
        print('MODEL', name, flush=True)
    if len(names) == len(FIGURES):             # all in one file, each marked for Blender's asset browser
        scene = stage('Queen', 1024)
        for i, name in enumerate(names):
            group, root = figure(name)
            root.location = ((i % 6) * 4.2, 0, -(i // 6) * 4.2)
            group.asset_mark()
        save(os.path.join(out, 'kovan-z-library.blend'))
        print('LIBRARY', len(names), flush=True)


if __name__ == '__main__':
    main()
