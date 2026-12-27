"""A computer of its own for the Android tests: the real kovan-app of this checkout, with a KOVAN session made for the test.

    python3 host.py KOVAN        serves on 127.0.0.1, prints one JSON line for each thing that happens
    in: pair | introduced | ask | y | n | devices | revoke | unlisten | odd WHAT | now | heard | agent | busy | ends WORDS | wait N | asks N | fails N | tells WORDS | works ADDRESS | knows | folder | passes | stop

`pair` prints the link that the QR code would hold; `y` and `n` are the answer of the person at the computer. `odd` opens
a second door with the same certificate that behaves badly: `moved` sends the phone elsewhere, `older` knows no contract 2,
`gone` hangs up after it has read the call, `nap` is away for a second after it has taken the claim, `stranger`
comes back from that with another certificate, `says-xwyn` takes the claim and answers one question after the other:
x hangs up, w "wait", y yes, n no, l the yes, but only after the word `now`; the last one stays,
`repeated` has heard every random word before, and `repeated-gone` hangs up for good after it, `clock` calls every time a wrong one, `408` and `503` say "come again in 0 seconds", `mute` never answers.
`hears-01cuox` has one sign for each call that listens: a state in which nobody (0) or somebody (1) waits, a wrong clock, off the
list, too often, b busy, x hangs up, q a quiet round: held for longer than a phone waits before it doubts a way, and then the same state again; after the last one it is silent. `unlisten` takes the listening alone from every phone. `heard` says how many calls came to it.

`states-aasnz4u` has one sign for each call for the agents: a or b, the whole list with this word, and b has another session; s "nothing is new"
to the word that was sent; n the whole list of a computer without words; z "nothing is new" to a word that nobody has sent, 4 a word that it
does not take, u off the list, e "nothing is new" from a clock that was set back; the last one stays. By its clock three seconds pass from one call to
the next. Somebody has handed something on five minutes before each list.

`agent` lets a program with the name of Claude Code run in the session, which only sleeps, with the note that she would write
about herself; `busy` begins a turn of hers, which no stop ends, for nobody is there who could; `ends` lets her finish with these words, once, and nobody has looked; `tells` adds words of hers to the record of her talk; `works` lets her work in a project with this remote, on the
branch `main`, with a change that is not committed; after that `knows` writes one command of the owner and one of this project.
`folder` lets her work in a real folder outside of /tmp: the computer offers nobody a temporary one, and all others of this test are. `passes`: each phone on the list has let this
computer bring it the alerts of another one, `garden-pc`, which only an app with an address of Apple can do by itself.
`wait` lets so many agents ask, each in a session of its own, and `fails` lets the last turn of so many end in an error; each takes away whoever stood there before.
`asks` is `wait` with the hook behind each question, so a phone can answer it. Then the question goes from her screen."""
import json, os, secrets, shlex, shutil, ssl, subprocess, sys, tempfile, threading, time, uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[4]
sys.path[:0] = [str(ROOT / "server")]
from kovan_app import cli, tls  # noqa: E402
from kovan_app.alerts import opened  # noqa: E402
from kovan_app.screen import core_path  # noqa: E402
from kovan_app.store import Store  # noqa: E402


def say(**what):
    print("@" + json.dumps(what), flush=True)


late = threading.Event()


