"""A list of tasks and a list of messages that the owner names: real files, a real host, a phone with a real key."""

import contextlib
import grp
import io
import json
import os
import pwd
import sys
import tempfile
import threading
import time
import unicodedata
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import board, cli, tls  # noqa: E402
from kovan_app.http import make_server, serve_in_thread  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402
from kovan_app.store import Store  # noqa: E402

V2 = Path(__file__).parent / "contract" / "v2"
PHONE = "11111111-2222-4333-8444-555555555555"
AT = 1_797_800_000_000


def task(id, **more):
    return {"id": id, "title": f"Task {id}", "state": "working", "owner": "ada", "checker": None, "changed_ms": AT, **more}


def message(id, **more):
    return {"id": id, "from": "ada", "to": "ben", "text": f"Text {id}", "sent_ms": AT, "answers": None, "checked": True, "reaches": True, **more}


def lines(rows):
    return "".join(json.dumps(row) + "\n" for row in rows)


class Files(unittest.TestCase):
    """The reader alone, on real files."""

    def setUp(self):
        holder = tempfile.TemporaryDirectory(prefix="kvb-")
        self.addCleanup(holder.cleanup)
        self.tmp = Path(holder.name)
        self.state = self.tmp / "state"
        self.state.mkdir(mode=0o700)
        self.tasks, self.messages, self.its = self.tmp / "tasks", self.tmp / "messages", self.state / "boards.json"
        self.board = board.Board(self.state)
        self.set()
        self.write_tasks([task("1")])
        self.messages.write_text(lines([message("a")]))

    def set(self, **more):
        self.put(self.its, json.dumps({"name": "Garden", "tasks": str(self.tasks), "messages": str(self.messages), "phones": [PHONE], **more}))

    def put(self, path, text):
        """As a writer has to do it: a finished file, renamed over the old one."""
        part = path.with_name(path.name + ".part")
        part.write_text(text)
        part.chmod(0o600)
        os.replace(part, path)

    def write_tasks(self, rows, count=None):
        self.put(self.tasks, lines([{"count": len(rows) if count is None else count, "written_ms": AT}, *rows]))

    def add(self, *rows):
        with self.messages.open("a") as file:
            file.write(lines(rows))

    def told(self):
        return self.board.tasks(PHONE)

    def feed(self, **more):
        return self.board.messages(PHONE, **more)

    def ids(self, **more):
        return [row["id"] for row in self.feed(**more)["messages"]]

    def answer(self, ask):
        """Which refusal it is, or None."""
        try:
            ask()
        except (board.NotHere, board.NoBoard, board.Busy) as refusal:
            return type(refusal)
        return None

    def hidden_from_all(self):
        for ask in (self.told, self.feed):
            self.assertRaises(board.NotHere, ask)


class Setting(Files):
    def test_only_the_phones_that_are_named(self):
        self.assertEqual((self.told()["name"], self.feed()["name"]), ("Garden", "Garden"))
        for other in ("", PHONE.lower() + "0", "another"):
            self.assertRaises(board.NotHere, self.board.tasks, other)
            self.assertRaises(board.NotHere, self.board.messages, other)
        self.set(phones=[])
        self.hidden_from_all()
        self.set()
        self.told()
        self.put(self.its, json.dumps({"name": "Garden", "tasks": str(self.tasks), "messages": str(self.messages)}))
        self.hidden_from_all()

    def test_a_setting_that_is_not_good_is_none(self):
        """After a good reading, so that the last good one would be seen."""
        good = json.loads(self.its.read_text())
        self.told()
        for text in ("", "{", "[]", "null", json.dumps(good)[:-1], json.dumps(good) + "}", "[" * 100_000,
                     *(json.dumps({**good, **change}) for change in (
                         {"name": ""}, {"name": 7}, {"phones": PHONE}, {"phones": [7]}, {"phones": {PHONE: 1}}, {"never": "ada"}, {"never": [""]},
                         {"never": ["-"]}, {"never": [None]}, {"nevr": ["ada"]}, {"tasks": "tasks"}, {"tasks": 7}, {"tasks": "/\ud800"}, {"messages": ["x"]})),
                     json.dumps(good)[:-1] + ', "never": ["ada"], "never": []}', " " * board.SETTING_MAX + json.dumps(good)):
            with self.subTest(text[:60]):
                self.put(self.its, text)
                self.hidden_from_all()
        self.put(self.its, json.dumps(good))
        self.told()

    def test_a_setting_of_others(self):
        real = self.tmp / "real.json"
        self.its.rename(real)
        self.hidden_from_all()
        self.its.symlink_to(real)
        self.hidden_from_all()
        self.its.unlink()
        real.rename(self.its)
        self.told()
        for mode in (0o602, 0o666):
            self.its.chmod(mode)
            self.hidden_from_all()
        self.its.chmod(0o600)
        with mock.patch.object(os, "getuid", return_value=os.getuid() + 1):   # another owner: nobody here may give a file away
            self.hidden_from_all()
        self.its.unlink()
        self.its.mkdir()
        self.hidden_from_all()
        self.its.rmdir()
        os.mkfifo(self.its, 0o600)
        said = []
        waits = threading.Thread(target=lambda: said.append(self.answer(self.told)), daemon=True)
        waits.start()
        waits.join(5)
        self.assertEqual(said, [board.NotHere], "a pipe that nobody writes into holds nobody up")

    def test_one_list_alone(self):
        self.put(self.its, json.dumps({"name": "Garden", "tasks": str(self.tasks), "phones": [PHONE]}))
        self.assertEqual(len(self.told()["tasks"]), 1)
        self.assertRaises(board.NotHere, self.feed)


