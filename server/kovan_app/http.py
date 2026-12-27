"""HTTPS server for paired phones. Contract 1 is read only: every route maps to one fixed `kovan` read command. Contract 2
is signed by the phone, and it can type: keys in the terminal, and whole messages (docs/contract-v2.md)."""

from __future__ import annotations

import base64
import contextlib
import errno
import hashlib
import hmac
import ipaddress
import json
import re
import resource
import secrets
import shutil
import select
import socket
import ssl
import subprocess
import sys
import threading
import time
from functools import partial
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from . import (
    alerts,
    alike_projects,
    ask,
    board,
    changes,
    check,
    files,
    fit,
    given,
    happened,
    keeping,
    keys,
    listening,
    machines,
    passing,
    say,
    talk,
    tasks,
)
from .kovan import (
    PIN_RE,
    PROCESS_RE,
    Kovan,
    KovanError,
    ask_to_end,
    lives,
    moment,
    program_of,
)
from .screen import PaneGone
from .signed import Gate, Pace, Refused, Unsure, point, raw
from .store import Store
from .terminal import Ended, Terminal, accept_key, ending, fits

API = 1
BODY_LIMIT = 4096
SAY_LIMIT = 131_072   # a message of 16 KB, however its signs are written
STATE_RE = re.compile(r"[A-Za-z0-9_-]{22}")
ID_RE = re.compile(r"[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}")
TERMINALS_MAX = 4   # for one phone
PASS_S = 5          # for the body of an alert of another computer
UNWANTED_MAX, UNWANTED_S = 1_048_576, 5   # of a body that nobody wants: so much is taken from the line before the answer
LINES_EACH, LINES_MAX = 32, 256   # open connections from one address, and from all
LINE_S = 30        # so long a line may say nothing in the middle of a call
KEPT_S = 12        # and between two calls of a phone that has just proven itself: the open computer is read every 3 seconds, the others
                   # every 30, and a line that ended at the very moment of a call would cost that call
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


def more_files() -> None:
    """macOS lets a program have 256 files open, and LINES_MAX lines alone are as many. Never above 1,024: terminal.py waits with
    select(), which takes no file number behind 1,023."""
    soft, hard = resource.getrlimit(resource.RLIMIT_NOFILE)
    wanted = 1_024 if hard == resource.RLIM_INFINITY else min(1_024, hard)
    if soft != resource.RLIM_INFINITY and soft < wanted:
        with contextlib.suppress(OSError, ValueError):
            resource.setrlimit(resource.RLIMIT_NOFILE, (wanted, hard))


class Guests:
    """How many connections are open, from each address and from all, over every door of this computer.

    Each holds a thread and a file, also one that never says a word. Without an end to them anybody in the network could use up
    this program's files, and then no paired phone gets in."""

    def __init__(self):
        self.lines: dict[str, int] = {}
        self.guard = threading.Lock()

    def come(self, address: str) -> bool:
        with self.guard:
            mine = self.lines.get(address, 0)
            if mine >= LINES_EACH or sum(self.lines.values()) >= LINES_MAX:
                return False
            self.lines[address] = mine + 1
            return True

    def go(self, address: str) -> None:
        with self.guard:
            self.lines[address] -= 1
            if not self.lines[address]:
                del self.lines[address]


