"""The book of what happened: a real KOVAN, real processes, their notes, and at the end a real Claude Code."""

import json
import os
import shutil
import sqlite3
import stat
import subprocess
import sys
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_say  # noqa: E402
import test_terminal  # noqa: E402
from kovan_app import ask, happened  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402

V2 = Path(__file__).parent / "contract" / "v2"
KOVAN = test_terminal.KOVAN


class Looking(test_terminal.Live):
    """The tests look by hand; the host's own first look is over when they begin."""

    def setUp(self):
        self.addCleanup(setattr, happened, "LOOK_S", happened.LOOK_S)
        happened.LOOK_S = 3600
        super().setUp()
        self.book, self.agents, self.at = self.server.happened, {}, int(time.time() * 1000) - 60_000
        end = time.monotonic() + 10
        while self.book.looked is None and time.monotonic() < end:
            time.sleep(0.02)

    def note(self, process, status, at, **more):
        folder = self.tmp / ".claude" / "sessions"
        folder.mkdir(parents=True, exist_ok=True)
        said = {**test_terminal.note(process, str(uuid.uuid4()), status), "startedAt": self.at, "statusUpdatedAt": at,
                "cwd": "/secret/garden", "name": "a secret title", **more}
        (folder / f"{process.split('.')[0]}.json").write_text(json.dumps(said))

    def worker(self, name="work", status="idle", at=None):
        """An agent: a program in a pane of this KOVAN, with a note of its own."""
        who = self.agents[name] = self.pane(name, "exec cat")
        self.note(who[1], status, at or self.at)
        return who

    def turns(self, name, *steps):
        """Each status with its time, and when somebody wrote to her last; the host looks once after each."""
        for status, at, *prompted in steps:
            self.note(self.agents[name][1], status, at, **({"promptedAt": prompted[0]} if prompted else {}))
            self.book.look()

    def asked(self, after=None, phone=None):
        status, body = (phone or self.phone).ask("GET", "/v2/happened" + (f"?after={after}" if after is not None else ""))
        self.assertEqual((status, body["version"]), (200, 2), body)
        return body["data"]

    def told(self, after=None):
        return {row["session"]: {k: v for k, v in row.items() if v and k not in ("pin", "process", "pane", "name", "session")}
                for row in self.asked(after)["agents"]}


class Names(unittest.TestCase):
    def test_who_has_ended_keeps_the_name_that_a_phone_showed(self):
        for name, window, hers in (("2.1.358 %5", "0 garden", "garden"), ("%5", "3 my garden", "my garden"), ("ada", "0 garden", "ada"),
                                   ("claude %5", "0 ", "claude %5"), ("claude %5", None, "claude %5"), ("claude %55", "0 garden", "claude %55"),
                                   ("claude %5", "0 g" + "\u033f" * 3, "g" + "\\u033f" * 3)):
            self.assertEqual(happened.her_name({"pane": "%5", "name": name, **({"window": window} if window is not None else {})}), hers)


class ByHerVersion(Looking):
    """Whoever types "claude" in a window of KOVAN gets a window with the name of a file, and that of Claude Code is her version."""

    def named(self, title):
        program = self.tmp / "9.8.76"
        shutil.copyfile("/bin/bash", program)
        program.chmod(0o700)
        if sys.platform == "darwin":   # it ends a copy with the signature of Apple at its start
            subprocess.run(["codesign", "-s", "-", "-f", program], capture_output=True, check=True)
        who = self.pane("work", f"exec {program} -c 'while sleep 0.2; do echo; done'")   # tmux looks for a name when something is written
        self.note(who[1], "idle", self.at)
        if title:
            self.tmux("rename-window", "-t", "work", title)
        end = time.monotonic() + 15
        while time.monotonic() < end and self.tmux("display-message", "-p", "-t", "work", "#{window_name}") != (title or "9.8.76"):
            time.sleep(0.1)
        self.assertEqual(self.tmux("display-message", "-p", "-t", "work", "#{window_name}"), title or "9.8.76")
        pane = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]
        return pane["window"], next(row["window"] for row in self.kovan.panes())

    def test_her_folder_says_more(self):
        self.assertEqual(self.named(None), ("0 garden", "0 garden"))
        self.assertEqual(self.tmux("display-message", "-p", "-t", "work", "#{window_name}"), "9.8.76", "nothing is renamed at the computer")

    def test_a_name_that_a_person_gave_stays(self):
        self.assertEqual(self.named("1.2.3"), ("0 1.2.3", "0 1.2.3"))


