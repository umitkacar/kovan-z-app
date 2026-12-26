"""Questions of Claude Code and the answers to them. The hook is the real one, started by a stand-in in a real pane that does
what Claude Code does: the first answer counts, and whoever loses is told. The number of answers is counted on both sides."""

import contextlib
import http.client
import io
import json
import os
import shlex
import socket
import subprocess
import sys
import tempfile
import threading
import time
import unicodedata
import unittest
import uuid
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import alerts, ask, cli, signed  # noqa: E402
from kovan_app.kovan import touched_ms  # noqa: E402
from kovan_app.screen import core_path  # noqa: E402

V2 = Path(__file__).parent / "contract" / "v2"
PROGRAM = Path(__file__).parent.parent / "server" / "kovan-app"


def bash(command, **more):
    return {"tool_name": "Bash", "tool_input": {"command": command, **more}}


class Described(unittest.TestCase):
    def test_a_command_stands_there_whole(self):
        q = ask.described(bash("swift test\n  && rm x", description="Run the tests"))
        self.assertEqual((q["title"], q["detail"], q["command"], q["command_cut"], q["command_altered"]),
                         ("Run this command?", "Run the tests", "swift test\n  && rm x", False, False))
        self.assertEqual([(c["n"], c["role"]) for c in q["choices"]], [(1, "allow"), (2, "deny")])
        self.assertIn("dangerouslyDisableSandbox", ask.described(bash("ls", dangerouslyDisableSandbox=True))["command"])

    def test_what_is_not_as_it_has_to_be_stands_as_it_came(self):
        """A card without the command, or with a part of the change, and a yes below it: that is a yes for something that nobody has seen."""
        edit = {"old_string": "a", "new_string": "b"}
        for tool, given in (("Bash", {}), ("Bash", {"command": 17}), ("Bash", {"command": ["rm", "-r", "x"]}), ("Bash", "rm -r x"), ("Bash", {"command": " \n"}),
                            ("Write", {"file_path": "/a", "content": 5}), ("Write", {"file_path": "/a"}), ("Write", {"content": "x"}), ("Write", {"file_path": "", "content": "x"}),
                            ("Edit", {"file_path": "/a", "old_string": "a"}), ("Edit", {"file_path": "/a", "new_string": "b"}), ("Edit", edit), ("Edit", {"file_path": "", **edit}),
                            ("MultiEdit", {"file_path": "/a", "edits": "x"}), ("MultiEdit", {"file_path": "/a", "edits": []}), ("MultiEdit", {"file_path": "/a"}),
                            ("MultiEdit", {"file_path": "/a", "edits": [edit, "x"]}), ("MultiEdit", {"file_path": "/a", "edits": [edit, {"old_string": "c", "new_string": 9}]}),
                            ("Write", {"file_path": "/a\n/b", "content": "x"}), ("Write", {"file_path": "  ", "content": "x"}), ("Edit", {"file_path": "/a\n- x\n+ y", **edit}),
                            ("MultiEdit", {"file_path": "/a\n/b", "edits": [edit]}), ("", {"q": 1}), (" ", {"q": 1}), (["Bash"], {"command": "ls"}), (None, {"q": 1}),
                            ("WebFetch", "https://a.example"), ("mcp__a__b", None)):
            q = ask.described({"tool_name": tool, "tool_input": given})
            self.assertEqual((q["command_altered"], [c["role"] for c in q["choices"]]), (True, ["deny"]), (tool, given))
            self.assertEqual(json.loads(q["command"]), given, "as it came, and whole")

    def test_a_tool_without_a_name(self):
        self.assertEqual([c["role"] for c in ask.described({"tool_input": {"q": 1}})["choices"]], ["deny"])

    def test_what_nobody_knows_is_said(self):
        """She learns new things to set every week. The card names each one that it does not know how to say."""
        edit = {"old_string": "a", "new_string": "b"}
        for tool, given, shown in (
                ("Bash", {"command": "ls", "timeout": 600000, "description": "Look"}, 'ls\n{"timeout": 600000}'),
                ("Bash", {"command": "ls", "description": ["x"]}, 'ls\n{"description": ["x"]}'),
                ("Write", {"file_path": "/a", "content": "x", "mode": "777"}, '/a\nx\n{"mode": "777"}'),
                ("Edit", {"file_path": "/a", **edit, "also": "c"}, '/a\n- a\n+ b\n{"also": "c"}'),
                ("Edit", {"file_path": "/a", **edit, "replace_all": "all"}, '/a\n- a\n+ b\n{"replace_all": "all"}'),
                ("Edit", {"file_path": "/a", **edit, "replace_all": False}, "/a\n- a\n+ b"),
                ("Edit", {"file_path": "/a", "old_string": "a\nb", "new_string": "", "replace_all": True}, "/a\n- a\n- b\n+ \n(everywhere in the file)"),
                ("MultiEdit", {"file_path": "/a", "edits": [edit, {"old_string": "c", "new_string": "d\ne", "replace_all": True, "also": 1}], "then": "run"},
                 '/a\n- a\n+ b\n- c\n+ d\n+ e\n(everywhere in the file)\n{"also": 1}\n{"then": "run"}')):
            before = json.dumps(given)
            q = ask.described({"tool_name": tool, "tool_input": given})
            self.assertEqual((q["command"], q["command_altered"], [c["role"] for c in q["choices"]]), (shown, False, ["allow", "deny"]), (tool, given))
            self.assertEqual(json.dumps(given), before, "her own words are not touched")
        self.assertEqual(ask.described({"tool_name": "ExitPlanMode", "tool_input": {"plan": "First a.\nThen b.", "x": 1}})["command"], "First a.\nThen b.")
        self.assertEqual(json.loads(ask.described({"tool_name": "ExitPlanMode", "tool_input": {"plan": 3}})["command"]), {"plan": 3})

    def test_her_own_words_say_that_they_were_cut(self):
        for words, shown in (("a" * 500, "a" * 500), ("a" * 501, "a" * 499 + "\u2026"), ("", None)):
            self.assertEqual(ask.described(bash("ls", description=words))["detail"], shown)

    def test_a_name_that_is_cut_or_written_out_has_no_yes(self):
        for name, cut, altered in (("mcp__a__" + "x" * 112, False, False), ("mcp__a__" + "x" * 113, True, False), ("mcp__a__\u202eb", False, True)):
            q = ask.described({"tool_name": name, "tool_input": {"q": 1}})
            self.assertEqual((q["command_cut"], q["command_altered"], len(q["choices"])), (cut, altered, 2 if not cut and not altered else 1), ascii(name))

    def test_what_cannot_be_seen_whole_cannot_be_allowed(self):
        for command, cut, altered in (("x" * 8193, True, False), ("ls \u202e txt.sh", False, True), ("a\u200bb", False, True),
                                      ("a\rrm -r b", False, True), ("a\x1b[8mb", False, True), ("a\u2028b", False, True),
                                      ("a\U000e0041b", False, True), ("a\ud800b", False, True)):
            q = ask.described(bash(command))
            self.assertEqual((q["command_cut"], q["command_altered"], [c["role"] for c in q["choices"]]), (cut, altered, ["deny"]), ascii(command))
            json.dumps(q, ensure_ascii=False).encode()
        self.assertEqual(ask.described(bash("ls \u202e x"))["command"], "ls \\u202e x")
        self.assertEqual(ask.described(bash("a" + " " * 200 + "; rm b"))["command"], "a" + " " * 200 + "; rm b")

    def test_no_sign_that_nobody_sees_is_left_out(self):
        """The list is one of numbers. What Unicode calls a control, a format or for private use belongs into it, and so do some letters without ink."""
        kinds = {"Cc", "Cf", "Cs", "Co", "Zl", "Zp"}
        blank = [*map(chr, (0x034F, 0x115F, 0x1160, 0x17B4, 0x17B5, 0x180B, 0x180C, 0x180D, 0x180F, 0x2800, 0x3164, 0xFFA0, 0xFFFC, *range(0xFE00, 0xFE10)))]
        for sign in [chr(n) for n in range(sys.maxunicode + 1) if unicodedata.category(chr(n)) in kinds and chr(n) not in "\n\t"] + blank:
            if ask.written_out(f"a{sign}b") != f"a{ask.number(sign)}b":
                self.fail(f"U+{ord(sign):04X} stands there as it is")

    def test_a_heap_of_marks_covers_nothing(self):
        """They are drawn over the lines around them: "rm" in the line between could not be read, and a yes stood below it."""
        heap = "echo a" + "\u033f" * 30 + "\nrm -r x\necho b" + "\u0333" * 30
        q = ask.described(bash(heap, description="Say a" + "\u0333" * 9))
        self.assertEqual((q["command_altered"], [c["role"] for c in q["choices"]]), (True, ["deny"]))
        self.assertTrue(q["command"].startswith("echo a\\u033f\\u033f") and "\nrm -r x\n" in q["command"])
        self.assertEqual(q["detail"], "Say a" + "\\u0333" * 9, "her own words stand over nothing either")
        for command, shown in (("a\u033f\u033fb", "a\\u033f\\u033fb"), ("-\u0338", "-\\u0338"), ("\u0301x", "\\u0301x"), ("a\n\u0301", "a\n\\u0301"),
                               ("a\u20dd", "a\\u20dd"), ("a\u034fb", "a\\u034fb"), ("\u0e01" + "\u0e49" * 3, "\u0e01" + "\\u0e49" * 3),
                               ("\u0e01" + "\u0e34" * 3, "\u0e01" + "\\u0e34" * 3), ("\u0e81" + "\u0eb4" * 3, "\u0e81" + "\\u0eb4" * 3),
                               ("\u0f40" + "\u0f71" * 3, "\u0f40" + "\\u0f71" * 3),
                               ("\u0f40\u0f77\u0f79\u0f71", "\u0f40\\u0f77\\u0f79\\u0f71"), ("\u1780" + "\u17d2\u1780" * 3, "\u1780" + "\\u17d2\u1780" * 3),
                               ("\u0915" + "\u0e34" * 3, "\u0915" + "\\u0e34" * 3), ("\u1780" + "\u17d2\u1780\u17c9" * 3, "\u1780" + "\\u17d2\u1780\u17c9" * 3),
                               ("\U00011107" + "\U00011133\U00011107" * 3, "\U00011107" + "\\U00011133\U00011107" * 3), ("\u1b13\u1b6d", "\u1b13\\u1b6d"),
                               ("\u101c" + "\u102d" * 7, "\u101c" + "\\u102d" * 7),
                               ("r\u0e49m", "r\\u0e49m"), ("rm \u0e49", "rm \\u0e49"), ("$\u064e", "$\\u064e"), ("\u0e34x", "\\u0e34x"), ("\u2014\u0e49", "\u2014\\u0e49"),
                               ("\u0915\ua8f0", "\u0915\\ua8f0"), ("\u0915\u1cd0", "\u0915\\u1cd0"), ("a\U0001d11fb", "a\\U0001d11fb"),
                               ("\ua995\ua9bd", "\ua995\\ua9bd"), ("a\u2dffb", "a\\u2dffb"), ("\U00012031", "\\U00012031"), ("\U00011cb2", "\\U00011cb2")):
            q = ask.described(bash(command))
            self.assertEqual((q["command"], q["command_altered"], [c["role"] for c in q["choices"]]), (shown, True, ["deny"]), ascii(command))

    def test_a_name_stays_in_its_line(self):
        """It stands below a question on the same page. What people call things stays as it is, also what a command may not hold."""
        heap = "\\u033f" * 30
        for name, shown in (("H" + "\u033f" * 30, "H" + heap), ("H" + "\u033f\ufe0f" * 9, "H" + "\\u033f\\ufe0f" * 9), ("1\ufe0f\u20e3" + "\u033f" * 30, "1\ufe0f\u20e3" + heap),
                            ("a\u20dd", "a\\u20dd"), *((n, n) for n in ("Bah\u00e7e I\u015f\u0131klar\u0131", "Bahc\u0327e", "\u2699\ufe0f build", "1\ufe0f\u20e3 first",
                                                                "\U0001f469\u200d\U0001f4bb Ada", "\u1019\u103c\u1014\u103a\u1019\u102c", "\ua995\ua9bd", ""))):
            self.assertEqual(ask.in_its_line(name), shown, ascii(name))

    def test_a_long_text_is_not_waited_for(self):
        """Only the beginning is shown, so only that is gone through. What is just as long as a card can hold keeps its yes."""
        text = "Tie\u0302\u0301ng Vie\u0323\u0302t, \u011f\u00fc\u015f\u0131\u00f6\u00e7 "   # with its marks apart, as a Mac writes it
        begun = time.monotonic()
        for tool, given in (("Bash", {"command": text * 100_000, "description": text * 100_000}), ("Write", {"file_path": "/a", "content": text * 100_000}),
                            (text * 100_000, {"a": 1})):
            q = ask.described({"tool_name": tool, "tool_input": given})
            self.assertEqual((q["command_cut"], [c["role"] for c in q["choices"]]), (True, ["deny"]))
            self.assertLessEqual((len(q["command"]), len(q["tool"]), len(q["title"]), len(q["detail"] or "")), (ask.COMMAND_MAX, ask.NAME_MAX, 200, 500))
        self.assertLess(time.monotonic() - begun, 3)
        for more, roles in ((0, ["allow", "deny"]), (1, ["deny"])):
            q = ask.described(bash("x" * (ask.COMMAND_MAX + more)))
            self.assertEqual((q["command_cut"], [c["role"] for c in q["choices"]]), (bool(more), roles))

    def test_a_heap_stops_nothing(self):
        """To put them in order takes some Pythons the square of their number: 64,000 took 18 s, and nobody could stop her meanwhile."""
        heap = "a" + "\u0345" * 100_000 + "\u0334" * 100_000
        began = time.monotonic()
        q = ask.described(bash(heap + "\nrm -r x"))
        self.assertLess(time.monotonic() - began, 5)
        self.assertTrue(q["command_altered"] and q["command_cut"])

    def test_what_people_write_stays(self):
        for words in ("\u015eu \u00e7\u0131\u011f gibi b\u00fcy\u00fcyen \u0130\u015f", "Ti\u1ebfng Vi\u1ec7t \u1ead \u1eef", "\u1eb9\u0301 \u1ecd\u0300", "\u0437\u0430\u0301\u043c\u043e\u043a",
                      "\u05d1\u05b0\u05bc\u05e8\u05b5\u05d0\u05e9\u05b4\u05c1\u0596\u05d9\u05ea", "\u0625\u0650\u0646\u0651\u064e", "\u0e19\u0e49\u0e33\u0e17\u0e35\u0e48", "\u0e99\u0eb5\u0ec9", "\u179f\u17d2\u178f\u17d2\u179a\u17b8", "\u0f66\u0f92\u0fb2\u0f71\u0f74",
                      "\u0939\u093f\u0928\u094d\u0926\u0940 \u090f\u0915\u094d\u0938\u094d\u091f\u094d\u0930\u093e",
                      "\u1019\u103c\u1014\u103a\u1019\u102c \u1000\u103b\u103d\u1014\u103a\u102f\u1015\u103a \u101c\u103b\u103e\u102d\u102f\u1037", "\u304c\u304e\u3071", "\ud55c\uad6d\uc5b4", "\U0001f44d"):
            for form in ("NFC", "NFD"):
                text = unicodedata.normalize(form, words)
                q = ask.described(bash(text))
                self.assertEqual((q["command"], q["command_altered"], len(q["choices"])), (text, False, 2), ascii(text))

    def test_files_and_other_tools(self):
        q = ask.described({"tool_name": "Edit", "tool_input": {"file_path": "/w/a.py", "old_string": "a\nb", "new_string": "c", "replace_all": True}})
        self.assertEqual(q["command"], "/w/a.py\n- a\n- b\n+ c\n(everywhere in the file)")
        q = ask.described({"tool_name": "Write", "tool_input": {"file_path": "/w/a.py", "content": "x\n"}})
        self.assertEqual((q["title"], q["command"]), ("Write this file?", "/w/a.py\nx\n"))
        q = ask.described({"tool_name": "mcp__mail__send", "tool_input": {"to": "ü"}})
        self.assertEqual((q["title"], json.loads(q["command"])), ("Use mcp__mail__send?", {"to": "ü"}))
        for tool, kind in (("ExitPlanMode", "plan"), ("AskUserQuestion", "choice")):
            q = ask.described({"tool_name": tool, "tool_input": {"plan": "1. a"}})
            self.assertEqual((q["kind"], q["answerable"], q["choices"]), (kind, False, []))
        for strange in ({}, {"tool_name": None, "tool_input": 5}, {"tool_name": "MultiEdit", "tool_input": {"edits": [1, {}]}}):
            self.assertTrue(ask.described(strange)["title"])

    def test_her_own_questions_are_read_in_lines(self):
        """Not as the input of a tool: a voice said every bracket of it. Nothing is left out without a word."""
        def shown(given):
            return ask.described({"tool_name": "AskUserQuestion", "tool_input": given})
        colour = {"question": "Which colour?", "header": "Colour", "multiSelect": False,
                  "options": [{"label": "Red", "description": "a warm one"}, {"label": "Blue", "description": ""}]}
        days = {"question": "Which days?", "header": "", "multiSelect": True, "options": [{"label": "Monday", "description": "early"}]}
        q = shown({"questions": [colour, days]})
        self.assertEqual(q["command"], "[Colour] Which colour?\n- Red: a warm one\n- Blue\n\nWhich days? (more than one can be chosen)\n- Monday: early")
        self.assertEqual((q["kind"], q["answerable"], q["choices"], q["command_altered"]), ("choice", False, [], False))
        self.assertEqual(shown({"questions": [{**colour, "question": "a\u202eb"}]})["command"][:20], "[Colour] a\\u202eb\n- ")
        self.assertEqual(shown({"questions": [days], "answers": {}, "metadata": {"source": "x"}})["command"].split("\n"),
                         ["Which days? (more than one can be chosen)", "- Monday: early", "", '{"metadata": {"source": "x"}}'])
        self.assertEqual(shown({"questions": [{**colour, "options": [{"label": "a\nb", "description": "c\n- Green: not offered"}]}]})["command"],
                         "[Colour] Which colour?\n- a\n  b: c\n  - Green: not offered", "a line end makes no choice that is none")
        self.assertEqual(shown({"questions": [{**colour, "header": "x\ny", "question": "Which?\n- Green: not offered\n\nAnd now?"}]})["command"],
                         "[x\n  y] Which?\n  - Green: not offered\n  \n  And now?\n- Red: a warm one\n- Blue", "nor one more question")
        for strange in ({}, {"questions": []}, {"questions": "x"}, {"questions": [{**colour, "new": 1}]},
                        {"questions": [{**colour, "question": 5}]}, {"questions": [{**colour, "question": ""}]}, {"questions": [{**colour, "options": None}]},
                        {"questions": [{**colour, "multiSelect": "yes"}]}, {"questions": [{**colour, "options": [{"label": "Red", "preview": "x"}]}]},
                        {"questions": [{**colour, "options": ["Red"]}]}, {"questions": [{**colour, "options": [{"description": "no label"}]}]}):
            self.assertEqual(json.loads(shown(strange)["command"]), strange, "another shape stands there whole, as it came")

    def test_the_words_of_the_host_have_a_code(self):
        """A phone says them in its own language. It finds them by their line and at its end, so that nothing of hers is taken for one."""
        several, everywhere = ask.OWN_WORDS["several"], ask.OWN_WORDS["everywhere"]
        one = {"question": f"Which?\n{several}", "header": "Days", "multiSelect": True, "options": [{"label": f"a {several}"}]}
        for tool, given, codes in (("AskUserQuestion", {"questions": [one, {**one, "multiSelect": False}, one]}, [("several", 1), ("several", 9)]),
                                   ("Edit", {"file_path": "/a", "old_string": everywhere, "new_string": "x\ny", "replace_all": True}, [("everywhere", 4)]),
                                   ("MultiEdit", {"file_path": "/a", "edits": [{"old_string": "a", "new_string": "b", "replace_all": True},
                                                                               {"old_string": "c", "new_string": everywhere}]}, [("everywhere", 3)]),
                                   ("Edit", {"file_path": "/a\nb", "old_string": "a", "new_string": "b", "replace_all": True}, []),
                                   ("Edit", {"file_path": "/a", "old_string": "a" * 9000, "new_string": "b", "replace_all": True}, []),
                                   ("Bash", {"command": f"echo {everywhere}"}, [])):
            with self.subTest(tool=tool, codes=codes):
                q = ask.described({"tool_name": tool, "tool_input": given})
                self.assertEqual([(w["code"], w["line"]) for w in q["own_words"]], codes)
                for word in q["own_words"]:
                    self.assertTrue(q["command"].split("\n")[word["line"]].endswith(word["text"]), word)

    def test_the_shape_is_that_of_the_contract(self):
        panes = json.loads((V2 / "agents.json").read_text())["reply"]["body"]["data"]["sessions"][0]["panes"]
        self.assertEqual({"hash", "since_ms", *ask.described(bash("x"))}, set(panes[1]["reach"]["question"]))

    def test_the_example_questions_keep_their_own_rule(self):
        examples = json.loads((V2 / "agents.json").read_text())["questions"]
        asked = ask.described(bash("swift test"))
        self.assertEqual(examples[0]["question"]["choices"], asked["choices"], "the first one is what this host asks")
        self.assertEqual({len({e["question"]["hash"] for e in examples}), len(examples)}, {7})
        for example in examples:
            question, roles = example["question"], [c["role"] for c in example["question"]["choices"]]
            self.assertEqual(set(question), {"hash", "since_ms", *asked}, example["about"])
            self.assertEqual([c["n"] for c in question["choices"]], list(range(1, len(roles) + 1)))
            self.assertEqual(example["asks_once_more"], [n for n, role in enumerate(roles, 1) if role == "always"], example["about"])
            self.assertEqual(example["plain"], sorted(r for r in roles if r != "always") == ["allow", "deny"] and roles.count("always") <= 1,
                             example["about"])

    def test_a_number_that_was_given_again_is_another_process(self):
        question = ask.Question(None, [(50, 7), (40, 1_000_001)], bash("x"), 0)
        self.assertEqual([ask.belongs(question, p) for p in ("40.1000001", "40.1000002", "50.7", "41.1000001")], [True, False, True, False])

    def test_a_slow_way_is_seen_whatever_the_clocks_say(self):
        pace = signed.Pace()
        self.assertEqual([pace.late("p", d) for d in (7_000, 6_950, 8_900, 8_951, 6_990)], [False, False, False, True, False])
        self.assertFalse(pace.late("another", 60_000))


