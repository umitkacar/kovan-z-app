"""A message that waits at the computer. With real KOVAN and a stand-in for the agent, and once through with a real Claude Code."""

import json
import os
import sys
import threading
import time
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
from kovan_app import keeping, say, talk, tasks  # noqa: E402

from tests import test_say  # noqa: E402

WRITTEN = "[Saat 14:38, son sözlerinizden önce yazıldı]"


def without_tests(its):
    return {name: None for name in dir(its) if name.startswith("test_")}


class Kept:
    """What a phone does with one."""
    WAITS = (200, "waits")

    def quick(self):
        self.addCleanup(setattr, keeping, "PACE_S", keeping.PACE_S)
        self.addCleanup(setattr, keeping, "RESTED_MS", keeping.RESTED_MS)
        keeping.PACE_S, keeping.RESTED_MS = 0.2, 0

    def put(self, who, text="Run the tests.", id=None, phone=None, keep=None, seen=None, **more):
        """(status, result or error), and the whole answer behind it in self.answer. `seen`: when she had spoken last on the phone's page."""
        self.seen = getattr(self, "seen", {})
        id = id or str(uuid.uuid4())
        keep = keep or {"line": WRITTEN, "seen_ms": self.seen.setdefault(id, int(time.time() * 1000) if seen is None else seen)}
        status, self.answer = (phone or self.phone).ask("POST", "/v2/say", {
            "id": id, "pin": who[0], "process": who[1], "text": text, "keep": keep, **more})
        return status, self.answer.get("result") or self.answer.get("error")

    def drop(self, id, phone=None):
        status, said = (phone or self.phone).ask("POST", "/v2/say/drop", {"id": id})
        return status, said.get("result") or said.get("error")

    def kept(self, phone=None):
        return (phone or self.phone).ask("GET", "/v2/kept")[1]["kept"]

    def comes_to(self, who, id, *states, text="Run the tests.", wait=10, **more):
        end = time.monotonic() + wait
        while time.monotonic() < end:
            self.put(who, text, id, **more)
            now = self.answer.get("result")
            if now in states:
                return self.answer.get("why")
            time.sleep(0.1)
        self.fail(f"{self.answer}, and not {states}")

    def rows(self):
        return json.loads((self.tmp / "phones" / "kept.json").read_text())["tasks"]