class Happening(Looking):
    def test_one_who_runs_behind_a_small_program_of_hers(self):
        (self.tmp / "starter.py").write_text("import subprocess, sys\nkid = subprocess.Popen(['cat'])\nopen(sys.argv[1], 'w').write(str(kid.pid))\nkid.wait()\n")
        who = self.agents["work"] = self.pane("work", f"exec {sys.executable} -I {self.tmp}/starter.py {self.tmp}/kid")
        end = time.monotonic() + 10
        while not (self.tmp / "kid").exists() or not (self.tmp / "kid").read_text():
            self.assertLess(time.monotonic(), end)
            time.sleep(0.02)
        she, now = "%d.%d" % ask.family(int((self.tmp / "kid").read_text()))[0], int(time.time() * 1000)
        for status, at, prompted in (("idle", self.at, None), ("busy", now - 20_000, now - 20_000), ("idle", now - 9_000, now - 20_000)):
            self.note(she, status, at, kind="interactive", **({"promptedAt": prompted} if prompted else {}))
            self.book.look()
        row = self.asked()["agents"][0]
        self.assertEqual((row["session"], row["process"]), ("work", who[1]), "under the number by which the phone knows her")
        self.assertEqual(row["finished"], 1)

    def test_turns_questions_and_an_end(self):
        t, who = self.at, self.worker(status="busy")
        nobody = self.asked()
        self.assertEqual((nobody["agents"], nobody["complete"], nobody["more"]), ([], True, False))
        self.book.look()
        self.assertEqual(self.told(nobody["cursor"]), {"work": {"began_ms": t}})
        begun = self.asked()["cursor"]
        self.turns("work", ("idle", t + 1000), ("busy", t + 2000), ("waiting", t + 3000), ("busy", t + 4000), ("idle", t + 5000))
        self.assertEqual(self.told(begun), {"work": {"finished": 2, "finished_ms": t + 5000, "asked": 1, "asked_ms": t + 3000}})
        row = self.asked(begun)["agents"][0]
        self.assertEqual((row["pin"], row["process"], row["session"], row["pane"]), (*who, "work", "%" + who[0].split(".")[4]))
        example = json.loads((V2 / "happened.json").read_text())["reply"]["body"]["data"]
        self.assertEqual((set(row), set(self.asked(begun))), (set(example["agents"][0]), set(example)))
        # The mark is the phone's own: another one that reads moves nothing.
        other = self.paired()
        last = self.asked(phone=other)["cursor"]
        self.assertEqual(self.asked(begun), self.asked(begun, phone=other))
        self.assertEqual(self.told(last), {})
        before = int(time.time() * 1000)
        self.tmux("kill-session", "-t", "work")
        time.sleep(0.3)
        self.book.look()
        ended = self.told(last)["work"]
        self.assertEqual(set(ended), {"ended_ms"})
        self.assertGreaterEqual(ended["ended_ms"], before)
        self.assertEqual(self.told()["work"], {"began_ms": t, "finished": 2, "finished_ms": t + 5000, "asked": 1,
                                               "asked_ms": t + 3000, "ended_ms": ended["ended_ms"]})

    def test_the_latest_first_and_not_too_many(self):
        self.addCleanup(setattr, happened, "ROWS_MAX", happened.ROWS_MAX)
        for name in ("one", "two", "three"):
            self.worker(name)
        self.book.look()
        mark = self.asked()["cursor"]
        for n, name in enumerate(("two", "three", "one", "three")):
            self.turns(name, ("idle", self.at + 1000 * (n + 1)))
        self.assertEqual([row["session"] for row in self.asked(mark)["agents"]], ["three", "one", "two"])
        happened.ROWS_MAX = 2
        found = self.asked(mark)
        self.assertEqual(([row["session"] for row in found["agents"]], found["more"]), (["three", "one"], True))

    def test_a_program_that_runs_on_behind_her(self):
        """"shell": her turn is over and a program of hers goes on. It counts when it lasts, and not in the middle of her work."""
        self.worker(status="busy")
        self.book.look()
        mark, now = self.asked()["cursor"], int(time.time() * 1000)
        self.turns("work", ("shell", now), ("busy", now + 1))
        self.assertEqual(self.told(mark), {})
        self.turns("work", ("shell", now - happened.SETTLED_MS))
        self.book.look()
        self.assertEqual(self.told(mark), {"work": {"finished": 1, "finished_ms": now - happened.SETTLED_MS}})

    def test_a_program_that_ends_behind_her_is_no_second_end(self):
        """Measured: a program that a person stops takes her from "shell" to "idle", and promptedAt stays as it was."""
        self.worker(status="busy")
        self.book.look()
        mark, t = self.asked()["cursor"], self.at
        self.turns("work", ("shell", t + 1000, t), ("idle", t + 2000, t))
        self.assertEqual(self.told(mark), {"work": {"finished": 1, "finished_ms": t + 1000}})
        self.turns("work", ("shell", t + 3000, t))
        self.assertEqual(self.told(mark)["work"]["finished"], 1)
        # Somebody wrote to her between two looks, and she rests again: that is one more, whichever rest it is.
        self.turns("work", ("idle", t + 4000, t + 3500))
        self.assertEqual(self.told(mark), {"work": {"finished": 2, "finished_ms": t + 4000}})
        self.turns("work", ("shell", t + 5000, t + 4500), ("shell", t + 6000, t + 4500), ("busy", t + 7000, t + 4500), ("idle", t + 8000, t + 4500))
        self.assertEqual(self.told(mark), {"work": {"finished": 5, "finished_ms": t + 8000}})

    def test_a_turn_too_short_for_her_status(self):
        """Seen with the real Claude Code: a turn of 30 ms, and only promptedAt has moved."""
        self.worker()
        self.turns("work", ("idle", self.at, self.at))
        mark, now = self.asked()["cursor"], int(time.time() * 1000)
        # Somebody has just written: she has not begun yet, or it is over already. Nobody can tell, so nobody says it.
        self.turns("work", ("idle", self.at, now))
        self.assertEqual(self.told(mark), {})
        time.sleep(happened.SHORT_MS / 1000)
        self.book.look()
        self.assertEqual(self.told(mark), {"work": {"finished": 1, "finished_ms": now}})
        self.book.look()
        self.assertEqual(self.told(mark)["work"]["finished"], 1)
        # And a turn that does begin after such a look counts once.
        mark, now = self.asked()["cursor"], int(time.time() * 1000)
        self.turns("work", ("idle", self.at, now), ("busy", now + 20, now), ("busy", now + 20, now + 30), ("idle", now + 40, now + 30))
        self.assertEqual(self.told(mark), {"work": {"finished": 1, "finished_ms": now + 40}})
        # A text that waits while she asks is no second question.
        self.turns("work", ("waiting", now + 50, now + 30), ("waiting", now + 50, now + 60))
        self.assertEqual(self.told(mark)["work"]["asked"], 1)

    def test_who_was_there_before_the_book_is_no_news(self):
        self.worker(status="idle")
        self.worker("asks", status="waiting")
        (self.tmp / "other").mkdir()
        book = happened.Happened(self.tmp / "other", self.store.clock, self.kovan)
        self.addCleanup(book.close)
        book.look()
        found = book.since(None)
        self.assertEqual((found["agents"], found["complete"]), ([], True))
        self.note(self.agents["work"][1], "idle", self.at + 1)
        book.look()
        self.assertEqual([row["finished"] for row in book.since(found["cursor"])["agents"]], [1])

    def test_a_clock_that_is_set_back(self):
        """The place counts, not the time: nothing is hidden and nothing comes again."""
        self.worker()
        self.book.look()
        self.turns("work", ("idle", self.at + 9000))
        mark, right = self.asked()["cursor"], self.book.clock
        self.addCleanup(setattr, self.book, "clock", right)
        self.book.clock = lambda: right() - 3 * happened.DAY_MS
        early = self.at - 3 * happened.DAY_MS
        self.turns("work", ("waiting", early))
        found = self.asked(mark)
        self.assertEqual((self.told(mark), found["complete"]), ({"work": {"asked": 1, "asked_ms": early}}, True))
        self.assertEqual(self.told(found["cursor"]), {})
        self.book.clock = right
        self.turns("work", ("idle", self.at + 10_000))
        self.assertEqual(self.told(found["cursor"]), {"work": {"finished": 1, "finished_ms": self.at + 10_000}})

    def test_a_number_that_another_program_has_now(self):
        """She is there only while the number and the start of the process are those of her note."""
        pid, start = self.worker()[1].split(".")
        self.book.look()
        mark = self.asked()["cursor"]
        self.note(f"{pid}.{start}", "idle", self.at + 1000, procStart="1" if sys.platform == "linux" else "Thu Jan  1 00:00:01 1970")
        self.book.look()
        self.assertEqual(self.told(mark), {}, "the note of a program that is gone says nothing about this one")
        old = f"{pid}.{int(start) - 1}"
        with self.book.lock:
            self.book.db.execute("INSERT INTO agents VALUES (?, 'busy', 1, 1, 'pin', 'before', '%9', 'before')", (old,))
        self.book.look()
        self.assertEqual({row["process"]: bool(row["ended_ms"]) for row in self.asked(mark)["agents"]}, {old: True})

    def test_the_host_was_away(self):
        for away, whole in ((2, True), (600, False)):
            with self.subTest(away):
                names = [f"{name}{away}" for name in ("works", "leaves", "comes")]
                for name in names[:2]:
                    self.worker(name, status="busy")
                self.book.look()
                mark = self.asked()["cursor"]
                self.book.close()
                self.note(self.agents[names[0]][1], "idle", self.at + 7000)
                self.tmux("kill-session", "-t", names[1])
                self.worker(names[2])
                then = time.time() - away
                os.utime(self.book.file, (then, then))
                self.book = self.server.RequestHandlerClass.happened = happened.Happened(self.store.dir, self.store.clock, self.kovan)
                self.addCleanup(self.book.close)
                self.book.look()
                told = self.told(mark)
                self.assertEqual({k: set(v) for k, v in told.items()},
                                 {names[0]: {"finished", "finished_ms"}, names[1]: {"ended_ms"}, names[2]: {"began_ms"}})
                self.assertEqual(told[names[0]]["finished_ms"], self.at + 7000)
                found = self.asked(mark)
                self.assertEqual(found["complete"], whole)
                self.assertTrue(self.asked(found["cursor"])["complete"], "the gap lies before this place")

    def test_a_host_that_was_held_up(self):
        self.worker()
        self.book.look()
        mark = self.asked()["cursor"]
        self.book.looked -= happened.GAP_S + 1
        self.book.look()
        self.assertFalse(self.asked(mark)["complete"])

    def test_a_book_that_cannot_be_read(self):
        def rubbish(file):
            file.write_bytes(b"not a book at all" * 500)

        def half(file):
            file.write_bytes(file.read_bytes()[:5000])

        def middle(file):
            whole = file.read_bytes()
            file.write_bytes(whole[:4096] + b"\xff" * 8192 + whole[12288:])

        def another(file):
            file.unlink()
            sqlite3.connect(file).execute("CREATE TABLE something (x)").connection.close()

        def empty(file):
            file.write_bytes(b"")
        self.worker()
        for n, harm in enumerate((rubbish, half, middle, another, empty)):
            for running in (False, True):
                with self.subTest(harm.__name__, running=running):
                    self.book.look()
                    self.turns("work", ("idle", self.at + 1000 * (4 * n + running + 1)))
                    mark = self.asked()["cursor"]
                    if not running:
                        self.book.close()
                    harm(self.book.file)
                    if not running:
                        self.book = self.server.RequestHandlerClass.happened = happened.Happened(self.store.dir, self.store.clock, self.kovan)
                        self.addCleanup(self.book.close)
                    self.book.look()
                    self.book.look()
                    found = self.asked(mark)
                    if found["cursor"].split("-")[0] != mark.split("-")[0]:   # sqlite may have had all of it in its memory
                        self.assertEqual((found["complete"], found["agents"]), (False, []))
                    mark = found["cursor"]
                    self.turns("work", ("idle", self.at + 1000 * (4 * n + running + 1) + 500))
                    self.assertEqual(self.told(mark)["work"]["finished"], 1)

    def test_a_book_in_use_is_not_thrown_away(self):
        self.addCleanup(setattr, happened, "WAIT_S", happened.WAIT_S)
        happened.WAIT_S = 0.2
        self.worker()
        self.book.look()
        self.turns("work", ("idle", self.at + 1000))
        mark = self.asked()["cursor"]
        self.book.close()
        self.book = self.server.RequestHandlerClass.happened = happened.Happened(self.store.dir, self.store.clock, self.kovan)
        self.addCleanup(self.book.close)
        other = sqlite3.connect(self.book.file, isolation_level=None)
        self.addCleanup(other.close)
        other.execute("BEGIN EXCLUSIVE")
        self.assertEqual(self.phone.ask("GET", "/v2/happened"), (502, {"version": 2, "error": "kovan_failed"}))
        with self.assertRaises(OSError):
            self.book.look()
        other.execute("ROLLBACK")
        self.turns("work", ("idle", self.at + 2000))
        self.assertEqual(self.told(mark), {"work": {"finished": 1, "finished_ms": self.at + 2000}})
        self.assertTrue(self.asked(mark)["complete"])

    def test_only_a_place_in_this_book(self):
        self.worker()
        self.book.look()
        self.turns("work", ("idle", self.at + 1000))
        id, last = self.asked()["cursor"].split("-")
        for bad in ("", "x", id, f"{id}-", f"{id.upper()}G-1", f"{id}-{last}&before=1", f"{id}-1%0a", f"{id}-" + "1" * 13):
            with self.subTest(bad):
                self.assertEqual(self.phone.ask("GET", f"/v2/happened?after={bad}"), (400, {"version": 2, "error": "bad_request"}))
        self.assertEqual(self.phone.ask("GET", "/v2/happened", headers={})[0], 401)
        for strange in (f"{'0' * 16}-1", f"{id}-ffff"):   # an older book, and a place that this one has not reached
            with self.subTest(strange):
                found = self.asked(strange)
                self.assertEqual((found["complete"], len(found["agents"]), found["cursor"]), (False, 1, f"{id}-{last}"))

    def test_what_is_kept(self):
        self.addCleanup(setattr, happened, "KEPT", happened.KEPT)
        self.worker()
        self.book.look()
        marks = []
        for n in range(12):
            self.turns("work", ("idle", self.at + 1000 * (n + 1)))
            marks.append(self.asked()["cursor"])
        happened.KEPT = 5
        self.turns("work", ("idle", self.at + 50_000))
        old, new = self.asked(marks[2]), self.asked(marks[-1])
        self.assertEqual((old["complete"], old["agents"][0]["finished"]), (False, 5))
        self.assertEqual((new["complete"], new["agents"][0]["finished"]), (True, 1))
        self.assertEqual(self.asked(marks[7])["complete"], True, "nothing behind this place has been taken out")
        right = self.book.clock
        self.addCleanup(setattr, self.book, "clock", right)
        self.book.clock = lambda: right() + happened.KEPT_MS + 1000
        self.book.look()
        with self.book.lock:
            self.assertEqual(self.book.db.execute("SELECT count(*) FROM changes").fetchone()[0], 0)
        self.assertEqual(self.asked(new["cursor"])["complete"], True)

    def test_what_happened_keeps_the_names_of_its_hour(self):
        t = self.at
        self.worker(status="busy")
        self.book.look()
        self.turns("work", ("idle", t + 1000))
        old = self.asked()
        self.tmux("rename-session", "-t", "work", "garden")
        self.book.look()
        self.assertEqual(self.asked(), old, "a new name is nothing that has happened")
        self.turns("work", ("busy", t + 2000), ("idle", t + 3000))
        self.assertEqual([(row["session"], row["finished"]) for row in self.asked(old["cursor"])["agents"]], [("garden", 1)])

    def test_names_states_and_times_and_nothing_else(self):
        who = self.worker()
        self.book.look()
        self.turns("work", ("waiting", self.at + 1000))
        self.assertEqual(stat.S_IMODE(os.stat(self.book.file).st_mode), 0o600)
        written, said = self.book.file.read_bytes(), json.dumps(self.asked())
        session = json.loads((self.tmp / ".claude" / "sessions" / f"{who[1].split('.')[0]}.json").read_text())["sessionId"]
        for secret in ("secret", "garden", session, str(self.tmp)):
            self.assertNotIn(secret.encode(), written)
            self.assertNotIn(secret, said)

    def test_who_is_in_no_pane_here_is_nobodys_business(self):
        class Counted:
            def __init__(self, kovan):
                self.kovan, self.times = kovan, 0

            def panes(self):
                self.times += 1
                return self.kovan.panes()
        self.book.kovan = counted = Counted(self.kovan)
        outside = subprocess.Popen(["cat"], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL)
        self.addCleanup(outside.wait)
        self.addCleanup(outside.stdin.close)
        process = "{}.{}".format(*ask.family(outside.pid)[0])
        self.worker()
        self.note(process, "busy", self.at)
        for n in range(happened.NEW_MAX + 5):
            self.note(process, "idle", self.at + n)
            self.book.look()
        self.assertEqual([row["session"] for row in self.asked()["agents"]], ["work"])
        self.assertEqual(counted.times, happened.NEW_MAX)
        for _ in range(3):
            self.book.look()
        self.assertEqual(counted.times, happened.NEW_MAX, "nothing has changed, so KOVAN is left alone")

    def test_two_hosts_of_one_folder(self):
        """An old host that still ends, and the new one: a change is told once."""
        self.worker(status="busy")
        other = happened.Happened(self.store.dir, self.store.clock, self.kovan)
        self.addCleanup(other.close)
        self.book.look()
        other.look()
        self.assertEqual(self.told(), {"work": {"began_ms": self.at}})
        real, waits = other._panes, []

        def slowly():   # the other one has seen the change too, and writes it in between
            if not waits:
                waits.append(self.book.look())
            return real()
        other._panes = slowly
        self.note(self.agents["work"][1], "idle", self.at + 1000)
        other.look()
        self.assertEqual((waits, self.told()["work"]["finished"]), ([None], 1))

    def test_kovan_does_not_answer(self):
        self.addCleanup(setattr, happened, "AGAIN_S", happened.AGAIN_S)
        happened.AGAIN_S = 0
        self.worker()
        self.book.look()
        mark, self.book.kovan = self.asked()["cursor"], Kovan(KOVAN, socket=f"{self.sock}-nobody")
        self.worker("new")
        self.turns("work", ("idle", self.at + 1000))
        for _ in range(happened.NEW_MAX + 1):
            self.book.look()
        self.assertEqual(self.told(mark), {"work": {"finished": 1, "finished_ms": self.at + 1000}}, "her name was known")
        self.book.kovan = self.kovan
        self.book.look()
        self.assertEqual(self.told(mark)["new"], {"began_ms": self.at})