class Opened(Files):
    """Links, owners, and what is exchanged between the opening and the look."""

    def test_a_list_that_is_not_the_owners_own(self):
        for path, ask in ((self.tasks, self.told), (self.messages, self.feed)):
            with self.subTest(path.name):
                ask()
                for mode in (0o602, 0o666):
                    path.chmod(mode)
                    self.assertRaises(board.NoBoard, ask)
                path.chmod(0o600)
                real = path.with_name("real")
                path.rename(real)
                self.assertRaises(board.NoBoard, ask)
                path.symlink_to(real)
                self.assertRaises(board.NoBoard, ask)
                path.unlink()
                os.mkfifo(path, 0o600)
                self.assertRaises(board.NoBoard, ask)
                path.unlink()
                path.mkdir()
                self.assertRaises(board.NoBoard, ask)
                path.rmdir()
                real.rename(path)
                ask()

    def group(self, wanted):
        """A group of this computer that this person is in, or a skip that says so."""
        for its in sorted(os.getgroups()):
            try:
                members = {*grp.getgrgid(its).gr_mem, *(one.pw_name for one in pwd.getpwall() if one.pw_gid == its)}
            except KeyError:
                continue
            if (members <= {pwd.getpwuid(os.getuid()).pw_name}) is wanted:
                return its
        self.skipTest(f"NOT RUN: this person is in no group {'of their own' if wanted else 'with a second member'}")

    def written_by(self, group):
        """All three files as a program of this person leaves them with umask 0002."""
        for path in (self.its, self.tasks, self.messages):
            os.chown(path, -1, group)
            path.chmod(0o664)

    def test_a_group_of_ones_own_may_write(self):
        self.written_by(self.group(True))
        self.assertEqual((self.answer(self.told), self.answer(self.feed)), (None, None))

    def test_a_group_with_somebody_else_may_not(self):
        self.written_by(self.group(False))
        self.assertIs(self.answer(self.told), board.NotHere)
        self.its.chmod(0o644)   # to be read by the group is no harm
        self.assertEqual((self.answer(self.told), self.answer(self.feed)), (board.NoBoard, board.NoBoard))
        self.tasks.chmod(0o644)
        self.messages.chmod(0o644)
        self.assertEqual((self.answer(self.told), self.answer(self.feed)), (None, None))

    def test_who_is_in_a_group(self):
        """Both lists of the computer, each with somebody else in it: real rows of it, since no test may add a person."""
        me = pwd.getpwuid(os.getuid())
        others = [its for its in pwd.getpwall() if its.pw_name != me.pw_name]
        first = next(its for its in others if its.pw_gid != me.pw_gid)
        self.assertFalse(board.alone(first.pw_gid), "the first group of another person")
        with_members = [its.gr_gid for its in grp.getgrall() if set(its.gr_mem) - {me.pw_name}]
        for its in with_members:
            self.assertFalse(board.alone(its), "a group that names another person")
        self.assertFalse(board.alone(2 ** 31 - 7), "a group without a name")

    def test_another_owner(self):
        """Only the list: the setting is still this person's."""
        uid, real = os.getuid(), os.fstat
        for path, ask in ((self.tasks, self.told), (self.messages, self.feed)):
            place = path.stat().st_ino

            def looked(fd, place=place):
                its = real(fd)
                return os.stat_result([*its[:4], uid + 1, *its[5:10]]) if its.st_ino == place else its
            with mock.patch.object(os, "fstat", looked):
                self.assertRaises(board.NoBoard, ask)
            ask()

    def test_what_is_exchanged_after_the_opening_is_not_read(self):
        """The file that was looked at is the one that is read: another one under the same name changes nothing."""
        for path, ask, key in ((self.its, self.told, "tasks"), (self.tasks, self.told, "tasks"), (self.messages, self.feed, "messages")):
            with self.subTest(path.name):
                place, real, old = path.stat().st_ino, os.fstat, path.with_name("old")

                def looked(fd, path=path, place=place, real=real, old=old):
                    its = real(fd)
                    if its.st_ino == place and not old.exists():
                        path.rename(old)
                        path.write_text("another file, written by somebody\n")
                        path.chmod(0o666)
                    return its
                with mock.patch.object(os, "fstat", looked):
                    try:
                        found = ask()
                    except (board.NoBoard, board.NotHere):
                        self.fail("it looked at the path again")
                self.assertEqual(len(found[key]), 1)
                self.assertTrue(old.exists(), "control: it was exchanged")
                self.assertRaises((board.NoBoard, board.NotHere), ask)
                os.replace(old, path)

    def test_a_link_that_comes_before_the_opening(self):
        """Nothing asks the path first: a look at the path would still have seen the good file."""
        real, secret = os.open, self.tmp / "secret"
        secret.write_text(lines([{"count": 1, "written_ms": AT}, task("secret")]))
        secret.chmod(0o600)

        def opened(path, *more, **named):
            if os.fspath(path) == str(self.tasks) and not self.tasks.is_symlink():
                self.tasks.unlink()
                self.tasks.symlink_to(secret)
            return real(path, *more, **named)
        with mock.patch.object(os, "open", opened):
            self.assertRaises(board.NoBoard, self.told)
        self.assertTrue(self.tasks.is_symlink(), "control: the link came")

    def test_nothing_stays_open(self):
        before = len(os.listdir("/dev/fd"))
        self.told()
        self.feed()
        self.tasks.chmod(0o666)
        self.assertRaises(board.NoBoard, self.told)
        self.its.chmod(0o666)
        self.hidden_from_all()
        self.assertEqual(len(os.listdir("/dev/fd")), before)


