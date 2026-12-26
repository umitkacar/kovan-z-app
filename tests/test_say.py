"""A message for an agent. The parts first; then a stand-in that draws the field of Claude Code and can be disturbed; then
Claude Code itself, in a home of its own, with a key that is none and an API that runs in this test."""

import contextlib
import io
import json
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import threading
import time
import unittest
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import ask, cli, keys, kovan, say, talk  # noqa: E402
from kovan_app.store import Store  # noqa: E402

RULE = "\x1b[38;5;244m" + "─" * 40
CLAUDE = shutil.which(os.environ.get("CLAUDE_BIN", "claude"))


class Field(unittest.TestCase):
    def rows(self, *inside, name=""):
        return ["⏺ said", "", RULE + name, *inside, RULE, "\x1b[39m  ⏵⏵ mode"]

    def test_what_somebody_wrote_and_what_is_only_proposed(self):
        for inside, want in (
                (["\x1b[39m❯\xa0"], ""), (["\x1b[38;5;248m❯\xa0\x1b[39m   "], ""),
                (["❯\xa0\x1b[2mrun the tests\x1b[0m   "], ""), (["❯\xa0\x1b[2mrun\x1b[22m x"], "x"),
                (["❯\xa0\x1b[2;38;5;244mrun the", "  tests\x1b[0m x"], "x"),
                (["❯\xa0\x1b[38;2;1;2;3mred"], "red"), (["❯\xa0\x1b[38;5;2mgreen"], "green"), (["❯\xa0\x1b[48;2;2;2;2mx"], "x"),
                (["❯ one", "  two"], "one\ntwo")):
            self.assertEqual(say.field(self.rows(*inside, name=" ada ─")), (3, want), inside)

    def test_no_field(self):
        for rows in ([], ["❯ x"], [RULE, RULE], [RULE, " Do you want to proceed?", " ❯ 1. Yes", RULE], [RULE, "! ls", RULE],
                     [RULE, " Bash command", "", " ❯ 1. Yes", "   2. No"]):
            self.assertIsNone(say.field(rows), rows)

    def test_only_this_text_and_nothing_else(self):
        for text, written, want in (
                ("one two", "one two", True), ("one\ntwo", "one\ntwo", True), ("one two", "one two3", False), ("one two", "x one two", False),
                ("one two", "one", False), ("one two", "", False), ("a\nb", "[Pasted text #1 +1 lines]", True),
                ("a\nb", "[Pasted text #12]", True), ("a\nb", "[Pasted text #1 +1 lines]y", False),
                ("a" * 500 + "b" * 300, "b" * 300, True), ("a" * 500 + "b" * 300, "b" * 299 + "c", False), ("ab" * 50, "ab" * 40, False)):
            self.assertEqual(say.stands(text, written), want, (text[:20], written[:20]))

    def test_what_is_writing(self):
        self.assertEqual(say.checked("  Günaydın,\r\n\tşğüİı 🐝 \n"), "Günaydın,\n\tşğüİı 🐝")
        self.assertEqual(len(say.checked("ş" * 8192)), 8192)
        for text in ("", " \n ", None, 5, "a\x1b[A", "a\rb", "a\x00", "a\x1d", "a\x03", "\u202eabc", "a\ud800", "ş" * 8193):
            with self.assertRaises(say.BadText, msg=repr(text)[:20]):
                say.checked(text)


class Remembered(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.dir, self.now = Path(holder.name), 1_000_000
        self.said = say.Said(self.dir, lambda: self.now)

    def test_an_id_begins_once_and_outlives_the_host(self):
        self.assertIsNone(self.said.known("p", "a"))
        self.assertTrue(self.said.begin("p", "a", "secret words", "1.2"))
        again = say.Said(self.dir, lambda: self.now)
        self.assertEqual(again.known("p", "a")["result"], "unknown", "the host stopped behind the id")
        self.assertFalse(again.begin("p", "a", "secret words", "1.2"))
        again.sent("p", "a")
        self.assertEqual(self.said.known("p", "a")["result"], "sent")
        self.assertIsNone(self.said.known("q", "a"), "another phone has its own")
        file = self.dir / "said.json"
        self.assertNotIn("secret", file.read_text())
        self.assertEqual(file.stat().st_mode & 0o777, 0o600)

    def test_a_phone_that_is_taken_off_leaves_nothing(self):
        for phone in ("p", "q"):
            self.said.begin(phone, "a", "words", "1.2")
        self.said.forget("p")
        self.said.forget("nobody")
        self.assertIsNone(self.said.known("p", "a"))
        self.assertIsNotNone(self.said.known("q", "a"), "the other phone keeps its own")

    def test_the_command_that_takes_a_phone_off_forgets_what_it_said(self):
        store = Store(self.dir)
        phone = secrets.token_hex(8)
        store._write({"devices": [{"id": phone, "name": "A phone", "token_digest": None, "key": "k", "paired_ms": 1,
                                   "last_seen_ms": None}], "codes": []})
        answered, stopped = (say.Said(self.dir, lambda: self.now, name) for name in ("answered", "stopped"))
        for remembered in (self.said, answered, stopped):
            remembered.begin(phone, "a", "words", "1.2")
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.dir), "revoke", phone]), 0)
        self.assertEqual([one.known(phone, "a") for one in (self.said, answered, stopped)], [None] * 3)
        self.assertEqual(store.devices(), [])

    def test_the_newest_are_kept(self):
        for n in range(say.KEPT + 3):
            self.now += 1
            self.said.begin("p", str(n), "x", "1.2")
        self.assertEqual([self.said.known("p", str(n)) is None for n in (0, 2, 3, say.KEPT + 2)], [True, True, False, False])

    def test_a_clock_that_goes_back_takes_no_new_one_away(self):
        for n in range(say.KEPT):
            self.said.begin("p", str(n), "x", "1.2")
        self.now -= 3_600_000
        self.assertTrue(self.said.begin("p", "new", "x", "1.2"))
        self.assertFalse(say.Said(self.dir, lambda: self.now).begin("p", "new", "x", "1.2"), "the phone asks again, also behind a new start")
        self.assertEqual([self.said.known("p", id) is None for id in ("0", "1", "new")], [True, False, False], "the first one written goes first")

    def test_the_talk_names_what_a_phone_said(self):
        for id, words, at in (("a", "go  on", 10_000), ("b", "go on", 20_000), ("c", "other", 20_000)):
            self.now = at
            self.said.begin("p", id, words, "1.2")
        self.said.begin("p", "d", "go on", "3.4")
        items = [{"who": who, "text": text, "at_ms": at} for who, text, at in
                 (("me", "go on", 5_000), ("me", "go on", 10_300), ("agent", "go on", 20_100), ("me", "go\non", 20_100),
                  ("me", "typed there", 20_200), ("me", "go on", 9_000_000))]
        say.named([*items, {"who": "agent", "work": {}, "at_ms": 0}], self.said.of("1.2"))
        self.assertEqual([i.get("said") for i in items], [None, "a", None, "b", None, None])

    def test_the_same_words_twice_from_the_phone_and_once_from_the_desk(self):
        for id, at in (("a", 10_000), ("b", 40_000)):
            self.now = at
            self.said.begin("p", id, "go on", "1.2")
        items = [{"who": "me", "text": "go on", "at_ms": at} for at in (10_300, 25_000, 40_200)]
        say.named(items, self.said.of("1.2"))
        self.assertEqual([i.get("said") for i in items], ["a", None, "b"])
        # Both waited until she had time and were read in one moment: each has its own.
        items = [{"who": "me", "text": "go on", "at_ms": at} for at in (90_000, 90_001)]
        say.named(items, self.said.of("1.2"))
        self.assertEqual({i.get("said") for i in items}, {"a", "b"})


