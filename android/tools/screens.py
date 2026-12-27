"""Takes pictures of the app's own pages, all of them from the sample hive: nobody in them is real.

    python3 -m pip install pillow
    python3 android/tools/screens.py --adb COMMAND --out FOLDER
    ... --sizes phone --languages tr --modes day --pages 02-sample-hive,26-terminal

COMMAND is the adb command that reaches one emulator and nothing else, such as "adb -s emulator-5554". There is no default, so
that no phone on a cable is ever taken, and whatever is not an emulator is refused. The debug build stands on it already.

A picture is taken only while the first page, or the bar that says that this is a sample, stands on the glass, before and after. An
app that is paired with a computer begins with neither: the script stops there, and it never clears any data. A page that does not
come, or that says that it could not read something, is said at the end, and the walk goes on. What the script changes on the emulator (size, night, letters, motion, the status
bar, the language of the app) is put back.

The sizes are those that Google Play takes, https://support.google.com/googleplay/android-developer/answer/9866151, read on
24 December 2026: PNG without alpha, at most 8 MB. Phone: each side 320 to 3840 pixels, 9:16 and at least 1080 x 1920 to be
recommended, 2 to 8 pictures. Tablet: 1080 to 7680 pixels, 16:9 or 9:16, at least 4 pictures. The long side is at most 2.3 times
the short one. Nothing is sent anywhere from here.

screens.tsv says in both languages what a person sees on each page.
"""
import argparse
import io
import re
import shlex
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from texts import texts  # noqa: E402

APP = "io.github.umitkacar.kovanz.debug"
PAGE = "io.github.umitkacar.kovanz.MainActivity"
# Pixels wide and high, and pixels in an inch.
SIZES = {"phone": (1080, 1920, 420), "tablet": (2560, 1440, 320)}
LANGUAGES = {"tr": ("tr-TR", "values-tr"), "en": ("en-US", "values")}
# Night, and how large the letters are.
MODES = {"day": ("no", "1.0"), "night": ("yes", "1.0"), "large": ("no", "2.0")}
# Only letters that the keyboard of adb has.
TASK = {"tr": "Arama testini yaz", "en": "Write the test for the search"}
# The last choice of the first question in the sample hive, in its own words.
FOR_GOOD = {"tr": "Bu oturumda hep izin ver", "en": "Always allow in this session"}
MOST_BYTES = 8 * 1024 * 1024
# What a page says when it could not read something. Nobody shall see that on a picture.
NOT_READ = ("screen_not_certain", "line_is_broken", "line_broke_again", "terminal_closed", "nothing_to_read", "needs_newer_kovan_app",
            "the_kovan_app_on_the_computer", "the_computer_did_not_answer_look", "no_record_of_this_talk", "there_is_no_record_of_this", "cannot_be_shown")


class NotThere(Exception):
    """A page is not as the script knows it."""


