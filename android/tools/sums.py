#!/usr/bin/env python3
"""The sums of everything that Gradle fetches for the app: android/gradle/verification-metadata.xml.

    python3 android/tools/sums.py write CACHE      Gradle writes them anew. CACHE is an empty folder: only what is fetched now is written down. About 5 GB.
    python3 android/tools/sums.py control CACHE    With the same folder: the app is built from it, and it is not built when one sum is another.
    python3 android/tools/sums.py compare CACHE    The sums beside those that the repositories publish. Without CACHE only where a SHA-256 is published.

Wants ANDROID_HOME, a JDK and the net. A new version of a library: change it in the build file, then all three."""
import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from collections.abc import Iterator
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

ANDROID = Path(__file__).resolve().parents[1]
LIST = ANDROID / "gradle/verification-metadata.xml"
SPACE = "{https://schema.gradle.org/dependency-verification}"
GOOGLE = "https://dl.google.com/dl/android/maven2"
REPOSITORIES = (GOOGLE, "https://repo.maven.apache.org/maven2", "https://plugins.gradle.org/m2")
VERSIONS = "https://services.gradle.org/versions/all"

HEAD = """<!--
  Gradle reads this by itself and builds nothing with a file that has other bytes than the sum here, or that has none here:
  the libraries of the app and of its tests, the plugins, the compilers, lint, and the files that say which library needs which.
  tools/sums.py writes it, tries it and compares it. Nobody writes a sum here by hand.

  What the sums are worth: from the day they were written nothing changes unseen. They do not say that the file of that day was a good one.
  "sums.py compare" says whether the repositories still name the same sums. A repository that was bad on that day would name its own.

  Not in this list, because Gradle does not fetch it as a library:
  - Gradle itself. Its sum stands in wrapper/gradle-wrapper.properties. wrapper/gradle-wrapper.jar lies in this repository.
  - The Android jars that Robolectric runs the tests on. Robolectric fetches them itself while the tests run. Nothing of them goes into the app.
  - The Android SDK and the JDK. They are those of the computer.
-->"""

# What a package, the tests, lint and the tests on a device need. One small test is run, since some parts are only fetched for a run.
TASKS = [":app:assembleRelease", ":app:bundleRelease", ":app:assembleDebug", ":app:assembleDebugAndroidTest", ":app:lintDebug",
         ":app:testDebugUnitTest", "--tests", "*.CodeReaderTest"]

# Whose sum is changed for the control, and what has to be built to need it: a library of the app, and the plugin that builds it.
CHANGED = (("com.squareup.okhttp3", "okhttp-android", ".aar", ":app:compileDebugKotlin"), ("com.android.tools.build", "gradle", ".jar", "help"))


def without_trust(text: str) -> str:
    """The list as Gradle shall go on with it: nothing is trusted unseen, and the first lines say what the list is."""
    text = re.sub(r"\s*<trusted-artifacts>.*?</trusted-artifacts>", "", text, flags=re.S)
    text = re.sub(r"<verify-metadata>\w+</verify-metadata>", "<verify-metadata>true</verify-metadata>", text)
    start = text.index("<verification-metadata")
    return '<?xml version="1.0" encoding="UTF-8"?>\n' + HEAD + "\n" + text[start:]


def artifacts(path: Path) -> list[tuple[str, str, str, str, set[str]]]:
    """Group, name, version, file and the sums that count for it."""
    found = []
    for part in ET.parse(path).getroot().iter(SPACE + "component"):
        for file in part.iter(SPACE + "artifact"):
            sums = {s.get("value", "") for s in file.iter(SPACE + "sha256")} | {s.get("value", "") for a in file.iter(SPACE + "sha256") for s in a.iter(SPACE + "also-trust")}
            found.append((part.get("group", ""), part.get("name", ""), part.get("version", ""), file.get("name", ""), sums))
    return found


def holes(path: Path) -> list[str]:
    """Why this list does not hold everything."""
    root = ET.parse(path).getroot()
    why = [f"trusted unseen: {dict(t.attrib)}" for t in root.iter(SPACE + "trust")]
    if (root.findtext(f"{SPACE}configuration/{SPACE}verify-metadata") or "true").strip() != "true":
        why.append("the files that say which library needs which are not looked at")
    why += [f"no SHA-256: {file}" for _, _, _, file, sums in artifacts(path) if not sums or not all(re.fullmatch("[0-9a-f]{64}", s) for s in sums)]
    return why