def timeless(inbox: dict) -> dict:
    """The inbox without the time of its reading. What waits there says its age, which grows with every reading: here it is the time at
    which it began, so an older one is the same and a new one is not."""
    at = inbox.get("captured_ms") or 0
    items = [{**one, "age_ms": at - one["age_ms"]} if type(one.get("age_ms")) is int else one for one in inbox.get("items", [])]
    return {**inbox, "captured_ms": None, "items": items}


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
    closed: say.Said
    tasks: tasks.Tasks
    keeping: keeping.Keeping
    happened: happened.Happened
    projects: alike_projects.Projects
    board: board.Board
    files: files.Files
    given: given.Given
    alerts: alerts.Alerts
    listening: listening.Listening
    guests: Guests
    machines: machines.Machines
    passing: passing.Passing
    word_key: bytes

    @staticmethod
    def addresses() -> list[dict]:
        """The addresses on which this computer answers now; Doors sets it."""
        return []

    @staticmethod
    def ways() -> dict[str, str]:
        """The state of each kind of address that the owner serves; Doors sets it."""
        return {}

    says_end = False   # the answer says that the line ends behind it

    def log_message(self, format, *args):   # noqa: A002 - the base class signature
        pass   # no request log: paths are harmless but a log is one more place a secret could leak later

    def _send(self, status: int, body: dict) -> None:
        raw = json.dumps(body, separators=(",", ":")).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        if self.says_end:   # else the phone may put its next call on a line that is ending
            self.send_header("Connection", "close")
        self.end_headers()
        self.wfile.write(raw)

    def _data(self, version: int, data) -> None:
        body = {"version": version, "captured_ms": int(time.time() * 1000), "data": data}
        if addresses := self.addresses():   # so that a phone finds this computer at home and outside
            body["addresses"] = addresses
        self._send(200, body)

    def _agents(self, phone: str, query: str, data: dict) -> None:
        """The list, or one line when it is the one that this phone has seen last. It is read anew each time: out of a memory a KOVAN that
        has died would look alive. The word is made with a secret of this run, so it tells nothing of what stands in the list."""
        asked = parse_qs(query, keep_blank_values=True).get("state")
        if asked and not STATE_RE.fullmatch(asked[0]):
            return self._error2(400, "bad_request")
        now = int(time.time() * 1000)
        body = {"version": 2, "data": data, **({"addresses": addresses} if (addresses := self.addresses()) else {})}
        what = {**body, "phone": phone, "data": {**data, "inbox": timeless(data["inbox"])}}
        state = base64.urlsafe_b64encode(hmac.digest(self.word_key, json.dumps(what, sort_keys=True).encode(), "sha256")[:16]).rstrip(b"=").decode()
        if asked and asked[0] == state:
            return self._send(200, {"version": 2, "captured_ms": now, "state": state, "same": True})
        return self._send(200, {**body, "captured_ms": now, "state": state})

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
        at = self._checked(self.gate, phone["id"] if phone else None, key, digest or hashlib.sha256(body).hexdigest())
        if at is None:
            return None
        self.late = phone is not None and self.pace.late(phone["id"], self.gate.clock() - at)
        if phone:   # an answer from the lock screen is a sign of life as well as a reading
            self.store.touch(phone["id"])
        return phone, at

    def _checked(self, gate: Gate, who: str | None, key: bytes | None, digest: str) -> int | None:
        """The time that the phone gave, or None when it was refused (the answer has gone out)."""
        try:
            return gate.check(who, key, self.headers, self.command, self.path, digest)
        except Refused as refused:
            more = {"now_ms": gate.clock()} if refused.word == "clock" else {}
            self._error2(401, refused.word, **more)
        except Unsure:
            print("kovan-app: a signature could not be checked; the phone tries again", file=sys.stderr, flush=True)
            self._error2(503, "busy")
        return None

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

    def handle_one_request(self) -> None:
        super().handle_one_request()
        if not self.close_connection:
            self.connection.settimeout(KEPT_S)   # behind the answer: a long one may take its time on a slow way

    def parse_request(self) -> bool:
        self.connection.settimeout(LINE_S)   # the next call has begun
        return super().parse_request()

    def _get2(self) -> None:
        self.close_connection = True
        if urlsplit(self.path).path == "/v2/listen":   # the one path of the key that listens, and no path of the one that acts
            return self._listen()
        found = self._signed(b"")
        if found is None:
            return None
        phone, at = found
        url = urlsplit(self.path)
        if url.path not in ("/v2/terminal", "/v2/file", "/v2/given") and not {"content-length", "transfer-encoding"} & {k.lower() for k in self.headers}:
            # The next call of this phone needs no new handshake, which far from home takes longer than the answer. It is signed
            # like every other. Whoever did not prove itself has no line left, and a stranger fills nothing.
            self.close_connection = self.headers.get("Connection", "").lower() == "close"
        if url.path == "/v2/agents":
            try:
                data = self.kovan.agents()
                names = [session["session"] for session in data["sessions"]]
                for session in data["sessions"]:
                    for pane in session["panes"]:
                        if "reach" in pane:
                            pane["reach"]["question"] = ask.beside(names, self.desk.of(pane["reach"]["process"]))
                            pane["reach"]["project"] = self.projects.of(pane["reach"]["process"])
                            pane["reach"]["keeps"] = pane["reach"]["talk"] and pane["reach"]["refusal"] is None
            except KovanError as error:
                print(f"kovan-app: {url.path}: {error}", file=sys.stderr, flush=True)
                return self._error2(502, "kovan_failed")
            return self._agents(phone["id"], url.query, data)
        query = {k: v[0] for k, v in parse_qs(url.query, keep_blank_values=True).items()}
        if url.path == "/v2/machines":
            return self._data(2, {"machines": [{"name": name} for name in self.machines.names()]})
        if url.path == "/v2/alerts":
            return self._send(200, {"version": 2, "alerts": self.alerts.state(phone["id"])})
        if url.path == "/v2/kept":
            return self._send(200, {"version": 2, "kept": self.keeping.listed(phone["id"])})
        if url.path == "/v2/pass":
            return self._send(200, {"version": 2, "passes_for": self.passing.listed(phone["id"])})
        if url.path == "/v2/file":
            return self._send(200, {"version": 2, "limits": {k: files.TEXT_MAX if k == "text" else files.SIZE_MAX for k in files.ENDING},
                                    "with_words": files.WITH_WORDS, "with_tasks": True})
        if url.path == "/v2/check":   # also when KOVAN does not answer: for that it is asked. No address goes along
            data = check.report(self.kovan, self.tasks.claude, self.store.dir, self.desk.door is not None, self.ways())
            return self._send(200, {"version": 2, "captured_ms": int(time.time() * 1000), "data": data})
        if url.path == "/v2/given":
            return self._given(query)
        if url.path == "/v2/lines":
            return self._lines(phone["id"], query.get("pin", ""), query.get("process", ""))
        if url.path in ("/v2/projects", "/v2/tasks"):
            try:
                data = {"projects": self.tasks.projects()} if url.path == "/v2/projects" else \
                    {"tasks": self.tasks.listed(query.get("project"), phone["id"])}
            except (KovanError, PaneGone, OSError) as error:
                print(f"kovan-app: {url.path}: {error}", file=sys.stderr, flush=True)
                return self._error2(502, "kovan_failed")
            return self._send(200, {"version": 2, "captured_ms": int(time.time() * 1000), "data": data})
        if url.path == "/v2/happened":
            after = query.get("after")
            if set(query) - {"after"} or (after is not None and not happened.CURSOR.fullmatch(after)):
                return self._error2(400, "bad_request")
            try:
                data = self.happened.since(after)
            except OSError as error:
                print(f"kovan-app: {url.path}: {error}", file=sys.stderr, flush=True)
                return self._error2(502, "kovan_failed")
            return self._send(200, {"version": 2, "captured_ms": int(time.time() * 1000), "data": data})
        if url.path in ("/v2/board", "/v2/feed"):
            return self._board(phone["id"], url.path, query)
        if url.path not in ("/v2/terminal", "/v2/talk", "/v2/commands", "/v2/changes", "/v2/change"):
            return self._error2(404, "not_found")
        pin, process = query.get("pin", ""), query.get("process", "")
        if url.path == "/v2/talk":
            return self._talk(pin, process, query.get("after"), query.get("before"))
        if url.path == "/v2/commands":
            return self._commands(pin, process)
        if url.path in ("/v2/changes", "/v2/change"):
            return self._changes(phone["id"], pin, process, query.get("id", "") if url.path == "/v2/change" else None)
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

    def _board(self, phone: str, path: str, query: dict) -> None:
        """The lists that the owner names for this phone. Every other one hears what an older host says."""
        try:
            self.board.named(phone)
            if set(query) - ({"after", "before"} if path == "/v2/feed" else set()):
                return self._error2(400, "bad_request")
            data = self.board.tasks(phone) if path == "/v2/board" else self.board.messages(phone, query.get("after"), query.get("before"))
        except board.NotHere:
            return self._error2(404, "not_found")
        except board.NoBoard:   # why, and which file, says `kovan-app board` at the computer
            return self._error2(409, "no_board")
        except board.Busy:
            return self._error2(503, "busy")
        except ValueError:
            return self._error2(400, "bad_request")
        return self._send(200, {"version": 2, "captured_ms": int(time.time() * 1000), "data": data})

    def _say(self, data: bytes, body: dict) -> None:
        def wanted() -> tuple[str, object]:
            text, ids, now = say.checked(body.get("text")), its_files(body), body.get("now", False)
            if type(now) is not bool:
                raise ValueError
            now = now and not self.late   # what the person saw is over: it waits on, as if nobody had tapped
            if now:
                print("kovan-app: /v2/say: a phone writes to an agent that may be at work", file=sys.stderr, flush=True)
            if not ids:
                return text, lambda speaker, begin: speaker.say(text, begin, now)
            phone = self.headers.get("Kovan-Device")   # the signature has been checked
            whole = say.checked(self.files.line(phone, ids) + "\n" + text)

            def act(speaker, begin):
                with self.files.held_for(phone, ids):
                    return speaker.say(whole, begin, now)
            return whole, act
        return self._typed(data, body, self.said, "sent", wanted)

    def _keep(self, data: bytes, body: dict) -> None:
        """A message that may wait here. The phone sends along, in the language of its person, when it was written, and what stood before
        the person's eyes then."""
        signed = self._signed(data)
        if signed is None:
            return None
        phone, late = signed[0]["id"], self.late
        id, pin, process = (str(body.get(name, "")) for name in ("id", "pin", "process"))
        its, now = body.get("keep"), body.get("now", False)
        line, seen, always, source, old = (its.get("line"), its.get("seen_ms"), its.get("always", False), its.get("talk"), its.get("old_ms", 0)) \
            if isinstance(its, dict) else (None, None, None, None, None)
        if not ID_RE.fullmatch(id) or not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or type(now) is not bool or type(always) is not bool \
                or any(type(ms) is not int or not 0 <= ms < 2 ** 53 for ms in (seen, old)) or not isinstance(line, str) or not keeping.WRITTEN.fullmatch(line) \
                or source is not None and not (isinstance(source, str) and keeping.SOURCE.fullmatch(source)):
            return self._error2(400, "bad_request")
        try:
            if say.checked(line) != line:
                raise ValueError
            if now := now and not late:
                print("kovan-app: /v2/say: a phone writes to an agent that may be at work", file=sys.stderr, flush=True)
            return self._send(200, {"version": 2, **self.keeping.put(
                phone, id, pin, process, say.checked(body.get("text")), its_files(body), line, seen, now, always, source, old)})
        except say.BadText:
            return self._error2(400, "bad_text")
        except ValueError:
            return self._error2(400, "bad_request")
        except files.NoFile:
            return self._error2(409, "no_file")
        except tasks.Full:   # not taken: it stays on the phone, as without `keep`
            return self._error2(409, "not_ready", why="working")
        except Ended as end:
            if end.why in ("agent_ended", "changed"):
                return self._error2(409, end.why)
            return self._error2(409, "refused", refusal=end.refusal) if end.why == "refused" else self._error2(409, "not_ready", why="unknown")
        except (KovanError, PaneGone, OSError) as error:   # a hint for the eye: the phone keeps the words, and asks `drop` before it uses them anew
            print(f"kovan-app: {self.path}: {error}", file=sys.stderr, flush=True)
            return self._error2(409, "not_ready", why="unknown")

    def _take_back(self, data: bytes, body: dict) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        id = str(body.get("id", ""))
        if not ID_RE.fullmatch(id):
            return self._error2(400, "bad_request")
        try:
            result = self.keeping.drop(signed[0]["id"], id)
        except tasks.Begun:
            return self._error2(409, "begun")
        except OSError as error:
            print(f"kovan-app: {self.path}: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed")
        return self._send(200, {"version": 2, "result": result})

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

    def _given(self, query: dict) -> None:
        """The copy of a file that an agent has given, as it is."""
        id = query.get("id", "")
        if set(query) != {"id"} or not given.ID.fullmatch(id):
            return self._error2(400, "bad_request")
        try:
            with self.given.read(id) as (kind, size, file):
                self.send_response(200)
                for name, value in (("Content-Type", given.MEDIA[kind]), ("Content-Length", str(size)), ("Cache-Control", "no-store")):
                    self.send_header(name, value)
                self.end_headers()
                shutil.copyfileobj(file, self.wfile)
        except given.Gone:
            return self._error2(404, "no_file")
        except given.Busy:
            return self._error2(503, "busy")

    def _forget_given(self, data: bytes, body: dict) -> None:
        if self._signed(data) is None:
            return None
        id = body.get("id")
        if not isinstance(id, str) or not given.ID.fullmatch(id):
            return self._error2(400, "bad_request")
        self.given.forget(id)
        return self._send(200, {"version": 2, "result": "forgotten"})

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
                if late:   # what the person saw is more than two seconds old. That says nothing about the turn: it may go on.
                    raise say.NotReady("late")
                over = speaker.stop(turn, begin)
                if speaker.goes_on is not None:
                    more["queued"] = speaker.goes_on
                return over
            return turn, act
        more = {}
        return self._typed(data, body, self.stopped, "stopped", wanted, more)

    def _new_agent(self, data: bytes, body: dict) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        id, project = str(body.get("id", "")), body.get("project")
        if not ID_RE.fullmatch(id) or not isinstance(project, str):
            return self._error2(400, "bad_request")
        if self.late:   # nobody waits for her any more
            return self._error2(409, "not_ready", why="late")
        try:
            agent = self.tasks.new_agent(signed[0]["id"], id.upper(), project)
        except tasks.NoProject:
            return self._error2(409, "no_project")
        except tasks.NoClaude:
            return self._error2(409, "no_claude")
        except tasks.Full:
            return self._error2(409, "too_many")
        except ValueError:
            return self._error2(400, "bad_request")
        except (KovanError, PaneGone, OSError, subprocess.TimeoutExpired) as error:
            print(f"kovan-app: {self.path}: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed")
        return self._send(200, {"version": 2, "agent": agent})

    def _close_agent(self, data: bytes, body: dict) -> None:
        def wanted() -> tuple[str, object]:
            seen, process = body.get("moment"), str(body.get("process"))
            if not isinstance(seen, str) or not re.fullmatch(r"[0-9a-f]{16}", seen):
                raise ValueError
            late = self.late

            def act(speaker, begin):
                if late:
                    raise say.NotReady("late")
                if not self.kovan.closes(str(body["pin"]), process):
                    raise Ended("refused", "no_process")
                return speaker.end(seen, lambda: moment(process), begin, lambda: ask_to_end(process), lambda: lives(process))
            return seen, act
        return self._typed(data, body, self.closed, "closed", wanted)

    def _typed(self, data: bytes, body: dict, done: say.Said, word: str, wanted, more: dict | None = None) -> None:
        """One thing typed for an agent, once for each id. `word` is the answer when it is certain, and `more` stands beside it then."""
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
        begun, new = [], False

        def begin():
            if not done.begin(phone, id, what, process):
                raise say.Busy
            begun.append(True)
        try:
            with self.turns.of(pin, (phone, id)):
                if word == "sent":   # also without `keep` an id that waits here, or has waited, is no new one
                    try:
                        if kept := self.keeping.known(phone, id, str(body["text"]), also_said=False):
                            return self._send(200, {"version": 2, **kept})
                    except ValueError:
                        return self._error2(400, "bad_request")
                known = done.known(phone, id)
                if known:
                    if known["mark"] != say.mark(what):
                        return self._error2(400, "bad_request")
                    return self._send(200, {"version": 2, "result": word, **known.get("more", {})} if known["result"] == "sent"
                                      else {"version": 2, "result": known["result"]})
                new = True
                if act(self.kovan.speaker(pin, process), begin):
                    done.sent(phone, id, more)
                    return self._send(200, {"version": 2, "result": word, **(more or {})})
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
                if new and word == "sent":
                    # The book has said that this message is new, and no key has gone out: it was not typed, for certain. Without the word
                    # of the book nobody knows what became of an earlier try, and "not typed" would bring the same words again.
                    return self._error2(409, "not_ready", why="unknown")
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
                if late:   # the question may stand there as it did
                    return self._error2(409, "not_ready", why="late")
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
            text, ids = say.checked(body.get("text")), its_files(body)
            # It can begin a new agent, as in _new_agent. One that has been taken already gets its answer.
            if agent is None and self.late and not self.tasks.has(id.upper()):
                return self._error2(409, "not_ready", why="late")
            if agent is not None:
                pin, process = str(agent.get("pin", "")), str(agent.get("process", ""))
                if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process):
                    return self._error2(400, "bad_request")
                # A removed task stays over even when the named agent has gone.
                if receipt := self.tasks.forgotten(signed[0]["id"], id.upper(), project, text):
                    return self._send(200, {"version": 2, "task": receipt})
                row = next((row for row in self.kovan.panes() if (row["pin_text"], row["process_text"]) == (pin, process)), None)
                if row is None:
                    return self._error2(409, "agent_ended")
                agent = {"pin": pin, "process": process, "name": str(row.get("session", ""))}
            return self._send(200, {"version": 2, "task": self.tasks.add(
                signed[0]["id"], id.upper(), project, text, agent, ids)})
        except say.BadText:
            return self._error2(400, "bad_text")
        except files.NoFile:
            return self._error2(409, "no_file")
        except tasks.NoProject:
            return self._error2(409, "no_project")
        except tasks.NoClaude:
            return self._error2(409, "no_claude")
        except tasks.Full:
            return self._error2(409, "too_many")
        except ValueError:
            return self._error2(400, "bad_request")
        except KovanError as error:
            print(f"kovan-app: /v2/tasks: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed")

    def _introduce(self, data: bytes, body: dict) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        id, name = str(body.get("id", "")), body.get("name")
        if not ID_RE.fullmatch(id) or not isinstance(name, str) or not machines.NAME.fullmatch(name):
            return self._error2(400, "bad_request")
        try:
            its = self.machines.introduce(signed[0]["id"], id.upper(), name)
            if self.store.phone(signed[0]["id"]) is None:   # taken off while the other computer was asked
                return self._error2(401, "unauthorized")
            return self._send(200, {"version": 2, "introduced": its})
        except machines.NotIntroduced as why:
            return self._error2(409, "not_introduced", why=str(why))
        except machines.Busy:
            return self._error2(503, "busy")
        except ValueError:
            return self._error2(400, "bad_request")

    def _listen(self) -> None:
        phone = self.headers.get("Kovan-Device")
        key = self.listening.key(phone)
        if self._checked(self.listening.gate, phone if key else None, raw(key) if key else None, hashlib.sha256(b"").hexdigest()) is None:
            return None
        turn = parse_qs(urlsplit(self.path).query).get("turn", [None])[0]
        self.store.listened(phone)
        try:
            its = self.listening.hear(phone, key, turn, self._hung_up)
        except listening.TooOften:
            return self._error2(429, "too_often")
        except listening.Busy as busy:
            return self._error2(503, "busy", why=str(busy))
        except Refused as refused:
            return self._error2(401, refused.word)
        if its is not None:   # two fields and a digit: the answer is as long in one state as in the other
            self._send(200, its)

    def _hung_up(self) -> bool:
        """A phone that listens says nothing more. Whatever comes from it now is the end of the line."""
        try:
            return bool(select.select([self.connection], [], [], 0)[0])
        except (OSError, ValueError):
            return True

    def _change_listening(self, data: bytes, body: dict, on: bool) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        phone, key = signed[0], body.get("listen_key") if on else None
        # The key that acts signs only on an unlocked phone, and stays so. Compared as keys: one and the same can be spelled in more ways.
        if on and (point(key) is None or point(key) == point(phone["key"])):
            return self._error2(400, "bad_request")
        if self.store.listen(phone["id"], key) is None:   # taken off the list meanwhile
            return self._error2(401, "unauthorized")
        if on and not phone.get("listens"):
            print(f"kovan-app: \"{phone['name']}\" listens from now on, also while it is locked, whether somebody waits. "
                  f"`kovan-app revoke --listening {phone['id']}` ends that alone", flush=True)
        return self._send(200, {"version": 2, "listens": on})

    def _change_alerts(self, data: bytes, body: dict, verb: str) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        phone = signed[0]["id"]
        if verb == "try":
            try:
                return self._send(200, {"version": 2, "result": "sent" if self.alerts.hello(phone) else "unknown"})
            except alerts.NotReady as not_ready:
                return self._error2(503, "busy") if str(not_ready) == "busy" else self._error2(409, "not_ready", why=str(not_ready))
        if verb == "off":
            self.alerts.forget(phone)
            return self._send(200, {"version": 2, "alerts": self.alerts.state(phone)})
        if verb != "alerts":   # a word that nobody has thought of here must not switch anything on
            return self._error2(404, "not_found")
        try:
            its = self.alerts.switch_on(phone, *(body.get(name) for name in ("address", "app", "key", "key_id", "by")))
        except ValueError:
            return self._error2(400, "bad_request")
        if self.store.phone(phone) is None:   # taken off the list meanwhile
            self.alerts.forget(phone)
        return self._send(200, {"version": 2, "alerts": its})

    def _slip(self, data: bytes, body: dict, path: str) -> None:
        """The phone lets another computer wake it by way of this one, or takes that back."""
        signed = self._signed(data)
        if signed is None:
            return None
        phone = signed[0]["id"]
        try:
            if path == "/v2/pass/end":
                self.passing.end(phone, body.get("for"), body.get("id"))
                return self._send(200, {"version": 2, "result": "ended"})
            its = self.passing.give(phone, body)
        except ValueError:
            return self._error2(400, "bad_request")
        if self.store.phone(phone) is None:   # taken off the list meanwhile
            self.passing.drop(lambda _, one: one["phone"] == phone)
        return self._send(200, {"version": 2, "passing": its})

    def _pass(self) -> None:
        """From another computer, and unsigned: its slip is the only right it has. Whoever has none holds nobody up who has one."""
        self.close_connection = True
        try:
            length = int(self.headers.get("Content-Length", "0"))
            if not 0 < length <= BODY_LIMIT or self.headers.get("Transfer-Encoding"):
                return self._unread(self._error2, 400, "bad_request")
            data = self._read_in(length, PASS_S)
            if data is None:
                return None
            body = json.loads(data)
            if not isinstance(body, dict):
                raise ValueError
            if set(body) == {"slip"}:
                more = {"passing": self.passing.ask(body["slip"])}
            else:
                more = {"result": "sent" if self.passing.bring(body) else "unknown"}
        except passing.NoSlip:
            self.passing.strange(self.client_address[0])
            time.sleep(0.5)
            return self._error2(403, "no_slip")
        except passing.NotReady as not_ready:
            return self._error2(409, "not_ready", why=str(not_ready))
        except passing.Busy:
            return self._error2(503, "busy")
        except (ValueError, RecursionError):
            return self._error2(400, "bad_request")
        if addresses := self.addresses():   # so that the other computer finds this one at home and outside
            more["addresses"] = addresses
        return self._send(200, {"version": 2, **more})

    def _read_in(self, length: int, seconds: float) -> bytes | None:
        """All of the body within this time, however it comes. None: too slow, or gone."""
        end, data = time.monotonic() + seconds, b""
        try:
            while len(data) < length:
                left = end - time.monotonic()
                if left <= 0:
                    return None
                self.connection.settimeout(left)
                piece = self.rfile.read1(length - len(data))
                if not piece:
                    return None
                data += piece
        except OSError:
            return None
        finally:
            with contextlib.suppress(OSError):
                self.connection.settimeout(LINE_S)
        return data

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
        try:   # the answer goes out behind the mark: a phone that has it may ask again at once
            lines, more, alternate = self.kovan.lines(pin, process)
            answer = partial(self._data, 2, {"lines": lines, "more": more, "alternate": alternate})
        except Ended as end:
            answer = self._ended(end)
        except KovanError as error:
            print(f"kovan-app: /v2/lines: {error}", file=sys.stderr, flush=True)
            answer = partial(self._error2, 502, "kovan_failed")
        finally:
            with self.terminals_lock:
                self.reading.discard(phone)
        answer()

    def _ended(self, end: Ended) -> partial:
        if end.why in ("agent_ended", "changed"):
            return partial(self._error2, 409, end.why)
        return partial(self._error2, 409, "refused", refusal=end.refusal)

    def _changes(self, phone: str, pin: str, process: str, id: str | None) -> None:
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or (id is not None and not changes.ID.fullmatch(id)):
            return self._error2(400, "bad_request")
        with self.terminals_lock:
            if phone in self.changing or len(self.changing) >= 2:
                return self._error2(503, "busy")
            self.changing.add(phone)
        try:
            answer = partial(self._data, 2, self.kovan.changes(pin, process, id))
        except changes.Unread as why:
            answer = partial(self._error2, 409, str(why))
        except Ended as end:
            answer = self._ended(end)
        except (KovanError, OSError, subprocess.SubprocessError) as error:
            print(f"kovan-app: /v2/changes: {type(error).__name__}", file=sys.stderr, flush=True)   # its words could name a file
            answer = partial(self._error2, 502, "kovan_failed")
        finally:
            with self.terminals_lock:
                self.changing.discard(phone)
        answer()

    def _commands(self, pin: str, process: str) -> None:
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process):
            return self._error2(400, "bad_request")
        try:
            return self._data(2, {"commands": self.kovan.commands(pin, process)})
        except Ended as end:
            return self._error2(409, end.why if end.why in ("agent_ended", "changed") else "refused")
        except (KovanError, OSError) as error:
            print(f"kovan-app: /v2/commands: {error}", file=sys.stderr, flush=True)
            return self._error2(502, "kovan_failed")

    def _talk(self, pin: str, process: str, after: str | None, before: str | None) -> None:
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or (after is not None and before is not None):
            return self._error2(400, "bad_request")
        try:
            data = self.kovan.talk(pin, process, after, before)
            say.named(data["items"], self.said.of(process))
            self.keeping.shown(data["items"])
            self.files.shown(data["items"])   # after the names: a message is known by all that was typed
            data["question"] = self.desk.of(process)
            data["given"] = self.given.of(talk.note(process)["sessionId"])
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

    def _unread(self, answer, *args) -> None:
        """The answer to a call whose body nobody reads. The line ends with it: what is left of the body would be taken for the next
        call. And a line that is closed over unread bytes takes the answer back, so they go first."""
        self.close_connection = self.says_end = True
        end = time.monotonic() + UNWANTED_S
        self.connection.settimeout(UNWANTED_S)   # also for a body that was promised and does not come
        with contextlib.suppress(ValueError, OSError):
            left = min(int(self.headers.get("Content-Length", "0")), UNWANTED_MAX)
            while left > 0 and time.monotonic() < end and (piece := self.rfile.read1(min(left, 65_536))):
                left -= len(piece)
        answer(*args)

    def do_POST(self):  # noqa: N802 - http.server naming
        path = urlsplit(self.path).path
        if path == "/v2/file":
            return self._file()
        if path == "/v2/pass":
            return self._pass()
        if path not in ("/v1/pair", "/v2/pair", "/v2/say", "/v2/answer", "/v2/stop", "/v2/file/forget", "/v2/given/forget",
                        "/v2/agents/new", "/v2/agents/close", "/v2/machines/introduce", "/v2/alerts", "/v2/alerts/off", "/v2/alerts/try", "/v2/listen/on", "/v2/listen/off",
                        "/v2/pass/slip", "/v2/pass/end",
                        "/v2/tasks", "/v2/tasks/drop", "/v2/tasks/forget", "/v2/say/drop"):
            return self._unread(self._error, 404, "not_found")
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = -1
        words = path in ("/v2/say", "/v2/tasks")
        if not 0 < length <= (SAY_LIMIT if words else BODY_LIMIT):
            if words and length > SAY_LIMIT:   # no text that can be typed is so long. "Nobody knows" would be wrong
                return self._unread(self._error2, 400, "bad_text")
            return self._unread(self._error, 400, "bad_request", "body size")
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
            return self._keep(data, body) if "keep" in body else self._say(data, body)
        if path == "/v2/say/drop":
            return self._take_back(data, body)
        if path == "/v2/tasks":
            return self._new_task(data, body)
        if path in ("/v2/tasks/drop", "/v2/tasks/forget"):
            return self._end_task(data, body, path.rpartition("/")[2])
        if path == "/v2/file/forget":
            return self._forget_file(data, body)
        if path == "/v2/given/forget":
            return self._forget_given(data, body)
        if path == "/v2/agents/new":
            return self._new_agent(data, body)
        if path == "/v2/machines/introduce":
            return self._introduce(data, body)
        if path in ("/v2/pass/slip", "/v2/pass/end"):
            return self._slip(data, body, path)
        if path.startswith("/v2/listen/"):
            return self._change_listening(data, body, path == "/v2/listen/on")
        if path.startswith("/v2/alerts"):
            return self._change_alerts(data, body, path.rpartition("/")[2])
        if path == "/v2/agents/close":
            return self._close_agent(data, body)
        if path == "/v2/stop":
            return self._stop(data, body)
        if path == "/v2/answer":
            return self._answer(data, body)
        step = self.store.redeem(body.get("code"), body.get("device_name"), body.get("claim"))
        if step is None:
            time.sleep(0.5)   # slows guessing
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
        self.guests: Guests = handler.guests   # the same one behind every door
        super().__init__(address, handler)

    desk: ask.Desk | None = None
    tasks: tasks.Tasks | None = None
    keeping: keeping.Keeping | None = None
    happened: happened.Happened | None = None
    projects: alike_projects.Projects | None = None
    alerts: alerts.Alerts | None = None
    listening: listening.Listening | None = None

    def server_close(self) -> None:
        super().server_close()
        if self.tasks:
            self.tasks.close()
        if self.keeping:
            self.keeping.close()
        if self.happened:
            self.happened.close()
        if self.projects:
            self.projects.close()
        if self.alerts:
            self.alerts.close()
        if self.listening:
            self.listening.close()
        if self.desk:
            self.desk.close()

    def service_actions(self) -> None:
        """serve_forever calls this twice a second; old files are looked for every ten minutes."""
        with contextlib.suppress(OSError, ValueError):
            self.RequestHandlerClass.files.sweep()
        with contextlib.suppress(OSError, ValueError):
            self.RequestHandlerClass.given.sweep()

    def get_request(self):
        sock, address = super().get_request()
        sock.settimeout(LINE_S)
        # The handshake runs in the request's own thread (finish_request), so a slow client cannot hold accept().
        return self.context.wrap_socket(sock, server_side=True, do_handshake_on_connect=False), address

    def verify_request(self, request, client_address) -> bool:
        return self.guests.come(client_address[0])

    def process_request(self, request, client_address) -> None:
        try:
            super().process_request(request, client_address)
        except BaseException:   # no thread could be started
            self.guests.go(client_address[0])
            raise

    def process_request_thread(self, request, client_address) -> None:
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.guests.go(client_address[0])

    def finish_request(self, request, client_address):
        try:
            request.do_handshake()
        except (OSError, ssl.SSLError):
            return   # a client that does not speak TLS, or rejects our certificate, ends here
        super().finish_request(request, client_address)

    def handle_error(self, request, client_address):
        pass   # a dropped connection is not worth a traceback on the terminal


