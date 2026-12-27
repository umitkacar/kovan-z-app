"""The words of the Android app, out of the iPhone app's catalog, so that nobody types a sentence a second time.

    python3 android/tools/texts.py                      what differs, and signs without their \\; ends with 1 when there is one
    python3 android/tools/texts.py fix                  takes over the Turkish that has changed on the iPhone
    python3 android/tools/texts.py page SearchPage      the texts of one Swift file, those that Android has not yet as lines to paste
    python3 android/tools/texts.py left                 how many texts of each Swift file Android has

A text whose English has changed is only named, with the nearest one of today: a person decides whether it is the same text."""
import difflib
import json
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "ios/KovanApp/Localizable.xcstrings"
RES = ROOT / "android/app/src/main/res"
OWN = ROOT / "android/app/src/test/resources/only-here.txt"
# What stands behind a \ in Android's files: ' and " anywhere, @ and ? at the beginning. Without it aapt2 stops only at the ', and says nothing of the others.
BARE = re.compile(r"""^\s*([@?])|(?<!\\)(?:\\\\)*(['"])""")
ARGUMENT = re.compile(r"%(?:\d+\$)?(?:lld|@|d|s)")


def android(text: str) -> str:
    """The signs for arguments. Android wants them numbered as soon as there are two."""
    found = ARGUMENT.findall(text)
    count = iter(range(1, len(found) + 1))

    def one(match: re.Match) -> str:
        sign, n = "d" if match[0].endswith(("lld", "d")) else "s", next(count)
        return f"%{n}${sign}" if len(found) > 1 and "$" not in match[0] else match[0].replace("lld", "d").replace("@", "s")
    return ARGUMENT.sub(one, text)


def forms(side: dict | None, key: str) -> dict[str, str]:
    if side is None:
        return {"": android(key)}
    if "variations" in side:
        return {form: android(v["stringUnit"]["value"]) for form, v in side["variations"]["plural"].items()}
    return {"": android(side["stringUnit"]["value"])}


def iphone() -> dict[str, tuple[dict[str, str], dict[str, str]]]:
    """Key to its English and its Turkish, each by plural form; "" when there is only one."""
    strings = json.loads(CATALOG.read_text(encoding="utf-8"))["strings"]
    return {k: (forms(v.get("localizations", {}).get("en"), k), forms(v.get("localizations", {}).get("tr"), k)) for k, v in strings.items()}


def plain(text: str) -> str:
    return re.sub(r"\\(['\"@?])", r"\1", text).replace("\\n", "\n")


def written(text: str) -> str:
    """As it stands in a file for Android."""
    text = text.replace("&", "&amp;").replace("<", "&lt;").replace("'", "\\'").replace('"', '\\"').replace("\n", "\\n")
    return "\\" + text if text.startswith(("@", "?")) else text


def raw(folder: str) -> dict[tuple[str, str], str]:
    """The texts as they stand in the files."""
    out = {}
    for file in sorted((RES / folder).glob("*.xml")):
        for entry in ET.parse(file).getroot():
            if entry.tag == "string":
                out[entry.get("name"), ""] = entry.text or ""
            elif entry.tag == "plurals":
                out.update({(entry.get("name"), item.get("quantity")): item.text or "" for item in entry})
    return out


def texts(folder: str) -> dict[tuple[str, str], str]:
    return {name: plain(text) for name, text in raw(folder).items()}


def bare():
    """The signs that stand without their \\. For the comparison the words are right then. The build stops only at a '."""
    for folder in ("values", "values-tr"):
        for name, text in raw(folder).items():
            for sign in dict.fromkeys(a or b for a, b in BARE.findall(text)):
                yield folder, name, sign


def pairs(catalog) -> dict[str, dict[str, str]]:
    """English to Turkish. One English word can have two Turkish ones, by its key."""
    out: dict[str, dict[str, str]] = {}
    for key, (en, tr) in catalog.items():
        for form, text in en.items():
            out.setdefault(text, {})[key] = tr.get(form, tr.get("other", tr.get("", "")))
    return out


def only_here(names: str) -> set[str]:
    """What TextsTest lets Android say in its own words. A plural stands there once for each form, as name.form."""
    return set(names.split())


