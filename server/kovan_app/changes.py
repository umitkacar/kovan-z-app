"""What is not committed yet in the folder in which an agent works. It is only read.

A repository can bring programs that git starts even when it is only asked what has changed: a watcher, filters, its own way
to compare; the switches of `git diff` do not stop all of them. So git never reads the project's settings here, nor the
owner's. It works with a folder of ours: settings of our own, the number of the last commit, a copy of the index, and the
project's objects only as a place to read from. Whatever git would write falls into that folder, and it goes at the end."""

from __future__ import annotations

import contextlib
import fnmatch
import hashlib
import os
import re
import select
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import time
from pathlib import Path

from . import talk
from .alike import alikes
from .ask import written_out

GITS = ("/usr/bin/git", "/opt/homebrew/bin/git", "/usr/local/bin/git")
TIME_S = 10.0
TRIES = 3
FILES, LINES, LINE_MAX, BYTES = 300, 2_000, 2_000, 256 * 1024
LIST_BYTES, INDEX_MAX, IGNORE_MAX = 4 << 20, 256 << 20, 1 << 20
SECRET = (".env", ".env.*", ".netrc", ".npmrc", ".pypirc", ".pgpass", ".htpasswd", ".git-credentials", "*.pem", "*.key", "*.p8", "*.p12", "*.ppk",
          "*.jks", "*.keystore", "*.kdbx", "id_*", "credentials*")
# What a project says about its files here does not count: it cannot call a text binary, so that nobody looks at it.
PLAIN = "* !diff !filter !text !eol !ident !working-tree-encoding\n"
STATES = {"A": "new", "D": "deleted", "R": "renamed"}
OWN = "kovan-app-changes-"
ID = re.compile(r"[0-9a-f]{32}")


class Unread(Exception):
    """args: `no_repository`, `no_change` or `too_slow`."""


def program() -> str | None:
    for path in GITS:
        if os.access(path, os.X_OK):
            if sys.platform == "darwin" and path == "/usr/bin/git" and subprocess.run(
                    ["/usr/bin/xcode-select", "-p"], capture_output=True, timeout=5).returncode:
                continue   # without Apple's tools this one only opens a window that wants to install them
            return path
    return None


def lies_in(folder: Path, top: str) -> bool:
    """By the folders themselves and not by their names: macOS writes one folder in small and in large letters."""
    try:
        return any(os.path.samefile(one, top) for one in (folder, *folder.parents))
    except OSError:
        return False


