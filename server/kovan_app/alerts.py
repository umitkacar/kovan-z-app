"""An alert for a phone that sleeps: an agent has waited for a while, and nobody has answered.

This computer tells Apple's push service, and that wakes the phone. One that has no key for it hands the sealed alert to
another computer of the same person that has one (way.py, passing.py). What it is about is sealed for the phone, so Apple can
read a number and no word of it. The key of the push service belongs to the owner, who names a file for it. An alert proves
nothing and permits nothing: an answer comes back as any other, signed."""

from __future__ import annotations

import base64
import contextlib
import fcntl
import hashlib
import json
import os
import re
import secrets
import shutil
import stat
import subprocess
import sys
import threading
import time
from pathlib import Path

from . import tls, way
from .seal import seal
from .signed import raw
from .waiting import Waiting

APPLE = "https://api.push.apple.com"   # the one address; a test puts its own stand-in here
AUTHORITY: str | None = None           # and the certificate of that stand-in
CURLS = ("/usr/bin/curl", "/opt/homebrew/bin/curl", "/usr/local/bin/curl")
SEND_S = 10
TOKEN_S = 3_000          # Apple wants another one after 20 to 60 minutes
WAITED_S = 10.0          # nobody has answered for so long
AN_HOUR = 20             # alerts for one phone
STOPS = 6                # so many of them may say that somebody has stopped: a loop that fails must not use up the place of a question
PACE_S = 2.0
AGAIN_S = 30.0           # after Apple was not reached, or was too busy
ASKED_S = 60.0           # so long the good word of another computer counts
BAD_S = 5.0              # and a bad one: the person may be waking it just now
TRY_S = 10.0
COME_MS = 15_000         # a phone that is in use asks again within this time
SILENT_MS = 14 * 86_400_000   # a phone that has asked for nothing for so long gets no more
SIZE = 2_048             # each text is filled up to this, so its length says nothing
KEEP_S = 3_600           # so long Apple keeps one for a phone that is off
PURPOSE = "kovan-app-alert-1"
ADDRESS = re.compile(r"(?:[0-9a-f]{2}){32,100}")
APP = re.compile(r"[A-Za-z0-9][A-Za-z0-9.-]{0,154}")
SIGNS = re.compile(r"[A-Z0-9]{10}")


class NotReady(Exception):
    """args: the `why` of the state."""


class Unfit(Exception):
    """The owner's file, or the key's own, is not as it has to be."""


def base64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode()


def private(path: Path) -> int:
    """The open file, when it is its owner's alone and no link."""
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC | os.O_NONBLOCK)
    its = os.fstat(fd)
    if not stat.S_ISREG(its.st_mode) or its.st_uid != os.getuid() or its.st_mode & 0o077:
        os.close(fd)
        raise Unfit
    return fd


def raw_signature(der: bytes) -> bytes:
    """r and s, 32 bytes each, out of what openssl writes."""
    if len(der) < 8 or der[0] != 0x30 or der[1] != len(der) - 2:
        raise ValueError("no signature")
    out, at = b"", 2
    for _ in range(2):
        if der[at] != 2:
            raise ValueError("no signature")
        number = int.from_bytes(der[at + 2:at + 2 + der[at + 1]], "big")
        if number.bit_length() > 256:
            raise ValueError("not a signature of P-256")
        out, at = out + number.to_bytes(32, "big"), at + 2 + der[at + 1]
    return out