STAND_IN = r'''
import json, os, select, signal, subprocess, sys, termios, time, tty
command, script, gap = json.loads(sys.argv[1]), json.loads(sys.argv[2]), float(sys.argv[3])
tty.setraw(0)
def log(*what): open("log", "a").write(json.dumps(what) + "\n")
for turn, event in enumerate(script):
    os.write(1, b"\x1b[H\x1b[2J Do you want to proceed?\r\n 1. Yes\r\n 2. No\r\nREADY")
    hook = subprocess.Popen(command, shell=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    hook.stdin.write(json.dumps({"hook_event_name": "PermissionRequest", **event}).encode()); hook.stdin.close()
    while True:
        ready = select.select([0, hook.stdout] if hook else [0], [], [])[0]
        if 0 in ready:
            key = os.read(0, 100).decode()
            if "a" <= key[0] <= "x" and ord(key[0]) - ord("a") != turn: continue   # meant for another question: it was late
            log("desk", key[0])
            if hook: time.sleep(0.1); hook.send_signal(signal.SIGTERM); hook.wait()   # as late as Claude Code does it
            break
        said = hook.stdout.read(); hook.wait(); hook = None
        if said:
            log("hook", json.loads(said)["hookSpecificOutput"]["decision"]["behavior"])
            break
    time.sleep(gap); termios.tcflush(0, termios.TCIFLUSH)   # a key that came too late is for no question
os.write(1, b"\r\nALL ANSWERED"); time.sleep(300)
'''


