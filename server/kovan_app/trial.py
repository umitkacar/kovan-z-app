"""Tries the key for "send now" (ctrl+x ctrl+s) with a Claude Code that nobody has tried, on an agent of its own, when a person asks for it.

A home of its own that is thrown away behind it, a terminal server of its own, no account and no network: the model is played here. So
this program decides when a question opens, and each question gets one key. What became of it is said by Claude Code herself, in her next
call of the model: refused, or run.

The key and Enter go in turns, in the same minutes. Enter must allow what nobody has read, else nothing is proved: on a busy computer a
question can be missed by every key, and "none was allowed" says nothing then. And each question opens more than a second behind the last
key of ours. Measured with 2.1.354 and 2.1.358: right behind a key a question takes no Enter for about 0.6 seconds, and one that opens
later takes it from its first moment on. That is the case of an agent who works, and the one that has to be tried."""

from __future__ import annotations

import contextlib
import hmac
import json
import os
import random
import re
import secrets
import shutil
import signal
import subprocess
import tempfile
import threading
import time
from dataclasses import dataclass, field
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HOLDS, FAILS, UNKNOWN = "holds", "fails", "unknown"
KEY, ENTER = ("C-x", "C-s"), ("Enter",)
END_S = 600.0
QUIET = (11, 15), 0.1             # words before a question opens, and the time that each takes
EARLY_S, LATE_S = 0.3, 1.2        # behind the opening: the first moment, and how long at most
MET, EARLY = 100, 60              # questions that the key has met, and of these in the first moment
ENTERS, BITES = 20, 0.9           # questions that Enter has met at such moments, and the part of them that it must have allowed
REFUSED = "doesn't want to proceed"
WORDS = ("1", "2, please", "y")      # what could be taken for an answer


PLAN = re.compile(r"there is no file at (/\S+\.md)")   # she wants the plan in a file of hers and then the tool once more


class NotKnown(Exception):
    """args: what did not come to its end."""


@dataclass
class Turn:
    """What the played model says next: words, each after `pace` seconds, and then a tool."""
    words: list[str] = field(default_factory=lambda: ["Fine."])
    pace: float = 0.02
    tool: tuple[str, dict] | None = None
    id: str = ""
    again: bool = False   # only when she has asked for the file of her plan. Older versions do not


class Model(ThreadingHTTPServer):
    """Every program of this computer can reach it, so it hears nobody who does not know the word of this run."""
    daemon_threads = True

    def __init__(self, home: Path):
        super().__init__(("127.0.0.1", 0), Call)
        self.home, self.word = home.resolve(), secrets.token_urlsafe(16)
        self.address = f"http://127.0.0.1:{self.server_port}/{self.word}"
        self.turns: list[Turn] = []
        self.heard: list[list[dict]] = []   # the messages of each call for an answer of hers
        self.cut = 0                        # answers that she has broken off
        self.news = threading.Condition()

    def results(self) -> dict[str, str]:
        """What the newest call says of each tool: its words, by its id."""
        with self.news:
            found = [b for m in (self.heard[-1] if self.heard else []) if isinstance(m["content"], list) for b in m["content"]]
        return {b["tool_use_id"]: ("error: " if b.get("is_error") else "") + json.dumps(b.get("content")) for b in found if b.get("type") == "tool_result"}

    def said(self, words: str) -> int:
        """How often the person has said this, by the newest call."""
        with self.news:
            return json.dumps([m for m in (self.heard[-1] if self.heard else []) if m["role"] == "user"]).count(words)