class Sender:
    """The way to Apple. `why` says why there is none (any more)."""

    def __init__(self, file: Path | None = None, clock=time.time):
        self.file, self.clock, self.why = file, clock, "no_key"
        self.guard = threading.Lock()
        self.made = -1e18
        self.word = ""
        self.app = self.team = self.key_id = ""
        self.curl = next((c for c in (*CURLS, shutil.which("curl") or "") if c and os.access(c, os.X_OK)), None)
        if file is None:
            return
        try:
            self._read()
            self.token()
        except (OSError, ValueError, Unfit, subprocess.SubprocessError, RuntimeError):
            print(f"kovan-app: no alerts: {file} or the key that it names is not as it has to be (the owner's alone, 0600, in a "
                  "folder 0700, no link)", file=sys.stderr, flush=True)
            return
        self.why = None if self._speaks_http2() else "no_way"

    def _read(self) -> None:
        place = os.lstat(self.file.parent)
        if not stat.S_ISDIR(place.st_mode) or place.st_uid != os.getuid() or place.st_mode & 0o077:
            raise Unfit
        with os.fdopen(private(self.file), "rb") as its:
            said = json.loads(its.read(4_096))
        if not isinstance(said, dict):
            raise Unfit
        name, self.key_id, self.team, self.app = (said.get(n) for n in ("key", "key_id", "team", "app"))
        if not all(isinstance(v, str) for v in (name, self.key_id, self.team, self.app)) or not APP.fullmatch(self.app) \
                or not SIGNS.fullmatch(self.key_id) or not SIGNS.fullmatch(self.team) or name in ("", ".", "..") or "/" in name:
            raise Unfit
        self.key = self.file.parent / name

    def _speaks_http2(self) -> bool:
        """Apple takes nothing else."""
        with contextlib.suppress(OSError, subprocess.SubprocessError):
            said = subprocess.run([self.curl or "curl", "-q", "--version"], capture_output=True, text=True, timeout=10, env={}).stdout
            return bool(re.search(r"^Features:.*\bHTTP2\b", said, re.M))
        return False

    def token(self) -> str:
        """The word that names the owner to Apple. openssl reads the key from the open file: its bytes are never here, and its
        name stands in no list of processes."""
        with self.guard:
            now = self.clock()
            if not 0 <= now - self.made < TOKEN_S:
                text = ".".join(base64url(json.dumps(part, separators=(",", ":")).encode())
                                for part in ({"alg": "ES256", "kid": self.key_id}, {"iss": self.team, "iat": int(now)}))
                fd = private(self.key)
                try:
                    done = subprocess.run([tls.openssl(), "dgst", "-sha256", "-sign", f"/dev/fd/{fd}"], input=text.encode(),
                                          capture_output=True, pass_fds=[fd], timeout=10, check=True)
                finally:
                    os.close(fd)
                self.word, self.made = f"{text}.{base64url(raw_signature(done.stdout))}", now
            return self.word

    def send(self, address: str, payload: dict, place: str, quiet: bool = False) -> str | None:
        """None: Apple has it. Else `address` (it does not know this one any more), `refused` (the key), `later` or `no_way`.
        curl gets all of it through a pipe, and nothing of the owner's settings."""
        if self.why == "refused":
            return self.why
        for fresh in (True, False):
            try:
                status, reason = self._post(address, payload, place, quiet)
            except (OSError, ValueError, Unfit, subprocess.SubprocessError, RuntimeError):
                status, reason = 0, ""
            if (status, reason) != (403, "ExpiredProviderToken") or not fresh:
                break
            self.made = -1e18
        if status == 200:
            self._now(None)
            return None
        if status == 410 or reason in ("BadDeviceToken", "DeviceTokenNotForTopic"):
            return "address"
        if status == 403 or reason in ("TopicDisallowed", "BadTopic"):
            self._now("refused")
            print(f"kovan-app: no more alerts: Apple does not take the key that {self.file} names", file=sys.stderr, flush=True)
            return "refused"
        if status:
            return "later"
        self._now("no_way")
        return "no_way"

    def _now(self, why: str | None) -> None:
        """What the pages say. A refusal of the key stays until the host starts anew: an answer to an alert that was still on its
        way says nothing against it."""
        with self.guard:
            if self.why != "refused":
                self.why = why

    def _post(self, address: str, payload: dict, place: str, quiet: bool) -> tuple[int, str]:
        def quoted(text: str) -> str:
            return '"' + text.replace("\\", "\\\\").replace('"', '\\"') + '"'
        lines = [f"url = {quoted(f'{APPLE}/3/device/{address}')}", "http2", 'proto = "=https"', "silent", f"max-time = {SEND_S}",
                 f"data-binary = {quoted(json.dumps(payload, separators=(',', ':')))}", 'write-out = "\\n%{http_code}"']
        lines += [f"header = {quoted(f'{name}: {value}')}" for name, value in (
            ("authorization", f"bearer {self.token()}"), ("apns-topic", self.app), ("apns-push-type", "alert"),
            ("apns-priority", "5" if quiet else "10"), ("apns-expiration", str(int(self.clock()) + KEEP_S)),
            ("apns-collapse-id", place), ("content-type", "application/json"))]
        if AUTHORITY:
            lines.append(f"cacert = {quoted(AUTHORITY)}")
        done = subprocess.run([self.curl or "curl", "-q", "-K", "-"], input="\n".join(lines).encode(), capture_output=True,
                              timeout=SEND_S + 5, env={})
        said, _, status = done.stdout.rpartition(b"\n")
        reason = ""
        with contextlib.suppress(ValueError, AttributeError):
            reason = str(json.loads(said).get("reason", ""))
        return int(status or 0), reason