def for_the_mac(text: str) -> str:
    """The tool that packs the pictures is another file on each system, and Gradle writes down the one of this computer alone."""
    for system, other in (("linux", "osx"), ("osx", "linux")):
        for found in re.findall(rf"aapt2-([\w.-]+)-{system}\.jar", text):
            name = f"aapt2-{found}-{other}.jar"
            if f'"{name}"' in text:
                continue
            answer = fetch(f"{GOOGLE}/com/android/tools/build/aapt2/{found}/{name}.sha256")
            if not answer:
                sys.exit(f"{name}: Google publishes no sum")
            line = re.search(rf'\n( *)<artifact name="aapt2-{re.escape(found)}-{system}\.jar">', text)
            assert line
            pad = line[1]
            text = text[:line.start()] + f'\n{pad}<artifact name="{name}">\n{pad}   <sha256 value="{answer.decode().strip()}" origin="the publisher\'s repository"/>\n{pad}</artifact>' + text[line.start():]
    return text


def gradle(folder: Path, cache: Path, *words: str) -> subprocess.CompletedProcess:
    """Without a process that stays, and the Android plugin fetches no part of the SDK."""
    return subprocess.run([str(folder / "gradlew"), "--no-daemon", "--console=plain", "-Pandroid.builder.sdkDownload=false", *words], cwd=folder,
                          env={**os.environ, "GRADLE_USER_HOME": str(cache)}, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)


def write(cache: Path) -> None:
    if cache.exists() and any(cache.iterdir()):
        sys.exit(f"{cache} is not empty: what lies there already would be written down unseen")
    cache.mkdir(parents=True, exist_ok=True)
    before = LIST.read_text(encoding="utf-8")
    LIST.write_text(without_trust(before), encoding="utf-8")
    run = gradle(ANDROID, cache, "--write-verification-metadata", "sha256", *TASKS)
    (cache / "write.log").write_text(run.stdout, encoding="utf-8")
    if run.returncode:
        LIST.write_text(before, encoding="utf-8")
        sys.exit(run.stdout[-3000:] + f"\nThe build is red and the list is as it was. All of it: {cache / 'write.log'}")
    LIST.write_text(for_the_mac(LIST.read_text(encoding="utf-8")), encoding="utf-8")
    if holes(LIST):
        sys.exit("\n".join(holes(LIST)))
    print(f"{len(artifacts(LIST))} files have their sum. Next: control, compare")


def with_another_sum(text: str, group: str, name: str, end: str) -> tuple[str, str]:
    """The same list with one sum changed, and whose."""
    part = re.search(rf'<component group="{re.escape(group)}" name="{re.escape(name)}" version="[^"]*">.*?</component>', text, re.S)
    file = part and re.search(rf'<artifact name="([^"]*{re.escape(end)})">\s*<sha256 value="([0-9a-f]{{64}})"', part[0])
    if not part or not file:
        sys.exit(f"{group}:{name} has no {end} in the list")
    at = part.start() + file.start(2)
    return text[:at] + ("1" if text[at] == "0" else "0") + text[at + 1:], file[1]


def control(cache: Path) -> None:
    """In a copy, without the net: what is in the list is enough to build, and another sum is enough to stop it."""
    good, bad = LIST.read_text(encoding="utf-8"), 0
    with tempfile.TemporaryDirectory(dir=cache) as folder:
        copy = Path(folder) / "copy"
        subprocess.run(["git", "clone", "-q", "--shared", str(ANDROID.parent), str(copy)], check=True)
        there = copy / "android"

        def tried(text: str, *words: str) -> subprocess.CompletedProcess:
            (there / "gradle/verification-metadata.xml").write_text(text, encoding="utf-8")
            return gradle(there, cache, "--offline", *words)

        for group, name, end, task in CHANGED:
            text, file = with_another_sum(good, group, name, end)
            run = tried(text, task)
            fell = run.returncode != 0 and "Dependency verification failed" in run.stdout and (file in run.stdout or f"{group}:{name}:" in run.stdout)
            print(("yes  " if fell else "NO   ") + f"another sum for {file}: " + ("the build falls and names it" if fell else f"rc {run.returncode}\n{run.stdout[-1500:]}"), flush=True)
            bad += not fell
        run = tried(good, *TASKS)
        print(("yes  " if run.returncode == 0 else "NO   ") + "the list as it is: " + ("everything is built" if run.returncode == 0 else f"rc {run.returncode}\n{run.stdout[-1500:]}"))
        bad += run.returncode != 0
    if bad:
        sys.exit(1)


def fetch(url: str) -> bytes | None:
    """What stands there, or None if nothing does. Everything else is no answer and stops."""
    for last in (False, False, True):
        try:
            with urllib.request.urlopen(url, timeout=30) as answer:
                return answer.read()
        except urllib.error.HTTPError as error:
            if error.code in (403, 404):
                return None
            if last:
                raise
        except OSError:
            if last:
                raise
    return None


