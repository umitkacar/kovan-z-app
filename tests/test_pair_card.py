"""The card 'Pair with NAME?' leads to a computer that can be a stranger's. Its button is the only way to a pairing, and a tap in the
first moment does nothing. Read out of the app's source: no phone runs here."""

import re
import unittest
from pathlib import Path

APP = Path(__file__).resolve().parent.parent / "ios" / "KovanApp"


class PairCard(unittest.TestCase):
    def test_one_guarded_way(self):
        view = (APP / "PairView.swift").read_text(encoding="utf-8")
        calls = [line.strip() for line in view.splitlines() if re.search(r"(?<!func )\bstart\(", line)]
        self.assertEqual(calls, ['if arrival != .noRoom { Button("Pair") { if card.takes() { start(link) } }.buttonStyle(HoneyButtonStyle()) }'])
        self.assertEqual(view.count("model.startPairing("), 1)
        others = [f.name for f in APP.glob("*.swift") if f.name != "PairView.swift" and re.search(r"(?<!func )\bstartPairing\(", f.read_text(encoding="utf-8"))]
        self.assertEqual(others, [])
        self.assertIn(".onAppear { card.comes() }", view)
        self.assertIn(".onChange(of: model.pendingLink) { card.comes() }", view, "a new link under the same card is a new card")


if __name__ == "__main__":
    unittest.main()