def its_files(body: dict) -> list[str]:
    """The files that a message or a task names."""
    ids = body.get("files") or []
    if not isinstance(ids, list) or len(ids) > files.WITH_WORDS or not all(isinstance(i, str) and ID_RE.fullmatch(i) for i in ids):
        raise ValueError("files")
    ids = [i.upper() for i in ids]
    if len(set(ids)) != len(ids):
        raise ValueError("a file twice")
    return ids


def make_handler(store: Store, kovan: Kovan, server_name: str, fingerprint: str = "") -> type[Handler]:
    """One handler for all addresses of this computer. Its memory (signatures seen, messages typed, questions answered,
    terminals open) must be one, or a repeat through the other address would count again."""
    if kovan:
        kovan.learns(keys.Keys(store.dir, store.clock))
    handler = type("BoundHandler", (Handler,), {"store": store, "kovan": kovan, "server_name": server_name,
                                             "gate": Gate(fingerprint), "terminals": {}, "lines": {}, "reading": set(), "changing": set(), "terminals_lock": threading.Lock(),
                                             "said": say.Said(store.dir, store.clock), "turns": say.Turns(), "pace": Pace(),
                                             "desk": ask.Desk(store.dir, store.clock),
                                             "answered": say.Said(store.dir, store.clock, "answered"),
        "stopped": say.Said(store.dir, store.clock, "stopped"), "closed": say.Said(store.dir, store.clock, "closed")})
    handler.guests = Guests()
    handler.files = files.Files(store.dir, store.clock)
    handler.given = given.Given(store.dir, store.clock)
    handler.desk.give = lambda family, paths: handler.given.from_agent(family, paths, kovan.panes)
    handler.tasks = tasks.Tasks(store.dir, store.clock, kovan, store, handler.turns, handler.files)
    handler.keeping = keeping.Keeping(store.dir, store.clock, kovan, store, handler.turns, handler.files, handler.said)
    handler.happened = happened.Happened(store.dir, store.clock, kovan)
    handler.projects = alike_projects.Projects()
    handler.word_key = secrets.token_bytes(32)
    handler.board = board.Board(store.dir)
    handler.machines = machines.Machines(store.dir, store.clock, server_name, fingerprint)
    handler.alerts = alerts.Alerts(store.dir, store.clock, kovan, store, handler.desk)
    handler.alerts.fingerprint, handler.alerts.is_here = fingerprint, address_is_here
    handler.passing = passing.Passing(store.dir, store.clock, store, handler.alerts, fingerprint)
    handler.alerts.others = handler.passing.others
    handler.desk.typed, handler.desk.heard = kovan.typed_at_the_computer if kovan else handler.desk.typed, handler.alerts.heard
    handler.listening = listening.Listening(store, kovan, handler.desk, fingerprint, lambda: alerts.WAITED_S)
    return handler


def open_desk(handler: type[Handler]) -> None:
    """The place where the hooks of the agents bring their questions. It is one for all addresses."""
    fit.put_back(handler.store.dir)   # windows whose host and keeper were both killed
    handler.tasks.start()
    handler.keeping.start()
    handler.happened.start()
    handler.alerts.start()
    handler.listening.start()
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
    server.keeping = handler.keeping
    server.happened = handler.happened
    server.projects = handler.projects
    server.alerts = handler.alerts
    server.listening = handler.listening
    server.desk = handler.desk   # the only address of this one: the desk goes with it
    return server


def serve_in_thread(server: Server) -> threading.Thread:
    thread = threading.Thread(target=server.serve_forever, name="kovan-app-https", daemon=True)
    thread.start()
    return thread