class Waits(Kept, test_say.Disturbed):
    locals().update(without_tests(test_say.Disturbed))

    def setUp(self):
        self.quick()
        super().setUp()
        self.keeping = self.server.keeping

    def change(self, **what):
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), **what}))

    def said(self, *rows):
        """Her record, as Claude Code writes it: who said what, now."""
        its = json.loads(self.note.read_text())
        place = self.tmp / ".claude" / "projects" / "garden"
        place.mkdir(parents=True, exist_ok=True)
        with open(place / f"{its['sessionId']}.jsonl", "a") as file:
            for who, text in rows:
                at = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime()) + f".{int(time.time() * 1000) % 1000:03}Z"
                more = {"origin": {"kind": "human"}, "promptSource": "typed"} if who == "user" else {}
                file.write(json.dumps({"type": who, "timestamp": at, "uuid": str(uuid.uuid4()), "isSidechain": False, "parentUuid": None, **more, "message": {
                    "role": who, "model": "claude", "content": text if who == "user" else [{"type": "text", "text": text}]}}) + "\n")

    TYPED = b"\x1b[200~Run the tests.\x1b[201~\r"

    def test_it_waits_until_she_is_free(self):
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.assertEqual(self.put(who, id=id), self.WAITS)
        self.assertEqual(self.answer["why"], "working")
        self.assertAlmostEqual(self.answer["until_ms"], time.time() * 1000 + keeping.GOOD_MS, delta=5_000)
        self.assertEqual(self.put(who, id=id), self.WAITS, "the same id again is the same message")
        self.assertEqual(self.put(who, "Other words.", id)[0], 400)
        self.change(status="waiting")
        time.sleep(0.8)
        self.assertEqual(self.log(), b"", "never into a question")
        self.assertEqual(oct(os.stat(self.tmp / "phones" / "kept.json").st_mode & 0o777), "0o600")
        self.change(status="idle")
        self.comes_to(who, id, "sent")
        self.assertEqual((self.log(), self.rows()), (self.TYPED, []), "typed once, and no longer on the disk")
        self.assertNotIn("Run the tests", (self.tmp / "phones" / "kept.json").read_text())
        self.assertEqual(self.drop(id), (409, "begun"))

    def test_who_is_free_gets_it_at_once(self):
        self.assertEqual(self.put(self.agent()), (200, "sent"))
        self.assertEqual(self.log(), self.TYPED)

    def test_without_the_word_all_is_as_before(self):
        who = self.agent(status="busy")
        for line in (None, "", "14:38", "[14:38]\nyes", "[a] yes [b]", "[" + "x" * 201 + "]", 5):
            self.assertEqual(self.put(who, keep={"line": line, "seen_ms": 1}), (400, "bad_request"), line)
        for wrong in ("[14:38]", {"line": WRITTEN}, {"line": WRITTEN, "seen_ms": -1}, {"line": WRITTEN, "seen_ms": 1.5}, {"line": WRITTEN, "seen_ms": True},
                      {"line": WRITTEN, "seen_ms": 1, "always": 1}):
            self.assertEqual(self.put(who, keep=wrong), (400, "bad_request"), wrong)
        status, said = self.phone.ask("POST", "/v2/say", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": "hello"})
        self.assertEqual((status, said["error"], said["why"]), (409, "not_ready", "working"))
        self.assertFalse((self.tmp / "phones" / "kept.json").exists() and self.rows())

    def test_an_old_yes_is_no_answer_to_what_she_asked_since(self):
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.said(("user", "clean up"))
        self.assertEqual(self.put(who, "yes, go on", id), self.WAITS)
        command = str(uuid.uuid4())
        time.sleep(0.1)
        self.said(("assistant", "Shall I delete the old folder?"))
        self.change(status="idle")
        self.comes_to(who, id, "sent", text="yes, go on")
        self.assertEqual(self.log().decode(), f"\x1b[200~{WRITTEN}\nyes, go on\x1b[201~\r")
        self.said(("user", f"{WRITTEN}\nyes, go on"))
        data = self.phone.ask("GET", f"/v2/talk?pin={who[0]}&process={who[1]}")[1]["data"]
        mine = data["items"][-1]
        self.assertEqual((mine["text"], mine["said"], type(mine["written_ms"])), ("yes, go on", id, int), "the line is not a word of the person")
        self.change(status="busy")
        self.assertEqual(self.put(who, "/compact", command), self.WAITS)
        time.sleep(0.1)
        self.said(("assistant", "And the other one?"))
        self.change(status="idle")
        self.assertEqual(self.comes_to(who, command, "back", text="/compact"), "spoken", "a command can bear no line")

    def test_she_has_said_nothing_since_so_no_line_is_needed(self):
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.said(("assistant", "I begin."))
        time.sleep(0.05)
        self.put(who, id=id)
        self.change(status="idle")
        self.comes_to(who, id, "sent")
        self.assertEqual(self.log(), self.TYPED)

    def test_two_in_the_order_of_the_giving(self):
        who, first, second = self.agent(status="busy"), str(uuid.uuid4()), str(uuid.uuid4())
        self.put(who, "one", first)
        self.put(who, "two", second)
        self.assertEqual([(m["id"], m["pin"], m["process"], m["result"]) for m in self.kept()], [(id, *who, "waits") for id in (first, second)])
        self.assertEqual(self.put(who, "two", second, now=True), self.WAITS, "it overtakes nothing")
        self.change(status="idle")
        self.comes_to(who, first, "sent", text="one")   # she works at it now
        time.sleep(0.6)
        self.assertEqual(self.put(who, "two", second), self.WAITS)
        self.change(status="idle")
        self.comes_to(who, second, "sent", text="two")
        self.assertEqual(self.log(), b"\x1b[200~one\x1b[201~\r\x1b[200~two\x1b[201~\r")

    def test_nothing_overtakes_what_was_given_before(self):
        """She is free again, and the second one comes before the computer has looked for the first."""
        who, first, second = self.agent(status="busy"), str(uuid.uuid4()), str(uuid.uuid4())
        self.keeping.close()
        time.sleep(0.5)
        self.put(who, "one", first)
        self.change(status="idle")
        self.assertEqual(self.put(who, "two", second), self.WAITS)
        self.assertEqual(self.log(), b"")
        self.assertEqual(self.put(who, "one", first, now=True), (200, "sent"), "the first one may go at once")
        self.assertEqual([(m["id"], m["result"]) for m in self.kept()], [(first, "sent"), (second, "waits")])

    def test_a_call_that_meets_the_look_waits_for_it(self):
        """The host looks at this very message when the person taps. The tap must not fall away without a word."""
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.put(who, id=id)
        real, calls = self.keeping._try, []

        def slow(one, now):
            calls.append(now)
            if len(calls) == 1:
                time.sleep(1)
            return real(one, now)
        self.keeping._try = slow
        self.keeping.wake.set()
        end = time.monotonic() + 5
        while not calls and time.monotonic() < end:
            time.sleep(0.01)
        self.put(who, id=id, now=True)
        self.assertEqual(calls[:2], [False, True])

    def test_it_is_taken_back(self):
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.put(who, id=id)
        other = self.paired()
        self.assertEqual(self.drop(id, other), (200, "dropped"), "nothing of this name is hers")
        self.assertEqual((self.put(who, id=id, phone=other), self.answer["why"]), ((200, "back"), "dropped"), "taken back before it came")
        self.assertEqual(self.kept(other), [])
        self.assertEqual(len(self.rows()), 1)
        self.assertEqual(self.drop(id), (200, "dropped"))
        self.change(status="idle")
        self.assertEqual((self.put(who, id=id), self.answer["why"]), ((200, "back"), "dropped"), "a try that was on its way")
        time.sleep(0.8)
        self.assertEqual((self.log(), self.rows(), self.kept()), (b"", [], []))

    def older(self, id, by):
        """As if so much time had gone by since."""
        with self.keeping.book.open() as data:
            for one in [keeping.mine(data["tasks"], self.phone.id, id), data.get("past", {}).get(f"{self.phone.id} {id}")]:
                if one:
                    one.update({k: one[k] - by for k in ("made_ms", "since_ms", "at_ms") if k in one})

    def test_its_two_hours_count_from_the_writing(self):
        """It can have waited on the phone before it came. Two hours are two hours, and not two here and two there."""
        who, id, hour = self.agent(status="busy"), str(uuid.uuid4()), 3_600_000
        keep = {"line": WRITTEN, "seen_ms": 0}
        self.assertEqual(self.put(who, id=id, keep={**keep, "old_ms": 90 * 60_000}), self.WAITS)
        left = self.answer["until_ms"] - time.time() * 1000
        self.assertAlmostEqual(left, hour / 2, delta=5_000)
        self.put(who, id=id, keep={**keep, "old_ms": 0})
        self.assertAlmostEqual(self.answer["until_ms"] - time.time() * 1000, left, delta=5_000, msg="the first one that was taken counts")
        self.older(id, hour / 2 + 1_000)
        self.assertEqual(self.comes_to(who, id, "back"), "late")
        for old in (-1, 1.5, True, "5", 2 ** 53, None):
            self.assertEqual(self.put(who, keep={**keep, "old_ms": old}), (400, "bad_request"), old)

    def test_one_that_is_too_old_when_it_comes(self):
        """She is free, and "now" is asked for: it comes back all the same, and no key goes to her."""
        who = self.agent(status="idle")
        for now in (False, True):
            self.assertEqual((self.put(who, now=now, keep={"line": WRITTEN, "seen_ms": 0, "old_ms": keeping.GOOD_MS + 1}), self.answer["why"]),
                             ((200, "back"), "late"))
        time.sleep(0.8)
        self.assertEqual(self.log(), b"")

    def test_too_old_behind_another_one(self):
        """It does not wait for its turn to say so: a phone would show an hour that has gone by."""
        who, first, second, third = self.agent(status="busy"), *(str(uuid.uuid4()) for _ in range(3))
        self.assertEqual(self.put(who, id=first), self.WAITS)
        old = {"line": WRITTEN, "seen_ms": 0, "old_ms": keeping.GOOD_MS + 1}
        self.assertEqual((self.put(who, id=second, keep=old), self.answer["why"]), ((200, "back"), "late"), "one that comes so")
        self.assertEqual(self.put(who, id=third), self.WAITS)
        self.older(third, keeping.GOOD_MS + 1)
        end = time.monotonic() + 5
        while {m["id"]: m["result"] for m in self.kept()}.get(third) != "back" and time.monotonic() < end:
            time.sleep(0.1)   # and one that grows old in the line, without a phone that asks for it
        self.assertEqual({m["id"]: m["result"] for m in self.kept()}, {first: "waits", second: "back", third: "back"})
        self.change(status="idle")
        self.comes_to(who, first, "sent")
        time.sleep(0.6)
        self.assertEqual(self.log(), self.TYPED, "the first one alone")

    def test_an_id_is_never_a_new_one_again(self):
        """One came back, and nobody speaks of it any more. A phone that asks a day later must not get it typed."""
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.put(who, id=id)
        self.older(id, keeping.GOOD_MS + 1)
        self.assertEqual(self.comes_to(who, id, "back"), "late")
        self.older(id, keeping.BACK_MS + 1)
        self.keeping.look()
        self.assertEqual((self.rows(), self.kept()), ([], []))
        self.change(status="idle")
        for now in (False, True):
            self.assertEqual((self.put(who, id=id, now=now), self.answer["why"]), ((200, "back"), "late"))
        self.assertEqual(self.put(who, "other words", id), (400, "bad_request"))
        self.assertEqual(self.drop(id), (200, "dropped"))
        self.assertEqual((self.put(who, id=id), self.answer["why"]), ((200, "back"), "late"), "the first word on it stays")
        time.sleep(0.8)
        self.assertEqual((self.log(), self.rows()), (b"", []))

    def test_dropped_holds_for_a_try_that_is_under_way(self):
        """KOVAN is slow for the first try, and says nothing to the second one. That one hears a No, and the first would be taken behind it."""
        who, id, real, calls = self.agent(status="busy"), str(uuid.uuid4()), self.keeping.kovan.__class__.reached, []

        def reached(its, *args):
            calls.append(1)
            if len(calls) == 1:
                time.sleep(1.5)
            elif len(calls) == 2:
                raise keeping.KovanError("kovan timed out")
            return real(its, *args)
        self.addCleanup(setattr, self.keeping.kovan.__class__, "reached", real)
        self.keeping.kovan.__class__.reached = reached
        heard = []
        first = threading.Thread(target=lambda: heard.append(self.phone.ask("POST", "/v2/say", {
            "id": id, "pin": who[0], "process": who[1], "text": "the words", "keep": {"line": WRITTEN, "seen_ms": 0}})))
        first.start()
        time.sleep(0.5)
        self.assertEqual(self.put(who, "the words", id, seen=0), (409, "not_ready"))
        self.assertEqual(self.drop(id), (200, "dropped"))
        first.join()
        self.assertEqual((len(calls) >= 2, heard[0][0], heard[0][1]["result"], heard[0][1]["why"]), (True, 200, "back", "dropped"))
        self.assertEqual(self.put(who, "the words", seen=0), self.WAITS, "now under a new id")
        self.change(status="idle")
        end = time.monotonic() + 5
        while not self.log() and time.monotonic() < end:
            time.sleep(0.1)
        time.sleep(0.8)
        self.assertEqual(self.log().count(b"the words"), 1)

    def test_many_that_came_back_are_all_remembered(self):
        """The book of the tasks throws the oldest closed ones away. Here their ids would be new again."""
        self.addCleanup(setattr, tasks, "KEPT", tasks.KEPT)
        tasks.KEPT = 2
        who, ids = self.agent(status="busy"), [str(uuid.uuid4()) for _ in range(5)]
        for id in ids:
            self.put(who, id=id)
        for id in ids:
            self.older(id, keeping.GOOD_MS + 1)
        for id in ids:
            self.assertEqual(self.comes_to(who, id, "back"), "late")
        self.put(who)
        self.assertEqual([(m["id"], m["result"]) for m in self.kept()][:5], [(id, "back") for id in ids])

    def test_nor_without_the_word(self):
        """The same id in a plain message: it waits, or it has been taken back, and is not typed beside that."""
        who, id = self.agent(status="busy"), str(uuid.uuid4())

        def plain(text="Run the tests."):
            status, said = self.phone.ask("POST", "/v2/say", {"id": id, "pin": who[0], "process": who[1], "text": text})
            return status, said.get("result") or said.get("error"), said.get("why")
        self.put(who, id=id)
        self.assertEqual(plain(), (200, "waits", "working"))
        self.assertEqual(plain("other words"), (400, "bad_request", None))
        self.drop(id)
        self.change(status="idle")
        self.assertEqual(plain(), (200, "back", "dropped"))
        self.assertEqual(self.log(), b"")

    def test_a_book_that_cannot_be_read(self):
        """It was taken, the answer was lost, and nobody can say what became of it. Nor does `drop` say so then."""
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.keeping.close()
        time.sleep(0.5)
        self.assertEqual(self.put(who, id=id), self.WAITS)
        real, book = self.keeping.book.open, self.keeping.book

        def broken(write=True):
            raise OSError(5, "Input/output error")
        self.addCleanup(setattr, book, "open", real)
        book.open = broken
        self.assertEqual((self.put(who, id=id), self.drop(id)), ((409, "not_ready"), (502, "kovan_failed")))
        book.open = real
        self.assertEqual((self.put(who, id=id), self.drop(id)), (self.WAITS, (200, "dropped")))

    def test_it_comes_in_another_talk_than_it_was_written_for(self):
        """The phone had no net for an hour. Her talk was begun anew meanwhile, and in the new one a "yes" would answer anything."""
        who = self.agent()

        def source():
            return self.phone.ask("GET", f"/v2/talk?pin={who[0]}&process={who[1]}")[1]["data"]["source"]

        def keep(talk):
            return {"line": WRITTEN, "seen_ms": int(time.time() * 1000), "talk": talk}
        empty = source()
        self.said(("assistant", "Shall I delete the old folder?"))
        old, id = source(), str(uuid.uuid4())
        self.assertNotEqual(old, empty, "the same talk has a second name since its first word")
        self.assertEqual(self.put(who, "one", keep=keep(empty)), (200, "sent"))
        self.change(status="idle")
        self.assertEqual(self.put(who, "two", keep=keep(old)), (200, "sent"))
        self.change(sessionId=str(uuid.uuid4()), status="idle")
        self.assertEqual((self.put(who, "yes, go on", id, keep=keep(old)), self.answer["why"]), ((200, "back"), "cleared"))
        self.assertEqual([(m["id"], m["why"]) for m in self.kept() if m["result"] == "back"], [(id, "cleared")])
        self.change(status="busy")
        late = str(uuid.uuid4())
        self.assertEqual((self.put(who, "yes, go on", late, keep=keep(old)), self.answer["why"]), ((200, "back"), "cleared"), "nor when she works")
        self.change(status="idle")
        self.assertEqual(self.put(who, "three", keep=keep(source())), (200, "sent"))
        self.assertEqual(self.log(), b"".join(b"\x1b[200~" + t + b"\x1b[201~\r" for t in (b"one", b"two", b"three")))
        for wrong in ("", 5, "a b", "x" * 65, ["a"]):
            self.assertEqual(self.put(who, keep=keep(wrong)), (400, "bad_request"), wrong)

    def test_nobody_can_say_which_talk_it_is(self):
        """Then it waits until somebody can, and is not typed on a guess."""
        who, id = self.agent(), str(uuid.uuid4())
        self.said(("assistant", "Shall I?"))
        old = self.phone.ask("GET", f"/v2/talk?pin={who[0]}&process={who[1]}")[1]["data"]["source"]
        self.change(sessionId=str(uuid.uuid4()))
        real = talk.record
        self.addCleanup(setattr, talk, "record", real)

        def unreadable(process):
            raise OSError(5, "Input/output error")
        talk.record = unreadable
        self.assertEqual(self.put(who, "yes", id, keep={"line": WRITTEN, "seen_ms": 0, "talk": old}), self.WAITS)
        time.sleep(0.6)
        self.assertEqual(self.log(), b"")
        talk.record = real
        self.keeping.wake.set()
        end = time.monotonic() + 5
        while not any(m["result"] == "back" for m in self.kept()) and time.monotonic() < end:
            time.sleep(0.1)
        self.assertEqual([(m["id"], m["why"]) for m in self.kept()], [(id, "cleared")])
        self.assertEqual(self.log(), b"")

    def test_the_line_in_any_case(self):
        """A message to several: she knows that others were asked too, also when she has said nothing since."""
        who, line = self.agent(), "[Written at 14:38 to several agents, before your last words]"
        self.assertEqual(self.put(who, "Stop for today.", keep={"line": line, "seen_ms": int(time.time() * 1000), "always": True}), (200, "sent"))
        self.assertEqual(self.log().decode(), f"\x1b[200~{line}\nStop for today.\x1b[201~\r")

    def test_the_host_says_what_was_typed_and_no_phone_guesses(self):
        who, id = self.agent(), str(uuid.uuid4())
        self.assertEqual(self.put(who, id=id), (200, "sent"))
        self.assertEqual([(m["id"], m["pin"], m["process"], m["result"]) for m in self.kept()], [(id, *who, "sent")])
        self.assertTrue(self.kept()[0]["name"])
        self.assertEqual(set(self.kept()[0]), {"id", "pin", "process", "name", "result"})
        self.assertEqual(self.kept(self.paired()), [])
        self.assertEqual(self.drop(id), (409, "begun"))
        self.older(id, keeping.BACK_MS + 1)
        self.keeping.said.undo(self.phone.id, id)   # its five hundred have lost it
        self.assertEqual(self.kept(), [])
        self.change(status="idle")
        self.assertEqual((self.put(who, id=id), self.drop(id)), ((200, "sent"), (409, "begun")))
        self.assertEqual(self.log(), self.TYPED)

    def test_no_phone_pushes_out_the_ids_of_another(self):
        self.addCleanup(setattr, say, "KEPT", say.KEPT)
        say.KEPT = 3
        who, other, ids = self.agent(status="busy"), self.paired(), [str(uuid.uuid4()) for _ in range(5)]
        for id in ids:
            self.drop(id)
        for _ in range(5):
            self.drop(str(uuid.uuid4()), other)
        self.assertEqual([self.put(who, id=id)[1] for id in ids], ["waits"] * 2 + ["back"] * 3)

    def test_two_phones_with_one_id_have_each_their_line(self):
        who, id, other = self.agent(), str(uuid.uuid4()), self.paired()
        self.said(("assistant", "Shall I?"))
        lines = {self.phone: "[Written at 14:38]", other: "[Saat 14:39]"}
        for phone, line in lines.items():
            self.change(status="idle")
            self.assertEqual(self.put(who, "yes", id, phone=phone, keep={"line": line, "seen_ms": 1}), (200, "sent"))
        items = [{"who": "me", "said": id, "text": f"{line}\nyes"} for line in lines.values()] + [{"who": "agent"}]
        self.keeping.shown(items)
        self.assertEqual([i.get("text") for i in items], ["yes", "yes", None])

    def test_what_cannot_go_comes_back_without_its_words(self):
        def one(change, why, status="busy", at=None):
            with self.subTest(why):
                id = str(uuid.uuid4())
                self.assertEqual(self.put(who, id=id), self.WAITS)
                if at:
                    with self.keeping.book.open() as data:
                        data["tasks"][-1]["made_ms"] -= at
                change()
                self.keeping.wake.set()
                self.assertEqual(self.comes_to(who, id, "back"), why)
                self.assertEqual([m["text"] for m in self.rows()], [""])
                self.assertEqual([(m["id"], m["result"], m["why"]) for m in self.kept()], [(id, "back", why)], "also when she has no talk any more")
                self.assertEqual(self.drop(id), (200, "dropped"))
        who = self.agent(status="busy")
        one(lambda: None, "late", at=keeping.GOOD_MS)
        one(lambda: self.change(sessionId=str(uuid.uuid4())), "cleared")
        one(lambda: self.tmux("respawn-pane", "-k", "-t", "work", "exec cat"), "ended")

    def test_a_lost_phone_says_nothing_any_more(self):
        lost, who = self.paired(), self.agent(status="busy")
        self.assertEqual(self.put(who, phone=lost), self.WAITS)
        self.store.revoke(lost.id)
        self.change(status="idle")
        end = time.monotonic() + 5
        while self.rows() and time.monotonic() < end:
            time.sleep(0.1)
        self.assertEqual((self.log(), self.rows()), (b"", []))
        self.assertEqual(self.put(who), (200, "sent"))
        self.change(status="busy")
        self.put(who, "words")
        keeping.forget_phone(self.tmp / "phones", self.store.clock, self.phone.id)
        self.assertEqual(self.rows(), [])

    def uncertain(self, who, id, text, phone=None):
        """The host has stopped between the word on the disk and the key."""
        phone = phone or self.phone
        self.keeping.close()
        time.sleep(0.5)
        with self.keeping.book.open() as data:
            next(m for m in data["tasks"] if m["id"] == id).update(state="typing", typed_ms=self.store.clock(), whole=say.mark(text), said_when=None)
        self.keeping.said.begin(phone.id, id, text, who[1])
        self.keeping.over.clear()
        self.keeping.start()

    def test_a_host_that_stopped_between_the_word_and_the_key(self):
        """Nobody knows whether she has it. It is not typed again, and the one behind it waits."""
        who, first, second, third = self.agent(status="busy"), *(str(uuid.uuid4()) for _ in range(3))
        self.put(who, "one", first)
        self.put(who, "two", second)
        self.uncertain(who, first, "one")
        self.change(status="idle")
        self.assertEqual(self.comes_to(who, first, "back", text="one"), "uncertain")
        time.sleep(1)
        self.assertEqual(self.put(who, "three", third), self.WAITS, "she is free, and nobody knows of the one before it")
        self.assertEqual(self.log(), b"")
        self.assertEqual(self.put(who, "two", second), self.WAITS)
        self.said(("user", "one"))   # she had it after all
        self.comes_to(who, first, "sent", text="one")
        self.comes_to(who, second, "sent", text="two")
        self.assertEqual(self.log(), b"\x1b[200~two\x1b[201~\r")

    def test_dropped_is_never_said_of_one_that_she_may_have_read(self):
        """The host was killed while it typed. Whoever hears "dropped" gives the words anew, and she would read them twice."""
        who, first, second, third = self.agent(status="busy"), *(str(uuid.uuid4()) for _ in range(3))
        for id, text in ((first, "one"), (second, "two"), (third, "three")):
            self.put(who, text, id)
        self.uncertain(who, first, "one")
        self.assertEqual(self.comes_to(who, first, "back", text="one"), "uncertain")
        self.keeping.looked[self.phone.id, first] = time.monotonic() - 2 * keeping.DOUBT_S, time.monotonic()   # it is looked for seldom by now
        self.said(("user", "one"))
        self.assertEqual(self.drop(first), (409, "begun"), "her record has it")
        self.assertEqual(self.put(who, "one", first), (200, "sent"))
        self.uncertain(who, second, "two")
        self.assertEqual(self.drop(second), (200, "unknown"))
        self.assertEqual([(m["id"], m["result"]) for m in self.kept()], [(first, "sent"), (third, "waits")])
        self.assertEqual(self.drop(second), (200, "unknown"), "asked again it is no other word")
        self.assertEqual((self.put(who, "two", second), self.answer["why"]), ((200, "back"), "uncertain"))
        self.change(status="idle")
        self.comes_to(who, third, "sent", text="three")
        self.assertEqual(self.log(), b"\x1b[200~three\x1b[201~\r", "it holds nobody up any more")

    def test_an_uncertain_one_of_another_phone_holds_nobody_up(self):
        who, first, other = self.agent(status="busy"), str(uuid.uuid4()), self.paired()
        self.put(who, "one", first, phone=other)
        self.uncertain(who, first, "one", other)
        self.change(status="idle")
        self.comes_to(who, first, "back", text="one", phone=other)
        self.assertEqual(self.put(who, "theirs", phone=other), self.WAITS, "nobody knows of the one before it")
        self.assertEqual(self.put(who, "mine"), (200, "sent"))
        self.assertEqual(self.log(), b"\x1b[200~mine\x1b[201~\r")

    def test_two_phones_with_one_id_have_two_messages(self):
        """The ids come from the phones: one that was restored from another one's backup may give the same."""
        who, id, other = self.agent(status="busy"), str(uuid.uuid4()), self.paired()
        self.assertEqual(self.put(who, "mine", id), self.WAITS)
        self.assertEqual(self.put(who, "theirs", id, phone=other), self.WAITS)
        with self.keeping.book.open() as data:
            keeping.mine(data["tasks"], other.id, id)["made_ms"] -= keeping.GOOD_MS + 1
        self.assertEqual(self.comes_to(who, id, "back", text="theirs", phone=other), "late")
        self.assertEqual(self.put(who, "mine", id), self.WAITS, "what became of theirs is not written into mine")
        self.change(status="idle")
        self.comes_to(who, id, "sent", text="mine")
        self.assertEqual(self.log(), b"\x1b[200~mine\x1b[201~\r")

    def test_a_lost_answer_is_asked_for_again_and_types_nothing(self):
        """The first one went at once and its answer was lost; meanwhile the second one waits."""
        who, first, second = self.agent(), str(uuid.uuid4()), str(uuid.uuid4())
        self.assertEqual(self.put(who, "one", first), (200, "sent"))
        self.assertEqual(self.put(who, "two", second), self.WAITS, "she works at the first one")
        self.assertEqual(self.put(who, "one", first), (200, "sent"))
        self.change(status="idle")
        self.comes_to(who, second, "sent", text="two")
        self.change(status="idle")
        time.sleep(0.8)
        self.assertEqual(self.log(), b"\x1b[200~one\x1b[201~\r\x1b[200~two\x1b[201~\r")

    def test_a_record_that_cannot_be_read_says_not_that_she_was_silent(self):
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.said(("assistant", "Shall I delete the old folder?"))
        self.assertEqual(self.put(who, "yes, go on", id), self.WAITS)
        its = json.loads(self.note.read_text())["sessionId"]
        double = self.tmp / ".claude" / "projects" / "double"
        double.mkdir()
        (double / f"{its}.jsonl").write_text("")   # two records of one name: nobody knows which is hers
        self.change(status="idle")
        self.comes_to(who, id, "sent", text="yes, go on")
        self.assertEqual(self.log().decode(), f"\x1b[200~{WRITTEN}\nyes, go on\x1b[201~\r")

    def test_what_counts_is_what_stood_before_the_person(self):
        """Written without a network, given when she rests again and has asked something in between. It goes at once, and with the line."""
        who = self.agent()
        self.said(("assistant", "I clean up."))
        seen = int(time.time() * 1000)
        time.sleep(0.05)
        self.said(("assistant", "Shall I delete the old folder?"))
        self.assertEqual(self.put(who, "yes, go on", seen=seen), (200, "sent"))
        self.assertEqual(self.log().decode(), f"\x1b[200~{WRITTEN}\nyes, go on\x1b[201~\r")

    def test_she_has_rested_for_a_moment_first(self):
        """Her note can say that she rests before her last words stand in her record."""
        keeping.RESTED_MS = 1_500
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.put(who, id=id)
        begun = time.monotonic()
        self.change(status="idle", statusUpdatedAt=int(time.time() * 1000))
        self.comes_to(who, id, "sent")
        self.assertGreater(time.monotonic() - begun, 1.4)

    def test_a_disk_that_is_full_for_a_moment_holds_nobody_up(self):
        """Between the word in this book and the one in the book of messages. No key has gone out, so it goes later, and once."""
        who, id = self.agent(status="busy"), str(uuid.uuid4())
        self.put(who, id=id)
        real, tries = self.keeping.said.begin, []

        def full(*its):
            tries.append(its)
            if len(tries) < 3:
                raise OSError(28, "No space left on device")
            return real(*its)
        self.addCleanup(setattr, self.keeping.said, "begin", real)
        self.keeping.said.begin = full
        self.change(status="idle")
        self.comes_to(who, id, "sent")
        self.assertEqual((len(tries), self.log()), (3, self.TYPED))

    def test_a_full_disk_and_a_limit_leave_it_on_the_phone(self):
        who = self.agent(status="busy")
        self.assertEqual([self.put(who)[1] for _ in range(keeping.FOR_ONE + 1)], ["waits"] * keeping.FOR_ONE + ["not_ready"])
        self.assertEqual(self.put(who, phone=self.paired()), self.WAITS)
        for m in self.rows():
            self.drop(m["id"])
        real = self.keeping.book._write

        def full(data):
            raise OSError(28, "No space left on device")
        self.keeping.book._write = full
        self.assertEqual(self.put(who), (409, "not_ready"))
        self.keeping.book._write = real

    def test_an_older_host_does_not_see_it(self):
        self.put(self.agent(status="busy"))
        self.assertEqual(self.server.tasks.book.tasks(), [])
        self.assertNotIn("Run the tests", "".join(f.read_text() for f in (self.tmp / "phones").glob("*.json") if f.name != "kept.json"))


@test_say.unittest.skipUnless(test_say.CLAUDE, "NOT RUN: no Claude Code here (CLAUDE_BIN)")
class WithClaudeCode(Kept, test_say.ClaudeCode):
    locals().update(without_tests(test_say.ClaudeCode))

    def test_behind_her_turn_now_and_behind_clear(self):
        self.quick()
        who, _, tell = self.at_rest()
        self.assertIs(self.reach()["keeps"], True)
        self.assertEqual(tell("please wait"), self.SENT)
        self.until("busy")
        first, second = str(uuid.uuid4()), str(uuid.uuid4())
        self.assertEqual(self.put(who, "yes, go on", first), self.WAITS)
        self.comes_to(who, first, "sent", text="yes, go on", wait=25)
        self.until("idle")
        items = [i for i in talk.page(*talk.record(who[1]))["items"] if i["who"] == "me"]
        self.assertEqual([i["text"] for i in items], ["please wait", f"{WRITTEN}\nyes, go on"], "she had spoken since")
        self.assertEqual(tell("please talk"), self.SENT)
        self.until("busy")
        self.assertEqual(self.put(who, "look here", second), self.WAITS)
        self.assertEqual(self.put(who, "look here", second, now=True), (200, "sent"))
        self.assertEqual(self.rows(), [])
        self.until("idle")
        self.tmux("send-keys", "-t", "work", "-l", "/clear")
        time.sleep(0.5)
        third = str(uuid.uuid4())
        self.assertEqual(self.put(who, "not for the next talk", third), self.WAITS)
        self.assertEqual(self.answer["why"], "draft")
        self.tmux("send-keys", "-t", "work", "Enter")
        self.assertEqual(self.comes_to(who, third, "back", text="not for the next talk"), "cleared")
        self.assertNotIn("next talk", self.record())


if __name__ == "__main__":
    test_say.unittest.main()
