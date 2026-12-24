"""What this computer passes on to Apple for other computers of the same person, which have no key of the push service.

The phone has given it a slip for each of them and the same slip to that computer. Whoever brings it can wake this one phone, and
nothing else: what Apple gets is built here, the text is sealed for the phone, and the place on its lock screen is made out of the
slip, so nothing replaces an alert of another computer. Only the hash of a slip is kept."""

from __future__ import annotations

import contextlib
import hashlib
import re
import sys
import threading
import time
from collections import deque
from pathlib import Path

from .alerts import ADDRESS, APP, Alerts, carried, opened
from .signed import raw
from .store import clean_name
from .way import PRINT

OFF = "passing.off"
LABEL = "kovan-app-pass-1"
SLIPS = 16              # for one phone; behind that the oldest goes
ENDED = 200             # so many of those that a person has ended are remembered
A_MINUTE = 30           # calls with one slip
LOUD = 30               # alerts with a sound in an hour. The other computer stops by itself at 20
AT_ONCE, OF_ONE = 4, 2  # on their way to Apple, of all slips and of one
KNOWN_S = 3_600         # so long the same id gets the same answer: as long as it counts among the loud ones, or it would ring for nothing
COUNT_S = 3_600         # an older number says nothing: the word that it was over may have been lost
STRANGE = 100           # so many wrong slips of one address in an hour are worth a line
ID = re.compile(r"[0-9a-f]{32}")
ROW = re.compile(r"[0-9a-f]{16}")
ALERT = {"slip", "id", "place", "count", "quiet", "sealed"}
SEALED = {"v", "k", "n", "s"}
TEXT = 2_048 + 16       # sealed, with its tag


class NoSlip(Exception):
    pass


class Busy(Exception):
    pass


class NotReady(Exception):
    """args: `why`."""


def digest(slip: str) -> str:
    return hashlib.sha256(slip.encode()).hexdigest()


def fits(alert: dict) -> bool:
    """Exactly the parts of an alert, each as it has to be. A word in the open would stand on the lock screen."""
    its = alert.get("sealed")
    return set(alert) == ALERT and isinstance(alert["id"], str) and bool(ID.fullmatch(alert["id"])) \
        and isinstance(alert["place"], str) and bool(ID.fullmatch(alert["place"])) \
        and type(alert["count"]) is int and 0 <= alert["count"] <= 999 and type(alert["quiet"]) is bool \
        and isinstance(its, dict) and set(its) == SEALED and type(its["v"]) is int and its["v"] == 1 \
        and [len(raw(its[name], 4_096) or b"") for name in ("k", "n", "s")] == [16, 12, TEXT]