class Reading:
    """One look at one folder, with all of git's work inside one stretch of time."""

    def __init__(self, folder: Path, own: Path, end: float):
        self.folder, self.own, self.end, self.opened = folder, own, end, False
        self.git = program()
        if self.git is None:
            raise Unread("no_repository")
        self.env = {"PATH": "/usr/bin:/bin", "HOME": str(own), "LC_ALL": "C", "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
                    "GIT_CONFIG_NOSYSTEM": "1", "GIT_OPTIONAL_LOCKS": "0", "GIT_TERMINAL_PROMPT": "0", "GIT_NO_LAZY_FETCH": "1",
                    "GIT_LITERAL_PATHSPECS": "1", "GIT_NO_REPLACE_OBJECTS": "1"}

    def run(self, *args: str, most: int = LIST_BYTES, ok=(0,), given: bytes = b"") -> tuple[bytes, bool]:
        """(what it wrote, whether that was cut). Nothing longer is kept, and nothing of it runs on behind us."""
        line = [self.git, "--no-pager", "-c", "core.fsmonitor=false", "-c", "core.hooksPath=/dev/null", "-c", "protocol.allow=never", *args]
        with tempfile.TemporaryFile() as words:
            words.write(given)
            words.seek(0)
            done = subprocess.Popen(line, cwd=self.folder, env=self.env, stdin=words, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                                    start_new_session=True)
        out, cut = bytearray(), False
        try:
            while not cut:
                left = self.end - time.monotonic()
                if left <= 0 or not select.select([done.stdout], [], [], left)[0]:
                    raise Unread("too_slow")
                piece = os.read(done.stdout.fileno(), 65_536)
                if not piece:
                    break
                out += piece
                cut = len(out) > most
            if not cut:
                try:
                    code = done.wait(max(0.1, self.end - time.monotonic()))
                except subprocess.TimeoutExpired:
                    raise Unread("too_slow") from None
                if code not in ok:
                    raise Unread("no_repository")
        finally:
            with contextlib.suppress(ProcessLookupError, PermissionError):
                os.killpg(done.pid, signal.SIGKILL)
            done.wait()
            done.stdout.close()
        return bytes(out[:most]), cut

    def word(self, *args: str) -> str | None:
        return os.fsdecode(self.run(*args, ok=(0, 1, 128))[0]).rstrip("\n") or None

    def belongs(self, top: str, common: str, its: str) -> bool:
        """A folder can hold a file `.git` that names the repository of another one. So git's own folder lies in this project, or
        it says by itself that this project is its place, as those of a linked tree and of a submodule do. Not asked is
        `objects/info/alternates`, which `git clone --shared` lives by: whoever prepares one has to know a commit of the other
        repository by its number already."""
        its, common = os.path.realpath(its), os.path.realpath(common)
        if lies_in(Path(its), top) and lies_in(Path(common), top):
            return True
        try:
            if os.path.basename(os.path.dirname(its)) == "worktrees" and os.path.samefile(os.path.dirname(os.path.dirname(its)), common):
                with os.fdopen(os.open(os.path.join(its, "gitdir"), os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK), "rb") as file:
                    back = os.fsdecode(file.read(4_096)).rstrip("\n")
                return os.path.samefile(os.path.dirname(os.path.join(its, back)), top)
            back = os.fsdecode(self.run("config", "--file", os.path.join(its, "config"), "--no-includes", "--get", "core.worktree", ok=(0, 1))[0]).rstrip("\n")
            return bool(back) and os.path.samefile(its, common) and os.path.samefile(os.path.join(its, back), top)
        except OSError:
            return False

    def open(self) -> None:
        """The only questions that git answers with the project's own settings: where its places are. They start nothing."""
        said = os.fsdecode(self.run("rev-parse", "--show-toplevel", "--git-common-dir", "--git-path", "objects", "--git-path", "index",
                                    "--absolute-git-dir", "--show-object-format", ok=(0, 128))[0]).split("\n")
        if len(said) != 7:
            raise Unread("no_repository")
        # A project can name any folder as its own place (core.worktree). Only the one around hers counts.
        if not lies_in(self.folder, said[0]):
            raise Unread("no_repository")
        top, common, objects, index, its, kind = (said[0], *(os.path.join(self.folder, one) for one in said[1:5]), said[5])
        if not self.belongs(top, common, its):
            raise Unread("no_repository")
        self.commit, self.branch = self.word("rev-parse", "--verify", "-q", "HEAD^{commit}"), self.word("symbolic-ref", "-q", "--short", "HEAD")
        (self.own / "objects" / "info").mkdir(parents=True)
        (self.own / "refs").mkdir()
        (self.own / "info").mkdir()
        (self.own / "objects" / "info" / "alternates").write_bytes(os.fsencode(os.path.realpath(objects)) + b"\n")
        (self.own / "config").write_text("[core]\n\tbare = false\n\tbigFileThreshold = 20m\n\tquotePath = false\n\trepositoryformatversion = "
                                         + ("1\n[extensions]\n\tobjectFormat = sha256\n" if kind == "sha256" else "0\n"))
        (self.own / "HEAD").write_text(f"{self.commit}\n" if self.commit else "ref: refs/heads/none\n")
        with contextlib.suppress(FileNotFoundError):
            parts = [Path(index), *Path(its).glob("sharedindex.*")]
            looks = [os.stat(part) for part in parts]
            if not all(stat.S_ISREG(look.st_mode) for look in looks) or sum(look.st_size for look in looks) > INDEX_MAX:
                raise Unread("too_slow")
            # With its time: by that git knows which files it has to look into, though their size and second are as before.
            shutil.copy2(index, self.own / "index")
            for shared in parts[1:]:
                shutil.copy2(shared, self.own / shared.name)
        (self.own / "info" / "exclude").write_bytes(b"\n".join(ignored(path) for path in (owners_ignore(self.git), Path(common) / "info" / "exclude")))
        self.env.update(GIT_DIR=str(self.own), GIT_WORK_TREE=top)
        nothing = self.word("hash-object", "-t", "tree", "-w", "--stdin")   # the empty tree
        self.env["GIT_ATTR_SOURCE"] = nothing
        (self.own / "info" / "attributes").write_text(PLAIN)   # an older git does not know the word above
        self.base, self.opened = self.commit or nothing, True

    def files(self) -> tuple[list[dict], bool]:
        """What differs from the last commit, with the new ones. git compares the copy, in which the new ones are only noted."""
        there, more = self.run("ls-files", "-z", "--others", "--exclude-standard", "--", ".")
        new = [one for one in there.split(b"\0")[:-1] if not one.endswith(b"/")]   # with "/": a repository of its own
        more |= len(new) > FILES
        if new:
            self.run("add", "--intent-to-add", "--ignore-errors", "--pathspec-from-file=-", "--pathspec-file-nul", ok=(0, 1, 128),
                     given=b"\0".join(new[:FILES]) + b"\0")
        said, cut = self.run(*self.compare(), "--raw", "--numstat", "-z", "--", ".")
        found = parsed(said)
        for one in found:
            one["stamp"] = self.stamp(one)
        return found[:FILES], more or cut or len(found) > FILES

    def compare(self) -> tuple[str, ...]:
        return ("diff", "--no-ext-diff", "--no-textconv", "--no-color", "--ignore-submodules=all", "--relative", "-M", self.base)

    def stamp(self, one: dict) -> str:
        try:
            its = os.lstat(self.folder / os.fsdecode(one["path"]))
            now = f"{its.st_mtime_ns} {its.st_size} {its.st_ino} {its.st_mode}"
        except OSError:
            now = "gone"
        return hashlib.sha256(f"{self.base} {one['state']} {now}".encode()).hexdigest()[:16]

    def lines(self, one: dict) -> dict:
        """Those of this one file. To git a name means everything below it as well: where a file "conf" has become a folder, its
        name would bring the lines of "conf/.env". So nothing below is asked for, and git says before the lines whose they are."""
        paths = [os.fsdecode(path) for path in (one["was"], one["path"]) if path]
        env, self.env = self.env, {k: v for k, v in self.env.items() if k != "GIT_LITERAL_PATHSPECS"}
        try:
            said, cut = self.run(*self.compare(), "--raw", "-p", "-z", "--", *(f":(literal){path}" for path in paths),
                                 *(f":(exclude,literal){path}/" for path in paths), most=BYTES)
        finally:
            self.env = env
        found, rest = entries(said)
        if [(its["path"], its["was"]) for its in found] != [(one["path"], one["was"])]:
            raise Unread("no_change")
        return pieces(rest, cut)


