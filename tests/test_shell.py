"""The terminal of a plain shell: programs come and go in it, and it stays. The one of an agent ends with her. On a real KOVAN."""

import contextlib
import os
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import kovan as host  # noqa: E402

SHELLS = [s for s in (("/bin/bash", "--norc --noprofile"), ("/bin/zsh", "-f")) if os.path.exists(s[0])]


class Shell(test_terminal.Live):
    def shell(self, program="/bin/bash", flags="--norc --noprofile", name="work"):
        return self.pane(name, f"PS1='$ ' exec {program} {flags}")

    def opened(self, who):
        line = self.phone.open(*who)
        self.addCleanup(line.close)
        line.read(lambda its: any(w["t"] == "open" for w in its.said) or its.end(), 8)
        self.assertIsNone(line.end())
        return line

    def shows(self, line, text, seconds=5):
        line.read(lambda its: text in its.picture or its.end(), seconds)
        self.assertIsNone(line.end(), line.picture[-300:])
        self.assertIn(text, line.picture)

    def ends(self, line, seconds=6):
        line.read(lambda its: its.end(), seconds)
        self.assertEqual(line.end(), {"t": "end", "why": "agent_ended"}, line.picture[-200:])

    def opening(self, line):
        return next(w for w in line.said if w["t"] == "open")

    def test_programs_come_and_go(self):
        for n, (program, flags) in enumerate(SHELLS):
            with self.subTest(program):
                line = self.opened(self.shell(program, flags, f"w{n}"))
                self.assertIs(self.opening(line).get("shell"), True)
                line.type(b"/bin/echo o''ne; /bin/ls /\r")
                self.shows(line, b"one")
                line.type(b"/bin/sleep 0.6; /bin/echo t''wo\r")
                self.shows(line, b"two")
                line.type(b"/bin/cat\r")
                time.sleep(0.5)
                line.type(b"in the program\r\x04")
                self.shows(line, b"in the program")
                line.type(b"echo th''ree\r")
                self.shows(line, b"three")

    def test_a_command_that_starts_while_the_terminal_opens(self):
        who, view = self.shell(), host.Kovan.view
        self.addCleanup(setattr, host.Kovan, "view", view)

        def later(its, *args, **more):
            command = view(its, *args, **more)
            self.tmux("send-keys", "-t", "work", "/bin/sleep 1; echo aft''er", "Enter")
            time.sleep(0.4)
            return command
        host.Kovan.view = later
        self.shows(self.opened(who), b"after")

    def test_it_ends_with_the_shell(self):
        line = self.opened(self.shell())
        line.type(b"exit\r")
        line.type(b"touch late\r")
        self.ends(line)
        self.assertFalse((self.tmp / "late").exists())

    def test_a_shell_that_becomes_another_program(self):
        line = self.opened(self.shell())
        line.type(b"exec /bin/cat > into\r")
        time.sleep(0.6)
        with contextlib.suppress(OSError):   # it may be closed by now
            for _ in range(5):
                line.type(b"secret\r")
                time.sleep(0.05)
        self.ends(line)
        self.assertEqual((self.tmp / "into").read_bytes(), b"", "no key after it")

    def test_a_respawned_pane(self):
        line = self.opened(self.shell())
        self.tmux("respawn-pane", "-k", "-t", "work", "exec cat > into")
        line.type(b"secret\r")
        line.read(lambda its: its.end(), 6)
        self.assertIn(line.end()["why"], ("agent_ended", "changed"))
        time.sleep(0.3)
        self.assertEqual((self.tmp / "into").read_bytes(), b"")

    def test_a_program_in_the_shell_ends_as_before(self):
        """Opened on the program and not on the shell: its end must not hand a key to the shell behind it."""
        self.shell()
        self.tmux("send-keys", "-t", "work", "/bin/cat", "Enter")
        time.sleep(0.5)
        line = self.opened(self.who("work"))
        self.assertNotIn("shell", self.opening(line))
        line.type(b"\x04")
        time.sleep(0.4)
        line.type(b"touch late\r")
        self.ends(line)
        self.assertFalse((self.tmp / "late").exists())

    def test_who_is_the_first_program_and_no_shell_ends_as_before(self):
        """An agent that was started as the pane's own program."""
        line = self.opened(self.pane("work", "exec cat"))
        self.assertNotIn("shell", self.opening(line))

    def test_a_message_never_goes_by_the_shell(self):
        """What is said to the shell's name does not reach the program that runs in it, and a shell gets no message."""
        who = self.shell()
        line = self.opened(who)
        line.type(b"/bin/cat > into\r")
        time.sleep(0.6)
        body = {"id": "00000000-0000-4000-8000-000000000001", "pin": who[0], "process": who[1], "text": "hello"}
        self.assertEqual(self.phone.ask("POST", "/v2/say", body), (409, {"version": 2, "error": "agent_ended"}))
        self.assertEqual((self.tmp / "into").read_bytes(), b"")
        line.type(b"\x03")
        time.sleep(0.4)
        self.assertEqual(self.phone.ask("POST", "/v2/say", body)[0], 409)
        self.assertIsNone(line.read(None, 0.3).end())

    def again(self, who, **more):
        line = self.phone.open(*who, **{"shell": 1, **more})
        self.addCleanup(line.close)
        line.read(lambda its: any(w["t"] == "open" for w in its.said) or its.end(), 8)
        if line.end():   # as a phone does
            line.close()
        return line

    def test_the_shell_is_opened_again_behind_a_program(self):
        """The line broke while an editor, or an agent, stood in front."""
        who = self.shell()
        self.opened(who).close()
        for name in ("less", "claude"):
            (self.tmp / f"{name}.py").write_text("import time\nprint('IN FRONT ' + __file__[-9:], flush=True)\ntime.sleep(300)\n")
            self.tmux("send-keys", "-t", "work", f"{sys.executable} -I {self.tmp}/{name}.py", "Enter")
            time.sleep(0.8)
            line = self.phone.open(*who)
            self.addCleanup(line.close)
            self.assertEqual(line.read(lambda its: its.end(), 6).end(), {"t": "end", "why": "agent_ended"}, "without the word as before")
            line = self.again(who)
            self.assertIsNone(line.end())
            self.assertIs(self.opening(line)["shell"], True)
            self.shows(line, f"{name}.py"[-9:].encode())
            line.type(b"\x03")
            time.sleep(0.4)
            line.type(b"echo ba''ck\r")
            self.shows(line, b"back")
            line.close()
            self.tmux("send-keys", "-t", "work", "clear", "Enter")

    def test_only_that_very_shell_is_opened_again(self):
        ended, changed = {"t": "end", "why": "agent_ended"}, {"t": "end", "why": "changed"}
        who = self.shell()
        pid, start = who[1].split(".")
        for process in (f"{pid}.{int(start) + 1}", f"{int(pid) + 1}.{start}", f"{os.getpid()}.{start}"):
            self.assertEqual(self.again((who[0], process)).end(), ended, process)
        self.tmux("send-keys", "-t", "work", "/bin/cat", "Enter")
        time.sleep(0.5)
        self.assertEqual(self.again(self.who("work")).end(), ended, "in front, and not the first program")
        self.assertEqual(self.again(self.pane("cat", "exec cat")).end(), ended, "the first program, and no shell")
        other = self.shell(name="other")
        self.assertEqual(self.again((who[0], other[1])).end(), ended, "the shell of another pane")
        self.tmux("send-keys", "-t", "other", "/bin/bash --norc --noprofile", "Enter")
        time.sleep(0.5)
        inner = self.who("other")
        self.assertNotEqual(inner[1], other[1])
        self.assertEqual(self.again(inner).end(), ended, "a second shell inside the first")
        self.assertIsNone(self.again(other).end())
        self.tmux("send-keys", "-t", "work", "C-c")
        self.tmux("send-keys", "-t", "work", "exec /bin/cat > into", "Enter")
        time.sleep(0.6)
        self.assertEqual(self.again(who).end(), ended, "it has become another program")
        self.tmux("respawn-pane", "-k", "-t", "work", "PS1='$ ' exec /bin/bash --norc --noprofile")
        time.sleep(0.5)
        self.assertEqual(self.again(who).end(), changed, "another shell in the same pane")
        self.assertIsNone(self.again(self.who("work")).end())
        self.assertEqual(self.phone.open(*self.who("work"), shell="yes").status, 400)

    def test_whom_it_is_for(self):
        """An older KOVAN has no word for it: then the terminal of a shell ends as before."""
        row = {"pin": {"pid": 7}, "process": {"pid": 7, "started": 1}, "agent": None, "kind": "terminal"}
        flags = {*host.VIEW_FLAGS, "--follow-pane"}
        self.assertTrue(host.is_shell(row, flags, "/opt/x/bin/zsh"))
        self.assertFalse(host.is_shell(row, flags, "/usr/bin/less") or host.is_shell(row, flags, None))
        for change, its in (({}, host.VIEW_FLAGS), ({"process": {"pid": 8, "started": 1}}, flags), ({"process": None}, flags),
                            ({"agent": "claude"}, flags), ({"kind": "unknown"}, flags), ({"kind": None}, flags)):
            self.assertFalse(host.is_shell({**row, **change}, its, "/bin/bash"), change)
        self.assertTrue(os.path.samefile(host.program_of(os.getpid()), sys.executable) or "ython" in host.program_of(os.getpid()))
        self.assertIsNone(host.program_of(2 ** 22 + 5))


if __name__ == "__main__":
    unittest.main()