STAND_IN = r'''
import json, os, signal, sys, time, tty
kind, note = sys.argv[1], "%s/%d.json" % (sys.argv[2], os.getppid() if sys.argv[1] == "server" else os.getpid())
tty.setraw(0)
if kind == "stubborn": signal.signal(signal.SIGTERM, signal.SIG_IGN)
text, log = {"home": "a draft", "blanks": "   "}.get(kind, ""), open("log", "ab", 0)
def status(word):
    d = json.load(open(note)); d["status"] = word; d["statusUpdatedAt"] = d.get("statusUpdatedAt", 0) + 1; open(note + "x", "w").write(json.dumps(d)); os.rename(note + "x", note)
def draw():
    rows = text.split("\n")
    os.write(1, ("\x1b[?2004h\x1b[H\x1b[2J" + "✻ Finished · 1 shell still running\r\n" * (kind == "server") + "─" * 60 + "\r\n❯\xa0" + "\r\n  ".join(rows) + "\r\n" + "─" * 60 + ("\r\n  ⏵⏵ accept edits on · 1 shell · ↓ to manage" if kind == "server" else "\r\n  READY")
                 + "\x1b[%d;%dH" % (1 + len(rows) + (kind == "server"), 3 if kind == "home" else 3 + len(rows[-1]))).encode())
draw()
while True:
    data = os.read(0, 65536)
    log.write(data)
    while not data.endswith(b"\x1b[201~") and b"\x1b[200~" in data:
        more = os.read(0, 65536); log.write(more); data += more
    if b"\x1b[200~" in data:
        text += data.replace(b"\x1b[200~", b"").replace(b"\x1b[201~", b"").decode()
        if kind == "meddle": text += "y"
        if kind == "slow": time.sleep(1.8)
        if kind == "quit": sys.exit()
        if kind == "deaf": text = ""
    elif data == b"\x1b":
        if kind in ("works", "again"): status("idle")
        if kind == "again": status("busy")
        if kind == "breaks": open(note, "w").write("no json")
    elif data == b"\r" and kind == "leaves": sys.exit()
    elif data == b"\r" and kind in ("menu", "asks", "hides"):
        # Her field is gone: a menu, her own question, or something that nobody understands.
        d = json.load(open(note))
        if kind == "asks":
            os.makedirs(sys.argv[2] + "/../projects/talk", exist_ok=True)
            row = {"type": "user", "origin": {"kind": "human"}, "message": {"content": text}, "cwd": "/",
                   "timestamp": time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime()) + ".%03dZ" % (time.time() * 1000 % 1000)}
            open(sys.argv[2] + "/../projects/talk/" + d["sessionId"] + ".jsonl", "w").write(json.dumps(row) + "\n")
        d.update(status="idle" if kind == "hides" else "waiting", statusUpdatedAt=int(time.time() * 1000))
        open(note, "w").write(json.dumps(d))
        os.write(1, b"\x1b[H\x1b[2J 1. Yes  2. No"); time.sleep(60)
    elif data == b"\r" and kind != "keeps":
        text = ""
        status("busy")
    draw()
'''


