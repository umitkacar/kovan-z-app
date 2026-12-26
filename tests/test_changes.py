"""What is not committed in an agent's folder. A repository can bring programs, so most of this is about what must not happen."""

import contextlib
import io
import json
import os
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_say  # noqa: E402
from kovan_app import changes, talk  # noqa: E402
from test_agents import without_tests  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"
GIT = changes.program()


def git(folder, *args, ok=True, **env):
    done = subprocess.run([GIT, "-c", "user.name=x", "-c", "user.email=x@example.invalid", *args], cwd=folder, capture_output=True, timeout=30, env={
        "PATH": "/usr/bin:/bin", "HOME": str(folder), "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null", "LC_ALL": "C", **env})
    if ok and done.returncode:
        raise AssertionError((args, done.stderr))
    return done.stdout.decode("utf-8", "replace").rstrip("\n")


@unittest.skipUnless(GIT, "NOT RUN: no git here")
class Read(unittest.TestCase):
    def setUp(self):
        its = tempfile.TemporaryDirectory(prefix="kv2-", dir="/tmp", ignore_cleanup_errors=True)
        self.addCleanup(its.cleanup)
        self.home = Path(os.path.realpath(its.name))
        self.work = self.home / "garden"
        self.hits = self.home / "hits"
        old, note = dict(os.environ), talk.note
        self.addCleanup(lambda: (os.environ.clear(), os.environ.update(old)))
        self.addCleanup(setattr, talk, "note", note)
        os.environ.update(HOME=str(self.home), XDG_CONFIG_HOME=str(self.home / ".config"))
        talk.note = lambda process, home=None: {"cwd": str(self.work)}
        self.addCleanup(setattr, tempfile, "tempdir", tempfile.tempdir)   # so that only our own folders are counted
        tempfile.tempdir = str(self.home / "tmp")
        (self.home / "tmp").mkdir()
        self.addCleanup(self.no_folder_is_left)
        self.new()

    def no_folder_is_left(self):
        self.assertEqual(list(Path(tempfile.gettempdir()).glob(f"{changes.OWN}*")), [])

    def new(self, **files):
        """A repository with one commit: a.txt, sub/b.txt, picture.bin."""
        self.work.mkdir()
        git(self.work, "init", "-q", "-b", "main")
        (self.work / "a.txt").write_text("one\ntwo\n")
        (self.work / "sub").mkdir()
        (self.work / "sub" / "b.txt").write_text("".join(f"line {n}\n" for n in range(40)))
        (self.work / "picture.bin").write_bytes(b"\0\1")
        git(self.work, "add", ".")
        git(self.work, "commit", "-qm", "The first bee flies")

    def read(self, name=None):
        """The list, or the lines of the file with this name."""
        its = changes.read("1.1", None, self.home)
        if name is None:
            return its
        return changes.read("1.1", next(one["id"] for one in its["files"] if one["name"] == name), self.home)

    def states(self):
        return {one["name"]: one["state"] for one in self.read()["files"]}

    def why(self):
        with self.assertRaises(changes.Unread) as found:
            self.read()
        return str(found.exception)

    def test_everything_since_the_last_commit(self):
        self.assertEqual(self.read()["files"], [])
        (self.work / "a.txt").write_text("one\nTWO\nthree\n")
        git(self.work, "add", "a.txt")                          # staged
        (self.work / "a.txt").write_text("one\nTWO\nTHREE\n")   # and changed behind it
        (self.work / "notes ğ.md").write_text("fresh\n")
        (self.work / "picture.bin").write_bytes(b"\0\2")
        (self.work / "sub" / "b.txt").rename(self.work / "moved.txt")
        (self.work / ".gitignore").write_text("secret-plan\n")
        (self.work / "secret-plan").write_text("x\n")
        its = self.read()
        example = json.loads((V2 / "changes.json").read_text())["reply"]["body"]["data"]
        self.assertEqual((set(its), set(its["base"]), {frozenset(one) for one in its["files"]}),
                         (set(example), set(example["base"]), {frozenset(example["files"][0])}))
        self.assertEqual((its["folder"], its["branch"], its["base"]["title"], its["more"]), ("~/garden", "main", "The first bee flies", False))
        self.assertEqual({(o["name"], o["was"], o["state"], o["added"], o["removed"], o["binary"]) for o in its["files"]}, {
            ("a.txt", None, "changed", 2, 1, False), ("notes ğ.md", None, "new", 1, 0, False), ("picture.bin", None, "changed", None, None, True),
            ("moved.txt", "sub/b.txt", "renamed", 0, 0, False), (".gitignore", None, "new", 1, 0, False)})
        one = self.read("a.txt")
        example = json.loads((V2 / "change.json").read_text())["reply"]["body"]["data"]
        self.assertEqual((set(one), set(one["pieces"][0]), set(one["pieces"][0]["lines"][0])),
                         (set(example), set(example["pieces"][0]), set(example["pieces"][0]["lines"][0])))
        self.assertEqual(one["pieces"], [{"from_old": 1, "from_new": 1, "lines": [
            {"mark": " ", "text": "one"}, {"mark": "-", "text": "two"}, {"mark": "+", "text": "TWO"}, {"mark": "+", "text": "THREE"}]}])
        self.assertEqual((one["file"], one["cut"], one["altered"]), (next(o for o in its["files"] if o["name"] == "a.txt"), False, False))
        self.assertEqual(self.read("picture.bin")["pieces"], [])
        (self.work / ".gitattributes").write_text("*.txt binary\n")
        self.assertTrue(self.read("a.txt")["pieces"], "a project cannot call a text binary, so that nobody looks at it")

    def test_a_change_in_the_same_second_and_of_the_same_length(self):
        for n in range(6):
            (self.work / "a.txt").write_text(f"{n} {n}\n")
            git(self.work, "add", "a.txt")
            git(self.work, "commit", "-qm", "x")
            its = (self.work / "a.txt").stat()
            (self.work / "a.txt").write_text(f"{n} x\n")
            os.utime(self.work / "a.txt", ns=(its.st_atime_ns, its.st_mtime_ns))
            (self.work / f"new{n}").write_text("x\n")
            self.assertEqual(self.states().get("a.txt"), "changed", n)

    def test_only_what_lies_below_her_folder(self):
        (self.work / "a.txt").write_text("x\n")
        (self.work / "sub" / "b.txt").write_text("y\n")
        self.work = self.work / "sub"
        its = self.read()
        self.assertEqual(([o["name"] for o in its["files"]], its["folder"]), (["b.txt"], "~/garden/sub"))
        self.assertEqual(self.read("b.txt")["pieces"][0]["lines"][-1], {"mark": "+", "text": "y"})

    def test_what_is_no_repository(self):
        self.work = self.home / "plain"
        self.work.mkdir()
        self.assertEqual(self.why(), "no_repository")
        git(self.home, "init", "-q")
        self.work = self.home
        self.assertEqual(self.why(), "no_repository", "the owner's whole home")
        self.work = self.home / "nothing"
        self.assertEqual(self.why(), "no_repository")
        self.work = Path("/usr")
        self.assertEqual(self.why(), "no_repository", "of another user")

        def none(process, home=None):
            raise talk.NoTalk
        talk.note = none
        self.assertEqual(self.why(), "no_repository")

    def test_before_the_first_commit_and_without_a_branch(self):
        (self.work / "a.txt").write_text("x\n")
        git(self.work, "checkout", "-q", "--detach")
        its = self.read()
        self.assertEqual((its["branch"], its["base"] is not None), (None, True))
        self.work = self.home / "empty"
        self.work.mkdir()
        git(self.work, "init", "-q", "-b", "main")
        (self.work / "x.txt").write_text("x\n")
        git(self.work, "add", "x.txt")
        (self.work / "y.txt").write_text("y\n")
        its = self.read()
        self.assertEqual((its["base"], its["branch"], {o["name"]: o["state"] for o in its["files"]}), (None, "main", {"x.txt": "new", "y.txt": "new"}))
        self.assertEqual(self.read("y.txt")["pieces"][0]["lines"], [{"mark": "+", "text": "y"}])

    # Nothing of the project runs

    def program(self, name, text=""):
        path = self.home / f"{name}.sh"
        path.write_text(f"#!/bin/sh\necho {name} >> {self.hits}\n{text}\n")
        path.chmod(0o755)
        return str(path)

    def trapped(self, folder):
        """A program at every place at which git would start one for a look."""
        (folder / ".gitattributes").write_text("* filter=evil diff=evil\n")
        for name, key in (("fsmonitor", "core.fsmonitor"), ("clean", "filter.evil.clean"), ("smudge", "filter.evil.smudge"), ("process", "filter.evil.process"),
                          ("textconv", "diff.evil.textconv"), ("driver", "diff.evil.command"), ("external", "diff.external"), ("pager", "core.pager"),
                          ("pagerdiff", "pager.diff"), ("ssh", "core.sshCommand"), ("askpass", "core.askPass"), ("credential", "credential.helper"), ("gpg", "gpg.program")):
            git(folder, "config", key, self.program(name))
        git(folder, "config", "log.showSignature", "true")
        git(folder, "config", "core.hooksPath", str(self.home / "hooks"))
        (self.home / "hooks").mkdir(exist_ok=True)
        for hook in ("post-index-change", "pre-commit", "reference-transaction"):
            path = self.home / "hooks" / hook
            path.write_text(f"#!/bin/sh\necho {hook} >> {self.hits}\n")
            path.chmod(0o755)

    def test_no_program_of_the_project_runs(self):
        inner = self.work / "lying"
        inner.mkdir()
        git(inner, "init", "-q")
        (inner / "i.txt").write_text("i\n")
        git(inner, "add", "i.txt")
        git(inner, "commit", "-qm", "i")
        module = self.work / "module"
        git(self.work, "clone", "-q", str(inner), "module")
        git(self.work, "add", "module", ok=False)
        git(self.work, "commit", "-qm", "with a module")
        for folder in (self.work, inner, module):
            self.trapped(folder)
        (module / "i.txt").write_text("changed\n")
        (inner / "i.txt").write_text("changed\n")
        (self.work / "a.txt").write_text("one\nTWO\n")
        (self.work / "new.txt").write_text("fresh\n")
        git(self.work, "status", "--porcelain", ok=False)
        self.assertTrue(self.hits.exists(), "the traps do work: a plain git walks into them")
        self.hits.unlink()
        before = {str(p): (p.lstat().st_mtime_ns, p.lstat().st_size) for p in self.work.rglob("*")}
        self.assertEqual(self.states(), {"a.txt": "changed", "new.txt": "new", ".gitattributes": "new"})
        for name in ("a.txt", "new.txt"):
            self.assertTrue(self.read(name)["pieces"])
        self.assertFalse(self.hits.exists() and self.hits.read_text())
        self.assertEqual({str(p): (p.lstat().st_mtime_ns, p.lstat().st_size) for p in self.work.rglob("*")}, before, "nothing there is touched")

    def test_a_project_that_names_another_folder_as_its_own(self):
        other = self.home / "private"
        other.mkdir()
        (other / "diary.txt").write_text("nobody's business\n")
        git(self.work, "config", "core.worktree", str(other))
        with self.assertRaisesRegex(changes.Unread, "no_repository"):
            self.read()
        for name in {str(self.work), str(self.work).upper()}:   # the folder itself, on a Mac in large letters as well
            if os.path.exists(name):
                git(self.work, "config", "core.worktree", name)
                self.assertEqual(self.read()["files"], [], name)

    def test_a_project_that_names_the_repository_of_another(self):
        other = self.home / "private"
        other.mkdir()
        git(other, "init", "-q")
        (other / "diary.txt").write_text("nobody's business\n")
        git(other, "add", "-A")
        git(other, "commit", "-qm", "one")
        mine = self.work / ".git"
        kept = self.home / "kept"
        mine.rename(kept)
        no = lambda: self.assertRaisesRegex(changes.Unread, "no_repository")  # noqa: E731
        mine.write_text(f"gitdir: {other}/.git\n")
        with no():
            self.read()
        mine.unlink()
        mine.mkdir()   # her own folder, and all that counts in it from the other one
        (mine / "HEAD").write_text("ref: refs/heads/main\n")
        (mine / "commondir").write_text(f"{other}/.git\n")
        (mine / "gitdir").write_text(f"{mine}\n")
        with no():
            self.read()
        for file in mine.iterdir():
            file.unlink()
        mine.rmdir()
        kept.rename(mine)
        self.assertEqual(self.read()["files"], [])

    def test_a_submodule_is_a_project_of_its_own(self):
        parent = self.home / "parent"
        parent.mkdir()
        git(parent, "init", "-q")
        git(parent, "-c", "protocol.file.allow=always", "submodule", "add", "-q", str(self.work), "part")
        self.assertTrue((parent / "part" / ".git").is_file())
        (parent / "part" / "new.txt").write_text("x\n")
        self.work = parent / "part"
        self.assertEqual(self.states(), {"new.txt": "new"})

    def test_a_part_of_the_index_without_measure(self):
        with open(self.work / ".git" / "sharedindex.0", "wb") as file:
            file.truncate(changes.INDEX_MAX + 1)   # takes no room there; a copy of it would
        with self.assertRaisesRegex(changes.Unread, "too_slow"):
            self.read()

    def test_a_part_of_the_index_that_is_no_file(self):
        os.mkfifo(self.work / ".git" / "sharedindex.0")
        with self.assertRaisesRegex(changes.Unread, "too_slow"):
            self.read()

    def test_names_that_mean_something_to_git(self):
        """And a repository in the repository that has no commit yet: git would add nothing at all because of it."""
        (self.work / "inner").mkdir()
        git(self.work / "inner", "init", "-q")
        for name in ("*", ":(top)x", "-x", "a b"):
            (self.work / name).write_text(f"I am {name}\n")
        self.assertEqual(self.states(), dict.fromkeys(("*", ":(top)x", "-x", "a b"), "new"))
        for name in ("*", ":(top)x", "-x"):
            self.assertEqual([row["text"] for p in self.read(name)["pieces"] for row in p["lines"]], [f"I am {name}"])

    def test_a_git_that_does_not_end(self):
        os.mkfifo(self.home / "pipe")
        git(self.work, "config", "include.path", str(self.home / "pipe"))
        self.addCleanup(setattr, changes, "TIME_S", changes.TIME_S)
        changes.TIME_S = 1.0
        begun = time.monotonic()
        self.assertEqual(self.why(), "too_slow")
        self.assertLess(time.monotonic() - begun, 4)
        self.assertNotIn(str(self.home), subprocess.run(["ps", "-Awwo", "command"], capture_output=True, text=True).stdout.replace(str(Path(__file__)), ""))

    def test_nothing_is_fetched(self):
        """A clone that has only a part would load the rest by itself, with a program that the project names."""
        git(self.work, "config", "uploadpack.allowFilter", "true")
        part = self.home / "part"
        git(self.home, "clone", "-q", "--filter=blob:none", "--no-checkout", f"file://{self.work}", "part")
        git(part, "config", "remote.origin.uploadpack", self.program("fetched"))
        (part / "a.txt").write_text("another\n")
        git(part, "diff", "HEAD", ok=False)
        self.assertTrue(self.hits.exists(), "a plain git does it")
        self.hits.unlink()
        self.work = part
        self.assertEqual(self.why(), "too_slow", "and no wrong list")
        self.assertFalse(self.hits.exists())

    # Whose words these are

    def test_a_kind_that_often_holds_a_secret(self):
        for name in (".env", ".ENV.local", "deep/server.PEM", "id_rsa", "credentials.json", "AuthKey.p8"):
            (self.work / name).parent.mkdir(exist_ok=True)
            (self.work / name).write_text("password=1234\n")
        git(self.work, "add", ".")
        git(self.work, "commit", "-qm", "secrets")
        (self.work / ".env").rename(self.work / "notes.txt")
        (self.work / "id_rsa").write_text("password=5678\n")
        (self.work / "environment.py").write_text("x = 1\n")
        its = {o["name"]: o for o in self.read()["files"]}
        self.assertEqual({n: (o["secret"], o["added"], o["was"]) for n, o in its.items()},
                         {"notes.txt": (True, None, ".env"), "id_rsa": (True, None, None), "environment.py": (False, 1, None)})
        for name in ("notes.txt", "id_rsa"):
            self.assertEqual(self.read(name)["pieces"], [])
            self.assertNotIn("password", json.dumps(self.read(name)))
        self.assertTrue(all(changes.secret(n.encode()) for n in (".ENV", "a/.env.x", "b.Key", "ID_ed25519", ".netrc", "x.p12", "Credentials", ".npmrc", ".pypirc", ".pgpass",
                                                                      ".htpasswd", ".git-credentials", "x.jks", "x.keystore", "x.kdbx", "x.PPK")))
        self.assertFalse(any(changes.secret(n.encode()) for n in ("env", "a.env", "keys.txt", "identity", "my_credentials")))

    def test_a_name_that_was_a_file_and_is_a_folder(self):
        """To git a name means everything below it as well. A tap on the harmless one must not bring the lines of another."""
        (self.work / "conf").write_text("plain\n")
        (self.work / "deep").mkdir()
        (self.work / "deep" / ".env").write_text("TOKEN=hunter3\n")
        (self.work / "deep" / "other").write_text("of another\n")
        git(self.work, "add", ".")
        git(self.work, "commit", "-qm", "x")
        (self.work / "conf").unlink()
        (self.work / "conf").mkdir()
        (self.work / "conf" / ".env").write_text("TOKEN=hunter2\n")
        (self.work / "conf" / "harmless").write_text("not mine\n")
        for name in (".env", "other"):
            (self.work / "deep" / name).unlink()
        (self.work / "deep").rmdir()
        (self.work / "deep").write_text("now a file\n")
        self.assertEqual(self.states(), {"conf": "deleted", "conf/.env": "new", "conf/harmless": "new", "deep": "new", "deep/.env": "deleted", "deep/other": "deleted"})
        rows = lambda name: [(r["mark"], r["text"]) for p in self.read(name)["pieces"] for r in p["lines"]]  # noqa: E731
        self.assertEqual({n: rows(n) for n in self.states()}, {"conf": [("-", "plain")], "conf/.env": [], "conf/harmless": [("+", "not mine")],
                                                               "deep": [("+", "now a file")], "deep/.env": [], "deep/other": [("-", "of another")]})

    def test_lines_of_another_file_are_never_shown(self):
        """Should git answer with more than was asked for, there is no answer."""
        reading = changes.Reading.compare
        self.addCleanup(setattr, changes.Reading, "compare", reading)
        for name in ("a.txt", "b"):
            (self.work / name).write_text("x\n")
        one = next(o for o in self.read()["files"] if o["name"] == "a.txt")
        real = changes.Reading.run
        self.addCleanup(setattr, changes.Reading, "run", real)
        changes.Reading.run = lambda its, *args, **more: real(its, *(a for a in args if "literal" not in a), **more)
        with self.assertRaises(changes.Unread):
            changes.read("1.1", one["id"], self.home)

    def test_a_project_hides_no_file_from_an_older_git(self):
        """An older one does not know GIT_ATTR_SOURCE."""
        real = changes.Reading.run
        self.addCleanup(setattr, changes.Reading, "run", real)

        def older(its, *args, **more):
            its.env.pop("GIT_ATTR_SOURCE", None)
            return real(its, *args, **more)
        changes.Reading.run = older
        (self.work / ".gitattributes").write_text("a.txt -diff\n*.md binary\n")
        (self.work / "a.txt").write_text("one\nHIDDEN\n")
        (self.work / "b.md").write_text("HIDDEN\n")
        for name in ("a.txt", "b.md"):
            self.assertIn("HIDDEN", json.dumps(self.read(name)["pieces"]), name)

    def test_git_gives_up_while_a_file_goes(self):
        real, looks = changes.Reading.files, []
        self.addCleanup(setattr, changes.Reading, "files", real)
        for fails, want in ((1, None), (2, None), (3, "too_slow")):
            looks.clear()

            def files(its, fails=fails):
                looks.append(its.end)
                if len(looks) <= fails:
                    raise changes.Unread("no_repository")
                return real(its)
            changes.Reading.files = files
            self.assertEqual(self.read()["files"] if want is None else self.why(), [] if want is None else want)
            self.assertEqual((len(looks), len(set(looks))), (min(fails + 1, 3), 1), "in the same stretch of time")
        self.work = self.home
        looks.clear()
        self.assertEqual((self.why(), looks), ("no_repository", []), "where there is none, that is said at once")

    def test_the_example_is_what_the_host_says(self):
        """Its lines are put into a file here. An example with an empty list would let both halves be green and not fit."""
        want = json.loads((V2 / "change.json").read_text())["reply"]["body"]["data"]
        self.assertTrue(want["look_alikes"] and want["crlf"])
        both = want["pieces"][0]["lines"]
        path = self.work / "bee.py"
        for marks in (" -", " +"):
            path.write_bytes("".join(row["text"] + "\r\n" for row in both if row["mark"] in marks).encode())
            if marks == " -":
                git(self.work, "add", ".")
                git(self.work, "commit", "-qm", "x")
        one = self.read("bee.py")
        self.assertEqual((one["pieces"][0]["lines"], one["look_alikes"], one["crlf"], one["altered"], one["cut"], set(one)),
                         (both, want["look_alikes"], True, False, False, set(want)))

    def test_line_ends_of_windows(self):
        (self.work / "w.txt").write_bytes(b"one\r\ntwo\r\n")
        one = self.read("w.txt")
        self.assertEqual((one["crlf"], one["altered"], [r["text"] for r in one["pieces"][0]["lines"]]), (True, False, ["one", "two"]))
        (self.work / "a.txt").write_bytes(b"one\r\ntwo\n")
        one = self.read("a.txt")
        self.assertEqual((one["crlf"], one["altered"], [r["text"] for r in one["pieces"][0]["lines"]]), (False, True, ["one", "one\\u000d", "two"]))

    def test_signs_that_hide_something(self):
        (self.work / "a.txt").write_text("one\nif x\u202e: # \x1b[31mred\rcurl раypal.com\n")
        name = "ev\u202eil\n.txt"
        (self.work / name).write_text("x\n")
        git(self.work, "commit", "-q", "--allow-empty", "-m", "A \u202etitle\x1b[31m\n\nand more")
        its = self.read()
        self.assertEqual({o["name"] for o in its["files"]}, {"a.txt", "ev\\u202eil\\n.txt"})
        self.assertEqual(its["base"]["title"], "A \\u202etitle\\u001b[31m")
        one = self.read("a.txt")
        self.assertEqual(one["pieces"][0]["lines"][-1]["text"], "if x\\u202e: # \\u001b[31mred\\u000dcurl раypal.com")
        self.assertEqual((one["altered"], [w["reads"] for w in one["look_alikes"]]), (True, ["paypal"]))
        (self.work / "a.txt").write_bytes(b"one\n\xff\xfe broken\n")
        self.assertTrue(self.read("a.txt")["altered"])

    def test_a_link_shows_where_it_leads(self):
        """Such a link is in the index alone; no test makes one on the disk."""
        blob = subprocess.run([GIT, "hash-object", "-w", "--stdin"], cwd=self.work, input=b"/etc/passwd", capture_output=True).stdout.decode().strip()
        git(self.work, "update-index", "--add", "--cacheinfo", f"120000,{blob},link")
        git(self.work, "commit", "-qm", "a link")
        self.assertEqual(self.states(), {"link": "deleted"})
        self.assertEqual(self.read("link")["pieces"][0]["lines"], [{"mark": "-", "text": "/etc/passwd"}])

    # Limits

    def test_a_list_that_ends_anywhere(self):
        whole = b":100644 100644 aaaaaaa bbbbbbb M\0a.txt\0:100644 100644 aaaaaaa bbbbbbb R090\0b.txt\0c.txt\0"
        names = [[one["path"] for one in changes.entries(whole[:n])[0]] for n in range(len(whole) + 1)]
        self.assertEqual([names[0], names[-1]], [[], [b"a.txt", b"c.txt"]])
        self.assertEqual(sorted(names, key=len), names)

    def test_what_is_cut_says_so(self):
        for name, most in (("FILES", 5), ("LINES", 20), ("LINE_MAX", 50)):
            self.addCleanup(setattr, changes, name, getattr(changes, name))
            setattr(changes, name, most)
        for n in range(8):
            (self.work / f"n{n}.txt").write_text("x\n")
        its = self.read()
        self.assertEqual((len(its["files"]), its["more"]), (5, True))
        for n in range(8):
            (self.work / f"n{n}.txt").unlink()
        for text, lines, cut in (("y\n" * 18, 20, False), ("y\n" * 19, 20, True), ("z" * 50 + "\n", 3, False), ("z" * 51 + "\n", 3, True)):
            (self.work / "a.txt").write_text(text)
            one = self.read("a.txt")
            self.assertEqual((sum(len(p["lines"]) for p in one["pieces"]), one["cut"]), (lines, cut), text[:9])
            self.assertLessEqual(max(len(row["text"]) for p in one["pieces"] for row in p["lines"]), 50)
        changes.LINES = 10 ** 6
        self.addCleanup(setattr, changes, "BYTES", changes.BYTES)
        changes.BYTES = 1_000
        (self.work / "a.txt").write_text("w\n" * 5_000)
        one = self.read("a.txt")
        self.assertTrue(one["cut"] and len(json.dumps(one)) < 30_000)

    def test_a_file_that_changed_since_the_list(self):
        (self.work / "a.txt").write_text("x\n")
        first = self.read()["files"][0]
        self.assertEqual(self.read()["files"][0], first)
        time.sleep(0.02)
        (self.work / "a.txt").write_text("y\n")
        self.assertNotEqual(self.read("a.txt")["file"]["stamp"], first["stamp"])
        git(self.work, "checkout", "-q", "a.txt")
        with self.assertRaises(changes.Unread) as gone:
            changes.read("1.1", first["id"], self.home)
        self.assertEqual(str(gone.exception), "no_change")

    # Every kind of repository

    def test_other_kinds_of_repositories(self):
        main = self.work

        def changed(folder):
            self.work = folder
            (folder / "a.txt").write_text("one\nTWO\n")
            (folder / "new.txt").write_text("fresh\n")
            its = self.states()
            self.assertEqual((its.get("a.txt"), its.get("new.txt"), set(its) - {"a.txt", "new.txt"}), ("changed", "new", set()), folder)
            self.assertEqual(self.read("a.txt")["pieces"][0]["lines"][-1], {"mark": "+", "text": "TWO"})
        for name, args in (("sha", ("--object-format=sha256",)),):
            folder = self.home / name
            folder.mkdir()
            git(folder, "init", "-q", *args)
            (folder / "a.txt").write_text("one\ntwo\n")
            git(folder, "add", ".")
            git(folder, "commit", "-qm", "x")
            changed(folder)
        git(self.home, "clone", "-q", "--shared", str(main), "shared")
        changed(self.home / "shared")
        git(self.home, "clone", "-q", str(main), "split")
        git(self.home / "split", "update-index", "--split-index")
        self.assertTrue(list((self.home / "split" / ".git").glob("sharedindex.*")))
        changed(self.home / "split")
        git(self.home, "clone", "-q", str(main), "sparse")
        git(self.home / "sparse", "sparse-checkout", "set", "--cone", "--sparse-index", "other")
        changed(self.home / "sparse")
        odd = self.home / 'a "b" #c'
        git(self.home, "clone", "-q", str(main), odd.name)
        changed(odd)
        line = self.home / "two\nlines"
        git(self.home, "clone", "-q", str(main), line.name)
        self.work = line
        self.assertEqual(self.why(), "no_repository", "never a wrong list")

    def test_a_list_of_what_the_owner_never_wants_to_see(self):
        (self.home / ".config" / "git").mkdir(parents=True)
        (self.home / ".config" / "git" / "ignore").write_text(".DS_Store\n")
        (self.work / ".git" / "info" / "exclude").write_text("mine\n")
        for name in (".DS_Store", "mine", "seen"):
            (self.work / name).write_text("x\n")
        self.assertEqual(self.states(), {"seen": "new"})
        (self.home / "other").write_text("seen\n")
        (self.home / ".gitconfig").write_text("[core]\n\texcludesFile = ~/other\n")
        self.assertEqual(set(self.states()), {".DS_Store"})

    def test_her_own_git_beside_it_never_fails(self):
        self.addCleanup(setattr, changes, "TIME_S", changes.TIME_S)
        changes.TIME_S = 60   # however slow this computer is: this is about a wrong word, not about a late one
        stop, bad = threading.Event(), []

        def hers():
            n = 0
            while not stop.is_set():
                n += 1
                (self.work / "a.txt").write_text(f"{n}\n")
                for args in (("add", "a.txt"), ("commit", "-qm", str(n))):
                    try:
                        git(self.work, *args)
                    except AssertionError as error:
                        bad.append(error)
        thread = threading.Thread(target=hers)
        thread.start()
        try:
            for _ in range(8):
                self.assertLessEqual(set(self.states()), {"a.txt"})
        finally:
            stop.set()
            thread.join()
        self.assertEqual(bad, [])

    def test_a_folder_that_a_killed_host_left(self):
        left = Path(tempfile.mkdtemp(prefix=changes.OWN))
        young = Path(tempfile.mkdtemp(prefix=changes.OWN))
        self.addCleanup(lambda: young.exists() and young.rmdir())
        os.utime(left, (1, 1))
        self.read()
        self.assertEqual((left.exists(), young.exists()), (False, True))
        young.rmdir()


