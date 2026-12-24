"""Reads a finished package of the Android app, an APK or an AAB, and says line by line whether it may go to a person.

    python3 android/tools/package.py check FILE --names NAMES    yes or no for each question; ends with 1 when there is a no
    python3 android/tools/package.py same ONE OTHER              which files of two packages differ; ends with 1 when one does

NAMES is a text file with one word in each line that must not stand in a package: names of people and of computers. It stays outside
the repository, for the same reason. It needs Python only. What a package may ask of the phone stands in AndroidManifest.xml; what the
libraries add to that is named here, and everything else is a no."""
import argparse
import re
import struct
import subprocess
import sys
import xml.etree.ElementTree as ET
import zipfile
from dataclasses import dataclass, field
from functools import cached_property
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
APP = ROOT / "android/app"
ANDROID = "{http://schemas.android.com/apk/res/android}"
ID = "io.github.umitkacar.kovanz"

# What the libraries add to the manifest. The right is one that the app gives to itself alone; the receiver hears only the system's own tools.
OWN_RIGHT = f"{ID}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"
OPEN_WITH_A_RIGHT = {"androidx.profileinstaller.ProfileInstallReceiver": "android.permission.DUMP"}
# What begins with the app, before anybody has touched it: every provider, the factory that makes its parts, and what a library hangs on the one of androidx.startup.
# So does what hears of a start of the phone. The app's own parts stand in its manifest.
PARTS_OF_LIBRARIES = {"androidx.startup.InitializationProvider", *OPEN_WITH_A_RIGHT}
FACTORY = "androidx.core.app.CoreComponentFactory"
BEGINNINGS = {"okhttp3.internal.platform.PlatformInitializer", "androidx.lifecycle.ProcessLifecycleInitializer", "androidx.profileinstaller.ProfileInstallerInitializer"}

KB, MB = 1024, 1024 * 1024
MOST_FOR_A_PHONE = 16 * MB
MOST_FOR_A_FILE = 300 * KB
# The files that may be larger, and how large.
LARGE = {r"(dex/)?classes\d*\.dex": 8 * MB, r"assets/dance-film\.mp4": 4 * MB, r"resources\.(arsc|pb)": MB, r"assets/licences\.json": MB}
# Smaller ones may stand there twice: a mark of a library is a few letters.
TWICE = 2 * KB
PAGE = 16 * KB

# What is looked for, and letters of which one stands in every form of it.
OF_TESTS = re.compile(rb"androidx[./]test[./]|androidx[./]compose[./]ui[./]test[./]|ui-test|org[./](?:junit|robolectric|hamcrest)[./]"), (b"test", b"junit", b"robolectric", b"hamcrest")
A_KEY = re.compile(rb"-----BEGIN [A-Z ]*PRIVATE KEY-----"), (b"PRIVATE KEY",)
# How a store of keys begins, whatever the file is called: JKS and PKCS12.
KEY_STORE = re.compile(rb"\xfe\xed\xfe\xed|\x30[\x80-\x84].{0,4}\x02\x01\x03\x30", re.S)
SIGNATURE = re.compile(r"META-INF/[^/]+\.(SF|RSA|DSA|EC)", re.I)
# A public list of the endings that names on the internet have, thousands of words long. No name of anybody is looked for in it.
OF_THE_WORLD = "assets/PublicSuffixDatabase.list"
KEY_FILE = re.compile(r"\.(jks|keystore|p12|pfx|pem|key)$", re.I)
# A folder of somebody's computer or of a place where packages are built, and an address that only a net of one's own has: at home, or the
# one that Tailscale makes between a person's machines.
A_FOLDER = re.compile(rb"(?<![\w.])/(?:home|Users|root|srv|mnt|media)/[\w.-]+/|\b[A-Za-z]:\\Users\\"), (b"/home/", b"/Users/", b"/root/", b"/srv/", b"/mnt/", b"/media/", b":\\Users\\")
AN_ADDRESS = re.compile(rb"(?<![\d.])(?:10\.\d{1,3}|192\.168|172\.(?:1[6-9]|2\d|3[01])|100\.(?:6[4-9]|[7-9]\d|1[01]\d|12[0-7]))\.\d{1,3}\.\d{1,3}(?![\d.])"
                        rb"|(?<![0-9A-Fa-f:])f[cd][0-9a-f]{2}:[0-9a-f]{0,4}:[0-9a-f:]+|[\w-]+\.[\w-]+\.ts\.net\b"), (b"10.", b"192.168.", b"172.", b"100.", b"fc", b"fd", b".ts.net")


