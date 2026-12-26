"""The talk from a record of Claude Code. The lines have the shape of real ones (Claude Code 2.1.356); the words are made up."""

import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
from kovan_app import talk  # noqa: E402

SESSION = "6f1c2d34-5b6a-4c7d-8e9f-0123456789ab"
HUMAN = {"kind": "human"}
V2 = Path(__file__).parent / "contract" / "v2"


class Record:
    def __init__(self, path):
        self.path, self.n = path, 0
        path.touch()

    def line(self, **row):
        self.n += 1
        row = {"parentUuid": None, "isSidechain": False, "timestamp": f"2026-12-23T08:00:{self.n % 60:02}.500Z", **row}
        with open(self.path, "a") as file:
            file.write(json.dumps(row) + "\n")

    def me(self, text, **more):
        self.line(**{"type": "user", "origin": HUMAN, "promptSource": "typed", "message": {"role": "user", "content": text}, **more})

    def she(self, *blocks, **more):
        self.line(**{"type": "assistant", "message": {"role": "assistant", "model": "claude", "content": list(blocks)}, **more})

    def says(self, text, **more):
        self.she({"type": "text", "text": text}, **more)

    def calls(self, name, id, **given):
        self.she({"type": "tool_use", "id": id, "name": name, "input": given})

    def answer(self, id, error=False, **more):
        self.line(type="user", message={"content": [{"type": "tool_result", "tool_use_id": id, "content": "out", "is_error": error}]}, **more)


