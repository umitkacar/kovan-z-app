"""HTTPS server for paired phones. Read only: every route maps to one fixed `kovan` read command."""

from __future__ import annotations

import errno
import ipaddress
import json
import socket
import ssl
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlsplit

from .kovan import Kovan, KovanError
from .store import Store

API = 1
BODY_LIMIT = 4096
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


class AddressWatch:
    """Decides when a missing bind address counts as lost: missing at every check for `grace_s` seconds. Wi-Fi
    rejoining after sleep drops the address for a few seconds and usually gets the same one back. Feed it
    time.monotonic(): on macOS it does not advance while the computer sleeps, so a sleep is not counted as missing."""

    def __init__(self, grace_s: float):
        self.grace_s = grace_s
        self.missing_since: float | None = None

    def lost(self, present: bool, now: float) -> bool:
        if present:
            self.missing_since = None
            return False
        if self.missing_since is None:
            self.missing_since = now
        return now - self.missing_since >= self.grace_s


class Handler(BaseHTTPRequestHandler):
    server_version = "kovan-app"
    sys_version = ""
    protocol_version = "HTTP/1.1"

    # Set by make_server on the class it creates.
    store: Store
    kovan: Kovan
    server_name: str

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

    def _error(self, status: int, code: str, detail: str = "") -> None:
        body = {"version": API, "error": code}
        if detail:
            body["detail"] = detail
        self._send(status, body)

    def _device(self):
        header = self.headers.get("Authorization", "")
        token = header[7:] if header.startswith("Bearer ") else None
        return self.store.authenticate(token)

    def do_POST(self):  # noqa: N802 - http.server naming
        if urlsplit(self.path).path != "/v1/pair":
            return self._error(404, "not_found")
        try:
            length = int(self.headers.get("Content-Length", "0"))
        except ValueError:
            length = -1
        if not 0 < length <= BODY_LIMIT:
            return self._error(400, "bad_request", "body size")
        try:
            body = json.loads(self.rfile.read(length))
        except ValueError:
            return self._error(400, "bad_request", "body is not JSON")
        if not isinstance(body, dict):
            return self._error(400, "bad_request", "body is not an object")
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
            elif url.path == "/v1/projects":
                data = self.kovan.projects()
            elif url.path == "/v1/flow":
                data = self.kovan.flow(one("project", ""))
            else:
                return self._error(404, "not_found")
        except ValueError as error:
            return self._error(400, "bad_request", str(error))
        except KovanError as error:
            # KOVAN's own message can name paths or sockets: it stays on this computer's terminal.
            print(f"kovan-app: {url.path}: {error}", file=sys.stderr, flush=True)
            return self._error(502, "kovan_failed", "KOVAN is not available")
        self._send(200, {"version": API, "captured_ms": int(time.time() * 1000), "data": data})


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, handler, context: ssl.SSLContext):
        self.context = context
        super().__init__(address, handler)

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


def make_server(host: str, port: int, store: Store, kovan: Kovan, context: ssl.SSLContext,
                server_name: str) -> Server:
    check_bind_address(host)
    handler = type("BoundHandler", (Handler,), {"store": store, "kovan": kovan, "server_name": server_name})
    return Server((host, port), handler, context)


def serve_in_thread(server: Server) -> threading.Thread:
    thread = threading.Thread(target=server.serve_forever, name="kovan-app-https", daemon=True)
    thread.start()
    return thread
