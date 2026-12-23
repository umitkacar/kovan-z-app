"""What a phone gets from /v2/terminal is painted by KOVAN's own view, and it is a short list (docs/contract-v2.md, "What the
bytes are"). A phone draws this list and nothing else, so whatever is new has to be seen here first."""

import base64
import json
import re
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402

STREAMS = Path(__file__).resolve().parent / "contract" / "terminal"
PIECE = re.compile(rb"\x1b\[[0-?]*[ -/]*[@-~]|\x1b.?|[\x00-\x1f\x7f]|[^\x00-\x1f\x7f]+", re.S)
LOOK = rb"(?:[01235789]|21|5:?3|4(?::[0-5])?|3[0-79]|4[0-79]|9[0-7]|10[0-7]|[345]8[;:](?:5[;:]\d{1,3}|2[;:]:?\d{1,3}[;:]\d{1,3}[;:]\d{1,3}))"
LIST = re.compile(rb"\x1b\[(?:\d+;\d+H|2K|2J|0?m|" + LOOK + rb"(?:;" + LOOK + rb")*m|\?25[hl]|\d q|5n|\?2004\$p|\?1007(?:\$p|[hlsr])|"
                  rb"\?(?:1|7|1000|1002|1003|1005|1006|1049|2004)[hl])")
# Everything that a program may ask of a terminal and that a phone must never have to understand.
PROGRAM = r"""
import sys, time
time.sleep(1)
E = "\x1b"
w = lambda s: (sys.stdout.write(s), sys.stdout.flush(), time.sleep(.02))
for n in (1, 2, 3, 4, 5, 7, 8, 9, 21, 53): w(f"{E}[{n}mlook{n}{E}[0m ")
w(f"\r\n{E}[4:3m{E}[58;2;255;80;0mcurled{E}[0m {E}[38;5;200mink{E}[48;2;1;2;3mpaper{E}[0m\ttab\x08\x08\x07\r\n")
w(f"{E}(0lqqk{E}(B {E}]0;a title\x07{E}]8;;https://example.invalid{E}\\link{E}]8;;{E}\\{E}]52;c;c2VjcmV0\x07{E}]11;?\x07{E}]4;1;?\x07")
w(f"{E}[6n{E}[c{E}[>c{E}[?25$p{E}[18t{E}[21t{E}P$qm{E}\\{E}Pq#0;2;0;0;0#0~~{E}\\{E}_Gi=1,a=q,s=1,v=1;AAAA{E}\\{E}]1337;File=inline=1:AAAA\x07")
w(f"{E}[5;20r{E}[20;1H" + "\r\n".join(f"row {n}" for n in range(40)) + f"{E}[r{E}[8;1H{E}[3L{E}[12;1H{E}[2M{E}[9;5H{E}[4@{E}[3P{E}[5X{E}[2S{E}[1T{E}[1J{E}[K")
w(f"{E}[?1h{E}={E}[?1002h{E}[?1006h{E}[?2004h{E}[?2026h{E}[?2026l{E}[3 q{E}[?1049h{E}[?1049l{E}7{E}8{E}M{E}[?25l{E}[?25h{E}H{E}[3g{E}#8{E}c")
w("Günaydın 日本 the end")
time.sleep(60)
"""


def strange(data):
    return sorted({p[:40] for p in PIECE.findall(data) if (p[0] < 0x20 or p[0] == 0x7f) and not LIST.fullmatch(p)})


class TheList(unittest.TestCase):
    def test_the_recorded_streams_keep_to_it(self):
        files = sorted(p for p in STREAMS.glob("*.json") if p.name != "widths.json")
        self.assertEqual(len(files), 7)
        for file in files:
            events = json.loads(file.read_text())["events"]
            self.assertEqual(strange(b"".join(base64.b64decode(what) for kind, what in events if kind == "b")), [], file.name)

    def test_what_it_is_not(self):
        for bad in (b"\n", b"\t", b"\x07", b"\x1b[K", b"\x1b[J", b"\x1b[3L", b"\x1b[2;5r", b"\x1b[6n", b"\x1b[c", b"\x1b]0;x\x07", b"\x1bPq\x1b\\", b"\x1bM",
                    b"\x1b[?47h", b"\x1b[6m", b"\x1b[38;5m", b"\x1b[1;1;1H", b"\x1b[4:6m"):
            self.assertNotEqual(strange(b"a" + bad + b"b"), [], bad)


class Painted(test_terminal.Live):
    def test_a_program_that_asks_for_everything_else(self):
        (self.tmp / "asks.py").write_text(PROGRAM)
        who = self.pane("work", f"exec {sys.executable} -I {self.tmp}/asks.py", 100, 30)
        line = self.phone.open(*who)
        self.addCleanup(line.close)
        line.read(lambda its: "the end".encode() in its.picture, 15)
        self.assertIn("日本 the end".encode(), line.picture)
        self.assertEqual(strange(line.picture), [])
        for hidden in (b"a title", b"example.invalid", b"c2VjcmV0", b"1337"):
            self.assertNotIn(hidden, line.picture)
        self.assertGreater(len(PIECE.findall(line.picture)), 100, "too little came to say anything")


if __name__ == "__main__":
    unittest.main()
