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

`ios/KovanApp/BeeArt.swift` draws them: `drawCharacter` in a `Canvas`, `BeeCharacterView`, `HiveArt`, `GateArt`,
`FlowerArt` and `HoneyCellArt` in a layout. The rules of a pose (wing beat, blink, mirror, tilt) are in
`KovanKit/CharacterPose.swift` with their tests.