class Disturbed(test_terminal.Live):

    def agent(self, kind="good", status="idle"):
        folder = self.tmp / ".claude" / "sessions"
        folder.mkdir(parents=True, exist_ok=True)
        (self.tmp / "stand_in.py").write_text(STAND_IN)
        her = f"{sys.executable} -I {self.tmp}/stand_in.py {kind} {folder}"
        if kind == "server":   # KOVAN reads the screen of a program that it knows: a shell under the name of Claude Code, and she is its child
            shutil.copyfile("/bin/bash", self.tmp / "claude")
            os.chmod(self.tmp / "claude", 0o700)
            if sys.platform == "darwin":   # it ends a copy with the signature of Apple at its start
                subprocess.run(["codesign", "-s", "-", "-f", self.tmp / "claude"], capture_output=True, check=True)
            who = self.pane("work", f"exec {self.tmp}/claude -c '{her}; exit'")
        else:
            who = self.pane("work", f"exec {her}")
        self.note = folder / f"{who[1].split('.')[0]}.json"
        self.note.write_text(json.dumps(test_terminal.note(who[1], str(uuid.uuid4()), status)))
        return who

    def say(self, who, text="Günaydın", id=None):
        body = {"id": id or str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": text}
        return self.phone.ask("POST", "/v2/say", body)

    def log(self):
        return (self.tmp / "log").read_bytes()

    def refused(self, answer, why):
        self.assertEqual(answer, (409, {"version": 2, "error": "not_ready", "why": why}))
        self.assertEqual(self.log(), b"")

    def test_it_is_typed_once_and_then_sent(self):
        who, id = self.agent(), str(uuid.uuid4())
        text = "Günaydın, şğüİı 🐝\nikinci satır"
        sent = (200, {"version": 2, "result": "sent"})
        self.assertEqual(self.say(who, text, id), sent)
        typed = b"\x1b[200~" + text.encode() + b"\x1b[201~\r"
        self.assertEqual(self.log(), typed)
        self.assertEqual(self.say(who, text, id), sent, "the same id again")
        self.assertEqual(self.say(who, "another text", id)[0], 400)
        self.assertEqual(self.say(who, "at work now")[1]["why"], "working")
        self.assertEqual(self.log(), typed)
        self.assertEqual(self.tmux("display-message", "-p", "-t", "work", "#{pane_width}x#{pane_height}"), "100x30")

    def test_a_program_that_runs_on_behind_her_holds_no_message_back(self):
        """Her turn has ended, and a server that she started runs. KOVAN calls that `working`; she herself waits and takes the text."""
        who, seen, end = self.agent("server", "shell"), None, time.monotonic() + 20
        while seen != [("working", "background")] and time.monotonic() < end:   # KOVAN says so when the screen has stood still for some seconds
            time.sleep(0.1)
            rows = json.loads(subprocess.run([test_terminal.KOVAN, "-S", self.sock, "snapshot"], capture_output=True, check=True).stdout)["panes"]
            seen = [(r["state"], r.get("work_mode")) for r in rows if r["pin"]["pane"] == int(who[0].split(".")[4])]
        self.assertEqual(seen, [("working", "background")])
        self.assertEqual(self.say(who, "hello"), (200, {"version": 2, "result": "sent"}))
        self.assertEqual(self.log(), b"\x1b[200~hello\x1b[201~\r")
        self.assertEqual(self.say(who, "at work now")[1]["why"], "working")

    def test_two_phones_at_once_do_not_mix(self):
        who, got = self.agent(), []
        threads = [threading.Thread(target=lambda n=n: got.append(self.say(who, f"text {n}"))) for n in range(3)]
        for thread in threads:
            thread.start()
        for thread in threads:
            thread.join()
        self.assertEqual(sorted(status for status, _ in got), [200, 409, 409], got)   # each waits for the one before it
        self.assertEqual(self.log().count(b"\r"), 1)

    def test_the_same_message_while_it_is_still_typed(self):
        """The line broke and the phone asks again, but the first request goes on, slowly. "Nothing was typed" would be wrong."""
        wait = say.TURN_S
        self.addCleanup(setattr, say, "TURN_S", wait)
        say.TURN_S = 0.3
        who, id, got = self.agent("slow"), str(uuid.uuid4()), []
        first = threading.Thread(target=lambda: got.append(self.say(who, "hello", id)))
        first.start()
        time.sleep(0.5)
        self.assertEqual(self.say(who, "another"), (409, {"version": 2, "error": "not_ready", "why": "unknown"}))
        self.assertEqual(self.say(who, "hello", id), (503, {"version": 2, "error": "busy"}))
        first.join()
        sent = (200, {"version": 2, "result": "sent"})
        self.assertEqual((got, self.say(who, "hello", id)), ([sent], sent))
        self.assertEqual(self.log(), b"\x1b[200~hello\x1b[201~\r")

    def test_kovan_does_not_answer_before_the_first_key(self):
        """It is certain that nothing was typed, so the phone hears that and waits; the same message goes a moment later, once."""
        who, id = self.agent(), str(uuid.uuid4())
        self.addCleanup(setattr, kovan, "TIMEOUT_S", kovan.TIMEOUT_S)
        old, kovan.TIMEOUT_S = kovan.TIMEOUT_S, 0.001
        self.refused(self.say(who, "hello", id), "unknown")
        turn = self.phone.ask("POST", "/v2/stop", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "turn": "1"})
        self.assertEqual(turn, (502, {"version": 2, "error": "kovan_failed"}), "only of a message")
        kovan.TIMEOUT_S = old
        self.assertEqual(self.say(who, "hello", id), (200, {"version": 2, "result": "sent"}))
        self.assertEqual(self.log(), b"\x1b[200~hello\x1b[201~\r")

    @unittest.skipIf(os.getuid() == 0, "NOT RUN: root writes everywhere")
    def test_no_room_for_the_id_of_a_message(self):
        who, id, folder = self.agent(), str(uuid.uuid4()), self.tmp / "phones"
        self.assertIsNone(self.server.RequestHandlerClass.said.known("nobody", id))   # its lock is there, as on a disk that has become full
        self.addCleanup(os.chmod, folder, 0o700)
        os.chmod(folder, 0o500)
        self.refused(self.say(who, "hello", id), "unknown")
        os.chmod(folder, 0o700)
        self.assertEqual(self.say(who, "hello", id), (200, {"version": 2, "result": "sent"}))
        self.assertEqual(self.log(), b"\x1b[200~hello\x1b[201~\r")

    @unittest.skipIf(os.getuid() == 0, "NOT RUN: root reads everything")
    def test_a_book_that_cannot_be_read_does_not_say_that_nothing_was_typed(self):
        """The answer to the first try was lost. Nobody can look it up now, and "not typed" would bring the same words a second time."""
        who, id, lock = self.agent(), str(uuid.uuid4()), self.tmp / "phones" / "said.lock"
        self.assertEqual(self.say(who, "hello", id)[1].get("result"), "sent")
        self.addCleanup(os.chmod, lock, 0o600)
        os.chmod(lock, 0)
        self.assertEqual(self.say(who, "hello", id), (502, {"version": 2, "error": "kovan_failed"}))
        os.chmod(lock, 0o600)
        self.assertEqual(self.say(who, "hello", id), (200, {"version": 2, "result": "sent"}))
        self.assertEqual(self.log(), b"\x1b[200~hello\x1b[201~\r")

    def test_somebody_at_the_computer_types_in_between(self):
        who, id = self.agent("meddle"), str(uuid.uuid4())
        for _ in range(2):
            self.assertEqual(self.say(who, "hello", id), (200, {"version": 2, "result": "unknown"}))
        self.assertEqual(self.log(), b"\x1b[200~hello\x1b[201~", "no Enter, and not a second time")
        self.assertEqual(self.say(who, "more")[1]["why"], "draft")

    def test_a_draft_at_the_computer_is_left_alone(self):
        for kind in ("home", "blanks"):   # the cursor stands before the draft; only blanks are typed
            with self.subTest(kind):
                self.refused(self.say(self.agent(kind)), "draft")
                self.tmux("kill-session", "-t", "work")

    def test_what_nobody_sees_is_not_called_sent(self):
        for kind, typed in (("deaf", b""), ("keeps", b"\r"), ("quit", b"")):
            with self.subTest(kind):
                who = self.agent(kind)
                with contextlib.redirect_stderr(io.StringIO()):
                    self.assertEqual(self.say(who, "hello"), (200, {"version": 2, "result": "unknown"}))
                self.assertEqual(self.log(), b"\x1b[200~hello\x1b[201~" + typed)
                self.tmux("kill-session", "-t", "work")
                (self.tmp / "log").unlink()

    def test_what_her_empty_field_does_not_show(self):
        """She asks at once, a command opens its menu, or it ends her. Without a sign of her own it stays unknown."""
        for kind, text, result in (("asks", "please ring", "sent"), ("menu", "/model", "sent"), ("leaves", "/exit", "sent"),
                                   ("menu", "hello", "unknown"), ("leaves", "hello", "unknown"), ("hides", "/model", "unknown"), ("hides", "hello", "unknown")):
            with self.subTest(kind=kind, text=text):
                who = self.agent(kind)
                with contextlib.redirect_stderr(io.StringIO()):
                    self.assertEqual(self.say(who, text), (200, {"version": 2, "result": result}))
                self.assertEqual(self.log(), f"\x1b[200~{text}\x1b[201~\r".encode())
                self.tmux("kill-session", "-t", "work")
                (self.tmp / "log").unlink()

    def test_the_same_word_a_moment_ago_is_not_this_one(self):
        """"Go on", and "Go on" again: the first one stands in her record, the second one still in her field."""
        who = self.agent("keeps")
        place = self.tmp / ".claude" / "projects" / "x"
        place.mkdir(parents=True)
        at = time.time() - 0.5
        (place / f"{json.loads(self.note.read_text())['sessionId']}.jsonl").write_text(json.dumps(
            {"type": "user", "origin": {"kind": "human"}, "message": {"content": "go on"}, "cwd": "/",
             "timestamp": time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(at)) + f".{int(at * 1000) % 1000:03}Z"}) + "\n")
        with contextlib.redirect_stderr(io.StringIO()):
            self.assertEqual(self.say(who, "go on")[1]["result"], "unknown")

    def test_who_is_not_ready_gets_nothing(self):
        who = self.agent(status="busy")
        self.refused(self.say(who), "working")
        for status, why in (("waiting", "question"), ("something new", "unknown"), (None, "unknown")):
            self.note.write_text(json.dumps({**json.loads(self.note.read_text()), "status": status}))
            self.refused(self.say(who), why)
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), "status": "shell"}))
        self.tmux("copy-mode", "-t", "work")
        self.refused(self.say(who), "scrolled")
        self.tmux("send-keys", "-t", "work", "-X", "cancel")
        text = self.note.read_text()
        self.note.unlink()
        self.refused(self.say(who), "unknown")
        self.note.write_text(text)
        self.assertEqual(self.say(who)[1], {"version": 2, "result": "sent"})

    def test_a_note_that_cannot_be_read_is_no_reason_for_enter(self):
        """She writes it in place. It is broken in the moment in which the key is asked for, and whole again behind that."""
        who, its = self.agent(), self.kovan.keys
        whole, of = self.note.read_text(), its.of

        def while_she_writes(process):
            self.note.write_text(whole[:-9])
            try:
                return of(process)
            finally:
                self.note.write_text(whole)
        its.of = while_she_writes
        self.refused(self.say(who), "unknown")
        its.of = of
        self.assertEqual(self.say(who)[1], {"version": 2, "result": "sent"})

    def test_what_is_refused_types_nothing(self):
        who = self.agent()
        other = self.pane("other", "exec cat")
        for text in ("", "a\x1b[A", "ş" * 8193, None):
            self.assertEqual(self.say(who, text), (400, {"version": 2, "error": "bad_text"}))
        self.assertEqual(self.say(who, id="x"), (400, {"version": 2, "error": "bad_request"}))
        self.assertEqual(self.say((who[0], other[1])), (409, {"version": 2, "error": "agent_ended"}))
        self.assertEqual(self.say(other), (409, {"version": 2, "error": "not_ready", "why": "unknown"}))
        body = {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": "x"}
        self.assertEqual(self.phone.ask("POST", "/v2/say", body, headers={})[0], 401)
        self.tmux("kill-session", "-t", "work")
        self.assertEqual(self.say(who), (409, {"version": 2, "error": "changed"}))
        self.assertEqual(self.log(), b"")


class Stopped(Disturbed):
    """Esc, once, and only for the turn that the person saw."""

    test_it_is_typed_once_and_then_sent = test_two_phones_at_once_do_not_mix = None
    test_the_same_message_while_it_is_still_typed = test_somebody_at_the_computer_types_in_between = None
    test_a_draft_at_the_computer_is_left_alone = test_what_nobody_sees_is_not_called_sent = None
    test_who_is_not_ready_gets_nothing = test_what_is_refused_types_nothing = None
    STOPPED = (200, {"version": 2, "result": "stopped", "queued": 0})

    def working(self, kind="works", turn=1000):
        who = self.agent(kind, status="busy")
        self.change(statusUpdatedAt=turn)
        return who

    def change(self, **what):
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), **what}))

    def stop(self, who, turn="1000", id=None, **headers):
        return self.phone.ask("POST", "/v2/stop", {"id": id or str(uuid.uuid4()), "pin": who[0], "process": who[1], "turn": turn}, **headers)

    def test_one_esc_ends_the_turn_that_was_seen(self):
        who, id = self.working(), str(uuid.uuid4())
        turn = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["turn"]
        self.assertEqual(turn, "1000")
        self.assertEqual(self.stop(who, turn, id), self.STOPPED)
        self.assertEqual(self.stop(who, turn, id), self.STOPPED, "the same id again")
        self.assertEqual(self.stop(who, "1001", id)[0], 400, "the same id for another turn")
        self.refused_with(self.stop(who, turn), "over")
        self.assertEqual(self.log(), b"\x1b")
        self.assertIsNone(self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["turn"])

    def refused_with(self, answer, why):
        self.assertEqual(answer, (409, {"version": 2, "error": "not_ready", "why": why}))

    def test_another_turn_goes_on(self):
        who = self.working(turn=2000)
        self.refused(self.stop(who, "1000"), "over")
        for change, why in (({"status": "waiting"}, "question"), ({"status": "idle"}, "over"), ({"status": "shell"}, "over"),
                            ({"status": None}, "unknown")):
            self.change(status="busy")
            self.change(**change)
            self.refused(self.stop(who, "2000"), why)
        self.change(status="busy")
        self.tmux("copy-mode", "-t", "work")
        self.refused(self.stop(who, "2000"), "scrolled")

    def test_she_asks_while_her_record_is_read(self):
        """A long record takes a moment. A question that opens meanwhile must not get the Esc: that would be a No."""
        real = kovan.queued
        self.addCleanup(setattr, kovan, "queued", real)
        who = self.working(turn=2000)
        for change, why in (({"status": "waiting"}, "question"), ({"statusUpdatedAt": 3000}, "over")):
            self.change(status="busy", statusUpdatedAt=2000)

            def slow(process, change=change):
                time.sleep(0.3)
                self.change(**change)
                return real(process)
            kovan.queued = slow
            self.refused_with(self.stop(who, "2000"), why)
        self.assertEqual(self.log(), b"")

    def test_the_next_turn_that_begins_at_once_is_not_ours(self):
        who = self.working("again")
        self.assertEqual(self.stop(who), self.STOPPED)
        self.assertEqual((self.log(), json.loads(self.note.read_text())["status"]), (b"\x1b", "busy"))

    def test_what_did_not_end_is_not_called_stopped(self):
        limit = say.STOPPED_S
        self.addCleanup(setattr, say, "STOPPED_S", limit)
        say.STOPPED_S = 0.5
        who, id = self.working("good"), str(uuid.uuid4())
        for _ in range(2):
            self.assertEqual(self.stop(who, id=id), (200, {"version": 2, "result": "unknown"}))
        self.assertEqual(self.log(), b"\x1b")

    def test_a_note_that_cannot_be_read_is_not_the_end(self):
        """She works on, and her note is broken from the moment of the key on."""
        limit = say.STOPPED_S
        self.addCleanup(setattr, say, "STOPPED_S", limit)
        say.STOPPED_S = 0.8
        who = self.working("breaks")
        self.assertEqual(self.stop(who), (200, {"version": 2, "result": "unknown"}))
        self.assertEqual(self.log(), b"\x1b")
        self.assertEqual(self.note.read_text(), "no json")
        self.assertIsNone(self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["turn"])

    def test_a_tap_that_was_long_on_its_way_and_what_is_no_turn(self):
        who = self.working()
        self.phone.ask("GET", "/v2/agents")
        body = {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "turn": "1000"}
        headers = self.phone.headers("POST", "/v2/stop", json.dumps(body).encode())
        time.sleep(2.4)
        self.refused(self.phone.ask("POST", "/v2/stop", body, headers=headers), "late")
        # Nothing was pressed, and she works on in the same turn: "over" would be a lie. The next tap reaches her.
        self.assertEqual(self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["turn"], "1000")
        for turn in (None, 1000, "", "x", "1" * 21, "1000 "):
            self.assertEqual(self.stop(who, turn), (400, {"version": 2, "error": "bad_request"}), turn)
        self.assertEqual(self.stop(who, headers={})[0], 401)
        self.assertEqual(self.log(), b"")


