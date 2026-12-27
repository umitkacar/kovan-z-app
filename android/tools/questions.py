"""The questions that the host's own tests let it write, as one file for the tests of this app.

    python3 android/tools/questions.py [CHECKOUT]            writes android/app/src/test/resources/questions.json
    python3 android/tools/questions.py --older NAME CHECKOUT    writes questions-NAME.json: of a host that people have and that knows less
    python3 android/tools/questions.py --check ...           says whether that file is still what the host of CHECKOUT writes

Nothing in the file is written by hand: the tests of tests/test_ask.py that call `described` run here, and each answer that they get is
kept beside what was asked. `high` is the list of signs that the host never lets stand, and `as_a_picture`, `before_a_joiner` and
`behind_a_joiner` say where a sign that nobody sees belongs to a picture. The app has the same four: a host without one of them is refused, and
with --older its list is empty. Such a host is asked what stands in questions.json as well, so the two can be held against each other. CHECKOUT is a tree of this repository with the host that is meant, this one when none is named. `ask` is the sum
of the host's file, so a reader knows which host it was."""
import copy, hashlib, inspect, json, sys, unittest
from pathlib import Path

HERE = Path(__file__).resolve().parents[2]
FILE = HERE / "android" / "app" / "src" / "test" / "resources" / "questions.json"
LISTS = {"high": "HIGH_RANGES", "as_a_picture": "AS_A_PICTURE", "before_a_joiner": "BEFORE_A_JOINER", "behind_a_joiner": "BEHIND_A_JOINER"}    # as this file and as the host call them
LONGEST = 20_000    # of what was asked: a heap of 200,000 marks is a test of the host alone


def answers(checkout: Path, too: list[dict]) -> tuple[list[dict], int, dict[str, list[str]]]:
    sys.path[:0] = [str(checkout / "server"), str(checkout / "tests")]
    import test_ask
    from kovan_app import ask
    real, seen, left_out = ask.described, [], 0

    def keep(test: str, came: dict, out: dict):
        words = json.dumps(came)
        if not any(json.dumps(one["asked"]) == words for one in seen):
            sign = hashlib.sha256(words.encode()).hexdigest()[:16]
            seen.append({"test": test, "asked": came, "question": {"hash": sign, "since_ms": 1797800989282, **out}})

    def heard(event):
        nonlocal left_out
        came, frame = copy.deepcopy(event), sys._getframe(1)
        out = real(event)
        while not frame.f_code.co_name.startswith("test_"):   # a test can ask through a function of its own
            frame = frame.f_back
        if len(json.dumps(came)) > LONGEST:
            left_out += 1
        else:
            keep(frame.f_code.co_name, came, out)
        return out
    ask.described = heard
    tests = unittest.TestSuite(kind(name) for kind in vars(test_ask).values() if isinstance(kind, type) and issubclass(kind, unittest.TestCase)
                               for name in unittest.TestLoader().getTestCaseNames(kind) if "described(" in inspect.getsource(getattr(kind, name)))
    if not tests.countTestCases() or not unittest.TextTestRunner(sys.stderr, verbosity=0).run(tests).wasSuccessful():
        sys.exit("the host's own tests are not green: nothing was written")
    for one in too:
        keep(one["test"], one["asked"], real(copy.deepcopy(one["asked"])))
    return seen, left_out, {name: getattr(ask, its, "").split() for name, its in LISTS.items()}


def main(words: list[str]) -> int:
    check = "--check" in words
    words = [w for w in words if w != "--check"]
    older = words[1] if words[:1] == ["--older"] and len(words) == 3 else None
    file = FILE.with_name(f"questions-{older}.json") if older else FILE
    checkout = Path(words[2] if older else next(iter(words), HERE)).resolve()
    seen, left_out, lists = answers(checkout, json.loads(FILE.read_text(encoding="utf-8"))["questions"] if older else [])
    page = json.dumps({"about": "Written by android/tools/questions.py, never by hand: what the host's own tests asked, and the question it made of it.",
                       "ask": hashlib.sha256((checkout / "server/kovan_app/ask.py").read_bytes()).hexdigest(), **lists, "questions": seen}, indent=1) + "\n"
    if check:
        same = file.is_file() and file.read_text(encoding="utf-8") == page
        print(f"{len(seen)} questions: " + ("the file is what this host writes" if same else "the file is of another host"))
        return 0 if same else 1
    missing = [LISTS[name] for name, its in lists.items() if not its]
    if missing and not older:
        sys.exit(f"nothing was written: this host is from before {', '.join(missing)} in server/kovan_app/ask.py")
    file.write_text(page, encoding="utf-8")
    print(f"{len(seen)} questions in {file.name}, {left_out} too long for it")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