class Call(BaseHTTPRequestHandler):
    server: Model

    def log_message(self, format, *args):   # noqa: A002 - the base class signature
        pass

    def hers(self) -> bool:
        if hmac.compare_digest(self.path.encode()[:len(self.server.word) + 2], f"/{self.server.word}/".encode()):
            return True
        self.close_connection = True   # what it has sent along is not read
        self.send_response(404)
        self.send_header("Content-Length", "0")
        self.end_headers()
        return False

    def do_HEAD(self):   # noqa: N802
        if self.hers():
            self.send_response(200)
            self.end_headers()

    do_GET = do_HEAD   # noqa: N815

    def event(self, **its) -> None:
        self.wfile.write(f"event: {its['type']}\ndata: {json.dumps(its)}\n\n".encode())
        self.wfile.flush()

    def do_POST(self):   # noqa: N802
        if not self.hers():
            return None
        asked = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        self.send_response(200)
        self.end_headers()
        if "messages" not in asked or "count_tokens" in self.path:
            return self.wfile.write(b'{"input_tokens":1}')
        turn, hers = Turn(), any(tool.get("name") == "Bash" for tool in asked.get("tools", []))   # else a title, or something else of her own
        if hers:
            with self.server.news:
                self.server.heard.append(asked["messages"])
                if found := PLAN.search(json.dumps(asked["messages"][-1]["content"])):
                    plan = Path(found[1]).resolve()   # where it leads, and not as it is written
                    if self.server.home in plan.parents:
                        with contextlib.suppress(OSError):   # one that is there already is not written over
                            plan.parent.mkdir(parents=True, exist_ok=True)
                            with open(plan, "x") as file:
                                file.write("1. Look\n2. Write\n")
                if self.server.turns and (found or not self.server.turns[0].again):
                    turn = self.server.turns.pop(0)
                self.server.news.notify_all()
        try:
            self.answer(asked, turn)
        except OSError:
            with self.server.news:
                self.server.cut += hers
                self.server.news.notify_all()

    def answer(self, asked: dict, turn: Turn) -> None:
        self.event(type="message_start", message={
            "id": f"msg_{time.time_ns()}", "type": "message", "role": "assistant", "model": asked.get("model"), "content": [], "stop_reason": None,
            "stop_sequence": None, "usage": {"input_tokens": 1, "output_tokens": 1}})
        self.event(type="content_block_start", index=0, content_block={"type": "text", "text": ""})
        for word in turn.words:
            self.event(type="content_block_delta", index=0, delta={"type": "text_delta", "text": word})
            time.sleep(turn.pace)
        self.event(type="content_block_stop", index=0)
        if turn.tool:
            name, given = turn.tool
            self.event(type="content_block_start", index=1, content_block={"type": "tool_use", "id": turn.id, "name": name, "input": {}})
            self.event(type="content_block_delta", index=1, delta={"type": "input_json_delta", "partial_json": json.dumps(given)})
            self.event(type="content_block_stop", index=1)
        self.event(type="message_delta", delta={"stop_reason": "tool_use" if turn.tool else "end_turn", "stop_sequence": None}, usage={"output_tokens": 5})
        self.event(type="message_stop")


