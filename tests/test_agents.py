"""A new agent for the person, and the end of one. On a real KOVAN: with a stand-in, then with Claude Code herself."""

import json
import os
import signal
import subprocess
import sys
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_say  # noqa: E402
import test_tasks  # noqa: E402
from kovan_app import kovan as host  # noqa: E402
from kovan_app import say, tasks  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"


def without_tests(base):
    return {name: None for name in dir(base) if name.startswith("test_")}


class New(test_tasks.Given):
    locals().update(without_tests(test_tasks.Given))

    def start_one(self, id=None, project=None, phone=None, **headers):
        body = {"id": id or str(uuid.uuid4()), "project": project or tasks.project_id(str(self.garden))}
        return (phone or self.phone).ask("POST", "/v2/agents/new", body, **headers)

    def named(self, id):
        """As a phone does it: a busy computer may not name her at once, so the same id asks again."""
        for _ in range(10):
            status, body = self.start_one(id)
            if status != 200 or body["agent"]:
                break
        return status, body

    def sessions(self):
        return [s.split(" ")[0] for s in super().sessions()]

    def ready(self):
        self.pane("other", "exec cat")
        self.known()
        self.starter()

    def test_she_runs_in_the_folder_and_is_named(self):
        self.ready()
        id = str(uuid.uuid4())
        status, body = self.named(id)
        example = json.loads((V2 / "agent-new.json").read_text())["reply"]
        self.assertEqual((status, set(body), set(body["agent"])), (example["status"], set(example["body"]), set(example["body"]["agent"])))
        self.assertEqual((body["agent"]["name"], self.sessions()), ("kovan-garden", ["kovan-garden"]))
        self.assertEqual((body["agent"]["pin"], body["agent"]["process"]), self.who("kovan-garden"))
        self.assertEqual(self.tmux("display-message", "-p", "-t", "kovan-garden", "#{pane_current_path}"), str(self.garden))
        self.assertEqual(self.named(id.upper())[1], body, "the same id is the same agent")
        self.assertEqual(self.sessions(), ["kovan-garden"])
        self.assertEqual(self.start_one(id, project="0" * 16)[0], 400)

    def test_a_host_that_fell_in_between_starts_no_second_one(self):
        self.ready()
        id, launch = str(uuid.uuid4()), tasks.Tasks._launch
        self.addCleanup(setattr, tasks.Tasks, "_launch", launch)

        def falls(its, folder):
            launch(its, folder)
            raise SystemExit   # the word stands in the book, and nobody has written down which pane it is
        tasks.Tasks._launch = falls
        with self.assertRaises(SystemExit):
            self.tasks.new_agent(self.phone.id, id.upper(), tasks.project_id(str(self.garden)))
        tasks.Tasks._launch = launch
        self.assertEqual(self.start_one(id), (200, {"version": 2, "agent": None}))
        self.assertEqual(self.sessions(), ["kovan-garden"])

    def test_a_computer_that_cannot_name_her_does_not_say_that_it_failed(self):
        self.ready()
        id, panes = str(uuid.uuid4()), host.Kovan.panes
        self.addCleanup(setattr, host.Kovan, "panes", panes)

        def busy(its):
            raise host.KovanError("kovan took too long")
        host.Kovan.panes = busy
        self.assertEqual(self.start_one(id), (200, {"version": 2, "agent": None}))
        host.Kovan.panes = panes
        self.assertEqual(self.named(id)[1]["agent"]["name"], "kovan-garden", "and the same id names her later")
        self.assertEqual(self.sessions(), ["kovan-garden"])

    def test_no_task_goes_to_her_by_itself(self):
        self.ready()
        hers = self.named(str(uuid.uuid4()))[1]["agent"]
        id = self.new()[1]["task"]["id"]
        self.assertNotEqual(self.task(id, "working", wait=12)["agent"]["process"], hers["process"])

    def test_eight_and_not_nine(self):
        self.addCleanup(setattr, tasks, "STARTED_MAX", tasks.STARTED_MAX)
        tasks.STARTED_MAX = 3
        self.ready()
        self.task(self.new()[1]["task"]["id"], "working", wait=12)   # one of a task counts as well
        ids = [str(uuid.uuid4()) for _ in range(2)]
        for id in ids:
            self.assertEqual(self.start_one(id)[0], 200)
        self.assertEqual(self.start_one(), (409, {"version": 2, "error": "too_many"}))
        self.assertEqual(self.start_one(ids[0])[0], 200, "she is there already")
        self.assertEqual(len(self.sessions()), 3)
        self.tmux("kill-session", "-t", "kovan-garden-2")
        self.assertEqual(self.start_one()[0], 200, "a place is free, however she has ended")

    def test_a_computer_without_claude_code(self):
        self.ready()
        id = str(uuid.uuid4())
        there = self.start_one(id)
        self.assertEqual(there[0], 200)
        self.tasks.claude = None
        no = (409, {"version": 2, "error": "no_claude"})
        self.assertEqual((self.start_one(), self.new()), (no, no))
        self.assertEqual(self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"], [], "nothing waits for what cannot come")
        self.assertEqual(self.start_one(id)[0], 200, "she was started when there was one")
        self.assertEqual(len(self.sessions()), 1)
        self.assertEqual(self.new(agent=[there[1]["agent"][k] for k in ("pin", "process")])[0], 200, "a task for one who is there")

    def test_those_that_are_just_being_started_count(self):
        now = 1_000_000
        data = {"started": [], "opened": [{"server": "1.2", "pane": pane, "at_ms": now - age} for pane, age in (
            ("%1", 99_999), ("%2", 0), (None, 500), (None, tasks.BEGINNING_MS))] + [{"server": "3.4", "pane": None, "at_ms": now}]}
        self.assertEqual(tasks.running(data, "1.2", {"%1"}, now), 2)

    def test_what_starts_nobody(self):
        self.ready()
        old = type(self.phone)(self.tmp, self.server.server_address, self.phone.fingerprint)
        self.assertEqual(self.start_one(phone=old)[0], 401)
        self.assertEqual(self.start_one(project="0" * 16), (409, {"version": 2, "error": "no_project"}))
        for body in ({}, {"id": "x", "project": "y"}, {"id": str(uuid.uuid4()), "project": 5}):
            self.assertEqual(self.phone.ask("POST", "/v2/agents/new", body)[0], 400, body)
        self.phone.ask("GET", "/v2/projects")
        self.server.RequestHandlerClass.gate.started -= 60_000   # the host runs for a while already
        self.phone.ahead = -3_000   # it was long on its way
        self.assertEqual(self.start_one(), (409, {"version": 2, "error": "not_ready", "why": "late"}))
        self.assertEqual(self.sessions(), [])


class Closed(test_say.Stopped):
    locals().update(without_tests(test_say.Stopped))
    CLOSED = (200, {"version": 2, "result": "closed"})

    def close(self, who, moment=None, id=None, phone=None, **more):
        """Without a moment: that of now, as a phone that has just looked."""
        body = {"id": id or str(uuid.uuid4()), "pin": who[0], "process": who[1], "moment": moment or host.moment(who[1]) or "0" * 16, **more}
        return (phone or self.phone).ask("POST", "/v2/agents/close", body)

    def reach(self, name="work"):
        sessions = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]
        return next(s for s in sessions if s["session"] == name)["panes"][0]["reach"]

    def runs(self, who):
        return host.lives(who[1])

    def stays(self, who, answer, why):
        self.refused_with(answer, why)
        self.assertTrue(self.runs(who), why)

    def test_that_very_process_ends_and_no_key_is_typed(self):
        self.pane("other", "exec cat")
        who, id = self.agent(), str(uuid.uuid4())
        self.change(cwd=str(self.tmp / "garden"), statusUpdatedAt=1)
        reach, other = self.reach(), self.reach("other")
        self.assertEqual((reach["closes"], reach["background"], reach["folder"], reach["moment"]), (True, False, "~/garden", host.moment(who[1])))
        self.assertEqual((other["closes"], other["background"], other["folder"], other["moment"]), (False, False, None, None))
        self.assertEqual(self.close(who, reach["moment"], id=id), self.CLOSED)
        self.assertFalse(self.runs(who))
        self.assertEqual(self.close(who, reach["moment"], id=id), self.CLOSED, "the same id again")
        self.assertEqual(self.close(who, "7" * 16, id=id)[0], 400, "the same id for another moment")
        self.assertEqual(self.close(who), (409, {"version": 2, "error": "changed"}), "her window is gone with her")
        self.assertEqual(self.log(), b"")

    def test_only_what_the_person_saw(self):
        """At rest, while she has meanwhile: begun to work, asked something, started a program, or worked and said new words. A
        turn of some milliseconds shows in promptedAt alone."""
        self.pane("other", "exec cat")
        who = self.agent()
        self.change(status="idle", statusUpdatedAt=1000, promptedAt=900)
        saw = self.reach()["moment"]
        self.change(promptedAt=1500)
        self.stays(who, self.close(who, saw), "over")
        for status, since in (("busy", 2000), ("waiting", 3000), ("shell", 4000), ("idle", 5000)):
            self.change(status=status, statusUpdatedAt=since)
            self.assertEqual(self.reach()["background"], status == "shell")
            self.stays(who, self.close(who, saw), "over")
        self.change(status="busy", statusUpdatedAt=6000)
        saw = self.reach()["moment"]
        self.server.RequestHandlerClass.gate.started -= 60_000   # the host runs for a while already
        self.phone.ahead = -3_000
        self.stays(who, self.close(who, saw), "late")
        self.phone.ahead = 0
        self.assertEqual(self.close(who, saw), self.CLOSED)

    def test_who_does_not_say_what_she_does_is_not_closed(self):
        self.pane("other", "exec cat")
        who = self.agent()
        self.change(statusUpdatedAt=1)
        saw = self.reach()["moment"]
        for change in ({"status": None}, {"status": "idle", "statusUpdatedAt": "1"}):
            self.change(**change)
            self.assertEqual((self.reach()["closes"], self.reach()["moment"]), (False, None))
            self.assertEqual(self.close(who, saw)[0], 409)
            self.assertTrue(self.runs(who))

    def test_what_somebody_writes_at_the_computer_is_not_lost(self):
        self.pane("other", "exec cat")
        who = self.agent("home")
        self.change(statusUpdatedAt=1)
        self.stays(who, self.close(who), "draft")
        self.tmux("copy-mode", "-t", "work")
        self.stays(who, self.close(who), "scrolled")

    def test_a_word_that_comes_in_the_last_moment(self):
        """Behind the first look, and before the signal."""
        self.pane("other", "exec cat")
        who, real = self.agent(), say.Speaker.ends
        self.change(statusUpdatedAt=1)
        self.addCleanup(setattr, say.Speaker, "ends", real)
        looks = []

        def ends(its, seen, moment):
            real(its, seen, moment)
            looks.append(seen)
            if len(looks) == 1:
                self.change(status="busy", statusUpdatedAt=9000)
        say.Speaker.ends = ends
        self.stays(who, self.close(who), "over")
        self.assertEqual(len(looks), 1)

    def test_the_shell_behind_her_lives_on(self):
        shell = self.pane("work", "PS1='$ ' exec /bin/bash --norc --noprofile")
        folder = self.tmp / ".claude" / "sessions"
        folder.mkdir(parents=True)
        (self.tmp / "stand_in.py").write_text(test_say.STAND_IN)
        self.tmux("send-keys", "-t", "work", f"{sys.executable} -I {self.tmp}/stand_in.py good {folder}", "Enter")
        time.sleep(0.8)
        who = self.who("work")
        self.note = folder / f"{who[1].split('.')[0]}.json"
        self.note.write_text(json.dumps({**test_say.test_terminal.note(who[1], str(uuid.uuid4())), "statusUpdatedAt": 1}))
        self.assertEqual(self.close(who), self.CLOSED)
        time.sleep(0.3)
        self.assertEqual(self.who("work"), shell)
        self.assertEqual(self.log(), b"")
        self.assertFalse(self.reach()["closes"], "a plain shell")
        self.assertEqual(self.close(shell)[0], 409)
        self.assertTrue(self.runs(shell))

    def test_who_does_not_end_is_not_called_closed(self):
        self.addCleanup(setattr, say, "ENDED_S", say.ENDED_S)
        say.ENDED_S = 0.4
        who, id = self.agent("stubborn"), str(uuid.uuid4())
        self.change(statusUpdatedAt=1)
        for _ in range(2):
            self.assertEqual(self.close(who, id=id), (200, {"version": 2, "result": "unknown"}))
        self.assertTrue(self.runs(who), "never by force")

    def test_another_process_with_her_number(self):
        self.pane("other", "exec cat")
        who = self.agent()
        self.change(statusUpdatedAt=1)
        pid, start = who[1].split(".")
        other = f"{pid}.{int(start) + 1}"
        self.assertFalse(host.lives(other))
        with self.assertRaises(host.Ended):
            host.ask_to_end(other)
        self.assertEqual(self.close((who[0], other)), (409, {"version": 2, "error": "agent_ended"}))
        self.assertTrue(self.runs(who))
        child = subprocess.Popen(["/bin/sleep", "30"])
        self.addCleanup(child.wait)
        self.addCleanup(child.kill)
        its = ".".join(map(str, host.ask.family(child.pid)[0]))
        self.assertTrue(host.lives(its))
        os.kill(child.pid, signal.SIGKILL)
        time.sleep(0.2)
        self.assertFalse(host.lives(its), "it has ended and waits for its parent")

    def test_who_may_not_type_may_not_close(self):
        who = self.agent()
        self.change(statusUpdatedAt=1)
        self.tmux("split-window", "-d", "-t", "work", "cat")
        self.assertFalse(self.reach()["closes"])
        self.assertEqual(self.close(who)[0], 409)
        stranger = type(self.phone)(self.tmp, self.server.server_address, self.phone.fingerprint)
        self.assertEqual(self.close(who, phone=stranger)[0], 401)
        self.assertEqual(self.phone.ask("POST", "/v2/agents/close", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1]})[0], 400, "no moment named")
        self.assertTrue(self.runs(who))


class WithClaudeCode(test_say.ClaudeCode):
    locals().update(without_tests(test_say.ClaudeCode))

    def test_she_ends_at_work_and_her_talk_is_whole(self):
        self.pane("other", "exec cat")
        who, work = self.start()
        if self.asks_first():
            self.tmux("send-keys", "-t", "work", "Escape")
            self.until("idle")

        def say_it(text):
            return self.phone.ask("POST", "/v2/say", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": text})[1]
        say_it("hello there")
        time.sleep(0.5)
        self.until("idle")
        say_it("please ring")
        self.until("waiting")
        reach = next(s for s in self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"] if s["session"] == "work")["panes"][0]["reach"]
        self.assertTrue(reach["closes"])
        self.assertEqual(self.phone.ask("POST", "/v2/agents/close", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1],
                                                                  "moment": reach["moment"]}), (200, {"version": 2, "result": "closed"}))
        self.assertFalse(host.lives(who[1]))
        self.assertFalse((work / "rung").exists(), "what she asked for did not happen")
        record = next((self.tmp / ".claude" / "projects").rglob("*.jsonl")).read_text()
        self.assertIn("hello there", record)
        for row in record.splitlines():
            json.loads(row)


if __name__ == "__main__":
    unittest.main()