class Api(BaseHTTPRequestHandler):
    """As much of the API as Claude Code needs for an answer, and for a command that she must ask for."""

    def log_message(self, format, *args):
        pass

    def do_HEAD(self):   # noqa: N802
        self.send_response(200)
        self.end_headers()

    do_GET = do_HEAD

    def do_POST(self):   # noqa: N802
        said = json.loads(self.rfile.read(int(self.headers["Content-Length"])) or b"{}")
        last = [m for m in said["messages"] if m["role"] == "user"][-1]["content"] if "messages" in said else ""   # a word of the system can stand behind hers
        text = last if isinstance(last, str) else " ".join(b.get("text", "") for b in last if b["type"] == "text")
        # What nobody has answered comes again before the next words: only the last of them count.
        if no := re.search(r"please fail with (4[0-9]{2})(?!.*hello)", text, re.S):
            self.send_response(int(no[1]))
            self.end_headers()
            self.wfile.write(b'{"type":"error","error":{"type":"api_error","message":"on purpose"}}')
            return
        self.send_response(200)
        self.end_headers()
        if "messages" not in said or "count_tokens" in self.path:
            self.wfile.write(b'{"input_tokens":1}')
            return
        if "please wait" in text:
            time.sleep(6)
        bash = any(t["name"] == "Bash" for t in said.get("tools", []))
        if bash and "please ponder" in text:
            time.sleep(3)
        tool = bash and ("please ring" in text or "please work" in text or "please ponder" in text)
        helper = bash and "please send a helper" in text
        block = {"type": "tool_use", "id": "toolu_1", "name": "Bash", "input": {}} if tool else {"type": "text", "text": ""}
        given = json.dumps({"command": "sleep 8", "description": "Work"} if "please work" in text else {"command": "touch rung", "description": "Ring"})
        talks = [{"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": f"Sentence {n}. "}} for n in range(40)] if bash and "please talk" in text else []
        delta = {"type": "input_json_delta", "partial_json": given} if tool else {"type": "text_delta", "text": "Three tests pass."}
        read = []
        if bash and (two := re.search(r"please read two in (\S+)", text)):   # side by side, and both outside of her folder
            tool = True
            for n, name in enumerate((f"{two[1]}/one.txt", f"{two[1]}/two.txt")):
                read += [{"type": "content_block_start", "index": n, "content_block": {"type": "tool_use", "id": f"toolu_{time.time_ns()}_{n}", "name": "Read", "input": {}}},
                         {"type": "content_block_delta", "index": n, "delta": {"type": "input_json_delta", "partial_json": json.dumps({"file_path": name})}},
                         {"type": "content_block_stop", "index": n}]
        if helper:
            tool, read = True, [
                {"type": "content_block_start", "index": 0, "content_block": {"type": "tool_use", "id": f"toolu_{time.time_ns()}", "name": "Agent", "input": {}}},
                {"type": "content_block_delta", "index": 0, "delta": {"type": "input_json_delta", "partial_json": json.dumps(
                    {"description": "Ring", "prompt": "please ring", "subagent_type": "general-purpose", "run_in_background": True})}},
                {"type": "content_block_stop", "index": 0}]
        for event in (
                {"type": "message_start", "message": {
                    "id": "msg_1", "type": "message", "role": "assistant", "model": said.get("model"), "content": [],
                    "stop_reason": None, "stop_sequence": None, "usage": {"input_tokens": 1, "output_tokens": 1}}},
                *(read or ({"type": "content_block_start", "index": 0, "content_block": block}, *talks,
                           {"type": "content_block_delta", "index": 0, "delta": delta}, {"type": "content_block_stop", "index": 0})),
                {"type": "message_delta", "delta": {"stop_reason": "tool_use" if tool else "end_turn", "stop_sequence": None},
                 "usage": {"output_tokens": 5}}, {"type": "message_stop"}):
            try:
                self.wfile.write(f"event: {event['type']}\ndata: {json.dumps(event)}\n\n".encode())
            except OSError:   # she has broken off
                return
            if event in talks:
                time.sleep(0.3)


