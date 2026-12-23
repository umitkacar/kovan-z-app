# The moving pictures of the READMEs

Made here, from the same figures as the app: `hive_dance.py` builds the hive, the queen, four workers and flowers with the builders of `../bees/bees.py`, and lets them move. No model, picture or sound of anybody else goes in.

```sh
blender -b --factory-startup -P design/hero/hive_dance.py -- /tmp/hero                          # 96 frames, 1200x480
blender -b --factory-startup -P design/hero/hive_dance.py -- /tmp/dance --dance --size 520x520  # the waggle dance, close
python3 design/hero/compose.py /tmp/hero /tmp/hero-en app-en    # the ground, the comb pattern and the words: app-en, app-tr, kovan-en, kovan-tr
python3 design/hero/cards.py /tmp/objects docs/media    # four cards from the objects of bees/objects.py, both languages
python3 design/hero/buzz.py "bzz bzz" docs/media/buzz-en.svg     # the line with two buzzing bees
```

The GIFs come from the frames with `ffmpeg` (`palettegen`, then `paletteuse`), 24 frames a second, one loop of 4 seconds.

```sh
ffmpeg -framerate 24 -i /tmp/hero-en/c%03d.png -vf "scale=1000:-1:flags=lanczos,split[a][b];[a]palettegen=max_colors=160:stats_mode=full[p];[b][p]paletteuse=dither=bayer:bayer_scale=3" -loop 0 docs/media/hero-en.gif
```

- **The waggle dance** is the one of real bees: a straight run that wiggles, a half circle back on one side, the run again, a half circle back on the other side.
- Every path is a closed loop of 96 frames, so the picture never jumps.
- EEVEE, 24 samples, motion blur on the wings: about 6 seconds a frame on a Mac.

## No flicker

The light inside the gate and the honey of the comb are made once, at fixed places, and only cut by the holes of each frame.
The GIF uses ordered dithering (Bayer): error diffusion would move the pattern in every frame where a bee flies by.

```sh
python3 design/hero/gifcheck.py docs/media/hero-en.gif /tmp/hero     # every cell and the gate over 96 frames: range 0
```