class Glass:
    """One emulator, through the command that reaches it."""

    def __init__(self, adb: str, app: str):
        self.adb, self.app = shlex.split(adb), app

    def run(self, *words: str) -> bytes:
        return subprocess.run([*self.adb, *words], check=True, capture_output=True, timeout=120).stdout

    def shell(self, line: str) -> str:
        return self.run("shell", line).decode("utf-8", "replace").replace("\r", "").strip()

    def places(self) -> list[tuple[str, tuple[int, int]]]:
        """Every text and description on the glass, and the middle of each."""
        out = self.shell("rm -f /sdcard/glass.xml; uiautomator dump /sdcard/glass.xml > /dev/null 2>&1; cat /sdcard/glass.xml; rm -f /sdcard/glass.xml")
        return places(out)

    def waits(self, word: str, seconds: float = 60, is_part: bool = False) -> tuple[int, int]:
        until = time.monotonic() + seconds
        while True:
            seen = self.places()
            # A row says all its texts in one, and her name among them.
            for fits in (lambda text: text == word, lambda text: re.search(rf"(?<![\w-]){re.escape(word)}(?![\w-])", text) and is_part):
                for text, middle in seen:
                    if fits(text):
                        return middle
            if time.monotonic() > until and not seen:
                raise NotThere(f"nothing can be read from the glass while {word!r} is looked for: the emulator is too slow just now, or another window has the glass")
            if time.monotonic() > until:
                raise NotThere(f"{word!r} is not on the glass, but: " + " | ".join(text[:40] for text, _ in seen)[:400])
            time.sleep(0.5)

    def tap(self, word: str, is_part: bool = False) -> None:
        try:
            x, y = self.waits(word, 15, is_part)
        except NotThere:
            self.reach(word, is_part)
            x, y = self.waits(word, 15, is_part)
        self.shell(f"input tap {x} {y}")

    def waits_for_no(self, word: str, seconds: float = 60) -> None:
        until = time.monotonic() + seconds
        while not (seen := self.places()) or word in {text for text, _ in seen}:
            if time.monotonic() > until:
                raise NotThere(f"{word!r} does not go away")
            time.sleep(0.5)

    def reach(self, word: str, is_part: bool = False) -> None:
        """Moves the page up until the word is there."""
        for _ in range(10):
            try:
                self.waits(word, 1, is_part)
                return
            except NotThere:
                seen = self.places()
            if seen:
                # Over a text of the page: on a tablet two pages stand side by side.
                x = max(seen, key=lambda one: one[1][1])[1][0]
                height = max(y for _, (_, y) in seen)
                self.shell(f"input swipe {x} {height * 7 // 10} {x} {height * 3 // 10} 600")
                time.sleep(1)
        self.waits(word, 1, is_part)

    def back(self) -> None:
        self.shell("input keyevent BACK")
        time.sleep(1)