class Tasks(Files):
    def test_the_newest_first_and_the_fields_alone(self):
        self.write_tasks([task("1"), task("2", changed_ms=AT + 2, checker="ben", state="checking", path="/secret", key="secret"), task("3", changed_ms=AT + 1)])
        said = self.told()
        self.assertEqual([row["id"] for row in said["tasks"]], ["2", "3", "1"])
        self.assertEqual((said["written_ms"], said["more"], said["left_out"]), (AT, False, 0))
        self.assertEqual(set(said["tasks"][0]), {"id", "title", "state", "owner", "checker", "changed_ms"})
        self.assertNotIn("secret", json.dumps(said))

    def test_not_too_many_and_not_too_long(self):
        self.write_tasks([task(str(n), changed_ms=AT + n) for n in range(board.TASKS_SHOWN + 1)])
        said = self.told()
        self.assertEqual((len(said["tasks"]), said["more"], said["tasks"][-1]["id"]), (board.TASKS_SHOWN, True, "1"))
        self.write_tasks([task("1", title="ş" * 201), task("2", title="ş" * 200)])
        long, whole = sorted(self.told()["tasks"], key=lambda row: row["id"])
        self.assertEqual((long["title"], long.get("cut")), ("ş" * 200, True))
        self.assertNotIn("cut", whole)
        self.write_tasks([task(str(n), title="x" * 5000) for n in range(250)])
        self.assertGreater(self.tasks.stat().st_size, board.TASKS_MAX, "control")
        self.assertIs(self.answer(self.told), board.NoBoard)

    def test_a_line_that_does_not_fit_is_counted(self):
        odd = [task("1", state="paused"), task("list", state=[]), task("2", title=None), task("3", changed_ms="1"), task("4", changed_ms=True), task("5", owner=7),
               task("6", checker=7), task(""), task("8", changed_ms=-1), task("9", title="\ud800"), task("1\n0"), ["9"], {"id": "9"}]
        self.write_tasks([task("good"), *odd, task("good", title="twice")])
        said = self.told()
        self.assertEqual(([row["title"] for row in said["tasks"]], said["left_out"]), (["Task good"], len(odd) + 1))
        self.tasks.write_bytes(lines([{"count": 3, "written_ms": AT}, task("1")]).encode() + b"\xff\n" + b"{\n")
        self.assertEqual(self.told()["left_out"], 2)

    def test_a_line_that_goes_very_deep(self):
        self.set(never=["acme"])
        for deep in (400, 900, 100_000):
            with self.subTest(deep):
                line = json.dumps(task("deep"))[:-1] + ', "more": ' + "[" * deep + '"acme"' + "]" * deep + "}\n"
                self.put(self.tasks, lines([{"count": 2, "written_ms": AT}, task("good")]) + line)
                said = self.told()
                self.assertEqual(([row["id"] for row in said["tasks"]], said["left_out"]), (["good"], 1))

    def test_half_a_list_is_never_shown_as_a_whole_one(self):
        for name, text in (("fewer", lines([{"count": 2, "written_ms": AT}, task("1")])), ("more", lines([{"count": 0, "written_ms": AT}, task("1")])),
                           ("not ended", lines([{"count": 1, "written_ms": AT}, task("1")])[:-1]), ("another one begun", lines([{"count": 1, "written_ms": AT}, task("1")]) + '{"id"'), ("nothing", ""), ("no count", lines([task("1")])),
                           ("a count that is none", lines([{"count": True, "written_ms": AT}, task("1")])), ("no time", lines([{"count": 1}, task("1")]))):
            with self.subTest(name):
                self.write_tasks([task("1")])
                self.told()
                self.tasks.write_text(text)
                self.assertRaises(board.Busy, self.told)

    def test_a_minute_of_half_a_list(self):
        now = [100.0]
        self.board.still = lambda: now[0]
        self.tasks.write_text("")
        for at, what in ((100, board.Busy), (140, board.Busy), (161, board.NoBoard), (170, board.NoBoard), (5000, board.Busy), (5061, board.Busy), (5062, board.Busy), (5090, board.Busy)):
            with self.subTest(at):   # nobody looked between 170 and 5000, nor for a whole minute after it
                now[0] = float(at)
                self.assertIs(self.answer(self.told), what)
        self.write_tasks([task("1")])
        now[0] = 5100.0
        self.told()
        now[0] = 5125.0
        self.tasks.write_text("")
        self.assertIs(self.answer(self.told), board.Busy, "a new half list, not the one from before")

    def test_a_list_that_is_written_while_it_is_read(self):
        """The same number of lines, half of the old ones and half of the new ones."""
        self.write_tasks([task(str(n)) for n in range(3)])
        os.utime(self.tasks, (AT / 1000, AT / 1000))   # written long ago
        real, first = os.fstat, []

        def looked(fd):
            its = real(fd)
            if its.st_ino == place and not first:
                first.append(1)
                text = self.tasks.read_bytes()
                with self.tasks.open("r+b") as file:
                    file.write(text.replace(b"Task 2", b"Task 9"))
            return its
        place = self.tasks.stat().st_ino
        with mock.patch.object(os, "fstat", looked):
            self.assertRaises(board.Busy, self.told)
        self.assertEqual(first, [1], "control: it was written")

    def test_a_rename_while_it_is_read(self):
        """A writer that renames is never seen in between, however often."""
        over, wrong = threading.Event(), []
        self.write_tasks([task("first", title="1")])

        def write():
            for n in range(400):
                rows = 1 + n % 7
                self.write_tasks([task(f"{n}-{i}", title=str(rows)) for i in range(rows)])
            over.set()
        writer = threading.Thread(target=write)
        writer.start()
        while not over.is_set():
            rows = self.told()["tasks"]
            if {row["title"] for row in rows} != {str(len(rows))}:
                wrong.append(rows)
        writer.join()
        self.assertEqual(wrong, [])