class Passing:
    def __init__(self, folder: Path, clock, store, alerts: Alerts, fingerprint: str = ""):
        self.file, self.lock, self.off = folder / "passes.json", folder / "passes.lock", folder / OFF
        self.ended = folder / "passes-ended.json"   # which slips a person has ended, under the same lock
        self.clock, self.store, self.alerts, self.fingerprint = clock, store, alerts, fingerprint
        self.guard = threading.Lock()
        self.calls: dict[str, deque[float]] = {}
        self.louds: dict[str, dict[str, float]] = {}           # which alerts with a sound came within the hour, by slip and id
        self.counts: dict[str, tuple[float, int]] = {}         # how many wait there, by the last word of that computer
        self.done: dict[tuple[str, str], float] = {}           # what Apple has, by slip and id
        self.under_way: list[tuple[str, str]] = []
        self.strangers: dict[str, tuple[float, int]] = {}

    def why(self) -> str | None:
        """Why this computer passes nothing on. It has to have a key of its own: nothing goes on to a third one."""
        if self.off.exists():
            return "closed"
        return self.alerts.sender.why if self.alerts.sender.why in ("no_key", "refused") else None

    # What a phone asks

    def give(self, phone: str, body: dict) -> dict:
        """The phone's word: whoever brings this slip may wake me."""
        there, slip, address, app = (body.get(name) for name in ("for", "slip", "address", "app"))
        if not isinstance(there, str) or not PRINT.fullmatch(there) or there == self.fingerprint or len(raw(slip) or b"") != 32 \
                or not isinstance(address, str) or not ADDRESS.fullmatch(address) or not isinstance(app, str) or not APP.fullmatch(app):
            raise ValueError("no slip")
        why = self.why() or ("other_app" if app != self.alerts.sender.app else None)
        if why:
            return {"state": "unavailable", "why": why}
        mine = digest(slip)
        with opened(self.ended, self.lock) as gone:
            if mine in gone:   # the phone says the same again at each start of the app. That undoes nobody's no; a new slip is a new wish
                return {"state": "unavailable", "why": "no_slip"}
        with opened(self.file, self.lock) as data:
            old = data.pop(mine, None)
            if old and (old["phone"], old["for"]) != (phone, there):
                data[mine] = old
                raise ValueError("the slip of somebody else")
            # One for each phone and computer. The same address is the same app, paired anew.
            for other in [d for d, one in data.items() if one["for"] == there and (one["phone"] == phone or one["address"] == address)]:
                del data[other]
            its = sorted((d for d, one in data.items() if one["phone"] == phone), key=lambda d: data[d]["since_ms"])
            for oldest in its[:max(0, len(its) + 1 - SLIPS)]:
                del data[oldest]
            data[mine] = {"phone": phone, "for": there, "name": clean_name(body.get("name")), "address": address, "app": app,
                          "since_ms": old["since_ms"] if old else self.clock(), "used_ms": old["used_ms"] if old else None}
        with opened(self.ended, self.lock) as gone:   # and once more: a person may have said no since the first look
            ended = mine in gone
        if ended:
            self.drop(lambda d, _: d == mine)
            return {"state": "unavailable", "why": "no_slip"}
        return self.state()

    def end(self, phone: str, there: object = None, id: object = None) -> None:
        """The phone's own for one computer, or any one of the list: whoever may type here could do it at this computer as well."""
        if (there is None) == (id is None) or there is not None and not (isinstance(there, str) and PRINT.fullmatch(there)) \
                or id is not None and not (isinstance(id, str) and ROW.fullmatch(id)):
            raise ValueError("no slip")
        gone = self.end_by_hand(id) if id is not None else self.drop(lambda _, one: (one["phone"], one["for"]) == (phone, there))
        names = {one["id"]: one["name"] for one in self.store.devices()}
        for one in gone:
            if one["phone"] != phone:   # the owner sees who has done it
                print(f"kovan-app: {names.get(phone, phone)} ({phone}) has ended the way of alerts from {one['name']} to "
                      f"{names.get(one['phone'], one['phone'])}", file=sys.stderr, flush=True)

    def end_by_hand(self, id: str) -> list[dict]:
        """A person has said no to this one, on a phone or at the computer. The no is written first, and it stays."""
        with opened(self.file, self.lock) as data:
            mine = [d for d in data if d.startswith(id)]
        with opened(self.ended, self.lock) as gone:
            gone.update({d: self.clock() for d in mine})
            for oldest in sorted(gone, key=gone.get)[:max(0, len(gone) - ENDED)]:
                del gone[oldest]
        return self.drop(lambda d, _: d in mine)

    def drop(self, which) -> list[dict]:
        with opened(self.file, self.lock) as data:
            return [data.pop(d) for d in [d for d, one in data.items() if which(d, one)]]

    def listed(self, phone: str | None = None) -> list[dict]:
        """For whom this computer works, for everybody who may type here. No slip, and no address."""
        names = {one["id"]: one["name"] for one in self.store.devices()}
        with opened(self.file, self.lock) as data:
            return [{"id": d[:16], "name": one["name"], "for": one["for"], "phone": names[one["phone"]], "mine": one["phone"] == phone,
                     "since_ms": one["since_ms"], "used_ms": one["used_ms"]} for d, one in data.items() if one["phone"] in names]

    def of(self, phone: str) -> list[dict]:
        """The rows of one phone, for the list at the computer."""
        return [one for one in self.listed(phone) if one["mine"]]

    # What another computer brings

    def state(self) -> dict:
        why = self.why() or self.alerts.sender.why
        return {"state": "unavailable" if why else "on", "why": why}

    def row(self, slip: object) -> tuple[str, dict]:
        """What counts is whether the phone is on the list now, and not this file: an older program that takes a phone off does not
        know it."""
        if not isinstance(slip, str) or len(raw(slip) or b"") != 32:
            raise NoSlip
        mine = digest(slip)
        with opened(self.file, self.lock) as data:
            its = data.get(mine)
            if its and (self.store.phone(its["phone"]) is None or self.alerts.silent(its["phone"])):
                its = None
                del data[mine]
        if its is None:
            raise NoSlip
        return mine, its

    def ask(self, slip: object) -> dict:
        mine, _ = self.row(slip)
        self._counts(mine)
        return self.state()

    def bring(self, alert: dict) -> bool:
        """True: Apple has it. False: nobody knows."""
        mine, its = self.row(alert.get("slip"))   # before anything else: a stranger takes nobody's place
        if not fits(alert):
            raise ValueError("no alert")
        self._counts(mine)
        why = self.why()
        if why:
            raise NotReady(why)
        this, now = (mine, alert["id"]), time.monotonic()
        with self.guard:
            self.done = {one: at for one, at in self.done.items() if now - at < KNOWN_S}
            if this in self.done:
                return True
            louds = self.louds[mine] = {id: at for id, at in self.louds.get(mine, {}).items() if now - at < 3_600}
            if this in self.under_way or len(self.under_way) >= AT_ONCE or sum(one[0] == mine for one in self.under_way) >= OF_ONE \
                    or not alert["quiet"] and alert["id"] not in louds and len(louds) >= LOUD:
                raise Busy
            if not alert["quiet"]:   # one that is tried again is the same one: an hour without Apple's line must not use up the next
                louds.setdefault(alert["id"], now)
            self.counts[mine] = (now, alert["count"])
            self.under_way.append(this)
        try:
            place = hashlib.sha256(f"{LABEL}\n{mine}\n{alert['place']}".encode()).hexdigest()[:32]
            count = self.alerts.own(its["phone"]) + self.others(its["phone"])
            why = self.alerts.sender.send(its["address"], carried(alert["sealed"], count, alert["quiet"]), place, alert["quiet"])
            if why is None:
                with self.guard:
                    self.done[this] = time.monotonic()
        finally:
            with self.guard:
                self.under_way.remove(this)
        if why == "address":   # Apple does not know it any more, whoever writes to it
            self.drop(lambda _, one: one["address"] == its["address"])
        if why in ("address", "refused"):
            raise NotReady(why)
        if why == "later":
            raise Busy
        if why is None:
            self._used(mine)
        return why is None

    def others(self, phone: str) -> int:
        """How many wait at the other computers of this phone, as far as they have said so within the hour."""
        with opened(self.file, self.lock) as data:
            slips = [d for d, one in data.items() if one["phone"] == phone]
        now = time.monotonic()
        with self.guard:
            return sum(self.counts[d][1] for d in slips if d in self.counts and now - self.counts[d][0] < COUNT_S)

    def strange(self, address: str) -> None:
        """Somebody brings slips that nobody has given. It is said once an hour, and holds nobody up who has a right one."""
        now = time.monotonic()
        with self.guard:
            self.strangers = {a: one for a, one in self.strangers.items() if now - one[0] < 3_600}
            since, count = self.strangers.get(address, (now, 0))
            self.strangers[address] = (since, count + 1)
        if count + 1 == STRANGE:
            print(f"kovan-app: {address} brings alerts with slips that are not known here", file=sys.stderr, flush=True)

    def _counts(self, mine: str) -> None:
        now = time.monotonic()
        with self.guard:
            calls = self.calls.setdefault(mine, deque())
            while calls and now - calls[0] >= 60:
                calls.popleft()
            if len(calls) >= A_MINUTE:
                raise Busy
            calls.append(now)

    def _used(self, mine: str) -> None:
        """A note for the owner and no more: on a full disk it is left out, and the answer still goes."""
        with contextlib.suppress(OSError), opened(self.file, self.lock) as data:
            if mine in data and self.clock() - (data[mine]["used_ms"] or 0) >= 60_000:
                data[mine]["used_ms"] = self.clock()