def places(base: str, module: str, file: str) -> Iterator[str]:
    """Where a file can lie. A library for several systems has another name in the repository than here, and its .module says which."""
    yield base + file
    for variant in json.loads(fetch(base + module) or b"{}").get("variants", []):
        for one in variant.get("files", []):
            if one["name"] == file != one["url"]:
                yield urllib.parse.urljoin(base, one["url"])
                return


def published(part: tuple[str, str, str, str, set[str]], cache: Path | None, repositories: tuple[str, ...]) -> tuple[str, str]:
    """One word for one file, and what it rests on."""
    group, name, version, file, sums = part
    lies = sorted((cache / "caches/modules-2/files-2.1" / group / name / version).glob("*/" + file)) if cache else []
    for one in lies:
        if hashlib.sha256(one.read_bytes()).hexdigest() not in sums:
            return "DIFFERENT", "the file in the cache is not that of the list"
    for repository in repositories:
        for url in places(f"{repository}/{group.replace('.', '/')}/{name}/{version}/", f"{name}-{version}.module", file):
            for kind, size in (("sha256", 64), ("sha1", 40)):
                found = re.match(rb"\s*([0-9a-fA-F]{%d})\b" % size, fetch(f"{url}.{kind}") or b"")
                if not found:
                    continue
                theirs = found[1].decode().lower()
                if kind == "sha256":
                    return ("same", "SHA-256") if theirs in sums else ("DIFFERENT", f"{url} says {theirs}")
                if not lies:
                    return "not compared", "only a SHA-1 is published, and the file is not here"
                return ("same", "SHA-1 of the file") if all(hashlib.sha1(one.read_bytes()).hexdigest() == theirs for one in lies) else ("DIFFERENT", f"{url} says {theirs}")
    return "not compared", "no sum is published"


def gradle_itself(versions: str = VERSIONS) -> list[tuple[str, str]]:
    """Gradle's own two files beside what Gradle publishes."""
    words = dict(line.split("=", 1) for line in (ANDROID / "gradle/wrapper/gradle-wrapper.properties").read_text().splitlines() if "=" in line)
    all_of_them = [v for v in json.loads(fetch(versions) or b"[]") if not v.get("snapshot") and not v.get("nightly") and not v.get("releaseNightly")]
    url = words["distributionUrl"].replace("\\", "")
    zipped = (fetch(url + ".sha256") or b"").decode().strip()
    out = [("same" if zipped and zipped == words.get("distributionSha256Sum") else "DIFFERENT", url.rsplit("/", 1)[1])]
    jar = hashlib.sha256((ANDROID / "gradle/wrapper/gradle-wrapper.jar").read_bytes()).hexdigest()
    of = next((v["version"] for v in all_of_them if v.get("wrapperChecksum") == jar), None)
    return out + [("same" if of else "DIFFERENT", f"gradle-wrapper.jar, the one of Gradle {of}" if of else "gradle-wrapper.jar is that of no Gradle")]


def compare(cache: Path | None, path: Path = LIST, repositories: tuple[str, ...] = REPOSITORIES, versions: str = VERSIONS) -> int:
    parts = artifacts(path)
    with ThreadPoolExecutor(16) as many:
        words = list(many.map(lambda p: published(p, cache, repositories), parts))
    counted: dict[str, int] = {}
    for part, (word, why) in zip(parts, words):
        key = f"{word}, {why}" if word == "same" else word
        counted[key] = counted.get(key, 0) + 1
        if word != "same":
            print(f"{word}  {':'.join(part[:3])} {part[3]}: {why}")
    own = gradle_itself(versions)
    print("\n".join(f"{word}  {what}" for word, what in own))
    print(f"{len(parts)} files: " + ", ".join(f"{n} {key}" for key, n in sorted(counted.items())))
    why = holes(path)
    print("\n".join("HOLE  " + w for w in why) or "no hole: nothing is trusted unseen")
    return int(bool(why) or any(word == "DIFFERENT" for word, _ in words + own))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("what", choices=("write", "control", "compare"))
    parser.add_argument("cache", nargs="?", type=lambda p: Path(p).resolve())
    asked = parser.parse_args()
    if asked.what == "compare":
        return compare(asked.cache)
    if not asked.cache:
        parser.error("CACHE is missing")
    write(asked.cache) if asked.what == "write" else control(asked.cache)
    return 0


if __name__ == "__main__":
    sys.exit(main())