BOTH = r'''
import json, subprocess, sys, time
hooks = []
for command in ("one", "two"):
    hook = subprocess.Popen(json.loads(sys.argv[1]), shell=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    hook.stdin.write(json.dumps({"hook_event_name": "PermissionRequest", "tool_name": "Bash", "tool_input": {"command": command}}).encode())
    hook.stdin.close(); hooks.append((command, hook)); time.sleep(0.2)
for command, hook in hooks:
    said = json.loads(hook.stdout.read())["hookSpecificOutput"]["decision"]["behavior"]
    open("log", "a").write(json.dumps([command, said]) + "\n")
time.sleep(300)
'''


RUNS_ON = r'''
import json, subprocess, sys, threading, time
def one(event):
    hook = subprocess.Popen(json.loads(sys.argv[1]), shell=True, stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    hook.stdin.write(json.dumps({"hook_event_name": "PermissionRequest", "tool_name": "Bash", **event}).encode()); hook.stdin.close()
    said = hook.stdout.read().decode()
    open("log", "a").write(json.dumps([event["tool_input"]["command"], said and json.loads(said)["hookSpecificOutput"]["decision"]["behavior"]]) + "\n")
print("READY", flush=True)
for line in filter(str.strip, sys.stdin):
    threading.Thread(target=one, args=(json.loads(line),), daemon=True).start()
'''