class Messages(Files):
    def test_a_page_and_what_came_since(self):
        self.messages.write_text(lines([message(str(n)) for n in range(70)]))
        newest = self.feed()
        self.assertEqual([row["id"] for row in newest["messages"]], [str(n) for n in range(40, 70)])
        self.assertEqual((newest["earlier"], newest["complete"], newest["left_out"]), (True, True, 0))
        self.assertEqual(self.ids(before="40"), [str(n) for n in range(10, 40)])
        last = self.feed(before="10")
        self.assertEqual(([row["id"] for row in last["messages"]], last["earlier"]), ([str(n) for n in range(10)], False))
        self.assertEqual(self.ids(after=newest["cursor"]), [])
        self.add(message("new"), message("newer"))
        after = self.feed(after=newest["cursor"])
        self.assertEqual(([row["id"] for row in after["messages"]], after["complete"]), (["new", "newer"], True))
        self.assertEqual(self.ids(after=after["cursor"]), [])
        self.assertRaises(ValueError, self.feed, before="nobody")
        self.assertRaises(ValueError, self.feed, after="nothing")

    def test_many_since_then_come_one_page_after_the_other(self):
        cursor, seen = self.feed()["cursor"], []
        self.add(*(message(str(n)) for n in range(450)))
        for size in (200, 200, 50, 0):
            page = self.feed(after=cursor)
            self.assertEqual((len(page["messages"]), page["complete"]), (size, True))
            cursor, seen = page["cursor"], seen + [row["id"] for row in page["messages"]]
        self.assertEqual(seen, [str(n) for n in range(450)])

    def test_a_file_begun_anew(self):
        self.add(message("b"), message("c"))
        cursor = self.feed()["cursor"]
        for text in ("", lines([message("x")]), lines([message(str(n), text="long " * 40) for n in range(5)])):
            with self.subTest(len(text)):
                self.messages.write_text(text)
                said = self.feed(after=cursor)
                self.assertFalse(said["complete"])
                self.assertEqual(said["messages"], self.feed()["messages"])
        self.messages.write_text("")
        cursor = self.feed()["cursor"]
        self.add(message("first"))
        self.assertEqual(self.ids(after=cursor), ["first"])

    def test_a_file_of_the_same_length(self):
        """Begun anew, and by chance a line ends at the same place."""
        cursor = self.feed()["cursor"]
        self.messages.write_text(lines([message("x"), message("y")]))
        said = self.feed(after=cursor)
        self.assertEqual(([row["id"] for row in said["messages"]], said["complete"]), (["x", "y"], False))

    def test_a_line_without_its_end_is_not_there_yet(self):
        row = lines([message("half")])
        cursor = self.feed()["cursor"]
        with self.messages.open("a") as file:
            file.write(row[:20])
        for more in ({}, {"after": cursor}):
            said = self.feed(**more)
            self.assertNotIn("half", [row["id"] for row in said["messages"]])
            self.assertEqual((said["left_out"], said["cursor"]), (0, cursor))
        with self.messages.open("a") as file:
            file.write(row[20:])
        self.assertEqual(self.ids(after=cursor), ["half"])

    def test_only_the_end_of_a_long_file(self):
        self.messages.write_text(lines([message(str(n), text="x" * 3000) for n in range(1500)]))
        self.assertGreater(self.messages.stat().st_size, board.MESSAGES_READ, "control")
        first = self.feed()
        self.assertEqual((first["messages"][-1]["id"], first["left_out"]), ("1499", 0))
        oldest, pages = first, 0
        while oldest["earlier"]:
            oldest, pages = self.feed(before=oldest["messages"][0]["id"]), pages + 1
        self.assertGreater(int(oldest["messages"][0]["id"]), 0)
        self.assertEqual(oldest["left_out"], 0, "the line that is cut by the reading is no fault of the writer")
        self.add(*(message(f"n{n}", text="x" * 3000) for n in range(1500)))
        self.assertFalse(self.feed(after=first["cursor"])["complete"])

    def test_who_says_that_it_is_checked(self):
        self.messages.write_text(lines([message("yes"), *(message(str(n), checked=value) for n, value in enumerate((False, None, "true", 1, []))),
                                        {key: value for key, value in message("missing").items() if key not in ("checked", "reaches", "answers")},
                                        message("nobody", reaches=False, checked=False), message("odd", reaches="no", checked=False)]))
        rows = {row["id"]: row for row in self.feed()["messages"]}
        self.assertEqual([id for id, row in rows.items() if row["checked"] is not False], ["yes"])
        self.assertIs(rows["yes"]["checked"], True)
        self.assertEqual([rows[id]["reaches"] for id in ("yes", "nobody", "missing", "odd")], [True, False, None, None])
        self.assertIsNone(rows["missing"]["answers"])

    def test_the_fields_alone_and_no_control_signs(self):
        self.messages.write_text(lines([message("a", text="one\ntwo\x1b[2J\x07", token="secret", path="/secret"), message("b", text="ş" * 4001),
                                        message("c", text=7), message("d", sent_ms=None)]))
        said = self.feed()
        self.assertEqual(set(said["messages"][0]), {"id", "from", "to", "text", "sent_ms", "answers", "checked", "reaches"})
        self.assertNotIn("secret", json.dumps(said))
        self.assertNotIn("\x1b", said["messages"][0]["text"])
        self.assertEqual((said["messages"][1]["text"], said["messages"][1].get("cut"), said["left_out"]), ("ş" * 4000, True, 2))


