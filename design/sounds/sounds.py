"""The sounds of KOVAN, made here from sines and noise: no recording and no file of anybody else.

One motif, D F# A B D, on a small kalimba in a warm wooden room; in the opening it lies over the name. Every other sound is a
piece of it, so the ear knows the app from one note. The opening follows HiveOpening in SplashView.swift to the tenth of a
second; change them together.

    python3 sounds.py OUT-FOLDER        writes WAV files, 48 kHz (numpy only)
"""
import sys
import wave
from pathlib import Path

import numpy as np

RATE = 48_000
D4, Fs4, A4, B4, D5, Fs5, A5, B5, D6 = (440 * 2 ** (n / 12) for n in (-7, -3, 0, 2, 5, 9, 12, 14, 17))
random = np.random.default_rng(1609)   # the same sounds at every run


def seconds(length):
    return np.arange(int(length * RATE)) / RATE


def soft(x, low, high):
    """Keeps what lies between two frequencies, with gentle slopes."""
    spectrum, f = np.fft.rfft(x, axis=0), np.fft.rfftfreq(len(x), 1 / RATE)
    gain = 1 / (1 + (f / high) ** 4) * (1 - 1 / (1 + (f / low) ** 4))
    return np.fft.irfft(spectrum * (gain[:, None] if x.ndim == 2 else gain), len(x), axis=0)


def kalimba(pitch, length=1.6, strength=1.0):
    """A metal tongue over a hollow piece of wood: a pure tone, a quick bright start, the thumb, the body."""
    t = seconds(length)
    tone = np.sin(2 * np.pi * pitch * t) * np.exp(-t / (0.62 * (587 / pitch) ** 0.5))
    tone += 0.22 * np.sin(2 * np.pi * pitch * 2.003 * t) * np.exp(-t / 0.22)
    tone += 0.10 * strength * np.sin(2 * np.pi * pitch * 5.42 * t) * np.exp(-t / 0.045)
    tone += 0.35 * np.sin(2 * np.pi * 146.8 * t) * np.exp(-t / 0.07)
    thumb = soft(random.normal(size=len(t)), 700, 3200) * np.exp(-t / 0.006)
    out = tone + 0.25 * strength * thumb
    end = np.minimum(1, (length - t) / (0.35 * length))   # the tongue comes to rest, it is never cut off
    return strength * out * np.minimum(1, t / 0.0025) * end * end * (3 - 2 * end)


def wings(start, end, length, loud):
    """One bee flies by: a low hum whose pitch bends as she passes. Never the sharp buzz of an insect at the ear."""
    t = seconds(length)
    pitch = start + (end - start) * (t / length) ** 1.5 + 2.2 * np.sin(2 * np.pi * 6.1 * t)
    phase = 2 * np.pi * np.cumsum(pitch) / RATE
    hum = sum(np.sin(h * phase + h) / h ** 1.7 for h in range(1, 9)) * (1 + 0.18 * np.sin(2 * np.pi * 23 * t))
    return loud * hum * np.sin(np.pi * t / length) ** 2


def place(track, sound, at, side=0.0):
    """Lays a mono sound into the stereo track. side: -1 left, 0 middle, 1 right; an array moves it."""
    begin = int(at * RATE)
    part = sound[: max(0, len(track) - begin)]
    side = np.broadcast_to(side, len(sound))[: len(part)]
    angle = (side + 1) * np.pi / 4
    track[begin : begin + len(part), 0] += part * np.cos(angle) * 2 ** 0.5
    track[begin : begin + len(part), 1] += part * np.sin(angle) * 2 ** 0.5


def room(track, wet, length=1.1):
    """A small wooden room: warm, wide, gone soon."""
    t = seconds(length)
    answer = random.normal(size=(len(t), 2)) * np.exp(-t / 0.24)[:, None] * np.minimum(1, t / 0.012)[:, None]
    answer = soft(answer, 180, 3600)
    answer /= np.sqrt((answer ** 2).sum(axis=0))
    n = len(track) + len(answer)
    heard = np.fft.irfft(np.fft.rfft(track, n, axis=0) * np.fft.rfft(answer, n, axis=0), n, axis=0)[: len(track)]
    return track + wet * heard


def finish(track, peak, out=0.12):
    """Nothing below what a phone can play, no click at either end, and one known height."""
    track = soft(track, 90, 15_000)
    n, m = int(out * RATE), int(0.002 * RATE)
    track[-n:] *= (np.cos(np.linspace(0, np.pi, n)) / 2 + 0.5)[:, None]
    track[:m] *= np.linspace(0, 1, m)[:, None]
    return track * peak / np.abs(track).max()