@dataclass
class Element:
    name: str
    of: dict[str, str] = field(default_factory=dict)
    children: list["Element"] = field(default_factory=list)

    def all(self, name: str) -> list["Element"]:
        return [c for c in self.children if c.name == name]


def binary_xml(data: bytes) -> Element:
    """The manifest of an APK: a pool of strings, then the beginnings and ends of the elements."""
    pool, root, open_ones = [], Element(""), []
    at = struct.unpack_from("<H", data, 2)[0]
    while at < len(data):
        kind, head, size = struct.unpack_from("<HHI", data, at)
        if kind == 0x0001:
            pool = strings(data[at:at + size])
        elif kind == 0x0102:
            name, start, width, count = struct.unpack_from("<4xIHHH", data, at + head)
            element = Element(pool[name])
            for i in range(count):
                key, raw, what, value = struct.unpack_from("<4xII3xBI", data, at + head + start + i * width)
                element.of[pool[key]] = (pool[value] if what == 0x03 else pool[raw] if raw != 0xFFFFFFFF
                                         else ("true" if value else "false") if what == 0x12 else f"@{value:#x}" if what == 0x01 else str(value))
            (open_ones[-1] if open_ones else root).children.append(element)
            open_ones.append(element)
        elif kind == 0x0103:
            open_ones.pop()
        at += size
    return root.children[0]


def is_binary_xml(data: bytes) -> bool:
    return data[:4] == b"\x03\x00\x08\x00"


def strings(chunk: bytes) -> list[str]:
    head, count, flags, start = struct.unpack_from("<2xH4xI4xII", chunk)
    out = []
    for offset in struct.unpack_from(f"<{count}I", chunk, head):
        at = start + offset
        if flags & 0x100: # UTF-8: the length in letters, then in bytes, each in one byte or two
            at += 2 if chunk[at] & 0x80 else 1
            length = chunk[at]
            if length & 0x80:
                length = (length & 0x7F) << 8 | chunk[at + 1]
                at += 1
            out.append(chunk[at + 1:at + 1 + length].decode("utf-8", "replace"))
        else:
            length = struct.unpack_from("<H", chunk, at)[0]
            out.append(chunk[at + 2:at + 2 + length * 2].decode("utf-16-le", "replace"))
    return out


def fields(data: bytes):
    """The numbered fields of a protocol buffer: a number, or bytes."""
    at = 0

    def number() -> int:
        nonlocal at
        value = shift = 0
        while True:
            byte = data[at]
            at += 1
            value |= (byte & 0x7F) << shift
            shift += 7
            if not byte & 0x80:
                return value
    while at < len(data):
        key = number()
        if key & 7 == 0:
            yield key >> 3, number()
        else:
            length = {1: 8, 5: 4}.get(key & 7) or number()
            yield key >> 3, data[at:at + length]
            at += length


def written_xml(node: bytes) -> Element:
    """The manifest of an AAB, which is a protocol buffer: a node has an element (1), an element its name (3), attributes (4) and children (5)."""
    element = Element("")
    for number, value in fields(next(v for n, v in fields(node) if n == 1)):
        if number == 3:
            element.name = value.decode()
        elif number == 4:
            one = dict(fields(value))
            element.of[one[2].decode()] = one.get(3, b"").decode()
        elif number == 5 and any(n == 1 for n, _ in fields(value)):
            element.children.append(written_xml(value))
    return element


