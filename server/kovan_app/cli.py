"""kovan-app: serve KOVAN's JSON to paired phones, read only.

  kovan-app serve [--host IP] [--port N] [--kovan PATH] [-L NAME | -S SOCKET] [--name NAME]
  kovan-app pair [--png FILE]        one-time QR for a phone; you confirm the phone here (serve must run)
  kovan-app devices [--json]         paired phones
  kovan-app revoke DEVICE_ID         unpair one phone; its next request is refused

Every command takes --state-dir DIR (default: $XDG_STATE_HOME/kovan-app or ~/.local/state/kovan-app)."""

from __future__ import annotations

import argparse
import ipaddress
import json
import os
import socket
import ssl
import sys
import termios
import threading
import time
from pathlib import Path
from urllib.parse import quote, urlencode

from . import tls
from .http import (
    AddressWatch,
    address_is_here,
    check_bind_address,
    lan_address,
    make_server,
    tailnet_address,
)
from .kovan import Kovan, KovanError
from .qr import QR, version_for
from .store import Store, default_state_dir, private_dir

DEFAULT_PORT = 8765
ADDRESS_CHECK_S = 15     # how often serve checks that its address is still on this computer
ADDRESS_GRACE_S = 60     # how long the address may be missing before serve stops (a Wi-Fi rejoin is shorter)
EXIT_ADDRESS_GONE = 3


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


def address_gone_message(host: str, port: int, running: bool) -> str:
    """What happened, where this computer can be reached now, and what the person does next."""
    head = (f"kovan-app: {host} is no longer an address of this computer; phones cannot reach https://{host}:{port}."
            if running else f"kovan-app: {host} is not an address of this computer.")
    tailnet, lan = tailnet_address(), lan_address()
    if ipaddress.IPv4Address(host) in ipaddress.ip_network("100.64.0.0/10"):
        if tailnet:
            return (f"{head}\nThis computer's Tailscale address is {tailnet}: run `kovan-app serve` without --host "
                    "to use it; phones paired with that address keep working.")
        return (f"{head}\nTailscale looks stopped on this computer. Start it and run `kovan-app serve` again: "
                "the Tailscale address does not change, so paired phones keep working.")
    lines = [head, (f"This computer's LAN address is now {lan or 'unknown (not on a LAN)'}: "
                    "the network gave it a new one (DHCP).")]
    if lan:
        lines.append(f"To keep using the LAN: `kovan-app serve --host {lan}`, then pair each phone again "
                     "(`kovan-app pair`): a phone keeps the address it was paired with.")
    lines.append("The Tailscale address does not change: `kovan-app serve` without --host uses it"
                 + (f" ({tailnet})" if tailnet else " (Tailscale is not running now)")
                 + ". A DHCP reservation in the router also keeps the LAN address fixed.")
    return "\n".join(lines)


def watch_address(server, host: str, port: int, gone: threading.Event, check_s: float = ADDRESS_CHECK_S,
                  grace_s: float = ADDRESS_GRACE_S) -> threading.Thread:
    """Stop the server when its address has been gone for grace_s: a listening socket outlives its address, and the
    phone would only time out while this window says nothing."""
    def run():
        watch = AddressWatch(grace_s)
        while not gone.wait(check_s):
            if watch.lost(address_is_here(host), time.monotonic()):
                print(address_gone_message(host, port, running=True), file=sys.stderr, flush=True)
                gone.set()
                server.shutdown()
    thread = threading.Thread(target=run, name="kovan-app-address", daemon=True)
    thread.start()
    return thread


def serve_until_stopped(server, host: str, port: int, check_s: float = ADDRESS_CHECK_S,
                        grace_s: float = ADDRESS_GRACE_S) -> int:
    """Serve until Ctrl-C (0) or until `host` has left this computer (EXIT_ADDRESS_GONE)."""
    gone = threading.Event()
    watch_address(server, host, port, gone, check_s, grace_s)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return EXIT_ADDRESS_GONE if gone.is_set() else 0


CODE_LENGTH = 43   # a pairing code: b64url of 32 random bytes (Store.new_code)