OLDER = r'''
import socket, sys, time
while True:
    line = socket.socket(socket.AF_UNIX); line.connect(sys.argv[1])
    line.sendall(b'{"tool_name": "Bash", "tool_input": {"command": "rm a"}, "agent_id": null}\n')
    open("came", "a").write("x")
    line.makefile("rb").readline(16); line.close(); time.sleep(0.3)
'''


class Asking(test_terminal.Live):
    def setUp(self):
        super().setUp()
        self.phones = self.tmp / "phones"

    def agent(self, *script, name="work", gap=0, folder=None):
        (self.tmp / "stand_in.py").write_text(STAND_IN)
        hook = f"exec {sys.executable} -B {PROGRAM} --state-dir {self.phones} hook claude"
        where = f"cd {folder}; " if folder else ""
        return self.pane(name, where + "exec " + shlex.join([sys.executable, "-I", str(self.tmp / "stand_in.py"), json.dumps(hook), json.dumps(script), str(gap)]))

    def question(self, name="work", other=None, wait=5):
        """The question of this pane, when there is one that is not `other`."""
        end = time.monotonic() + wait
        while time.monotonic() < end:
            data = self.phone.ask("GET", "/v2/agents")[1]["data"]
            pane = next((s["panes"][0] for s in data["sessions"] if s["session"] == name), None)
            q = pane and pane["reach"]["question"]
            if q and q["hash"] != other:
                return q
            time.sleep(0.05)
        return None

    def answer(self, who, hash, n, id=None, phone=None, **headers):
        return (phone or self.phone).ask("POST", "/v2/answer", {
            "id": id or str(uuid.uuid4()), "pin": who[0], "process": who[1], "hash": hash, "n": n}, **headers)

    def heard(self, *want, wait=4):
        """What the agent took, all of it and in this order."""
        file, end = self.tmp / "log", time.monotonic() + wait
        got = None
        while time.monotonic() < end and got != list(want):
            got = [tuple(json.loads(line)) for line in file.read_text().splitlines()] if file.exists() else []
            time.sleep(0.05)
        time.sleep(0.2)
        self.assertEqual([tuple(json.loads(line)) for line in file.read_text().splitlines()] if file.exists() else [], list(want))

    SENT = (200, {"version": 2, "result": "sent"})

    def changed(self, by=None):
        return 409, {"version": 2, "error": "question_changed", **({"by": by} if by else {})}

    def test_yes_and_no_each_once(self):
        who = self.agent(bash("one"), bash("two"))
        first = self.question()
        self.assertEqual((first["command"], first["source"], first["answerable"]), ("one", "hook", True))
        id = str(uuid.uuid4())
        self.assertEqual(self.answer(who, first["hash"], 2, id), self.SENT)
        second = self.question(other=first["hash"])
        self.assertEqual(self.answer(who, first["hash"], 2, id), self.SENT, "the same id again")
        for n, hash in ((1, first["hash"]), (2, second["hash"])):
            self.assertEqual(self.answer(who, hash, n, id)[0], 400, "the same id for something else")
        self.assertEqual(self.answer(who, first["hash"], 2), self.changed("phone"))
        self.assertEqual(self.answer(who, second["hash"], 1), self.SENT)
        self.heard(("hook", "deny"), ("hook", "allow"))
        self.assertIsNone(self.question(wait=0.3))

    def test_the_same_words_again_are_another_question(self):
        who = self.agent(bash("swift test"), bash("swift test"))
        first = self.question()
        self.tmux("send-keys", "-t", "work", "1")
        second = self.question(other=first["hash"])
        self.assertEqual(second["command"], first["command"])
        self.assertEqual(self.answer(who, first["hash"], 1), self.changed("desk"))
        self.heard(("desk", "1"))
        self.assertEqual(self.question()["hash"], second["hash"], "the second one still waits")

    def test_a_lost_reply_and_a_second_press_while_the_next_one_stands(self):
        """The line breaks behind the first yes, and before the person presses again she asks in the very same words."""
        who = self.agent(bash("swift test"), bash("swift test"))
        first, id = self.question(), str(uuid.uuid4())
        data = json.dumps({"id": id, "pin": who[0], "process": who[1], "hash": first["hash"], "n": 1}).encode()
        line = http.client.HTTPSConnection(*self.phone.address, context=self.phone.context, timeout=20)
        line.request("POST", "/v2/answer", data, self.phone.headers("POST", "/v2/answer", data))
        line.close()   # and nobody has read what came back
        second = self.question(other=first["hash"])
        self.assertEqual(second["command"], first["command"])
        self.assertEqual(self.answer(who, first["hash"], 1, id), self.SENT, "the phone asks what became of it")
        self.assertEqual(self.answer(who, first["hash"], 1), self.changed("phone"), "another press on the old card")
        self.assertEqual(self.question()["hash"], second["hash"], "the next one still waits")
        self.heard(("hook", "allow"))
        self.assertEqual(self.answer(who, second["hash"], 2), self.SENT)
        self.heard(("hook", "allow"), ("hook", "deny"))

    def test_a_tap_that_was_long_on_its_way(self):
        who = self.agent(bash("x"))
        q = self.question()
        path, body = "/v2/answer", {"id": str(uuid.uuid4()), "pin": who[0], "process": who[1], "hash": q["hash"], "n": 1}
        headers = self.phone.headers("POST", path, json.dumps(body).encode())
        time.sleep(2.3)
        self.assertEqual(self.phone.ask("POST", path, body, headers=headers), (409, {"version": 2, "error": "not_ready", "why": "late"}))
        self.heard()
        # The question stands there as it did. The same wish signed anew is on time, and it counts once.
        self.assertEqual(self.question()["hash"], q["hash"])
        self.assertEqual([self.phone.ask("POST", path, body) for _ in range(2)], [self.SENT] * 2)

    def test_the_desk_and_the_phone_at_the_same_moment(self):
        """Whoever was second begins earlier the next time, so the two stay close together on a busy computer as well."""
        rounds, results, other, later = 24, [], None, 0.1
        who = self.agent(*[bash(f"n{n}") for n in range(rounds)], gap=0.5)
        for turn in range(rounds):
            other, got, id = self.question(other=other)["hash"], [], str(uuid.uuid4())
            tap = threading.Thread(target=lambda h=other, got=got, id=id: got.append(self.answer(who, h, 2, id)))
            # A letter for each question. On a busy computer a key can come after the next question has, and must not answer that one.
            begin = [tap.start, lambda key=chr(ord("a") + turn): self.tmux("send-keys", "-t", "work", key)]
            for step in begin if later >= 0 else begin[::-1]:
                step()
                time.sleep(abs(later) if step is begin[later < 0] else 0)
            tap.join()
            results.append(got[0])
            later += -0.03 if got[0] == self.SENT else 0.03
            self.assertEqual(self.answer(who, other, 2, id), got[0], "the same id hears the same")
        self.assertIsNone(self.question(wait=0.5))
        took = [json.loads(line)[0] for line in (self.tmp / "log").read_text().splitlines()]
        self.assertEqual(len(took), rounds, "each question was answered once")
        self.assertEqual([t == "hook" for t in took], [r == self.SENT for r in results], list(zip(took, results, strict=True)))
        self.assertEqual([r for r in results if r not in (self.SENT, self.changed("desk"))], [])
        self.assertTrue(3 <= took.count("hook") <= rounds - 3, took)

    def test_the_door_stays_open_when_a_thread_or_a_file_is_missing(self):
        real, left = threading.Thread, [2]

        class Scarce(real):
            def start(self):
                if getattr(self, "_target", None) == desk._wait and left[0]:
                    left[0] -= 1
                    raise RuntimeError("can't start new thread")
                super().start()
        desk = self.server.desk
        ask.threading.Thread = Scarce
        self.addCleanup(setattr, ask.threading, "Thread", real)
        with contextlib.redirect_stderr(io.StringIO()) as said:
            who = self.agent(bash("x"))
            q = self.question(wait=15)
        self.assertEqual((left[0], said.getvalue().count("could not be taken in")), (0, 2))
        self.assertEqual(self.answer(who, q["hash"], 2), self.SENT)

    def test_a_closed_door_leaves_nobody_behind_it(self):
        """On Linux such a thread took a line of the next desk now and then, and that question was seen by nobody."""
        for _ in range(3):
            folder = self.tmp / uuid.uuid4().hex[:8]
            folder.mkdir()
            desk = ask.Desk(folder, lambda: 0)
            before = set(threading.enumerate())
            desk.open()
            its, = [t for t in set(threading.enumerate()) - before if t.name == "kovan-app-questions"]
            time.sleep(0.1)   # it sits in accept() now
            desk.close()
            its.join(2)
            self.assertFalse(its.is_alive())

    def test_the_same_id_twice_at_once(self):
        who = self.agent(bash("x"))
        q, id, got = self.question(), str(uuid.uuid4()), []
        taps = [threading.Thread(target=lambda: got.append(self.answer(who, q["hash"], 2, id))) for _ in range(3)]
        for tap in taps:
            tap.start()
        for tap in taps:
            tap.join()
        self.assertEqual(got, [self.SENT] * 3)
        self.heard(("hook", "deny"))

    def test_a_question_is_as_old_as_its_hook(self):
        begun = time.time() * 1000
        self.agent(bash("x"))
        since = self.question()["since_ms"]
        self.assertTrue(begun - 100 <= since <= time.time() * 1000, (begun, since))
        self.assertLessEqual(ask.asked_ms(os.getpid(), 5), 5, "never later than now")
        self.assertEqual(ask.asked_ms(2 ** 30, 7), 7, "one who is gone")

    def test_two_phones(self):
        other = self.paired()
        who = self.agent(bash("x"))
        q, got = self.question(), {}
        taps = [threading.Thread(target=lambda p=p, n=n: got.update({n: self.answer(who, q["hash"], n, phone=p)}))
                for p, n in ((self.phone, 1), (other, 2))]
        for tap in taps:
            tap.start()
        for tap in taps:
            tap.join()
        self.assertEqual(sorted(got.values(), key=lambda a: a[0]), [self.SENT, self.changed("phone")])
        self.heard(("hook", "allow" if got[1] == self.SENT else "deny"))

    def test_a_host_that_stopped_in_between_never_gives_it_again(self):
        who = self.agent(bash("x"))
        q, id = self.question(), str(uuid.uuid4())
        self.server.RequestHandlerClass.answered.begin(self.phone.id, id, f"{q['hash']} 1", who[1])
        self.assertEqual(self.answer(who, q["hash"], 1, id), (200, {"version": 2, "result": "unknown"}))
        self.heard()
        # The hook finds the next host by itself, and its question gets another name there.
        desk = self.server.desk
        desk.close()
        for one in list(desk.waiting.values()):
            one.line.shutdown(socket.SHUT_RDWR)
        self.assertEqual(self.answer(who, q["hash"], 1), self.changed())
        desk.open()
        again = self.question(other=q["hash"])
        self.assertAlmostEqual(again["since_ms"], q["since_ms"], delta=100, msg="it is as old as before")
        self.assertEqual(self.answer(who, again["hash"], 2), self.SENT)
        self.heard(("hook", "deny"))

    def test_another_agent_or_none(self):
        who, other = self.agent(bash("x")), self.pane("other", "exec cat")
        q = self.question()
        self.assertEqual(self.answer(other, q["hash"], 1), self.changed(), "a question of somebody else")
        self.assertEqual(self.answer((who[0], other[1]), q["hash"], 1), (409, {"version": 2, "error": "agent_ended"}))
        self.tmux("kill-session", "-t", "work")
        self.assertEqual(self.answer(who, q["hash"], 1), (409, {"version": 2, "error": "changed"}))
        self.heard()

    def test_only_a_choice_that_stands_there(self):
        who = self.agent(bash("x" * 9000))
        q = self.question()
        self.assertEqual((q["command_cut"], len(q["command"])), (True, 8192))
        for n in (0, -1, 99, "1", 1.0, True, None, 1):   # 1 would allow what nobody has seen whole
            self.assertEqual(self.answer(who, q["hash"], n)[0], 400, n)
        self.assertEqual(self.answer(who, "zz", 2)[0], 400)
        self.assertEqual(self.answer(who, q["hash"], 2, headers={})[0], 401)
        self.heard()

    def test_two_agents_ask_at_once(self):
        """Each answer reaches the agent whose card was tapped, in either order."""
        for first in (0, 1):
            with self.subTest(first=first):
                names = [f"ada{first}", f"lodos{first}"]
                agents = []
                for name in names:   # each writes its own record
                    folder = self.tmp / name
                    folder.mkdir()
                    agents.append((self.agent(bash(f"touch {name}"), name=name, folder=folder), folder))
                cards = [self.question(name) for name in names]
                self.assertEqual([c["command"] for c in cards], [f"touch {name}" for name in names])
                one, other = first, 1 - first
                self.assertEqual(self.answer(agents[one][0], cards[other]["hash"], 1), self.changed(), "the card of the other")
                self.assertEqual(self.answer(agents[one][0], cards[one]["hash"], 2), self.SENT)
                self.assertEqual(self.question(names[other])["hash"], cards[other]["hash"], "the other one still waits")
                self.assertEqual(self.answer(agents[other][0], cards[other]["hash"], 1), self.SENT)
                time.sleep(0.4)
                took = [json.loads((folder / "log").read_text()) for _, folder in agents]
                self.assertEqual((took[one], took[other]), (["hook", "deny"], ["hook", "allow"]))

    def test_one_agent_asks_two_things_at_once(self):
        """Claude Code can start several tools together. The older question is shown, then the other one."""
        script = self.tmp / "both.py"
        script.write_text(BOTH)
        hook = f"exec {sys.executable} -B {PROGRAM} --state-dir {self.phones} hook claude"
        who = self.pane("work", "exec " + shlex.join([sys.executable, "-I", str(script), json.dumps(hook)]))
        end = time.monotonic() + 8
        while time.monotonic() < end and len(self.desk().waiting) < 2:
            time.sleep(0.05)
        first = self.question()
        self.assertEqual(first["hash"], next(iter(self.desk().waiting)), "a new question does not take the place of the one that is read")
        self.assertEqual(self.question()["hash"], first["hash"], "the same one until it is answered")
        self.assertEqual(self.answer(who, first["hash"], 2), self.SENT)
        second = self.question(other=first["hash"])
        self.assertEqual({first["command"], second["command"]}, {"one", "two"})
        self.assertEqual(self.answer(who, second["hash"], 1), self.SENT)
        time.sleep(0.4)
        took = dict(json.loads(line) for line in (self.tmp / "log").read_text().splitlines())
        self.assertEqual(took, {first["command"]: "deny", second["command"]: "allow"})

    def desk(self):
        return self.server.RequestHandlerClass.desk

    def wait_for(self, count, wait=8):
        """The desk hears of a line in a thread of its own, so its number follows a moment later."""
        end = time.monotonic() + wait
        while time.monotonic() < end and len(self.server.desk.waiting) != count:
            time.sleep(0.02)
        self.assertEqual(len(self.server.desk.waiting), count)

    def test_the_screen_makes_no_question(self):
        self.pane("work", "printf 'Bash command\\n\\n Do you want to proceed?\\n 1. Yes\\n 2. No\\nREADY'; exec cat")
        self.assertIsNone(self.question(wait=0.5))

    def test_a_hook_whose_agent_was_killed(self):
        """It waits as long as she lives, and not half a day longer."""
        hook = [sys.executable, "-B", str(PROGRAM), "--state-dir", str(self.phones), "hook", "claude"]
        event = json.dumps({"hook_event_name": "PermissionRequest", **bash("rm a")})
        she = subprocess.Popen([sys.executable, "-I", "-c", f"""
import subprocess, time
hook = subprocess.Popen({hook!r}, stdin=subprocess.PIPE, start_new_session=True)
hook.stdin.write({event!r}.encode()); hook.stdin.close(); print(hook.pid, flush=True); time.sleep(300)"""], stdout=subprocess.PIPE, text=True)
        self.addCleanup(she.wait)
        self.addCleanup(she.kill)
        pid = int(she.stdout.readline())
        self.addCleanup(she.stdout.close)

        def lives():
            return bool(subprocess.run(["ps", "-o", "pid=", "-p", str(pid)], capture_output=True, text=True).stdout.strip())
        time.sleep(ask.ALONE_S + 2)
        self.assertTrue(lives(), "she lives, and so it waits")
        she.kill()
        end = time.monotonic() + ask.ALONE_S + 5
        while lives() and time.monotonic() < end:
            time.sleep(0.1)
        self.assertFalse(lives())

    def test_a_program_outside_the_pane_asks_nothing_for_her(self):
        self.pane("work", "exec cat")
        path = self.phones / ask.SOCKET
        self.assertEqual(path.stat().st_mode & 0o777, 0o600)
        with socket.socket(socket.AF_UNIX) as line:
            line.connect(str(path))
            line.sendall(json.dumps(bash("x")).encode() + b"\n")
            self.wait_for(1)
            self.assertIsNone(self.question(wait=0.5), "it is there, and belongs to nobody in a pane")
            self.wait_for(1)
        self.wait_for(0)
        for rubbish in (b"\n", b"[]\n", b"no json\n", b"5\n"):
            with socket.socket(socket.AF_UNIX) as line:
                line.connect(str(path))
                line.sendall(rubbish)
                self.assertEqual(line.recv(10), b"")
            self.wait_for(0)

    def test_a_hook_that_does_not_confirm(self):
        """Nobody knows whether she took it, and no second answer goes out."""
        wait = ask.GIVEN_S
        self.addCleanup(setattr, ask, "GIVEN_S", wait)
        ask.GIVEN_S = 0.5
        (self.tmp / "mute.py").write_text(
            "import json, socket, sys, time\ns = socket.socket(socket.AF_UNIX); s.connect(sys.argv[1])\n"
            "s.sendall(json.dumps({'tool_name': 'Bash', 'tool_input': {'command': 'x'}}).encode() + b'\\n')\n"
            "while True: open('log', 'a').write(json.dumps(['bytes', s.recv(100).decode()]) + '\\n')\n")
        who = self.pane("work", f"exec {sys.executable} -I {self.tmp}/mute.py {self.phones}/{ask.SOCKET}")
        q, id = self.question(), str(uuid.uuid4())
        for _ in range(2):
            self.assertEqual(self.answer(who, q["hash"], 2, id), (200, {"version": 2, "result": "unknown"}))
        self.assertEqual(self.answer(who, q["hash"], 1), self.changed("phone"))
        self.assertIsNone(self.question(wait=0.3), "it is not shown again")
        self.heard(("bytes", "deny\n"))

    def test_two_hosts_do_not_share_the_door(self):
        with self.assertRaises(OSError):
            ask.Desk(self.phones, lambda: 0).open()
        self.assertIsNotNone(self.server.desk.door)