def differs(catalog):
    known, en, tr = pairs(catalog), texts("values"), texts("values-tr")
    own = only_here(OWN.read_text(encoding="utf-8"))
    for name in (n for n in en if ".".join(filter(None, n)) not in own):
        now = known.get(en[name])
        if now is None:
            near = difflib.get_close_matches(en[name], known, 1, 0.6)
            yield name, en[name], tr.get(name, ""), None, near[0] if near else None
        elif tr.get(name) not in now.values():
            yield name, en[name], tr.get(name, ""), sorted(set(now.values())), None


def fix(catalog) -> int:
    file = RES / "values-tr/strings.xml"
    text, count = file.read_text(encoding="utf-8"), 0
    for (name, form), _, old, new, _ in list(differs(catalog)):
        if not new or len(new) != 1:
            continue
        opening = rf'(<item quantity="{form}">)' if form else rf'(<string name="{name}">)'
        start = text.index(f'<plurals name="{name}">') if form else 0
        head, tail = text[:start], text[start:]
        tail, done = re.subn(opening + re.escape(written(old)) + "<", lambda m: m[1] + written(new[0]) + "<", tail, count=1)
        text, count = head + tail, count + done
        print(f"{name}{'.' + form if form else ''}: {old}  ->  {new[0]}" if done else f"NOT FOUND in the file: {name}")
    file.write_text(text, encoding="utf-8")
    return count


def swift() -> dict[str, str]:
    return {f.stem: f.read_text(encoding="utf-8") for f in sorted((ROOT / "ios/KovanApp").glob("*.swift"))}


def used(source: str, catalog) -> list[str]:
    """The texts that stand in a file, in their order. An argument stands there as \\( ), in the catalog as a sign."""
    found = []
    for key in catalog:
        parts = [re.escape(json.dumps(p, ensure_ascii=False)[1:-1]) for p in ARGUMENT.split(key)]
        at = re.search('"' + r"\\\((?:[^()\"]|\((?:[^()]|\([^()]*\))*\)|\"[^\"]*\")*\)".join(parts) + '"', source) if key.strip() else None
        if at:
            found.append((at.start(), key))
    return [key for _, key in sorted(found)]


def name_of(key: str) -> str:
    return "_".join(re.findall(r"[a-z0-9]+", ARGUMENT.sub("", key).lower().replace("'", ""))[:6]) or "text"


def lines(key: str, catalog) -> tuple[str, str]:
    name = name_of(key)
    before = [other for other in catalog if name_of(other) == name].index(key)
    if before:   # "Pairing refused." and "pairing refused", or the same words with a reason
        name += f"_{before + 1}"

    def one(side: dict[str, str]) -> str:
        if set(side) == {""}:
            return f'    <string name="{name}">{written(side[""])}</string>'
        items = "".join(f'\n        <item quantity="{form}">{written(t)}</item>' for form, t in side.items())
        return f'    <plurals name="{name}">{items}\n    </plurals>'
    return one(catalog[key][0]), one(catalog[key][1])


def main(words: list[str]) -> int:
    catalog = iphone()
    if words == ["fix"]:
        fix(catalog)
        words = []
    if not words:
        rest = list(differs(catalog))
        for (name, form), en, tr, new, near in rest:
            print(f"{name}{'.' + form if form else ''}: " + (f"Turkish is {tr!r}, on the iPhone {' or '.join(map(repr, new))}" if new
                  else f"{en!r} is not on the iPhone" + (f"; nearest: {near!r}" if near else "")))
        alone = list(bare())
        for folder, (name, form), sign in alone:
            print(f"{name}{'.' + form if form else ''}: {sign} stands without its \\ in {folder}")
        print(f"{len(rest)} of {len(texts('values'))} texts differ from the iPhone")
        return 1 if rest or alone else 0
    here = set(texts("values").values())
    has = lambda key: any(t in here for t in catalog[key][0].values())
    if words == ["left"]:
        for file, source in swift().items():
            keys = used(source, catalog)
            if keys:
                print(f"{file:22} {sum(map(has, keys)):3} of {len(keys):3}")
        return 0
    if len(words) == 2 and words[0] == "page" and words[1].removesuffix(".swift") in (sources := swift()):
        keys = used(sources[words[1].removesuffix(".swift")], catalog)
        new = [lines(k, catalog) for k in keys if not has(k)]
        print(f"<!-- {len(keys)} texts, {len(keys) - len(new)} are here already. values/strings.xml: -->", *(en for en, _ in new), sep="\n")
        print("<!-- values-tr/strings.xml: -->", *(tr for _, tr in new), sep="\n")
        return 0
    print(__doc__)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
