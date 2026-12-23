"""The sounds of the app: every name has its file, the touches are short, and the song keeps time with the opening scene."""
import re
import struct
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "ios" / "KovanApp"
FILES = {f.stem: f for f in (APP / "Sounds").glob("*.m4a")}


def cases(swift, enum):
    """The cases of an enum in Sounds.swift, from its lines `case a, b`."""
    body = re.search(rf"enum {enum}: String, CaseIterable[^{{]*\{{(.*?)\n( *)\}}\n", swift, re.S).group(1)
    return [name.strip() for line in re.findall(r"^\s*case ([a-z0-9, ]+)$", body, re.M) for name in line.split(",")]


def expected():
    """Every file the player can ask for: the common ones, eight for each set, each song in each language."""
    swift = (APP / "Sounds.swift").read_text(encoding="utf-8")
    in_sets = re.findall(r"\.(\w+)", re.search(r"static let inSets: Set<Name> = \[(.*?)\]", swift, re.S).group(1))
    common = [name for name in cases(swift, "Name") if name not in in_sets]
    sets = [f"{one}-{name}" for one in cases(swift, "SoundSet") for name in in_sets]
    return common, sets, [f"song-{song}-{language}" for song in cases(swift, "Song") for language in ("en", "tr")]


def length(path):
    """Seconds, from the movie header of the file."""
    data = path.read_bytes()
    at = data.index(b"mvhd") + 4
    if data[at]:   # version 1 has long numbers
        scale, units = struct.unpack(">IQ", data[at + 20:at + 32])
    else:
        scale, units = struct.unpack(">II", data[at + 12:at + 20])
    return units / scale


def number(path, pattern):
    return float(re.search(pattern, path.read_text(encoding="utf-8"), re.M).group(1))


class Sounds(unittest.TestCase):
    def test_every_sound_has_its_file_and_every_file_its_sound(self):
        common, sets, songs = expected()
        self.assertGreater(len(common), 8)
        self.assertEqual(len(sets), 5 * 8)
        self.assertGreaterEqual(len(songs), 2 * 5)
        self.assertEqual(sorted(common + sets + songs), sorted(FILES))

    def test_a_touch_is_shorter_than_a_finger(self):
        for name, path in FILES.items():
            if name.split("-")[-1] in ("key", "enter", "tap", "back"):
                self.assertLess(length(path), 0.13, name)

    def test_the_band_comes_when_the_hive_is_there(self):
        scene = APP / "SplashView.swift"
        through = number(scene, r"static let entry = ([\d.]+)") + number(scene, r"static let entryLength = ([\d.]+)")
        start = number(ROOT / "design" / "sounds" / "music.py", r"^START = ([\d.]+)")
        self.assertTrue(through - 0.05 <= start <= through + 0.3, (through, start))

    def test_each_song_is_there_in_two_languages_equally_long_and_small(self):
        for song in {name.rsplit("-", 1)[0] for name in FILES if name.startswith("song-")}:
            english, turkish = FILES[song + "-en"], FILES[song + "-tr"]
            self.assertAlmostEqual(length(english), length(turkish), places=2, msg=song)
            self.assertTrue(8 < length(english) < 15, (song, length(english)))
            self.assertNotEqual(english.read_bytes(), turkish.read_bytes(), song)
            for file in (english, turkish):
                self.assertLess(file.stat().st_size, 200_000, file.name)


if __name__ == "__main__":
    unittest.main()