def odd(state, what, heard):
    class Door(BaseHTTPRequestHandler):
        def answer(self):
            asked = self.rfile.read(int(self.headers.get("Content-Length") or 0))
            heard.append(self.path if what != "repeated" else self.headers["Kovan-Nonce"])
            if what == "repeated":
                return self.reply(401, {"version": 2, "error": "repeated"})
            if what == "clock":
                return self.reply(401, {"version": 2, "error": "clock", "now_ms": 1797800000000})
            if what == "repeated-gone":   # and then nobody is there any more
                doors[-1].socket.close()
                return self.reply(401, {"version": 2, "error": "repeated"})
            if what in ("nap", "stranger") and b'"claim"' in asked:
                return self.reply(200, {"version": 2, "device_id": "0123456789abcdef", "server_name": "n" * 70})
            if what in ("nap", "stranger"):   # nobody comes in from here on, and only then the phone hears "waiting"
                doors[-1].socket.close()
                threading.Thread(target=nap, daemon=True).start()
            waiting = 202, {"version": 2, "status": "waiting", "claim": "C" * 43, "confirm_code": "482913"}
            if what in ("nap", "stranger"):
                return self.reply(*waiting)
            if what.startswith("hears-"):
                now = says.pop(0) if says else ""
                if now == "":
                    return time.sleep(30)
                if now == "x":
                    return self.connection.close()
                if now == "q":
                    time.sleep(1.6)
                    return self.reply(200, {"turn": self.path.partition("turn=")[2], "waits": 0})
                if now in "01":
                    return self.reply(200, {"turn": f"{len(heard):022d}", "waits": int(now)})
                return self.reply(*{"c": (401, {"version": 2, "error": "clock", "now_ms": 1797800000000}), "u": (401, {"version": 2, "error": "unauthorized"}),
                                    "o": (429, {"version": 2, "error": "too_often"}), "b": (503, {"version": 2, "error": "busy"})}[now])
            if what.startswith("states-") and self.path.startswith("/v2/agents"):
                now = says.pop(0) if len(says) > 1 else says[0]
                body = json.loads((ROOT / "tests" / "contract" / "v2" / "agents.json").read_text())["reply"]["body"]
                body["captured_ms"] += 3000 * sum(path.startswith("/v2/agents") for path in heard)
                body.pop("state")
                body["data"]["inbox"]["items"] = [{"id": "h1", "kind": "handoff", "state": "assigned", "session": "demo", "from": "ada", "to": "bora", "age_ms": 300000}]
                if now == "e":
                    now, body["captured_ms"] = "s", 1797000000000
                if now == "b":
                    body["data"]["sessions"][0]["session"] = "other"
                short = {"version": 2, "captured_ms": body["captured_ms"], "same": True}
                return self.reply(*{"n": (200, body), "s": (200, {**short, "state": self.path.partition("state=")[2]}), "z": (200, {**short, "state": "z" * 22}),
                                    "4": (400, {"version": 2, "error": "bad_request"}), "u": (401, {"version": 2, "error": "unauthorized"})}
                                  .get(now, (200, {**body, "state": now * 22})))
            if what.startswith("says-"):
                now = "w" if b'"claim"' not in asked else says.pop(0) if len(says) > 1 else says[0]
                if now == "l":
                    late.wait(30)
                    now = "y"
                if now == "x":
                    return self.connection.close()
                return self.reply(*{"w": waiting, "n": (403, {"version": 2, "error": "pairing_refused"}),
                                    "y": (200, {"version": 2, "device_id": "0123456789abcdef", "server_name": "n"})}[now])
            if what in ("408", "503"):
                return self.reply(int(what), {"version": 2, "error": "busy"}, ("Retry-After", "0"))
            if what == "gone":
                return self.connection.close()
            if what == "mute":
                return time.sleep(30)
            self.reply(302 if what == "moved" else 404, {"version": 1, "error": "not_found"}, ("Location", "/elsewhere"))

        def reply(self, status, body, header=None):
            body = json.dumps(body).encode()
            self.send_response(status)
            if header:
                self.send_header(*header)
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        do_GET = do_POST = answer
        def log_message(self, *_):
            pass
    doors, says = [], list(what.removeprefix("says-").removeprefix("hears-").removeprefix("states-"))

    def open_at(port, folder=state):
        door = ThreadingHTTPServer(("127.0.0.1", port), Door)
        door.daemon_threads = True
        door.handle_error = lambda *_: None
        door.socket = tls.server_context(folder / "cert.pem", folder / "key.pem").wrap_socket(door.socket, server_side=True)
        threading.Thread(target=door.serve_forever, daemon=True).start()
        doors.append(door)
        return door.server_address[1]

    def nap():
        door = doors.pop()
        door.shutdown()
        time.sleep(1)
        folder = state
        if what == "stranger":
            folder = state.parent / "other"
            folder.mkdir(mode=0o700)
            tls.ensure_certificate(folder)
        open_at(door.server_address[1], folder)

    return open_at(0)


