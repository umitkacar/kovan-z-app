"""The terminal of a plain shell: programs come and go in it, and it stays. The one of an agent ends with her. On a real KOVAN."""

import contextlib
import fcntl
import os
import signal
import struct
import subprocess
import sys
import termios
import time
import tty
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import kovan as host  # noqa: E402
from kovan_app import terminal  # noqa: E402

# Wants paste marks at its prompt and gives them up while it works, as zsh and today's bash do.
PROMPT = r"""
import os, time, tty
tty.setraw(0)
log, held = open("lines", "w"), b""
os.write(1, b"READY\r\n")
while True:
    os.write(1, b"\x1b[?2004h> ")
    while b"\r" not in held:
        held += os.read(0, 1)
    line, _, held = held.partition(b"\r")
    os.write(1, b"\x1b[?2004l")
    time.sleep(0.03)
    log.write(line.decode() + "\n")
    log.flush()
    os.write(1, b"\r\ngot " + line + b".\r\n")
"""
MARKS = r"""
import os, time, tty
tty.setraw(0)
os.write(1, b"\x1b[?2004hREADY\r\n")
got = b""
while not got.endswith(b"\x1b[201~x"):
    got += os.read(0, 65536)
open("pasted", "wb").write(got)
os.write(1, b"done\r\n")
time.sleep(60)
"""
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

    def shows(self, line, text, seconds=20):
        """A busy computer shows a long line after more than five seconds, whole. Then this says late, and is not red."""
        began = time.monotonic()
        line.read(lambda its: text in its.picture or its.end(), seconds)
        took = time.monotonic() - began
        self.assertIsNone(line.end(), line.picture[-300:])
        self.assertIn(text, line.picture, f"not there after {took:.1f} s")
        if took > 5:
            print(f"late, after {took:.1f} s: {text!r}", file=sys.stderr, flush=True)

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
        for n, (program, flags) in enumerate(SHELLS):
            who = self.shell(program, flags, f"w{n}")
            line = self.opened(who)
            self.shows(line, b"$")   # a shell that still begins would read them later
            line.type(b"exit\r")
            line.type(b"touch late\r")
            self.ends(line)
            self.assertFalse((self.tmp / "late").exists(), program)

    def test_lines_that_are_typed_fast_are_no_paste(self):
        """A slow way brings them at once. In one piece KOVAN takes them for a paste without marks, and refuses it while the
        phone has not yet said that it makes marks: at the opening, and over a far line at every prompt."""
        (self.tmp / "prompt.py").write_text(PROMPT)
        who, want = self.pane("work", f"exec {sys.executable} -I {self.tmp}/prompt.py"), []
        for n in range(16):
            line = self.opened(who)
            for k in range(3):
                line.type(b"line %d.%d\r" % (n, k))
                want.append(f"line {n}.{k}")
            want.append(f"{n:02} " + "letters " * 6 + "end")   # and more letters at once than a hand types
            for letter in want[-1]:
                line.type(letter.encode())
            line.type(b"\r")
            self.shows(line, want[-1].encode())
            self.shows(line, b"end.")
            line.close()
        self.assertEqual((self.tmp / "lines").read_text().split("\n"), [*want, ""])

    def test_what_is_unread_is_known_at_once(self):
        """Asked right behind the write, on a bare terminal. Without the look before it Linux says 0 in four of a hundred."""
        master, slave = os.openpty()
        self.addCleanup(os.close, master)
        self.addCleanup(os.close, slave)
        tty.setraw(slave)
        view = terminal.View.__new__(terminal.View)   # its terminal alone, no KOVAN behind it
        view.name, wrong = os.ttyname(slave), 0
        for _ in range(5_000):
            os.write(master, b"line\r")
            wrong += view.unread() != 5
            os.read(slave, 100)
        self.assertEqual(wrong, 0)
        self.assertEqual(view.unread(), 0)

    def stands(self, pid):
        """The signal comes back before the program has stopped, and until each of its threads has, it reads on."""
        def states():
            if sys.platform == "linux":
                return [t.read_text().rpartition(")")[2].split()[0] for t in Path(f"/proc/{pid}/task").glob("*/stat")]
            return [subprocess.run(["ps", "-o", "state=", "-p", str(pid)], capture_output=True, text=True, check=True).stdout.strip()[:1]]
        end = time.monotonic() + 5
        while set(now := states()) != {"T"}:
            self.assertLess(time.monotonic(), end, now)
            time.sleep(0.002)

    def test_the_next_line_waits_until_this_one_was_read(self):
        """KOVAN's view is stopped for a moment: what stands in front of it is one line, and all come when it goes on. The same
        when the app is closed right behind them."""
        for n, closes in enumerate((False, True)):
            line = self.opened(self.pane(f"w{n}", f"stty raw -echo; printf READY; exec cat > keys{n}"))
            self.shows(line, b"READY")
            line.read(None, 0.3)
            view = int(subprocess.run(["pgrep", "-n", "-f", f"{self.sock} machine-join"], capture_output=True, text=True, check=True).stdout)
            if sys.platform == "linux":
                name = os.readlink(f"/proc/{view}/fd/0")
            else:
                found = subprocess.run(["lsof", "-a", "-p", str(view), "-d", "0", "-Fn"], capture_output=True, text=True, check=True).stdout
                name = next(row[1:] for row in found.splitlines() if row.startswith("n"))
            os.kill(view, signal.SIGSTOP)
            try:
                self.stands(view)
                for k in range(3):
                    line.type(b"line %d\r" % k)
                if closes:
                    line.close()
                time.sleep(0.4)
                fd = os.open(name, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
                waiting = struct.unpack("i", fcntl.ioctl(fd, termios.FIONREAD, bytes(4)))[0]
                os.close(fd)
            finally:
                os.kill(view, signal.SIGCONT)
            self.assertEqual(waiting, len(b"line 0\r"), closes)
            time.sleep(1)
            self.assertEqual((self.tmp / f"keys{n}").read_bytes(), b"line 0\rline 1\rline 2\r", closes)
            line.close()

    def test_many_keys_at_once_are_not_late(self):
        """Six hundred keys that waited in a tunnel for a moment: all of them come, in their order and in time."""
        line = self.opened(self.pane("work", "stty raw -echo; printf READY; exec cat > keys"))
        self.shows(line, b"READY")
        for n in range(600):
            line.type(b"%d" % (n % 10))
        line.type(b"\r")
        end = time.monotonic() + 20   # KOVAN needs some milliseconds for each on a busy computer
        while not (self.tmp / "keys").read_bytes().endswith(b"\r") and time.monotonic() < end:
            time.sleep(0.05)
        self.assertEqual((self.tmp / "keys").read_bytes(), b"0123456789" * 60 + b"\r")
        self.assertIsNone(line.read(None, 0.2).end())

    def test_a_paste_stays_whole(self):
        """Its lines are not typed one by one, also when it is longer than one piece."""
        (self.tmp / "marks.py").write_text(MARKS)
        line = self.opened(self.pane("work", f"exec {sys.executable} -I {self.tmp}/marks.py"))
        self.shows(line, b"READY")
        text = b"\r".join(b"a line of a paste %d" % n for n in range(400))
        whole = b"\x1b[200~" + text + b"\x1b[201~"
        for at in range(0, len(whole), 1_500):
            line.type(whole[at:at + 1_500])
        line.type(b"x")
        self.shows(line, b"done", 10)
        self.assertEqual((self.tmp / "pasted").read_bytes(), whole + b"x")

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
