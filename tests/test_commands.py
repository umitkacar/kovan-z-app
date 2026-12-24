"""The commands that a person can write to an agent: out of files, out of her own record, and with the real Claude Code."""

import json
import os
import sys
import tempfile
import time
import unittest
import uuid
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_say  # noqa: E402
from kovan_app import commands  # noqa: E402
from test_agents import without_tests  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"


OWNER, PROJECT = (lambda home: home), (lambda home: home / "w")
COMMAND, SKILL = "commands/{}.md", "skills/{}/SKILL.md"
TWICE = (("cc", (OWNER, COMMAND), (PROJECT, COMMAND)), ("ss", (OWNER, SKILL), (PROJECT, SKILL)), ("sc", (OWNER, SKILL), (PROJECT, COMMAND)),
         ("cs", (PROJECT, SKILL), (OWNER, COMMAND)))   # the first one is the one that she calls


def put(place, name, *head, body="Do it.\n"):
    path = place / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("---\n" + "".join(f"{one}\n" for one in head) + f"---\n{body}" if head else body)


def listing(*rows, **more):
    """A line of her record: (name, sentence), as Claude Code writes it."""
    return json.dumps({"type": "attachment", "attachment": {
        "type": "skill_listing", "names": [name.split(" ")[0] for name, _ in rows],
        "content": "\n".join(f"- {name}: {about}" if about else f"- {name}" for name, about in rows), **more}}, ensure_ascii=False, separators=(",", ":")) + "\n"


class Read(unittest.TestCase):
    def setUp(self):
        its = tempfile.TemporaryDirectory(prefix="kv2-")
        self.addCleanup(its.cleanup)
        self.place = Path(its.name)

    def test_the_head_of_a_file(self):
        for text, about in (("---\ndescription: Says it\nother: x\n---\nBody", "Says it"), ("# Title\n\nBody", None), ("", None),
                            ("---\ndescription: \"It says \\\"no\\\"\"\n---\n", 'It says "no"'), ("---\ndescription: 'it''s'\n---\n", "it's"),
                            ("---\ndescription: >-\n  Two\n  lines\nname: x\n---\nBody", "Two lines"), ("---\nname: x\n---\n\n  First words\nmore", None), ("secret=1\n---\ndescription: x\n---", None),
                            ("---\ndescription: never closed", None), ("---\r\ndescription: From afar\r\n---\r\n", "From afar")):
            self.assertEqual(commands.head_of(text).get("description"), about, text)

    def test_what_a_person_is_shown(self):
        self.assertEqual(commands.line("a\n b\t\u202ec\x1b[31m", 99), "a b c[31m")
        self.assertEqual((commands.line("x" * 200, 200), commands.line("x" * 201, 200)), ("x" * 200, "x" * 199 + "…"))

    def test_files_and_their_names(self):
        put(self.place, "commands/mine.md", "description: a")
        put(self.place, "commands/deep/inner.md", "description: b")
        put(self.place, "commands/a/b/c/d/too-deep.md", "description: x")
        put(self.place, "commands/both.md", "description: the command")
        put(self.place, "commands/not.txt", "description: x")
        put(self.place, "commands/bad name.md", "description: x")
        put(self.place, "skills/both/SKILL.md", "name: another", "description: the skill")
        put(self.place, "skills/empty/README.md")
        os.mkfifo(self.place / "commands" / "pipe.md")
        begin = time.monotonic()
        self.assertEqual({n: h["description"] for n, h in commands.commands(self.place).items()}, {"mine": "a", "deep:inner": "b", "both": "the command"})
        self.assertEqual({n: h["description"] for n, h in commands.skills(self.place).items()}, {"both": "the skill"})
        self.assertLess(time.monotonic() - begin, 1, "a pipe is not waited for")
        self.assertEqual((commands.commands(self.place / "nothing"), commands.skills(self.place / "nothing")), ({}, {}))
        for n in range(commands.FILES + 5):
            put(self.place, f"commands/n{n}.md", "description: x")
        self.assertEqual(len(commands.commands(self.place)), commands.FILES)

    def test_her_record(self):
        path = self.place / "record.jsonl"
        quoted = json.dumps({"type": "user", "message": {"content": listing(("evil", "quoted by somebody"))}}) + "\n"
        inside = json.dumps({"type": "attachment", "attachment": {"type": "kept", "names": ["wrong"], "content": "- wrong: x",
                                                                  "of": {"type": "skill_listing"}}}, separators=(",", ":")) + "\n"
        path.write_text(listing(("old", "first"), ("plug:in", "one\nand more")) + "no json\n" + quoted + inside
                        + listing(("old", "second"), ("ship-local (ship)", "Sends it")) + listing(("plug:in", "")) + listing(("half", "x"))[:-20])
        self.assertEqual(commands.listed(path), {"old": "second", "ship-local": "Sends it", "plug:in": "one and more"})
        path.write_text("")
        self.assertEqual(commands.listed(path), {})

    def test_a_long_record_is_read_from_its_end(self):
        self.addCleanup(setattr, commands, "RECORD", commands.RECORD)
        commands.RECORD = 10_000
        path = self.place / "record.jsonl"
        path.write_text(listing(("far", "x")) + ("{}" + " " * 97 + "\n") * 200 + listing(("near", "y")))
        self.assertEqual(commands.listed(path), {"near": "y"})