class Talk(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.home = Path(holder.name)
        self.path = self.home / f"{SESSION}.jsonl"
        self.r = Record(self.path)

    def page(self, **more):
        return talk.page(self.path, SESSION, **more)

    def words(self, page):
        return [i.get("text") or i["work"]["steps"] for i in page["items"]]

    def test_another_record_in_the_place_of_this_one_is_another_talk(self):
        """A file that is deleted and made anew can have the number of the old one, on Linux at once. Written over in place it
        has it for certain."""
        for n in range(3):
            self.r.me(f"old {n}")
        old = self.page()
        inode = self.path.stat().st_ino
        self.path.write_text("")
        again = Record(self.path)
        for n in range(5):
            again.me(f"new {n}", uuid="another first line")
        self.assertEqual(self.path.stat().st_ino, inode)
        new = self.page()
        self.assertNotEqual(new["source"], old["source"])
        with self.assertRaises(talk.Changed):
            self.page(after=old["cursor"])

    def test_a_talk_keeps_its_name_while_it_grows(self):
        self.path.write_text('{"type": "user", "half of the first line')
        self.page()
        self.path.write_text("")
        self.r.me("x" * 200_000)   # a first line that is longer than what is looked at
        source = self.page()["source"]
        for n in range(3):
            self.r.says(f"more {n}")
            self.assertEqual(self.page()["source"], source)

    def test_what_was_said_and_done(self):
        r = self.r
        r.me("Testleri çalıştır.\nSonra özetle.")
        r.she({"type": "thinking", "thinking": "secret thought", "signature": "x"})
        r.says("Bakıyorum.")
        r.calls("Read", "a", file_path="/w/Hive.swift")
        r.answer("a")
        r.calls("Read", "b", file_path="/w/Hive.swift")
        r.calls("Edit", "c", file_path="/w/Bee.swift", old_string="secret", new_string="x")
        r.answer("c")
        r.calls("Bash", "d", command="swift test\nrm x", description="Run the tests")
        r.answer("d", error=True)
        r.calls("Bash", "e", command="  swift build\nsecond line")
        r.calls("Grep", "f", pattern="needle")
        r.says("110 test geçti.")
        p = self.page()
        self.assertEqual([i["who"] for i in p["items"]], ["me", "agent", "agent", "agent"])
        self.assertEqual(self.words(p)[0], "Testleri çalıştır.\nSonra özetle.")
        self.assertEqual(p["items"][2]["work"], {
            "read": 1, "edited": 1, "ran": 2, "other": 1, "failed": 1, "refused": 0, "steps": [
                {"tool": "Read", "title": "Hive.swift", "ok": True}, {"tool": "Read", "title": "Hive.swift", "ok": None},
                {"tool": "Edit", "title": "Bee.swift", "ok": True}, {"tool": "Bash", "title": "Run the tests", "ok": False},
                {"tool": "Bash", "title": "swift build", "ok": None}, {"tool": "Grep", "title": "needle", "ok": None}]})
        self.assertEqual((p["more"], p["doing"], p["items"][3]["cut"]), (False, None, False))
        self.assertEqual(p["items"][0]["at_ms"], 1798012801500)
        self.assertNotIn("secret", json.dumps(p))
        self.assertEqual(self.page(before=p["items"][3]["id"])["items"], p["items"][:3], "the work before a text is complete")

    def test_what_was_refused_has_not_run(self):
        """The marks as Claude Code 2.1.356 writes them: a No of the phone comes through a hook, one at the computer from the person."""
        phone = {"toolDenialKind": "permission-rule", "permissionDecision": {"decision": "reject", "source": "hook"}}
        desk = {"toolDenialKind": "user-rejected", "toolDenialBeforeRun": True, "toolDenialByPerson": True}
        r = self.r
        for id, tool, given, mark in (("a", "Bash", {"command": "touch rung"}, phone), ("b", "Edit", {"file_path": "/w/Bee.swift"}, desk),
                                      ("c", "Bash", {"command": "swift test"}, None), ("d", "Read", {"file_path": "/w/Hive.swift"}, phone),
                                      ("e", "WebFetch", {"url": "https://example.org"}, desk)):
            r.calls(tool, id, **given)
            r.answer(id, error=True, **(mark or {}))
        r.calls("Edit", "f", file_path="/w/Bee.swift")
        r.answer("f")
        work = self.page()["doing"]
        self.assertEqual({k: v for k, v in work.items() if k != "steps"}, {"read": 0, "edited": 1, "ran": 1, "other": 0, "failed": 5, "refused": 4})
        self.assertEqual([s.get("refused") for s in work["steps"]], [True, True, None, True, True, None])

    def test_each_kind_that_comes_before_a_step(self):
        for n, kind in enumerate(("permission-rule", "automode-blocked", "automode-unavailable")):
            self.r.calls("Bash", str(n), command="make")
            self.r.answer(str(n), error=True, toolDenialKind=kind)
        self.r.calls("Bash", "new", command="make")
        self.r.answer("new", error=True, toolDenialKind="a word of tomorrow", toolDenialBeforeRun=True)
        work = self.page()["doing"]
        self.assertEqual((work["ran"], work["failed"], work["refused"]), (0, 4, 4))

    def test_what_is_not_marked_as_refused_has_failed(self):
        r = self.r
        marks = ({"toolDenialKind": "user-rejected"}, {"toolDenialKind": "user-rejected", "toolDenialBeforeRun": False},
                 {"toolDenialKind": "cancelled"}, {"toolDenialKind": "interrupted"}, {"toolDenialKind": "a word of tomorrow"},
                 {"toolDenialKind": "permission-rule", "toolDenialBeforeRun": False}, {"toolDenialKind": ""}, {"toolDenialKind": 1}, {})
        for n, mark in enumerate(marks):
            r.calls("Bash", str(n), command="sleep 9")
            r.answer(str(n), error=True, **mark)
        r.calls("Bash", "good", command="true")
        r.answer("good", toolDenialKind="permission-rule")
        work = self.page()["doing"]
        self.assertEqual((work["ran"], work["failed"], work["refused"]), (10, 9, 0))

    def test_only_a_person_is_me(self):
        r = self.r
        for text, more in (("<task-notification>x", {"origin": {"kind": "task-notification"}, "promptSource": "system"}),
                           ("meta", {"isMeta": True, "origin": None, "promptSource": None}),
                           ("summary", {"isCompactSummary": True, "origin": None, "promptSource": None}),
                           ("<command-name>/model", {"origin": None, "promptSource": None}),
                           ("[Request interrupted by user]", {"origin": None, "promptSource": None}),
                           ("side", {"isSidechain": True}), ("sent by a program", {"origin": None, "promptSource": "system"})):
            r.me(text, **more)
        r.says("by a helper", isSidechain=True)
        r.says("No response requested.", message={"model": "<synthetic>", "content": [{"type": "text", "text": "No response requested."}]})
        for n, kind in enumerate(("human", "task-notification")):
            r.line(type="attachment", attachment={"type": "queued_command", "prompt": f"while she works {n}", "origin": {"kind": kind}})
        r.me("<pasted_content id=\"1\">\nfrom elsewhere\n</pasted_content id=\"1\">\nwhat is this?")
        r.me([{"type": "text", "text": "look"}, {"type": "image", "source": {}}])
        r.me("an older Claude", origin=None, promptSource=None)
        self.assertEqual(self.words(self.page()), ["while she works 0", "from elsewhere\nwhat is this?", "look", "an older Claude"])

    def test_a_text_that_waits_in_her_queue_was_given(self):
        """The rows are those of Claude Code 2.1.354. A long text stands in its marks there."""
        since = talk.when({"timestamp": "2026-12-23T08:00:02.000Z"})
        self.assertFalse(talk.given(None, "hello", since), "nobody has said anything yet")
        self.r.line(type="queue-operation", operation="enqueue", content="from before")
        self.r.me('she read a file with "queue-operation" and "enqueue" and "in a file" in it')
        self.r.line(type="queue-operation", operation="enqueue", content='\n\n<pasted_content id="f1fc">\na long\n  word\n</pasted_content id="f1fc">\n')
        self.r.line(type="queue-operation", operation="dequeue")
        self.r.line(type="queue-operation", operation="enqueue", content="<task-notification>\n<summary>Background command 1 completed</summary>\n</task-notification>")
        for text, there in (("a long word", True), ("from before", False), ("in a file", False), ("another", False), ("a long", False),
                            ("1", False), ("no", False), ("completed", False)):
            self.assertEqual(talk.given(self.path, text, since), there, text)
        with open(self.path, "a") as file:
            file.write('{"type":"queue-operation","operation":"enqu')   # she is writing it: nobody knows
        self.assertFalse(talk.given(self.path, "a long word", since))
        self.assertIsNone(talk.queued(self.path))

    def test_what_she_has_not_read_yet(self):
        def after(*changes):
            for what, text in changes:
                self.r.line(type="queue-operation", operation=what, **({"content": text} if text else {}))
            return talk.queued(self.path)
        self.assertEqual(talk.queued(None), [])
        self.assertEqual(after(), [])
        self.assertEqual(after(("enqueue", "one"), ("enqueue", "two")), ["one", "two"])
        self.assertEqual(after(("dequeue", None)), ["two"])
        self.assertEqual(after(("enqueue", "three"), ("remove", "three")), ["two"])
        self.assertEqual(after(("popAll", "two")), [])
        self.assertIsNone(after(("shuffle", "a word of tomorrow")))

    def test_what_waits_far_back(self):
        """She reads large files behind it. A nought that is none would be worse than no number."""
        self.r.line(type="queue-operation", operation="enqueue", content="one")
        self.r.line(type="user", content="x" * (3 * talk.TAIL_MAX))
        self.r.line(type="queue-operation", operation="enqueue", content="two")
        self.r.line(type="user", content="x" * talk.TAIL_MAX)
        self.assertEqual(talk.queued(self.path), ["one", "two"])
        most, talk.QUEUE_MAX = talk.QUEUE_MAX, 2 * talk.TAIL_MAX
        self.addCleanup(setattr, talk, "QUEUE_MAX", most)
        self.assertEqual(talk.queued(self.path), ["two"], "a record that is cut in the middle of a line can be read")

    def test_how_many_of_them_somebody_has_written(self):
        """She is told by a notice of her own when a command behind her has ended. That is no message."""
        notice = "\n\n<task-notification>\n<summary>Background command 1 completed</summary>\n</task-notification>"
        self.assertEqual([talk.messages(waits) for waits in (None, [], ["one"], [notice], ["one", notice, "what is a <task-notification>?"])],
                         [None, 0, 1, 0, 2])

    def test_what_goes_on_stands_beside_and_is_given_once(self):
        r = self.r
        r.me("go")
        r.calls("Bash", "a", command="one")
        first = self.page()
        self.assertEqual((len(first["items"]), first["doing"]["ran"]), (1, 1))
        r.answer("a")
        r.calls("Bash", "b", command="two")
        second = self.page(after=first["cursor"])
        self.assertEqual((second["items"], second["doing"]["ran"], second["cursor"]), ([], 2, first["cursor"]))
        r.says("done")
        third = self.page(after=second["cursor"])
        self.assertEqual([i["work"]["ran"] if "work" in i else i["text"] for i in third["items"]], [2, "done"])
        self.assertEqual(self.page()["items"], first["items"] + third["items"], "the same at every reading")
        r.answer("b", error=True)
        self.assertEqual(self.page()["items"], first["items"] + third["items"], "a late answer changes nothing that was given")
        last = self.page(after=third["cursor"])
        self.assertEqual((last["items"], last["doing"]), ([], None))
        r.calls("Bash", "c", command="three")
        r.line(type="system", subtype="turn_duration")
        self.assertEqual(len(self.page(after=last["cursor"])["items"]), 1, "the end of a turn ends the work")

    def test_a_line_that_is_still_written_waits(self):
        self.r.says("whole")
        with open(self.path, "a") as file:
            file.write('{"type":"assistant","message":{"content":[{"type":"text","te')
        p = self.page()
        self.assertEqual(self.words(p), ["whole"])
        with open(self.path, "a") as file:
            file.write('xt":"rest"}]}}\n')
        self.assertEqual(self.words(self.page(after=p["cursor"])), ["rest"])

    def test_pages_backwards_meet_without_a_gap(self):
        for n in range(100):
            self.r.me(f"question {n}")
            self.r.calls("Bash", f"t{n}", command=f"run {n}")
            self.r.answer(f"t{n}")
            self.r.line(type="file-history", filler="x" * 40_000)   # so that the first piece of a reading begins within
        whole, p, pages = [], self.page(), 1
        self.assertEqual((len(p["items"]), p["more"], p["doing"]["ran"]), (talk.PAGE, True, 1))
        while True:
            whole = p["items"] + whole
            if not p["more"]:
                break
            p, pages = self.page(before=p["items"][0]["id"]), pages + 1
            self.assertIsNone(p["doing"])
        self.assertEqual(pages, 7)
        said = [i.get("text") or i["work"]["steps"][0]["title"] for i in whole]
        self.assertEqual(said, [w for n in range(100) for w in (f"question {n}", f"run {n}")][:-1])
        self.assertEqual(len({i["id"] for i in whole}), len(whole))

    def test_a_line_that_says_two_things_is_not_cut(self):
        for n in range(40):
            self.r.she({"type": "text", "text": f"a{n}"}, {"type": "text", "text": f"b{n}"})
        self.r.says("end")
        p, whole = self.page(), []
        while True:
            whole = self.words(p) + whole
            if not p["more"]:
                break
            p = self.page(before=p["items"][0]["id"])
        self.assertEqual(whole, [f"{x}{n}" for n in range(40) for x in "ab"] + ["end"])

    def test_half_a_piece_of_work_is_not_given(self):
        """The reading has an end. When it falls into a piece of work, its counts would be wrong."""
        most = talk.READ_MAX
        self.addCleanup(setattr, talk, "READ_MAX", most)
        talk.READ_MAX = talk.READ_FIRST
        self.r.me("go")
        for n in range(60):
            self.r.calls("Bash", str(n), command=f"run {n}", filler="x" * 40_000)
        self.r.says("done")
        p = self.page()
        self.assertEqual((self.words(p), p["more"]), (["done"], True))
        talk.READ_MAX = most
        self.assertEqual(self.page()["items"][1]["work"]["ran"], 60)

    def test_much_that_is_new_comes_in_pieces(self):
        self.r.me("0")
        p = self.page()
        for n in range(1, 451):
            self.r.me(str(n))
        got = []
        for _ in range(4):
            p = self.page(after=p["cursor"])
            got += self.words(p)
        self.assertEqual(got, [str(n) for n in range(1, 451)])

    def test_another_record_is_another_talk(self):
        self.r.me("a")
        p = self.page()
        place = p["cursor"].split("-")[1]
        for after in ("c-3", "", f"{'0' * 16}-{place}", f"{p['source']}-1", f"{p['source']}-ffffffff"):
            with self.assertRaises(talk.Changed, msg=after):
                self.page(after=after)
        for before in ("", "zz", "1-0", "ffffffff-0", "-1-0"):
            with self.assertRaises(talk.Changed, msg=before):
                self.page(before=before)
        old = self.path.with_suffix(".old")
        self.path.rename(old)
        Record(self.path).me("a")
        with self.assertRaises(talk.Changed):
            self.page(after=p["cursor"])

    def test_long_and_strange_text(self):
        self.r.says("a\x1b[31m\u202eb\r\nc\ud800\x07")
        self.r.says("x" * (talk.TEXT_MAX + 1))
        self.r.says(" \n ")
        with open(self.path, "a") as file:
            file.write('not json\n[1]\n{"type":"user"}\n{"type":"assistant","message":{"content":[1,{"type":"text"}]}}\n')
        for n in range(talk.STEPS_MAX + 5):
            self.r.calls("Bash", str(n), command="y" * 500)
        self.r.says("end")
        items = self.page()["items"]
        self.assertEqual((items[0]["text"], items[0]["cut"]), ("a[31mb\nc", False))
        self.assertEqual((len(items[1]["text"]), items[1]["cut"]), (talk.TEXT_MAX, True))
        work = items[2]["work"]
        self.assertEqual((work["ran"], len(work["steps"]), len(work["steps"][0]["title"])),
                         (talk.STEPS_MAX + 5, talk.STEPS_MAX, talk.TITLE_MAX))
        self.assertEqual(items[3]["text"], "end")

    def test_the_shape_is_that_of_the_contract(self):
        self.r.me("a")
        self.r.calls("Bash", "a", command="b")
        self.r.says("c")
        want = json.loads((V2 / "talk.json").read_text())["reply"]["body"]["data"]
        p = self.page()
        self.assertEqual(set(p), set(want) - {"question", "given"}, "the host adds the question and the files")
        for mine, theirs in zip(p["items"], want["items"], strict=True):
            self.assertEqual(set(mine), set(theirs) - {"said"})
        self.assertEqual(set(p["items"][1]["work"]), set(want["items"][1]["work"]))


class WhoseRecord(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.home = Path(holder.name)
        self.sessions = self.home / ".claude" / "sessions"
        self.sessions.mkdir(parents=True)
        self.project = self.home / ".claude" / "projects" / "-w"
        self.project.mkdir(parents=True)
        (self.project / f"{SESSION}.jsonl").write_text("")
        self.says()

    def says(self, **change):
        (self.sessions / "4260.json").write_text(json.dumps(
            {"pid": 4260, "sessionId": SESSION, "procStart": "Tue Dec  1 08:06:01 2026", **change}))

    def test_the_number_and_the_start_of_the_process_count(self):
        self.assertEqual(talk.record("4260.1796112361123456", self.home), (self.project / f"{SESSION}.jsonl", SESSION))
        for process in ("4260.1796112362000000", "4260.1796112360999999", "4261.1796112361123456"):
            with self.assertRaises(talk.NoTalk, msg=process):
                talk.record(process, self.home)

    def test_what_is_strange_is_no_proof(self):
        for change in ({"pid": 1}, {"sessionId": "../../x"}, {"sessionId": None}, {"procStart": "yesterday"}, {"procStart": None}):
            self.says(**change)
            with self.assertRaises(talk.NoTalk, msg=change):
                talk.record("4260.1796112361123456", self.home)
        (self.sessions / "4260.json").write_text("[]")
        with self.assertRaises(talk.NoTalk):
            talk.record("4260.1796112361123456", self.home)

    def test_two_records_of_one_session_are_no_proof(self):
        other = self.project.with_name("-v")
        other.mkdir()
        (other / f"{SESSION}.jsonl").write_text("")
        with self.assertRaises(talk.NoTalk):
            talk.record("4260.1796112361123456", self.home)

    @unittest.skipUnless(sys.platform == "linux", "NOT RUN: the clock ticks of Linux")
    def test_linux_counts_ticks(self):
        ticks = Path("/proc/self/stat").read_text().rpartition(")")[2].split()[19]
        self.assertTrue(talk.same_start(os.getpid(), 0, ticks))
        self.assertFalse(talk.same_start(os.getpid(), 0, str(int(ticks) + 1)))


if __name__ == "__main__":
    unittest.main()
