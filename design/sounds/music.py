"""The music of the opening: pieces to choose from, made here from wings, sines and noise like the other sounds. No
recording, no human voice and no file of anybody else.

Every piece begins as the opening of sounds.py, which follows the scene, and grows out of its last notes: at START the hive
is there, and the band has come in underneath. Nothing falls and nothing hits. The first version did, with a club beat, and it
was too hard for an app that a person opens many times a day.

    honey    slow     no drum: a kalimba and humming bees
    evening  slow     in the minor, a piano under felt, a brush
    meadow   medium   a hand drum
    comb     medium   finger snaps
    sunrise  medium   notes that climb like light
    feast    lively   a soft dance

walk.py holds the seventh.

The songs need no words. Two things follow the language of the app: the bees call "vız vız" or "buzz buzz", and in Turkish the
tune has its small ornaments and wooden spoons join the drums, where English hands snap or clap.

    python3 music.py OUT-FOLDER        writes song-<name>-en.wav and song-<name>-tr.wav, 48 kHz (numpy only)
"""
import sys
import wave
from pathlib import Path
from typing import NamedTuple

import numpy as np

import sounds
import wings
from sounds import RATE, kalimba, place, room, seconds
from wings import bell, beside, call, colour, flight, high, low, saw, sing

START = 2.95      # the camera is through the gate (HiveOpening in SplashView.swift): change them together
RING = 2.2        # how long the last chord sounds
NOTES = {"C#": -8, "D": -7, "E": -5, "F#": -3, "G": -2, "A": 0, "B": 2}
ABOVE = {"D": "E", "E": "F#", "F#": "G", "A": "B", "B": "C#"}


def pitch(name):
    return 440 * 2 ** (NOTES[name[:-1]] / 12 + int(name[-1]) - 4)


def tune(line):
    """"A5:1 F#5:.5 -:1" as (beat, length, note)."""
    at, notes = 0.0, []
    for word in line.split():
        name, length = word.split(":")
        if name != "-":
            notes.append((at, float(length), name))
        at += float(length)
    return notes


class Piece(NamedTuple):
    beats: int            # in a minute
    chords: str           # two beats for each: "D3 A3 D4 F#4 / B2 ..."; the first note is the ground
    last: str
    tune: list
    lead: str = "kalimba"
    drums: str = ""       # none, hand, snap, brush or feast
    climbs: bool = False  # small notes that go up through the chord
    hum: float = 1.0
    bee: float = 1.0      # how much of the tune a bee sings
    ground: float = 1.0
    small: float = 0.32   # the note above the ground: what the phone's small speaker plays of the bass