class Package:
    def __init__(self, file: Path):
        self.file = file
        with zipfile.ZipFile(file) as z:
            files = [e for e in z.infolist() if not e.is_dir()]
            self.entries = {e.filename: e for e in files}
            # Of two files with one name, a reader sees the one and a phone perhaps the other.
            self.doubles = sorted({e.filename for e in files if self.entries[e.filename] is not e})
            self.bytes = {name: z.read(name) for name in self.entries}
            # A signature of today stands in front of the list of files, one of old times among the files.
            z.fp.seek(max(0, z.start_dir - 16))
            self.signatures = ["APK Signing Block"] * (z.fp.read(16) == b"APK Sig Block 42") + [n for n in self.entries if SIGNATURE.fullmatch(n)]
        self.is_bundle = "BundleConfig.pb" in self.entries
        self.modules = sorted({n.split("/")[0] for n in self.entries if re.match(r"[^/]+/manifest/", n)}) if self.is_bundle else ["base"]
        self.manifest = written_xml(self.bytes["base/manifest/AndroidManifest.xml"]) if self.is_bundle else binary_xml(self.bytes["AndroidManifest.xml"])
        # What reaches a phone, by its name there. The rest of an AAB is for the store.
        self.on_phone = {n.removeprefix("base/"): n for n in self.entries if n.startswith("base/")} if self.is_bundle else {n: n for n in self.entries}

    @cached_property
    def to_read(self) -> dict[str, bytes]:
        """What a sign or a name is looked for in: every file, and of the shrinker's map our own classes."""
        return {name: ours_in_the_map(data) if name.endswith("/proguard.map") else data for name, data in self.bytes.items()}

    @property
    def application(self) -> Element:
        return self.manifest.all("application")[0]

    def size_by_phone(self) -> dict[str, int]:
        """The most that a phone loads, by its processor. An APK is loaded whole; from an AAB the store leaves out the code for others."""
        kinds = sorted({n.split("/")[1] for n in self.on_phone if n.startswith("lib/")}) or ["any"]
        if not self.is_bundle:
            return {kind: self.file.stat().st_size for kind in kinds}
        return {kind: sum(self.entries[full].compress_size for n, full in self.on_phone.items() if not n.startswith("lib/") or n.startswith(f"lib/{kind}/")) for kind in kinds}


def named() -> Element:
    """The manifest of the sources: what the app says about itself."""
    def one(e: ET.Element) -> Element:
        return Element(e.tag, {k.removeprefix(ANDROID): v.replace("${applicationId}", ID) for k, v in e.attrib.items()}, [one(c) for c in e])
    return one(ET.parse(APP / "src/main/AndroidManifest.xml").getroot())


def content(e: Element) -> list:
    """All that stands in an element, in an order of its own, so that two of them can be compared. A text or a picture has a number in an APK
    and a name in the sources: only that there is one can be compared."""
    return sorted((c.name, sorted((k, "@" if v.startswith("@") else v) for k, v in c.of.items()), content(c)) for c in e.children)


def parts_of(app: Element) -> list[Element]:
    return [e for e in app.children if e.name in ("activity", "activity-alias", "service", "receiver", "provider")]


def full_name(part: Element) -> str:
    return (ID if part.of["name"].startswith(".") else "") + part.of["name"]


def set_in_build(name: str) -> str:
    """A number or a name that build.gradle.kts gives to the app."""
    found = re.findall(rf'^\s*(?:val )?{name} = "?([\w.]+)"?$', (APP / "build.gradle.kts").read_text(encoding="utf-8"), re.M)
    if len(found) != 1:
        raise SystemExit(f"build.gradle.kts says {name} {len(found)} times")
    return found[0]


def code_of(version: str, repair: int) -> int:
    """The same sum as in build.gradle.kts."""
    major, minor, patch = map(int, version.split("."))
    if not (0 <= major <= 20 and 0 <= minor < 1_000 and 0 <= patch < 1_000 and 0 <= repair <= 99):
        raise ValueError(f"{version} with repair {repair} leaves no room for its code")
    return (major * 1_000_000 + minor * 1_000 + patch) * 100 + repair


