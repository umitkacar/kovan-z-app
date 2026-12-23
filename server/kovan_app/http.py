"""HTTPS server for paired phones. Contract 1 is read only: every route maps to one fixed `kovan` read command. Contract 2
is signed by the phone, and it can type: keys in the terminal, and whole messages (docs/contract-v2.md)."""

from __future__ import annotations

import contextlib
import errno
import hashlib
import ipaddress
import json
import re
import socket
import ssl
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from . import ask, files, fit, say, talk, tasks
from .kovan import PIN_RE, PROCESS_RE, Kovan, KovanError, program_of
from .screen import PaneGone
from .signed import Gate, Pace, Refused, point, raw
from .store import Store
from .terminal import Ended, Terminal, accept_key, ending, fits

API = 1
BODY_LIMIT = 4096
SAY_LIMIT = 131_072   # a message of 16 KB, however its signs are written
ID_RE = re.compile(r"[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}")
TERMINALS_MAX = 4   # for one phone
ALLOWED_NETWORKS = [ipaddress.ip_network(n) for n in
                    ("127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10")]


def check_bind_address(host: str) -> str:
    """Only a private IPv4 address: loopback, LAN or Tailscale. Never a public or wildcard address."""
    try:
        address = ipaddress.IPv4Address(host)
    except ValueError:
        raise ValueError(f"{host}: use a private IPv4 address (Tailscale, LAN or loopback)") from None
    if not any(address in network for network in ALLOWED_NETWORKS):
        raise ValueError(f"{host}: only a private IPv4 address (Tailscale, LAN or loopback) is allowed")
    return host


def tailnet_address() -> str | None:
    """This computer's Tailscale address, from the route to Tailscale's resolver (no packet is sent)."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect(("100.100.100.100", 53))
            address = probe.getsockname()[0]
    except OSError:
        return None
    return address if ipaddress.IPv4Address(address) in ALLOWED_NETWORKS[4] else None


def bind_error_means_gone(code: int | None) -> bool:
    """Only EADDRNOTAVAIL proves the address is not on this computer. Any other bind error (EACCES, EADDRINUSE, a
    full file table) says nothing about the address, and serve must not stop on it."""
    return code == errno.EADDRNOTAVAIL


def address_is_here(host: str) -> bool:
    """True while `host` is configured on one of this computer's interfaces. A listening socket stays open after its
    address goes away (DHCP moved the LAN address, Tailscale stopped), so only this check notices. Binding a UDP
    socket sends no packet. Making the socket can fail too (EMFILE): that is caught here as well, or the watcher
    thread would die and serve would stop watching without a word."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.bind((host, 0))
    except OSError as error:
        return not bind_error_means_gone(error.errno)
    return True