@unittest.skipUnless(test_say.CLAUDE, "NOT RUN: no Claude Code here (CLAUDE_BIN)")
class WithClaudeCode(test_say.ClaudeCode, Looking):
    test_a_talk_with_her = test_she_stops_and_goes_on_with_the_next_message = test_no_from_the_phone_and_no_at_the_desk = None

    def test_a_turn_a_question_and_esc(self):
        who, _ = self.start()
        if self.asks_first():
            self.tmux("send-keys", "-t", "work", "Escape")
            self.until("idle")
        self.book.look()
        began = self.told()["work"]["began_ms"]
        self.assertLess(abs(time.time() * 1000 - began), 60_000)

        def after(text, *keys, status="idle"):
            mark, then = self.asked()["cursor"], int(time.time() * 1000)
            self.tmux("send-keys", "-t", "work", "-l", text)
            time.sleep(0.3)
            self.tmux("send-keys", "-t", "work", "Enter")
            time.sleep(1.5)
            for key in keys:
                self.tmux("send-keys", "-t", "work", key)
            self.until(status)
            self.book.look()
            told = self.told(mark)["work"]
            for word in ("finished_ms", "asked_ms"):
                if at := told.pop(word, None):
                    self.assertTrue(then <= at <= time.time() * 1000, word)
            return told
        self.assertEqual(after("Say hello."), {"finished": 1})
        self.assertEqual(after("please wait", "Escape"), {"finished": 1}, "a person stopped her: her turn is over too")
        self.tmux("send-keys", "-t", "work", "C-u")
        self.assertEqual(after("please ring", status="waiting"), {"asked": 1})
        self.assertEqual(self.asked()["agents"][0]["process"], who[1])
        mark = self.asked()["cursor"]
        self.tmux("kill-session", "-t", "work")
        time.sleep(1)
        self.book.look()
        self.assertEqual(set(self.told(mark)["work"]), {"ended_ms"})


if __name__ == "__main__":
    unittest.main()
