"""A second computer, introduced to a phone by the first one, which can enter it by SSH.

The first computer brings what the QR code of the second would have shown, and nothing else; the phone pairs with the second one
by itself. No word of the phone stands in the command: it names a computer by the name that the owner gave it, and what runs
there is one fixed program, which the running kovan-app of that computer has put into its own folder."""

from __future__ import annotations

import contextlib
import hashlib
import ipaddress
import json
import os
import re
import secrets
import select
import shlex
import shutil
import signal
import subprocess
import sys
import threading
import time
from pathlib import Path

from .alerts import private
from .store import Store, clean_name

NAME = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_-]{0,47}")
WAY = re.compile(r"(?:[A-Za-z0-9][A-Za-z0-9._-]*@)?[A-Za-z0-9][A-Za-z0-9._-]*")
PROGRAM = ".local/state/kovan-app/introduce"   # below the home there; ssh begins in it
FILE_MAX, ANSWER_MAX, MOST = 65_536, 16_384, 16
WAIT_S = 12.0
AGAIN_S = 60.0          # so long the same wish gets the same answer
# As its owner would, but nobody is there to answer: no question, no new host key, and nothing of this computer is lent.
SSH = ("-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes", "-o", "ConnectTimeout=8", "-o", "ServerAliveInterval=3",
       "-o", "ServerAliveCountMax=2", "-o", "ForwardAgent=no", "-o", "ForwardX11=no", "-o", "ClearAllForwardings=yes",
       "-o", "PermitLocalCommand=no", "-o", "UpdateHostKeys=no", "-o", "RemoteCommand=none", "-o", "ControlMaster=no", "-o", "RequestTTY=no", "-o", "LogLevel=ERROR")
LABEL = "kovan-app-introduce-1"
# Where a phone looks for a computer: its own network at home, and Tailscale's.
OURS = tuple(ipaddress.IPv4Network(net) for net in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10"))
OFF = "introductions.off"


class NotIntroduced(Exception):
    """args: `why`."""


class Busy(Exception):
    pass


# The first computer

def named(file: Path) -> dict[str, str]:
    """{name: how ssh reaches it} out of the file of `kovan machines`. ValueError says what is wrong with it. An introduced phone
    can type there and sees every session, so a row counts only where the owner has said that for themselves: `input = true`, and no
    `operator`, which is a grant for some sessions. Every other row is there to be watched."""
    with os.fdopen(private(file), "rb") as its:
        text = its.read(FILE_MAX + 1)
    if len(text) > FILE_MAX:
        raise ValueError("it is too long")
    import tomllib  # an old Python has to come as far as our word about it
    try:
        rows = tomllib.loads(text.decode()).get("machine", [])
    except (UnicodeDecodeError, tomllib.TOMLDecodeError):
        raise ValueError("it is no TOML") from None
    found: dict[str, str] = {}
    seen: set[str] = set()
    for row in rows if isinstance(rows, list) else []:
        name, way = (row.get("name"), row.get("ssh")) if isinstance(row, dict) else (None, None)
        if way is None:
            continue   # this computer itself, or another server on it
        if not isinstance(name, str) or not NAME.fullmatch(name) or not isinstance(way, str) or not WAY.fullmatch(way):
            raise ValueError("a machine has a name or an ssh that cannot be used")
        if name.lower() in seen:
            raise ValueError("a name stands there twice")
        seen.add(name.lower())
        if row.get("input") is True and row.get("operator", False) is False:
            found[name] = way
    if len(found) > MOST:
        raise ValueError(f"there are more than {MOST}")
    return found


def proof(word: str) -> str:
    """What only a kovan-app makes of the word: a program that gives back what it hears is none."""
    return hashlib.sha256(f"{LABEL}\n{word}".encode()).hexdigest()


def card(said: bytes, word: str) -> dict:
    """The answer of the second computer: the one line that begins with the proof, whatever else its shell prints. It is read as
    strictly as a phone reads a QR code."""
    begin = proof(word).encode() + b" "
    try:
        its = json.loads(next(line for line in said.split(b"\n") if line.startswith(begin))[len(begin):])
        if its.get("why") == "off":
            raise NotIntroduced("off")
        host, port, print_, code, name = its["host"], its["port"], its["fingerprint"], its["code"], its["name"]
        address = ipaddress.IPv4Address(host) if isinstance(host, str) else None
        if address is None or not any(address in net for net in OURS) or type(port) is not int or not 0 < port < 65_536 \
                or not re.fullmatch(r"[0-9a-f]{64}", print_) or not re.fullmatch(r"[A-Za-z0-9_-]{43}", code) or not isinstance(name, str):
            raise ValueError
    except (ValueError, KeyError, TypeError, AttributeError, StopIteration, RecursionError):
        raise NotIntroduced("no_host") from None
    return {"host": str(address), "port": port, "fingerprint": print_, "code": code, "name": clean_name(name)}


class Machines:
    """What the running host knows of other computers."""

    def __init__(self, folder: Path, clock, name: str, fingerprint: str, file: Path | None = None):
        self.book, self.clock, self.name, self.fingerprint, self.file = folder / "introduced.json", clock, name, fingerprint, file
        self.guard, self.under_way = threading.Lock(), False
        self.last: dict[tuple[str, str], tuple[float, str, dict]] = {}

    def names(self) -> list[str]:
        return list(self._named())

    def _named(self) -> dict[str, str]:
        if self.file is None:
            return {}
        try:
            return named(self.file)
        except Exception as error:   # the owner may be writing it just now
            why = error if isinstance(error, ValueError) and str(error) else "it has to be there, its owner's alone (0600), and no link"
            print(f"kovan-app: nobody can be introduced: {self.file}: {why}", file=sys.stderr, flush=True)
            return {}

    def introduce(self, phone: str, id: str, name: str) -> dict:
        now = time.monotonic()
        with self.guard:
            self.last = {key: one for key, one in self.last.items() if now - one[0] < AGAIN_S}
            if (phone, id) in self.last:
                _, before, its = self.last[phone, id]
                if before != name:
                    raise ValueError("the same id for another computer")
                return its
            if self.under_way:
                raise Busy
            self.under_way = True
        try:
            way = self._named().get(name)
            if way is None:
                raise NotIntroduced("no_name")
            its = self._ask(way)
            if its["fingerprint"] == self.fingerprint:
                raise NotIntroduced("itself")
            with self.guard:
                self.last[phone, id] = (time.monotonic(), name, its)
            self._note(phone, name)
            return its
        finally:
            self.under_way = False

    def _ask(self, way: str) -> dict:
        word = secrets.token_hex(16)
        ssh = shutil.which("ssh")
        if ssh is None:
            raise NotIntroduced("no_way")
        config = os.environ.get("KOVAN_SSH_CONFIG", "")
        line = [ssh, *(["-F", config] if config.startswith("/") else []), *SSH, "--", way, PROGRAM]
        asked = json.dumps({"v": 1, "word": word, "by": {"name": self.name, "fingerprint": self.fingerprint}}).encode() + b"\n"
        try:
            said, code = heard(line, asked)
        except (OSError, subprocess.TimeoutExpired):
            raise NotIntroduced("no_way") from None
        if code == 255:   # ssh itself
            raise NotIntroduced("no_way")
        return card(said, word)

    # For whoever takes a phone off here

    def _note(self, phone: str, name: str) -> None:
        """A line of help and no right: when `revoke` writes in the same moment, one of both notes can be lost."""
        with self.guard:
            data = notes(self.book)
            data[phone] = sorted({*data.get(phone, []), name})
            save(self.book, data)


def heard(line: list[str], asked: bytes) -> tuple[bytes, int | None]:
    """(what it said, how it ended). A computer that never stops talking is heard for so long and no longer: then None."""
    end, said = time.monotonic() + WAIT_S, b""
    program = subprocess.Popen(line, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, start_new_session=True)
    try:
        with contextlib.suppress(BrokenPipeError):
            program.stdin.write(asked)   # far less than a pipe holds
            program.stdin.close()
        while len(said) < ANSWER_MAX:
            left = end - time.monotonic()
            if left <= 0 or not select.select([program.stdout], [], [], left)[0]:
                raise subprocess.TimeoutExpired(line[0], WAIT_S)
            piece = os.read(program.stdout.fileno(), ANSWER_MAX - len(said))
            if not piece:
                return said, program.wait(max(0.1, end - time.monotonic()))
            said += piece
        return said, None
    finally:
        with contextlib.suppress(ProcessLookupError, PermissionError):
            os.killpg(program.pid, signal.SIGKILL)
        program.wait()
        program.stdout.close()


def notes(book: Path) -> dict:
    try:
        its = json.loads(book.read_text())
    except (OSError, ValueError):
        return {}
    return its if isinstance(its, dict) else {}


def save(path: Path, data: object) -> None:
    tmp = path.with_suffix(".tmp")
    with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600), "w") as file:
        json.dump(data, file)
    os.replace(tmp, path)