D_LINE = "D3 A3 D4 F#4 / B2 F#3 B3 D4 / G2 G3 B3 D4 / A2 A3 C#4 E4"
PIECES = {
    "honey": Piece(84, D_LINE, "D3 A3 D4 F#4", tune("A5:1.5 F#5:.5 B5:2 E5:1.5 F#5:.5 D5:1 E5:1"), hum=1.25, ground=0.65),
    "evening": Piece(74, "B2 F#3 B3 D4 / G2 D3 G3 B3 / E3 G3 B3 E4 / A2 E3 A3 C#4", "B2 F#3 B3 D4 F#4",
                     tune("F#5:1 E5:.5 D5:.5 B4:1.5 D5:.5 E5:1 D5:.5 B4:.5 A4:1.5 C#5:.5"), lead="felt", drums="brush", hum=0.9, bee=0.7, ground=0.9),
    "meadow": Piece(100, D_LINE, "D3 A3 D4 F#4", tune("A5:1 F#5:.5 A5:.5 B5:1 A5:.5 F#5:.5 E5:1 F#5:.5 E5:.5 D5:.5 E5:.5 F#5:.5 E5:.5"), drums="hand"),
    "comb": Piece(112, D_LINE, "D3 A3 D4 F#4", tune("F#5:.5 A5:.5 -:.5 A5:.5 B5:.5 A5:.5 F#5:1 D5:.5 F#5:.5 -:.5 F#5:.5 E5:.5 D5:.5 E5:1"), drums="snap", hum=0.85, bee=1.5, ground=0.7, small=1.1),
    "sunrise": Piece(92, "D3 A3 D4 F#4 / G2 D3 G3 B3 / B2 F#3 B3 D4 / A2 E3 A3 C#4", "D3 A3 D4 F#4 A4", tune("-:2 D5:1 E5:1 F#5:1.5 A5:.5 B5:1 A5:1"), drums="hand", climbs=True, hum=1.2, bee=0.8, ground=0.8),
    "feast": Piece(122, D_LINE + " / G2 G3 B3 D4 / A2 A3 C#4 E4", "D3 A3 D4 F#4",
                   tune("A5:.5 A5:.5 F#5:.5 A5:.5 B5:.5 A5:.5 F#5:.5 E5:.5 D5:.5 D5:.5 B4:.5 D5:.5 E5:1 F#5:.5 E5:.5 "
                        "D5:.5 E5:.5 F#5:.5 A5:.5 E5:1 D5:.5 E5:.5"), drums="feast", hum=0.9, bee=1.8, ground=0.6, small=1.1),
}
# What plays when, in beats of one bar of four: (beat, how loud).
RHYTHMS = {
    "hand": {"skin": ((0, 1), (2, .85), (3.5, .55)), "finger": ((1, 1), (1.5, .5), (2.5, .5), (3, 1)), "spoons": ((1.5, .7), (3, 1))},
    "snap": {"skin": ((0, .5), (1.5, .3), (2, .5)), "hands": ((1, 1), (3, 1)), "spoons": ((1, .9), (2.5, .6), (3, .9))},
    "brush": {"skin": ((0, .6), (2.5, .4)), "brush": ((1, 1), (2, .4), (3, 1))},
    "feast": {"skin": ((0, .5), (1, .35), (2, .5), (3, .35), (3.5, .25)), "hands": ((1, 1), (3, 1)), "brush": ((.5, .7), (1.5, .7), (2.5, .7), (3.5, .7)),
              "spoons": ((.5, .6), (1, .9), (2.5, .6), (3, .9), (3.5, .5))},
}


# MARK: the band. Every start is soft: it takes some milliseconds, not one.

def noise(length):
    return wings.random.standard_normal(int(length * RATE))