def fit_name(endpoint: dict) -> str:
    """The computer's name as long as the pairing QR can hold it. Percent-encoding makes a Turkish name up to six
    bytes a letter, so a normal name can overflow the QR; only the name is shortened (at a letter, never inside one),
    the address, port, certificate pin and code stay whole."""
    name = endpoint["name"]
    while name and version_for(len(pairing_link({**endpoint, "name": name}, "A" * CODE_LENGTH).encode())) is None:
        name = name[:-1].rstrip()
    return name or "computer"


def cmd_serve(args, state: Path) -> int:
    host = args.host or tailnet_address()
    if not host:
        print("kovan-app: no Tailscale address found; pass --host with this computer's LAN address", file=sys.stderr)
        return 2
    try:
        check_bind_address(host)
        if not address_is_here(host):
            print(address_gone_message(host, args.port, running=False), file=sys.stderr)
            return 2
        kovan = Kovan(Kovan.find(args.kovan), server=args.server, socket=args.socket)
    except (ValueError, KovanError) as error:
        print(f"kovan-app: {error}", file=sys.stderr)
        return 2
    cert, key = tls.ensure_certificate(state)
    wanted = args.name or socket.gethostname().split(".")[0][:64] or "computer"
    name = fit_name({"host": host, "port": 65535, "fingerprint": tls.fingerprint(cert), "name": wanted})
    server = make_server(host, args.port, Store(state), kovan, tls.server_context(cert, key), name)
    port = server.server_address[1]
    endpoint = {"host": host, "port": port, "fingerprint": tls.fingerprint(cert), "name": name, "pid": os.getpid()}
    _write_private(state / "endpoint.json", json.dumps(endpoint) + "\n")
    print(f"kovan-app: serving https://{host}:{port} (certificate SHA-256 {endpoint['fingerprint']})", flush=True)
    if name != wanted:
        print(f"kovan-app: the name is shortened to \"{name}\" so that the pairing QR can hold it", flush=True)
    print("kovan-app: run `kovan-app pair` in another terminal to add a phone; Ctrl-C stops", flush=True)
    return serve_until_stopped(server, host, port)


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
    endpoint["name"] = fit_name(endpoint)   # an endpoint written by an older serve may hold a longer name
    store = Store(state)
    code = store.make_code()
    try:   # from before the code is stored to the end, Ctrl-C closes it
        code, expires = store.new_code(code)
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
    except (KeyboardInterrupt, EOFError):
        return cancel_pairing(store, code)


def discard_typeahead() -> None:
    """Drop keys pressed before the question was shown. Only an answer typed after the person saw the phone's
    code may count: a "y" typed ahead while waiting would otherwise allow a phone nobody checked."""
    if sys.stdin.isatty():
        termios.tcflush(sys.stdin.fileno(), termios.TCIFLUSH)


def cancel_pairing(store: Store, code: str) -> int:
    """Close the code and say what really happened."""
    was = store.cancel(code)
    if was == "used":
        receipt = store.pending(code) or {"device_id": "(see kovan-app devices)"}
        print(f"\nkovan-app: not cancelled: the phone had already paired as {receipt['device_id']}; "
              "`kovan-app revoke` removes it")
        return 1
    print("\nkovan-app: pairing cancelled; the code no longer works")   # closed now, expired, or never stored
    return 130


def confirm_phone(store: Store, code: str, poll_s: float = 0.3) -> int:
    """Ask the person here before a phone that scanned the code gets a token (nobody is paired silently)."""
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
                while True:   # the phone collects its token on its next poll; this code's receipt names the device
                    after = store.pending(code)
                    if after is None or after["state"] == "used":
                        break
                    time.sleep(poll_s)
                if after is None:
                    print("kovan-app: the phone did not finish before the code expired; run `kovan-app pair` again")
                    return 1
                print(f"kovan-app: paired \"{name}\" as {after['device_id']} (kovan-app devices lists it)")
                return 0
            time.sleep(poll_s)
    except (KeyboardInterrupt, EOFError):
        return cancel_pairing(store, code)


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
