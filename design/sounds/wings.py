"""The voices of the bees, made from beating wings: a saw wave, a little air, a small mouth. numpy only.

sounds.py uses them for touches and answers, music.py for the song. They have no words of a language. Only their call follows
the language of the app: Turkish bees say "vız", English bees say "buzz".
"""
import numpy as np

RATE = 48_000
random = np.random.default_rng(7)


def colour(x, *curves):
    """One curve over all frequencies, along the last axis."""
    n = x.shape[-1]
    size = 1 << int(np.ceil(np.log2(n + 512)))
    f = np.maximum(np.fft.rfftfreq(size, 1 / RATE), 1)
    return np.fft.irfft(np.fft.rfft(x, size) * np.prod([curve(f) for curve in curves], axis=0), size)[..., :n]


def low(edge, order=2):
    return lambda f: 1 / np.sqrt(1 + (f / edge) ** (2 * order))


def high(edge, order=2):
    return lambda f: 1 / np.sqrt(1 + (edge / f) ** (2 * order))


def bell(middle, gain, narrow=1.4):
    return lambda f: 1 + (gain - 1) * np.exp(-(np.log2(f / middle) * narrow) ** 2)


def saw(f, n, start=0.0):
    """A saw without the harsh mirror tones of a naive one."""
    step = np.broadcast_to(np.asarray(f, float) / RATE, (n,))
    p = (start + np.cumsum(step)) % 1
    y = 2 * p - 1
    after, before = p < step, p > 1 - step
    q = p[after] / step[after]
    y[after] -= 2 * q - q * q - 1
    q = (p[before] - 1) / step[before]
    y[before] -= q * q + 2 * q + 1
    return y


def shape(n, rise, fall, rest=0.0, out=0.01):
    """How loud a note is: up, down to its rest, and closed without a click."""
    t = np.arange(n) / RATE
    y = np.minimum(t / rise, 1) * (rest + (1 - rest) * np.exp(-np.maximum(t - rise, 0) / fall))
    k = min(n, int(out * RATE))
    y[n - k:] *= np.linspace(1, 0, k)
    return y


def beside(y, side):
    """side: -1 left, 0 middle, 1 right; an array moves it."""
    angle = (np.asarray(side) + 1) * np.pi / 4
    return 1.2 * np.stack([y * np.cos(angle), y * np.sin(angle)])


def sing(f, length, bite=1.0, slide=-2.5):
    """A bee sings a note: wings that swoop up to it and tremble, and a small mouth."""
    n = int(length * RATE)
    t = np.arange(n) / RATE
    f = f * 2 ** ((slide * np.exp(-t / 0.022) + 0.12 * np.sin(2 * np.pi * 6.1 * t) * np.minimum(t / 0.12, 1) + 0.06 * np.sin(2 * np.pi * 27 * t)) / 12)
    y = saw(f, n) + 0.7 * saw(f * 1.0055, n, 0.3) + 0.7 * saw(f * 0.9945, n, 0.6) + 0.35 * saw(f / 2, n, 0.1)
    y = np.tanh(0.81 * bite * y * (0.85 - 0.15 * np.sin(2 * np.pi * 31 * t)))
    return colour(y, high(190), bell(950, 1.9), bell(2600, 2.3), low(9500)) * shape(n, 0.004, 0.35, 0.72, 0.03)


def flight(length, pitches, sides, loud, near=7000):
    """A bee flies past: pitch, side and loudness go through the given points. near: how much of her edge is heard."""
    n = int(length * RATE)
    u = np.linspace(0, 1, n)
    along = lambda points: np.interp(u, np.linspace(0, 1, len(points)), points)
    f = along(pitches) * 2 ** ((0.35 * np.sin(2 * np.pi * 3.1 * u * length) + 0.18 * np.sin(2 * np.pi * 7.7 * u * length + 1)) / 12)
    y = saw(f, n) + 0.5 * saw(f * 1.011, n, 0.4) + 0.25 * random.standard_normal(n)
    y *= 0.82 - 0.18 * np.sin(2 * np.pi * 23 * u * length)
    return beside(colour(np.tanh(y), high(170), bell(700, 1.8), bell(2100, 1.8), low(near)) * along(loud), along(sides))


def chirp(f, up=7, length=0.085):
    """A flick of the wings: up and down again. A negative `up` goes down first."""
    n = int(length * RATE)
    y = np.tanh(2 * saw(f * 2 ** (up * np.sin(np.pi * np.linspace(0, 1, n)) / 12), n))
    return colour(y, high(500), bell(1900, 2.4), low(8000)) * shape(n, 0.003, 0.6 * length, 0.3, 0.02)


# When (part of the word), first and second formant, how open the mouth is, how much of the teeth.
WORDS = {
    "tr": ((0.00, 260, 1100, 0.34, 0.03), (0.16, 300, 1250, 0.50, 0.03), (0.26, 390, 1420, 1.00, 0.00),   # v, then ı
           (0.52, 370, 1450, 0.90, 0.00), (0.66, 280, 1620, 0.38, 1.00), (1.00, 270, 1650, 0.30, 0.85)),  # z
    "en": ((0.00, 220, 800, 0.10, 0.00), (0.10, 240, 850, 0.12, 0.00), (0.13, 560, 1050, 1.00, 0.00),     # b, then uh
           (0.52, 640, 1200, 0.95, 0.00), (0.66, 290, 1600, 0.38, 1.00), (1.00, 270, 1650, 0.30, 0.85)),  # z
}


def call(language, f, length=0.27):
    """A bee says her word: the wings are the voice, the mouth moves, the teeth buzz at the end."""
    n, size, hop = int(length * RATE), 1024, 256
    u = np.linspace(0, 1, n)
    f = f * 2 ** ((2.0 * np.sin(np.pi * np.minimum(1, 1.3 * u)) - 1.0 * u) / 12)
    voice = saw(f, n) + 0.6 * saw(1.007 * f, n, 0.3) + 0.6 * saw(0.993 * f, n, 0.7)
    beat = 0.5 + 0.5 * np.sin(2 * np.pi * np.cumsum(f) / RATE)          # the teeth sound with every beat of the wings
    teeth = colour(random.standard_normal(n), high(4200, 3), low(9500)) * beat
    at, first, second, open_, bite = np.array(WORDS[language]).T
    window, y = np.hanning(size), np.zeros(n + 2 * size)
    voice, teeth = (np.concatenate([np.zeros(size // 2), part, np.zeros(2 * size)]) for part in (voice, teeth))
    freq = np.maximum(np.fft.rfftfreq(size, 1 / RATE), 1)
    for i in range(0, n + size // 2, hop):
        p = min(1, i / n)
        a, b, o, z = (np.interp(p, at, points) for points in (first, second, open_, bite))
        mouth = np.exp(-((freq - a) / 130) ** 2) + 0.75 * np.exp(-((freq - b) / 190) ** 2) + 0.30 * np.exp(-((freq - 2550) / 260) ** 2) + 0.035
        y[i:i + size] += np.fft.irfft(np.fft.rfft(voice[i:i + size] * window) * mouth * o + np.fft.rfft(teeth[i:i + size] * window) * 0.55 * z) * window
    y = y[size // 2:size // 2 + n] * shape(n, 0.004, 9, 1, 0.05)
    return np.tanh(1.6 * y / np.abs(y).max())
