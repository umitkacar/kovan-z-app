"""Test counterpart for the iOS client: a small HTTPS server that speaks docs/server-api.md v1.

Not the product server. It serves fixed KOVAN documents so the client's pinning, auth and
decoding run against a real TLS socket. Usage: wire_server.py CERT KEY PORTFILE
"""
import http.server
import json
import ssl
import sys
import time
import urllib.parse

TOKEN = "tok-123"
CODE = "A" * 43
DENY_CODE = "D" * 43
CLAIM = "C" * 43
MODE = {"slow_sessions": False, "drops": 0}
codes = {CODE: {"claim": None, "polls": 0, "deny": False, "done": False},
         DENY_CODE: {"claim": None, "polls": 0, "deny": True, "done": False}}

SESSIONS = [{"session": "work", "id": "$0", "unavailable": False, "panes": [
    {"id": "%1", "name": "claude %1", "window": "0 main", "agent": "claude", "kind": "agent",
     "state": "blocked", "detail": "permission_prompt", "active": True, "attention": True,
     "task": "Fix login", "report": None, "future_field": 7},
    {"id": "%2", "name": "codex %2", "window": "1 side", "agent": "codex", "kind": "agent",
     "state": "brand-new-state", "detail": "x", "active": False, "attention": 1, "task": ""}]},
    {"session": "gone", "id": "$1", "unavailable": True, "error": "no such session", "panes": []}]
INBOX = {"captured_ms": 1797375551982, "scope": "session", "sessions": [{"id": "$0", "name": "work"}],
         "items": [{"state": "blocked", "session": "work", "id": "%1", "task": "Fix login", "kind": "pane",
                    "window": "0 main", "name": "claude %1", "active": True}],
         "errors": [], "complete": True, "working": 1, "idle": 0, "unknown": 0}
PREVIEW = {"version": 1, "pane": "%1", "lines": ["Building", "Allow edit? (y/n)"], "truncated": False}
FLOW = {"project": "site", "workers": [{"name": "w1", "pane": "%1", "skill": "code", "enabled": True,
         "stale": False, "state": "working", "unread": 2}],
        "jobs": [{"id": "t1", "title": "Ship", "worker": "w1", "attempt": 1, "state": "running", "overdue": False}],
        "quiet_window": [22, 7]}


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, code, body):
        raw = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def env(self, data):
        self.reply(200, {"version": 1, "captured_ms": 1797375551982, "data": data})

    def do_POST(self):
        # Three-step pairing (docs/server-api.md): claim -> 202 waiting -> 200 token or 403.
        # CODE is approved on the second poll, DENY_CODE is denied on the first.
        if self.path != "/v1/pair":
            return self.reply(404, {"version": 1, "error": "not_found"})
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", "0"))) or b"{}")
        code = body.get("code")
        state = codes.get(code)
        if state is None or state["done"]:
            return self.reply(403, {"version": 1, "error": "pairing_refused"})
        if "device_name" in body:
            if state["claim"] is not None or not body["device_name"]:
                return self.reply(403, {"version": 1, "error": "pairing_refused"})
            state["claim"] = CLAIM
            return self.reply(202, {"version": 1, "status": "waiting", "claim": CLAIM, "confirm_code": "482913"})
        if body.get("claim") != state["claim"] or state["claim"] is None:
            return self.reply(403, {"version": 1, "error": "pairing_refused"})
        if MODE["drops"] > 0:   # the line breaks before an answer
            MODE["drops"] -= 1
            self.close_connection = True
            self.connection.close()
            return
        state["polls"] += 1
        if state["deny"]:
            state["done"] = True
            return self.reply(403, {"version": 1, "error": "pairing_refused"})
        if state["polls"] < 2:
            return self.reply(202, {"version": 1, "status": "waiting"})
        state["done"] = True
        self.reply(200, {"version": 1, "token": TOKEN, "device_id": "d1", "server_name": "my-mac"})

    def do_GET(self):
        if self.headers.get("Authorization") != "Bearer " + TOKEN:
            return self.reply(401, {"version": 1, "error": "unauthorized", "detail": "no token"})
        url = urllib.parse.urlsplit(self.path)
        q = urllib.parse.parse_qs(url.query)
        if url.path == "/v1/sessions":
            if MODE["slow_sessions"]:
                time.sleep(3)
            return self.env(SESSIONS)
        if url.path == "/v1/health":
            return self.env({"server_name": "my-mac", "kovan_version": "0.9.0", "api": 1})
        if url.path == "/v1/redirect":
            self.send_response(302)
            self.send_header("Location", "/v1/sessions")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if url.path == "/v1/inbox":
            return self.env(INBOX)
        if url.path == "/v1/preview":
            if q.get("pane") != ["%1"] or q.get("session") != ["work"]:
                return self.reply(404, {"version": 1, "error": "no such pane"})
            return self.env(PREVIEW)
        if url.path == "/v1/kovan-down":
            return self.reply(502, {"version": 1, "error": "kovan_failed", "detail": "no server running"})
        if url.path == "/v1/flow":
            return self.env(FLOW if q.get("project") == ["site"] else {"project": q.get("project", [""])[0]})
        if url.path == "/v1/bad":
            return self.reply(200, {"version": 2, "data": []})
        return self.reply(404, {"version": 1, "error": "no route"})


def main():
    cert, key, portfile = sys.argv[1:4]
    port = int(sys.argv[4]) if len(sys.argv) > 4 else 0
    MODE["slow_sessions"] = len(sys.argv) > 5 and sys.argv[5] == "slow-sessions"
    MODE["drops"] = {"drops-two": 2, "drops-all": 99}.get(sys.argv[5] if len(sys.argv) > 5 else "", 0)
    if len(sys.argv) > 5 and sys.argv[5] == "claimed":   # the same computer, back again
        codes[CODE]["claim"] = CLAIM
    http.server.ThreadingHTTPServer.allow_reuse_address = True
    server = http.server.ThreadingHTTPServer(("127.0.0.1", port), Handler)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(cert, key)
    server.socket = ctx.wrap_socket(server.socket, server_side=True)
    with open(portfile, "w") as f:
        f.write(str(server.server_address[1]))
    server.serve_forever()


main()
