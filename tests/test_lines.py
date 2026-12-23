"""Reading back in the terminal of an agent, on a real KOVAN over TLS."""

import json
import sys
import threading
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import screen  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"


class Back(test_terminal.Live):
    def lines(self, who, **change):
        pin, process = change.get("pin", who[0]), change.get("process", who[1])
        return self.phone.ask("GET", f"/v2/lines?pin={pin}&process={process}")

    def shows(self, script, **size):
        """A pane whose program has written this and waits."""
        (self.tmp / "show.py").write_text(f"import sys, time\n{script}\nsys.stdout.flush()\ntime.sleep(300)\n")
        return self.pane("work", f"exec {sys.executable} -I {self.tmp}/show.py", **size)

    def test_all_that_she_has_written(self):
        long = "wide " * 50 + "END"
        who = self.shows(f"for n in range(200): print('line', n, '  ')\nprint({long!r})\nprint()\nprint('\\x1b[31mGünaydın\\x1b[0m 🐝')",
                         columns=80, rows=20)
        status, body = self.lines(who)
        example = json.loads((V2 / "lines.json").read_text())["reply"]
        self.assertEqual((status, set(body), set(body["data"])), (example["status"], set(example["body"]) | {"addresses"} & set(body),
                                                                  set(example["body"]["data"])))
        self.assertEqual(body["data"], {"lines": [*(f"line {n}" for n in range(200)), long, "", "Günaydın 🐝"], "more": False, "alternate": False})

    def test_nothing_changes_for_the_person_at_the_computer(self):
        who = self.shows("for n in range(100): print(n)", rows=20)
        self.tmux("copy-mode", "-t", "work")
        self.tmux("send-keys", "-t", "work", "-X", "-N", "7", "scroll-up")
        look = ("display-message", "-p", "-t", "work", "#{pane_in_mode} #{scroll_position} #{pane_width}x#{pane_height} #{session_attached} #{history_size}")
        before = self.tmux(*look)
        self.assertTrue(before.startswith("1 7 "), before)
        self.assertEqual(self.lines(who)[1]["data"]["lines"], [str(n) for n in range(100)], "all of it, wherever somebody scrolls")
        self.assertEqual(self.tmux(*look), before)

    def test_the_newest_when_there_is_too_much(self):
        for name, value in (("READ_BACK", 50), ("READ_BYTES", 1_000)):
            self.addCleanup(setattr, screen, name, getattr(screen, name))
            setattr(screen, name, value)
        who = self.shows("for n in range(100): print('n%03d' % n)", rows=20)
        data = self.lines(who)[1]["data"]
        self.assertEqual((data["lines"][0], data["lines"][-1], data["more"]), ("n031", "n099", True))
        screen.READ_BYTES = 50   # five bytes each, with the end of the line
        data = self.lines(who)[1]["data"]
        self.assertEqual((data["lines"], data["more"]), ([f"n{n:03}" for n in range(90, 100)], True))

    def test_a_program_on_the_alternate_screen(self):
        """What stands above it is from before it, perhaps of another day."""
        who = self.shows("for n in range(100): print('old', n)\nprint('\\x1b[?1049h\\x1b[H\\x1b[2Jher picture')", rows=20)
        self.assertEqual(self.tmux("display-message", "-p", "-t", "work", "#{alternate_on}"), "1")
        self.assertEqual(self.lines(who)[1]["data"], {"lines": ["her picture"], "more": False, "alternate": True})
        self.addCleanup(setattr, screen, "READ_BACK", screen.READ_BACK)
        screen.READ_BACK = 50
        self.assertFalse(self.lines(who)[1]["data"]["more"], "there are older ones, and they are not hers")

    def test_another_program_that_comes_meanwhile(self):
        who, back = self.shows("print('hers')"), screen.Screen.back
        self.addCleanup(setattr, screen.Screen, "back", back)

        def late(its, *args):
            self.tmux("respawn-pane", "-k", "-t", "work", "echo secret; exec cat")
            time.sleep(0.4)
            return back(its, *args)
        screen.Screen.back = late
        self.assertEqual(self.lines(who), (409, {"version": 2, "error": "changed"}))

    def test_one_reading_at_a_time_for_each_phone(self):
        who, other, back, held, go = self.shows("print('hers')"), self.paired(), screen.Screen.back, threading.Event(), threading.Event()
        self.addCleanup(setattr, screen.Screen, "back", back)

        def slow(its, *args):
            if not held.is_set():
                held.set()
                go.wait(10)
            return back(its, *args)
        screen.Screen.back, got = slow, []
        first = threading.Thread(target=lambda: got.append(self.lines(who)[0]))
        first.start()
        self.assertTrue(held.wait(5))
        self.assertEqual(self.lines(who), (503, {"version": 2, "error": "busy"}))
        self.assertEqual(other.ask("GET", f"/v2/lines?pin={who[0]}&process={who[1]}")[0], 200)
        go.set()
        first.join()
        self.assertEqual((got, self.lines(who)[0]), ([200], 200))

    def test_an_empty_one(self):
        self.assertEqual(self.lines(self.shows("pass"))[1]["data"], {"lines": [], "more": False, "alternate": False})

    def test_only_the_program_that_was_named(self):
        who = self.shows("print('secret of the next one')")
        server, *rest = who[0].split(".")
        for change, want in (({"process": "1.1"}, "agent_ended"), ({"pin": ".".join([str(int(server) + 1), *rest])}, "changed")):
            status, body = self.lines(who, **change)
            self.assertEqual((status, "data" in body), (409, False), (want, body))
        for change in ({"process": "x"}, {"pin": "../x"}, {"pin": ""}):
            self.assertEqual(self.lines(who, **change), (400, {"version": 2, "error": "bad_request"}))
        with self.assertRaises(screen.PaneGone):
            self.kovan_screen().back("%" + who[0].split(".")[4], int(server) + 1)
        stranger = type(self.phone)(self.tmp, self.server.server_address, self.phone.fingerprint)
        stranger.id = self.phone.id
        self.assertEqual(stranger.ask("GET", f"/v2/lines?pin={who[0]}&process={who[1]}")[0], 401)

    def kovan_screen(self):
        return screen.Screen(self.kovan.program, self.kovan.route())


if __name__ == "__main__":
    unittest.main()
