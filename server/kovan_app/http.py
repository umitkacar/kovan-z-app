"""HTTPS server for paired phones. Contract 1 is read only: every route maps to one fixed `kovan` read command. Contract 2
is signed by the phone, and it can type: keys in the terminal, and whole messages (docs/contract-v2.md)."""

from __future__ import annotations

import errno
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

from . import ask, say, talk
from .kovan import PIN_RE, PROCESS_RE, Kovan, KovanError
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
    said: say.Said
    turns: say.Turns
    pace: Pace
    desk: ask.Desk
    answered: say.Said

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

    def _signed(self, body: bytes, key: bytes | None = None) -> tuple[dict | None, int] | None:
        """The phone and the time that it gave, or None when it was refused (the answer has gone out)."""
        phone = None
        if key is None:
            phone = self.store.phone(self.headers.get("Kovan-Device"))
            key = raw(phone["key"]) if phone else None
        try:
            at = self.gate.check(phone["id"] if phone else None, key, self.headers, self.command, self.path, body)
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
        if url.path not in ("/v2/terminal", "/v2/talk"):
            return self._error2(404, "not_found")
        query = {k: v[0] for k, v in parse_qs(url.query, keep_blank_values=True).items()}
        pin, process = query.get("pin", ""), query.get("process", "")
        if url.path == "/v2/talk":
            return self._talk(pin, process, query.get("after"), query.get("before"))
        accept = accept_key(self.headers.get("Sec-WebSocket-Key", ""))
        try:
            size = (int(query["columns"]), int(query["rows"])) if "columns" in query or "rows" in query else None
        except (KeyError, ValueError):
            return self._error2(400, "bad_request")
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or (size and not fits(*size)) or accept is None \
                or self.headers.get("Upgrade", "").lower() != "websocket" or self.headers.get("Sec-WebSocket-Version") != "13":
            return self._error2(400, "bad_request")
        self.send_response(101)
        for name, value in (("Upgrade", "websocket"), ("Connection", "Upgrade"), ("Sec-WebSocket-Accept", accept)):
            self.send_header(name, value)
        self.end_headers()
        self.wfile.flush()
        self._terminal(phone["id"], pin, process, size, self.gate.clock() - at)
        return None

    def _say(self, data: bytes, body: dict) -> None:
        signed = self._signed(data)
        if signed is None:
            return None
        phone = signed[0]["id"]
        id, pin, process = (str(body.get(name, "")) for name in ("id", "pin", "process"))
        if not ID_RE.fullmatch(id) or not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process):
            return self._error2(400, "bad_request")
        try:
            text = say.checked(body.get("text"))
        except say.BadText:
            return self._error2(400, "bad_text")
        begun = []

        def begin():
            if not self.said.begin(phone, id, text, process):
                raise say.Busy
            begun.append(True)
        try:
            with self.turns.of(pin, (phone, id)):
                known = self.said.known(phone, id)
                if known:
                    if known["mark"] != say.mark(text):
                        return self._error2(400, "bad_request")
                    return self._send(200, {"version": 2, "result": known["result"]})
                if self.kovan.say(pin, process, text, begin):
                    self.said.sent(phone, id)
                    return self._send(200, {"version": 2, "result": "sent"})
        except say.Busy:
            return self._error2(503, "busy")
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
                print(f"kovan-app: /v2/say: {error}", file=sys.stderr, flush=True)
                return self._error2(502, "kovan_failed")
            print(f"kovan-app: /v2/say: {error}", file=sys.stderr, flush=True)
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

    def _talk(self, pin: str, process: str, after: str | None, before: str | None) -> None:
        if not PIN_RE.fullmatch(pin) or not PROCESS_RE.fullmatch(process) or (after is not None and before is not None):
            return self._error2(400, "bad_request")
        try:
            data = self.kovan.talk(pin, process, after, before)
            say.named(data["items"], self.said.of(process))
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

    def _terminal(self, phone: str, pin: str, process: str, size, skew: int) -> None:
        kovan, mine = self.kovan, []

        def open_view():
            with self.terminals_lock:
                if self.terminals.get(phone, 0) >= TERMINALS_MAX:
                    raise Ended("refused", "too_many")
                self.terminals[phone] = self.terminals.get(phone, 0) + 1
                mine.append(1)
            return reads(lambda: kovan.view(pin, process))

        def reads(look):
            try:
                return look()
            except KovanError as error:
                print(f"kovan-app: /v2/terminal: {error}", file=sys.stderr, flush=True)
                raise Ended("other") from None

        try:
            Terminal(self.connection, skew, size, open_view, lambda: reads(lambda: kovan.still(pin, process)),
                     lambda: kovan.pane_size(pin), lambda: self.store.phone(phone) is not None, self.gate.clock).run()
        finally:
            if mine:
                with self.terminals_lock:
                    self.terminals[phone] -= 1

    def _device(self):
        header = self.headers.get("Authorization", "")
        token = header[7:] if header.startswith("Bearer ") else None
        return self.store.authenticate(token)

    def do_POST(self):  # noqa: N802 - http.server naming
        path = urlsplit(self.path).path
        if path not in ("/v1/pair", "/v2/pair", "/v2/say", "/v2/answer"):
            return self._error(404, "not_found")
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = -1
        if not 0 < length <= (SAY_LIMIT if path == "/v2/say" else BODY_LIMIT):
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

    def server_close(self) -> None:
        super().server_close()
        if self.desk:
            self.desk.close()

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
    return type("BoundHandler", (Handler,), {"store": store, "kovan": kovan, "server_name": server_name,
                                             "gate": Gate(fingerprint), "terminals": {}, "terminals_lock": threading.Lock(),
                                             "said": say.Said(store.dir, store.clock), "turns": say.Turns(), "pace": Pace(),
                                             "desk": ask.Desk(store.dir, store.clock),
                                             "answered": say.Said(store.dir, store.clock, "answered")})


def open_desk(handler: type[Handler]) -> None:
    """The place where the hooks of the agents bring their questions. It is one for all addresses."""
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
    server.desk = handler.desk   # the only address of this one: the desk goes with it
    return server


def serve_in_thread(server: Server) -> threading.Thread:
    thread = threading.Thread(target=server.serve_forever, name="kovan-app-https", daemon=True)
    thread.start()
    return thread