def opening():
    track = np.zeros((int(4.0 * RATE), 2))
    # 0.00 the hive springs up: a soft knock on wood and a breath of warmth
    t = seconds(0.5)
    knock = np.sin(2 * np.pi * (105 + 60 * np.exp(-t / 0.03)) * t) * np.exp(-t / 0.09)
    place(track, 0.55 * knock * np.minimum(1, t / 0.004), 0.10)
    t = seconds(3.4)
    glow = sum(a * np.sin(2 * np.pi * f * t + p) for f, a, p in
               ((D4 / 2, 0.5, 0), (D4 / 2 * 1.003, 0.4, 1), (A4 / 2, 0.45, 2), (A4 / 2 * 0.998, 0.3, 0.5), (D4, 0.22, 1.5), (Fs4, 0.13, 0.7)))
    place(track, 0.17 * glow * np.sin(np.pi * np.minimum(1, t / 3.4)) ** 1.2 * (0.35 + 0.65 * np.minimum(1, t / 1.8)), 0.12)
    # 0.34 workers leave and come home
    for at, a, b, length, loud, left, right in ((0.34, 228, 205, 0.95, 0.075, 0.1, -0.9), (0.50, 262, 236, 0.95, 0.06, -0.1, 0.95),
                                                (0.95, 205, 232, 0.9, 0.055, 0.85, 0.0), (1.25, 246, 262, 0.85, 0.045, -0.8, 0.0)):
        place(track, wings(a, b, length, loud), at, np.linspace(left, right, int(length * RATE)))
    # 0.98 the queen comes out: two notes that rise with her
    place(track, 0.30 * kalimba(A4), 0.98, -0.15)
    place(track, 0.36 * kalimba(D5), 1.28, 0.1)
    # 1.63 the name appears: the motif
    for i, (pitch, strength) in enumerate(zip((D5, Fs5, A5, B5, D6), (0.62, 0.62, 0.66, 0.66, 0.85))):
        place(track, 0.55 * kalimba(pitch, 2.0, strength), 1.63 + 0.085 * i, -0.5 + 0.25 * i)
    place(track, 0.20 * kalimba(D5, 2.0), 1.98, 0)
    # 2.38 the flight through the gate: a breath of air that opens
    t = seconds(0.75)
    air = random.normal(size=len(t))
    low, high = soft(air, 220, 700), soft(air, 600, 2600)
    p = t / 0.75
    place(track, 0.16 * (low * (1 - p) + high * p) / 0.12 * 0.35 * np.sin(np.pi * p ** 0.8) ** 2, 2.36)
    return finish(room(track, 0.42), 0.60, 0.7)


def short(notes, length, wet=0.30, peak=0.5):
    track = np.zeros((int(length * RATE), 2))
    for at, pitch, strength, side in notes:
        place(track, kalimba(pitch, length, strength), at, side)
    return finish(room(track, wet, 0.8), peak, 0.25)


SOUNDS = {
    "opening": opening,
    # The queen calls: the end of the motif, twice, as the phone gives two beats. Clear, never an alarm.
    "calls": lambda: short([(0, A5, 0.75, -0.1), (0.13, D6, 0.9, 0.1), (0.46, A5, 0.55, -0.1), (0.59, D6, 0.7, 0.1)], 1.7, peak=0.48),
    # Honey comes home: the warm middle of the motif, falling like a drop.
    "honey": lambda: short([(0, A5, 0.55, 0.1), (0.09, Fs5, 0.6, 0), (0.20, D5, 0.8, -0.1)], 1.4, peak=0.42),
    # An answer or a message has gone: one light note upwards.
    "sent": lambda: short([(0, B5, 0.45, 0), (0.06, D6, 0.6, 0.1)], 0.9, wet=0.22, peak=0.34),
    # It did not go: two low notes down. It says "look", not "wrong".
    "failed": lambda: short([(0, A4, 0.7, 0), (0.16, Fs4, 0.75, 0)], 1.1, peak=0.30),
}

if __name__ == "__main__":
    folder = Path(sys.argv[1])
    folder.mkdir(parents=True, exist_ok=True)
    for name, make in SOUNDS.items():
        track = make()
        with wave.open(str(folder / f"{name}.wav"), "wb") as f:
            f.setnchannels(2), f.setsampwidth(2), f.setframerate(RATE)
            f.writeframes((np.clip(track, -1, 1) * 32767).round().astype("<i2").tobytes())
        print(f"{name}: {len(track) / RATE:.2f} s, peak {20 * np.log10(np.abs(track).max()):.1f} dB")
