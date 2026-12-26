"""Her window gets the size of the phone and always its old one back. A real KOVAN, real windows, a real keeper."""

import fcntl
import json
import os
import signal
import subprocess
import sys
import tempfile
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import fit, terminal  # noqa: E402
from kovan_app.screen import core_path  # noqa: E402

PROGRAM = "while :; do sleep 60 & wait; done"


class Fits(test_terminal.Live):
    def setUp(self):
        super().setUp()
        self.phones = self.tmp / "phones"
        self.notes = self.phones / fit.FOLDER

    def size(self, name="work"):
        """Size of the window and its own option for it."""
        return (self.tmux("display-message", "-p", "-t", name, "#{window_width}x#{window_height}"),
                self.tmux("show-options", "-wqv", "-t", name, "window-size"))

    def soon(self, want, name="work", wait=5):
        end = time.monotonic() + wait
        while time.monotonic() < end and self.size(name) != want:
            time.sleep(0.03)
        self.assertEqual(self.size(name), want)

    def over(self, wait=20):
        """Until the host has ended every terminal: a line that was cut may still have its last word on the way."""
        terminals, end = self.server.RequestHandlerClass.terminals, time.monotonic() + wait
        while time.monotonic() < end and any(terminals.values()):
            time.sleep(0.03)
        self.assertFalse(any(terminals.values()), terminals)

    def left(self, wait=3):
        end = time.monotonic() + wait
        while time.monotonic() < end and self.notes.exists() and list(self.notes.iterdir()):
            time.sleep(0.03)
        return [p.name for p in self.notes.iterdir()] if self.notes.exists() else []

    def kept(self):
        """Until the keeper is at work: it is a program of its own, and on a busy computer it comes later than its window."""
        end = time.monotonic() + 30
        while time.monotonic() < end:
            for note in self.notes.iterdir():
                with open(note) as file:
                    try:
                        fcntl.flock(file, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    except BlockingIOError:
                        return
            time.sleep(0.03)
        self.fail("no keeper holds the note")

    def agent(self, name="work"):
        return self.pane(name, f"printf READY; {PROGRAM}", 118, 32)

    def fit(self, line, columns=54, rows=30, want=True):
        n = len([s for s in line.said if s["t"] == "fitted"])
        line.tell(t="fit", **({"columns": columns, "rows": rows} if columns else {}))
        line.read(lambda x: len([s for s in x.said if s["t"] == "fitted"]) > n)
        said = [s for s in line.said if s["t"] == "fitted"][-1]
        self.assertEqual(said["on"], want, line.said)
        return said

    def test_there_and_back(self):
        who = self.agent()
        line = self.ready(*who)
        self.assertIs(line.said[0]["fits"], True)
        self.assertEqual(self.fit(line), {"t": "fitted", "on": True})
        self.assertEqual(self.size(), ("54x30", "manual"))
        pane, fitted = [next(i for i, s in enumerate(line.said) if s["t"] == t) for t in ("pane", "fitted")]
        self.assertEqual((line.said[pane], pane < fitted), ({"t": "pane", "columns": 54, "rows": 30}, True))
        self.fit(line, 90, 20)   # the phone was turned
        self.assertEqual(self.size(), ("90x20", "manual"))
        self.assertEqual(self.fit(line, None, want=False), {"t": "fitted", "on": False})
        self.assertEqual((self.size(), self.left()), (("118x32", ""), []))
        self.fit(line)
        line.sock.close()
        self.soon(("118x32", ""))
        self.assertEqual(self.left(), [])

    def test_fifty_lines_that_were_cut(self):
        who = self.agent()
        for n in range(50):
            line = self.line(*who).read(lambda x: x.said)
            line.tell(t="fit", columns=50 + n % 9, rows=20 + n % 5)
            if n % 3:
                line.read(lambda x: x.said[-1]["t"] == "fitted", seconds=2)
            elif n % 2:
                time.sleep(0.01 * (n % 7))
            line.sock.close()
            if n % 10 == 9:
                self.over()
                self.assertEqual((self.size(), self.left(0)), (("118x32", ""), []), n)

    def test_the_option_comes_back_as_it_was(self):
        who = self.agent()
        self.tmux("resize-window", "-t", "work", "-x", "100", "-y", "25")
        line = self.ready(*who)
        self.fit(line)
        line.close()
        self.soon(("100x25", "manual"))
        self.tmux("set-option", "-w", "-t", "work", "window-size", "largest")
        line = self.ready(*who)
        self.fit(line)
        line.close()
        self.soon(("100x25", "largest"))
        self.tmux("set-option", "-wu", "-t", "work", "window-size")
        self.tmux("set-option", "-g", "window-size", "manual")
        line = self.ready(*who)
        self.fit(line)
        line.close()
        self.soon(("100x25", ""))

    def test_a_size_that_somebody_gave_at_the_computer_stays(self):
        line = self.ready(*self.agent())
        self.fit(line)
        self.tmux("resize-window", "-t", "work", "-x", "130", "-y", "40")
        line.read(lambda x: x.said[-1]["t"] == "fitted" and not x.said[-1]["on"])
        self.assertEqual(line.said[-1], {"t": "fitted", "on": False, "why": "changed"})
        line.close()
        time.sleep(0.5)
        self.assertEqual((self.size(), self.left()), (("130x40", "manual"), []))

    def test_only_while_somebody_looks(self):
        rest = terminal.FIT_REST_S
        self.addCleanup(setattr, terminal, "FIT_REST_S", rest)
        terminal.FIT_REST_S = 1.5
        line = self.ready(*self.agent())
        self.fit(line)
        line.tell(t="seen", seen=False)
        line.read(seconds=0.7)
        line.tell(t="seen", seen=True)
        line.read(seconds=1.6)
        self.assertEqual(self.size()[0], "54x30", "a short look at something else changes nothing")
        line.tell(t="seen", seen=False)
        line.read(lambda x: x.said[-1] == {"t": "fitted", "on": False, "why": "unseen"})
        self.assertEqual(line.said[-1]["why"], "unseen")
        self.assertEqual(self.size(), ("118x32", ""))

    def test_one_phone_for_a_window(self):
        who, other = self.agent(), self.paired()
        first, second = self.ready(*who), self.ready(*who, phone=other)
        self.fit(first)
        self.assertEqual(self.fit(second, 70, 20, want=False)["why"], "refused")
        self.assertEqual(self.size()[0], "54x30")
        second.close()
        time.sleep(0.5)
        self.assertEqual(self.size()[0], "54x30", "the second one takes nothing away")
        first.close()
        self.soon(("118x32", ""))

    def test_the_same_phone_after_a_line_that_broke(self):
        """The host does not know yet that the first line is dead. The phone is back, and wants the size again."""
        who, other = self.agent(), self.paired()
        first = self.ready(*who)
        self.fit(first)
        looking = self.ready(*who)          # the same phone, without the size: it stays
        second = self.ready(*who)
        self.assertEqual(self.fit(second, 60, 20), {"t": "fitted", "on": True})
        self.assertEqual(self.size(), ("60x20", "manual"))
        self.assertIsNone(looking.read(seconds=0.5).closed)
        self.assertIsNotNone(first.read(seconds=3).closed)
        self.assertEqual(self.size()[0], "60x20", "the end of the first one takes nothing away")
        stranger = self.ready(*who, phone=other)
        self.assertEqual(self.fit(stranger, 70, 20, want=False)["why"], "refused", "another phone is not the same one")
        second.close()
        self.soon(("118x32", ""))
        self.assertEqual(self.left(), [])

    def test_what_cannot_be(self):
        line = self.ready(*self.agent())
        for columns, rows in ((39, 30), (301, 30), (54, 9), (54, 201), ("54", 30), (54.0, 30), (True, 30), (54, None)):
            self.assertEqual(self.fit(line, columns, rows, want=False)["why"], "refused", (columns, rows))
        self.assertEqual((self.size(), self.left()), (("118x32", ""), []))
        self.tmux("split-window", "-d", "-t", "work", "cat")
        with self.assertRaises(fit.Refused) as refused:
            fit.Fit([str(core_path(test_terminal.KOVAN)), "-S", self.sock], self.tmux("list-panes", "-t", "work", "-F", "#{pane_id}").split()[0],
                    self.phones).begin(54, 30)
        self.assertEqual(str(refused.exception), "split")

    def client(self, session="work"):
        """A terminal program that shows the windows of tmux as its own, as iTerm2 does."""
        client = subprocess.Popen([str(core_path(test_terminal.KOVAN)), "-S", self.sock, "-C", "attach", "-t", session],
                                  stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, text=True, bufsize=1)
        self.addCleanup(lambda: (client.stdin.close(), client.wait(5)))
        return client

    def test_with_a_terminal_program_on_the_computer(self):
        who = self.agent()
        self.tmux("new-window", "-d", "-t", "work", "cat")
        window, other = self.tmux("list-windows", "-t", "work", "-F", "#{window_id}").split()
        client = self.client()
        for id in (window, other):
            print(f"refresh-client -C {id}:118x32", file=client.stdin)
        time.sleep(0.4)
        line = self.ready(*who)
        self.fit(line, 54, 46)
        self.assertEqual([self.size(id)[0] for id in (window, other)], ["54x32", "118x32"], "no more rows than there")
        self.assertIn({"t": "pane", "columns": 54, "rows": 32}, line.said)
        line.read(seconds=3.5)
        self.assertTrue([s for s in line.said if s["t"] == "fitted"][-1]["on"])
        print(f"refresh-client -C {window}:120x35", file=client.stdin)   # the person makes the program larger meanwhile
        line.read(seconds=1.5)
        self.assertEqual(self.size(window), ("54x35", "manual"))
        line.close()
        self.soon(("120x35", ""), window)

    def test_another_window_that_follows_takes_it_all_back(self):
        who = self.agent()
        self.tmux("new-window", "-d", "-t", "work", "cat")
        window, other = self.tmux("list-windows", "-t", "work", "-F", "#{window_id}").split()
        client = self.client()
        print("refresh-client -C 118x32", file=client.stdin)
        time.sleep(0.4)
        line = self.ready(*who)
        self.fit(line)
        print("refresh-client -C 54x30", file=client.stdin)   # a program that makes itself as small as the small window
        line.read(lambda x: x.said[-1] == {"t": "fitted", "on": False, "why": "refused"})
        self.assertEqual(line.said[-1].get("why"), "refused")
        self.assertEqual((self.size(window)[1], self.left()), ("", []))

    def test_the_host_is_killed(self):
        """A host of its own, so that it can be killed. The keeper works in the same moment, the note is for the next start."""
        self.agent()
        core = [str(core_path(test_terminal.KOVAN)), "-S", self.sock]
        pane = self.tmux("list-panes", "-t", "work", "-F", "#{pane_id}")
        code = ("import sys, time; sys.path.insert(0, sys.argv[1]); from pathlib import Path; from kovan_app import fit\n"
                f"f = fit.Fit({core!r}, {pane!r}, Path(sys.argv[2])); f.begin(54, 30); print(f.keeper.pid, flush=True); time.sleep(60)")
        for keeper_too in (False, True):
            with self.subTest(keeper_too=keeper_too):
                host = subprocess.Popen([sys.executable, "-B", "-c", code, str(Path(fit.__file__).parent.parent), str(self.phones)],
                                        stdout=subprocess.PIPE, text=True)
                keeper = int(host.stdout.readline())
                self.assertEqual(self.size(), ("54x30", "manual"))
                if keeper_too:
                    time.sleep(0.3)
                    os.kill(keeper, signal.SIGKILL)
                host.kill()
                host.wait()
                host.stdout.close()
                if keeper_too:
                    time.sleep(0.5)
                    self.assertEqual((self.size()[0], len(self.left(0))), ("54x30", 1))
                    fit.put_back(self.phones)
                self.soon(("118x32", ""))
                self.assertEqual(self.left(), [])

    def test_the_start_of_a_host_puts_back_what_was_left(self):
        self.agent()
        core = [str(core_path(test_terminal.KOVAN)), "-S", self.sock]
        left = fit.Fit(core, self.tmux("list-panes", "-t", "work", "-F", "#{pane_id}"), self.phones)
        left.begin(54, 30)
        left.keeper.kill()
        left.keeper.wait()
        left.keeper.stdin.close()
        test_terminal.make_server("127.0.0.1", 0, self.store, self.kovan, None, "test-mac", "").server_close()
        self.assertEqual((self.size(), self.left(0)), (("118x32", ""), []))

    def test_the_next_phone_does_not_take_our_size_for_the_old_one(self):
        """It looked at the window while the size of the first phone stood, and wrote its note when that one had gone."""
        self.agent()
        core, slow = str(core_path(test_terminal.KOVAN)), self.tmp / "slow"
        slow.write_text(f'#!/bin/sh\n{core} "$@"; r=$?\n[ "$1 $2 $3" = "-S {self.sock} display-message" ] && [ ! -e {slow}.once ]'
                        f' && touch {slow}.once && sleep 1\nexit $r\n')
        slow.chmod(0o755)
        pane = self.tmux("list-panes", "-t", "work", "-F", "#{pane_id}")
        first, second = (fit.Fit([tool, "-S", self.sock], pane, self.phones) for tool in (core, str(slow)))
        first.begin(54, 30)
        thread = threading.Thread(target=second.begin, args=(60, 20))
        thread.start()
        time.sleep(0.4)
        first.end()
        self.assertEqual(self.size(), ("118x32", ""))
        thread.join()
        self.assertEqual(self.size(), ("60x20", "manual"))
        fit.without_keeper(first.file, first.mark)   # the first one looks again: that note is not his
        self.assertEqual(self.size(), ("60x20", "manual"))
        second.end()
        self.assertEqual((self.size(), self.left()), (("118x32", ""), []))

    def test_only_the_keeper_is_killed(self):
        who = self.agent()
        line = self.ready(*who)
        self.fit(line)
        keepers = subprocess.run(["pgrep", "-f", f"fit.py {self.notes}"], capture_output=True, text=True).stdout.split()
        self.assertEqual(len(keepers), 1)
        os.kill(int(keepers[0]), signal.SIGKILL)
        line.close()
        self.over()
        self.assertEqual((self.size(), self.left(0)), (("118x32", ""), []))
        self.fit(self.ready(*who))

    def test_a_computer_that_starts_no_program_for_a_moment(self):
        """tmux itself fails, with the words that a full table of processes has. That is not "no server"."""
        self.agent()
        core, broken = str(core_path(test_terminal.KOVAN)), self.tmp / "broken"
        tool = self.tmp / "tool"
        tool.write_text(f'#!/bin/sh\nif [ -e {broken} ]; then echo "fork: Resource temporarily unavailable" >&2; exit 1; fi\n'
                        f'exec {core} "$@"\n')
        tool.chmod(0o755)
        for later in (0.4, None):   # it passes while the keeper tries, or the keeper is gone and the host starts anew
            with self.subTest(later=later):
                fitted = fit.Fit([str(tool), "-S", self.sock], self.tmux("list-panes", "-t", "work", "-F", "#{pane_id}"), self.phones)
                fitted.begin(54, 30)
                broken.touch()
                keeper = fitted.keeper
                fitted.end(wait_s=0.1)
                time.sleep(later or 0.4)
                self.assertEqual((self.size()[0], len(self.left(0))), ("54x30", 1), "nothing is forgotten")
                if later is None:
                    keeper.kill()
                    keeper.wait()
                    fit.put_back(self.phones)
                    self.assertEqual((self.size()[0], len(self.left(0))), ("54x30", 1))
                broken.unlink()
                if later is None:
                    fit.put_back(self.phones)
                self.soon(("118x32", ""), wait=8)
                keeper.wait(8)
                self.assertEqual(self.left(), [])

    def test_a_narrower_size_that_does_not_come(self):
        """The phone is turned from wide to narrow, and tmux refuses in that moment."""
        self.agent()
        tool = self.tmp / "tool"
        tool.write_text('#!/bin/sh\ncase "$*" in *"resize-window"*"-x 54 "*) echo "fork: Resource temporarily unavailable" >&2; exit 1;; esac\n'
                        f'exec {core_path(test_terminal.KOVAN)} "$@"\n')
        tool.chmod(0o755)
        fitted = fit.Fit([str(tool), "-S", self.sock], self.tmux("list-panes", "-t", "work", "-F", "#{pane_id}"), self.phones)
        fitted.begin(90, 20)
        self.assertEqual(self.size(), ("90x20", "manual"))
        with self.assertRaises(fit.Refused):
            fitted.begin(54, 30)
        self.soon(("118x32", ""), wait=8)
        self.assertEqual(self.left(), [])

    def test_a_start_does_not_disturb_a_keeper_at_work(self):
        line = self.ready(*self.agent())
        self.fit(line)
        self.kept()
        fit.put_back(self.phones)
        self.assertEqual((self.size()[0], len(self.left(0))), ("54x30", 1))

    def test_a_window_that_is_gone_and_a_server_that_is_gone(self):
        self.pane("other", "exec cat")
        line = self.ready(*self.agent())
        self.fit(line)
        self.tmux("kill-session", "-t", "work")
        line.read(lambda x: x.end())
        self.assertEqual((self.left(), self.size("other")[1]), ([], ""))
        line = self.ready(*self.agent())
        self.fit(line)
        self.tmux("kill-server")
        line.read(lambda x: x.end())
        self.assertEqual(self.left(), [])


class Notes(unittest.TestCase):
    def test_every_line_of_a_note_has_one_length(self):
        lines = [fit.line({"window": "@1", "fitted": [c, r]}) for c, r in ((40, 10), (300, 200), (99, 100), (100, 99))]
        self.assertEqual(len({len(line) for line in lines}), 1)
        self.assertEqual(json.loads(lines[0])["fitted"], [40, 10])

    def test_a_strange_note_stops_no_start(self):
        with tempfile.TemporaryDirectory() as folder:
            (Path(folder) / fit.FOLDER).mkdir()
            for n, text in enumerate(( "no json", "[]", "{}", json.dumps({"command": ["/nowhere"], "window": "@1", "server": "1.1"}))):
                (Path(folder) / fit.FOLDER / f"{n}.json").write_text(text)
            empty = Path(folder) / fit.FOLDER / "empty.json"
            empty.touch()
            fit.put_back(Path(folder))
            other = Path(folder) / fit.FOLDER / "3.json"
            text = json.dumps({"command": ["/bin/sh", "-c", "echo no server running on x >&2; exit 1", "x"], "window": "@1", "server": "1.1", "mark": "now"})
            other.write_text(text)
            fit.without_keeper(other, "before")   # the same name and the same file number, as Linux gives them again at once
            self.assertTrue(other.exists(), "the note of somebody else")
            fit.without_keeper(other, "now")
            self.assertFalse(other.exists())
            self.assertFalse(empty.exists(), "nothing was changed for it, and it must not close the window for ever")


if __name__ == "__main__":
    unittest.main()