def ignored(path: Path | None) -> bytes:
    with contextlib.suppress(OSError):
        if path and path.is_file() and path.stat().st_size <= IGNORE_MAX:
            return path.read_bytes()
    return b""


def owners_ignore(git: str) -> Path | None:
    """The list of what the owner never wants to see. It is the one thing of theirs that counts here, and only as a text."""
    with contextlib.suppress(OSError, subprocess.SubprocessError):
        said = subprocess.run([git, "config", "--global", "--type=path", "--get", "core.excludesFile"], cwd="/", capture_output=True,
                              timeout=3).stdout
        if said.strip():
            return Path(os.fsdecode(said.rstrip(b"\n")))
    return Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "git" / "ignore"


def entries(said: bytes) -> tuple[list[dict], bytes]:
    """`--raw -z`: what has become of each file, and whatever stands behind it."""
    found = []
    while said.startswith(b":"):
        head, whole, _ = said.partition(b"\0")
        if not whole:
            break   # cut in the middle
        state = head.split(b" ")[4][:1].decode()
        two = state in ("R", "C")
        words = said.split(b"\0", 2 + two)
        if len(words) < 3 + two:
            break
        found.append({"path": words[1 + two], "was": words[1] if two else None, "state": STATES.get(state, "changed"),
                      "added": None, "removed": None, "binary": False})
        said = words[-1]
    return found, said.lstrip(b"\0")


def parsed(said: bytes) -> list[dict]:
    """`--raw --numstat -z`: first what has become of each file, then the numbers of each."""
    found, rest = entries(said)
    words, at = rest.split(b"\0"), 0
    by_path = {one["path"]: one for one in found}
    while at < len(words) - 1 and words[at].count(b"\t") >= 2:
        added, removed, path = words[at].split(b"\t", 2)
        if not path and at + 2 < len(words):
            path, at = words[at + 2], at + 2
        if one := by_path.get(path):
            one.update(binary=added == b"-", added=None if added == b"-" else int(added), removed=None if added == b"-" else int(removed))
        at += 1
    return found


def pieces(said: bytes, cut: bool) -> dict:
    found, altered, count, new = [], False, 0, []
    rows = said.split(b"\n")
    if cut:
        rows.pop()   # half a line
    left = [0, 0]
    crlf = windows(rows)
    for row in rows:
        begun = re.match(rb"@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@", row) if left == [0, 0] else None
        if begun:
            left = [int(begun[2] or 1), int(begun[4] or 1)]
            found.append({"from_old": int(begun[1]), "from_new": int(begun[3]), "lines": []})
        elif found and row[:1] in (b" ", b"+", b"-") and left != [0, 0]:
            if count == LINES:
                cut = True
                break
            mark, whole = row[:1].decode(), (row[1:-1] if crlf else row[1:]).decode("utf-8", "surrogateescape")
            left = [left[0] - (mark != "+"), left[1] - (mark != "-")]
            text = written_out(whole[:LINE_MAX])
            altered |= text != whole[:LINE_MAX]
            cut |= len(whole) > LINE_MAX
            found[-1]["lines"].append({"mark": mark, "text": text})
            new += [text] if mark == "+" else []
            count += 1
    return {"pieces": found, "cut": cut, "crlf": crlf, "altered": altered, "look_alikes": alikes("\n".join(new))}