def stands_at(folder: Path, phone: str) -> list[str]:
    """The computers to which this one has introduced the phone. It is forgotten here with that."""
    data = notes(folder / "introduced.json")
    found = data.pop(phone, [])
    if found:
        save(folder / "introduced.json", data)
    return found


# The second computer

def put_program(state: Path, launcher: Path) -> None:
    """What the first computer calls. It is there only while the host runs."""
    program = state / "introduce"
    text = f"#!/bin/sh\nexec {shlex.join([sys.executable, '-B', str(launcher), '--state-dir', str(state), 'introduce'])}\n"
    tmp = state / ".introduce.tmp"
    with os.fdopen(os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o700), "w") as file:
        file.write(text)
    os.replace(tmp, program)


def take_program(state: Path) -> None:
    with contextlib.suppress(FileNotFoundError):
        (state / "introduce").unlink()


def answer(state: Path, asked: bytes, runs) -> str | None:
    """The line that the first computer hears. None: no kovan-app has asked. `runs` gives where the host listens."""
    try:
        its = json.loads(asked)
        word, name, print_ = its["word"], its["by"]["name"], its["by"]["fingerprint"]
        if its["v"] != 1 or not re.fullmatch(r"[0-9a-f]{32}", word) or not re.fullmatch(r"[0-9a-f]{64}", print_):
            return None
    except (ValueError, KeyError, TypeError):
        return None
    if (state / OFF).exists():
        return f'{proof(word)} {json.dumps({"why": "off"})}'
    endpoint = runs()
    if endpoint is None:
        return f'{proof(word)} {json.dumps({"why": "no_host"})}'
    code, _ = Store(state).new_code(by={"name": clean_name(name), "fingerprint": print_})
    return f'{proof(word)} {json.dumps({"code": code, **{k: endpoint[k] for k in ("host", "port", "fingerprint", "name")}})}'