def ease(y, up, down):
    """Comes and goes like a breath."""
    n = y.shape[-1]
    a, b = min(n // 2, int(up * RATE)), min(n // 2, int(down * RATE))
    loud = np.ones(n)
    loud[:a] = 0.5 - 0.5 * np.cos(np.linspace(0, np.pi, a))
    loud[n - b:] *= 0.5 + 0.5 * np.cos(np.linspace(0, np.pi, b))
    return y * loud


def skin():
    """A hand drum in the middle."""
    t = seconds(0.40)
    tone = np.sin(2 * np.pi * np.cumsum(84 + 34 * np.exp(-t / 0.03)) / RATE) * np.exp(-t / 0.13)
    return (tone + 0.25 * colour(noise(0.40), low(420), high(110)) * np.exp(-t / 0.05)) * np.minimum(1, t / 0.007)


def finger():
    """The same drum at its edge, with one finger."""
    t = seconds(0.20)
    return 0.42 * colour(noise(0.20), low(1100), high(220)) * np.exp(-t / 0.028) * np.minimum(1, t / 0.004)


def hands():
    """Somebody snaps along, not close by."""
    t = seconds(0.16)
    return 0.80 * colour(noise(0.16), bell(1650, 5, 2.0), high(700), low(3200)) * np.exp(-t / 0.020) * np.minimum(1, t / 0.002)


def spoons():
    """Two wooden spoons meet twice, softly."""
    t = seconds(0.10)
    wood = lambda at: np.where(t >= at, sum(np.sin(2 * np.pi * f * (t - at)) for f in (1180, 1760)) * np.exp(-np.maximum(t - at, 0) / 0.008) * np.minimum(1, np.maximum(t - at, 0) / 0.0015), 0)
    return 0.20 * (wood(0) + 0.7 * wood(0.024))


def brush():
    t = seconds(0.26)
    return 0.30 * colour(noise(0.26), high(1300), low(3600)) * np.exp(-t / 0.055) * np.minimum(1, t / 0.018)


def felt(f, length, strength=0.5):
    """A piano with felt between hammer and string."""
    t = seconds(length)
    tone = sum(a * np.sin(2 * np.pi * f * k * t * (1 + 0.0003 * k * k)) * np.exp(-t * (1.4 + 1.5 * k)) for k, a in ((1, 1), (2, 0.34), (3, 0.12), (4, 0.04)))
    hammer = 0.10 * colour(noise(length)[: len(t)], low(500), high(120)) * np.exp(-t / 0.03)
    return ease(2 * strength * (tone + hammer) * np.minimum(1, t / 0.009), 0, 0.35)


def ground(f, length, small):
    """A round bass. A phone's small speaker plays only the notes above it."""
    t = seconds(length)
    return ease(sum(a * np.sin(2 * np.pi * k * f * t) for k, a in ((1, 1 - 0.35 * small), (2, small), (3, 0.38 * small), (4, 0.20 * small))) * np.exp(-t / 0.9), 0.018, 0.10)


def breath(length):
    """The air of the wings behind a note: what is missing when a sound seems to stand behind a curtain."""
    n = int(length * RATE)
    flutter = 0.65 + 0.35 * np.sin(2 * np.pi * 23 * np.arange(n) / RATE)
    return ease(colour(noise(length)[:n], high(2700, 3), low(7200, 2)) * flutter, 0.05, 0.12)


def hum(names, length):
    """Many wings hold a chord, far behind."""
    n = int(length * RATE)
    y = np.zeros((2, n))
    for name in names:
        for k, cents in enumerate((-13, -7, -2, 3, 8, 14)):
            beat = 1 - 0.5 * (0.5 + 0.5 * np.sin(2 * np.pi * (19 + 3 * k) * np.arange(n) / RATE + k))
            y += beside(saw(pitch(name) * 2 ** (cents / 1200), n, wings.random.random()) * beat, 0.7 * (-1) ** k) / 1.2
    return colour(y, high(210), low(1700)) / (3.2 * len(names))


LEADS = {"kalimba": lambda f: 0.30 * kalimba(f, 1.7, 0.50), "felt": lambda f: 0.36 * felt(f, 1.9)}


# MARK: one song

def play(name, language):
    piece, is_turkish = PIECES[name], language == "tr"
    beat = 60 / piece.beats
    chords = [chord.split() for chord in piece.chords.split("/")]
    beats = 2 * len(chords)
    end = START + beats * beat
    band = np.zeros((int((end + RING) * RATE), 2))
    at = lambda b: START + b * beat
    lead = LEADS[piece.lead]

    def add(y, when, loud=1.0, side=0.0):
        if y.ndim == 1:
            place(band, loud * y, when, side)
        else:
            i = int(when * RATE)
            part = y[:, : len(band) - i].T
            band[i:i + len(part)] += loud * part

    for i, chord in enumerate(chords):
        add(ease(hum(chord[1:], 2 * beat + 0.30), 0.22, 0.30), at(2 * i) - 0.06, 0.60 * piece.hum)
        add(ground(pitch(chord[0]), 1.9 * beat, piece.small), at(2 * i), 0.34 * piece.ground)
        if piece.climbs:
            ladder = [2 * pitch(n) for n in chord[1:]] + [4 * pitch(chord[1])]
            for k in range(4):
                add(kalimba(ladder[k], 1.0, 0.35), at(2 * i + 0.5 * k), 0.10 + 0.012 * i, 0.5 - 0.33 * k)
    last = piece.last.split()
    add(ease(hum(last, RING - 0.2), 0.20, 1.9), end - 0.06, 0.66 * piece.hum)
    add(ground(pitch(last[0]), 1.8, piece.small), end, 0.34 * piece.ground)
    for i, note in enumerate(last[1:] + [last[1]]):
        add(lead(pitch(note) * (2 if i < len(last) - 1 else 4)), end + 0.11 * i, 0.75, -0.4 + 0.27 * i)

    for b, length, note in piece.tune:
        f = pitch(note)
        if is_turkish and b % 2 == 0 and b > 0:       # a quick note from above, as a singer turns into a tone
            above = ABOVE[note[:-1]]
            add(lead(pitch(above + str(int(note[-1]) + (above == "C#")))), at(b) - 0.055, 0.42, 0.1)
        add(lead(f), at(b), 1.0, 0.22 * np.sin(2.1 * b))
        voice = colour(sing(f / 2, length * beat + 0.10, 0.5, -0.8), low(2100), high(200))
        add(ease(voice, 0.045, 0.09), at(b), 0.14 * piece.bee, -0.35)
        add(breath(length * beat + 0.16), at(b) - 0.02, 0.092 * (1.0 if b % 2 == 0 else 0.7), 0.5 * np.sin(1.7 * b))

    # Bees cross the picture, and two of them call.
    for when, pitches, sides in ((START - 0.3, (262, 294, 247), (-1, 0, 1)), (at(0.33 * beats), (294, 247, 262), (1, 0.1, -1)),
                                 (at(0.66 * beats), (247, 294, 277), (-1, 0, 1)), (end + 0.25, (262, 247, 208), (0, 0.5, 1))):
        add(ease(flight(1.7, pitches, sides, (0, 0.7, 1, 0), near=2800), 0.3, 0.4), when, 0.25)
    for b, loud, side in ((3, 0.28, 0.45), (beats + 0.9, 0.30, 0.35)):
        for k, up in enumerate((1.0, 1.122)):
            add(ease(colour(call(language, up * pitch("D4"), 0.26), low(3400), high(200)), 0.02, 0.06), at(b + 0.5 * k), loud, side)

    drums = {"skin": (skin(), 0.42, 0.0), "finger": (finger(), 0.38, 0.3), "hands": (hands(), 0.36, 0.15), "brush": (brush(), 0.34, -0.2), "spoons": (spoons(), 0.60, -0.45)}
    for drum, hits in RHYTHMS.get(piece.drums, {}).items():
        if (drum == "spoons" and not is_turkish) or (drum == "hands" and is_turkish):
            continue
        sound, loud, side = drums[drum]
        for bar in range(beats // 4):
            for b, strength in hits:
                add(sound, at(4 * bar + b), loud * strength, side)
    if piece.drums:
        add(drums["skin"][0], end, 0.40)

    # The band comes in under the last notes of the opening, over more than a second.
    t = np.arange(len(band)) / RATE
    whole = 0.55 * room(band, 0.42, 1.1) * np.interp(t, (0, START - 0.9, START + 0.5), (0, 0, 1))[:, None]
    scene = sounds.opening()
    whole[: len(scene)] += scene
    # The first three notes of the motif over the first wings, as a question. The name of the app gives the answer at 1.63.
    first = np.zeros((int(2.6 * RATE), 2))
    for when, note, side in ((0.30, "D5", -0.35), (0.50, "F#5", 0.0), (0.70, "A5", 0.35)):
        place(first, 0.17 * kalimba(pitch(note), 1.7, 0.55), when, side)
        place(first, 0.020 * breath(0.34), when, -side)
    whole[: len(first)] += room(first, 0.42, 1.1)
    whole = sounds.soft(whole, 90, 9500)
    out = int(1.2 * RATE)
    whole[-out:] *= (np.cos(np.linspace(0, np.pi, out)) / 2 + 0.5)[:, None]
    # Every piece is as loud as the others to the ear, and the opening before it a little louder than the band.
    heard = whole[int(START * RATE):int(end * RATE)]
    return whole * min(0.085 / np.sqrt((heard ** 2).mean()), 0.70 / np.abs(whole).max())


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    folder.mkdir(parents=True, exist_ok=True)
    for name in sys.argv[2:] or PIECES:
        for language in ("en", "tr"):
            track = play(name, language)
            with wave.open(str(folder / f"song-{name}-{language}.wav"), "wb") as f:
                f.setnchannels(2), f.setsampwidth(2), f.setframerate(RATE)
                f.writeframes((np.clip(track, -1, 1) * 32767).round().astype("<i2").tobytes())
            print(f"song-{name}-{language}: {len(track) / RATE:.2f} s")