def places(dump: str) -> list[tuple[str, tuple[int, int]]]:
    if "<hierarchy" not in dump:
        return []
    found = []
    for node in ET.fromstring(dump[dump.index("<hierarchy"):]).iter("node"):
        left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds", "[0,0][0,0]")))
        if right > left and bottom > top:
            found += [(text, ((left + right) // 2, (top + bottom) // 2)) for text in (node.get("text"), node.get("content-desc")) if text]
    return found


def faults(size: tuple[int, int], wanted: tuple[int, int], length: int) -> list[str]:
    """What Google Play would not take."""
    short, long = sorted(size)
    return ([f"{size[0]} x {size[1]} and not {wanted[0]} x {wanted[1]}"] if size != wanted else []) \
        + ([f"{long} is more than 2.3 times {short}"] if long > 2.3 * short else []) \
        + (["a short side under 1080"] if short < 1080 else []) \
        + ([f"{length} bytes are more than 8 MB"] if length > MOST_BYTES else [])


def without_alpha(png: bytes) -> tuple[bytes, tuple[int, int]]:
    from PIL import Image
    image = Image.open(io.BytesIO(png)).convert("RGB")
    out = io.BytesIO()
    image.save(out, "PNG", optimize=True)
    return out.getvalue(), image.size


class Walk:
    """One way through the sample, in one size, one language and one light. Each leg begins in the hive and comes back to it."""

    def __init__(self, glass: Glass, folder: Path, size: str, language: str, mode: str, pages: set[str] | None):
        self.glass, self.size, self.language, self.mode, self.pages = glass, size, language, mode, pages
        self.folder = folder / size
        self.words = {name: text for (name, form), text in texts(LANGUAGES[language][1]).items() if not form}
        self.taken, self.missed = 0, []

    def go(self, word: str) -> None:
        self.glass.tap(self.words[word])

    def there(self, word: str) -> None:
        self.glass.waits(self.words[word])

    def is_read(self, name: str) -> None:
        for text, _ in self.glass.places():
            for word in NOT_READ:
                if self.words[word] in text:
                    raise NotThere(f"{name}: the page says {self.words[word]!r}")

    def picture(self, name: str, *there: str, bar: str = "only_a_sample", on_its_side: bool = False) -> None:
        """[there]: names of the words that say that the page has come. [bar]: the words that say whose page it is."""
        if self.pages and name not in self.pages:
            return
        for word in there:
            self.there(word)
        time.sleep(1.5)
        self.glass.waits(self.words[bar], 15)
        self.is_read(name)
        png, size = without_alpha(self.glass.run("exec-out", "screencap", "-p"))
        self.glass.waits(self.words[bar], 15)
        self.is_read(name)
        width, height = SIZES[self.size][:2]
        wrong = faults(size, (height, width) if on_its_side else (width, height), len(png))
        if wrong:
            raise NotThere(f"{name}: " + ", ".join(wrong))
        self.folder.mkdir(parents=True, exist_ok=True)
        file = self.folder / f"{name}-{self.language}-{self.mode}.png"
        file.write_bytes(png)
        self.taken += 1
        print(f"{self.size}/{file.name}", flush=True)

    def types(self, text: str) -> None:
        self.glass.shell("input text " + shlex.quote(text.replace(" ", "%s")))
        # The keyboard would lie over the page.
        if "mInputShown=true" in self.glass.shell("dumpsys input_method"):
            self.glass.back()

    def start(self) -> None:
        self.glass.shell(f"am force-stop {self.glass.app}")
        self.glass.shell(f"am start -W -n {self.glass.app}/{PAGE}")
        # Nothing is taken and nothing is touched where a computer is paired.
        self.glass.waits(self.words["your_agents_one_hive"], 120)
        if self.mode != "large":
            self.there("look_around")

    def home(self) -> None:
        """The hive or the list. One step back too many would leave the sample, so each step looks first."""
        for _ in range(8):
            seen = {text for text, _ in self.glass.places()}
            if self.words["list"] in seen:
                return
            if self.words["your_agents_one_hive"] in seen:
                self.go("look_around")
                self.there("only_a_sample")
            elif seen:
                self.glass.back()
            else:
                time.sleep(2)
        raise NotThere("no way back to the hive")

    def open(self, agent: str, side: str = "talk") -> None:
        """From the list to her page, where her terminal comes first."""
        self.go("list")
        self.glass.tap(agent, is_part=True)
        self.there("terminal")
        if side == "talk":
            self.go("talk")

    def first(self) -> None:
        self.start()
        self.picture("01-first-start", bar="your_agents_one_hive" if self.mode == "large" else "look_around")

    def hive(self) -> None:
        # The app remembers whether the person looked at the list last.
        self.go("hive")
        self.picture("02-sample-hive", "tasks")
        # The last line of the card: the two buttons over it may still lie half under the bar.
        self.glass.reach(FOR_GOOD[self.language])
        self.picture("08-hive-question", "allow")

    def list(self) -> None:
        self.go("list")
        self.picture("07-list")

    def question(self) -> None:
        self.open("release-notes")
        self.picture("14-talk-question", "allow")

    def talk(self) -> None:
        self.open("test-runner")
        self.picture("13-talk")
        self.home()
        self.open("docs-writer")
        self.picture("20-talk-file-from-her")
        self.go("search")
        self.types("kovan")
        self.picture("23-search")

    def terminal(self) -> None:
        # Hers has the most in it.
        self.open("release-notes", side="terminal")
        self.glass.waits_for_no(self.words["opening_her_terminal"])
        self.picture("26-terminal")
        if self.size == "phone":
            self.glass.shell("settings put system user_rotation 1")
            try:
                time.sleep(3)
                self.picture("27-terminal-side", on_its_side=True)
            finally:
                self.glass.shell("settings put system user_rotation 0")
                time.sleep(3)

    def changes(self) -> None:
        self.open("ios-builder")
        self.go("more")
        self.go("changes_in_this_folder")
        self.picture("24-changes", "compared_with_the_last_commit")
        self.glass.tap("InboxRow.swift", is_part=True)
        time.sleep(2)
        self.picture("25-changes-file")

    def inbox(self) -> None:
        self.go("tab_inbox")
        self.picture("10-inbox", "waiting_for_you")
        self.go("what_happened")
        self.picture("12-happened", "the_last_24_hours")

    def tasks(self) -> None:
        self.go("tasks")
        self.picture("30-tasks-empty", "new_task")
        self.go("new_task")
        self.there("give_the_task")
        self.types(TASK[self.language])
        self.glass.waits(TASK[self.language])
        self.picture("31-task-new", "give_the_task")
        self.go("give_the_task")
        self.there("finished")
        self.picture("29-tasks", "finished")

    def new_agent(self) -> None:
        self.go("new_agent")
        self.picture("32-agent-new", "in_which_project")

    def closing(self) -> None:
        self.open("test-runner", side="terminal")
        # The card is a window of its own: the bar behind it is in the picture, and is looked for before and after it.
        self.there("only_a_sample")
        self.go("more")
        self.go("close_this_agent")
        self.picture("33-agent-close", "keep_her", bar="her_talk_stays")

    def settings(self) -> None:
        self.go("settings")
        self.picture("35-settings", "music_and_sounds")
        self.go("music_and_sounds")
        self.picture("39-sounds", "music_when_the_app_opens")
        self.glass.back()
        self.glass.reach(self.words["open_source_licences"])
        self.picture("36-settings-lower", "open_source_licences")
        self.go("help")
        self.picture("42-help", "computer_does_not_answer")
        self.glass.back()
        self.glass.reach(self.words["open_source_licences"])
        self.go("open_source_licences")
        self.picture("43-licences", "the_work_of_others")

    def answer(self) -> None:
        """The last one: afterwards nobody asks any more."""
        self.open("release-notes")
        self.there("allow")
        time.sleep(2) # a touch counts only when the question has been seen for a moment
        self.go("allow")
        self.glass.waits_for_no(self.words["allow"])
        time.sleep(5)
        self.picture("03-sample-talk")
        self.home()
        self.go("tab_inbox")
        for _ in range(3):
            # Somebody can finish just now.
            self.go("all_seen")
            try:
                self.glass.waits(self.words["nothing_needs_you"], 8)
                break
            except NotThere:
                continue
        self.picture("11-inbox-empty", "nothing_needs_you")

    def walk(self) -> None:
        self.start()
        for leg, pages in LEGS.items():
            if self.pages and not self.pages.intersection(pages):
                continue
            before = self.taken
            try:
                if leg != "first":
                    self.home()
                getattr(self, leg)()
            except NotThere as wrong:
                wanted = [name for name in pages if not self.pages or name in self.pages]
                self.missed.append(f"{', '.join(wanted[self.taken - before:])}: {wrong}")
                self.start()
        self.home()
        self.go("hive")
        self.glass.shell(f"am force-stop {self.glass.app}")


# The numbers and names of the walk that lays the pages of both apps side by side. What it lists beside these has no place in the
# sample: a pairing and its computers (04 to 06, 09, 37, 38, 40, 41, 44, 45, 48), her commands (15, 16), an address, a PDF or a picture
# from her (17, 21, 22), what the person speaks or sends (18, 19), an agent that ends at the computer (28), the board (34), the dance (46). On a tablet every page is 47.
LEGS = {
    "first": ("01-first-start",),
    "hive": ("02-sample-hive", "08-hive-question"),
    "list": ("07-list",),
    "question": ("14-talk-question",),
    "talk": ("13-talk", "20-talk-file-from-her", "23-search"),
    "terminal": ("26-terminal", "27-terminal-side"),
    "changes": ("24-changes", "25-changes-file"),
    "inbox": ("10-inbox", "12-happened"),
    "tasks": ("30-tasks-empty", "31-task-new", "29-tasks"),
    "new_agent": ("32-agent-new",),
    "closing": ("33-agent-close",),
    "settings": ("35-settings", "39-sounds", "36-settings-lower", "42-help", "43-licences"),
    "answer": ("03-sample-talk", "11-inbox-empty"),
}
PAGES = tuple(page for pages in LEGS.values() for page in pages)


SETTINGS = (("global", "animator_duration_scale"), ("global", "sysui_demo_allowed"), ("global", "hide_error_dialogs"),
            ("system", "font_scale"), ("system", "accelerometer_rotation"), ("system", "user_rotation"))


class Borrowed:
    """What the emulator was like before, and is again afterwards."""

    def __init__(self, glass: Glass):
        self.glass = glass

    def __enter__(self):
        shell = self.glass.shell
        self.settings = {(where, key): shell(f"settings get {where} {key}") for where, key in SETTINGS}
        self.window = {what: re.search(r"Override \w+: (\S+)", shell(f"wm {what}")) for what in ("size", "density")}
        self.night = "yes" if "yes" in shell("cmd uimode night") else "no"
        self.languages = re.search(r"\[(.*)\]", shell(f"cmd locale get-app-locales {self.glass.app}"))
        return self

    def __exit__(self, *_):
        shell = self.glass.shell
        lines = ["am broadcast -a com.android.systemui.demo -e command exit > /dev/null", f"cmd uimode night {self.night} > /dev/null",
                 f"cmd locale set-app-locales {self.glass.app} --locales '{self.languages[1] if self.languages else ''}'"]
        lines += [f"wm {what} {old[1] if old else 'reset'}" for what, old in self.window.items()]
        lines += [f"settings delete {where} {key} > /dev/null" if old == "null" else f"settings put {where} {key} {old}" for (where, key), old in self.settings.items()]
        for line in lines:
            try:
                shell(line)
            except (subprocess.SubprocessError, OSError) as wrong:
                print(f"NOT PUT BACK: {line}: {wrong}", file=sys.stderr)


def prepare(glass: Glass, size: str, language: str, mode: str) -> None:
    width, height, density = SIZES[size]
    glass.shell(f"wm size {width}x{height}; wm density {density}; cmd uimode night {MODES[mode][0]} > /dev/null")
    glass.shell(f"settings put system font_scale {MODES[mode][1]}; settings put system accelerometer_rotation 0; settings put system user_rotation 0")
    glass.shell(f"cmd locale set-app-locales {glass.app} --locales {LANGUAGES[language][0]}")
    # Without motion a page comes to rest, and the film of the start does not lie over it.
    glass.shell("settings put global animator_duration_scale 0; settings put global sysui_demo_allowed 1")
    # On a slow computer Android says over the page that something of its own does not answer.
    glass.shell("settings put global hide_error_dialogs 1")
    time.sleep(3)
    # A whole hour, a full battery and no icon of anybody.
    for what in ("enter", "clock -e hhmm 1000", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4 -e fully true",
                 "network -e mobile hide", "notifications -e visible false"):
        glass.shell(f"am broadcast -a com.android.systemui.demo -e command {what} > /dev/null")


def main(words: list[str]) -> int:
    parser = argparse.ArgumentParser(description="Pictures of the app's pages, from the sample hive on one emulator.")
    parser.add_argument("--adb", required=True, help="the adb command that reaches that emulator and nothing else")
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--app", default=APP)
    for name, all_of_it in (("sizes", SIZES), ("languages", LANGUAGES), ("modes", MODES), ("pages", PAGES)):
        parser.add_argument(f"--{name}", default=",".join(all_of_it) if name != "modes" else "day,night", help=f"some of {','.join(all_of_it)}")
    asked = parser.parse_args(words)
    chosen = {}
    for name, all_of_it in (("sizes", SIZES), ("languages", LANGUAGES), ("modes", MODES), ("pages", PAGES)):
        chosen[name] = getattr(asked, name).split(",")
        if unknown := set(chosen[name]) - set(all_of_it):
            parser.error(f"--{name}: {', '.join(sorted(unknown))}")
    glass = Glass(asked.adb, asked.app)
    if glass.shell("getprop ro.boot.qemu") != "1" and glass.shell("getprop ro.kernel.qemu") != "1":
        print("This is no emulator. Nothing was touched.", file=sys.stderr)
        return 65
    if glass.shell("getprop sys.boot_completed") != "1":
        print("The emulator has not finished starting. Nothing was touched.", file=sys.stderr)
        return 75
    if f"package:{asked.app}" not in glass.shell("pm list packages").split():
        print(f"{asked.app} does not stand on it. Nothing was touched.", file=sys.stderr)
        return 66
    taken, missed = 0, []
    with Borrowed(glass):
        for size in chosen["sizes"]:
            for language in chosen["languages"]:
                for mode in chosen["modes"]:
                    walk = Walk(glass, asked.out, size, language, mode, set(chosen["pages"]))
                    try:
                        prepare(glass, size, language, mode)
                        walk.walk()
                    except (NotThere, subprocess.SubprocessError) as wrong:
                        walk.missed.append(str(wrong))
                    missed += [f"{size} {language} {mode}: {one}" for one in walk.missed]
                    taken += walk.taken
    print(f"{taken} pictures")
    for one in missed:
        print(f"NOT TAKEN: {one}", file=sys.stderr)
    return 1 if missed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
