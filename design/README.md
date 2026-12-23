# Made from code

Every picture, film, model and sound of Hive-Z / Kovan-Z is made here from code: no picture, model, texture, sound or font of anybody else goes in. So all of it can be made again, changed, and used freely under the licence of the repository.

| Folder | What | Start with |
|---|---|---|
| [bees](bees/README.md) | the queen, four workers, the hive, a cell, flowers; the catalog of the app; the celebration film; objects in the same look; editable models | `blender -b --factory-startup -P design/bees/bees.py -- /tmp/bees --quick --only scout` |
| [hero](hero/README.md) | the moving pictures of the READMEs: the hive at work, the waggle dance, the buzzing line; the cards with the objects | `blender -b --factory-startup -P design/hero/hive_dance.py -- /tmp/hero` |
| [icon](icon) | the app icon, from the queen's portrait | `swift design/icon/render-icon.swift` |
| [sounds](sounds) | every sound and the music, from sines, noise and beating wings | `python3 design/sounds/sounds.py /tmp/snd` |

## Models for other programs

`bees/models.py` writes each figure and object as a model a person can open and change:

- one `.blend` each, with plain names (Head, Wing, Crown ...), live modifiers, a light and a camera, and wings that beat;
- one library of all of them for Blender's asset browser;
- `.glb` for other 3D programs: Windows 3D Builder, web viewers, game engines.

```sh
blender -b --factory-startup -P design/bees/models.py -- /tmp/models --preview 512
```

The files are not kept in the repository: they can be made again at any time. A change made in a `.blend` stays in that file and does not come back into the code.

## What you need

Blender 5.2 or later, Python 3 with numpy and Pillow, ffmpeg for GIFs and films, and macOS for `sips`, `afconvert` and the rounded system font of the README pictures. A graphics card makes Cycles faster; the README pictures use EEVEE and take about 6 s a frame on a Mac.

## Rules

- The figures look the same everywhere: in the app, on the store pages, in the READMEs. Build a new scene from the builders of `bees.py`; do not copy a figure.
- Every moving picture is a closed loop.
- Coral is kept for "needs you" and is used on no figure.
- A picture shows only what the app does today.