@contextlib.contextmanager
def opened(path: Path, lock: Path):
    """What stands in a file of the state, for one program at a time. It is written anew when it has changed."""
    fd = os.open(lock, os.O_RDWR | os.O_CREAT, 0o600)
    try:
        fcntl.flock(fd, fcntl.LOCK_EX)
        try:
            data = json.loads(path.read_text())
        except FileNotFoundError:
            data = {}
        before = json.dumps(data)
        yield data
        if json.dumps(data) != before:
            tmp = path.with_suffix(".tmp")
            out = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
            with os.fdopen(out, "w") as file:
                json.dump(data, file)
                file.flush()
                os.fsync(out)
            os.replace(tmp, path)
    finally:
        os.close(fd)


class Alerts:
    """Who wants alerts, who waits, and who has been told."""

    def __init__(self, folder: Path, clock, kovan, store, desk):
        self.file, self.lock = folder / "alerts.json", folder / "alerts.lock"
        self.clock, self.kovan, self.store, self.desk = clock, kovan, store, desk
        self.who = Waiting(kovan, desk, lambda: WAITED_S)
        self.sender = Sender()
        self.over = threading.Event()
        self.waits: dict[str, dict] = {}          # who waits now, by a name of the moment
        self.still: dict[str, float] = {}         # who stands still since an error, and since when
        self.halt: dict | None = None             # the one alert about all of them, while it stands
        self.endings: list[dict] = []             # what is over, for phones that have not heard it yet
        self.again = 0.0                          # when the next of them is tried
        self.began = clock()                      # what ended in an error before that is old, and nobody is woken for it
        self.stops: dict[str, list[tuple[float, bool]]] = {}   # when a phone was told of it, and whether with a sound
        self.sent: dict[str, list[float]] = {}    # when a phone got its last ones
        self.pause: dict[str, float] = {}
        self.tried: dict[str, float] = {}
        # Of the alerts that go by way of another computer
        self.fingerprint, self.is_here = "", lambda host: False   # what this computer is, to itself
        self.off = folder / "passing.off"
        self.ways = way.Ways()
        self.words: dict[str, tuple[float, str | None]] = {}   # the last word of the other computer about this phone
        self.unsure: dict[tuple[str, str], tuple[tuple, str]] = {}   # what was handed over without a certain answer, and by which id
        self.others = lambda phone: 0             # how many wait at other computers, for the number on the app

    def _open(self):
        return opened(self.file, self.lock)

    def _serves(self) -> bool:
        """Whether this computer has a key that Apple takes."""
        return self.sender.why not in ("no_key", "refused")

    def _goes(self, one: dict) -> bool:
        """Whether there is a way to this phone."""
        return "slip" in one["by"] if "by" in one else "address" in one and self._serves()

    def own(self, phone: str) -> int:
        """How many wait here, for a phone that wants to hear of them. The number on the app is a help and no more: a disk that takes no
        lock must not hold back the alert of another computer."""
        try:
            with self._open() as data:
                return len(self.waits) + len(self.still) if self._goes(data.get(phone, {})) else 0
        except OSError:
            return 0

    def heard(self, since_ms: int) -> bool:
        """Whether any phone hears of something that waits since then: it gets alerts, listens, or has asked for the agents. In doubt it does."""
        if self.clock() < since_ms + COME_MS:
            return True
        try:
            # The last use is written down once a minute.
            return any((d["last_seen_ms"] or 0) > since_ms - 60_000 or d.get("listens") or self.state(d["id"], ask=False)["state"] == "on"
                       for d in self.store.devices())
        except (OSError, ValueError, KeyError):
            return True

    # What a phone asks

    def state(self, phone: str, ask: bool = True) -> dict:
        """`passes`: this computer has a key and passes on for others. `by`: the computer by whose way the alerts of this one go; it is
        asked before a phone hears that they come."""
        with self._open() as data:
            mine = data.get(phone)
        off = self.off.exists()
        more = {"passes": self._serves() and not off, "by": None}
        if mine and "by" in mine:
            why = self._word(phone, mine, ask)
            return {"state": "unavailable" if why else "on", "why": why, **more, "by": {"fingerprint": mine["by"]["fingerprint"]}}
        why = self.sender.why
        if why:
            return {"state": "unavailable", "why": "closed" if off and why == "no_key" else why, **more}
        if mine is None:
            return {"state": "off", "why": None, **more}
        return {"state": "on", "why": None, **more} if "address" in mine else {"state": "unavailable", "why": "address", **more}

    def switch_on(self, phone: str, address: object, app: object, key: object, key_id: object, by: object = None) -> dict:
        if not isinstance(address, str) or not ADDRESS.fullmatch(address) or not isinstance(app, str) or not APP.fullmatch(app) \
                or len(raw(key) or b"") != 32 or len(raw(key_id) or b"") != 16:
            raise ValueError("no address or no key")
        by = None if by is None else way.checked(by, self.fingerprint, self.is_here)
        if not self._serves() or app != self.sender.app:
            with self._open() as data:
                if by and not self.off.exists():   # the other one has the address; here it is of no use
                    data[phone] = {"key": key, "key_id": key_id, "by": by}
                elif self._serves() or "by" in data.get(phone, {}):
                    data.pop(phone, None)
            self.words.pop(phone, None)
            its = self.state(phone)
            return its if its["by"] or not self._serves() else {**its, "state": "unavailable", "why": "other_app"}
        with self._open() as data:
            # The same app, paired anew: the phone that it was before would get each alert a second time.
            for other in [p for p, one in data.items() if p != phone and one.get("address") == address]:
                del data[other]
            data[phone] = {"address": address, "key": key, "key_id": key_id}
        return self.state(phone)

    def forget(self, phone: str) -> None:
        with self._open() as data:
            data.pop(phone, None)

    def forget_ways(self) -> None:
        """The owner does not want that anything goes by another computer."""
        with self._open() as data:
            for phone in [p for p, one in data.items() if "by" in one]:
                del data[phone]

    def ways_of_phones(self) -> dict[str, dict]:
        with self._open() as data:
            return {phone: one["by"] for phone, one in data.items() if "by" in one}

    def _word(self, phone: str, mine: dict, ask: bool) -> str | None:
        """Why nothing comes by way of the other computer now. None: it comes."""
        if "slip" not in mine["by"]:
            return mine.get("why", "no_slip")
        at, why = self.words.get(phone, (-1e9, "silent"))
        if not ask or time.monotonic() - at < (BAD_S if why else ASKED_S):
            return why
        return self._told(phone, mine, {}, even=True)

    def _told(self, phone: str, mine: dict, alert: dict, even: bool = False) -> str | None:
        """One word to the other computer, and what it means here. `unheard`: it may have the alert."""
        by = mine["by"]
        try:
            why = way.why(*self.ways.tell(by, {"slip": by["slip"], **alert}, even))
        except way.Silent:
            why = "silent"
        except way.Unheard:
            why = "unheard"
        if why in ("silent", "unheard"):   # for everybody whose alerts go by it: one who takes the line and says nothing costs the most
            self.pause[by["fingerprint"]] = time.monotonic() + AGAIN_S
        else:
            self.pause.pop(by["fingerprint"], None)
        if why != "later":
            self.words[phone] = (time.monotonic(), "silent" if why == "unheard" else why)
        if why in ("address", "no_slip"):   # this slip is of no use any more. The phone brings another one
            with self._open() as data:
                if data.get(phone) == mine:
                    data[phone] = {"by": {name: by[name] for name in ("fingerprint", "name")}, "why": why}
        return why

    def _hand_over(self, phone: str, mine: dict, about: dict, place: str, quiet: bool, even: bool) -> str | None:
        """The sealed alert goes to the other computer. As long as nobody knows whether it has it, the same one keeps its id, and so it
        does not come twice. The id is not made out of the place: that of the stopped is always the same."""
        if not even and time.monotonic() < self.pause.get(mine["by"]["fingerprint"], 0):
            return "silent"
        what = (written(about), quiet)
        before, id = self.unsure.pop((phone, place), (None, ""))
        if before != what:
            id = secrets.token_hex(16)
        while len(self.unsure) >= 100:
            self.unsure.pop(next(iter(self.unsure)))
        self.unsure[phone, place] = (what, id)
        count = len(self.waits) + len(self.still)
        sealed = payload(mine, {**about, "at_ms": self.clock()}, count, quiet)["kovan"]
        why = self._told(phone, mine, {"id": id, "place": place, "count": min(count, 999), "quiet": quiet, "sealed": sealed}, even)
        if why is None:
            self.unsure.pop((phone, place), None)
        return why

    def hello(self, phone: str) -> bool:
        """One alert at once, for the page of settings. False: nobody knows whether Apple has it."""
        its = self.state(phone, ask=False)
        if its["state"] != "on" and its["why"] not in ("no_way", "silent"):
            raise NotReady(its["why"] or "off")
        now = time.monotonic()
        if now - self.tried.get(phone, -1e9) < TRY_S:
            raise NotReady("busy")
        self.tried[phone] = now
        with self._open() as data:
            mine = data.get(phone)
        if mine is None:
            raise NotReady("off")
        why = self._send(phone, mine, {"kind": "hello"}, secrets.token_hex(16), even=True)
        if why in ("refused", "address") or "by" in mine and why not in (None, "no_way", "later", "unheard"):
            raise NotReady(why)
        return why is None

    # What the host does meanwhile

    def start(self) -> None:
        threading.Thread(target=self._run, name="kovan-app-alerts", daemon=True).start()

    def close(self) -> None:
        self.over.set()

    def _run(self) -> None:
        missed = 0   # looks in a row that ended in an error
        while not self.over.wait(min(PACE_S * 2 ** min(missed, 10), AGAIN_S)):
            try:
                self.look()
                missed = 0
            except Exception as error:   # whatever it is: a dead thread would look like a quiet evening
                # A computer under load answers late now and then. The next look comes soon: somebody may be waiting by now.
                missed += 1
                print(f"kovan-app: alerts: {type(error).__name__}: {error}", file=sys.stderr, flush=True)

    def look(self) -> None:
        if not self._serves() and not self.file.exists():   # nobody has ever asked for one here
            return
        with self._open() as data:
            for phone in [p for p, one in data.items() if self._goes(one) and self.silent(p)]:
                by = data[phone].get("by")
                data[phone] = {"by": {name: by[name] for name in ("fingerprint", "name")}, "why": "no_slip"} if by else {}
            phones = {p: one for p, one in data.items() if self._goes(one)}
        if not phones:
            self.waits.clear()
            self.endings.clear()
            self.who.forget()
            self.still.clear()
            self.halt = None
            return
        now, there = time.monotonic(), self._waiting()
        stopped = {name: there.pop(name) for name in [n for n, about in there.items() if about["kind"] == "stopped"]}
        self.still = {name: self.still.get(name, now) for name in stopped}
        new = {name: about for name, about in stopped.items() if self.who.ends[name][3][1] >= self.began and now - self.still[name] >= WAITED_S}
        # First all of them, then a word about any: the number on the app is that of those who still wait.
        for gone in [self.waits.pop(name) for name in [n for n in self.waits if n not in there]]:
            self._end(gone["about"], gone["place"], gone["told"], phones, now)
        for name, about in there.items():
            its = self.waits.setdefault(name, {"place": secrets.token_hex(16), "told": set()})
            its["about"] = {k: v for k, v in about.items() if k != "question"}
            if not self.who.long(name):
                continue
            for phone in phones.keys() - its["told"]:
                last = [at for at in self.sent.get(phone, []) if now - at < 3_600]
                if len(last) >= AN_HOUR or now < self.pause.get(phone, 0):
                    continue
                why = self._send(phone, phones[phone], about, its["place"])
                if why is None:
                    its["told"].add(phone)
                    self.sent[phone] = [*last, now]
                elif why == "refused" and "by" not in phones[phone]:
                    return
                else:
                    self.pause[phone] = now + AGAIN_S
        self._tell_of_the_stopped(now, new, phones)
        self._end_what_is_left(now, phones)

    def _end(self, about: dict, place: str | None, told: set[str], phones: dict[str, dict], now: float) -> None:
        """Takes an alert away that nobody has to answer any more. `place`: None for the one about the stopped."""
        ending = {"about": {**about, "kind": "over"}, "place": place, "to": told & phones.keys(), "since": now}
        self._say_again(ending, phones)
        if ending["to"]:
            self.endings.append(ending)
            self.again = now + AGAIN_S

    def _say_again(self, ending: dict, phones: dict[str, dict]) -> None:
        for phone in sorted(ending["to"]):
            mine = phones[phone]
            if self._send(phone, mine, ending["about"], ending["place"] or place(mine), quiet=True) in (None, "off", "address"):
                ending["to"] = ending["to"] - {phone}

    def _end_what_is_left(self, now: float, phones: dict[str, dict]) -> None:
        """With the line down at the end of a question it would stand on a locked phone for ever. So it is said again for an hour, one in
        a look, and behind everything that is new: it holds up nobody who waits."""
        self.endings = [{**one, "to": one["to"] & phones.keys()} for one in self.endings if now - one["since"] < KEEP_S and one["to"] & phones.keys()]
        if not self.endings or now < self.again:
            return
        one = self.endings.pop(0)
        try:
            self._say_again(one, phones)
        except Exception as error:   # noqa: BLE001 - it is dropped, or every look would end here
            print(f"kovan-app: alerts, an end: {type(error).__name__}: {error}", file=sys.stderr, flush=True)
            return
        if one["to"]:
            self.endings.append(one)
            self.again = now + AGAIN_S

    def _tell_of_the_stopped(self, now: float, stopped: dict[str, dict], phones: dict[str, dict]) -> None:
        """One alert about all who stand still since an error: when a line breaks, everybody stops in the same minute. It makes a sound
        once, and is replaced without one while anybody of them still stands there."""
        if not stopped:
            halt, self.halt = self.halt, None
            if halt:
                self._end(halt["about"], None, set(halt["told"]), phones, now)
            return
        self.endings = [one for one in self.endings if one["place"]]   # the new alert lies at the same place as the old one
        halt = self.halt = self.halt or {"told": {}}
        halt["about"] = next(iter(stopped.values()))
        about = halt["about"] if len(stopped) == 1 else {"kind": "stopped", "count": len(stopped)}
        for phone in phones:
            last = [at for at in self.sent.get(phone, []) if now - at < 3_600]
            stops = [one for one in self.stops.get(phone, []) if now - one[0] < 3_600]
            sound = phone not in halt["told"] and len(last) < AN_HOUR and sum(sounded for _, sounded in stops) < STOPS
            if halt["told"].get(phone) == about or now < self.pause.get(phone, 0) or not sound and len(stops) >= 3 * AN_HOUR:
                continue
            why = self._send(phone, phones[phone], about, place(phones[phone]), quiet=not sound)
            if why is None:
                halt["told"][phone] = about
                self.stops[phone] = [*stops, (now, sound)]
                if sound:
                    self.sent[phone] = [*last, now]
            elif why == "refused" and "by" not in phones[phone]:
                return
            else:
                self.pause[phone] = now + AGAIN_S

    def silent(self, phone: str) -> bool:
        """It may have been unpaired there while this computer was away. Then nobody would ever end its nameless alerts."""
        its = self.store.phone(phone)
        return its is not None and self.clock() - (its["last_seen_ms"] or its["paired_ms"]) > SILENT_MS

    def _waiting(self) -> dict[str, dict]:
        return self.who.look()

    def _send(self, phone: str, mine: dict, about: dict, place: str, quiet: bool = False, even: bool = False) -> str | None:
        """The last look: is the phone still on the list, and does it still want alerts?"""
        with self._open() as data:
            if self.store.phone(phone) is None or data.get(phone) != mine or not self._goes(mine):
                return "off"
        if "by" in mine:
            return self._hand_over(phone, mine, about, place, quiet, even)
        count = len(self.waits) + len(self.still) + self.others(phone)
        why = self.sender.send(mine["address"], payload(mine, {**about, "at_ms": self.clock()}, count, quiet), place, quiet)
        if why == "address":
            with self._open() as data:
                if data.get(phone) == mine:   # and no new one has come meanwhile
                    data[phone] = {}
        return why