class Agent:
    """A stand-in for Claude Code: KOVAN sees her process, and kovan-app reads what she would have written."""

    def __init__(self, home, run):
        (home / "claude").symlink_to(shutil.which("sleep"))
        # Without KOVAN's sidebar: beside it this host does not find her pane.
        for pane in run("list-panes", "-t", "demo", "-F", "#{pane_id} #{@kovan-sidebar}").splitlines():
            if pane.endswith(" 1"):
                run("kill-pane", "-t", pane.split()[0])
        run("respawn-pane", "-k", "-t", "demo", f"exec {home}/claude 600")
        self.pid = int(run("display-message", "-p", "-t", "demo", "#{pane_pid}"))
        stat = Path(f"/proc/{self.pid}")
        end = time.monotonic() + 10
        while (stat / "comm").read_text().strip() != "claude" and time.monotonic() < end:
            time.sleep(0.02)
        session, said, talks = str(uuid.uuid4()), home / ".claude" / "sessions", home / ".claude" / "projects" / "x"
        said.mkdir(parents=True)
        talks.mkdir(parents=True)
        self.home, self.note = home, said / f"{self.pid}.json"
        self.note.write_text(json.dumps(
            {"pid": self.pid, "sessionId": session, "procStart": (stat / "stat").read_text().rpartition(")")[2].split()[19], "status": "idle"}))
        self.record = talks / f"{session}.jsonl"

    def busy(self):
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), "status": "busy", "statusUpdatedAt": time.time_ns() // 1_000_000}))

    def ends(self, run, env, kovan, words):
        """KOVAN believes a report for 30 seconds, so it is said again and again. What calls for the person is the bell, in a window that is not the one in front."""
        self.tells(words)
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), "status": "idle", "statusUpdatedAt": time.time_ns() // 1_000_000}))
        pane, tty, place = run("display-message", "-p", "-t", "demo", "#{pane_id} #{pane_tty} #{socket_path},#{pid},0").split()

        def reports():
            while subprocess.run([kovan, "report", "claude", "done"], env={**env, "TMUX": place, "TMUX_PANE": pane}, capture_output=True, timeout=30).returncode == 0:
                time.sleep(10)
        run("new-window", "-t", "demo", "sleep 600")
        threading.Thread(target=reports, daemon=True).start()
        Path(tty).write_text("\a")

    def tells(self, words):
        now = time.strftime("%Y-%m-%dT%H:%M:%S.000Z", time.gmtime())
        with open(self.record, "a") as record:
            record.write(json.dumps({"type": "assistant", "uuid": str(uuid.uuid4()), "timestamp": now, "cwd": "/", "message": {
                "role": "assistant", "model": "claude", "content": [{"type": "text", "text": words}]}}) + "\n")

    def works(self, address):
        folder, env = self.home / "garden", {"HOME": str(self.home), "PATH": os.environ["PATH"], "GIT_CONFIG_NOSYSTEM": "1"}
        folder.mkdir()
        (folder / "bees").write_text("one\n")
        for words in (["init", "-q"], ["symbolic-ref", "HEAD", "refs/heads/main"], ["remote", "add", "origin", address], ["add", "bees"],
                      ["-c", "user.name=t", "-c", "user.email=t@localhost", "commit", "-q", "-m", "one"]):
            subprocess.run(["git", "-C", str(folder), *words], env=env, check=True, capture_output=True, timeout=30)
        (folder / "bees").write_text("one\ntwo\n")
        self.stands_in(folder)

    def stands_in(self, folder):
        self.note.write_text(json.dumps({**json.loads(self.note.read_text()), "cwd": str(folder)}))

    def knows(self):
        for place, name, head in ((self.home, "review", "description: Reads the changes."), (self.home / "garden", "release", "description: Builds the app.\nargument-hint: \"[version]\"")):
            commands = place / ".claude" / "commands"
            commands.mkdir(parents=True)
            (commands / f"{name}.md").write_text(f"---\n{head}\n---\nWhat it does stays on this computer.\n")


# What Claude Code draws while it asks whether it may run a command.
PROMPT = r" Bash command\n\n   swift test\n   Run the tests\n\n Do you want to proceed?\n \342\235\257 1. Yes\n   2. No\n\n Esc to cancel"
# And what stands there when her turn has ended in an error, with the dim hint in an empty input box.
FAILED = r"\342\210\267 API Error: 500 Temporary failure.\n\n" + r"\342\224\200" * 80 + r"\n\342\235\257 \033[2mSend a message to try again\033[0m\n" + r"\342\224\200" * 80 + r"\n"


def asking(state):
    """Her own hook, as she runs it beside what she draws: what is drawn alone is no question that a phone can answer. For the shell of her pane, which is her process later on."""
    event = json.dumps({"hook_event_name": "PermissionRequest", "tool_name": "Bash", "tool_input": {"command": "swift test", "description": "Run the tests"}})
    hook = shlex.join([sys.executable, str(ROOT / "server" / "kovan-app"), "--state-dir", str(state), "hook", "claude"])
    return f"(printf %s {shlex.quote(event)} | {hook} > /dev/null; printf '\\033[2J\\033[H') & "


def panes(home, run, count, drawn=PROMPT, beside=""):
    """So many stand-ins for Claude Code that wait for the person, each in a session of its own, and one that does not."""
    if not (home / "claude").exists():
        (home / "claude").symlink_to(shutil.which("sleep"))
    for name in run("list-sessions", "-F", "#{session_name}").split():
        if name.startswith("asks"):
            run("kill-session", "-t", name)
    for n in range(count):
        run("new-session", "-d", "-s", f"asks{n + 1}", "-x", "80", "-y", "24", f"printf '{drawn}'; {beside}exec {home}/claude 600")