@unittest.skipUnless(CLAUDE, "NOT RUN: no Claude Code here (CLAUDE_BIN)")
class ClaudeCode(test_terminal.Live):
    def status(self):
        for _ in range(20):   # she writes her note in place, and it can be read half written
            with contextlib.suppress(ValueError):
                return [json.loads(f.read_text()).get("status") for f in (self.tmp / ".claude" / "sessions").glob("*.json")]
            time.sleep(0.02)
        self.fail("her note stays half written")

    def until(self, *status):
        end = time.monotonic() + 20
        while time.monotonic() < end and self.status() not in [[s] for s in status]:
            time.sleep(0.1)
        self.assertIn(self.status(), [[s] for s in status], self.tmux("capture-pane", "-p", "-t", "work"))
        time.sleep(0.7)

    def no_to_the_first(self):
        """It can come late, and she takes no key in its first moment."""
        end, rest = time.monotonic() + 30, 0
        while rest < 5 and time.monotonic() < end:
            if self.asks_first():
                self.tmux("send-keys", "-t", "work", "Escape")
                time.sleep(1)
            rest = rest + 1 if self.status() == ["idle"] and not self.asks_first() else 0
            time.sleep(0.2)
        self.until("idle")

    def asks_first(self):
        """Some versions begin with a question of their own, and not every one says so in her note."""
        return self.status() == ["waiting"] or "auto mode your default" in self.tmux("capture-pane", "-p", "-t", "work")

    def start(self, **settings):
        api = ThreadingHTTPServer(("127.0.0.1", 0), Api)
        threading.Thread(target=api.serve_forever, daemon=True).start()
        self.addCleanup(api.server_close)
        self.addCleanup(api.shutdown)
        work, key = (self.tmp / "w").resolve(), "none-" + "0" * 40
        work.mkdir()
        (self.tmp / ".claude").mkdir()
        (self.tmp / ".claude" / "settings.json").write_text(json.dumps(
            {"permissions": {"defaultMode": "default"}, **settings}))
        (self.tmp / ".claude.json").write_text(json.dumps({
            "hasCompletedOnboarding": True, "theme": "dark", "customApiKeyResponses": {"approved": [key[-20:]], "rejected": []},
            "projects": {str(work): {"hasTrustDialogAccepted": True, "hasCompletedProjectOnboarding": True}}}))
        who = self.pane("work", f"cd {work}; exec env -i HOME={self.tmp} PATH=/usr/bin:/bin TERM=xterm-256color LANG=en_US.UTF-8 "
                        f"ANTHROPIC_API_KEY={key} ANTHROPIC_BASE_URL=http://127.0.0.1:{api.server_port} DISABLE_AUTOUPDATER=1 "
                        f"CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC=1 {os.path.realpath(CLAUDE)}", 110, 32)
        self.until("idle", "waiting")
        return who, work

    def test_a_talk_with_her(self):
        who, work = self.start()
        ids = []

        def tell(text):
            ids.append(str(uuid.uuid4()))
            return self.phone.ask("POST", "/v2/say", {"id": ids[-1], "pin": who[0], "process": who[1], "text": text})

        def talk(**more):
            query = "&".join(f"{k}={v}" for k, v in sorted({"pin": who[0], "process": who[1], **more}.items()))
            return self.phone.ask("GET", f"/v2/talk?{query}")
        if self.asks_first():
            self.assertEqual(tell("hello")[1].get("why"), "question")
            self.tmux("send-keys", "-t", "work", "Escape")
            self.until("idle")
        empty = talk()[1]["data"]
        self.assertEqual((empty["items"], empty["more"]), ([], False))
        ids.clear()
        texts = ["Günaydın, şğüİı 🐝\nikinci satır", "\n".join(f"line {n} " + "x" * 60 for n in range(40)), "word " * 150, "! wichtig"]
        for text in texts:
            self.assertEqual(tell(text), (200, {"version": 2, "result": "sent"}), self.tmux("capture-pane", "-p", "-t", "work"))
            self.until("idle")
        self.assertEqual(talk(after=empty["cursor"])[1]["error"], "changed", "with the first word begins the record")
        self.assertEqual(tell("please ring")[0], 200)
        self.until("waiting")
        self.assertEqual(tell("yes")[1], {"version": 2, "error": "not_ready", "why": "question"})
        time.sleep(0.5)
        self.assertFalse((work / "rung").exists(), "the words of a phone answered a question")
        data = talk()[1]["data"]
        mine = [i for i in data["items"] if i["who"] == "me"]
        self.assertEqual([i["text"] for i in mine], [t.strip() for t in texts] + ["please ring"])
        self.assertEqual([i.get("said") for i in mine], ids[:5])
        self.assertEqual({i["text"] for i in data["items"] if i["who"] == "agent"}, {"Three tests pass."})
        self.assertEqual(data["doing"]["steps"], [{"tool": "Bash", "title": "Ring", "ok": None}])

    def test_she_stops_and_goes_on_with_the_next_message(self):
        who, _ = self.start()
        self.no_to_the_first()

        def post(path, **body):
            return self.phone.ask("POST", path, {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], **body})
        self.assertEqual(post("/v2/say", text="hello")[0], 200)
        self.until("idle")
        self.assertEqual(post("/v2/say", text="please wait")[1].get("result"), "sent")
        self.until("busy")
        reach = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]
        begun = time.monotonic()
        self.assertEqual(post("/v2/stop", turn=reach["turn"]), (200, {"version": 2, "result": "stopped", "queued": 0}))
        self.assertLess(time.monotonic() - begun, 3)
        self.assertEqual(self.status(), ["idle"])
        self.assertEqual(post("/v2/stop", turn=reach["turn"])[1].get("why"), "over")
        # Nothing was answered yet, so Claude Code puts the message back into her field. That is somebody's text now.
        self.assertEqual(post("/v2/say", text="next")[1].get("why"), "draft")

    def test_she_is_stopped_and_goes_on_with_what_waits(self):
        """Somebody at the computer has written to her while she worked. The stop ends her turn and not those words, and the phone hears so."""
        who, _ = self.start()
        self.no_to_the_first()

        def post(path, id=None, **body):
            return self.phone.ask("POST", path, {"id": id or str(uuid.uuid4()), "pin": who[0], "process": who[1], **body})
        self.assertEqual(post("/v2/say", text="hello")[0], 200)
        self.until("idle")
        self.assertEqual(post("/v2/say", text="please wait")[1].get("result"), "sent")
        self.until("busy")
        for text in ("one from the desk", "two from the desk"):
            self.tmux("send-keys", "-t", "work", "-l", text)
            time.sleep(0.3)
            self.tmux("send-keys", "-t", "work", "Enter")
            time.sleep(0.5)
        end = time.monotonic() + 10
        while len(talk.queued(talk.record(who[1], self.tmp)[0]) or []) < 2 and time.monotonic() < end:
            time.sleep(0.1)
        turn, id = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["turn"], str(uuid.uuid4())
        told = (200, {"version": 2, "result": "stopped", "queued": 2})
        self.assertEqual(post("/v2/stop", id, turn=turn), told)
        self.assertEqual(post("/v2/stop", id, turn=turn), told, "a phone whose answer was lost hears the same")
        end, mine = time.monotonic() + 15, []
        while "two from the desk" not in str(mine) and time.monotonic() < end:
            time.sleep(0.2)
            mine = [i["text"] for i in talk.page(*talk.record(who[1], self.tmp))["items"] if i["who"] == "me"]
        self.assertIn("one from the desk", str(mine), "she has read them")
        self.assertIn("two from the desk", str(mine))

    def test_a_turn_that_ends_in_an_error(self):
        """Her note says nothing of it. Her own record does, and no longer once somebody has gone on."""
        who, _ = self.start()
        self.no_to_the_first()

        def failed(text, before=None, right=bool):   # 400: she tries that one no second time by herself
            """What stands there when it is right; her note can be faster than her record."""
            told = self.phone.ask("POST", "/v2/say", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": text})
            self.assertEqual(told[0], 200, told)
            end = time.monotonic() + 15
            while time.monotonic() < end:
                self.until("idle")
                path, _ = talk.record(who[1], self.tmp)
                its = talk.failed(path) if path else before
                if its != before and right(its):
                    break
            return its
        self.assertEqual(self.phone.ask("POST", "/v2/say", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": "hello"})[0], 200)
        end = time.monotonic() + 15   # a good turn first, whole in her record
        while time.monotonic() < end and "Three tests pass." not in "".join(f.read_text() for f in (self.tmp / ".claude" / "projects").glob("*/*.jsonl")):
            time.sleep(0.1)
        self.until("idle")
        self.assertIsNone(talk.failed(talk.record(who[1], self.tmp)[0]))
        first = failed("please fail with 400")
        second = failed("please fail with 400 once more", first)
        self.assertTrue(first and second and first != second, (first, second))
        self.assertIsNone(failed("hello again", second, lambda its: its is None))

    def at_rest(self, **settings):
        """She, at rest, and how a phone says something to her."""
        who, work = self.start(**settings)
        self.no_to_the_first()

        def tell(text, id=None, late=0, **more):
            body = {"id": id or str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": text, **more}
            signed = self.phone.headers("POST", "/v2/say", json.dumps(body).encode(), at=self.phone.now() - late)
            return self.phone.ask("POST", "/v2/say", body, signed)
        return who, work, tell

    def record(self):
        return "".join(f.read_text() for f in (self.tmp / ".claude" / "projects").glob("*/*.jsonl"))

    def reach(self):
        return self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]

    def now(self):
        return self.reach()["now"], self.reach()["now_why"]

    SENT, WORKS = (200, {"version": 2, "result": "sent"}), (409, {"version": 2, "error": "not_ready", "why": "working"})

    def hold(self, name, its):
        """Another word or deed of the host for a while; the real one comes back at the end of the test."""
        holder = say if name.isupper() else say.Speaker
        self.addCleanup(setattr, holder, name, getattr(holder, name))
        setattr(holder, name, its)

    def test_now_she_breaks_off_and_reads_it(self):
        who, _, tell = self.at_rest()
        self.assertEqual(tell("hello", now=True), self.SENT, "at rest it is a message like any other")
        self.until("idle")
        self.assertEqual(self.now(), (False, None), "she rests: there is no button, and nothing to explain")
        self.assertEqual(tell("please talk"), self.SENT)
        self.until("busy")
        self.assertEqual(self.now(), (True, None))
        id = str(uuid.uuid4())
        self.assertEqual(tell("stop there, look here", id), self.WORKS)
        self.assertEqual(tell("not this", now="yes")[1]["error"], "bad_request")
        self.assertEqual(tell("/clear", now=True), self.WORKS, "a command of hers would take away what she works at")
        behind = str(uuid.uuid4())
        self.assertEqual(tell("too late", behind, now=True, late=3_000), self.WORKS)
        begun = time.monotonic()
        self.assertEqual(tell("stop there, look here", id, now=True), self.SENT, "the same id, after a no")
        self.assertEqual(tell("stop there, look here", id, now=True), self.SENT, "the answer was lost, and it asks again")
        self.until("idle")
        self.assertLess(time.monotonic() - begun, 7, "forty sentences take twelve seconds")
        said = [i["text"] for i in talk.page(talk.record(who[1], self.tmp)[0], "s")["items"] if i["who"] == "me"]
        self.assertEqual(said, ["hello", "please talk", "stop there, look here"])
        self.assertIn("Sentence 1.", self.record(), "what she had said stays")
        # What came too late to break her off goes under the same id when she rests, like any other, and once.
        self.assertEqual([tell("too late", behind), tell("too late", behind)], [self.SENT] * 2)
        self.until("idle")
        said = [i["text"] for i in talk.page(talk.record(who[1], self.tmp)[0], "s")["items"] if i["who"] == "me"]
        self.assertEqual(said, ["hello", "please talk", "stop there, look here", "too late"])
        self.assertNotIn("Sentence 39.", self.record())

    def test_now_a_command_runs_on_behind_her(self):
        _, _, tell = self.at_rest(permissions={"defaultMode": "default", "allow": ["Bash(sleep:*)"]})
        self.assertEqual(tell("please work"), self.SENT)
        end = time.monotonic() + 10
        while time.monotonic() < end and "$ sleep 8" not in self.tmux("capture-pane", "-p", "-t", "work"):
            time.sleep(0.1)
        time.sleep(1)
        self.assertEqual(tell("one thing more", now=True), self.SENT)
        end = time.monotonic() + 20
        while time.monotonic() < end and "completed (exit code 0)" not in self.record():
            time.sleep(0.2)
        self.assertIn("one thing more", self.record())
        self.assertIn("completed (exit code 0)", self.record(), "her command was killed")

    def test_now_hurries_nobody_elses_words(self):
        _, _, tell = self.at_rest()
        self.assertEqual(tell("please talk"), self.SENT)
        self.until("busy")
        self.tmux("send-keys", "-t", "work", "-l", "half a draft")
        time.sleep(0.5)
        self.assertEqual(tell("mine", now=True)[1].get("why"), "draft")
        self.tmux("send-keys", "-t", "work", "C-s")
        time.sleep(0.5)
        self.assertEqual(tell("mine", now=True), self.WORKS, "their draft lies aside, and there is room for one")
        self.tmux("send-keys", "-t", "work", "C-s")
        time.sleep(0.5)
        self.assertIn("half a draft", self.tmux("capture-pane", "-p", "-t", "work"))
        self.tmux("send-keys", "-t", "work", "Enter")
        time.sleep(0.5)
        self.assertEqual(tell("mine", now=True), self.WORKS, "somebody at the computer has written to her")
        self.assertEqual(self.status(), ["busy"])
        self.assertNotIn("mine", self.record())

    def test_a_question_that_opens_under_the_key_is_not_answered(self):
        """The text stood in the field and nobody asked. In the next moment she asks, and somebody at the computer empties the field. Then
        the key comes. With Enter the command would run: nobody has allowed it."""
        _, work, tell = self.at_rest()
        self.assertEqual(tell("hello"), self.SENT)
        self.until("idle")
        self.assertEqual(tell("please ring"), self.SENT)
        self.until("waiting")
        self.assertEqual(tell("yes")[1].get("why"), "question")
        real, keyed = say.Speaker.pump, []

        def pump(speaker, view, seconds, until=None, keys=b""):
            if keys in (say.SEND, say.ENTER):
                keyed.append(keys)
                self.tmux("send-keys", "-t", "work", "C-u")
                time.sleep(2)   # for a moment behind that she takes no answer at all
            return real(speaker, view, seconds, until, keys)
        self.hold("pump", pump)
        self.hold("ready", lambda speaker, now=False: None)   # as if the last look had been a moment earlier
        said = [tell("yes"), tell("1", now=True)]
        time.sleep(1)
        self.assertFalse((work / "rung").exists(), "the key of a message has allowed a command")
        self.assertEqual(self.status(), ["waiting"])
        self.assertNotIn(self.SENT, said)
        self.assertEqual(keyed, [say.SEND] * 2)

    def test_now_beside_a_slow_hook_and_a_question(self):
        """She works, the hook holds the words back, and in this time she asks. They come into her queue behind the hook."""
        _, work, tell = self.at_rest(hooks={"UserPromptSubmit": [{"hooks": [{"type": "command", "command": "sleep 5"}]}]})
        self.assertEqual(tell("please ponder"), self.SENT)
        self.until("busy")
        self.assertEqual(tell("one thing more", now=True), self.SENT)
        self.assertEqual(self.status(), ["waiting"], "this test wants a question that opened meanwhile")
        self.assertFalse((work / "rung").exists())
        self.assertIn("one thing more", self.record())

    def test_an_empty_field_is_no_proof(self):
        """ctrl+s alone lays the text aside, as it happens in a question. The field is empty then, and she has read nothing."""
        _, _, tell = self.at_rest()
        self.hold("SEND", b"\x13")
        self.assertEqual(tell("hello"), (200, {"version": 2, "result": "unknown"}))
        self.assertNotIn("hello", self.record())

    def test_a_slow_hook_of_the_owner_is_waited_for(self):
        """Her field is empty at once, and the words come into her record when the hook has ended."""
        _, _, tell = self.at_rest(hooks={"UserPromptSubmit": [{"hooks": [{"type": "command", "command": "sleep 5"}]}]})
        self.assertEqual(tell("hello"), self.SENT)
        self.assertIn("hello", self.record())

    def untried(self):
        """A Claude Code of tomorrow: the same one, and nobody has written it down."""
        self.addCleanup(setattr, talk, "SENDS", talk.SENDS)
        talk.SENDS = set()

    def learned(self):
        try:
            return [one["sends"] for one in json.loads((self.tmp / "phones" / "keys.json").read_text()).values()]
        except FileNotFoundError:
            return []


    def test_a_new_version_is_learned_at_rest(self):
        _, _, tell = self.at_rest()
        self.untried()
        self.assertEqual(self.now(), (False, None), "she rests: no version stands in the way of anything")
        self.assertEqual(tell("/context"), self.SENT, "a command teaches nothing")
        self.until("idle")
        self.assertEqual(self.learned(), [])
        self.assertEqual(tell("hello"), self.SENT)
        self.assertIn("hello", self.record())
        self.assertEqual(self.learned(), [True])
        self.until("idle")
        self.assertEqual(tell("please talk"), self.SENT)
        self.until("busy")
        self.assertEqual((self.now(), tell("mine", now=True)), ((False, "untried"), self.WORKS), "that it sends does not say what it does in a question")
        for was, why in (({"sends": False}, "fails"), ({"sends": False, "at_ms": self.store.clock() - keys.NO_MS}, "untried")):
            its = json.loads((self.tmp / "phones" / "keys.json").read_text())
            (self.tmp / "phones" / "keys.json").write_text(json.dumps({version: {**one, **was} for version, one in its.items()}))
            self.assertEqual(self.now(), (False, why))
        note, its = next((self.tmp / ".claude" / "sessions").glob("*.json")), keys.Keys(self.tmp / "phones", self.store.clock)
        whole, process = note.read_text(), self.who("work")[1]
        self.assertEqual(its.why_not_now(process), "untried")
        for broken in (whole + "}", whole[:-9], json.dumps({**json.loads(whole), "version": None})):   # she writes it in place
            note.write_text(broken)
            self.assertIsNone(its.why_not_now(process))
        note.write_text(whole)

    def test_a_key_that_does_nothing_any_more(self):
        _, _, tell = self.at_rest()
        self.untried()
        self.hold("SEND", b"\x1b[24~")   # F12
        self.assertEqual(tell("hello"), self.SENT, "the text stood there, and went by Enter")
        self.until("idle")
        self.assertEqual((self.record().count('"content":"hello"'), self.learned()), (1, [False]))
        begun = time.monotonic()
        self.assertEqual(tell("hello again"), self.SENT)
        self.assertLess(time.monotonic() - begun, 3, "it is not tried a second time")

    def test_a_key_that_does_something_else(self):
        """It lays the text aside. The person hears that nobody knows, once, and the next message goes by Enter."""
        _, _, tell = self.at_rest()
        self.untried()
        self.hold("SEND", b"\x13")
        self.assertEqual(tell("hello"), (200, {"version": 2, "result": "unknown"}))
        self.assertEqual(self.learned(), [False])
        self.assertEqual(tell("once more"), self.SENT)

    def test_a_slow_moment_teaches_no_lie(self):
        """The look at her record is over before the words stand there. They went by her key all the same: no Enter comes behind it."""
        _, _, tell = self.at_rest()
        self.untried()

        def slow(speaker, view, text, since_ms):
            end = time.monotonic() + 10
            while "hello" not in self.record() and time.monotonic() < end:
                time.sleep(0.1)
            return False
        self.hold("taken", slow)
        real, pressed = say.Speaker.pump, []
        self.hold("pump", lambda speaker, view, seconds, until=None, keys=b"": pressed.append(keys) or real(speaker, view, seconds, until, keys))
        self.assertEqual(tell("hello"), self.SENT)
        self.assertEqual((self.learned(), say.ENTER in pressed, say.SEND in pressed), ([True], False, True))

    def test_a_no_holds_for_a_day(self):
        now = [1_800_000_000_000]
        its = keys.Keys(self.tmp, lambda: now[0])
        self.untried()
        (self.tmp / "keys.json").write_text(json.dumps({"9.9.1": {"sends": False, "at_ms": now[0]}, "9.9.2": {"sends": True, "at_ms": now[0]}, "9.9.3": "no"}))
        self.assertEqual([its.of_version(v) for v in ("9.9.1", "9.9.2", "9.9.3", "9.9.4", None)], [keys.ENTER, keys.LEARNED, keys.NEW, keys.NEW, keys.ENTER])
        now[0] += keys.NO_MS
        self.assertEqual([its.of_version(v) for v in ("9.9.1", "9.9.2")], [keys.NEW, keys.LEARNED])

    def test_a_question_teaches_nothing(self):
        _, work, tell = self.at_rest()
        self.untried()
        self.tmux("send-keys", "-t", "work", "-l", "please ring")
        self.tmux("send-keys", "-t", "work", "Enter")
        self.until("waiting")
        self.hold("ready", lambda speaker, now=False: None)
        self.hold("SEND", b"\x13")   # so the text is not in her record, for whatever reason
        self.assertEqual(tell("yes")[1].get("result"), "unknown")
        self.assertEqual(self.learned(), [])
        self.assertFalse((work / "rung").exists())

    def test_the_computer_says_by_which_key(self):
        self.at_rest()

        def said():
            with contextlib.redirect_stdout(io.StringIO()) as out:
                self.assertEqual(cli.main(["--state-dir", str(self.tmp / "phones"), "check"]), 0)
            return out.getvalue()
        self.assertIn(cli.KEY[keys.TRIED], said())
        self.untried()
        self.assertIn(cli.KEY[keys.NEW], said())
        (self.tmp / ".claude" / "keybindings.json").write_text('{"bindings": [{"bindings": {"ctrl+s": "chat:submit"}}]}')
        self.assertIn(cli.KEY[keys.ENTER], said())
        self.assertIn("keybindings.json", said())

    def test_a_version_that_nobody_tried_and_keys_of_the_owner(self):
        who, _, tell = self.at_rest()
        self.assertTrue(talk.sends(who[1], self.tmp), "this Claude Code is not in talk.SENDS: try her key first, then write her in")
        note = next((self.tmp / ".claude" / "sessions").glob("*.json"))
        copy = self.tmp / "other" / ".claude" / "sessions"
        copy.mkdir(parents=True)
        for version in ("2.1.345", "2.1.3540", "3.0.0", "", None):
            (copy / note.name).write_text(json.dumps({**json.loads(note.read_text()), "version": version}))
            self.assertFalse(talk.sends(who[1], self.tmp / "other"), version)
        own = self.tmp / ".claude" / "keybindings.json"
        own.write_text(json.dumps({"bindings": [{"context": "Chat", "bindings": {"ctrl+g": "chat:externalEditor"}}]}))
        self.assertTrue(talk.sends(who[1], self.tmp))
        for key, ours in (("ctrl+shift+k", False), ("ctrl+shift+enter", False), ("ctrl+space", False), ("ctrl-shift-tab", False), ("ctrl+k ctrl+t", False),
                          ("ctrl+s", True), ("ctrl+x ctrl+e", True), ("ctrl+k ctrl+s", True), ("CTRL-X", True), ("ctrl+shift+s", True)):
            own.write_text(json.dumps({"bindings": [{"context": "Chat", "bindings": {key: "chat:submit"}}]}))
            self.assertEqual((talk.own_keys(self.tmp), talk.sends(who[1], self.tmp)), (ours, not ours), key)
        own.write_text(json.dumps({"bindings": [{"context": "Chat", "bindings": {"ctrl+k": "chat:sendNow"}}]}))
        self.assertTrue(talk.own_keys(self.tmp))
        own.write_text(json.dumps({"bindings": [{"context": "Chat", "bindings": {"Control+S": "chat:submit"}}]}))
        self.assertFalse(talk.sends(who[1], self.tmp))
        self.assertEqual(tell("please talk"), self.SENT, "at rest it goes as before")
        self.until("busy")
        self.assertEqual((self.now(), tell("mine", now=True)), ((False, "own_keys"), self.WORKS), "Enter is no key for an agent at work")

    def test_a_command_that_opens_a_menu_and_the_one_that_ends_her(self):
        who, _ = self.start()
        self.no_to_the_first()
        for text in ("/model", "/exit"):
            self.assertEqual(Disturbed.say(self, who, text), (200, {"version": 2, "result": "sent"}), text)
            if text == "/model":
                self.assertEqual(Disturbed.say(self, who, "hello")[1]["error"], "not_ready", "her menu gets no message")
                self.tmux("send-keys", "-t", "work", "Escape")
                self.until("idle")

    def test_no_from_the_phone_and_no_at_the_desk(self):
        """The hook inside Claude Code itself. A yes is for a person: a test gives it at the computer alone, and for a `touch` of its own."""
        program = Path(__file__).parent.parent / "server" / "kovan-app"
        command = f"{sys.executable} -B {program} --state-dir {self.tmp}/phones hook claude"
        who, work = self.start(**ask.settings(command))
        self.no_to_the_first()

        def post(path, **body):
            return self.phone.ask("POST", path, {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], **body})

        def question():
            self.assertEqual(post("/v2/say", text="please ring")[1].get("result"), "sent")
            end = time.monotonic() + 10
            while time.monotonic() < end:
                q = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["question"]
                if q:
                    self.until("waiting")
                    return q
            self.fail(self.tmux("capture-pane", "-p", "-t", "work"))
        self.assertEqual(post("/v2/say", text="hello")[0], 200)
        self.until("idle")
        q = question()
        self.assertEqual((q["command"], q["detail"], q["answerable"]), ("touch rung", "Ring", True))
        self.assertEqual(post("/v2/answer", hash=q["hash"], n=2), (200, {"version": 2, "result": "sent"}))
        self.until("idle")
        self.assertIn("No, answered on the phone.", self.tmux("capture-pane", "-p", "-t", "work"))

        def refused():
            path, _ = talk.record(who[1], self.tmp)
            return [(w["ran"], w["refused"]) for i in talk.page(path, "s")["items"] if (w := i.get("work"))]
        end = time.monotonic() + 10   # her note can be faster than her record
        while refused() != [(0, 1)] and time.monotonic() < end:
            time.sleep(0.1)
        self.assertEqual(refused(), [(0, 1)], "the talk says that something ran after a No")
        q = question()
        self.tmux("send-keys", "-t", "work", "Escape")
        time.sleep(0.5)
        self.assertEqual(post("/v2/answer", hash=q["hash"], n=2), (409, {"version": 2, "error": "question_changed", "by": "desk"}))
        self.assertFalse((work / "rung").exists())
        # "Yes" at the computer, where a played model asks for a harmless command. She lets the hook run on then, and asks the next thing.
        def shown():
            return self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["question"]

        def following():   # she goes on by herself, and asks the next thing in a moment
            end = time.monotonic() + 15
            while not (q := shown()) and time.monotonic() < end:
                if self.status() == ["idle"]:
                    time.sleep(1)
                    return shown() or question()
                time.sleep(0.1)
            return q
        for late in (False, True):
            q = following()
            time.sleep(1.2)
            self.tmux("send-keys", "-t", "work", "1")
            if late:   # the No of a phone that shows the question still
                self.assertEqual(post("/v2/answer", hash=q["hash"], n=2), (409, {"version": 2, "error": "question_changed", "by": "desk"}))
            end = time.monotonic() + 8
            while (now := shown()) and now["hash"] == q["hash"]:
                self.assertLess(time.monotonic(), end, "it stays on the phone, and before the next one")
                time.sleep(0.1)
            while not (work / "rung").exists():
                self.assertLess(time.monotonic(), end)
                time.sleep(0.1)
            (work / "rung").unlink()
            self.assertEqual(post("/v2/answer", hash=q["hash"], n=2), (409, {"version": 2, "error": "question_changed", "by": "desk"}))
        q = following()
        self.assertEqual(post("/v2/answer", hash=q["hash"], n=2), (200, {"version": 2, "result": "sent"}), "a living one takes its answer")
        time.sleep(1)
        self.assertFalse((work / "rung").exists())

    def test_a_question_of_a_helper(self):
        """Claude Code shows it at the computer only when its hook has ended. So it ends when somebody is there."""
        program = Path(__file__).parent.parent / "server" / "kovan-app"
        who, _ = self.start(**ask.settings(f"{sys.executable} -B {program} --state-dir {self.tmp}/phones hook claude"))
        self.no_to_the_first()
        types = self.person("work")
        self.assertEqual(self.phone.ask("POST", "/v2/say", {
            "id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "text": "please send a helper"})[1].get("result"), "sent")

        def shown():
            return self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["question"]
        end = time.monotonic() + 15
        while not (q := shown()) and time.monotonic() < end:
            time.sleep(0.1)
        self.assertEqual((q or {}).get("command"), "touch rung", self.tmux("capture-pane", "-p", "-t", "work"))
        end = time.monotonic() + ask.THERE_S + 2
        while time.monotonic() < end:
            self.assertEqual((shown() or {}).get("hash"), q["hash"], "nobody has touched anything")
            time.sleep(0.2)
        self.assertNotIn("Do you want", self.tmux("capture-pane", "-p", "-t", "work"), "then it needs no hook that lets go")
        types(b"\x02")   # a key for the terminal itself
        end = time.monotonic() + ask.THERE_S + ask.REST_MS / 1000 + 5
        while "Do you want" not in self.tmux("capture-pane", "-p", "-t", "work") and time.monotonic() < end:
            time.sleep(0.1)
        self.assertIn("Do you want", self.tmux("capture-pane", "-p", "-t", "work"))
        self.assertIsNone(shown())

    def test_two_questions_at_the_same_moment(self):
        """She asks for two files side by side, with a hook for each. Neither may go because of the other."""
        program = Path(__file__).parent.parent / "server" / "kovan-app"
        who, _ = self.start(**ask.settings(f"{sys.executable} -B {program} --state-dir {self.tmp}/phones hook claude"))
        self.no_to_the_first()

        def post(path, **body):
            return self.phone.ask("POST", path, {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], **body})

        def shown():
            return self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"][0]["panes"][0]["reach"]["question"]

        def stands(q, seconds):
            end = time.monotonic() + seconds
            while time.monotonic() < end:
                self.assertEqual((shown() or {}).get("hash"), q["hash"], "nobody has answered it")
                time.sleep(0.1)
        (outside := self.tmp / "outside").mkdir()
        for name in ("one.txt", "two.txt"):
            (outside / name).write_text(name)

        def both():
            self.assertEqual(post("/v2/say", text=f"please read two in {outside}")[1].get("result"), "sent")
            end = time.monotonic() + 10
            while not (one := shown()) and time.monotonic() < end:
                time.sleep(0.1)
            self.assertIsNotNone(one, self.tmux("capture-pane", "-p", "-t", "work"))
            stands(one, 3)
            return one
        one = both()
        self.assertEqual(post("/v2/answer", hash=one["hash"], n=2), (200, {"version": 2, "result": "sent"}))
        two = shown()
        self.assertNotEqual((two or one)["hash"], one["hash"], "the other one waits still")
        self.assertNotEqual(two["title"] + str(two["detail"]) + str(two["command"]), one["title"] + str(one["detail"]) + str(one["command"]))
        stands(two, 3)
        self.assertEqual(self.status(), ["waiting"])
        self.tmux("send-keys", "-t", "work", "Escape")
        end = time.monotonic() + 5
        while shown() and time.monotonic() < end:
            time.sleep(0.1)
        self.assertIsNone(shown())
        self.until("idle")
        both()   # and now the first of them is answered at the computer, by a person who may read this file
        screen = self.tmux("capture-pane", "-p", "-t", "work").partition("Do you want")[0][-400:]
        first, second = sorted(("one.txt", "two.txt"), key=lambda name: name not in screen)   # either can be the first on the screen
        self.assertIn(first, screen)
        self.assertNotIn(second, screen)
        self.tmux("send-keys", "-t", "work", "1")
        end = time.monotonic() + 5
        while second not in str(shown()) and time.monotonic() < end:
            time.sleep(0.1)
        two = shown()
        self.assertIn(second, str(two), "the dead one stands before the living one")
        stands(two, 3)
        self.assertEqual(self.status(), ["waiting"])
        self.assertEqual(post("/v2/answer", hash=two["hash"], n=2), (200, {"version": 2, "result": "sent"}))


if __name__ == "__main__":
    unittest.main()
