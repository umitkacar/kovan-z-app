"""kovan-app: your agents on your phone. A phone that you allowed to type can also type into them.

  kovan-app serve [--host IP]... [--port N] [--kovan PATH] [-L NAME | -S SOCKET] [--name NAME]
  kovan-app pair [--png FILE]        one-time QR for a phone; you say here whether it may connect (serve must run)
  kovan-app devices [--json]         paired phones
  kovan-app check [--try]            by which key a message reaches your agents; --try tries a new Claude Code
  kovan-app board                    the lists that you show on a phone: who sees them, and what is wrong
  kovan-app revoke DEVICE_ID         unpair one phone; its next request is refused
  kovan-app passing [on | off]       whether alerts of a computer without a key may go by way of one that has it
  kovan-app hook --print claude      the settings that let a phone answer the questions of Claude Code
  kovan-app give FILE...             for an agent: puts a file into her talk on the phone (--print claude: how she learns it)

Every command takes --state-dir DIR (default: $XDG_STATE_HOME/kovan-app or ~/.local/state/kovan-app)."""

from __future__ import annotations

import argparse
import ipaddress
import json
import os
import re
import shlex
import socket
import ssl
import sys
import termios
import threading
import time
from pathlib import Path
from urllib.parse import quote, urlencode

from . import VERSION, alerts, ask, board, files, given, keeping, keys, machines, of_a_session, passing, say, talk, tasks, tls, trial
from .doors import Doors, OneServer, is_home
from .http import address_is_here, check_bind_address, lan_address, make_handler, more_files, open_desk, tailnet_address
from .kovan import Kovan, KovanError, program_of
from .qr import QR, version_for
from .screen import core_path
from .store import Store, default_state_dir, private_dir

DEFAULT_PORT = 8765
WALL = Path("/etc/ufw/ufw.conf")   # Ubuntu's firewall. `ufw status` needs root; this file everybody may read
LET_IN = "https://github.com/umitkacar/kovan-z-app/blob/main/docs/troubleshooting.md#on-the-computer"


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


def nothing_here_message(hosts: list[str]) -> str:
    """No address that was named is on this computer: what it has now, and what the person does next."""
    lines = [f"kovan-app: {host} is not an address of this computer." for host in hosts]
    tailnet, lan = tailnet_address(), lan_address()
    lines.append(f"Its address in this network is {lan}: use --host {lan}, or --host lan for whatever it is."
                 if lan else "It is in no private network now.")
    lines.append(f"Its Tailscale address is {tailnet}; it never changes. Both together: --host lan --host {tailnet}"
                 if tailnet else "Tailscale does not run here now.")
    return "\n".join(lines)


def named_hosts(asked: list[str] | None) -> list[str]:
    """The addresses to serve on. Without --host it is Tailscale's; `lan` is the one of the network now."""
    if not asked:
        tailnet = tailnet_address()
        return [tailnet] if tailnet else []
    hosts = []
    for host in asked:
        if host == "lan":
            host = lan_address()
            if host is None:
                raise ValueError("--host lan: this computer is in no private network now")
        hosts.append(check_bind_address(host))
    return hosts


def without_core(program: str) -> str | None:
    """A script that calls KOVAN is no KOVAN: the core stands beside the program itself, and without it no phone sees an agent."""
    core = core_path(program)
    return None if core.is_file() else (f"no terminal core beside {program} (looked for {core}). Your phones will see no agent. "
                                        "If that is a script or a copy, name KOVAN's own program with --kovan")


