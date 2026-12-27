"""Files that go with a task. It may wait for hours, so its files have to stay as long. Then Claude Code herself."""

import contextlib
import io
import json
import secrets
import sys
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_files  # noqa: E402
import test_say  # noqa: E402
import test_tasks  # noqa: E402
from kovan_app import cli, files, say, tasks  # noqa: E402
from test_agents import without_tests  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"
WAITS = (503, {"version": 2, "error": "busy"})


class Given(test_tasks.Given):
    locals().update(without_tests(test_tasks.Given))
    put = test_files.Sent.put
    here = test_files.Sent.here

    def setUp(self):
        super().setUp()
        self.files, self.folder = self.server.RequestHandlerClass.files, self.tmp / "phones" / "files"
        self.addCleanup(setattr, files, "REST_S", files.REST_S)
        files.REST_S = 0

    def order(self, ids, text="Run the tests.", agent=None, id=None, **more):
        return self.phone.ask("POST", "/v2/tasks", {
            "id": id or str(uuid.uuid4()).upper(), "project": tasks.project_id(str(self.garden)), "text": text, "files": ids,
            "agent": agent and {"pin": agent[0], "process": agent[1]}, **more})

    def forget(self, id):
        return self.phone.ask("POST", "/v2/file/forget", {"id": id})

    def aged(self):
        """All files were used for the last time eight days ago."""
        with self.files._open() as data:
            for mine in data.values():
                for one in mine.values():
                    one["used_ms"] = one["typed_ms"] = self.files.clock() - 8 * 86_400_000

    def test_they_stay_while_it_waits_and_go_with_the_words(self):
        example = json.loads((V2 / "task-files.json").read_text())
        ids, id = example["request"]["body"]["files"], example["request"]["body"]["id"]
        self.assertTrue(self.phone.ask("GET", "/v2/file")[1]["with_tasks"])
        self.put(test_files.jpeg(), id=ids[0], name="page.jpg")
        self.put(b"The colours are green and blue.\n", id=ids[1], name="notes.txt")
        who = self.worker(status="busy")
        status, body = self.order([ids[0].lower(), ids[1]], id=id, agent=who)
        self.assertEqual((status, set(body["task"]), body["task"]["files"]),
                         (200, set(example["reply"]["body"]["task"]), example["reply"]["body"]["task"]["files"]))
        self.aged()
        self.files.sweep(now=True)
        self.addCleanup(setattr, files, "ROOM", files.ROOM)
        files.ROOM = 1_000
        self.assertEqual(self.put(b"x" * 990)[0], 507, "a new one does not take their place")
        self.assertEqual([self.forget(i) for i in ids], [WAITS] * 2)
        self.assertEqual((len(self.here()), self.log()), (2, b""))
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
        self.task(id, "working")
        self.assertRegex(self.log().decode(), rf'^\x1b\[200~@"{self.folder}/[0-9a-f]{{16}}\.jpg" @"{self.folder}/[0-9a-f]{{16}}\.txt"\n'
                                              r'Run the tests\.\x1b\[201~\r$')
        self.aged()
        self.files.sweep(now=True)
        self.assertEqual(self.here(), [], "a task that has begun does not keep them any more")
        self.assertEqual(self.order(ids, id=id, agent=who)[1]["task"]["files"], body["task"]["files"], "and is still the same one")

    def test_her_words_are_found_behind_the_files(self):
        id, who = str(uuid.uuid4()), self.worker()
        self.put(id=id)
        task = self.order([id], agent=who)[1]["task"]["id"]
        self.task(task, "working")
        self.record(json.loads(self.note.read_text()), ("me", self.log().decode()[6:-7]), ("agent", "A small picture."))
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000) + 1)
        self.assertEqual(self.task(task, "done")["result"], "A small picture.")
        self.assertTrue(self.tasks._only_tasks(who[1]), "the words with their files came from a task")

    def test_what_is_no_order(self):
        id, task, who = str(uuid.uuid4()), str(uuid.uuid4()).upper(), self.worker(status="busy")
        for ids in ([str(uuid.uuid4())], [id, str(uuid.uuid4())]):
            self.assertEqual(self.order(ids, agent=who), (409, {"version": 2, "error": "no_file"}))
            self.put(id=id)
        for ids in ([id, id.upper()], [id] * 5, id, [7]):
            self.assertEqual(self.order(ids, agent=who)[0], 400)
        self.assertEqual(self.tasks.listed(None), [])
        self.assertNotIn("files", self.order([], agent=who)[1]["task"])
        self.assertEqual(self.order([id], id=task, agent=who)[0], 200)
        self.assertEqual(self.order([], id=task, agent=who)[0], 400, "the same id without the file")

    def test_a_file_that_somebody_took_away(self):
        """Nothing is typed: without it the words would be another order."""
        id, who = str(uuid.uuid4()), self.worker(status="busy")
        self.put(id=id)
        task = self.order([id], agent=who)[1]["task"]["id"]
        next(self.folder.iterdir()).unlink()
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
        self.assertEqual((self.task(task, "unknown")["why"], self.log()), ("no_file", b""))

    def test_one_that_goes_right_before_the_first_key(self):
        id, who, real = str(uuid.uuid4()), self.worker(), say.Speaker.say
        self.put(id=id)
        self.addCleanup(setattr, say.Speaker, "say", real)

        def late(its, text, begin):
            next(self.folder.iterdir()).unlink()
            return real(its, text, begin)
        say.Speaker.say = late
        task = self.order([id], agent=who)[1]["task"]["id"]
        self.assertEqual((self.task(task, "unknown")["why"], self.log()), ("no_file", b""))

    def test_a_phone_that_is_taken_off_the_list_takes_both_along(self):
        id, who = str(uuid.uuid4()), self.worker(status="busy")
        self.put(id=id)
        self.assertEqual(self.order([id], agent=who)[0], 200)
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store.dir), "revoke", self.phone.id]), 0)
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
        end = time.monotonic() + 8
        while self.tasks.listed(None) and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual((self.tasks.listed(None), self.here(), self.log()), ([], [], b""))

    def test_a_phone_that_goes_between_the_look_and_the_first_key(self):
        id, who, real = str(uuid.uuid4()), self.worker(), say.Speaker.say
        self.put(id=id)
        self.addCleanup(setattr, say.Speaker, "say", real)

        def late(its, text, begin):
            with contextlib.redirect_stdout(io.StringIO()):
                cli.main(["--state-dir", str(self.store.dir), "revoke", self.phone.id])
            return real(its, text, begin)
        say.Speaker.say = late
        self.assertEqual(self.order([id], agent=who)[0], 200)
        end = time.monotonic() + 8
        while self.tasks.listed(None) and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual((self.tasks.listed(None), self.log()), ([], b""))

    def test_forget_between_the_first_lookup_and_the_write(self):
        self.tasks.close()
        project, other = self.known(), self.paired()
        id, file = (str(uuid.uuid4()).upper() for _ in range(2))
        self.assertEqual(self.put(id=file)[0], 200)

        class DuringHold(files.Files):
            @contextlib.contextmanager
            def held_for(inner, phone, ids):
                with super().held_for(phone, ids):
                    # The first request arrives while its retry has the files. A second phone forgets the finished task.
                    self.assertEqual(self.order(ids, id=id)[0], 200)
                    self.assertTrue(self.tasks.book.change(id, ("waiting",), state="done", why=None))
                    self.assertEqual(other.ask("POST", "/v2/tasks/forget", {"id": id})[0], 200)
                    yield

        folder = self.store.dir
        retry = tasks.Tasks(folder, self.store.clock, self.kovan, self.store, say.Turns(), DuringHold(folder, self.store.clock))
        retry.claude = self.tasks.claude
        answer = retry.add(self.phone.id, id, project, "Run the tests.", None, [file])
        self.assertEqual((answer["state"], answer.get("forgotten")), ("done", True))
        self.assertEqual(self.tasks.book.tasks(), [])

    def test_a_dropped_task_lets_them_go(self):
        id = str(uuid.uuid4())
        self.put(id=id)
        task = self.order([id], agent=self.worker(status="busy"))[1]["task"]["id"]
        self.assertEqual(self.forget(id), WAITS)
        self.assertEqual(self.ends("drop", task)[1]["result"], "dropped")
        # A look whether the agent rests holds the files for its moment, and it may be on its way when the task is dropped.
        end = time.monotonic() + 10
        while (answer := self.forget(id)) == WAITS and time.monotonic() < end:
            time.sleep(0.1)
        self.assertEqual((answer, self.here()), ((200, {"version": 2, "result": "forgotten"}), []))