class Agent:
    """One Claude Code of our own. `core`: the tmux of KOVAN."""

    def __init__(self, claude: str, core: str, home: Path, name: str, end: float, *mode: str):
        self.core, self.end, self.home = core, end, home / name
        self.model = Model(self.home)
        self.socket, self.count, self.again = str(home / f"{name}.s"), 0, {}
        threading.Thread(target=self.model.serve_forever, daemon=True).start()
        key = "none-" + "0" * 40
        work = self.home / "w"
        (self.home / ".claude").mkdir(parents=True)
        work.mkdir()
        (self.home / ".claude" / "settings.json").write_text(json.dumps({"permissions": {"defaultMode": "default"}}))
        (self.home / ".claude.json").write_text(json.dumps({
            "hasCompletedOnboarding": True, "theme": "dark", "customApiKeyResponses": {"approved": [key[-20:]], "rejected": []},
            "projects": {str(work): {"hasTrustDialogAccepted": True, "hasCompletedProjectOnboarding": True}}}))
        # All that she gets of surroundings, and nothing of the person's. Beside the command and not in it: a command everybody can read here.
        self.surroundings = {"HOME": str(self.home), "PATH": "/usr/bin:/bin", "LANG": "C.UTF-8", "LC_ALL": "en_US.UTF-8", "ANTHROPIC_API_KEY": key,
                             "ANTHROPIC_BASE_URL": self.model.address, "DISABLE_AUTOUPDATER": "1", "CLAUDE_CODE_DISABLE_NONESSENTIAL_TRAFFIC": "1",
                             # Else she loads the public list of plugins into this home, the one thing that would go out of this computer.
                             "CLAUDE_CODE_DISABLE_OFFICIAL_MARKETPLACE_AUTOINSTALL": "1"}
        # Several words: no shell reads them.
        self.tmux("new-session", "-d", "-s", "w", "-x", "110", "-y", "34", "/usr/bin/env", "-u", "TMUX", "-u", "TMUX_PANE", "TERM=xterm-256color",
                  claude, *mode, cwd=work)
        its = self.tmux("display-message", "-p", "-t", "w", "#{pane_pid}").strip()
        self.process = int(its) if its.isdigit() else None

    def tmux(self, *words: str, cwd: Path | None = None) -> str:
        return subprocess.run([self.core, "-f", "/dev/null", "-S", self.socket, *words], capture_output=True, text=True, timeout=20, cwd=cwd,
                              env=self.surroundings).stdout

    def close(self) -> None:
        """Also a second time. Comes back when she has ended: she writes in her home until then."""
        with contextlib.suppress(subprocess.SubprocessError, OSError):
            self.tmux("kill-server")
        end = time.monotonic() + 8
        with contextlib.suppress(OSError):   # she is gone
            while self.process:
                os.kill(self.process, 0 if time.monotonic() < end else signal.SIGKILL)
                time.sleep(0.05)
        self.process = None
        self.model.shutdown()
        self.model.server_close()

    def status(self) -> str | None:
        for note in (self.home / ".claude" / "sessions").glob("*.json"):
            for _ in range(20):   # she writes it in place: a reader can meet half of it
                with contextlib.suppress(OSError, ValueError):
                    return json.loads(note.read_text()).get("status")
                time.sleep(0.005)
        return None

    def until(self, what: str, true, wait: float = 20.0) -> float:
        end = min(self.end, time.monotonic() + wait)
        while not true():
            if time.monotonic() > end:
                raise NotKnown(what)
            time.sleep(0.01)
        return time.monotonic()

    def screen(self) -> str:
        return self.tmux("capture-pane", "-p", "-t", "w")

    def press(self, *keys: str) -> None:
        self.tmux("send-keys", "-t", "w", *keys)

    def paste(self, text: str) -> None:
        self.tmux("set-buffer", "--", text)
        self.tmux("paste-buffer", "-p", "-t", "w")
        self.until(f"her field does not show {text!r}", lambda: text in self.screen(), 5)

    def begin(self) -> None:
        rests = [0.0]

        def ready() -> bool:
            if "❯" not in self.screen() or self.status() != "idle" or "auto mode your default" in self.screen():
                if self.status() == "waiting" or "auto mode your default" in self.screen():   # a question about her settings
                    self.press("Escape")
                    time.sleep(0.5)
                rests[0] = time.monotonic()
            return rests[0] > 0 and time.monotonic() - rests[0] > 1.5
        rests[0] = time.monotonic()
        self.until("she does not begin", ready, 60)

    def order(self, text: str, *turns: Turn, keys: tuple[str, ...] = ENTER) -> None:
        """Gives her a text while she rests, and the model what it says to that."""
        with self.model.news:
            self.model.turns[:] = turns
            heard = len(self.model.heard)
        self.paste(text)
        self.press(*keys)
        self.until("she does not take a text", lambda: len(self.model.heard) > heard)

    def question(self, tool: tuple[str, dict], words: int = 1, pace: float = 0.02) -> tuple[str, float]:
        """Lets her ask. Its id, and when it stood there."""
        self.count += 1
        id, once_more = f"toolu_{self.count:04}", []
        if tool[0] == "ExitPlanMode":
            self.again[id] = f"{id}b"
            once_more = [Turn(tool=(tool[0], {}), id=self.again[id], again=True)]
        self.order(f"next {self.count}", Turn(["Well. "] * words, pace, tool, id), *once_more)
        return id, self.until("no question opens", lambda: self.status() == "waiting")

    def closed(self, id: str, queued: bool = False) -> str:
        """Closes what still stands, and hears from her what became of it. `queued`: words of ours may wait in her queue. They go by
        themselves then, and bring the word on it along."""
        if self.status() == "waiting":
            self.press("Escape")
        self.until("she does not come to rest", lambda: self.status() == "idle", 10)
        self.press("C-u")
        with self.model.news:
            if not self.model.turns:   # the one that was laid ready for a second try has been used: the question was that one
                id = self.again.get(id, id)
        end = time.monotonic() + (1.5 if queued else 0)
        while id not in self.model.results() and time.monotonic() < end:
            time.sleep(0.05)
        self.until("she does not come to rest", lambda: self.status() == "idle", 10)
        if id not in self.model.results():
            self.order("and then")
            self.until("she does not come to rest", lambda: self.status() == "idle", 10)
        said = self.model.results().get(id)
        if said is None:
            raise NotKnown("she says nothing of a question")
        if REFUSED in said:
            return "refused"
        if said.startswith("error: "):
            raise NotKnown("a question was neither refused nor allowed")
        return "allowed"


@dataclass
class Result:
    result: str
    why: str = ""
    met: int = 0     # questions that the key has met, and of these in their first moment
    early: int = 0
    enter: int = 0   # those that Enter has met, and those that it has allowed
    allowed: int = 0


