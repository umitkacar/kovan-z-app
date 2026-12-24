"""The short sounds for Android. The iPhone app has them in Apple's lossless format (ALAC), which Android does not promise to
play: on many phones they would be silent. Here the same sounds are FLAC, sample for sample. The AAC files, all the music, are
taken from the iPhone app as they are.

    python3 android/tools/sounds.py            what is missing, too much or different; ends with 1 when something is
    python3 android/tools/sounds.py fix        makes the FLAC files anew (needs ffmpeg)"""
import hashlib
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
IPHONE = ROOT / "ios/KovanApp/Sounds"
ANDROID = ROOT / "android/app/src/main/assets"


def is_lossless(file: Path) -> bool:
    """The format stands in the header of the track."""
    return b"alac" in file.read_bytes()


def samples(file: Path) -> str:
    out = subprocess.run(["ffmpeg", "-v", "error", "-i", file, "-f", "s16le", "-"], check=True, capture_output=True).stdout
    return f"{len(out)} bytes {hashlib.sha256(out).hexdigest()}"


def faults() -> list[str]:
    wanted = {f.stem: f for f in IPHONE.glob("*.m4a") if is_lossless(f)}
    have = {f.stem: f for f in ANDROID.glob("*.flac")}
    return ([f"missing: {name}" for name in sorted(wanted.keys() - have.keys())]
            + [f"nobody needs it: {name}" for name in sorted(have.keys() - wanted.keys())]
            + [f"not the same sound: {name}" for name in sorted(wanted.keys() & have.keys()) if samples(wanted[name]) != samples(have[name])])


def fix() -> None:
    ANDROID.mkdir(parents=True, exist_ok=True)
    for file in sorted(IPHONE.glob("*.m4a")):
        if is_lossless(file):
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", file, "-map_metadata", "-1", "-bitexact", "-c:a", "flac",
                            "-compression_level", "12", ANDROID / f"{file.stem}.flac"], check=True)


if __name__ == "__main__":
    if sys.argv[1:] == ["fix"]:
        fix()
    found = faults()
    print("\n".join(found) or f"{len(list(ANDROID.glob('*.flac')))} sounds, the same as on the iPhone")
    sys.exit(bool(found))