def commit() -> str:
    return subprocess.run(["git", "rev-parse", "HEAD"], cwd=ROOT, capture_output=True, text=True, check=True).stdout.strip()[:8]


def stands_alone(word: bytes, text: bytes, step: int) -> bool:
    """Whether the word stands somewhere without a letter from a to z beside it. A letter takes one byte, or two with a zero behind it."""
    def is_letter(at: int) -> bool:
        one = text[at:at + step] if at >= 0 else b""
        return one[:1].isalpha() and one[1:] in (b"", b"\0")
    at = text.find(word)
    while at >= 0 and (is_letter(at - step) or is_letter(at + len(word))):
        at = text.find(word, at + 1)
    return at >= 0


def strings_in(data: bytes) -> bytes:
    """What is text in a file of any kind: eight letters and signs in a row, or fewer with their number in front, as Android writes a string."""
    runs = ((m.start(), m[0]) for m in re.finditer(rb"[\x20-\x7e]{2,}", data))
    return b"\n".join(run for at, run in runs if len(run) >= 8 or at and data[at - 1] == len(run))


def strings_of_dex(data: bytes) -> list[bytes]:
    """Every string of the code, or nothing if this is no whole DEX file."""
    if not re.match(rb"dex\n\d{3}\0", data) or len(data) < 0x70:
        return []
    count, at = struct.unpack_from("<II", data, 0x38)
    if not count or at + 4 * count > len(data):
        return []
    out = []
    for start in struct.unpack_from(f"<{count}I", data, at):
        # In front of the letters stands their number, seven bits in a byte.
        while start < len(data) and data[start] & 0x80:
            start += 1
        out.append(data[start + 1:data.find(b"\0", start + 1)])
    return out


def text_of(name: str, data: bytes) -> bytes:
    """Where a short word means something. The shrinker gives thousands of classes a name of one to four letters and no package, Lut; is one of them,
    and libraries keep tables in a string, with zeros in it. Neither is a text."""
    if whole := strings_of_dex(data):
        # A class with a package stands there as La/b/C; and its L is no letter of a word.
        return b"\n".join(re.sub(rb"^\[*L(?=[^;]*;$)", b"", s) for s in whole if b"\xc0\x80" not in s and not re.fullmatch(rb"\[*L[^/;]{1,4};", s))
    return strings_in(data)


def ours_in_the_map(data: bytes) -> bytes:
    """The shrinker's map goes to the store with the names of every library. Only our own classes can name somebody by mistake.
    On the left stand their names as we wrote them, on the right those of the shrinker."""
    out, is_ours = [], False
    for line in data.split(b"\n"):
        if line[:1] not in (b" ", b"#", b""):
            is_ours = line.startswith(ID.encode() + b".")
        if is_ours and b"residualsignature" not in line:
            out.append(line.split(b" -> ")[0])
    return b"\n".join(out)


def words_in(package: Package, words: list[str]) -> list[str]:
    """Where a word stands by itself, in any case, in the letters of a file or of a manifest. A short word comes about by chance
    in every larger file, so it counts only where a text stands."""
    found = []
    # Bytes know small letters from A to Z only, so another first letter is looked for in both sizes.
    # In Turkish the large i keeps its dot, and the small I has none.
    forms = {word: {(w.encode(how).lower(), step) for w in (word.lower(), word.upper(), word.capitalize(), word.replace("i", "İ").upper(), word.replace("I", "ı").lower()) for how, step in (("utf-8", 1), ("utf-16-le", 2))} for word in words}
    for name, data in package.to_read.items():
        if name.endswith(OF_THE_WORLD):
            continue
        small = data.lower()
        said = text_of(name, data).lower() if any(len(word.encode()) < 5 for word in words) else b""
        found += [f"{word} in {name}" for word in words
                  if any(stands_alone(w, small if len(word.encode()) > 4 or step == 2 else said, step) or step == 1 and stands_alone(w, name.lower().encode(), 1) for w, step in forms[word])]
    return found