def lan_address() -> str | None:
    """This computer's current private LAN address, from the default route (no packet is sent)."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as probe:
            probe.connect(("192.0.2.1", 9))   # TEST-NET-1: never answered, only used to pick the route
            address = ipaddress.IPv4Address(probe.getsockname()[0])
    except (OSError, ValueError):
        return None
    return str(address) if any(address in network for network in ALLOWED_NETWORKS[1:4]) else None


class Handler(BaseHTTPRequestHandler):
    server_version = "kovan-app"
    sys_version = ""
    protocol_version = "HTTP/1.1"

    # Set by make_server on the class it creates.
    store: Store
    kovan: Kovan
    server_name: str
    gate: Gate
    terminals: dict[str, int]
    terminals_lock: threading.Lock
    reading: set[str]
    lines: dict[tuple[str, str], list[Terminal]]
    said: say.Said
    turns: say.Turns
    pace: Pace
    desk: ask.Desk
    answered: say.Said
    stopped: say.Said
    tasks: tasks.Tasks
    files: files.Files

    @staticmethod
    def addresses() -> list[dict]:
        """The addresses on which this computer answers now; Doors sets it."""
        return []

    def log_message(self, format, *args):   # noqa: A002 - the base class signature
        pass   # no request log: paths are harmless but a log is one more place a secret could leak later

    def _send(self, status: int, body: dict) -> None:
        raw = json.dumps(body, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(raw)

    def _data(self, version: int, data) -> None:
        body = {"version": version, "captured_ms": int(time.time() * 1000), "data": data}
        if addresses := self.addresses():   # so that a phone finds this computer at home and outside
            body["addresses"] = addresses
        self._send(200, body)

    def _error(self, status: int, code: str, detail: str = "") -> None:
        body = {"version": API, "error": code}
        if detail:
            body["detail"] = detail
        self._send(status, body)

    # Contract 2

    def _error2(self, status: int, code: str, **more) -> None:
        self._send(status, {"version": 2, "error": code, **more})

    def _signed(self, body: bytes, key: bytes | None = None, digest: str | None = None) -> tuple[dict | None, int] | None:
        """The phone and the time that it gave, or None when it was refused (the answer has gone out)."""
        phone = None
        if key is None:
            phone = self.store.phone(self.headers.get("Kovan-Device"))
            key = raw(phone["key"]) if phone else None
        try:
            at = self.gate.check(phone["id"] if phone else None, key, self.headers, self.command, self.path,
                                 digest or hashlib.sha256(body).hexdigest())
        except Refused as refused:
            more = {"now_ms": self.gate.clock()} if refused.word == "clock" else {}
            self._error2(401, refused.word, **more)
            return None
        self.late = phone is not None and self.pace.late(phone["id"], self.gate.clock() - at)
        return phone, at

    def _pair2(self, data: bytes, body: dict) -> None:
        key = None
        if body.get("claim") is None:
            if point(body.get("key")) is None:
                return self._error2(400, "bad_request")
            key = body["key"]
            if self._signed(data, raw(key)) is None:
                return None
        step = self.store.redeem(body.get("code"), body.get("device_name"), body.get("claim"), key, version=2)
        if step is None:
            time.sleep(0.5)
            return self._error2(403, "pairing_refused")
        if step["status"] == "waiting":
            extra = {k: step[k] for k in ("claim", "confirm_code") if k in step}
            return self._send(202, {"version": 2, "status": "waiting", **extra})
        return self._send(200, {"version": 2, "device_id": step["device_id"], "server_name": self.server_name})

    def _get2(self) -> None:
        self.close_connection = True
        found = self._signed(b"")
        if found is None:
            return None
        phone, at = found
        self.store.touch(phone["id"])
        url = urlsplit(self.path)
        if url.path == "/v2/agents":
            try:
                data = self.kovan.agents()
                for session in data["sessions"]:
                    for pane in session["panes"]:
                        if "reach" in pane:
                            pane["reach"]["question"] = self.desk.of(pane["reach"]["process"])
            except KovanError as error:
                print(f"kovan-app: {url.path}: {error}", file=sys.stderr, flush=True)
                return self._error2(502, "kovan_failed")
            return self._data(2, data)
        query = {k: v[0] for k, v in parse_qs(url.query, keep_blank_values=True).items()}
        if url.path == "/v2/file":
            return self._send(200, {"version": 2, "limits": {k: files.TEXT_MAX if k == "text" else files.SIZE_MAX for k in files.ENDING},
                                    "with_words": files.WITH_WORDS})
        if url.path == "/v2/lines":
            return self._lines(phone["id"], query.get("pin", ""), query.get("process", ""))
        if url.path in ("/v2/projects", "/v2/tasks"):
            try:
                data = {"projects": self.tasks.projects()} if url.path == "/v2/projects" else \
                    {"tasks": self.tasks.listed(query.get("project"))}
            except (KovanError, PaneGone, OSError) as error:
                print(f"kovan-app: {url.path}: {error}", file=sys.stderr, flush=True)
                return self._error2(502, "kovan_failed")
            return self._send(200, {"version": 2, "captured_ms": int(time.time() * 1000), "data": data})
        if url.path not in ("/v2/terminal", "/v2/talk"):
            return self._error2(404, "not_found")
        pin, process = query.get("pin", ""), query.get("process", "")
        if url.path == "/v2/talk":
            return self._talk(pin, process, query.get("after"), query.get("before"))
        accept = accept_key(self.headers.get("Sec-WebSocket-Key", ""))
        try:
            size = (int(query["columns"]), int(query["rows"])) if "columns" in query or "rows" in query else None
        except (KeyError, ValueError):
            return self._error2(400, "bad_request")
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or (size and not fits(*size)) or accept is None \
                or query.get("shell", "1") != "1" \
                or self.headers.get("Upgrade", "").lower() != "websocket" or self.headers.get("Sec-WebSocket-Version") != "13":
            return self._error2(400, "bad_request")
        self.send_response(101)
        for name, value in (("Upgrade", "websocket"), ("Connection", "Upgrade"), ("Sec-WebSocket-Accept", accept)):
            self.send_header(name, value)
        self.end_headers()
        self.wfile.flush()
        self._terminal(phone["id"], pin, process, size, self.gate.clock() - at, "shell" in query)
        return None

    def _say(self, data: bytes, body: dict) -> None:
        def wanted() -> tuple[str, object]:
            text, ids = say.checked(body.get("text")), body.get("files") or []
            if not ids:
                return text, lambda speaker, begin: speaker.say(text, begin)
            if not isinstance(ids, list) or len(ids) > files.WITH_WORDS or not all(isinstance(i, str) and ID_RE.fullmatch(i) for i in ids):
                raise ValueError
            ids, phone = [i.upper() for i in ids], self.headers.get("Kovan-Device")   # the signature has been checked
            if len(set(ids)) != len(ids):
                raise ValueError
            whole = say.checked(self.files.line(phone, ids) + "\n" + text)

            def act(speaker, begin):
                with self.files.held_for(phone, ids):
                    return speaker.say(whole, begin)
            return whole, act
        return self._typed(data, body, self.said, "sent", wanted)

    def handle_expect_100(self) -> bool:
        """A phone that asks first whether it may send a file hears it after its signature was checked, see _file."""
        return True if self.path.startswith("/v2/file?") else super().handle_expect_100()

    def _file(self) -> None:
        """The signature comes before the body: whoever is not on the list makes this computer read nothing."""
        self.close_connection = True
        digest, length = self.headers.get("Kovan-Body", ""), self.headers.get("Content-Length", "")
        if not re.fullmatch(r"[0-9a-f]{64}", digest):
            return self._error2(400, "bad_request")
        signed = self._signed(b"", digest=digest)
        if signed is None:
            return None
        phone, query = signed[0]["id"], {k: v[0] for k, v in parse_qs(urlsplit(self.path).query, keep_blank_values=True).items()}
        id, asks = query.get("id", "").upper(), self.headers.get("Expect", "").lower() == "100-continue"
        if not ID_RE.fullmatch(id) or not re.fullmatch(r"[1-9][0-9]{0,15}", length) or self.headers.get("Transfer-Encoding"):
            return self._error2(400, "bad_request")
        size, left = int(length), [int(length)]
        if size > files.SIZE_MAX:
            return self._error2(413, "too_long")

        def read(most: int) -> bytes:
            if asks and left[0] == size:
                self.send_response_only(100)
                self.end_headers()
            piece = self.rfile.read1(min(most, left[0]))
            left[0] -= len(piece)
            return piece

        def answer(status: int, body: dict) -> None:
            """A phone that sends without asking hears nothing before its whole body is taken from the line."""
            end = time.monotonic() + files.BODY_S
            with contextlib.suppress(OSError):
                while not asks and left[0] and time.monotonic() < end and read(65_536):
                    pass
            self._send(status, {"version": 2, **body})
        try:
            one = self.files.known(phone, id, digest) or self.files.take(
                phone, id, query.get("name", ""), digest, size, read, lambda: self.store.phone(phone) is not None)
        except files.Other:
            return answer(400, {"error": "bad_request"})
        except files.TooLong:
            return answer(413, {"error": "too_long"})
        except files.BadFile as bad:
            return answer(400, {"error": "bad_file", "why": str(bad)})
        except files.NoFile:   # the phone was taken off the list meanwhile
            return answer(401, {"error": "unauthorized"})
        except files.Busy:
            return answer(503, {"error": "busy"})
        except files.NoRoom:
            return answer(507, {"error": "no_room"})
        except OSError as error:
            print(f"kovan-app: /v2/file: {error}", file=sys.stderr, flush=True)
            if error.errno in (errno.ENOSPC, errno.EDQUOT):
                return answer(507, {"error": "no_room"})
            return answer(400, {"error": "bad_file", "why": "broken"})
        return answer(200, {"file": one})

    def _forget_file(self, data: bytes, body: dict) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        id = str(body.get("id", "")).upper()
        if not ID_RE.fullmatch(id):
            return self._error2(400, "bad_request")
        try:
            self.files.forget(signed[0]["id"], id)
        except files.Busy:
            return self._error2(503, "busy")
        return self._send(200, {"version": 2, "result": "forgotten"})

    def _stop(self, data: bytes, body: dict) -> None:
        def wanted() -> tuple[str, object]:
            turn = body.get("turn")
            if not isinstance(turn, str) or not re.fullmatch(r"[0-9]{1,20}", turn):
                raise ValueError
            late = self.late

            def act(speaker, begin):
                if late:   # what the person saw is more than two seconds old
                    raise say.NotReady("over")
                return speaker.stop(turn, begin)
            return turn, act
        return self._typed(data, body, self.stopped, "stopped", wanted)

    def _typed(self, data: bytes, body: dict, done: say.Said, word: str, wanted) -> None:
        """One thing typed for an agent, once for each id. `word` is the answer when it is certain."""
        signed = self._signed(data)
        if signed is None:
            return None
        phone = signed[0]["id"]
        id, pin, process = (str(body.get(name, "")) for name in ("id", "pin", "process"))
        if not ID_RE.fullmatch(id) or not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process):
            return self._error2(400, "bad_request")
        try:
            what, act = wanted()
        except say.BadText:
            return self._error2(400, "bad_text")
        except ValueError:
            return self._error2(400, "bad_request")
        except files.NoFile:
            return self._error2(409, "no_file")
        begun = []

        def begin():
            if not done.begin(phone, id, what, process):
                raise say.Busy
            begun.append(True)
        try:
            with self.turns.of(pin, (phone, id)):
                known = done.known(phone, id)
                if known:
                    if known["mark"] != say.mark(what):
                        return self._error2(400, "bad_request")
                    return self._send(200, {"version": 2, "result": word if known["result"] == "sent" else known["result"]})
                if act(self.kovan.speaker(pin, process), begin):
                    done.sent(phone, id)
                    return self._send(200, {"version": 2, "result": word})
        except say.Busy:
            return self._error2(503, "busy")
        except files.NoFile:
            return self._error2(409, "no_file")
        except say.NotReady as not_ready:
            return self._error2(409, "not_ready", why=str(not_ready))
        except (Ended, say.Closed, KovanError, PaneGone, OSError) as error:
            if not begun:
                if isinstance(error, say.Closed):
                    error = Ended(*ending(*error.args))
                if isinstance(error, Ended):
                    if error.why in ("agent_ended", "changed"):
                        return self._error2(409, error.why)
                    if error.why == "refused":
                        return self._error2(409, "refused", refusal=error.refusal)
                    return self._error2(409, "not_ready", why="unknown")
                print(f"kovan-app: {self.path}: {error}", file=sys.stderr, flush=True)
                return self._error2(502, "kovan_failed")
            print(f"kovan-app: {self.path}: {error}", file=sys.stderr, flush=True)
        return self._send(200, {"version": 2, "result": "unknown"})

    def _answer(self, data: bytes, body: dict) -> None:
        """One tap for one question. Whatever is not certain answers nothing."""
        signed = self._signed(data)
        if signed is None:
            return None
        phone, late = signed[0]["id"], self.late
        id, pin, process, hash = (str(body.get(name, "")) for name in ("id", "pin", "process", "hash"))
        n = body.get("n")
        if not ID_RE.fullmatch(id) or not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or type(n) is not int \
                or not re.fullmatch(r"[0-9a-f]{1,64}", hash):
            return self._error2(400, "bad_request")
        chosen, begun = f"{hash} {n}", False
        try:
            with self.turns.of(hash, (phone, id)):
                known = self.answered.known(phone, id)
                if known:
                    if known["mark"] != say.mark(chosen):
                        return self._error2(400, "bad_request")
                    return self._send(200, {"version": 2, "result": known["result"]})
                if late:
                    return self._error2(409, "question_changed")
                self.kovan.reached(pin, process)
                role = self.desk.choice(process, hash, n)
                if not self.answered.begin(phone, id, chosen, process):
                    raise say.Busy
                begun = True
                if self.desk.answer(process, hash, role):
                    self.answered.sent(phone, id)
                    return self._send(200, {"version": 2, "result": "sent"})
                return self._send(200, {"version": 2, "result": "unknown"})
        except (say.Busy, say.NotReady):
            return self._error2(503, "busy")
        except ask.Gone as gone:
            if begun:
                self.answered.undo(phone, id)
            by = gone.args[0] if gone.args else None
            return self._error2(409, "question_changed", **({"by": by} if by else {}))
        except ValueError:
            return self._error2(400, "bad_request")
        except Ended as end:
            return self._error2(409, end.why if end.why in ("agent_ended", "changed") else "refused")
        except (KovanError, OSError) as error:
            print(f"kovan-app: /v2/answer: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed") if not begun else self._send(200, {"version": 2, "result": "unknown"})

    def _new_task(self, data: bytes, body: dict) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        id, project, agent = str(body.get("id", "")), str(body.get("project", "")), body.get("agent")
        if not ID_RE.fullmatch(id) or not re.fullmatch(r"[0-9a-f]{16}", project) or not (agent is None or isinstance(agent, dict)):
            return self._error2(400, "bad_request")
        try:
            text = say.checked(body.get("text"))
            if agent is not None:
                pin, process = str(agent.get("pin", "")), str(agent.get("process", ""))
                if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process):
                    return self._error2(400, "bad_request")
                row = next((row for row in self.kovan.panes() if (row["pin_text"], row["process_text"]) == (pin, process)), None)
                if row is None:
                    return self._error2(409, "agent_ended")
                agent = {"pin": pin, "process": process, "name": str(row.get("session", ""))}
            return self._send(200, {"version": 2, "task": self.tasks.add(signed[0]["id"], id.upper(), project, text, agent)})
        except say.BadText:
            return self._error2(400, "bad_text")
        except tasks.NoProject:
            return self._error2(409, "no_project")
        except tasks.Full:
            return self._error2(409, "too_many")
        except ValueError:
            return self._error2(400, "bad_request")
        except KovanError as error:
            print(f"kovan-app: /v2/tasks: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed")

    def _end_task(self, data: bytes, body: dict, verb: str) -> None:
        """A task that is not there (any more) is what the person wants, so that is no error."""
        if self._signed(data) is None:
            return None
        id = str(body.get("id", ""))
        if not ID_RE.fullmatch(id):
            return self._error2(400, "bad_request")
        try:
            getattr(self.tasks, verb)(id.upper())
        except tasks.Begun:
            return self._error2(409, "begun" if verb == "drop" else "open")
        return self._send(200, {"version": 2, "result": {"drop": "dropped", "forget": "forgotten"}[verb]})

    def _lines(self, phone: str, pin: str, process: str) -> None:
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process):
            return self._error2(400, "bad_request")
        with self.terminals_lock:
            if phone in self.reading:
                return self._error2(503, "busy")
            self.reading.add(phone)
        try:
            lines, more, alternate = self.kovan.lines(pin, process)
        except Ended as end:
            if end.why in ("agent_ended", "changed"):
                return self._error2(409, end.why)
            return self._error2(409, "refused", refusal=end.refusal)
        except KovanError as error:
            print(f"kovan-app: /v2/lines: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed")
        finally:
            with self.terminals_lock:
                self.reading.discard(phone)
        return self._data(2, {"lines": lines, "more": more, "alternate": alternate})

    def _talk(self, pin: str, process: str, after: str | None, before: str | None) -> None:
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or (after is not None and before is not None):
            return self._error2(400, "bad_request")
        try:
            data = self.kovan.talk(pin, process, after, before)
            say.named(data["items"], self.said.of(process))
            self.files.shown(data["items"])   # after the names: a message is known by all that was typed
            data["question"] = self.desk.of(process)
        except Ended as end:
            return self._error2(409, end.why if end.why in ("agent_ended", "changed") else "no_talk")
        except talk.Changed:
            return self._error2(409, "changed")
        except (talk.NoTalk, FileNotFoundError):
            return self._error2(409, "no_talk")
        except (KovanError, OSError) as error:
            print(f"kovan-app: /v2/talk: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed")
        return self._data(2, data)

    def _terminal(self, phone: str, pin: str, process: str, size, skew: int, again: bool) -> None:
        kovan, mine, shell = self.kovan, [], []

        def open_view():
            with self.terminals_lock:
                if self.terminals.get(phone, 0) >= TERMINALS_MAX:
                    raise Ended("refused", "too_many")
                self.terminals[phone] = self.terminals.get(phone, 0) + 1
                mine.append(1)
            shell[:] = filter(None, [reads(lambda: kovan.shell(pin, process, again))])
            return reads(lambda: kovan.view(pin, process, stays=bool(shell)))

        def same():
            """A view of a shell stays with the pane, so another program in front is no reason to end it."""
            if not shell:
                reads(lambda: kovan.still(pin, process))

        def holds() -> bool:
            return not shell or program_of(int(process.split(".")[0])) == shell[0]

        def reads(look):
            try:
                return look()
            except KovanError as error:
                print(f"kovan-app: /v2/terminal: {error}", file=sys.stderr, flush=True)
                raise Ended("other") from None

        def lives() -> bool:
            """The process is asked first: with its last window the whole terminal server goes, and KOVAN cannot tell any more."""
            if shell or program_of(int(process.split(".")[0])) is None:
                return bool(shell) and holds()
            try:
                kovan.still(pin, process)
            except Ended:
                return False
            except KovanError:   # nobody can tell
                pass
            return True

        def older():
            """A line that broke is noticed after 15 seconds, and the phone may be back after one: its own old terminal
            would refuse it the size."""
            with self.terminals_lock:
                same = [t for t in self.lines.get((phone, pin), ()) if t is not terminal and t.fit.on]
            for line in same:
                line.cut()

        terminal = Terminal(self.connection, skew, size, open_view, same,
                            lambda: kovan.pane_size(pin), lambda: self.store.phone(phone) is not None, self.gate.clock,
                            kovan.fit(pin, self.store.dir), older, holds, lambda: bool(shell), lives)
        with self.terminals_lock:
            self.lines.setdefault((phone, pin), []).append(terminal)
        try:
            terminal.run()
        finally:
            with self.terminals_lock:
                self.lines[phone, pin].remove(terminal)
                if not self.lines[phone, pin]:
                    del self.lines[phone, pin]
                if mine:
                    self.terminals[phone] -= 1

    def _device(self):
        header = self.headers.get("Authorization", "")
        token = header[7:] if header.startswith("Bearer ") else None
        return self.store.authenticate(token)

    def do_POST(self):  # noqa: N802 - http.server naming
        path = urlsplit(self.path).path
        if path == "/v2/file":
            return self._file()
        if path not in ("/v1/pair", "/v2/pair", "/v2/say", "/v2/answer", "/v2/stop", "/v2/file/forget",
                        "/v2/tasks", "/v2/tasks/drop", "/v2/tasks/forget"):
            return self._error(404, "not_found")
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = -1
        if not 0 < length <= (SAY_LIMIT if path in ("/v2/say", "/v2/tasks") else BODY_LIMIT):
            return self._error(400, "bad_request", "body size")
        try:
            data = self.rfile.read(length)
            body = json.loads(data)
        except ValueError:
            return self._error(400, "bad_request", "body is not JSON")
        if not isinstance(body, dict):
            return self._error(400, "bad_request", "body is not an object")
        if path == "/v2/pair":
            return self._pair2(data, body)
        if path == "/v2/say":
            return self._say(data, body)
        if path == "/v2/tasks":
            return self._new_task(data, body)
        if path in ("/v2/tasks/drop", "/v2/tasks/forget"):
            return self._end_task(data, body, path.rpartition("/")[2])
        if path == "/v2/file/forget":
            return self._forget_file(data, body)
        if path == "/v2/stop":
            return self._stop(data, body)
        if path == "/v2/answer":
            return self._answer(data, body)
        step = self.store.redeem(body.get("code"), body.get("device_name"), body.get("claim"))
        if step is None:
            time.sleep(0.5)   # slows guessing; MAX_BAD_CODES cancels pending codes anyway
            return self._error(403, "pairing_refused")
        if step["status"] == "waiting":   # the person at the computer has not answered yet
            extra = {k: step[k] for k in ("claim", "confirm_code") if k in step}   # first claim only
            return self._send(202, {"version": API, "status": "waiting", **extra})
        self._send(200, {"version": API, "device_id": step["device_id"], "token": step["token"],
                         "server_name": self.server_name})

    def do_GET(self):  # noqa: N802
        if self.path.startswith("/v2/"):
            return self._get2()
        device = self._device()
        if device is None:
            return self._error(401, "unauthorized")
        self.store.touch(device["id"])
        url = urlsplit(self.path)
        query = parse_qs(url.query, keep_blank_values=True)

        def one(name, default=None):
            values = query.get(name)
            return values[0] if values else default

        try:
            if url.path == "/v1/health":
                data = {"server_name": self.server_name, "kovan_version": self.kovan.version(), "api": API}
            elif url.path == "/v1/sessions":
                data = self.kovan.sessions()
            elif url.path == "/v1/inbox":
                data = self.kovan.inbox()
            elif url.path == "/v1/preview":
                try:
                    lines = int(one("lines", "40"))
                except ValueError:
                    raise ValueError("lines must be a number") from None
                data = self.kovan.preview(one("session", ""), one("pane", ""), lines)
            elif url.path == "/v1/screen":
                try:
                    wait, seen = int(one("wait", "0")), one("history")
                    history = None if seen is None else int(seen)
                except ValueError:
                    raise ValueError("wait and history must be numbers") from None
                data = self.kovan.screen(one("session", ""), one("pane", ""), one("since", ""), history, wait)
            elif url.path == "/v1/projects":
                data = self.kovan.projects()
            elif url.path == "/v1/flow":
                data = self.kovan.flow(one("project", ""))
            else:
                return self._error(404, "not_found")
        except ValueError as error:
            return self._error(400, "bad_request", str(error))
        except PaneGone:
            return self._error(410, "pane_gone")
        except KovanError as error:
            # KOVAN's own message can name paths or sockets: it stays on this computer's terminal.
            print(f"kovan-app: {url.path}: {error}", file=sys.stderr, flush=True)
            return self._error(502, "kovan_failed", "KOVAN is not available")
        self._data(API, data)


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, handler, context: ssl.SSLContext):
        self.context = context
        super().__init__(address, handler)

    desk: ask.Desk | None = None
    tasks: tasks.Tasks | None = None

    def server_close(self) -> None:
        super().server_close()
        if self.tasks:
            self.tasks.close()
        if self.desk:
            self.desk.close()

    def service_actions(self) -> None:
        """serve_forever calls this twice a second; old files are looked for every ten minutes."""
        with contextlib.suppress(OSError, ValueError):
            self.RequestHandlerClass.files.sweep()

    def get_request(self):
        sock, address = super().get_request()
        sock.settimeout(30)
        # The handshake runs in the request's own thread (finish_request), so a slow client cannot hold accept().
        return self.context.wrap_socket(sock, server_side=True, do_handshake_on_connect=False), address

    def finish_request(self, request, client_address):
        try:
            request.do_handshake()
        except (OSError, ssl.SSLError):
            return   # a client that does not speak TLS, or rejects our certificate, ends here
        super().finish_request(request, client_address)

    def handle_error(self, request, client_address):
        pass   # a dropped connection is not worth a traceback on the terminal


def make_handler(store: Store, kovan: Kovan, server_name: str, fingerprint: str = "") -> type[Handler]:
    """One handler for all addresses of this computer. Its memory (signatures seen, messages typed, questions answered,
    terminals open) must be one, or a repeat through the other address would count again."""
    handler = type("BoundHandler", (Handler,), {"store": store, "kovan": kovan, "server_name": server_name,
                                             "gate": Gate(fingerprint), "terminals": {}, "lines": {}, "reading": set(), "terminals_lock": threading.Lock(),
                                             "said": say.Said(store.dir, store.clock), "turns": say.Turns(), "pace": Pace(),
                                             "desk": ask.Desk(store.dir, store.clock),
                                             "answered": say.Said(store.dir, store.clock, "answered"),
        "stopped": say.Said(store.dir, store.clock, "stopped")})
    handler.files = files.Files(store.dir, store.clock)
    handler.tasks = tasks.Tasks(store.dir, store.clock, kovan, store, handler.turns)
    return handler


def open_desk(handler: type[Handler]) -> None:
    """The place where the hooks of the agents bring their questions. It is one for all addresses."""
    fit.put_back(handler.store.dir)   # windows whose host and keeper were both killed
    handler.tasks.start()
    try:
        handler.desk.open()
    except OSError as error:   # the rest works without questions
        print(f"kovan-app: no questions of agents: {error}", file=sys.stderr, flush=True)


def make_server(host: str, port: int, store: Store, kovan: Kovan, context: ssl.SSLContext,
                server_name: str, fingerprint: str = "") -> Server:
    check_bind_address(host)
    handler = make_handler(store, kovan, server_name, fingerprint)
    server = Server((host, port), handler, context)
    open_desk(handler)
    server.tasks = handler.tasks
    server.desk = handler.desk   # the only address of this one: the desk goes with it
    return server


def serve_in_thread(server: Server) -> threading.Thread:
    thread = threading.Thread(target=server.serve_forever, name="kovan-app-https", daemon=True)
    thread.start()
    return thread
