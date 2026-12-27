"""Projects and tasks: a real host, real panes, a stand-in with the field of Claude Code, and Claude Code itself for one whole
task. Time is not faked; the limits are made short."""

import contextlib
import ctypes
import io
import itertools
import json
import os
import shutil
import sys
import tempfile
import threading
import time
import unicodedata
import unittest
import uuid
from http.server import ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_say  # noqa: E402
from kovan_app import cli, say, talk, tasks  # noqa: E402

V2 = Path(__file__).parent / "contract" / "v2"


class Projects(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.home = Path(holder.name).resolve()
        temporary = tasks.TEMPORARY
        self.addCleanup(setattr, tasks, "TEMPORARY", temporary)
        tasks.TEMPORARY = ()

    def used(self, path, n=[0]):
        n[0] += 1
        place = self.home / ".claude" / "projects" / f"p{n[0]}"
        place.mkdir(parents=True)
        (place / "a.jsonl").write_text('{"cwd":"/old"}\n' + json.dumps({"cwd": str(path)}) + "\n")

    def test_only_real_folders_of_this_user(self):
        good = self.home / "w" / 'a "b" ü'
        good.mkdir(parents=True)
        file = self.home / "file"
        file.touch()
        for path in (good, file, self.home / "gone", "/", "relative", "", f"{good}/../../w"):
            self.used(path)
        self.assertEqual(list(tasks.folders(self.home)), [str(good)])
        trash = self.home / ".Trash" / "x"
        trash.mkdir(parents=True)
        self.assertFalse(tasks.is_project(str(trash)))
        tasks.TEMPORARY = (str(self.home) + "/",)
        self.assertFalse(tasks.is_project(str(good)))

    @unittest.skipUnless(os.path.realpath("/tmp") == "/private/tmp", "NOT RUN: /tmp is no link on this system")
    def test_a_way_through_a_link_is_refused(self):
        """With the link that macOS itself has. No test makes one."""
        with tempfile.TemporaryDirectory(dir="/tmp") as folder:
            self.assertFalse(tasks.is_project(folder))
            self.assertTrue(tasks.is_project(os.path.realpath(folder)))

    def test_whether_a_new_agent_asks(self):
        project = self.home / "w"
        (project / ".claude").mkdir(parents=True)
        (self.home / ".claude").mkdir()
        mine, its = self.home / ".claude" / "settings.json", project / ".claude" / "settings.local.json"
        ask = lambda: tasks.asks(str(project), self.home)   # noqa: E731
        self.assertTrue(ask())
        for mode, want in (("default", True), ("plan", True), ("acceptEdits", False), ("auto", False), ("bypassPermissions", False)):
            mine.write_text(json.dumps({"permissions": {"defaultMode": mode}}))
            self.assertEqual(ask(), want, mode)
        its.write_text(json.dumps({"permissions": {"defaultMode": "default"}}))
        self.assertTrue(ask(), "the nearer one counts")
        its.write_text("no json")
        self.assertFalse(ask(), "the other file says enough")
        mine.unlink()
        self.assertIsNone(ask(), "nobody knows")
        for rules, want in ((["Bash"], False), (["Bash(*)"], False), (["Bash(:*)"], False), (["Read", "Write"], False), (["Edit(**)"], False),
                            (["*"], False), (["Bash(git status:*)", "Read", "WebFetch(domain:x)"], True), ([5], None),
                            (["Edit(//**)"], None), (["Write(~/**)"], None), (["Edit(/**)"], None), (["Edit(docs/**)"], True),
                            (["Bash(bash:*)"], None), (["Bash(/bin/zsh -c:*)"], None), (["Bash(python3.14 *)"], None),
                            (["Bash(sudo:*)"], None), (["Bash(* --help)"], None), (["Bash(shasum:*)", "Bash(node-gyp:*)"], True),
                            ("Bash", None), (["Bash(bash:*)", "Bash"], False)):
            its.write_text(json.dumps({"permissions": {"allow": rules}}))
            self.assertIs(ask(), want, rules)
        its.write_text(json.dumps({"sandbox": {"autoAllowBashIfSandboxed": True}}))
        self.assertIs(ask(), False)
        for strange in ('{"permissions":{"defaultMode":["x"]}}', '{"permissions":{"defaultMode":{}}}', '{"permissions":["x"]}', "[]", "7",
                        '{"sandbox":"x"}', "[" * 200000, '{"a":"' + "x" * (1 << 20) + '"}', "\x00"):
            its.write_text(strange)
            self.assertIsNone(ask(), strange[:40])
        its.unlink()
        os.mkfifo(its)   # reading it would never end
        said = []
        reader = threading.Thread(target=lambda: said.append(ask()), daemon=True)
        reader.start()
        reader.join(5)
        self.assertEqual(said, [None])
        its.unlink()
        its.write_text(json.dumps({"permissions": {"defaultMode": "a mode of tomorrow"}}))
        self.assertIs(ask(), False)
        its.unlink()
        self.assertIs(ask(), True)
        managed = tasks.MANAGED
        self.addCleanup(setattr, tasks, "MANAGED", managed)
        tasks.MANAGED = (self.home,)
        self.assertIsNone(ask(), "a company may have said something else")


class Book(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.dir = Path(holder.name)
        self.book = tasks.Book(self.dir, lambda: 7)

    def fill(self, *states):
        with self.book.open() as data:
            data["tasks"] = [{"id": str(n), "state": s} for n, s in enumerate(states)]

    def test_only_finished_ones_make_room(self):
        self.fill(*(["done"] * 5 + ["waiting"] + ["done"] * tasks.KEPT))
        ids = [t["id"] for t in self.book.tasks()]
        self.assertEqual((len(ids), ids[0]), (tasks.KEPT, "5"))
        self.assertEqual((self.dir / "tasks.json").stat().st_mode & 0o777, 0o600)

    def test_a_change_needs_the_state_that_was_read(self):
        self.fill("waiting")
        self.assertTrue(self.book.change("0", ("waiting",), state="typing"))
        self.assertFalse(self.book.change("0", ("waiting",), state="working"))
        self.assertFalse(self.book.change("9", ("waiting",), state="working"))
        self.assertEqual(self.book.tasks(), [{"id": "0", "state": "typing", "since_ms": 7}])


class Given(test_say.Disturbed):
    for name in dir(test_say.Disturbed):
        if name.startswith("test_"):
            locals()[name] = None
    del name

    def setUp(self):
        super().setUp()
        for name, value in (("TEMPORARY", ()), ("PACE_S", 0.2), ("KNOWN_S", 0), ("SETTLED_MS", 0), ("SILENT_MS", 300)):
            self.addCleanup(setattr, tasks, name, getattr(tasks, name))
            setattr(tasks, name, value)
        self.garden = (self.tmp / "garden").resolve()
        self.garden.mkdir()
        self.tasks = self.server.tasks
        self.tasks.claude = str(self.tmp / "claude")

    def known(self, folder=None):
        folder = folder or self.garden
        place = self.tmp / ".claude" / "projects" / folder.name
        place.mkdir(parents=True, exist_ok=True)
        (place / "a.jsonl").write_text(json.dumps({"cwd": str(folder)}) + "\n")
        return tasks.project_id(str(folder))

    def worker(self, kind="works", status="idle", folder=None):
        """An agent of the project: the stand-in, with a note that names its folder."""
        who = self.agent(kind, status=status)
        self.change(cwd=str(folder or self.garden), statusUpdatedAt=1)
        self.known(folder)
        return who

    def change(self, **what):
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), **what}))

    def new(self, text="Run the tests.", agent=None, id=None, project=None, phone=None, **headers):
        return (phone or self.phone).ask("POST", "/v2/tasks", {
            "id": id or str(uuid.uuid4()).upper(), "project": project or tasks.project_id(str(self.garden)), "text": text,
            "agent": agent and {"pin": agent[0], "process": agent[1]}}, **headers)

    def task(self, id, *states, why=None, wait=8):
        """The task, when it has come to one of these states."""
        end = time.monotonic() + wait
        found = None
        while time.monotonic() < end:
            found = next((t for t in self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"] if t["id"] == id), None)
            if (found is None and not states) or (found and found["state"] in states and why in (None, found["why"])):
                return found
            time.sleep(0.05)
        self.fail(f"{found} and not {states} {why}")

    def ends(self, verb, id):
        return self.phone.ask("POST", f"/v2/tasks/{verb}", {"id": id})

    TYPED = b"\x1b[200~Run the tests.\x1b[201~\r"

    def test_the_agent_of_the_project_gets_it_and_ends_it(self):
        who = self.worker()
        status, body = self.new(agent=who)
        id = body["task"]["id"]
        self.assertEqual((status, body["task"]["state"], body["task"]["agent"]["process"]), (200, "waiting", who[1]))
        task = self.task(id, "working")
        self.assertEqual((task["agent"]["name"], self.log()), ("work", self.TYPED))
        self.assertEqual(self.ends("drop", id), (409, {"version": 2, "error": "begun"}))
        self.assertEqual(self.ends("forget", id), (409, {"version": 2, "error": "open"}))
        self.change(status="waiting")
        self.task(id, "needs_you")
        self.change(status="busy")
        self.task(id, "working")
        self.change(status="idle", statusUpdatedAt=1)
        time.sleep(0.7)
        self.task(id, "working", wait=0.2)   # idle since before the text: she has not begun yet
        self.change(statusUpdatedAt=int(time.time() * 1000))
        self.task(id, "done")
        want = json.loads((V2 / "tasks.json").read_text())["reply"]["body"]["data"]["tasks"][3]
        self.assertEqual(set(self.task(id, "done")), set(want))
        self.assertNotIn(str(self.garden), json.dumps(self.phone.ask("GET", "/v2/tasks")[1]))
        self.assertEqual(self.ends("forget", id), (200, {"version": 2, "result": "forgotten"}))
        self.assertNotIn("Run the tests", (self.tmp / "phones" / "tasks.json").read_text())

    def test_her_last_words_can_come_after_her_note(self):
        """The note says that she rests, and the record is still behind it. Done is for ever, so it waits for them."""
        me, looks, words = ("me", "Run the tests."), (("agent", "I look first."), ("call", "make test")), ("agent", "All pass.")
        # What the record has when she rests, and how much later the rest comes. Words that stand last may be the ones before.
        for early, late in ((None, 1), ((me,), 1), ((me, *looks), 1), ((me, looks[0]), 0.5)):
            with self.subTest(early and len(early)):
                tasks.SETTLED_MS, tasks.SILENT_MS = 1_000, 5_000
                id = self.new(agent=self.worker())[1]["task"]["id"]
                self.task(id, "working")
                note = json.loads(self.note.read_text())
                if early:
                    self.record(note, *early)
                self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
                time.sleep(late)
                self.assertEqual(self.task(id, "working", wait=0.2)["result"], None)
                self.record(note, me, *looks, words)
                self.assertEqual(self.task(id, "done", wait=2)["result"], "All pass.")
                self.tmux("kill-session", "-t", "work")

    def test_a_long_turn_keeps_its_last_answer(self):
        id = self.new(agent=self.worker())[1]["task"]["id"]
        self.task(id, "working")
        self.record(json.loads(self.note.read_text()), ("me", "Run the tests."),
                    *(("agent", f"Step {n}") for n in range(40)), ("agent", "All pass."))
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
        self.assertEqual(self.task(id, "done")["result"], "All pass.")

    def test_a_long_turn_stops_at_the_next_request(self):
        who = self.worker()
        task = {"agent": {"process": who[1]}, "text": "First.", "typed_ms": int(time.time() * 1000)}
        note = json.loads(self.note.read_text())
        self.record(note, ("me", "First."), *(("agent", f"Step {n}") for n in range(40)),
                    ("agent", "First answer."), ("me", "First."), ("agent", "Later answer."))
        self.assertEqual(self.tasks._result(task), ({"result": "First answer.", "result_cut": False}, True))

    def test_only_a_turn_without_another_request_can_use_the_page_limit(self):
        who = self.worker()
        task = {"agent": {"process": who[1]}, "text": "First.", "typed_ms": int(time.time() * 1000)}
        note = json.loads(self.note.read_text())
        steps = [("agent", f"Step {n}") for n in range(20 * talk.PAGE)]
        self.record(note, ("me", "First."), *steps, ("agent", "Last."))
        self.assertEqual(self.tasks._result(task), ({"result": "Last.", "result_cut": False}, True))
        self.record(note, ("me", "First."), *steps, ("me", "Next."), ("agent", "Not ours."))
        self.assertEqual(self.tasks._result(task), ({}, False))
        self.record(note, ("agent", "No task here."))
        self.assertEqual(self.tasks._result(task), ({}, False))

    def test_a_long_personal_turn_keeps_the_agent_out_of_the_pool(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        first = self.new("First.")[1]["task"]["id"]
        process = self.task(first, "working", wait=12)["agent"]["process"]
        self.note = self.tmp / ".claude" / "sessions" / f"{process.split('.')[0]}.json"
        note = json.loads(self.note.read_text())
        self.record(note, ("me", "First."), ("agent", "Done."))
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000) + 1)
        self.task(first, "done")
        for count in (40, 20 * talk.PAGE + 1):
            self.record(note, ("me", "My own question."), *(("agent", f"Step {n}") for n in range(count)))
            self.assertFalse(self.tasks._only_tasks(process))
        self.record(note, ("me", "My own question."), *(("agent", f"Step {n}") for n in range(40)))
        second = self.new("Second.")[1]["task"]["id"]
        self.assertNotEqual(self.task(second, "working", wait=12)["agent"]["process"], process)

    def test_three_busy_agents_leave_an_idle_one_alone_unless_named(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        other = self.garden.parent / "second"
        other.mkdir()
        project = self.known(other)
        first = self.new("First.", project=project)[1]["task"]["id"]
        agent = self.task(first, "working", wait=12)["agent"]
        self.note = self.tmp / ".claude" / "sessions" / f"{agent['process'].split('.')[0]}.json"
        self.record(json.loads(self.note.read_text()), ("me", "First."), ("agent", "Done."))
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000) + 1)
        self.task(first, "done")
        busy = [self.new(f"Busy {n}.")[1]["task"]["id"] for n in range(3)]
        for id in busy:
            self.task(id, "working", wait=15)
        waiting = self.new("Wait.", project=project)[1]["task"]["id"]
        self.task(waiting, "waiting", why="full", wait=4)
        self.assertNotIn(b"Wait.", (other / "log").read_bytes())
        named = self.new("Named.", agent=(agent["pin"], agent["process"]), project=project)[1]["task"]["id"]
        self.assertEqual(self.task(named, "working")["agent"]["process"], agent["process"])
        self.assertEqual((other / "log").read_bytes().count(b"Named."), 1)

    def test_a_project_that_goes_before_launch_never_had_an_agent(self):
        self.tasks.close()
        self.known()
        id = self.new()[1]["task"]["id"]
        self.garden.rename(self.garden.with_name("moved"))
        self.tasks._start(self.tasks.book.tasks()[0])
        task = self.task(id, "unknown")
        self.assertEqual((task["why"], task["typed"], task["agent"]), ("no_project", False, None))

    def test_a_second_phone_forgets_the_task_before_a_retry(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        other = self.paired()
        id = self.new()[1]["task"]["id"]
        process = self.task(id, "working", wait=12)["agent"]["process"]
        self.note = self.tmp / ".claude" / "sessions" / f"{process.split('.')[0]}.json"
        self.record(json.loads(self.note.read_text()), ("me", "Run the tests."), ("agent", "The final result."))
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000) + 1)
        done = self.task(id, "done")
        self.assertEqual(other.ask("POST", "/v2/tasks/forget", {"id": id})[0], 200)
        self.assertEqual(self.new(id=id), (200, {"version": 2, "task": {
            **done, "agent": None, "result": None, "result_cut": False, "forgotten": True}}))
        self.assertEqual(self.new(phone=other, id=id)[0], 400)
        self.assertEqual(self.tasks.book.tasks(), [])
        self.assertEqual(len(self.sessions()), 1)
        with self.tasks.book.open(write=False) as data:
            self.assertEqual(set(data["forgotten"][0]), {"id", "phone", "state", "why", "typed_ms", "made_ms", "since_ms"})
        self.assertEqual((self.garden / "log").read_bytes().count(b"Run the tests."), 1)
        for path in (self.tmp / "phones").rglob("*"):
            if path.is_file():
                self.assertNotIn(b"Run the tests.", path.read_bytes())
                self.assertNotIn(b"The final result.", path.read_bytes())

    def test_a_drop_survives_restart_and_a_late_retry(self):
        self.tasks.close()
        project = self.known()
        id = self.new()[1]["task"]["id"]
        self.assertEqual(self.ends("drop", id)[0], 200)
        again = tasks.Tasks(self.tmp / "phones", self.store.clock, self.kovan, self.store, say.Turns(), self.tasks.files)
        self.assertTrue(again.has(id))
        self.assertTrue(again.add(self.phone.id, id, project, "Run the tests.", None)["forgotten"])
        self.server.RequestHandlerClass.gate.started -= 60_000
        self.phone.ahead = -3_000
        status, body = self.new(id=id.lower())
        self.assertEqual(status, 200)
        task = body["task"]
        self.assertEqual((task["state"], task["why"], task["typed"], task["forgotten"]), ("unknown", "dropped", False, True))
        self.assertEqual(again.book.tasks(), [])

    def test_a_dropped_task_needs_neither_the_agent_nor_the_project_on_retry(self):
        who = self.worker(status="busy")
        id = self.new(agent=who)[1]["task"]["id"]
        self.task(id, "waiting")
        self.assertEqual(self.ends("drop", id)[0], 200)
        self.tmux("respawn-pane", "-k", "-t", "work", "exec cat")
        self.garden.rename(self.garden.with_name("moved"))
        status, body = self.new(id=id, agent=who)
        self.assertEqual(status, 200)
        self.assertTrue(body["task"]["forgotten"])
        self.assertEqual(self.tasks.book.tasks(), [])

    def test_retired_history_is_bounded_and_survives_the_book_cut(self):
        self.tasks.close()
        project = self.known()
        rows = [{"id": str(n), "phone": self.phone.id, "state": "done", "why": None,
                 "typed_ms": 1, "made_ms": 1, "since_ms": 2, "text": "Old text."}
                for n in range(1001 + tasks.KEPT)]
        with self.tasks.book.open() as data:
            data["tasks"] = rows[:tasks.KEPT + 1]
        self.assertTrue(self.tasks.add(self.phone.id, "0", project, "Old text.", None)["forgotten"])
        with self.tasks.book.open() as data:
            data["tasks"].extend(rows[tasks.KEPT + 1:])
        self.assertFalse(self.tasks.has("0"))
        self.assertTrue(self.tasks.has("1"))
        self.assertEqual(len(self.tasks.book.tasks()), tasks.KEPT)
        self.assertTrue(self.tasks.add(self.phone.id, "1000", project, "Old text.", None)["forgotten"])
        self.assertEqual(len(self.tasks.book.tasks()), tasks.KEPT)

    def revoke(self):
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store.dir), "revoke", self.phone.id]), 0)

    def test_revoke_removes_only_this_phones_task_receipts(self):
        self.tasks.close()
        self.known()
        other = self.paired()
        for phone in (self.phone, other, self.phone):
            id = self.new(phone=phone)[1]["task"]["id"]
            self.assertEqual(self.ends("drop", id)[0], 200)
        book = self.tasks.book.file
        before = json.loads(book.read_text())["forgotten"]
        self.assertEqual([r["phone"] for r in before], [self.phone.id, other.id, self.phone.id])
        self.revoke()
        self.assertEqual(json.loads(book.read_text())["forgotten"], [before[1]])

    def test_removal_after_revoke_cannot_make_another_receipt(self):
        self.tasks.close()
        self.known()
        other = self.paired()
        forgotten, trimmed, waiting = [self.new()[1]["task"]["id"] for _ in range(3)]
        for id in (forgotten, trimmed):
            self.assertTrue(self.tasks.book.change(id, ("waiting",), state="done", why=None))
        self.revoke()
        self.assertEqual(other.ask("POST", "/v2/tasks/forget", {"id": forgotten})[0], 200)
        self.tasks._give(next(t for t in self.tasks.book.tasks() if t["id"] == waiting))
        with self.tasks.book.open() as data:
            data["tasks"].extend({"id": str(n), "phone": other.id, "state": "done"} for n in range(tasks.KEPT))
        after = json.loads(self.tasks.book.file.read_text())
        self.assertEqual(len(after["tasks"]), tasks.KEPT)
        self.assertFalse(any(t["phone"] == self.phone.id for t in after["tasks"]))
        self.assertFalse(any(r["phone"] == self.phone.id for r in after.get("forgotten", [])))

    def test_three_named_agents_do_not_fill_the_automatic_pool(self):
        for n in range(3):
            who = self.worker()
            self.tmux("rename-session", "-t", "=work", f"named-{n}")
            id = self.new(f"Named {n}.", agent=who)[1]["task"]["id"]
            self.task(id, "working")
        self.starter()
        fourth = self.new("Automatic.")[1]["task"]["id"]
        self.task(fourth, "working", wait=12)
        self.assertEqual(len(self.sessions()), 1)
        self.assertEqual((self.garden / "log").read_bytes().count(b"Automatic."), 1)

    def test_two_pages_from_different_records_are_never_joined(self):
        process = self.worker()[1]
        self.record(json.loads(self.note.read_text()), ("me", "First."), *(("agent", str(n)) for n in range(40)))
        path, _ = talk.record(process)
        # Same offsets, another file. Observe the first real page return without changing either page.
        replacement = self.tmp / "replacement"
        replacement.write_bytes(path.read_bytes())

        def replace_between_pages(frame, event, value):
            if event == "return" and frame.f_code is talk.page.__code__ and replacement.exists():
                replacement.replace(path)

        previous = sys.getprofile()
        try:
            sys.setprofile(replace_between_pages)
            with self.assertRaises(talk.Changed):
                tasks.talk_window(process)
        finally:
            sys.setprofile(previous)
        self.assertFalse(replacement.exists())

    def test_a_long_answer_is_cut_and_says_so(self):
        for words, cut in (("x" * tasks.RESULT_MAX, False), ("x" * tasks.RESULT_MAX + "y", True)):
            with self.subTest(cut=cut):
                id = self.new(agent=self.worker())[1]["task"]["id"]
                self.task(id, "working")
                self.record(json.loads(self.note.read_text()), ("me", "Run the tests."), ("agent", words))
                self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
                task = self.task(id, "done", wait=3)
                self.assertEqual((task["result"], task["result_cut"]), ("x" * tasks.RESULT_MAX, cut))
                self.tmux("kill-session", "-t", "work")

    def test_a_turn_can_end_without_words(self):
        for said, result in (((("me", "Run the tests."),), None),
                             ((("me", "Run the tests."), ("agent", "I look first."), ("call", "make test")), "I look first.")):
            with self.subTest(result):
                tasks.SILENT_MS = 1_500
                id = self.new(agent=self.worker())[1]["task"]["id"]
                self.task(id, "working")
                self.record(json.loads(self.note.read_text()), *said)
                self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
                time.sleep(0.7)
                self.task(id, "working", wait=0.2)
                self.assertEqual(self.task(id, "done", wait=3)["result"], result)
                self.tmux("kill-session", "-t", "work")
        # The clock of the computer was set back: her note lies in the future, and nobody waits until then.
        id = self.new(agent=self.worker())[1]["task"]["id"]
        self.task(id, "working")
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000) + 60_000)
        self.task(id, "done", wait=2)

    def test_it_waits_until_she_is_free_and_can_be_taken_back(self):
        who = self.worker(status="busy")
        first, second = (self.new(agent=who)[1]["task"]["id"] for _ in range(2))
        self.task(first, "waiting", why="busy")
        self.assertEqual(self.ends("drop", second), (200, {"version": 2, "result": "dropped"}))
        self.task(second)
        self.change(status="waiting")
        time.sleep(0.8)
        self.assertEqual(self.log(), b"", "never into a question")
        self.change(status="idle")
        self.task(first, "working")
        self.assertEqual(self.log(), self.TYPED)

    def test_a_draft_at_the_computer(self):
        who = self.worker("home")
        id = self.new(agent=who)[1]["task"]["id"]
        self.task(id, "waiting", why="draft")
        self.assertEqual(self.log(), b"")

    def test_a_tap_that_was_long_on_its_way_begins_nobody(self):
        """A task that names nobody can begin a new agent, and the person has gone on since. One for somebody only waits for her."""
        who = self.worker(status="busy")
        self.phone.ask("GET", "/v2/tasks")
        self.server.RequestHandlerClass.gate.started -= 60_000   # the host runs for a while already
        id, taken = str(uuid.uuid4()).upper(), self.new(agent=who)[1]["task"]["id"]
        first = self.new(id=id)
        self.phone.ahead = -3_000
        before = {t["id"] for t in self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"]}
        self.assertEqual(self.new(), (409, {"version": 2, "error": "not_ready", "why": "late"}))
        self.assertEqual({t["id"] for t in self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"]}, before)
        self.assertEqual(self.new(agent=who)[0], 200, "a message for her is made to wait")
        self.assertEqual(self.new(id=taken, text="Another.", agent=who)[0], 400)
        again = self.new(id=id)
        self.assertEqual((first[0], again[0], again[1].get("task", {}).get("id")), (200, 200, id), "it has been taken before, and gets its answer")

    def test_whose_task_it_is(self):
        """Every phone sees them all, and which of them are its own. Of the others it gets no name and no number."""
        agent, other = self.worker(status="busy"), self.paired()
        id, its = str(uuid.uuid4()).upper(), str(uuid.uuid4()).upper()
        for _ in range(2):   # the same id again gives the same answer
            self.assertIs(self.new(agent=agent, id=id)[1]["task"]["mine"], True)
            self.assertIs(self.new(agent=agent, id=its, phone=other)[1]["task"]["mine"], True)

        def seen(phone):
            return {t["id"]: t["mine"] for t in phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"]}
        self.assertEqual((seen(self.phone), seen(other)), ({id: True, its: False}, {id: False, its: True}))
        self.store.revoke(other.id)
        self.assertIsNot(seen(self.phone).get(its), True)
        self.assertNotIn(other.id, json.dumps(self.phone.ask("GET", "/v2/tasks")[1]))

    def test_a_phone_that_was_taken_off_gives_no_orders(self):
        lost = self.paired()
        who = self.worker(status="busy")
        id = self.new(agent=who, phone=lost)[1]["task"]["id"]
        self.task(id, "waiting", why="busy")
        self.store.revoke(lost.id)
        self.change(status="idle")
        self.task(id)
        time.sleep(0.6)
        self.assertEqual(self.log(), b"")

    def test_a_phone_that_is_taken_off_in_the_last_moment(self):
        """After the first look at the list, before the first key."""
        self.tasks.close()
        id = self.new(agent=self.worker())[1]["task"]["id"]
        looks = []

        class Leaving:
            def phone(this, device):   # noqa: N805
                looks.append(device)
                return self.store.phone(device) if len(looks) == 1 else None
        last = tasks.Tasks(self.tmp / "phones", self.store.clock, self.kovan, Leaving(), say.Turns(), self.tasks.files)
        last.look()
        self.assertEqual((len(looks), self.log(), last.listed(None)[0]["state"]), (2, b"", "waiting"))
        last.look()
        self.assertEqual((self.log(), [t for t in last.listed(None) if t["id"] == id]), (b"", []))

    def test_only_the_process_that_was_named(self):
        who = self.worker(status="busy")
        id = self.new(agent=who)[1]["task"]["id"]
        self.tmux("respawn-pane", "-k", "-t", "work", "exec cat")
        self.assertEqual(self.task(id, "unknown")["why"], "ended")
        self.assertEqual(self.new(agent=who), (409, {"version": 2, "error": "agent_ended"}))
        self.assertEqual(self.tmux("list-sessions", "-F", "#{session_name}"), "work", "nobody was started for it")

    def test_only_the_talk_for_which_it_was_written(self):
        """The same process goes on with another talk, behind /clear. The words of before are no words for it."""
        who = self.worker(status="busy")
        id, other = (self.new(agent=who)[1]["task"]["id"] for _ in range(2))
        self.task(id, "waiting", why="busy")
        self.change(sessionId=str(uuid.uuid4()))
        self.assertEqual([(t["why"], t["typed"]) for t in (self.task(id, "unknown"), self.task(other, "unknown"))], [("cleared", False)] * 2)
        self.change(status="idle")
        self.task(self.new("Another one.", agent=who)[1]["task"]["id"], "working")
        self.assertEqual(self.log(), self.TYPED.replace(b"Run the tests.", b"Another one."))

    def test_a_talk_that_ends_in_the_last_moment(self):
        """After the first look, before the first key."""
        self.tasks.close()
        id = self.new(agent=self.worker())[1]["task"]["id"]
        before, after = json.loads(self.note.read_text())["sessionId"], str(uuid.uuid4())
        real, looks = tasks.in_talk, []
        self.addCleanup(setattr, tasks, "in_talk", real)
        tasks.in_talk = lambda process: looks.append(process) or (before if len(looks) == 1 else after)
        last = tasks.Tasks(self.tmp / "phones", self.store.clock, self.kovan, self.store, say.Turns(), self.tasks.files)
        last.look()
        self.assertEqual((len(looks), self.log(), last.listed(None)[0]["state"]), (2, b"", "waiting"))
        last.look()
        self.assertEqual((self.log(), [(t["state"], t["why"], t["typed"]) for t in last.listed(None) if t["id"] == id]), (b"", [("unknown", "cleared", False)]))

    def test_her_talk_is_begun_anew_while_she_works_at_it(self):
        """She rests then, in a talk that knows nothing of the task. That is not "done", and nobody waits for a word of hers."""
        id = self.new(agent=self.worker())[1]["task"]["id"]
        self.assertTrue(self.task(id, "working")["typed"])
        self.change(sessionId=str(uuid.uuid4()), status="idle", statusUpdatedAt=int(time.time() * 1000))
        found = self.task(id, "unknown", "done")
        self.assertEqual((found["state"], found["why"], found["typed"], found["result"]), ("unknown", "cleared", True, None))

    def test_a_command_of_hers_as_a_task_may_begin_her_talk_anew(self):
        id = self.new("/clear", agent=self.worker())[1]["task"]["id"]
        self.task(id, "working")
        self.change(sessionId=str(uuid.uuid4()), status="idle", statusUpdatedAt=int(time.time() * 1000))
        self.task(id, "done")

    def test_a_task_of_an_older_host_goes_as_before(self):
        who = self.worker(status="busy")
        id = self.new(agent=who)[1]["task"]["id"]
        self.task(id, "waiting", why="busy")
        with self.tasks.book.open() as data:
            del data["tasks"][0]["session"]
        self.change(sessionId=str(uuid.uuid4()), status="idle")
        self.task(id, "working")

    def test_she_ends_in_the_middle(self):
        id = self.new(agent=self.worker())[1]["task"]["id"]
        self.task(id, "working")
        self.tmux("respawn-pane", "-k", "-t", "work", "exec cat")
        self.assertEqual(self.task(id, "unknown")["why"], "ended")

    def test_a_sentence_of_yesterday_starts_no_work(self):
        late = tasks.LATE_MS
        self.addCleanup(setattr, tasks, "LATE_MS", late)
        who = self.worker(status="busy")
        id = self.new(agent=who)[1]["task"]["id"]
        self.task(id, "waiting", why="busy")
        tasks.LATE_MS = 100
        self.assertEqual(self.task(id, "unknown")["why"], "late")
        self.change(status="idle")
        time.sleep(0.6)
        self.assertEqual(self.log(), b"")

    def test_the_same_id_is_the_same_task(self):
        who = self.worker()
        id = str(uuid.uuid4()).upper()
        for _ in range(3):
            self.assertEqual(self.new(id=id, agent=who)[1]["task"]["id"], id)
        self.assertEqual(self.new(id=id.lower(), agent=who)[1]["task"]["id"], id)
        self.assertEqual(self.new("Something else.", id=id, agent=who)[0], 400)
        self.task(id, "working")
        self.assertEqual(self.new(id=id, agent=who)[1]["task"]["state"], "working")
        self.assertEqual(self.log(), self.TYPED)

    def test_a_host_that_stopped_between_the_word_and_the_key(self):
        self.tasks.close()
        id = self.new(agent=self.worker())[1]["task"]["id"]
        self.assertTrue(self.tasks.book.change(id, ("waiting",), state="typing", agent=None, typed_ms=1))
        again = tasks.Tasks(self.tmp / "phones", self.store.clock, self.kovan, self.store, say.Turns(), self.tasks.files)
        again.start()
        self.addCleanup(again.close)
        self.assertEqual(self.task(id, "unknown")["why"], "uncertain")
        time.sleep(0.6)
        self.assertEqual(self.log(), b"")

    def test_a_disk_that_is_full_behind_the_key(self):
        who, real, tries = self.worker(), self.tasks.book._write, []

        def full(data):
            if any(t["state"] in ("working", "unknown") for t in data["tasks"]):
                tries.append(1)
                if len(tries) < 4:
                    raise OSError(28, "No space left on device")
            return real(data)
        self.tasks.book._write = full
        with contextlib.redirect_stderr(io.StringIO()):
            id = self.new(agent=who)[1]["task"]["id"]
            self.assertEqual(self.task(id, "unknown")["why"], "uncertain")
        time.sleep(0.6)
        self.assertEqual(self.log(), self.TYPED, "once, and never again by itself")
        self.assertEqual(self.ends("forget", id)[0], 200)

    def starter(self, status="idle"):
        """In the place of Claude Code: the stand-in, which writes the note of its own process."""
        program = self.tmp / "claude"
        (self.tmp / "stand_in.py").write_text(test_say.STAND_IN)
        (self.tmp / "begin.py").write_text(
            "import json, os, subprocess, sys, uuid\n"
            f"sys.path[:0] = [{str(Path(__file__).parent)!r}, {str(Path(__file__).parent.parent / 'server')!r}]\n"
            "import test_terminal\nfrom kovan_app import ask\n"
            "pid, start = ask.family(os.getpid())[0]\n"
            f"folder = {str(self.tmp / '.claude' / 'sessions')!r}\nos.makedirs(folder, exist_ok=True)\n"
            f"note = test_terminal.note(f'{{pid}}.{{start}}', str(uuid.uuid4()), {status!r})\n"
            "note.update(cwd=os.getcwd(), statusUpdatedAt=1)\nopen(f'{folder}/{pid}.json', 'w').write(json.dumps(note))\n"
            f"os.execv(sys.executable, [sys.executable, '-I', {str(self.tmp / 'stand_in.py')!r}, 'works', folder])\n")
        program.write_text(f"#!/bin/sh\nexec {sys.executable} -B {self.tmp}/begin.py\n")
        program.chmod(0o755)

    def sessions(self):
        return sorted(s for s in self.tmux("list-sessions", "-F", "#{session_name} #{session_path}").split("\n") if s.startswith("kovan-"))

    def test_nobody_is_there_so_one_is_started(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        id = self.new()[1]["task"]["id"]
        task = self.task(id, "working", wait=12)
        self.assertEqual((task["agent"]["name"], self.sessions()), ("kovan-garden", [f"kovan-garden {self.garden}"]))
        self.assertEqual((self.garden / "log").read_bytes(), self.TYPED)

    def test_a_new_one_has_the_name_of_her_folder(self):
        """A phone shows the name of her window. Without one a terminal gives it the name of her program's file, "2.1.358"."""
        self.pane("other", "exec cat")
        garden, self.garden = self.garden, self.tmp.resolve() / unicodedata.normalize("NFD", "Çiçek #{pid} bahçesi, günlük işler ve ağaçlar")
        self.garden.mkdir()
        self.known()
        self.known(garden)
        self.starter(status="busy")
        for text, folder in (("One.", garden), ("Two.", garden), ("Three.", self.garden)):
            self.task(self.new(text, project=tasks.project_id(str(folder)))[1]["task"]["id"], "waiting", why="starting", wait=12)
        end, seen = time.monotonic() + 8, {}
        while len(seen) < 3 and time.monotonic() < end:
            time.sleep(0.2)
            sessions = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]
            seen = {s["session"]: s["panes"][0]["window"] for s in sessions if s["session"].startswith("kovan-")}
        self.assertEqual(sorted(seen.values()), ["0 garden", "0 garden-2", "0 Çiçek {pid} bahçesi, günlük iş"], seen)
        self.assertEqual((seen["kovan-garden"], seen["kovan-garden-2"]), ("0 garden", "0 garden-2"))
        self.assertIn(self.tmux("display-message", "-p", "-t", "=other:", "#{automatic-rename}"), "1", "the window of a person stays as it is")

    def test_the_name_of_a_folder_runs_nothing(self):
        """A folder can come from somebody else. The terminal takes "#(...)" for a command, "#{...}" for a value and "#[...]" for a colour."""
        self.pane("other", "exec cat")
        self.starter(status="busy")
        root, folders = self.tmp.resolve(), ("g #(touch ran) #{pid} ## #", "a#[b", "#[fg=red]x", "50%H %Y", "x#,y", "ends;", ";")
        for name in folders:
            (root / name).mkdir()
            self.known(root / name)
        screen = tasks.Screen(self.kovan.program, self.kovan.route())
        for name in folders:
            pane = self.tasks._launch(str(root / name))
            time.sleep(0.6)
            self.assertEqual(screen._run("display-message", "-p", "-t", pane, "#{pane_current_path}").rstrip("\n"), str(root / name))
        time.sleep(1)
        self.assertEqual([str(p) for p in (root, *(root / n for n in folders), Path.home(), Path.cwd()) if (p / "ran").exists()], [])

    def test_a_terminal_server_whose_own_folder_is_gone(self):
        """It goes into no folder at all then. She does it herself, whatever the folder is called and whichever shell the person has."""

        def where(pane):
            """Out of the system: the terminal would write a line end in another way."""
            process = self.tmux("display-message", "-p", "-t", pane, "#{pane_pid}").strip()
            if sys.platform == "linux":
                with contextlib.suppress(OSError):   # she has ended
                    return os.readlink(f"/proc/{process}/cwd")
                return None
            whole = ctypes.create_string_buffer(2352)   # proc_vnodepathinfo: lsof would write a backslash as two
            size = ctypes.CDLL("/usr/lib/libproc.dylib").proc_pidinfo(int(process or 0), 9, ctypes.c_uint64(0), whole, len(whole))
            return whole.raw[152:152 + 1024].split(b"\0")[0].decode() if size == len(whole) else None

        gone, screen = self.tmp.resolve() / "gone", tasks.Screen(self.kovan.program, self.kovan.route())
        gone.mkdir()
        screen._run("new-session", "-d", "-s", "other", "exec cat", folder=str(gone))
        gone.rmdir()
        self.starter(status="busy")
        shells = [None, *filter(None, (shutil.which(name) or os.environ.get(f"{name.upper()}_BIN") for name in ("bash", "zsh", "tcsh", "fish")))]
        # The first one is a word for each POSIX shell when shlex has quoted it, and a command for fish.
        names = ("x\\'$(cd; touch ran)\"\\'", "garden's $(cd; touch ran) \"x\"", "ends;", "-x", "bang!x", "a\nb", "x\\'$(cd; touch ran)'", "x\\'(cd; touch ran)'", "`cd; touch ran`",
                 "#(cd; touch ran)", "a#[b", "$HOME", "*")
        for name, shell in itertools.product(names, shells):
            if shell:
                screen._run("set-option", "-g", "default-shell", shell)
            folder = self.tmp.resolve() / name
            folder.mkdir(exist_ok=True)
            pane = self.tasks._launch(str(folder))
            place, end = None, time.monotonic() + 5
            while place != str(folder) and time.monotonic() < end:
                time.sleep(0.05)
                place = where(pane)
            self.assertEqual(place, str(folder), shell)
            self.tmux("kill-pane", "-t", pane)
        time.sleep(0.5)
        self.assertEqual(list(self.tmp.rglob("ran")), [])
        # The control: the same name as a word of the command is run.
        screen._run("new-window", "-d", "-t", "other", "-c", str(self.tmp.resolve() / "#(cd; touch ran)"), "exec cat", ";", "run-shell", "sleep 0.6")
        self.assertEqual(list(self.tmp.rglob("ran")), [self.tmp / "ran"])

    def test_who_cannot_go_into_her_folder_does_not_begin(self):
        """It goes away between the look and her first step."""
        self.pane("other", "exec cat")
        self.starter(status="busy")
        real = tasks.Screen._run

        def run(screen, *args, folder=None):
            return real(screen, *args)   # as a server that goes into no folder, and the client did not notice
        self.addCleanup(setattr, tasks.Screen, "_run", real)
        tasks.Screen._run = run
        self.tasks.claude = str(self.tmp / "anywhere")   # a program that runs wherever it is put
        Path(self.tasks.claude).write_text("#!/bin/sh\nexec sleep 60\n")
        os.chmod(self.tasks.claude, 0o700)
        self.tasks._launch(str(self.tmp.resolve()))
        time.sleep(0.8)
        self.assertEqual(len(self.tmux("list-sessions", "-F", "#{session_name}").split("\n")), 2, "the control: with a folder it runs")
        self.tmux("kill-session", "-t", "=" + next(s for s in self.tmux("list-sessions", "-F", "#{session_name}").split("\n") if s != "other"))
        self.tasks._launch(str(self.tmp / "never"))
        time.sleep(0.8)
        self.assertEqual(self.tmux("list-sessions", "-F", "#{session_name}").split("\n"), ["other"])

    def test_a_folder_that_is_gone_or_closed(self):
        """Nobody is started elsewhere, least of all in the home with everything before her."""
        self.pane("other", "exec cat")
        self.starter(status="busy")
        with self.assertRaises(tasks.PaneGone):
            self.tasks._launch(str(self.garden / "gone"))
        self.known()
        self.assertTrue(tasks.is_project(str(self.garden)))
        os.chmod(self.garden, 0o600)
        self.addCleanup(os.chmod, self.garden, 0o700)
        if os.geteuid():
            self.assertFalse(tasks.is_project(str(self.garden)))
        self.assertEqual(self.tmux("list-sessions", "-F", "#{session_name}").split("\n"), ["other"])

    def test_a_new_one_that_asks_for_trust_waits_for_a_person(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter(status="waiting")
        id = self.new()[1]["task"]["id"]
        agent = self.task(id, "waiting", why="trust", wait=12)["agent"]
        self.assertEqual((agent["name"], agent["process"]), ("kovan-garden", self.who("kovan-garden")[1]))
        log, end = self.garden / "log", time.monotonic() + 5   # her note is there before it
        while not log.exists() and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual(log.read_bytes(), b"")

    def test_another_terminal_server_gives_her_number_to_somebody_else(self):
        """She waited for trust when the computer was started anew. The person has begun KOVAN again and then this host, and an agent
        of their own rests in the pane with her number."""
        self.pane("other", "exec cat")
        self.known()
        self.starter(status="waiting")
        id = self.new()[1]["task"]["id"]
        self.task(id, "waiting", why="trust", wait=12)
        hers = self.tasks.book.tasks()[0]["pane"]
        self.tasks.close()
        time.sleep(0.5)
        with self.tasks.book.open() as data:   # an older host wrote down the pane alone
            self.assertIn("server", data["tasks"][0])
            del data["tasks"][0]["server"]
        self.tmux("kill-server")
        self.pane("other", "exec cat")
        self.worker()
        self.assertEqual(self.tmux("display-message", "-p", "-t", "work", "#{pane_id}"), hers, "the numbers begin anew")
        again = tasks.Tasks(self.tmp / "phones", self.store.clock, self.kovan, self.store, say.Turns(), self.tasks.files)
        again.start()
        self.addCleanup(again.close)
        self.assertEqual(self.task(id, "unknown", "working", wait=12)["why"], "ended")
        self.assertEqual(self.log(), b"")

    def test_the_agent_of_another_task_in_her_old_pane(self):
        """The same, but the pane with her number belongs to an agent that a task has started: the older one, which had no agent yet."""
        self.pane("other", "exec cat")
        self.known()
        self.starter(status="waiting")
        self.addCleanup(setattr, tasks, "AT_WORK_MAX", tasks.AT_WORK_MAX)
        tasks.AT_WORK_MAX = 0
        older = self.new("The older one.")[1]["task"]["id"]
        self.task(older, "waiting", why="full")
        self.tasks.close()   # from here on each look is made by hand
        time.sleep(0.5)
        tasks.AT_WORK_MAX = 3
        younger = self.new("The younger one.")[1]["task"]["id"]
        self.tasks._give(next(t for t in self.tasks.book.tasks() if t["id"] == younger))
        hers = next(t for t in self.tasks.book.tasks() if t["id"] == younger)["pane"]
        self.tmux("kill-server")
        self.pane("other", "exec cat")
        self.starter()
        again = tasks.Tasks(self.tmp / "phones", self.store.clock, self.kovan, self.store, say.Turns(), self.tasks.files)
        again.claude = self.tasks.claude
        again.start()
        self.addCleanup(again.close)
        self.task(older, "working", wait=12)
        self.assertEqual(next(t for t in again.book.tasks() if t["id"] == older)["pane"], hers, "the numbers begin anew")
        self.assertEqual(self.task(younger, "unknown", "working", wait=12)["why"], "ended")
        self.assertNotIn(b"younger", (self.garden / "log").read_bytes())

    def test_five_tasks_at_once_and_three_new_agents(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        ids = [self.new(f"Task {n}.")[1]["task"]["id"] for n in range(5)]
        for id in ids[:3]:
            self.task(id, "working", wait=15)
        for id in ids[3:]:
            self.task(id, "waiting", why="full", wait=5)
        self.assertEqual(len(self.sessions()), 3)
        typed = (self.garden / "log").read_bytes()
        self.assertEqual([typed.count(f"Task {n}.".encode()) for n in range(5)], [1, 1, 1, 0, 0])
        self.tmux("kill-session", "-t", "kovan-garden")
        self.task(ids[0], "unknown", why="ended")
        self.task(ids[3], "working", wait=12)

    def record(self, note, *said):
        """What she has in her own record: (who, text), oldest first."""
        place = self.tmp / ".claude" / "projects" / "talk"
        place.mkdir(parents=True, exist_ok=True)
        rows = [{"type": "user", "origin": {"kind": "human"}, "message": {"content": text}} if who == "me" else
                {"type": "assistant", "message": {"content": [{"type": "text", "text": text} if who == "agent" else
                                                              {"type": "tool_use", "id": "t", "name": "Bash", "input": {"command": text}}]}}
                for who, text in said]
        now = time.strftime("%Y-%m-%dT%H:%M:%S.500Z", time.gmtime(time.time() + 1))
        text = "".join(json.dumps({**row, "timestamp": now, "cwd": str(self.garden)}) + "\n" for row in rows)
        (place / f"{note['sessionId']}.jsonl").write_text(text)

    def test_the_agent_of_a_task_gets_the_next_one_until_a_person_speaks_to_her(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        first = self.new("One.")[1]["task"]["id"]
        process = self.task(first, "working", wait=12)["agent"]["process"]
        self.note = self.tmp / ".claude" / "sessions" / f"{process.split('.')[0]}.json"

        def rests(*said):
            self.record(json.loads(self.note.read_text()), *said)
            self.change(status="idle", statusUpdatedAt=int(time.time() * 1000) + 1)
        rests(("me", "One."), ("agent", "Done with one."))
        self.assertEqual(self.task(first, "done")["result"], "Done with one.")
        second = self.new("Two.")[1]["task"]["id"]
        self.assertEqual(self.task(second, "working")["agent"]["process"], process)
        rests(("me", "One."), ("agent", "Done with one."), ("me", "Two."), ("agent", "Two is done."))
        self.assertEqual(self.task(second, "done")["result"], "Two is done.")
        rests(("me", "Two."), ("agent", "Two is done."), ("me", "Look at the old files."), ("agent", "Shall I delete them?"))
        third = self.new("Three.")[1]["task"]["id"]
        self.assertNotEqual(self.task(third, "working", wait=12)["agent"]["process"], process)
        self.assertEqual(len(self.sessions()), 2)

    def test_a_turn_that_no_status_has_noticed(self):
        """Some milliseconds long: her note says only when the text came."""
        who = self.worker()
        id = self.new(agent=who)[1]["task"]["id"]
        self.task(id, "working")
        typed = self.tasks.book.tasks()[0]["typed_ms"]
        self.change(status="idle", statusUpdatedAt=typed - 330, promptedAt=typed - 1)
        time.sleep(1)
        self.assertEqual(self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"][0]["state"], "working", "that was the text before")
        self.record(json.loads(self.note.read_text()), ("me", "Run the tests."), ("agent", "All green."))
        self.change(promptedAt=typed + 117)
        self.assertEqual(self.task(id, "done")["result"], "All green.")

    def test_an_agent_of_the_person_is_left_alone(self):
        """She rests in this very folder. Perhaps she has just asked something in plain words."""
        self.worker()
        self.starter()
        id = self.new()[1]["task"]["id"]
        self.assertEqual(self.task(id, "working", wait=12)["agent"]["name"], "kovan-garden")
        self.assertEqual(self.log(), b"")

    def test_those_that_only_rest_have_a_limit_too(self):
        self.addCleanup(setattr, tasks, "STARTED_MAX", tasks.STARTED_MAX)
        tasks.STARTED_MAX = 1
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        first = self.new("One.")[1]["task"]["id"]
        self.task(first, "working", wait=12)
        self.task(self.new("Two.")[1]["task"]["id"], "waiting", why="full")

    def test_a_home_with_a_blank(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()
        place = self.tmp / "Ada Lovelace; touch oops"
        place.mkdir()
        (self.tmp / "claude").rename(place / "claude")
        self.tasks.claude = str(place / "claude")
        self.task(self.new()[1]["task"]["id"], "working", wait=12)
        self.assertFalse((self.garden / "oops").exists())

    def test_what_is_no_project(self):
        self.pane("other", "exec cat")
        project = self.known()
        no = (409, {"version": 2, "error": "no_project"})
        self.assertEqual(self.new(project="0" * 16), no)
        tasks.KNOWN_S = 60   # the list is some seconds old
        self.assertEqual(len(self.phone.ask("GET", "/v2/projects")[1]["data"]["projects"]), 1)
        self.garden.rename(self.tmp / "moved")
        self.assertEqual(self.new(project=project), no)
        self.garden.touch()   # a file in the place of the folder
        self.assertEqual(self.new(project=project), no)
        for body in ({"id": "x"}, {"project": "../../etc"}, {"text": ""}, {"text": "a\x1b"}, {"agent": "x"}, {"agent": {"pin": "x"}}):
            sent = {"id": str(uuid.uuid4()), "project": project, "text": "x", "agent": None, **body}
            self.assertEqual(self.phone.ask("POST", "/v2/tasks", sent)[0], 400, body)
        self.assertEqual(self.new(project=project, headers={})[0], 401)
        for path in ("/v2/projects", "/v2/tasks"):
            self.assertEqual(self.phone.ask("GET", path, headers={})[0], 401)
        self.assertEqual(self.tasks.book.tasks(), [])

    def test_the_list_of_projects(self):
        self.worker()
        letters = self.tmp.resolve() / "letters"
        letters.mkdir()
        self.known(letters)
        found = self.phone.ask("GET", "/v2/projects")[1]["data"]["projects"]
        want = json.loads((V2 / "projects.json").read_text())["reply"]["body"]["data"]["projects"][0]
        self.assertEqual({p["name"]: p["agents"] for p in found}, {"garden": 1, "letters": 0})
        self.assertEqual(set(found[0]), set(want))
        listed = self.phone.ask("GET", f"/v2/tasks?project={tasks.project_id(str(letters))}")[1]["data"]["tasks"]
        self.assertEqual(listed, [])


@unittest.skipUnless(test_say.CLAUDE, "NOT RUN: no Claude Code here (CLAUDE_BIN)")
class WithClaudeCode(test_say.ClaudeCode):
    for name in dir(test_say.ClaudeCode):
        if name.startswith("test_"):
            locals()[name] = None
    del name

    def test_a_whole_task(self):
        for name, value in (("TEMPORARY", ()), ("PACE_S", 0.3), ("KNOWN_S", 0)):
            self.addCleanup(setattr, tasks, name, getattr(tasks, name))
            setattr(tasks, name, value)
        who, work = self.start()
        if self.asks_first():
            self.tmux("send-keys", "-t", "work", "Escape")
            self.until("idle")

        def new(text):
            return self.phone.ask("POST", "/v2/tasks", {
                "id": str(uuid.uuid4()).upper(), "project": tasks.project_id(str(work)), "text": text,
                "agent": {"pin": who[0], "process": who[1]}})[1]["task"]["id"]

        def comes(id, state, wait=20):
            end, found = time.monotonic() + wait, None
            while time.monotonic() < end:
                found = next(t for t in self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"] if t["id"] == id)
                if found["state"] == state:
                    return found
                time.sleep(0.1)
            self.fail(f"{found}\n{self.tmux('capture-pane', '-p', '-t', 'work')}")
        first, second = new("Say hello."), new("Say it again.")
        self.assertEqual((comes(first, "done")["result"], comes(second, "done")["result"]), ("Three tests pass.",) * 2)
        third = new("please ring")
        comes(third, "needs_you")
        self.assertFalse((work / "rung").exists())
        self.tmux("send-keys", "-t", "work", "Escape")
        comes(third, "done")
        items = [i for i in talk.page(*talk.record(self.who("work")[1]))["items"] if i["who"] == "me"]
        self.assertEqual([i["text"] for i in items], ["Say hello.", "Say it again.", "please ring"])
        self.tmux("send-keys", "-t", "work", "-l", "/compact")   # the talk goes on, only shorter
        time.sleep(0.5)
        fourth = new("Go on.")
        time.sleep(1)
        self.tmux("send-keys", "-t", "work", "Enter")
        comes(fourth, "done", 40)
        self.tmux("send-keys", "-t", "work", "-l", "/clear")
        time.sleep(0.5)
        fifth = new("Do not come into the next talk.")
        time.sleep(1)
        self.tmux("send-keys", "-t", "work", "Enter")
        self.assertEqual([comes(fifth, "unknown")[k] for k in ("why", "typed")], ["cleared", False])
        sixth = new("please ring")   # she asks, and her talk is begun anew instead of an answer
        comes(sixth, "needs_you")
        self.tmux("send-keys", "-t", "work", "Escape")
        self.tmux("send-keys", "-t", "work", "-l", "/clear")
        time.sleep(0.3)
        self.tmux("send-keys", "-t", "work", "Enter")
        self.assertEqual([comes(sixth, "unknown")[k] for k in ("why", "typed")], ["cleared", True])
        self.assertNotIn("next talk", "".join(f.read_text() for f in (self.tmp / ".claude" / "projects").glob("*/*.jsonl")))

    def test_she_is_started_for_a_task(self):
        """In a folder that she knows, and in one that nobody has opened: there she asks, and nobody answers for a person."""
        for name, value in (("TEMPORARY", ()), ("PACE_S", 0.3), ("KNOWN_S", 0)):
            self.addCleanup(setattr, tasks, name, getattr(tasks, name))
            setattr(tasks, name, value)
        api = ThreadingHTTPServer(("127.0.0.1", 0), test_say.Api)
        threading.Thread(target=api.serve_forever, daemon=True).start()
        self.addCleanup(api.server_close)
        self.addCleanup(api.shutdown)
        home, key = self.tmp.resolve(), "none-" + "0" * 40
        folders = [home / "known", home / "never"]
        for folder in folders:
            folder.mkdir()
            place = self.tmp / ".claude" / "projects" / folder.name
            place.mkdir(parents=True)
            (place / "a.jsonl").write_text(json.dumps({"cwd": str(folder)}) + "\n")
        (self.tmp / ".claude.json").write_text(json.dumps({
            "hasCompletedOnboarding": True, "theme": "dark", "customApiKeyResponses": {"approved": [key[-20:]], "rejected": []},
            "projects": {str(folders[0]): {"hasTrustDialogAccepted": True, "hasCompletedProjectOnboarding": True}}}))
        self.pane("other", "exec cat")
        for name, value in {"HOME": home, "ANTHROPIC_API_KEY": key, "ANTHROPIC_BASE_URL": f"http://127.0.0.1:{api.server_port}",
                            "DISABLE_AUTOUPDATER": 1, "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC": 1}.items():
            self.tmux("set-environment", "-g", name, str(value))
        self.server.tasks.claude = os.path.realpath(test_say.CLAUDE)
        ids = [self.phone.ask("POST", "/v2/tasks", {"id": str(uuid.uuid4()).upper(), "project": tasks.project_id(str(folder)),
                                                    "text": "Say hello.", "agent": None})[1]["task"]["id"] for folder in folders]

        def now(id):
            return next(t for t in self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"] if t["id"] == id)
        end, closed = time.monotonic() + 25, False
        while time.monotonic() < end and (now(ids[0])["state"] != "done" or now(ids[1])["why"] != "trust"):
            if now(ids[0])["why"] == "trust" and not closed:   # some versions begin with a question about their own settings
                closed = True
                time.sleep(1)
                self.tmux("send-keys", "-t", "=kovan-known:", "Escape")
            time.sleep(0.2)
        first, second = now(ids[0]), now(ids[1])
        self.assertEqual((first["state"], first["result"], first["agent"]["name"]), ("done", "Three tests pass.", "kovan-known"))
        self.assertEqual((second["state"], second["why"]), ("waiting", "trust"))
        self.assertIn("trust", self.tmux("capture-pane", "-p", "-t", "=kovan-never:"))


if __name__ == "__main__":
    unittest.main()