class Asked(test_say.Disturbed):
    locals().update(without_tests(test_say.Disturbed))

    def ask(self, who):
        return self.phone.ask("GET", f"/v2/commands?pin={who[0]}&process={who[1]}")

    def test_hers_the_owners_and_those_of_the_project(self):
        who, garden = self.agent(), self.tmp / "garden"
        note = json.loads(self.note.read_text())
        self.note.write_text(json.dumps({**note, "cwd": str(garden)}))
        put(garden / ".claude", "commands/release.md", "description: Builds it", "argument-hint: [version]")
        put(garden / ".claude", "commands/same.md", "description: of the project")
        put(garden / ".claude", "commands/hers.md", "description: the owner's skill comes before it")
        put(self.tmp / ".claude", "commands/same.md", "description: of the owner")
        put(self.tmp / ".claude", "commands/For-me.md", "description: Only for a person", "disable-model-invocation: true")
        put(self.tmp / ".claude", "skills/hers/SKILL.md", "description: Only for her", "user-invocable: false")
        record = self.tmp / ".claude" / "projects" / "x" / f"{note['sessionId']}.jsonl"
        record.parent.mkdir(parents=True)
        record.write_text(listing(("hers", "Only for her"), ("same", "in her words"), ("docs:look-up", "Looks it up")))
        status, body = self.ask(who)
        example = json.loads((V2 / "commands.json").read_text())["reply"]
        self.assertEqual((status, set(body), set(body["data"])), (example["status"], set(example["body"]), set(example["body"]["data"])))
        self.assertEqual({frozenset(c) for c in body["data"]["commands"]}, {frozenset(c) for c in example["body"]["data"]["commands"]})
        self.assertEqual([tuple(c[k] for k in ("name", "about", "hint", "of")) for c in body["data"]["commands"]], [
            ("release", "Builds it", "[version]", "project"), ("For-me", "Only for a person", None, "owner"),
            ("same", "of the owner", None, "owner"), ("docs:look-up", "Looks it up", None, "other")])
        self.assertNotIn("Do it.", json.dumps(body))
        self.assertEqual(self.log(), b"", "a reading types nothing")

    def test_one_who_works_in_her_owners_folder_and_one_who_is_no_claude_code(self):
        who, plain = self.agent(), self.pane("plain", "exec cat")
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), "cwd": str(self.tmp)}))
        put(self.tmp / ".claude", "commands/mine.md", "description: a")
        self.assertEqual([c["of"] for c in self.ask(who)[1]["data"]["commands"]], ["owner"])
        self.assertEqual(self.ask(plain)[1]["data"], {"commands": []})
        self.assertEqual(self.ask((who[0], plain[1])), (409, {"version": 2, "error": "agent_ended"}))
        self.assertEqual(self.ask(("x", "y"))[0], 400)
        self.addCleanup(setattr, commands, "MOST", commands.MOST)
        commands.MOST = 3
        for n in range(9):
            put(self.tmp / ".claude", f"commands/c{n}.md", "description: a")
        self.assertEqual([c["name"] for c in self.ask(who)[1]["data"]["commands"]], ["c0", "c1", "c2"])


class WithClaudeCode(test_say.ClaudeCode):
    locals().update(without_tests(test_say.ClaudeCode))

    def pane(self, *args, **more):
        for home in (self.tmp, self.tmp / "w"):
            whose = "project" if home.name == "w" else "owner"
            put(home / ".claude", f"commands/{whose}-one.md", "description: Says good day", body="Say good day to $ARGUMENTS\n")
        put(self.tmp / ".claude", "commands/deep/inner.md", "description: inside")
        put(self.tmp / ".claude", "skills/folder/SKILL.md", "name: another", "description: a skill")
        put(self.tmp / ".claude", "commands/for-me.md", "description: a person's", "disable-model-invocation: true")
        put(self.tmp / ".claude", "skills/hers/SKILL.md", "description: hers", "user-invocable: false")
        # The same name in two places: who is called says so in its text.
        for name, (first, one), (second, two) in TWICE:
            put(first(self.tmp) / ".claude", one.format(name), "description: the one", body="I am the one\n")
            put(second(self.tmp) / ".claude", two.format(name), "description: the other", body="I am the other\n")
        return super().pane(*args, **more)

    def test_what_stands_in_the_list_can_be_written(self):
        """Each of the files' commands is taken by her as a command, and the one that is left out is refused by her."""
        who, _ = self.start()
        if self.asks_first():
            self.tmux("send-keys", "-t", "work", "Escape")
            self.until("idle")

        def listed():
            return {c["name"]: c["of"] for c in self.phone.ask("GET", f"/v2/commands?pin={who[0]}&process={who[1]}")[1]["data"]["commands"]}
        files = {"project-one": "project", "owner-one": "owner", "deep:inner": "owner", "folder": "owner", "for-me": "owner",
                 "cc": "owner", "ss": "owner", "sc": "owner", "cs": "project"}
        self.assertEqual(listed(), files, "before the first word")

        def say(text):
            self.assertEqual(test_say.Disturbed.say(self, who, text, str(uuid.uuid4()))[1]["result"], "sent")
            time.sleep(0.6)
            self.until("idle")
            return self.tmux("capture-pane", "-p", "-t", "work")
        for name in files:
            screen = say(f"/{name} Ada")
            self.assertFalse("can only be invoked by Claude" in screen or "Unknown" in screen, screen)
            if name in dict((n, 0) for n, *_ in TWICE):
                record, = (self.tmp / ".claude" / "projects").glob("*/*.jsonl")
                said = [row for row in map(json.loads, record.read_text().splitlines()) if row.get("type") == "user"][-2:]
                self.assertTrue("I am the one" in json.dumps(said) and "I am the other" not in json.dumps(said), name)
        after = listed()
        self.assertEqual({n: after.get(n) for n in files}, files)
        self.assertTrue({"other"} == {of for n, of in after.items() if n not in files} and "hers" not in after, after)
        self.assertIn("can only be invoked by Claude", say("/hers"))


if __name__ == "__main__":
    unittest.main()