def behind_a_wall(hosts: list[str], port: int) -> list[str]:
    """The line for a computer that no phone will reach: Ubuntu's firewall drops what comes from the home network, and
    nothing here hears of it. Whether it lets this port in only root can read, so the line is true either way. It is about
    the network at home: Tailscale lets its own in. Nobody changes a firewall from here."""
    try:
        on = any(map(is_home, hosts)) and re.search(r"^\s*ENABLED=[\"']?yes\b", WALL.read_text(encoding="utf-8", errors="replace"), re.I | re.M)
    except OSError:
        on = None   # another system, or no such firewall
    return [f"This computer's firewall is on. If the phone does not reach port {port}, one line lets it in: {LET_IN}"] if on else []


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
    for name in of_a_session.leave_behind():
        print(f"kovan-app: a name of a session that is not known here: {name}. It stays for the agents that a phone starts", flush=True)
    try:
        hosts = named_hosts(args.host)
        if not hosts:
            print("kovan-app: no Tailscale address found. In your own network add --host lan", file=sys.stderr)
            return 2
        if not any(address_is_here(host) for host in hosts):
            print(nothing_here_message(hosts), file=sys.stderr)
            return 2
        kovan = Kovan(Kovan.find(args.kovan), server=args.server, socket=args.socket)
        one = OneServer(state)
    except (ValueError, RuntimeError, KovanError) as error:
        print(f"kovan-app: {error}", file=sys.stderr)
        return 2
    try:
        return _serve(args, state, hosts, kovan)
    finally:
        one.leave()


def _serve(args, state: Path, hosts: list[str], kovan: Kovan) -> int:
    more_files()
    cert, key = tls.ensure_certificate(state)
    pin = tls.fingerprint(cert)
    wanted = args.name or socket.gethostname().split(".")[0][:64] or "computer"
    name = fit_name({"host": max(hosts, key=len), "port": 65535, "fingerprint": pin, "name": wanted})
    handler = make_handler(Store(state), kovan, name, pin)
    doors = Doors(hosts, args.port, handler, tls.server_context(cert, key))

    def write_endpoint() -> None:
        # The address in the next pairing code. A phone learns the others with its first reading.
        if doors.hosts():
            endpoint = {"host": doors.hosts()[0], "port": doors.port, "fingerprint": pin, "name": name, "pid": os.getpid()}
            _write_private(state / "endpoint.json", json.dumps(endpoint) + "\n")

    doors.changed = write_endpoint
    try:
        if not doors.open():
            print(nothing_here_message(hosts), file=sys.stderr)
            return 2
    except OSError as error:
        doors.close()
        print(f"kovan-app: port {args.port} cannot be opened: {error.strerror or error}", file=sys.stderr)
        return 2
    write_endpoint()
    handler.machines.file = Path(args.machines).expanduser().absolute() if args.machines else None
    if handler.machines.file and not handler.machines.names():
        print(f"kovan-app: {handler.machines.file} names no computer that can be introduced", file=sys.stderr, flush=True)
    machines.put_program(state, Path(sys.argv[0]).absolute())
    handler.alerts.sender = alerts.Sender(args.alerts and Path(args.alerts).expanduser().absolute())
    open_desk(handler)
    for host in hosts:
        print(f"kovan-app: serving https://{host}:{doors.port} (certificate SHA-256 {pin})" if host in doors.hosts()
              else f"kovan-app: {host} is not an address of this computer now; "
                   + ("start serve again when it is" if is_home(host) else "it opens when it is"), flush=True)
    for line in behind_a_wall(hosts, doors.port):
        print(f"kovan-app: {line}", flush=True)
    if name != wanted:
        print(f"kovan-app: the name is shortened to \"{name}\" so that the pairing QR can hold it", flush=True)
    if missing := without_core(kovan.program):
        print(f"kovan-app: {missing}", file=sys.stderr, flush=True)
    if kovan.empty():
        print("kovan-app: KOVAN has no session yet. A phone can start the first agent, or type `kovan start`", flush=True)
    print("kovan-app: run `kovan-app pair` in another terminal to add a phone; Ctrl-C stops", flush=True)
    try:
        doors.serve_until(threading.Event())
    except KeyboardInterrupt:
        pass
    finally:
        doors.close()
        handler.desk.close()
        handler.tasks.close()
        handler.happened.close()
        handler.projects.close()
        handler.alerts.close()
        handler.listening.close()
        machines.take_program(state)
    return 0


