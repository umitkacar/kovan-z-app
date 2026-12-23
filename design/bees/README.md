# The characters of KOVAN

Four workers, the queen, the hive, a honey cell and two flowers. Everything is modelled and rendered from code: `bees.py`
builds each figure in Blender and renders it, `pack.py` turns the renders into the picture catalog of the app. No image,
texture or model file goes in, so every picture in `ios/KovanApp/Bees.xcassets` can be made again.

| Worker | Her mark |
|---|---|
| scout | goggles on the forehead |
| rover | a scarf in the wind |
| builder | a strap and a pouch |
| veteran | a nick in the wing, a bandaged leg |

An agent keeps the same worker on every phone (`WorkerKind(for: name)`), so people learn to know their bees.
The queen is warm and kind: large eyes, lashes, warm cheeks, an even smile, a cream mantle. The workers have her live
eyes and a small one-sided smile; each is sure of herself. All five have real bee anatomy: a furry thorax, a waist, a
pointed abdomen. Coral is kept for "needs you" and is not used on any figure.

## Make the pictures again

Needs Blender 5.2 (Cycles; the pictures in the app were made with 5.2.2 LTS, a graphics card helps), Python 3 with Pillow and numpy, and macOS for `sips` (HEIC).

```sh
blender -b --factory-startup -P design/bees/bees.py -- /tmp/bees --quick --only scout      # a fast look
blender -b --factory-startup -P design/bees/bees.py -- /tmp/bees --size 840 --samples 176  # all pictures
python3 design/bees/pack.py /tmp/bees ios/KovanApp/Bees.xcassets
python3 design/bees/pack.py --check /tmp/bees ios/KovanApp/BeeArt.swift                     # gate numbers in the code
```

## The dance

`dance.py` lets the same characters dance: the four workers in a ring around their queen, which is a dance that real bees
have, the round dance. Fireworks in the colours of honey, wax and flowers open behind them, the last one as a honeycomb.
The app shows it for three seconds when an agent has finished (`ios/KovanApp/Dance.swift`). It keeps the times of the
sound `dance.m4a` (design/sounds): the strong notes at 0.04, 0.49, 0.94 and 1.39 s, the fireworks at 0.95, 1.39 and 1.85 s.

```sh
blender -b --factory-startup -P design/bees/dance.py -- /tmp/dance --pass sky                       # some minutes
blender -b --factory-startup -P design/bees/dance.py -- /tmp/dance --pass bees --samples 32         # half an hour or so
python3 design/bees/film.py /tmp/dance /tmp/dance/film                                              # --on light: to look at it
swiftc -O design/bees/film.swift -o /tmp/film && /tmp/film /tmp/dance/film ios/KovanApp/Film/dance.mov
```

A render that was stopped goes on where it was. `--width 576 --frames 8,46,64` is a fast look.

## Objects

`objects.py` makes things in the same look: phone, computer, padlock, question, bell, house, note, stop. For the help page, the
cards of the README, the stores and Android.

```sh
blender -b --factory-startup -P design/bees/objects.py -- /tmp/objects --size 1024 --samples 128
```

## Models to open and change

`models.py` writes every character and object as a model that a person can change: one `.blend` each with plain names, live
modifiers, light, camera and beating wings, one library with all of them for Blender's asset browser, and `.glb` for other
3D programs. The files are not kept here, they can be made again. A change made in a `.blend` does not come back into the code.

```sh
blender -b --factory-startup -P design/bees/models.py -- /tmp/models --preview 512                  # all, with pictures
blender -b --factory-startup -P design/bees/models.py -- /tmp/models --only queen,padlock
```

`ios/KovanApp/BeeArt.swift` draws them: `drawCharacter` in a `Canvas`, `BeeCharacterView`, `HiveArt`, `GateArt`,
`FlowerArt` and `HoneyCellArt` in a layout. The rules of a pose (wing beat, blink, mirror, tilt) are in
`KovanKit/CharacterPose.swift` with their tests.