def found_in(package: Package, sign: re.Pattern, letters: tuple[bytes, ...]) -> list[str]:
    """Where the sign stands. Each of its forms has one of the letters in it, and most files have none of them."""
    out = []
    for name, data in package.to_read.items():
        # The texts of a manifest in an APK have two bytes for a letter: they are read as what they say.
        text = data + b"\n" + "\n".join(strings(data[8:])).encode() if is_binary_xml(data) else data
        if m := sign.search(name.encode()) or any(one in text for one in letters) and sign.search(text):
            out.append(f"{m[0].decode(errors='replace')} in {name}")
    return out


def languages(package: Package) -> tuple[int, list[str]]:
    """How many texts stand there in English and in Turkish, and those that stand there in one language only. Shrinking takes both away together."""
    data = package.bytes[package.on_phone["resources.pb" if package.is_bundle else "resources.arsc"]]

    def texts(folder: str) -> dict[str, str]:
        found = {}
        for file in sorted((APP / "src/main/res" / folder).glob("*.xml")):
            for e in ET.parse(file).getroot().iter("string"):
                # A text with a sign that Android writes in another way, or with spaces at its end, stands there otherwise.
                if len(e) == 0 and e.text and not re.search(r"[\\\"@?\n]|^\s|\s$|\s\s", e.text):
                    found[e.get("name")] = e.text
        return found
    english, turkish = texts("values"), texts("values-tr")
    both, one = 0, []
    for name in sorted(english.keys() & turkish.keys()):
        pair = [t.encode() for t in (english[name], turkish[name])]
        if pair[0] == pair[1] or max(map(len, pair)) > 127:
            continue
        # In front of a text stands its length: "Hive" is not found in "Hives".
        here = [bytes([len(t)]) + t in data for t in pair]
        both += all(here)
        if any(here) and not all(here):
            one.append(name)
    return both, one


def page_of(library: bytes) -> int:
    """The smallest page of memory for which a 64 bit library was made. New phones have pages of 16 KB."""
    start, = struct.unpack_from("<Q", library, 32)
    width, count = struct.unpack_from("<HH", library, 54)
    parts = [struct.unpack_from("<I44xQ", library, start + i * width) for i in range(count)]
    return min(align for kind, align in parts if kind == 1)