def main(kovan):
    home = Path(tempfile.mkdtemp(prefix="kz-", dir="/tmp"))
    os.chmod(home, 0o700)
    env = {"HOME": str(home), "PATH": os.environ["PATH"], "TERM": "xterm-256color", "LANG": "C.UTF-8", "SHELL": "/bin/sh"}
    socket, state, server, beside = str(home / "s"), home / "state", None, None
    try:
        subprocess.run([kovan, "-S", socket, "start", "--detach", "demo"], env=env, check=True, capture_output=True, timeout=30)
        server = subprocess.Popen([sys.executable, str(ROOT / "server" / "kovan-app"), "--state-dir", str(state), "serve", "--host", "127.0.0.1",
                                   "--port", "0", "--kovan", kovan, "--name", "test-host", "-S", socket], env=env, stdout=subprocess.PIPE, text=True)
        for line in server.stdout:
            if "run `kovan-app pair`" in line:
                break
        else:
            raise SystemExit("the host did not start")
        store, code, heard = Store(state), None, []

        def run(*words):
            return subprocess.run([str(core_path(Path(kovan))), "-S", socket, *words], env=env, check=True, capture_output=True, text=True, timeout=30).stdout
        endpoint = json.loads((state / "endpoint.json").read_text())
        say(ready=endpoint["port"], fingerprint=endpoint["fingerprint"])
        while word := sys.stdin.readline().strip():
            if word == "pair":
                code, _ = store.new_code(store.make_code())
                say(link=cli.pairing_link(endpoint, code))
            elif word == "introduced":   # as another computer brings it: confirmed from the start, and nobody is asked here
                code, _ = store.new_code(by={"name": "first", "fingerprint": "cd" * 32})
                say(link=cli.pairing_link(endpoint, code))
            elif word == "ask":   # the person looks at the computer: which six digits stand there?
                asked = store.pending(code) or {}
                say(name=asked.get("device_name"), confirm=asked.get("confirm_code"), types=asked.get("types"))
            elif word in ("y", "n"):
                say(answered=store.answer(code, word == "y"))
            elif word == "devices":
                say(devices=store.devices())
            elif word == "revoke":
                say(revoked=[store.revoke(phone["id"]) for phone in store.devices()])
            elif word == "unlisten":
                say(unlisten=[store.listen(phone["id"], None) is not None for phone in store.devices()])
            elif word.startswith("odd "):
                heard.clear()
                late.clear()
                say(odd=odd(state, word[4:], heard))
            elif word == "now":
                late.set()
                say(now=True)
            elif word == "agent":
                agent = Agent(home, run)
                say(agent=agent.pid)
            elif word == "busy":
                agent.busy()
                say(busy=True)
            elif word.startswith("ends "):
                agent.ends(run, env, kovan, word[5:])
                say(ends=True)
            elif word.startswith("wait "):
                panes(home, run, int(word[5:]))
                say(wait=int(word[5:]))
            elif word.startswith("asks "):
                panes(home, run, int(word[5:]), beside=asking(state))
                say(asks=int(word[5:]))
            elif word.startswith("fails "):
                panes(home, run, int(word[6:]), FAILED)
                say(fails=int(word[6:]))
            elif word.startswith("tells "):
                agent.tells(word[6:])
                say(told=True)
            elif word.startswith("works "):
                agent.works(word[6:])
                say(works=True)
            elif word == "folder":
                beside = beside or Path(tempfile.mkdtemp(prefix="kz-", dir=ROOT / "android" / "app" / "build"))
                agent.stands_in(beside)
                say(folder=beside.name)
            elif word == "knows":
                agent.knows()
                say(knows=True)
            elif word == "passes":
                with opened(store.dir / "passes.json", store.dir / "passes.lock") as data:
                    data.update({secrets.token_hex(32): {"phone": one["id"], "for": "b2" * 32, "name": "garden-pc", "address": "0f" * 32,
                                                         "app": "io.github.example.kovan", "since_ms": 1797800000000, "used_ms": None} for one in store.devices()})
                say(passes=True)
            elif word == "heard":
                say(heard=heard)
            elif word == "stop":
                break
    finally:
        if server:
            server.terminate()
            server.wait(20)
        subprocess.run([str(core_path(Path(kovan))), "-S", socket, "kill-server"], env=env, capture_output=True, timeout=30)
        shutil.rmtree(home, ignore_errors=True)
        if beside:
            shutil.rmtree(beside, ignore_errors=True)


main(os.path.realpath(sys.argv[1]))
