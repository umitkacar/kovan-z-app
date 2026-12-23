"""Five sets of the same eight sounds. The notes, their meaning and their length are those of sounds.py; each set has an
instrument of its own, made here from sines and a little noise. Nothing begins hard and nothing hisses.

    python3 sets.py OUT-FOLDER        writes <set>-<sound>.wav, 48 kHz
"""
import sys
import wave
from pathlib import Path

import numpy as np

import sounds
from sounds import A4, A5, B4, B5, D5, D6, Fs4, Fs5, RATE, finish, kalimba, place, room, seconds, soft

random = np.random.default_rng(2026)


def begin(t, length):
    """A soft start; the end is let go, not cut."""
    return np.sin(np.pi / 2 * np.minimum(1, t / length)) ** 2


def wood(pitch, length, strength=1.0):
    """A small marimba, a wool mallet: the bar, its fourth partial for a moment, the tube under it."""
    t = seconds(length)
    ring = 0.30 * (587 / pitch) ** 0.7
    out = np.sin(2 * np.pi * pitch * t) * np.exp(-t / ring) + 0.20 * strength * np.sin(2 * np.pi * 3.93 * pitch * t) * np.exp(-t / 0.028)
    out += 0.22 * np.sin(2 * np.pi * pitch / 2 * t) * np.exp(-t / 0.05)
    return strength * out * begin(t, 0.004)


def drop(pitch, length, strength=1.0, up=True):
    """Honey that falls into honey: a round tone that glides to its note, and a smaller one behind it."""
    t = seconds(length)
    out = np.zeros(len(t))
    for late, small, width in ((0.0, 1.0, 0.030), (0.085, 0.30, 0.022)):
        u = np.maximum(0, t - late)
        glide = pitch * (1 + (-0.34 if up else 0.30) * np.exp(-u / width))
        out += small * np.sin(2 * np.pi * np.cumsum(glide * (t >= late)) / RATE) * np.exp(-u / (0.16 * (587 / pitch) ** 0.4)) * begin(u, 0.006) * (t >= late)
    return strength * out


def bell(pitch, length, strength=1.0):
    """A glass touched with a finger: nearly one tone, a second one far above it, very small."""
    t = seconds(length)
    out = sum(np.sin(2 * np.pi * pitch * apart * t) for apart in (0.9988, 1.0012)) / 2 * np.exp(-t / 0.55)
    if 2.76 * pitch < 3600:
        out = out + 0.07 * strength * np.sin(2 * np.pi * 2.76 * pitch * t) * np.exp(-t / 0.12)
    return strength * out * begin(t, 0.014)


def felt(pitch, length, strength=1.0):
    """A piano with felt between hammer and string: few overtones, two strings, the hammer as a breath of low wood."""
    t = seconds(length)
    out = sum(np.sin(2 * np.pi * pitch * h * apart * (1 + 0.0004 * h * h) * t + h) * np.exp(-t * (1 + 0.55 * h) / 0.95) / h ** 2.3
              for h in range(1, 6) for apart in (0.9994, 1.0007)) / 2
    thump = soft(random.normal(size=len(t)), 90, 420) * np.exp(-t / 0.018)
    return strength * soft(out + 0.35 * thump, 80, 2400) * begin(t, 0.016)


def higher(voice, much=0.9):
    """The small speaker of a phone hardly plays what lies under 500 Hz. The octave above carries such a note."""
    return lambda pitch, length, strength=1.0, **way: voice(pitch, length, strength, **way) + much * voice(2 * pitch, length, strength, **way)


def play(voice, notes, length, wet, peak):
    """As short() in sounds.py: at, note, strength, side."""
    track = np.zeros((int(length * RATE), 2))
    for at, pitch, strength, side in notes:
        n = length - at
        rest = np.clip((n - seconds(n)) / (0.35 * n), 0, 1)
        place(track, voice(pitch, n, strength) * rest * rest * (3 - 2 * rest), at, side)
    return finish(room(track, wet, 0.8), peak, 0.25)


def touch(voice, pitch, length, peak, **way):
    """The same instrument, stopped by the finger."""
    t = seconds(length)
    mono = voice(pitch, length, 1.0, **way) * np.exp(-t / (0.30 * length))
    return finish(np.stack([mono, mono], axis=1), peak, 0.02)


NOTES = {   # as in SOUNDS: note, length, room, height beside the first set
    "calls": (((0, A5, 0.75, -0.1), (0.13, D6, 0.9, 0.1), (0.46, A5, 0.55, -0.1), (0.59, D6, 0.7, 0.1)), 1.7, 0.30, 1.0),
    "honey": (((0, A5, 0.55, 0.1), (0.09, Fs5, 0.6, 0), (0.20, D5, 0.8, -0.1)), 1.4, 0.30, 0.86),
    "sent": (((0, B5, 0.45, 0), (0.06, D6, 0.6, 0.1)), 0.9, 0.22, 0.70),
    "failed": (((0, A4, 0.7, 0), (0.16, Fs4, 0.75, 0)), 1.1, 0.30, 0.80),
}
TOUCHES = {"tap": (D5, 0.085), "back": (A4, 0.085), "key": (A5, 0.075), "enter": (B4, 0.11)}
# The height of the call: it has to be heard, so it is equally loud in every set (about -16.5 LUFS). Then of the other three
# long ones, and of a touch.
SETS = {"wood": (wood, 0.47, 0.40, 0.19), "drop": (drop, 0.555, 0.38, 0.18), "bell": (bell, 0.455, 0.27, 0.12), "felt": (felt, 0.443, 0.34, 0.16)}


def everything():
    # The first set is the one of sounds.py. Its touches are a little quieter than they were, as in the other sets, and
    # its "failed" has the octave above, so that a phone can say it.
    sounds.opening()   # first there too: the noise of the room is then the same, sample for sample
    for name in ("calls", "honey", "sent"):
        yield f"wings-{name}", sounds.SOUNDS[name]()
    notes, length, wet, _ = NOTES["failed"]
    yield "wings-failed", play(higher(kalimba), notes, length, wet, 0.38)
    yield "wings-tap", sounds.touch(D5, 5, 0.19)
    yield "wings-back", sounds.touch(A4, -5, 0.19)
    yield "wings-key", sounds.tap(D6, 560, peak=0.18)
    yield "wings-enter", sounds.tap(A5, 430, 0.11, 0.20)
    for name, (voice, call, loud, quiet) in SETS.items():
        for sound, (notes, length, wet, height) in NOTES.items():
            yield f"{name}-{sound}", play(higher(voice) if sound == "failed" else voice, notes, length, wet, call if sound == "calls" else loud * height)
        for sound, (pitch, length) in TOUCHES.items():
            way = {"up": sound != "back"} if voice is drop else {}
            yield f"{name}-{sound}", touch(higher(voice, 0.6) if pitch < 500 else voice, pitch, length, quiet * (1.05 if sound == "enter" else 0.95 if sound == "key" else 1), **way)


if __name__ == "__main__":
    folder = Path(sys.argv[1])
    folder.mkdir(parents=True, exist_ok=True)
    for name, track in everything():
        with wave.open(str(folder / f"{name}.wav"), "wb") as f:
            f.setnchannels(2), f.setsampwidth(2), f.setframerate(RATE)
            f.writeframes((np.clip(track, -1, 1) * 32767).round().astype("<i2").tobytes())
        print(f"{name}: {len(track) / RATE:.3f} s, peak {20 * np.log10(np.abs(track).max()):.1f} dB")