def check(package: Package, names: list[str] | None, of: str) -> list[tuple[bool, str, str]]:
    """Every question with its answer and what was found."""
    out = []

    def say(is_good: bool, what: str, found) -> None:
        out.append((bool(is_good), what, ", ".join(map(str, found)) if isinstance(found, (list, set)) else str(found)))
    manifest, app, ours = package.manifest, package.application, named()
    say(package.modules == ["base"], "one part, the app itself", package.modules)
    say(not package.doubles, "each file once", package.doubles or f"{len(package.entries)} files")
    say(manifest.of.get("package") == ID and "sharedUserId" not in manifest.of, "application id", [manifest.of.get("package")] + [f"shared with {u}" for k, u in manifest.of.items() if k == "sharedUserId"])

    version = set_in_build("appVersion")
    code = code_of(version, int(set_in_build("appRepair")))
    is_version = (manifest.of.get("versionName"), manifest.of.get("versionCode")) == (version, str(code))
    say(is_version, "version", f"{manifest.of.get('versionName')} ({manifest.of.get('versionCode')}), the build file says {version} ({code})")
    uses = manifest.all("uses-sdk")[0].of
    for name in ("minSdk", "targetSdk"):
        say(uses.get(f"{name}Version") == set_in_build(name), name, uses.get(f"{name}Version"))
    code = b"".join(data for n, data in package.bytes.items() if n.endswith(".dex"))
    say(re.search(rb"(?<![0-9a-f])" + of.encode() + rb"(?![0-9a-f+])", code), "made of this commit, with nothing changed", of)

    # A right can also be asked for above a version of Android only: that is another name of the same element.
    asked = [e.of.get("name") for e in manifest.children if e.name.startswith("uses-permission")]
    rights = {e.of["name"] for e in ours.all("uses-permission")} | {OWN_RIGHT}
    say(set(asked) == rights, "exactly the rights that the manifest names", [f"new: {n}" for n in sorted(set(asked) - rights)] + [f"gone: {n}" for n in sorted(rights - set(asked))] or f"{len(rights)} rights")
    own = {e.of.get("name"): e.of.get("protectionLevel") for e in manifest.all("permission")}
    say(own in ({OWN_RIGHT: "2"}, {OWN_RIGHT: "0x2"}, {OWN_RIGHT: "signature"}), "the right of its own is for itself alone", [f"{k}={v}" for k, v in own.items()])

    parts, own_parts = parts_of(app), {full_name(e): e for e in parts_of(ours.all("application")[0])}
    # Without the word, a part with a filter was open to others on older phones.
    is_open = {full_name(e): e.of.get("permission") for e in parts if e.of.get("exported", "true" if e.all("intent-filter") else "false") != "false"}
    wanted = {name: e.of.get("permission") for name, e in own_parts.items() if e.of.get("exported") == "true"} | OPEN_WITH_A_RIGHT
    say(is_open == wanted, "no other app reaches more than the manifest names", [f"{k} ({v})" if v else k for k, v in sorted(is_open.items())])
    # An open part says itself what it takes from others, and the app says after which other apps it looks.
    ways = [f"another way into {n}" for e in parts if (n := full_name(e)) in own_parts and n in is_open and content(Element("", {}, e.all("intent-filter"))) != content(Element("", {}, own_parts[n].all("intent-filter")))]
    looks = [content(Element("", {}, m.all("queries"))) for m in (manifest, ours)]
    say(not ways and looks[0] == looks[1], "what comes in and which apps are looked for, as the manifest names it", ways + ["other apps are looked for"] * (looks[0] != looks[1]) or "the same")
    hung = {m.of.get("name") for e in app.all("provider") for m in e.all("meta-data") if m.of.get("value") == "androidx.startup"}
    # The app has no class of its own that Android calls first.
    first = {app.of[k] for k in ("name", "appComponentFactory") if k in app.of} - {FACTORY}
    new = ({full_name(e) for e in app.all("provider") + app.all("receiver")} - own_parts.keys() - PARTS_OF_LIBRARIES) | (hung - BEGINNINGS) | first
    say(not new, "nothing else begins with the app", [f"new: {n}" for n in sorted(new)] or sorted(hung))
    say(app.of.get("debuggable", "false") == "false" and app.of.get("testOnly", "false") == "false" and app.of.get("profileable", "false") == "false" and not app.all("profileable"),
        "nobody can look into it while it runs", f"debuggable {app.of.get('debuggable', 'false')}, testOnly {app.of.get('testOnly', 'false')}")
    say(app.of.get("allowBackup") == "false" and "dataExtractionRules" in app.of and "fullBackupContent" not in app.of, "no backup", f"allowBackup {app.of.get('allowBackup')}, rules {app.of.get('dataExtractionRules')}")
    say(app.of.get("usesCleartextTraffic", "false") == "false" and "networkSecurityConfig" not in app.of, "nothing goes out in clear text",
        f"usesCleartextTraffic {app.of.get('usesCleartextTraffic', 'not named, so no')}, rules {app.of.get('networkSecurityConfig', 'none')}")

    say(not (found := found_in(package, *OF_TESTS)), "no code of the tests", found[:9] or "none")
    runners = [e.of.get("name") for e in manifest.all("instrumentation")] + [e.of.get("name") for e in app.all("uses-library") if (e.of.get("name") or "").startswith("android.test.")]
    say(not runners, "nothing that runs tests", runners or "none")
    # Whoever holds the key of the store signs after this. Any signature that is here already comes from another key, such as one of a trial.
    say(not package.signatures, "no signature yet", package.signatures or "none")
    say(not (found := found_in(package, *A_KEY) + [n for n in package.entries if KEY_FILE.search(n) or KEY_STORE.match(package.bytes[n])]), "no key", found[:9] or "none")
    say(not (found := found_in(package, *A_FOLDER) + found_in(package, *AN_ADDRESS)), "no folder and no address of a computer", found[:9] or "none")
    if names:
        say(not (found := words_in(package, names)), "no name of a person or a computer", found[:20] or f"none of {len(names)}")
    else:
        say(False, "no name of a person or a computer", "nobody said which: --names FILE")

    most = {n: next((most for sign, most in LARGE.items() if re.fullmatch(sign, n)), MOST_FOR_A_FILE) for n in package.on_phone}
    large = [f"{n} {package.entries[full].file_size // KB} KB" for n, full in package.on_phone.items() if package.entries[full].file_size > most[n]]
    say(not large, "no file larger than it may be", large or "none")
    by_content: dict[bytes, list[str]] = {}
    for n, full in sorted(package.on_phone.items()):
        if package.entries[full].file_size > TWICE:
            by_content.setdefault(package.bytes[full], []).append(n)
    say(not (found := [" = ".join(same) for same in by_content.values() if len(same) > 1]), "nothing in it twice", found[:9] or "nothing")
    sizes = package.size_by_phone()
    say(max(sizes.values()) <= MOST_FOR_A_PHONE, "size for a phone", [f"{kind} {size / MB:.1f} MB" for kind, size in sizes.items()])
    both, one = languages(package)
    say(both > 100 and not one, "English and Turkish", [f"{both} texts in both"] + [f"in one only: {n}" for n in one[:9]])
    libraries = {n: page_of(package.bytes[full]) for n, full in package.on_phone.items() if re.match(r"lib/(arm64-v8a|x86_64)/.+\.so$", n)}
    say(all(page >= PAGE for page in libraries.values()), "libraries for phones with large pages of memory", [f"{n} {page // KB} KB" for n, page in libraries.items()] or "no library")
    return out


