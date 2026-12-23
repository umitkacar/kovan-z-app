"""What the bees say: a voice for each state of an agent, and five pitches, so that an agent keeps her own in every state.

  working   busy and alive: the hum climbs and flies away to the right
  idle      she comes home: it falls, slows down and settles with a soft touch of wood
  blocked   she asks: two short buzzes that rise, the second higher
  done      glad: a turn upwards around the listener, and a drop of honey
  down      the wings run down and stop (one for all)
  unknown   unsure: up, and down again (one for all)

The names are those of BeeVoice in KovanKit. Warm and small, never the sharp buzz of an insect at the ear: hardly anything
above 4 kHz. But the hum of a wing alone, some 250 Hz, is lost in the small speaker of a phone, so her edge between 500 Hz and
2.5 kHz carries the voice.

    python3 voices.py OUT-FOLDER        writes WAV files, 48 kHz (numpy only)
"""
import sys
import wave
from pathlib import Path

import numpy as np

from sounds import A4, B4, D4, RATE, Fs4, finish, kalimba, place, room, seconds, soft

PITCHES = (B4 / 2, D4, Fs4, A4, B4)          # working1 to working5, and so on
WINGS = 0.75                                 # the hum lies below the note of the agent


def along(length, *points):
    """A smooth way through points at equal distances."""
    u = np.linspace(0, len(points) - 1, int(length * RATE))
    at = np.minimum(u.astype(int), len(points) - 2)
    t = u - at
    t = t * t * (3 - 2 * t)
    points = np.asarray(points, dtype=float)
    return points[at] * (1 - t) + points[at + 1] * t


def hum(pitch, loud, beat, deep=0.22, bright=2300):
    """Two wings a hair apart. pitch, loud and beat (how fast she beats, in Hz) are curves of equal length."""
    t = np.arange(len(pitch)) / RATE
    flutter = 1 + deep * np.sin(2 * np.pi * np.cumsum(np.broadcast_to(beat, len(pitch))) / RATE)
    out = np.zeros(len(pitch))
    for apart, share in ((1.0, 0.6), (1.011, 0.4)):
        phase = 2 * np.pi * np.cumsum(pitch * apart + 3.0 * np.sin(2 * np.pi * 7.3 * t + 9 * apart)) / RATE
        out += share * sum(np.sin(h * phase + h * h) / h ** 0.85 for h in range(1, 13))
    return soft(out * flutter, 420, bright) * loud


def track(length):
    return np.zeros((int(length * RATE), 2))


def working(note):
    f, n = note * WINGS, 0.72
    out = track(n)
    t = seconds(n)
    pitch = f * along(n, 1.0, 1.12, 1.20, 1.38) * (1 + 0.035 * np.sin(2 * np.pi * 8.5 * t))
    place(out, hum(pitch, along(n, 0, 1, 0.9, 0), along(n, 24, 31)), 0, along(n, -0.2, 0.1, 0.9))
    return finish(room(out, 0.16, 0.4), 0.24, 0.08)


def idle(note):
    f, n = note * WINGS, 0.80
    out = track(n)
    place(out, hum(f * along(n, 1.16, 0.98, 0.80), along(n, 0, 0.9, 0.55, 0), along(n, 20, 11), 0.16, 1700), 0, along(n, -0.8, 0.0))
    u = seconds(0.12)
    wood = np.sin(2 * np.pi * (190 + 70 * np.exp(-u / 0.01)) * u) * np.exp(-u / 0.022) * np.minimum(1, u / 0.002)
    place(out, 0.35 * wood, n - 0.13, 0.05)
    return finish(room(out, 0.20, 0.4), 0.24, 0.09)


def blocked(note):
    f, n = note * WINGS, 0.70
    out = track(n)
    for at, low, high, long in ((0.0, 1.0, 1.26, 0.22), (0.30, 1.26, 1.70, 0.27)):
        place(out, hum(f * along(long, low, high), along(long, 0, 1, 1, 0), 33, 0.30, 2600), at, 0.0)
    return finish(room(out, 0.18, 0.4), 0.42, 0.06)


def done(note):
    f, n = note * WINGS, 1.05
    out = track(n)
    way = 0.55
    place(out, 0.8 * hum(f * along(way, 1.0, 1.30, 1.18, 1.52), along(way, 0, 1, 0.9, 0), along(way, 24, 32)), 0, along(way, 0.0, -0.8, 0.8, 0.0))
    place(out, 0.9 * kalimba(note * 2, 0.62, 0.55), 0.42, 0.0)
    return finish(room(out, 0.28, 0.6), 0.35, 0.16)


def down():
    n = 0.95
    out = track(n)
    place(out, hum(A4 * WINGS * along(n, 1.0, 0.82, 0.58, 0.42), along(n, 0, 1, 0.55, 0), along(n, 26, 14, 5), 0.45, 1800), 0, 0.0)
    return finish(room(out, 0.20, 0.5), 0.20, 0.12)


def unknown():
    n = 0.72
    out = track(n)
    place(out, hum(Fs4 * WINGS * along(n, 0.98, 1.20, 0.90), along(n, 0, 0.9, 0.5, 0.8, 0), along(n, 17, 25, 15), 0.30, 1900), 0, along(n, -0.3, 0.3))
    return finish(room(out, 0.18, 0.4), 0.19, 0.10)


VOICES = {f"{make.__name__}{i}": (make, note) for make in (working, idle, blocked, done) for i, note in enumerate(PITCHES, 1)}
VOICES |= {"down": (down,), "unknown": (unknown,)}

if __name__ == "__main__":
    folder = Path(sys.argv[1])
    folder.mkdir(parents=True, exist_ok=True)
    for name, (make, *note) in VOICES.items():
        sound = make(*note)
        with wave.open(str(folder / f"{name}.wav"), "wb") as f:
            f.setnchannels(2), f.setsampwidth(2), f.setframerate(RATE)
            f.writeframes((np.clip(sound, -1, 1) * 32767).round().astype("<i2").tobytes())
        print(f"{name}: {len(sound) / RATE:.2f} s, peak {20 * np.log10(np.abs(sound).max()):.1f} dB")