class Never(Files):
    """In doubt the row is left out."""

    def out(self, name, text):
        self.set(never=[name])
        self.messages.write_text(lines([message("control", **{"from": "x", "to": "y"}), message("m", text=text)]))
        self.write_tasks([task("control", title="Plain"), task("t", title=text)])
        feed, tasks = self.feed(), self.told()
        self.assertEqual((feed["messages"][0]["id"], tasks["tasks"][0]["id"]), ("control", "control"))
        gone = len(feed["messages"]) == 1
        self.assertEqual((gone, len(tasks["tasks"]) == 1), (gone, gone))
        self.assertEqual((feed["left_out"], tasks["left_out"]), (gone, gone))
        return gone

    def test_each_name_of_a_row(self):
        self.set(never=["acme"])
        self.write_tasks([task("1"), task("2", owner="acme"), task("3", checker="ACME"), task("4 acme")])
        self.assertEqual(([row["id"] for row in self.told()["tasks"]], self.told()["left_out"]), (["1"], 3))
        self.messages.write_text(lines([message("1"), message("2", **{"from": "Acme"}), message("3", to="acme"), message("4", answers="acme-7"), message("acme:5")]))
        self.assertEqual((self.ids(), self.feed()["left_out"]), (["1"], 4))

    def test_a_word_in_a_title_or_a_text(self):
        for text in ("acme", "ask acme.", "(acme)", "for ACME!", "to:Acme,ben", "@acme", "line\nacme\nline", "#acme1", "x" * 5000 + " acme"):
            with self.subTest(text[-20:]):
                self.assertTrue(self.out("acme", text))

    def test_a_word_that_only_has_it_inside_or_at_its_end_stays(self):
        for text in ("placme", "macmes", "the placmenin", "nothing at all"):
            with self.subTest(text):
                self.assertFalse(self.out("acme", text))

    def test_names_that_are_joined_or_have_an_ending(self):
        for text in ("web-acme", "l'acme", "acme-web", "acme_web", "my_acme_2", "acme's", "acme’s list", "acme'nin işi", "ACME’NİN", "acme'ye"):
            with self.subTest(text):
                self.assertTrue(self.out("acme", text))

    def test_an_ending_without_an_apostrophe(self):
        """Turkish hangs its endings on the word, and people leave the apostrophe out all day, just where they speak of somebody."""
        for name, text in (("acme", "acmenin işi"), ("acme", "ACMEnin"), ("acme", "acmeye sor"), ("acme", "acmeler"), ("acme", "my_acmenin"), ("acme", "acmeology"),
                           ("acme-web", "acme-webin"), ("acme-web", "acmewebe"), ("Irmak", "ırmakta"), ("hive 1", "hive 12")):
            with self.subTest(name=name, text=text):
                self.assertTrue(self.out(name, text))

    def test_the_four_letters_i(self):
        names = ("Irmak", "ırmak", "İrmak", "irmak", "I\u0307rmak")
        for name in names:
            for text in (*names, "IRMAK", "İRMAK"):
                with self.subTest(name=name, text=text):
                    self.assertTrue(self.out(name, f"ask {text} now"))

    def test_other_forms_of_the_same_letters(self):
        for name, text in (("acme", "ａｃｍｅ"), ("acme", "𝐚𝐜𝐦𝐞"), ("straße", "STRASSE"), ("strasse", "Straße"), ("öz", "O\u0308Z"), ("acme", "ac\u200bme"),
                           ("acme", "ac\u00adme"), ("acme", "ac\x07me"), ("acme", "ac\u034fme"), ("öz", "o\u200b\u0308z"), ("acme", "аcme"), ("acme", "\U0001d6c2cme"), ("acme", "a\u03f2me"), ("fine", "ﬁne")):
            with self.subTest(name=name, text=text):
                self.assertTrue(self.out(name, text))

    def test_a_name_without_its_marks(self):
        """An address of mail has none, and people in a hurry leave them out."""
        for name, text in (("Ayşe Yılmaz", "AYSE YILMAZ"), ("Ayşe Yılmaz", "ayse.yilmaz@example.org"), ("Ayşe Yılmaz", "ayşe_yılmaz"), ("Ayse Yilmaz", "Ayşe Yılmaz'a sor"),
                           ("Çağrı", "cagri"), ("cagri", "Çağrı'nın"), ("öz", "OZ")):
            with self.subTest(name=name, text=text):
                self.assertTrue(self.out(name, text))
        self.assertFalse(self.out("Ayşe Yılmaz", "ayse"))

    def there(self, name, text):
        hides = board.never([name])
        return any(hides.search(way) for way in board.folded(text))

    def test_a_name_under_a_heap_or_in_a_ring(self):
        """Marks and rings do not hide it. And a million of them do not stop the computer: some Pythons sort them in the square of their number."""
        for text in ("a" + "\u0301" * 40 + "tlas", "a\u20ddtlas", "a\u20e3t\u20e3las", "A\u0301\u20dd\u0334TLAS", "a" + "\u0f73" * 40 + "tlas"):
            self.assertTrue(self.out("atlas", text), ascii(text)[:60])
        self.assertEqual([hex(n) for n in range(0x300, sys.maxunicode + 1) if unicodedata.category(chr(n)) in ("Mn", "Me", "Cf")
                          and not self.there("atlas", f"a{chr(n)}tlas")], [], "each of them by itself")
        for heap in ("\u0345" * 250_000 + "\u0334" * 250_000, "\u0f73" * 250_000, "\U0001d16d" * 250_000 + "\U0001d165" * 250_000):
            begun = time.monotonic()
            self.there("atlas", f"a{heap}tlas")
            self.assertLess(time.monotonic() - begun, 5)

    def test_a_name_of_another_alphabet(self):
        """In capitals, and with its marks apart, as a Mac writes the names of files."""
        for name, text in (("Новиков", "НОВИКОВ"), ("ДМИТРИЙ", "Дмитрий"), ("Ελένη", "ΕΛΕΝΗ"), ("Ελένη", "ΕΛΈΝΗ"), ("Άννα", "Α\u0301ννα"), ("Άννα", "άννα"),
                           ("Йога", "и\u0306ога")):
            with self.subTest(name=name, text=text):
                self.assertTrue(self.out(name, text))
        self.assertFalse(self.out("Новиков", "НОВИК"))
        self.assertEqual([hex(n) for n in range(0x80, sys.maxunicode + 1) if len({*(ways := [unicodedata.normalize(form, chr(n)) for form in ("NFC", "NFD")])}) > 1
                          and not board.folded(ways[0]) & board.folded(ways[1])], [], "every letter, put together and apart")

    def test_a_name_with_signs_of_its_own(self):
        for text in ("acme-web", "acme_web", "ACME web", "acmeweb", "acme–web", "acme-web's"):
            with self.subTest(text):
                self.assertTrue(self.out("acme-web", text))
        for text in ("acme", "web", "acme and web"):
            with self.subTest(text):
                self.assertFalse(self.out("acme-web", text))
        self.assertTrue(self.out("c++.net", "about C++.NET"))

    def test_what_is_left_out_takes_no_place(self):
        self.set(never=["acme"])
        self.messages.write_text(lines([message(str(n), text="acme" if n % 2 else "plain") for n in range(100)]))
        page = self.feed()
        self.assertEqual((len(page["messages"]), page["messages"][0]["id"]), (30, "40"))
        self.assertNotIn("acme", json.dumps(page))
        self.assertRaises(ValueError, self.feed, before="41")