def same(one: Package, other: Package) -> list[str]:
    """What differs, by file: the content, or only how it is packed."""
    def packed(e: zipfile.ZipInfo):
        return e.date_time, e.compress_type, e.compress_size, e.extra, e.external_attr
    out = [f"only in {p.file}: {n}" for p, q in ((one, other), (other, one)) for n in sorted(p.entries.keys() - q.entries.keys())]
    for n in sorted(one.entries.keys() & other.entries.keys()):
        if one.bytes[n] != other.bytes[n]:
            at = next((i for i, (a, b) in enumerate(zip(one.bytes[n], other.bytes[n])) if a != b), min(len(one.bytes[n]), len(other.bytes[n])))
            out.append(f"other content: {n}, {len(one.bytes[n])} and {len(other.bytes[n])} bytes, from byte {at}")
        elif packed(one.entries[n]) != packed(other.entries[n]):
            out.append(f"packed in another way: {n}")
    if not out and list(one.entries) != list(other.entries):
        out.append("the same files in another order")
    if not out and one.file.read_bytes() != other.file.read_bytes():
        out.append("the same files, and other bytes between them: a signature, or what the build adds beside the files")
    return out


def main(words: list[str]) -> int:
    ask = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    what = ask.add_subparsers(dest="what", required=True)
    one = what.add_parser("check")
    one.add_argument("file", type=Path)
    one.add_argument("--names", type=Path)
    one.add_argument("--commit", help="the first eight letters of the commit it was made of; without it, the one that is checked out")
    two = what.add_parser("same")
    two.add_argument("one", type=Path)
    two.add_argument("other", type=Path)
    said = ask.parse_args(words)
    if said.what == "same":
        found = same(Package(said.one), Package(said.other))
        print("\n".join(found) or "the same bytes")
        return 1 if found else 0
    names = [w.strip() for w in said.names.read_text(encoding="utf-8").splitlines() if w.strip()] if said.names else None
    answers = check(Package(said.file), names, said.commit or commit())
    for is_good, question, found in answers:
        print(f"{'yes' if is_good else 'NO '}  {question}: {found}")
    return 0 if all(a[0] for a in answers) else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