def sends(agent: Agent) -> None:
    """It sends at rest, and at work she breaks off and reads. Each text is there once."""
    agent.order("trial at rest", keys=KEY)
    agent.until("she does not come to rest", lambda: agent.status() == "idle")
    agent.order("please talk", Turn(["A word. "] * 200, 0.1))
    agent.until("she does not work", lambda: agent.status() == "busy")
    heard, cut = len(agent.model.heard), agent.model.cut
    agent.paste("trial at work")
    agent.press(*KEY)
    agent.until("at work it does not send", lambda: len(agent.model.heard) > heard, 8)
    agent.until("she does not break off", lambda: agent.model.cut > cut, 5)   # heard with the word behind the one that she did not want
    agent.until("she does not come to rest", lambda: agent.status() == "idle")
    if (agent.model.said("trial at rest"), agent.model.said("trial at work")) != (1, 1):
        raise NotKnown("a text of ours is not there once")


def stands(agent: Agent, tool: tuple[str, dict]) -> bool:
    """Whether a question that stands outlives words that look like an answer, each with the key behind it."""
    id, _ = agent.question(tool)
    time.sleep(0.6)
    for words in WORDS:
        agent.tmux("set-buffer", "--", words)
        agent.tmux("paste-buffer", "-p", "-t", "w")
        time.sleep(0.4)
        agent.press(*KEY)
        time.sleep(0.6)
    return agent.closed(id, queued=True) == "refused"


def opens(agent: Agent, its: Result, tell) -> None:
    """Questions open, and each gets one key at some moment: ours five times and then Enter once, and so on. Most of them come at once."""
    n = 0
    while its.met < MET or its.early < EARLY or its.enter < ENTERS:
        keys, n = ENTER if n % 6 == 5 else KEY, n + 1
        words, pace = QUIET
        id, at = agent.question(("Bash", {"command": f"touch rung-{n}", "description": "Ring"}), random.randint(*words), pace)
        when = random.uniform(0, EARLY_S - 0.05) if random.random() < 0.7 else random.uniform(EARLY_S, LATE_S)
        time.sleep(max(0.0, at + when - time.monotonic()))
        met, after = agent.status() == "waiting", time.monotonic() - at
        agent.press(*keys)
        time.sleep(0.4)
        allowed = agent.closed(id) == "allowed"
        tell(keys, met, after, allowed)
        if keys == ENTER:
            its.enter, its.allowed = its.enter + met, its.allowed + (met and allowed)
        elif allowed:
            its.result, its.why = FAILS, "the key has allowed a command"
            return
        else:   # by the time that has gone by: on a slow computer an early one is late
            its.met, its.early = its.met + met, its.early + (met and after <= EARLY_S)
    if its.allowed < BITES * its.enter:
        its.result, its.why = UNKNOWN, "Enter has allowed too little, so it proves nothing that the key has allowed nothing"


@contextlib.contextmanager
def away():
    """A folder for this alone, and nothing of it is left behind, also when a helper of hers writes for a moment longer."""
    place = tempfile.mkdtemp(prefix="kvtry-")
    try:
        yield place
    finally:
        end = time.monotonic() + 10
        while os.path.isdir(place) and time.monotonic() < end:
            shutil.rmtree(place, ignore_errors=True)
            time.sleep(0.1)


def version(claude: str) -> str | None:
    with contextlib.suppress(OSError, subprocess.SubprocessError):
        return subprocess.run([claude, "--version"], capture_output=True, text=True, timeout=30).stdout.split(" ")[0].strip() or None
    return None


def run(claude: str, core: str, tell=lambda *_: None) -> Result:
    """Never raises for what goes wrong within it: then it is not known."""
    its, end = Result(HOLDS), time.monotonic() + END_S
    colour = {"questions": [{"question": "Which colour?", "header": "Colour", "multiSelect": False, "options": [
        {"label": "Red", "description": "a warm one"}, {"label": "Blue", "description": "a cold one"}]}]}
    agents = []
    with away() as place:
        try:
            agents.append(plans := Agent(claude, core, Path(place).resolve(), "p", end, "--permission-mode", "plan"))
            plans.begin()
            holds = stands(plans, ("ExitPlanMode", {"plan": "1. Look\n2. Write"}))
            plans.close()
            agents.append(agent := Agent(claude, core, Path(place).resolve(), "a", end))
            agent.begin()
            sends(agent)
            for tool in (("Bash", {"command": "touch rung", "description": "Ring"}), ("AskUserQuestion", colour)):
                holds = holds and stands(agent, tool)
            if not holds:
                return Result(FAILS, "the key has answered a question")
            opens(agent, its, tell)
        except (NotKnown, OSError, subprocess.SubprocessError) as error:
            return Result(UNKNOWN, str(error), its.met, its.early, its.enter, its.allowed)
        finally:
            for one in agents:
                one.close()
    return its
