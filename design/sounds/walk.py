"""A slow walk: one of the pieces for the opening, beside those of music.py, and the only one in three beats. The opening as it
is, then the motif as a lullaby on the kalimba, bees that pass, a warm ground. Nothing rises fast, nothing lies high.

    python3 walk.py OUT-FOLDER        writes song-walk-en.wav and song-walk-tr.wav
"""
import sys, wave
from pathlib import Path
import numpy as np
import sounds as s
from sounds import RATE, kalimba, wings, place, room, soft, seconds, D4, Fs4, A4, B4, D5, Fs5, A5, B5, D6

BEAT, START, LENGTH = 60 / 84, 2.75, 12.6          # a slow walk, three beats in a bar
G4, E5, G5 = (440 * 2 ** (n / 12) for n in (-2, 7, 10))


def pad(notes, length):
    t = seconds(length); out = np.zeros((len(t), 2)); swell = np.sin(np.pi * np.minimum(1, t / length)) ** 0.8
    for i, f in enumerate(notes):
        for apart, side in ((0.998, -0.6), (1.002, 0.6)):
            tone = sum(np.sin(2 * np.pi * f * apart * h * t + i + h) / h ** 2.4 for h in (1, 2, 3))
            place(out, tone * swell * (1 + 0.10 * np.sin(2 * np.pi * (0.31 + 0.05 * i) * t + i)), 0, side)
    return out


def thumb(length, strength):
    """What makes a kalimba real: the thumb leaves the metal, a short bright breath in front of the tone."""
    t = seconds(length)
    return strength * soft(air.normal(size=len(t)), 2400, 7500) * np.exp(-t / 0.035) * np.minimum(1, t / 0.004)


def breath(length):
    """The air that wings move, far behind the tune: it comes and goes like the wind at the hive."""
    t = seconds(length); wide = np.stack([soft(air.normal(size=len(t)), 2200, 8500) for _ in range(2)], axis=1)
    return wide * (0.55 + 0.45 * np.sin(2 * np.pi * 0.23 * t - 1))[:, None] * np.minimum(1, t / 0.8)[:, None]


air = np.random.default_rng(11)


def song(language):
    track = np.zeros((int(LENGTH * RATE), 2))
    # the first three notes of the motif over the first wings: small, but there within the first second
    for at, f, strong in ((0.14, D5, 0.55), (0.40, Fs5, 0.5), (0.68, A5, 0.62)): place(track, kalimba(f, 1.7, strong) * 0.32, at, 0.3 * (at - 0.4))
    first = s.opening(); t = np.arange(len(first)) / RATE
    track[:len(first)] += first * np.clip((3.7 - t) / 1.0, 0, 1)[:, None]
    # the ground: D, G, A, D; each comes and goes over two bars' length
    for i, chord in enumerate(((D4 / 2, A4 / 2, Fs4), (G4 / 2, D4, B4), (A4 / 2, E5 / 2, Fs4 * 3 / 4 * 2), (D4 / 2, A4 / 2, Fs4))):
        p = pad(chord, 4.2) * 0.050; at = int((START - 0.6 + i * 3 * BEAT) * RATE); part = p[: max(0, len(track) - at)]; track[at:at + len(part)] += part
    tune = [(0, D5), (1, Fs5), (2, A5), (3, B5), (4.5, A5), (5, G5), (6, E5), (7, A5), (8, Fs5), (9, D5), (10, Fs5), (10.5, A5), (11, D6)]
    if language == "tr":   # the same walk with the small step of a Turkish lullaby
        Ds5 = 440 * 2 ** (6 / 12); tune = [(0, D5), (1, E5), (1.5, Fs5), (2, A5), (3, B5), (4, A5), (4.5, G5), (5, Fs5), (6, G5), (7, Fs5), (7.5, E5), (8, Ds5 * 2 ** (0.4 / 12)), (9, D5), (10, A5), (11, D6)]
    for i, (beat, f) in enumerate(tune):   # the first beat of a bar is struck a little more, as a hand does
        hand = 0.62 if beat % 3 == 0 else 0.40 + 0.10 * air.random()
        place(track, kalimba(f, 2.2, hand) * 0.33, START + beat * BEAT, 0.35 * np.sin(i * 1.3))
        place(track, thumb(0.2, 0.55 * hand), START + beat * BEAT, 0.35 * np.sin(i * 1.3))
    for beat, f in ((0, D4), (3, G4), (6, A4), (9, D4)): place(track, kalimba(f, 2.0, 0.4) * 0.24, START + beat * BEAT, 0)
    rng = np.random.default_rng(7)
    for i in range(9):
        a = 205 + 60 * rng.random(); side = 1 if i % 2 else -1; n = 1.5
        place(track, wings(a, a + rng.uniform(-22, 22), n, 0.034), 2.6 + i * 0.92, np.linspace(-0.9 * side, 0.9 * side, int(n * RATE)))
    track += 0.0095 * breath(LENGTH)[: len(track)]
    whole = soft(room(track, 0.42), 80, 9000)
    out = int(1.8 * RATE); whole[-out:] *= (np.cos(np.linspace(0, np.pi, out)) / 2 + 0.5)[:, None]
    return whole * 0.45 / np.abs(whole).max()


folder = Path(sys.argv[1]); folder.mkdir(parents=True, exist_ok=True)
for l in ("tr", "en"):
    x = song(l)
    with wave.open(str(folder / f"song-walk-{l}.wav"), "wb") as f:
        f.setnchannels(2), f.setsampwidth(2), f.setframerate(RATE); f.writeframes((x * 32767).round().astype("<i2").tobytes())
