"""A phone that listens by itself: it keeps one call open, and hears one digit, whether somebody waits for a person.

For a phone that no push service wakes. Nobody stands in between. The key of such a call works while the phone is locked, so it
opens this one door and no other, and what it hears names nobody."""

from __future__ import annotations

import base64
import secrets
import sys
import threading
import time
from collections import deque

from .kovan import KovanError
from .signed import Gate, Refused
from .waiting import Waiting

PURPOSE = "kovan-app-listen-1"
HOLD_S = 240.0    # so long a call waits for news
PACE_S = 2.0
SILENT_S = 30.0   # so long KOVAN may be silent while a call waits: a short pause must not end the calls of all phones
LINES = 8         # phones that listen at the same time
CALLS = 20        # of one phone in a minute; more is a phone that goes round in a circle


class Busy(Exception):
    """args: `why`. `full`: no room for another phone. `late`: KOVAN has not said yet who waits."""


class TooOften(Exception):
    pass


class Listening:
    """`waited`: the seconds that nobody has answered, the same as for the alerts."""

    def __init__(self, store, kovan, desk, fingerprint: str, waited):
        self.store = store
        self.gate = Gate(fingerprint, purpose=PURPOSE)   # with random words of its own: nobody can fill up those of the key that acts
        self.who = Waiting(kovan, desk, waited)          # and an eye of its own: the alerts forget as soon as no phone has them on
        self.news = threading.Condition()
        self.lines: dict[str, object] = {}               # the newest call of each phone
        self.calls: dict[str, deque[float]] = {}
        self.turn, self.waits, self.seen = word(), 0, float("-inf")
        self.whom: set[str] = set()                      # who waits by this state, by the names of `Waiting`
        self.over = False

    # What the host does meanwhile

    def start(self) -> None:
        threading.Thread(target=self._run, name="kovan-app-listening", daemon=True).start()

    def close(self) -> None:
        with self.news:
            self.over = True
            self.news.notify_all()

    def _run(self) -> None:
        while True:
            with self.news:
                self.news.wait_for(lambda: self.lines or self.over)   # nobody listens: nobody is asked
                if self.over:
                    return
            try:
                self.look()
            except Exception as error:   # whatever it is: a dead thread would look like a quiet evening
                print(f"kovan-app: listening: {type(error).__name__}: {error}", file=sys.stderr, flush=True)
            time.sleep(PACE_S)

    def look(self) -> None:
        there = self.who.look()
        # One digit cannot say two things: an agent that failed again and again would cover the question of another one.
        whom = {name for name, about in there.items() if about["kind"] != "stopped" and self.who.long(name)}
        with self.news:
            self.seen = time.monotonic()
            # Another one who begins to wait is news too: else a question that stands for hours would cover a permission. That one of
            # several has got her answer is none.
            if whom - self.whom or bool(whom) != bool(self.waits):
                self.turn, self.waits = word(), int(bool(whom))
                self.news.notify_all()
            self.whom = whom

    # What a phone asks

    def hear(self, phone: str, key: str, turn: str | None, gone) -> dict | None:
        """The present state when it is another than the one of `turn`, else the next one, or the same after a while. None: nobody is
        there any more, or a newer call of this phone has taken the place. `gone`: whether the other end has hung up."""
        me, now = object(), time.monotonic()
        with self.news:
            last = self.calls.setdefault(phone, deque(maxlen=CALLS))
            if len(last) == CALLS and now - last[0] < 60:
                raise TooOften
            last.append(now)
            if phone not in self.lines and len(self.lines) >= LINES:
                raise Busy("full")
            self.lines[phone] = me
            self.news.notify_all()
        try:
            if now - self.seen > 2 * PACE_S:   # nobody has listened for a while, so what is known is old
                try:
                    self.look()
                except KovanError:
                    raise Busy("late") from None
            while True:
                if self.key(phone) != key:   # taken away here, while the phone listened
                    raise Refused()
                with self.news:
                    if self.lines.get(phone) is not me or self.over:
                        return None
                    if self.turn == turn and time.monotonic() - self.seen > SILENT_S:   # "the same as before" is not known any more
                        raise Busy("late")
                    if self.turn != turn or time.monotonic() - now >= HOLD_S:
                        return {"turn": self.turn, "waits": self.waits}
                    self.news.wait(1)
                if gone():
                    return None
        finally:
            with self.news:
                if self.lines.get(phone) is me:
                    del self.lines[phone]

    def key(self, phone: object) -> str | None:
        """The key with which this phone listens, as long as it may."""
        its = self.store.phone(phone)
        return its["listens"]["key"] if its and its.get("listens") else None


def word() -> str:
    """The name of a state. It counts nothing, so it does not tell how often somebody has waited."""
    return base64.urlsafe_b64encode(secrets.token_bytes(16)).rstrip(b"=").decode()