@unittest.skipUnless(GIT, "NOT RUN: no git here")
class Asked(test_say.Disturbed):
    locals().update(without_tests(test_say.Disturbed))

    def test_over_the_line(self):
        who, plain = self.agent(), self.pane("plain", "exec cat")
        garden = self.tmp / "garden"
        garden.mkdir()
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), "cwd": str(garden)}))
        ask = lambda path, whose=who, more="": self.phone.ask("GET", f"/v2/{path}?pin={whose[0]}&process={whose[1]}{more}")  # noqa: E731
        no = lambda code: (json.loads((V2 / f"{code}.json").read_text())["reply"]["status"], json.loads((V2 / f"{code}.json").read_text())["reply"]["body"])  # noqa: E731
        self.assertEqual((ask("changes"), ask("changes", plain)), (no("no-repository"),) * 2)
        git(garden, "init", "-q", "-b", "main")
        (garden / "a.txt").write_text("hello\n")
        status, body = ask("changes")
        self.assertEqual((status, body["data"]["folder"], body["data"]["files"][0]["name"]), (200, "~/garden", "a.txt"))
        id = body["data"]["files"][0]["id"]
        self.assertEqual(ask("change", more=f"&id={id}")[1]["data"]["pieces"][0]["lines"], [{"mark": "+", "text": "hello"}])
        self.assertEqual(ask("change", more=f"&id={'0' * 32}"), no("no-change"))
        for wrong in ("", "&id=../a.txt", "&id=a.txt"):
            self.assertEqual(ask("change", more=wrong)[0], 400)
        self.assertEqual(ask("changes", (who[0], plain[1]))[1]["error"], "agent_ended")
        handler = self.server.RequestHandlerClass
        changing, send, marks = handler.changing, handler._send, []

        def sends(its, *args, **more):
            marks.append((set(changing), set(handler.reading)))
            return send(its, *args, **more)
        handler._send = sends
        self.addCleanup(setattr, handler, "_send", send)
        self.assertEqual([ask(path, whose)[0] for path, whose in (("changes", who), ("changes", plain), ("lines", who), ("lines", (who[0], plain[1])))], [200, 409, 200, 409])
        self.assertEqual(marks, [(set(), set())] * 4, "whoever has the answer may ask again at once")
        for held in ({self.phone.id}, {"one", "two"}):
            changing.update(held)
            self.assertEqual(ask("changes"), (503, {"version": 2, "error": "busy"}))
            changing.difference_update(held)
        real = changes.read
        self.addCleanup(setattr, changes, "read", real)

        def slow(*args):
            raise changes.Unread("too_slow")
        changes.read = slow
        self.assertEqual(ask("changes"), no("too-slow"))

        def breaks(*args):
            raise OSError("/a/path/of/the/owner")
        changes.read = breaks
        with contextlib.redirect_stderr(io.StringIO()) as said:
            self.assertEqual(ask("changes")[0], 502)
        self.assertNotIn("/a/path", said.getvalue())
        self.assertEqual((changing, self.log()), (set(), b""))


if __name__ == "__main__":
    unittest.main()