class Served(unittest.TestCase):
    """The host, a paired phone, and a KOVAN that answers nothing: neither list needs one."""

    paired = test_terminal.Live.paired

    def setUp(self):
        holder = tempfile.TemporaryDirectory(prefix="kvb-", dir="/tmp", ignore_cleanup_errors=True)
        self.addCleanup(holder.cleanup)
        self.tmp = Path(holder.name)
        patched = mock.patch.dict(os.environ, HOME=str(self.tmp), XDG_STATE_HOME=str(self.tmp / "xdg"))
        patched.start()
        self.addCleanup(patched.stop)
        (self.tmp / "state").mkdir(mode=0o700)
        self.store = Store(self.tmp / "state")
        cert, key = tls.ensure_certificate(self.tmp / "state")
        self.server = make_server("127.0.0.1", 0, self.store, Kovan("/usr/bin/false"), tls.server_context(cert, key), "test", tls.fingerprint(cert))
        serve_in_thread(self.server)
        self.addCleanup(self.server.server_close)
        self.addCleanup(self.server.shutdown)
        self.phone, self.other = self.paired(), self.paired()
        self.its, self.tasks, self.messages = self.tmp / "state" / "boards.json", self.tmp / "tasks", self.tmp / "messages"
        self.tasks.write_text(lines([{"count": 1, "written_ms": AT}, task("1")]))
        self.messages.write_text(lines([message("a")]))
        self.set([self.phone.id])

    def set(self, phones, **more):
        self.its.write_text(json.dumps({"name": "Garden", "tasks": str(self.tasks), "messages": str(self.messages), "phones": phones, **more}))
        for path in (self.its, self.tasks, self.messages):
            path.chmod(0o600)

    def refused(self, status, word, *paths, phone=None):
        for path in paths or ("/v2/board", "/v2/feed"):
            self.assertEqual((phone or self.phone).ask("GET", path), (status, {"version": 2, "error": word}), path)

    def test_as_in_the_contract(self):
        for path, name, rows in (("/v2/board", "board", "tasks"), ("/v2/feed", "feed", "messages")):
            status, body = self.phone.ask("GET", path)
            want = json.loads((V2 / f"{name}.json").read_text())["reply"]["body"]
            self.assertEqual((status, set(body), set(body["data"])), (200, set(want), set(want["data"])), body)
            self.assertEqual(set(body["data"][rows][0]), set(want["data"][rows][0]))
        cursor = body["data"]["cursor"]
        self.assertEqual(self.phone.ask("GET", f"/v2/feed?after={cursor}")[1]["data"]["messages"], [])
        self.assertEqual(self.phone.ask("GET", "/v2/feed?before=a")[1]["data"]["messages"], [])

    def test_a_phone_that_is_not_named_hears_what_an_old_host_says(self):
        never = self.phone.ask("GET", "/v2/there-is-no-such-call")
        self.assertEqual(never[0], 404)
        for path in ("/v2/board", "/v2/feed", "/v2/feed?after=rubbish", "/v2/board?x=1"):
            self.assertEqual(self.other.ask("GET", path), never, path)
        self.set([self.phone.id, self.other.id])
        self.assertEqual(self.other.ask("GET", "/v2/board")[0], 200)
        self.set([self.other.id])
        self.refused(404, "not_found")
        self.its.unlink()
        self.refused(404, "not_found", phone=self.other)

    def test_a_phone_that_is_revoked(self):
        self.assertEqual(self.phone.ask("GET", "/v2/feed")[0], 200)
        self.store.revoke(self.phone.id)
        self.refused(401, "unauthorized")

    def test_each_refusal(self):
        self.refused(400, "bad_request", "/v2/board?x=1", "/v2/feed?x=1", "/v2/feed?after=rubbish", "/v2/feed?before=nobody", "/v2/feed?after=0-0&before=a")
        self.tasks.write_text("")
        self.refused(503, "busy", "/v2/board")
        self.assertEqual(self.phone.ask("GET", "/v2/feed")[0], 200, "the other list goes on")
        self.tasks.unlink()
        self.messages.chmod(0o666)
        self.refused(409, "no_board")
        self.its.write_text("{")
        self.refused(404, "not_found")
        self.assertEqual(self.phone.ask("GET", "/v2/alerts")[0], 200, "everything else goes on")

    def test_reading_alone(self):
        for path in ("/v2/board", "/v2/feed"):
            self.assertIn(self.phone.ask("POST", path, {"id": "x"})[0], (404, 405), path)

    def test_the_owner_is_told_what_is_wrong(self):
        def said(*words):
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                done = cli.main(["--state-dir", str(self.tmp / "state"), *words])
            return done, out.getvalue()
        devices = said("devices")[1]
        self.assertIn(self.phone.id, devices)
        self.assertEqual(said("board")[0], 0)
        self.assertIn(f"{self.phone.id}  My iPhone", said("board")[1])
        self.assertNotIn(self.other.id, said("board")[1])
        self.set([self.phone.id, "nobody"])
        self.assertIn("nobody", said("board")[1])
        self.assertEqual(said("board")[0], 1)
        self.set([self.phone.id])
        self.tasks.chmod(0o666)
        self.assertEqual(said("board")[0], 1)
        self.assertIn(str(self.tasks), said("board")[1])
        self.its.chmod(0o666)
        self.assertEqual(said("board")[0], 1)
        self.assertIn("boards.json", said("board")[1])
        self.its.unlink()
        self.assertEqual(said("board")[0], 1)


if __name__ == "__main__":
    unittest.main()