def wait_for_room(symbol: QR, below: list[str]) -> None:
    """The code is drawn only where all of it can be seen: a new terminal window has 24 lines, the code needs more, and a camera
    reads nothing of a half. The window is the person's own, so nobody changes it from here."""
    drawn, said = symbol.terminal().split("\n"), None
    width = symbol.size + 8
    while True:
        try:
            now = os.get_terminal_size(sys.stdout.fileno())
        except (OSError, ValueError):
            return   # a pipe or a file
        if not now.columns or not now.lines:
            return   # it does not say how large it is
        # What stands below the code breaks into more lines in a narrow window, and the cursor takes one.
        height = len(drawn) + sum(-(-len(line) // max(now.columns, width)) for line in below) + 1
        if now.columns >= width and now.lines >= height:
            if said:
                print("\n", flush=True)
            return
        if said is None:
            print(f"kovan-app: this window is too small for the code. Make it {width} wide and {height} high: the code appears by itself.\n"
                  "Or have it as a picture: kovan-app pair --png code.png", flush=True)
        if now != said:
            print(f"\r\x1b[KNow {now.columns} x {now.lines}", end="", flush=True)
            said = now
        time.sleep(0.2)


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
    try:   # endpoint.json stays when a server ends
        OneServer(state).leave()
        print("kovan-app: no server is running. Start `kovan-app serve` in another window and leave it open", file=sys.stderr)
        return 2
    except RuntimeError:
        pass   # it runs
    endpoint["name"] = fit_name(endpoint)   # an endpoint written by an older serve may hold a longer name
    store = Store(state)
    code = store.make_code()
    try:   # from before the code is stored to the end, Ctrl-C closes it
        symbol = QR(pairing_link(endpoint, code).encode("utf-8"))

        def below(minutes: int) -> list[str]:
            return [f"Scan it with Hive-Z (Kovan-Z in Turkish). Valid once, for {minutes} minutes. Server: {endpoint['name']} "
                    f"https://{endpoint['host']}:{endpoint['port']}",
                    f"Certificate SHA-256: {endpoint['fingerprint']}", *behind_a_wall([endpoint["host"]], endpoint["port"]),
                    "Waiting for the phone... (Ctrl-C cancels)"]
        if not args.png:
            wait_for_room(symbol, below(5))
        code, expires = store.new_code(code)   # its minutes begin when it can be seen
        if args.png:
            _write_private(Path(args.png), "")
            Path(args.png).write_bytes(symbol.png())
            print(f"kovan-app: QR written to {args.png}")
        else:
            print(symbol.terminal())
        print("\n".join(below(max(1, round((expires - time.time() * 1000) / 60000)))), flush=True)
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
                reply = input(f"Allow \"{name}\" to {'read and type' if pending['types'] else 'pair with this computer'}? [y/N] ").strip().lower()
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


TRIAL = {
    trial.HOLDS: "it works. \"Send now\" is open for this version on this computer.",
    trial.FAILS: "it does not work with this version. Messages go by Enter while she rests, and \"Send now\" stays off.",
    trial.UNKNOWN: "no result. Nothing has changed; try again when the computer has less to do.",
}
KEY = {
    keys.TRIED: "a message goes by her own key for \"send now\", which answers no question. A phone can also write to her while she works.",
    keys.LEARNED: "a message goes by her own key for \"send now\": this computer has tried it. While she works, it waits; "
                  "kovan-app check --try can open \"Send now\".",
    keys.NEW: "nobody has tried her own key for \"send now\" with this version yet. The next message to one who rests tries it. "
              "\"Send now\" is off; kovan-app check --try can open it.",
    keys.ENTER: "a message goes by Enter, and only while she rests. A question that opens in that very moment would take it for a Yes.",
}


def try_keys(versions: dict[str, int], its: keys.Keys, kovan: str | None) -> int:
    """Each version that runs here and that nobody has tried, on an agent of its own. 0 when the key holds with all of them."""
    new = [v for v in versions if its.of_version(v) != keys.TRIED]
    if talk.own_keys():
        print("You have keys of your own for it, in ~/.claude/keybindings.json, so kovan-app does not press it. Nothing was tried.")
        return 1
    try:
        program = Kovan.find(kovan)
    except KovanError as error:
        print(f"Nothing was tried: {error}", file=sys.stderr)
        return 1
    core = core_path(program)
    if not os.access(core, os.X_OK):
        print(f"Nothing was tried: the terminal of KOVAN is not at {core}. If {program} is a script that starts KOVAN, name the program itself: "
              "kovan-app check --try --kovan /path/to/bin/kovan", file=sys.stderr)
        return 1
    if not new:
        print("Nothing to try: " + ("the key is known for every Claude Code that runs here." if versions else "no Claude Code runs here now."))
        return 0
    all_hold = True
    for version in new:
        print(f"Claude Code {version}: trying her key for \"send now\" on an agent of its own, without your account and without the net. "
              "It takes about five minutes, ten at most.", flush=True)
        claude = program_of(versions[version])
        if claude is None or trial.version(claude) != version:
            result = trial.Result(trial.UNKNOWN, "her program is not found")
        else:
            result = trial.run(claude, str(core))
        try:
            its.tried(version, result.result)
        except OSError as error:
            result = trial.Result(trial.UNKNOWN, f"what was found cannot be written down: {error}")
        all_hold = all_hold and result.result == trial.HOLDS
        print(f"Claude Code {version}: {TRIAL[result.result]}" + (f" ({result.why})" if result.why else ""))
        if result.met:
            print(f"  The key met {result.met} open questions, {result.early} of them in their first moment, and allowed "
                  f"{'one' if result.result == trial.FAILS else 'none'}. "
                  f"Enter met {result.enter} and allowed {result.allowed}.")
    return 0 if all_hold else 1


def cmd_check(args, state: Path) -> int:
    """By which key a message goes to each Claude Code that runs here."""
    versions, its = keys.running(), keys.Keys(state, Store(state).clock)
    if args.a_trial:
        return try_keys(versions, its, args.kovan)
    if not versions:
        print("No Claude Code runs here now.")
    for version in versions:
        print(f"Claude Code {version}: {KEY[its.of_version(version)]}")
    if versions and talk.own_keys():
        print("You have keys of your own for it, in ~/.claude/keybindings.json.")
    return 0


def cmd_devices(args, state: Path) -> int:
    devices = Store(state).devices()
    rows, ways = {}, {}
    try:   # who only looks may stand before a folder that takes nothing new
        its = passes(state)
        rows, ways = {d["id"]: its.of(d["id"]) for d in devices}, its.alerts.ways_of_phones()
    except OSError:
        print("kovan-app: whose alerts go by way of whom cannot be read now", file=sys.stderr)
    devices = [{**d, "passes_for": [{k: v for k, v in one.items() if k not in ("phone", "mine")} for one in rows.get(d["id"], [])],
                "alerts_by": {k: ways[d["id"]][k] for k in ("name", "fingerprint")} if d["id"] in ways else None} for d in devices]
    if args.json:
        print(json.dumps(devices))
        return 0
    if not devices:
        print("No paired phones.")
    for d in devices:
        seen = time.strftime("%Y-%m-%d %H:%M", time.localtime(d["last_seen_ms"] / 1000)) if d["last_seen_ms"] else "never"
        paired = time.strftime("%Y-%m-%d %H:%M", time.localtime(d["paired_ms"] / 1000))
        by = d.get("introduced_by")
        print(f"{d['id']}  {d['name']}  paired {paired}  last seen {seen}" + (f"  introduced by {by['name']} ({in_fours(by['fingerprint'])})" if by else ""))
        if its := d.get("listens"):
            at = {k: time.strftime("%Y-%m-%d %H:%M", time.localtime(its[k] / 1000)) if its[k] else "never" for k in its}
            print(f"    listens since {at['since_ms']}, also while it is locked, whether somebody waits; last heard {at['heard_ms']}  (end that alone: kovan-app revoke --listening {d['id']})")
        for one in d["passes_for"]:
            print(f"    passes alerts on for {one['name']} ({in_fours(one['for'])}), last {moment_of(one['used_ms'])}. To end it: kovan-app passing end {one['id']}")
        if d["alerts_by"]:
            print(f"    its alerts go by way of {d['alerts_by']['name']} ({in_fours(d['alerts_by']['fingerprint'])})")
    return 0


def moment_of(ms: int | None) -> str:
    return time.strftime("%Y-%m-%d %H:%M", time.localtime(ms / 1000)) if ms else "never"


def passes(state: Path) -> passing.Passing:
    store = Store(state)
    return passing.Passing(store.dir, store.clock, store, alerts.Alerts(store.dir, store.clock, None, store, None))


def cmd_passing(args, state: Path) -> int:
    its = passes(state)
    if args.word == "end":
        if not args.id or not passing.ROW.fullmatch(args.id) or not its.end_by_hand(args.id):
            print("kovan-app: nothing is passed on under this id: see kovan-app devices", file=sys.stderr)
            return 1
        print(f"kovan-app: ended {args.id}")
        return 0
    if args.word == "off":
        its.off.touch(mode=0o600)
        its.alerts.forget_ways()
    elif args.word == "on":
        its.off.unlink(missing_ok=True)
    print("kovan-app: this computer passes no alerts on for others, and hands none of its own to another one." if its.off.exists()
          else "kovan-app: a phone may let the alerts of a computer without a key of its own go by way of one that has it. kovan-app devices says for whom.")
    return 0


def cmd_board(args, state: Path) -> int:
    good, said = board.Board(state).report(Store(state).devices())
    print("\n".join(said))
    return 0 if good else 1


def in_fours(fingerprint: str) -> str:
    """The beginning, as the phone shows it. A help for the eye and no proof."""
    return " ".join(fingerprint[at:at + 4] for at in range(0, 16, 4))


def cmd_revoke(args, state: Path) -> int:
    store = Store(state)
    if sum((args.device_id is not None, args.introduced_by is not None, args.introduced)) != 1:
        print("kovan-app: name one phone, or --introduced-by a computer, or --introduced for all that no person here has confirmed", file=sys.stderr)
        return 2
    if args.listening:
        if args.device_id is None:
            print("kovan-app: --listening goes with one phone: kovan-app revoke --listening DEVICE_ID", file=sys.stderr)
            return 2
        if store.listen(args.device_id, None) is None:
            print(f"kovan-app: no paired phone {args.device_id}", file=sys.stderr)
            return 1
        print(f"kovan-app: {args.device_id} listens no more; it stays paired")
        return 0
    if args.introduced:
        found = [d["id"] for d in store.devices() if d.get("introduced_by")]
        if not found:
            print("kovan-app: no phone here was introduced by another computer")
        return max([revoke_one(store, state, id) for id in found], default=0)
    if args.introduced_by is not None:
        found = [d["id"] for d in store.devices() if args.introduced_by in d.get("introduced_by", {}).values()]
        if not found:
            print(f"kovan-app: no phone here was introduced by {args.introduced_by}", file=sys.stderr)
        return max([revoke_one(store, state, id) for id in found], default=1)
    return revoke_one(store, state, args.device_id)


def revoke_one(store: Store, state: Path, id: str) -> int:
    if store.revoke(id):
        for name in ("said", "answered", "stopped", "closed"):
            say.Said(store.dir, store.clock, name).forget(id)   # after the phone is out: nothing new can come
        files.Files(store.dir, store.clock).forget_phone(id)
        keeping.forget_phone(store.dir, store.clock, id)
        tasks.forget_phone(store.dir, store.clock, id)
        if not store.devices():   # nobody is left who could look at them
            given.Given(store.dir, store.clock).clear()
        alerts.Alerts(store.dir, store.clock, None, store, None).forget(id)
        passes(state).drop(lambda _, one: one["phone"] == id)
        print(f"kovan-app: revoked {id}")
        for name in machines.stands_at(state, id):
            print(f"kovan-app: this computer has introduced it to {name}; it may stand there. On {name}: kovan-app devices, then kovan-app revoke ID")
        return 0
    print(f"kovan-app: no paired phone {id}", file=sys.stderr)
    return 1


def cmd_introduce(args, state: Path) -> int:
    """Called over SSH by another computer that knows this one. It speaks to a program and not to a person."""
    said = machines.answer(state, sys.stdin.buffer.read(machines.ANSWER_MAX), lambda: listening(state))
    if said is None:
        print("kovan-app: this is for another kovan-app and not for a person: see docs/contract-v2.md", file=sys.stderr)
        return 2
    print(said, flush=True)
    return 0


def listening(state: Path) -> dict | None:
    """Where the running host can be reached, or None when none runs."""
    try:
        endpoint = json.loads((state / "endpoint.json").read_text(encoding="utf-8"))
        OneServer(state).leave()
        return None
    except RuntimeError:
        return {**endpoint, "name": fit_name(endpoint)}
    except (OSError, ValueError):
        return None


def cmd_introductions(args, state: Path) -> int:
    off = private_dir(state) / machines.OFF
    if args.word == "off":
        off.touch(mode=0o600)
    elif args.word == "on":
        off.unlink(missing_ok=True)
    print("kovan-app: no computer can introduce a phone here. Whoever can enter this computer by SSH could switch it on again." if off.exists()
          else "kovan-app: a computer that can enter this one by SSH, with your account, can introduce a phone here.")
    return 0


def runtime_problem(version_info=sys.version_info, openssl_version: str = ssl.OPENSSL_VERSION) -> str | None:
    """Why this Python cannot serve phones, or None. LibreSSL (macOS /usr/bin/python3) and Python < 3.11 start,
    but every phone then fails the TLS handshake. The checkout launcher checks the same before importing."""
    if tuple(version_info[:2]) < (3, 11) or openssl_version.startswith("LibreSSL"):
        return (f"needs Python 3.11+ built with OpenSSL; this is Python {'.'.join(map(str, version_info[:3]))} "
                f"with {openssl_version}")
    return None


# Where Homebrew and the system keep the name that stays.
PYTHONS = ("/opt/homebrew/bin", "/usr/local/bin", "/home/linuxbrew/.linuxbrew/bin", "/usr/bin")


def lasting_python() -> str:
    """The name of this Python that is still there after an update. Homebrew starts it as .../python@3.14/bin/python3.14, and takes that
    away one day; a setting that a person has written down would then name a program that is gone. `python3` in the same place stays. Only
    when it is this very program now: another one may be too old, and one of a virtual environment stands for itself. PATH is not asked:
    a project can have a folder of its own on it, and what lies there changes with the next pull."""
    if sys.prefix == sys.base_prefix:
        for folder in PYTHONS:
            if os.path.realpath(f"{folder}/python3") == os.path.realpath(sys.executable):
                return f"{folder}/python3"
    return sys.executable


def cmd_hook(args, state: Path) -> int:
    if not args.show:
        return ask.hook(state)
    program = Path(sys.argv[0]).resolve()
    command = [lasting_python(), *([] if program.suffix else ["-B"]), str(program), "--state-dir", str(state), "hook", "claude"]
    print(json.dumps(ask.settings(shlex.join(command)), indent=2))
    print("Add this to ~/.claude/settings.json yourself, beside what stands there. A new session of Claude Code uses it. Then "
          "a phone that may type can answer her questions once: yes or no. Without it she asks at the computer only.",
          file=sys.stderr)
    return 0


def cmd_give(args, state: Path) -> int:
    if args.agent:
        program = Path(sys.argv[0]).resolve()
        its = shlex.join([lasting_python(), *([] if program.suffix else ["-B"]), str(program)])   # her shell may find an older Python first
        print("When I ask for a file on my phone, or write from Hive-Z and the result is a file, give it to me with "
              f"`{its} give FILE`. It takes PDF, PNG, JPEG and plain text. Give only what I have asked for.")
        print("Add this to ~/.claude/CLAUDE.md yourself. A new session of Claude Code knows it then.", file=sys.stderr)
        return 0
    if not args.files:
        print("kovan-app: which file?", file=sys.stderr)
        return 2
    return given.give(state, args.files, state / ask.SOCKET)


def main(argv=None) -> int:
    problem = runtime_problem()
    if problem:
        print(f"kovan-app: {problem}", file=sys.stderr)
        return 2
    parser = argparse.ArgumentParser(prog="kovan-app", description=__doc__.splitlines()[0])
    parser.add_argument("--state-dir", default=None)
    parser.add_argument("--version", action="version", version=f"kovan-app {VERSION}")
    sub = parser.add_subparsers(dest="command", required=True, metavar="COMMAND")
    serve = sub.add_parser("serve", help="the server that your phones talk to; leave its window open")
    serve.add_argument("--host", action="append", metavar="IP|lan",
                       help="an address to answer on; more than one is good: --host lan --host 100.x.y.z")
    serve.add_argument("--port", type=int, default=DEFAULT_PORT, help=f"another port than {DEFAULT_PORT}")
    serve.add_argument("--kovan", metavar="PROGRAM", help="where kovan is, when your PATH does not lead there")
    serve.add_argument("--name", help="what the phone calls this computer, in place of its own name")
    serve.add_argument("--alerts", metavar="FILE", help="your own key of Apple's push service: FILE names it (docs/contract-v2.md, An alert)")
    serve.add_argument("--machines", metavar="FILE", help="the file of `kovan machines`: computers that this one may introduce to a phone")
    route = serve.add_mutually_exclusive_group()
    route.add_argument("-L", dest="server", metavar="NAME", help="the name of the KOVAN server that your sessions use, usually kovan")
    route.add_argument("-S", dest="socket", metavar="SOCKET", help="or its socket, with the whole path")
    pair = sub.add_parser("pair", help="show the code that a new phone scans")
    pair.add_argument("--png", metavar="FILE", help="the code as a picture; take it away afterwards")
    devices = sub.add_parser("devices", help="list the paired phones, each with its ID")
    devices.add_argument("--json", action="store_true", help="for a program")
    check = sub.add_parser("check", help="by which key a message reaches your agents")
    check.add_argument("--try", action="store_true", dest="a_trial", help="try a version of Claude Code that nobody has tried, on an agent of its own")
    check.add_argument("--kovan", metavar="PATH", help="the kovan program, when it is not on PATH")
    revoke = sub.add_parser("revoke", help="cut a phone off, at once")
    revoke.add_argument("device_id", nargs="?", metavar="DEVICE_ID", help="as devices shows it")
    revoke.add_argument("--listening", action="store_true", help="the phone stays paired and hears no more, while it is locked, whether somebody waits")
    revoke.add_argument("--introduced-by", metavar="NAME", help="all phones that a computer which calls itself so has introduced")
    revoke.add_argument("--introduced", action="store_true", help="all phones that no person has confirmed here, whoever brought them")
    hook = sub.add_parser("hook", help="the setting that brings the questions of Claude Code to the phone")
    hook.add_argument("agent", choices=["claude"])
    hook.add_argument("--print", action="store_true", dest="show", help="show the setting; nothing is changed")
    give = sub.add_parser("give", help="put a file into an agent's talk on the phone")
    give.add_argument("files", nargs="*", metavar="FILE")
    give.add_argument("--print", choices=["claude"], dest="agent", help="show the lines that teach it to an agent")
    introductions = sub.add_parser("introductions", help="whether another computer of yours may introduce a phone here")
    introductions.add_argument("word", nargs="?", choices=["on", "off"])
    passes_on = sub.add_parser("passing", help="whether alerts of one computer may go by way of another one")
    passes_on.add_argument("word", nargs="?", choices=["on", "off", "end"])
    passes_on.add_argument("id", nargs="?")
    sub.add_parser("board", help="the lists that you show on a phone (docs/contract-v2.md, A board and a feed)")
    sub.add_parser("introduce", help="for another kovan-app, over SSH; not for you")
    args = parser.parse_args(argv)
    try:
        state = private_dir(Path(args.state_dir) if args.state_dir else default_state_dir())
    except PermissionError as error:
        print(f"kovan-app: {error}", file=sys.stderr)
        return 2
    return {"serve": cmd_serve, "pair": cmd_pair, "devices": cmd_devices, "board": cmd_board, "revoke": cmd_revoke, "hook": cmd_hook,
            "give": cmd_give, "check": cmd_check, "introduce": cmd_introduce, "introductions": cmd_introductions, "passing": cmd_passing}[args.command](
        args, state)


if __name__ == "__main__":
    sys.exit(main())