def place(mine: dict) -> str:
    """Where the one alert about the stopped lies on this phone: the same also for a host that was started anew. Apple can read it, and
    learns nothing of the key out of which it is made."""
    return hashlib.sha256(f"{PURPOSE}\nstopped\n{mine['key']}".encode()).hexdigest()[:32]


def fitted(about: dict) -> bytes:
    """The text of an alert, always of the same length. A command that does not fit is cut, and then nothing allows it."""
    text = {"v": 1, **about}
    if "question" in text:
        its = {k: text["question"][k] for k in ("hash", "title", "command", "command_cut", "command_altered", "answerable", "choices")}
        text["question"] = its
        whole = its["command"]
        low, high = 0, len(whole)
        while low < high:   # the longest beginning that fits
            some = (low + high + 1) // 2
            its["command"] = whole[:some]
            low, high = (some, high) if len(written(text)) <= SIZE else (low, some - 1)
        its["command"] = whole[:low]
        if low < len(whole):
            its["command_cut"] = True
        if low < len(whole) or about["question"].get("look_alikes"):   # what has to be looked at closely is not allowed from there
            its["choices"] = [c for c in its["choices"] if c["role"] != "allow"]
    data = written(text)
    if len(data) > SIZE:
        raise ValueError("an alert is too long")
    return data.ljust(SIZE, b" ")


def written(text: dict) -> bytes:
    return json.dumps(text, ensure_ascii=False, separators=(",", ":"), sort_keys=True).encode("utf-8", "replace")


def payload(mine: dict, about: dict, count: int, quiet: bool) -> dict:
    """What Apple carries: a number, and a sealed text."""
    nonce = os.urandom(12)
    sealed = seal(raw(mine["key"]), nonce, fitted(about), f"{PURPOSE}\n{mine['key_id']}".encode())
    return carried({"v": 1, "k": mine["key_id"], "n": base64url(nonce), "s": base64url(sealed)}, count, quiet)


def carried(sealed: dict, count: int, quiet: bool) -> dict:
    """The open part is always built here, also around a text that another computer has sealed."""
    aps = {"alert": {"loc-key": "alert.needs_you"}, "badge": count, "mutable-content": 1}
    aps |= {"interruption-level": "passive"} if quiet else {"sound": "default"}
    return {"aps": aps, "kovan": sealed}
