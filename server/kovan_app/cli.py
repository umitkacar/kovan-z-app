"""kovan-app: serve KOVAN's JSON to paired phones, read only.

  kovan-app serve [--host IP] [--port N] [--kovan PATH] [-L NAME | -S SOCKET] [--name NAME]
  kovan-app pair [--png FILE]        one-time QR for a phone; you confirm the phone here (serve must run)
  kovan-app devices [--json]         paired phones
  kovan-app revoke DEVICE_ID         unpair one phone; its next request is refused

Every command takes --state-dir DIR (default: $XDG_STATE_HOME/kovan-app or ~/.local/state/kovan-app)."""

from __future__ import annotations

import argparse
import json
import os
import socket
import ssl
import sys
import termios
import time
from pathlib import Path
from urllib.parse import quote, urlencode

from . import tls
from .http import check_bind_address, make_server, tailnet_address
from .kovan import Kovan, KovanError
from .qr import QR
from .store import Store, default_state_dir, private_dir

DEFAULT_PORT = 8765


def _write_private(path: Path, text: str) -> None:
    tmp = path.with_name(f".{path.name}.{os.getpid()}.tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        handle.write(text)
    os.replace(tmp, path)


def pairing_link(endpoint: dict, code: str) -> str:
    query = urlencode({"v": 1, "host": endpoint["host"], "port": endpoint["port"], "fp": endpoint["fingerprint"],
                       "code": code, "name": endpoint["name"]}, quote_via=quote)
    return f"kovan://pair?{query}"


def cmd_serve(args, state: Path) -> int:
    host = args.host or tailnet_address()
    if not host:
        print("kovan-app: no Tailscale address found; pass --host with this computer's LAN address", file=sys.stderr)
        return 2
    try:
        check_bind_address(host)
        kovan = Kovan(Kovan.find(args.kovan), server=args.server, socket=args.socket)
    except (ValueError, KovanError) as error:
        print(f"kovan-app: {error}", file=sys.stderr)
        return 2
    cert, key = tls.ensure_certificate(state)
    name = args.name or socket.gethostname().split(".")[0][:64] or "computer"
    server = make_server(host, args.port, Store(state), kovan, tls.server_context(cert, key), name)
    port = server.server_address[1]
    endpoint = {"host": host, "port": port, "fingerprint": tls.fingerprint(cert), "name": name, "pid": os.getpid()}
    _write_private(state / "endpoint.json", json.dumps(endpoint) + "\n")
    print(f"kovan-app: serving https://{host}:{port} (certificate SHA-256 {endpoint['fingerprint']})", flush=True)
    print("kovan-app: run `kovan-app pair` in another terminal to add a phone; Ctrl-C stops", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


def cmd_pair(args, state: Path) -> int:
    if not sys.stdin.isatty():
        print("kovan-app: pair needs a terminal: the person at this computer confirms each new phone",
              file=sys.stderr)
        return 2
    try:
        endpoint = json.loads((state / "endpoint.json").read_text(encoding="utf-8"))
    except (OSError, ValueError):
        print("kovan-app: start `kovan-app serve` first", file=sys.stderr)
        return 2
    store = Store(state)
    code, expires = store.new_code()
    link = pairing_link(endpoint, code)
    symbol = QR(link.encode("utf-8"))
    if args.png:
        _write_private(Path(args.png), "")
        Path(args.png).write_bytes(symbol.png())
        print(f"kovan-app: QR written to {args.png}")
    else:
        print(symbol.terminal())
    minutes = max(1, round((expires - time.time() * 1000) / 60000))
    print(f"Scan with the KOVAN app. Valid once, for {minutes} minutes. Server: {endpoint['name']} "
          f"https://{endpoint['host']}:{endpoint['port']}")
    print(f"Certificate SHA-256: {endpoint['fingerprint']}")
    print("Waiting for the phone... (Ctrl-C cancels)", flush=True)
    return confirm_phone(store, code)


def discard_typeahead() -> None:
    """Drop keys pressed before the question was shown. Only an answer typed after the person saw the phone's
    code may count: a "y" typed ahead while waiting would otherwise allow a phone nobody checked."""
    if sys.stdin.isatty():
        termios.tcflush(sys.stdin.fileno(), termios.TCIFLUSH)


def confirm_phone(store: Store, code: str, poll_s: float = 0.3) -> int:
    """Ask the person here before a phone that scanned the code gets a token (nobody is paired silently)."""
    before = {d["id"] for d in store.devices()}
    try:
        while True:
            pending = store.pending(code)
            if pending is None:
                print("kovan-app: the pairing code expired; run `kovan-app pair` again")
                return 1
            if pending["state"] == "claimed":
                name, confirm = pending["device_name"], pending["confirm_code"]
                print(f"A phone asks to pair: \"{name}\". Check that the phone shows {confirm[:3]} {confirm[3:]}.",
                      flush=True)
                discard_typeahead()
                reply = input(f"Allow \"{name}\" to pair with this computer? [y/N] ").strip().lower()
                allowed = reply in ("y", "yes")
                if not store.answer(code, allowed):
                    print("kovan-app: the pairing code expired; run `kovan-app pair` again")
                    return 1
                if not allowed:
                    print(f"kovan-app: refused \"{name}\"")
                    return 1
                while store.pending(code) is not None:   # the phone collects its token on its next poll
                    time.sleep(poll_s)
                added = [d for d in store.devices() if d["id"] not in before]
                if not added:
                    print("kovan-app: the phone did not finish before the code expired; run `kovan-app pair` again")
                    return 1
                print(f"kovan-app: paired \"{name}\" as {added[0]['id']} (kovan-app devices lists it)")
                return 0
            time.sleep(poll_s)
    except (KeyboardInterrupt, EOFError):
        store.answer(code, False)
        print("\nkovan-app: pairing cancelled")
        return 130


def cmd_devices(args, state: Path) -> int:
    devices = Store(state).devices()
    if args.json:
        print(json.dumps(devices))
        return 0
    if not devices:
        print("No paired phones.")
    for d in devices:
        seen = time.strftime("%Y-%m-%d %H:%M", time.localtime(d["last_seen_ms"] / 1000)) if d["last_seen_ms"] else "never"
        paired = time.strftime("%Y-%m-%d %H:%M", time.localtime(d["paired_ms"] / 1000))
        print(f"{d['id']}  {d['name']}  paired {paired}  last seen {seen}")
    return 0


def cmd_revoke(args, state: Path) -> int:
    if Store(state).revoke(args.device_id):
        print(f"kovan-app: revoked {args.device_id}")
        return 0
    print(f"kovan-app: no paired phone {args.device_id}", file=sys.stderr)
    return 1


def runtime_problem(version_info=sys.version_info, openssl_version: str = ssl.OPENSSL_VERSION) -> str | None:
    """Why this Python cannot serve phones, or None. LibreSSL (macOS /usr/bin/python3) and Python < 3.11 start,
    but every phone then fails the TLS handshake. The checkout launcher checks the same before importing."""
    if tuple(version_info[:2]) < (3, 11) or openssl_version.startswith("LibreSSL"):
        return (f"needs Python 3.11+ built with OpenSSL; this is Python {'.'.join(map(str, version_info[:3]))} "
                f"with {openssl_version}")
    return None


def main(argv=None) -> int:
    problem = runtime_problem()
    if problem:
        print(f"kovan-app: {problem}", file=sys.stderr)
        return 2
    parser = argparse.ArgumentParser(prog="kovan-app", description=__doc__.splitlines()[0])
    parser.add_argument("--state-dir", default=None)
    sub = parser.add_subparsers(dest="command", required=True)
    serve = sub.add_parser("serve")
    serve.add_argument("--host")
    serve.add_argument("--port", type=int, default=DEFAULT_PORT)
    serve.add_argument("--kovan")
    serve.add_argument("--name")
    route = serve.add_mutually_exclusive_group()
    route.add_argument("-L", dest="server")
    route.add_argument("-S", dest="socket")
    pair = sub.add_parser("pair")
    pair.add_argument("--png")
    devices = sub.add_parser("devices")
    devices.add_argument("--json", action="store_true")
    revoke = sub.add_parser("revoke")
    revoke.add_argument("device_id")
    args = parser.parse_args(argv)
    try:
        state = private_dir(Path(args.state_dir) if args.state_dir else default_state_dir())
    except PermissionError as error:
        print(f"kovan-app: {error}", file=sys.stderr)
        return 2
    return {"serve": cmd_serve, "pair": cmd_pair, "devices": cmd_devices, "revoke": cmd_revoke}[args.command](
        args, state)


if __name__ == "__main__":
    sys.exit(main())