class Hook(unittest.TestCase):
    def test_without_a_host_it_says_nothing(self):
        with tempfile.TemporaryDirectory(dir="/tmp") as folder, socket.socket(socket.AF_UNIX) as door:
            door.bind(f"{folder}/{ask.SOCKET}")
            door.listen()
            door.settimeout(30)
            program = subprocess.Popen([sys.executable, "-B", str(PROGRAM), "--state-dir", folder, "hook", "claude"],
                                       stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)
            program.stdin.write(json.dumps({"hook_event_name": "PermissionRequest", **bash("x")}).encode())
            program.stdin.close()
            door.accept()[0].close()   # it is as far as asking, however slow this computer is; and the host is gone again
            door.close()
            time.sleep(0.5)
            self.assertIsNone(program.poll(), "it waits for a host")
            program.terminate()
            self.assertEqual((program.wait(3), program.stdout.read(), program.stderr.read()), (0, b"", b""))
            program.stdout.close(), program.stderr.close()
            for other in (b"", b"no json", b"[]", b'{"hook_event_name":"Stop"}'):
                done = subprocess.run([sys.executable, "-B", str(PROGRAM), "--state-dir", folder, "hook", "claude"], input=other,
                                      capture_output=True, timeout=5)
                self.assertEqual((done.returncode, done.stdout, done.stderr), (0, b"", b""), other)

    def test_the_settings_are_only_shown(self):
        with tempfile.TemporaryDirectory() as home:
            done = subprocess.run([sys.executable, "-B", str(PROGRAM), "--state-dir", home + "/a b", "hook", "--print", "claude"],
                                  capture_output=True, text=True, env={**os.environ, "HOME": home}, timeout=10)
            said = json.loads(done.stdout)["hooks"]["PermissionRequest"][0]["hooks"][0]
            self.assertIn("'" + home + "/a b'", said["command"])
            self.assertFalse((Path(home) / ".claude").exists())

    def test_the_settings_name_a_python_that_stays(self):
        """A person writes the line down once. Homebrew's own name of its Python has the version in it, and is gone some updates later."""
        with tempfile.TemporaryDirectory() as folder:
            def named(path):
                done = subprocess.run([sys.executable, "-B", str(PROGRAM), "--state-dir", f"{folder}/state", "hook", "--print", "claude"],
                                      capture_output=True, text=True, env={**os.environ, "PATH": path}, timeout=10)
                return shlex.split(json.loads(done.stdout)["hooks"]["PermissionRequest"][0]["hooks"][0]["command"])[0]
            its = named(os.environ["PATH"])
            self.assertEqual(os.path.realpath(its), os.path.realpath(sys.executable), "this very program")
            places = [f"{place}/python3" for place in cli.PYTHONS if os.path.realpath(f"{place}/python3") == os.path.realpath(sys.executable)]
            self.assertEqual(its, places[0] if places and sys.prefix == sys.base_prefix else sys.executable)
            # A project can have a folder on the PATH whose python3 leads to this very program today, and to another one tomorrow. Such a
            # folder is here the one with the version in its name.
            self.assertEqual(named(f"{Path(sys.executable).parent}:{os.environ['PATH']}"), its)
            self.assertEqual(named(folder + "-nothing"), its, "no PATH has a say in it")