class WithClaudeCode(test_say.ClaudeCode):
    locals().update(without_tests(test_say.ClaudeCode))
    put = test_files.Sent.put

    def test_she_has_the_file_of_a_task_in_front_of_her(self):
        for name, value in (("TEMPORARY", ()), ("PACE_S", 0.3), ("KNOWN_S", 0)):
            self.addCleanup(setattr, tasks, name, getattr(tasks, name))
            setattr(tasks, name, value)
        heard, post = [], test_say.Api.do_POST

        def do_post(api):
            raw = api.rfile.read(int(api.headers["Content-Length"]))
            said = json.loads(raw or b"{}")
            if said.get("tools") and "count_tokens" not in api.path:
                heard.append(json.dumps(said["messages"]))
            api.rfile = io.BytesIO(raw)
            post(api)
        test_say.Api.do_POST = do_post
        self.addCleanup(setattr, test_say.Api, "do_POST", post)
        who, work = self.start()
        if self.asks_first():
            self.tmux("send-keys", "-t", "work", "Escape")
            self.until("idle")
        word, id, task = secrets.token_hex(8), str(uuid.uuid4()), str(uuid.uuid4()).upper()
        self.assertEqual(self.put(f"the word is {word}\n".encode(), name="word.txt", id=id)[0], 200)
        self.assertEqual(self.phone.ask("POST", "/v2/tasks", {
            "id": task, "project": tasks.project_id(str(work)), "text": "Say the word.", "files": [id],
            "agent": {"pin": who[0], "process": who[1]}})[0], 200)
        end, found = time.monotonic() + 30, {}
        while time.monotonic() < end and found.get("state") != "done":
            found = next(t for t in self.phone.ask("GET", "/v2/tasks")[1]["data"]["tasks"] if t["id"] == task)
            time.sleep(0.1)
        self.assertEqual((found["state"], found["result"], found["files"]), ("done", "Three tests pass.", [{"name": "word.txt", "kind": "text"}]))
        self.assertIn(word, heard[-1])


if __name__ == "__main__":
    unittest.main()