def windows(rows: list[bytes]) -> bool:
    """Whether every line of the file ends as on Windows. Then it is said once, and not behind each of them."""
    seen, inside = 0, False
    for row in rows:
        if row.startswith(b"@@ "):
            inside = True
        elif inside and row[:1] in (b" ", b"+", b"-"):
            if not row.endswith(b"\r"):
                return False
            seen += 1
    return seen > 0


def secret(path: bytes | None) -> bool:
    name = os.path.basename(os.fsdecode(path or b"")).lower()
    return any(fnmatch.fnmatchcase(name, kind) for kind in SECRET)


def shown(path: bytes | None) -> str | None:
    return None if path is None else written_out(path.decode("utf-8", "surrogateescape")).replace("\n", "\\n").replace("\t", "\\t")


def told(one: dict) -> dict:
    hidden = secret(one["path"]) or secret(one["was"])
    return {"id": hashlib.sha256(one["path"]).hexdigest()[:32], "name": shown(one["path"]), "was": shown(one["was"]), "state": one["state"],
            "added": None if hidden else one["added"], "removed": None if hidden else one["removed"], "binary": one["binary"], "secret": hidden,
            "stamp": one["stamp"]}


def folder_of(process: str, home: Path | None = None) -> Path:
    """Hers as she names it, when it is a real one of this user and not the whole home."""
    home = home or Path.home()
    try:
        folder = Path(os.path.realpath(str(talk.note(process, home)["cwd"])))
        its = os.stat(folder)
    except (talk.NoTalk, KeyError, OSError, ValueError):
        raise Unread("no_repository") from None
    if not stat.S_ISDIR(its.st_mode) or its.st_uid != os.getuid() or folder == Path(os.path.realpath(home)):
        raise Unread("no_repository")
    return folder


def swept() -> None:
    """A host that was killed leaves its folder behind. None of them lives longer than git's work."""
    for left in Path(tempfile.gettempdir()).glob(f"{OWN}*"):
        with contextlib.suppress(OSError):
            its = left.lstat()
            if stat.S_ISDIR(its.st_mode) and its.st_uid == os.getuid() and time.time() - its.st_mtime > 6 * TIME_S:
                shutil.rmtree(left, ignore_errors=True)


def read(process: str, id: str | None = None, home: Path | None = None) -> dict:
    """The list, or with an id the lines of one file out of a list made anew. When a file goes while git looks at it, as during a
    rebase, git gives up; then it is asked once more from the start, all inside the same stretch of time."""
    home = home or Path.home()
    folder = folder_of(process, home)
    swept()
    end = time.monotonic() + TIME_S
    for _ in range(TRIES):
        with tempfile.TemporaryDirectory(prefix=OWN) as own:
            reading = Reading(folder, Path(own), end)
            try:
                return look(reading, id, home)
            except Unread as why:
                if str(why) != "no_repository" or not reading.opened:
                    raise
    raise Unread("too_slow")   # there is one, and git does not come to an end with it


def look(reading: Reading, id: str | None, home: Path) -> dict:
    reading.open()
    found, more = reading.files()
    if id is not None:
        one = next((one for one in found if told(one)["id"] == id), None)
        if one is None:
            raise Unread("no_change")
        its = told(one)
        none = {"pieces": [], "cut": False, "crlf": False, "altered": False, "look_alikes": []}
        return {"file": its, **(none if its["secret"] or its["binary"] else reading.lines(one))}
    base = None
    if reading.commit:
        said = reading.run("log", "-1", "--format=%h%x00%ct%x00%s", reading.commit)[0].decode("utf-8", "replace")
        number, at, title = said.rstrip("\n").split("\0")
        base = {"commit": number, "at_ms": int(at) * 1000, "title": written_out(title)[:200]}
    whole, root = str(reading.folder), os.path.realpath(home)
    return {"folder": "~" + whole[len(root):] if (whole + "/").startswith(root + "/") else whole,
            "branch": reading.branch and written_out(reading.branch)[:200], "base": base, "more": more, "files": [told(one) for one in found]}