class AtTheComputer(Asking):
    """As Claude Code does it behind a "Yes" at the computer: her hook runs on, and only her note says that she has had her answer."""

    locals().update({name: None for name in dir(Asking) if name.startswith("test_")})

    def setUp(self):
        super().setUp()
        (self.tmp / "runs_on.py").write_text(RUNS_ON)
        hook = f"exec {sys.executable} -B {PROGRAM} --state-dir {self.phones} hook claude"
        self.pane("work", "stty -echo; exec " + shlex.join([sys.executable, "-I", str(self.tmp / "runs_on.py"), json.dumps(hook)]))
        end = time.monotonic() + 10
        while "READY" not in self.tmux("capture-pane", "-p", "-t", "work"):
            self.assertLess(time.monotonic(), end)
            time.sleep(0.05)
        self.her = self.who("work")
        (self.tmp / ".claude" / "sessions").mkdir(parents=True, exist_ok=True)
        self.file = self.tmp / ".claude" / "sessions" / f"{self.her[1].split('.')[0]}.json"
        self.began, self.session = int(time.time() * 1000) - 60_000, str(uuid.uuid4())
        self.note("busy", self.began)

    def note(self, status, at=None):
        self.at = at or int(time.time() * 1000)
        self.file.write_text(json.dumps({**test_terminal.note(self.her[1], self.session, status), "statusUpdatedAt": self.at}))

    def writes(self, *parts, at=None):
        """A row of her record, as Claude Code writes it."""
        folder = self.tmp / ".claude" / "projects" / "w"
        folder.mkdir(parents=True, exist_ok=True)
        stamp = datetime.fromtimestamp(at or time.time(), timezone.utc).isoformat().replace("+00:00", "Z")
        with open(folder / f"{self.session}.jsonl", "a") as file:
            file.write(json.dumps({"type": "user" if parts[0]["type"] == "tool_result" else "assistant", "timestamp": stamp, "message": {"content": list(parts)}}) + "\n")

    @staticmethod
    def call(id, command):
        return {"type": "tool_use", "id": id, "name": "Bash", "input": {"command": command}}

    @staticmethod
    def result(id):
        return {"type": "tool_result", "tool_use_id": id, "content": "x"}

    def asks(self, command, helper=None):
        event = {"tool_input": {"command": command}, **({"agent_id": helper} if helper else {})}
        self.tmux("send-keys", "-t", "work:0", "-l", json.dumps(event))
        self.tmux("send-keys", "-t", "work:0", "Enter")

    def stands(self, command, seconds=1.5):
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            q = self.question()
            self.assertEqual(q and q["command"], command)
            time.sleep(0.1)
        return q

    def test_it_goes_when_she_has_had_her_answer(self):
        self.asks("rm a")
        q = self.stands("rm a", 0.4)   # in the first moment she still says that she works
        self.note("waiting", q["since_ms"] + 100)
        q = self.stands("rm a")
        self.note("busy")
        time.sleep(1.2)
        self.assertIsNone(self.question(wait=0.2))
        self.assertEqual(self.answer(self.her, q["hash"], 2), (409, {"version": 2, "error": "question_changed", "by": "desk"}))
        self.heard(("rm a", ""))   # her hook has ended, without a word

    def test_somebody_was_faster_than_every_look(self):
        """She never said that she waits, and works since a moment that lies behind the question."""
        self.asks("rm a")
        self.assertIsNotNone(self.question())
        time.sleep(1.2)
        self.note("busy")
        time.sleep(1.2)
        self.assertIsNone(self.question(wait=0.2))

    def test_answered_in_the_first_moment(self):
        """Before her note said that she waits, or right behind it."""
        self.asks("rm a")
        q = self.question()
        self.note("busy", q["since_ms"] + 300)
        time.sleep(1.8)
        self.assertIsNone(self.question(wait=0.2))

    def test_the_time_of_the_question_before(self):
        """Somebody answers quickly, one behind the other, and her note comes late: a new time in the first second is no answer."""
        self.note("waiting", self.began)
        self.asks("rm a")
        since = self.question()["since_ms"]
        self.note("waiting", since - 300)
        self.stands("rm a", 0.3)
        self.note("waiting", since + 450)
        self.stands("rm a", 2)
        self.note("busy")
        time.sleep(1.2)
        self.assertIsNone(self.question(wait=0.2))

    def test_what_her_note_says_and_when(self):
        """The rule by itself: her status, its time and the time of the look, counted from the question."""
        pid, start = (int(n) for n in self.her[1].split("."))
        since = self.began
        for status, at, look, over in (
                ("waiting", -30, 5_000, False), ("waiting", 700, 5_000, False), ("waiting", 450, 90_000_000, False), ("waiting", 3_000, 5_000, None),
                ("busy", 3_000, 5_000, True), ("idle", 3_000, 5_000, True), ("busy", 300, 5_000, True),
                ("busy", 100, 500, False), ("busy", 100, 999, False),      # her "waiting" can still come
                ("busy", -2_000, 5_000, False), ("waiting", -2_000, 5_000, False)):   # of what was before
            with self.subTest(status=status, at=at, look=look):
                self.note(status, since + at)
                for helper in (None, "a1"):
                    q = ask.Question(None, [(pid, start)], {"tool_name": "Bash", "tool_input": {}, "agent_id": helper}, since)
                    for next, near in ((None, False), (since + 1_500, True), (since + 3_400, True), (since + 4_100, False)):   # over is None: only with the next one near
                        self.assertEqual(q.over(since + look, next), helper is None and (near if over is None else over))

    def test_her_note_says_late_that_she_waits(self):
        """On a computer with too much to do. Nobody has answered, and it stays."""
        self.asks("rm a")
        since = self.stands("rm a", 0.4)["since_ms"]
        self.note("waiting", since + 1500)
        q = self.stands("rm a", 2.5)
        self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
        self.heard(("rm a", "deny"))

    def test_two_at_the_same_moment_and_her_note_is_late(self):
        self.asks("rm a")
        self.asks("rm b")
        since = self.question()["since_ms"]
        time.sleep(0.5)
        self.note("waiting", since + 1500)
        one = self.stands(self.question()["command"], 2.5)
        self.assertEqual(self.answer(self.her, one["hash"], 2)[1], {"version": 2, "result": "sent"})
        self.stands({"rm a": "rm b", "rm b": "rm a"}[one["command"]], 1.5)

    def test_the_second_comes_later_and_her_note_is_late(self):
        """Two of one answer, side by side, the second some seconds behind. The time of her note is near neither, and nobody has answered."""
        self.asks("rm a")
        since = self.stands("rm a", 0.4)["since_ms"]
        self.note("waiting", since + 1500)
        self.stands("rm a", 3.5)
        self.asks("rm b")
        q = self.stands("rm a", 2)
        self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
        self.stands("rm b", 1)

    def test_two_at_the_same_moment(self):
        """Tools that may run side by side: a hook for each, and one time of her status until the last one is answered."""
        self.asks("rm a")
        self.asks("rm b")
        self.note("waiting")
        one = self.question()["command"]   # either of them
        other = {"rm a": "rm b", "rm b": "rm a"}[one]
        q = self.stands(one, 2.5)
        self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
        q = self.stands(other, 1.5)
        self.assertEqual(self.answer(self.her, q["hash"], 1)[1], {"version": 2, "result": "sent"})
        self.heard((one, "deny"), (other, "allow"))

    def test_two_at_the_same_moment_and_one_has_its_result(self):
        """Her note says nothing until both are over. Her record names the one that is, and it does not stand before the other."""
        self.writes(self.call("0", "rm a"), at=time.time() - 60)
        self.writes(self.result("0"), at=time.time() - 59)   # the same words, long ago
        self.asks("rm a")
        self.asks("rm b")
        self.note("waiting")
        one = self.question()["command"]
        other = {"rm a": "rm b", "rm b": "rm a"}[one]
        self.stands(one, 2)
        self.writes(self.call("1", one), self.call("2", other))
        dead = self.stands(one, 1)
        self.writes(self.result("1"))
        self.assertEqual(self.answer(self.her, dead["hash"], 2), (409, {"version": 2, "error": "question_changed", "by": "desk"}))
        time.sleep(1)
        q = self.stands(other, 1.5)
        self.assertEqual(self.answer(self.her, q["hash"], 1)[1], {"version": 2, "result": "sent"})
        self.heard((one, ""), (other, "allow"))

    def test_the_same_call_twice_at_the_same_moment(self):
        """One has its result, and nobody can say which: both stay."""
        self.asks("rm a")
        self.asks("rm a")
        self.note("waiting")
        self.writes(self.call("1", "rm a"), self.call("2", "rm a"))
        self.stands("rm a", 1.5)
        self.writes(self.result("1"))
        q = self.stands("rm a", 1.5)
        self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
        q = self.stands("rm a", 0.5)
        self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
        self.heard(("rm a", "deny"), ("rm a", "deny"))

    def test_two_at_the_same_moment_and_both_answered(self):
        self.asks("rm a")
        self.asks("rm b")
        self.note("waiting")
        self.stands(self.question()["command"], 2)
        self.note("waiting")   # both have their answers, and she waits for the next one
        self.asks("rm c")
        time.sleep(1.5)
        self.stands("rm c", 0.6)
        self.assertEqual(sorted(json.loads(x)[0] for x in (self.tmp / "log").read_text().splitlines()), ["rm a", "rm b"])

    def test_a_hook_of_an_older_host_does_not_bring_it_back(self):
        """It does not know that it is over, and connects again."""
        (self.tmp / "older.py").write_text(OLDER)
        self.tmux("new-session", "-d", "-s", "old", "-c", str(self.tmp), shlex.join([sys.executable, "-I", str(self.tmp / "older.py"), str(self.phones / ask.SOCKET)]))
        time.sleep(0.4)
        self.her = self.who("old")
        self.file = self.file.with_name(f"{self.her[1].split('.')[0]}.json")
        self.note("waiting")
        self.assertIsNotNone(self.question("old"))
        time.sleep(0.6)
        self.note("busy")
        time.sleep(1.2)
        for _ in range(20):
            self.assertIsNone(self.question("old", wait=0.01))
            time.sleep(0.05)
        self.assertGreater(len((self.tmp / "came").read_text()), 2, "it came again")

    def test_the_next_one_is_not_hidden(self):
        self.asks("rm a")
        q = self.stands("rm a", 0.4)
        self.note("waiting", q["since_ms"] + 100)
        self.stands("rm a", 1.2)
        self.note("waiting")   # answered, and she waits again at once
        self.asks("rm b")
        time.sleep(1.2)
        self.stands("rm b", 0.6)
        self.heard(("rm a", ""))

    def test_a_helper_asks_while_she_works_on(self):
        """Her note is one for all, and says nothing about a question of a helper."""
        self.asks("rm h", helper="a1")
        self.stands("rm h", 0.6)
        for status in ("waiting", "busy", "idle", "busy"):
            self.note(status)
            self.stands("rm h", 0.7)
        self.asks("rm a")
        self.note("waiting")
        time.sleep(0.8)
        self.note("busy")
        time.sleep(1.2)
        q = self.stands("rm h", 0.6)
        self.assertEqual(self.answer(self.her, q["hash"], 1)[1], {"version": 2, "result": "sent"})
        self.heard(("rm a", ""), ("rm h", "allow"))

    def test_her_own_comes_before_that_of_a_helper(self):
        """Both wait. Hers stands there first, and then the helper's, and each takes its answer."""
        self.asks("rm h", helper="a1")
        self.stands("rm h", 0.6)
        self.asks("rm a")
        self.note("waiting")
        time.sleep(0.6)
        self.asks("rm i", helper="a2")
        q = self.stands("rm a", 1.5)
        self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
        for command in ("rm h", "rm i"):   # the oldest first, as before
            q = self.stands(command, 0.6)
            self.assertEqual(self.answer(self.her, q["hash"], 1)[1], {"version": 2, "result": "sent"})
        self.heard(("rm a", "deny"), ("rm h", "allow"), ("rm i", "allow"))

    CTRL_B = b"\x02"   # a key for the terminal itself: the program in the pane gets nothing of it

    def test_a_helpers_question_goes_to_the_screen_when_somebody_is_there(self):
        """It is not on the screen as long as its hook waits. Her own is, and stays on the phone as well."""
        types = self.person("work")
        self.asks("rm h", helper="a1")
        q = self.stands("rm h", 3 * ask.THERE_S)   # somebody has the window open, and touches nothing
        self.asks("rm a")
        self.note("waiting")
        time.sleep(1)
        self.stands("rm a", 0.5)
        types(self.CTRL_B)
        self.heard(("rm h", ""), wait=ask.THERE_S + ask.REST_MS / 1000 + 4)
        self.assertEqual(self.answer(self.her, q["hash"], 1), (409, {"version": 2, "error": "question_changed"}), "neither sent nor answered there")
        self.stands("rm a", ask.THERE_S + 1)

    def test_not_under_a_hand_that_types(self):
        """The question would come up between two keys, and the next one could be its Yes. It comes when the hand rests."""
        types = self.person("work")
        self.asks("rm h", helper="a1")
        end = time.monotonic() + ask.THERE_S + ask.REST_MS / 1000 + 4
        while time.monotonic() < end:
            types(b"\r")
            time.sleep(0.7)
            self.assertEqual(self.question()["command"], "rm h")
        rested = time.monotonic()
        self.heard(("rm h", ""), wait=ask.THERE_S + ask.REST_MS / 1000 + 4)
        self.assertGreater(time.monotonic() - rested, 2)

    def test_nobody_hears_but_somebody_types(self):
        self.addCleanup(setattr, alerts, "COME_MS", alerts.COME_MS)
        alerts.COME_MS = 0
        types = self.person("work")
        self.store.revoke(self.phone.id)
        self.asks("rm h", helper="a1")
        end = time.monotonic() + ask.THERE_S + ask.REST_MS / 1000 + 3
        while time.monotonic() < end:
            types(b"\r")
            time.sleep(0.7)
        self.assertFalse((self.tmp / "log").exists())
        self.heard(("rm h", ""), wait=ask.THERE_S + ask.REST_MS / 1000 + 4)

    def test_a_terminal_in_control_mode(self):
        """It says nothing of its keys, so nobody is seen there. Whether a hand types a Mac says itself, whatever the window."""
        its = subprocess.Popen([str(core_path(test_terminal.KOVAN)), "-f", "/dev/null", "-S", self.sock, "-C", "attach", "-t", "work"],
                               stdin=subprocess.PIPE, stdout=subprocess.DEVNULL)
        for ends in (its.wait, its.kill, its.stdin.close):
            self.addCleanup(ends)
        time.sleep(1.2)
        family = ask.family(int(self.her[1].split(".")[0]))
        came, _ = self.kovan.typed_at_the_computer(family)
        time.sleep(1.2)
        its.stdin.write(b"send-keys -t work Enter\ndisplay-message -p x\n")
        its.stdin.flush()
        time.sleep(0.5)
        (last, hand), touched = self.kovan.typed_at_the_computer(family), touched_ms()
        self.assertEqual(last, came, "its keys are not seen")
        self.assertEqual(touched is None, sys.platform != "darwin")
        if touched is None:
            self.assertEqual(hand, last)
        else:
            self.assertLess(touched, time.time() * 1000 + 1_000)
            self.assertGreaterEqual(hand, last)
            self.assertAlmostEqual(hand, max(last, touched), delta=2_000)

    def test_somebody_in_another_session_is_not_there(self):
        self.tmux("new-session", "-d", "-s", "other", "cat")
        types = self.person("other")
        self.asks("rm h", helper="a1")
        self.stands("rm h", 1.2)   # her terminal counts in whole seconds
        types(b"x")
        self.stands("rm h", ask.THERE_S + ask.REST_MS / 1000 + 2)

    def test_somebody_at_another_window_of_her_session_is_not_there(self):
        """One session with a window for each agent: whoever types to one of them does not see the others."""
        self.tmux("new-window", "-t", "work", "cat")
        types = self.person("work")
        self.asks("rm h", helper="a1")
        self.stands("rm h", 1.2)   # her terminal counts in whole seconds
        types(b"x")
        self.stands("rm h", ask.THERE_S + ask.REST_MS / 1000 + 2)
        types(self.CTRL_B + b"0")   # and goes to hers
        self.heard(("rm h", ""), wait=ask.THERE_S + ask.REST_MS / 1000 + 4)

    def test_what_a_phone_types_is_nobody_at_the_computer(self):
        self.asks("rm h", helper="a1")
        self.stands("rm h", 1.2)
        line = self.line(*self.her).read(lambda x: x.picture)
        self.assertEqual(line.status, 101)
        line.type(b"\r")
        line.read(seconds=1)
        self.stands("rm h", ask.THERE_S + ask.REST_MS / 1000 + 2)

    def test_a_helpers_question_waits_for_hours(self):
        """Nobody is at the computer, and a phone hears of it: whoever reads the alert late finds it still."""
        self.asks("rm h", helper="a1")
        self.stands("rm h", 0.5)
        handler = self.server.RequestHandlerClass
        for one in (self.store, handler.desk, handler.alerts):
            one.clock = lambda now=one.clock: now() + 2 * 3_600_000
        q = self.stands("rm h", 2 * ask.THERE_S + 1)
        self.assertEqual(self.answer(self.her, q["hash"], 1)[1], {"version": 2, "result": "sent"})

    def test_no_phone_hears_of_a_helpers_question(self):
        self.addCleanup(setattr, alerts, "COME_MS", alerts.COME_MS)
        alerts.COME_MS = 3_000
        self.asks("rm h", helper="a1")
        self.asks("rm a")
        self.note("waiting")
        time.sleep(1)
        self.store.revoke(self.phone.id)
        self.assertFalse((self.tmp / "log").exists(), "one could still come")
        self.heard(("rm h", ""), wait=10)

    def test_nobody_can_say(self):
        """Half a note, or none: it stays."""
        self.asks("rm a")
        self.note("waiting")
        self.stands("rm a", 0.8)
        whole = self.file.read_text()
        self.file.write_text(whole[:-5])
        self.stands("rm a", 0.8)
        self.file.write_text(whole + "}")
        self.stands("rm a", 0.8)
        other = json.dumps({**json.loads(whole), "status": "busy", "statusUpdatedAt": self.at + 5000})
        for _ in range(12):   # one look alone says nothing
            self.file.write_text(other)
            time.sleep(0.12)
            self.file.write_text(whole)
            self.stands("rm a", 0.3)
        self.file.write_text(whole)
        q = self.stands("rm a", 0.6)
        self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
        self.heard(("rm a", "deny"))

    def test_both_in_the_same_moment(self):
        """The person at the computer was first by a hair. The No of the phone is not "sent"."""
        for n, at in enumerate((-0.01, 0.03, 0.1, 0.18)):
            with self.subTest(at):
                self.note("busy", self.began)
                self.asks(f"rm {n}")
                q = self.question()
                self.note("waiting", q["since_ms"] + 100)
                time.sleep(1.2)
                timer = threading.Timer(max(0, at), self.note, args=("busy",))
                if at < 0:
                    self.note("busy")
                else:
                    timer.start()
                for _ in range(2):   # and the same when the phone asks again
                    self.assertEqual(self.answer(self.her, q["hash"], 2), (409, {"version": 2, "error": "question_changed", "by": "desk"}))
                time.sleep(0.8)
        self.assertEqual(json.loads((self.tmp / "log").read_text().splitlines()[0]), ["rm 0", ""], "it was over before: her hook says nothing")

    def test_her_note_is_written_late(self):
        """The person at the computer was first, and her note says so when the hook has ended already."""
        self.asks("rm a")
        q = self.question()
        self.note("waiting", q["since_ms"] + 100)
        time.sleep(1.2)
        threading.Timer(0.45, self.note, args=("busy", int(time.time() * 1000) + 50)).start()
        self.assertEqual(self.answer(self.her, q["hash"], 2), (409, {"version": 2, "error": "question_changed", "by": "desk"}))

    def test_the_phone_was_first(self):
        """Her note changes because of the answer of the phone, and that is "sent"."""
        for n, at in enumerate((0.35, 0.5)):
            with self.subTest(at):
                self.note("busy", self.began)
                self.asks(f"rm {n}")
                q = self.question()
                self.note("waiting", q["since_ms"] + 100)
                time.sleep(1.2)
                threading.Thread(target=self.taken, args=(n + 1,), daemon=True).start()
                self.assertEqual(self.answer(self.her, q["hash"], 2)[1], {"version": 2, "result": "sent"})
                time.sleep(at)

    def taken(self, rows):
        """As she does it: when her hook has ended she takes its answer, and works on."""
        while not (self.tmp / "log").exists() or len((self.tmp / "log").read_text().splitlines()) < rows:
            time.sleep(0.005)
        self.note("busy")


if __name__ == "__main__":
    unittest.main()
