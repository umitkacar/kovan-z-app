"""One live terminal of an agent for one phone: KOVAN's own view in a pseudo terminal, and a WebSocket to the phone.

KOVAN decides what may be typed and ends the view when the agent ends. Nothing here knows a pane's keys, size or
selection. One thread does it all, because a TLS connection must not be read and written by two at once."""

from __future__ import annotations

import base64
import contextlib
import errno
import fcntl
import hashlib
import json
import os
import pty
import re
import select
import signal
import ssl
import struct
import subprocess
import sys
import termios
import threading
import time
import tty
from collections import deque

from . import fit
from .fit import Fit

COLUMNS, ROWS = (20, 500), (5, 300)
MESSAGE_MAX = 65_536
TEXT_MAX = 4_096
UNDRAWN_MAX = 262_144   # bytes that the phone has not drawn yet
WAITING_MAX = 131_072   # bytes that wait here for the phone
TYPED_MAX = 1_048_576   # and for the view: KOVAN hands a paste on in small pieces
SILENT_S = 15
LEAVE_S = 60            # the longest that KOVAN may still type what it has already taken
LATE_MS = 2_000
LOOK_S = 1.0
PIECE_MAX = 24          # typed bytes that KOVAN may read at once: it takes more than 32 letters for a paste
CLOSING_S = 2.0         # so long the phone is listened to behind the end, and no longer
CLOSING_MAX = 1_000_000 # nor for more bytes
FIT_REST_S = 20         # somebody who only looks at another app for a moment finds the window as it was
LEAVE = b"\x1d"         # ends KOVAN's view
SEEN, UNSEEN = b"\x1b[1t", b"\x1b[2t"   # the words of KOVAN's --sight
PRESENT = b"\x1b]5682;present\x1b\\"    # and its answer to the first: the picture of now stands before this
PRESENT_S = 10          # without an answer by then the word was lost
# The view leaves its screen as its very last word, and a terminal then wipes it. The phone keeps the last picture.
WIPES = b"\x1b[?1049l"
PASTE_START, PASTE_END = b"\x1b[200~", b"\x1b[201~"
# What a terminal engine answers by itself, and no key makes: here I am, my cursor, my modes.
ANSWERS = re.compile(rb"(?:\x1b\[\??[0-9;]*(?:n|R|\$y))+")
GUID = b"258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
BINARY, TEXT, CLOSE, PING, PONG = 2, 1, 8, 9, 10
AGAIN = 1001            # the number of a close without an `end`

# KOVAN's last sentence, and what it means for the phone: once the terminal was open, and before.
REASONS = (
    ("foreground process changed", "agent_ended", "agent_ended"),
    ("program in this pane has ended", "agent_ended", "agent_ended"),
    ("target moved, closed", "changed", "changed"),
    ("single-pane", "changed", "split"),
    ("synchronize-panes", "changed", "split"),
    ("monitor only", "refused:managed", "managed"),
    ("foreground identity unavailable", "agent_ended", "no_process"),
    ("changed its paste mode", "mode", "mode"),
    # What an old core makes is written out. Any other sentence about tmux, a new one of a later KOVAN too, says that KOVAN could
    # not look: the computer is busy, or tmux stood still. Nothing has ended.
    ("missing KOVAN tmux core", "refused:old_core", "old_core"),
    ("this tmux is ", "refused:old_core", "old_core"),
    ("tmux", "moment", "moment"),
    ("unexpected answer", "moment", "moment"),
    ("timed out", "moment", "moment"),
)
REFUSALS = {"split", "managed", "no_process", "old_core", "too_many"}


def ending(sentence: str, was_open: bool) -> tuple[str, str | None]:
    """(why, refusal) for the phone."""
    for part, later, before in REASONS:
        if part in sentence:
            word = later if was_open else before
            word = word.removeprefix("refused:")
            return ("refused", word) if word in REFUSALS else (word, None)
    return "other", None


def accept_key(key: str) -> str | None:
    try:
        if len(base64.b64decode(key, validate=True)) != 16:
            return None
    except ValueError:
        return None
    return base64.b64encode(hashlib.sha1(key.encode() + GUID).digest()).decode()


def frame(kind: int, data: bytes) -> bytes:
    size = len(data)
    head = bytes([0x80 | kind])
    if size < 126:
        return head + bytes([size]) + data
    return head + (bytes([126]) + struct.pack("!H", size) if size < 65536 else bytes([127]) + struct.pack("!Q", size)) + data


class Broken(Exception):
    """The phone does not keep to the protocol. The number closes the WebSocket."""


class Messages:
    """Whole messages out of the bytes of a WebSocket client."""

    def __init__(self):
        self.bytes = bytearray()
        self.kind = 0
        self.parts = bytearray()

    def take(self, data: bytes) -> list[tuple[int, bytes]]:
        self.bytes += data
        out = []
        while (one := self._frame()) is not None:
            last, kind, body = one
            if kind >= 8:
                if not last or len(body) > 125:
                    raise Broken(1002)
                out.append((kind, body))
                continue
            if (kind == 0) == (self.kind == 0) or kind not in (0, TEXT, BINARY):
                raise Broken(1002)
            self.kind = self.kind or kind
            self.parts += body
            if len(self.parts) > (MESSAGE_MAX if self.kind == BINARY else TEXT_MAX):
                raise Broken(1009)
            if last:
                out.append((self.kind, bytes(self.parts)))
                self.kind, self.parts = 0, bytearray()
        return out

    def _frame(self):
        b = self.bytes
        if len(b) < 2:
            return None
        if b[0] & 0x70 or not b[1] & 0x80:   # an extension that nobody agreed on; a client always masks
            raise Broken(1002)
        size, at = b[1] & 0x7F, 2
        if size > 125:
            wide = 2 if size == 126 else 8
            if len(b) < 2 + wide:
                return None
            size, at = int.from_bytes(b[2:2 + wide], "big"), 2 + wide
        if size > MESSAGE_MAX:
            raise Broken(1009)
        if len(b) < at + 4 + size:
            return None
        mask, body = b[at:at + 4], b[at + 4:at + 4 + size]
        if size:
            wide = (bytes(mask) * (size // 4 + 1))[:size]
            body = (int.from_bytes(body, "big") ^ int.from_bytes(wide, "big")).to_bytes(size, "big")
        out = bool(b[0] & 0x80), b[0] & 0x0F, bytes(body)
        del b[:at + 4 + size]
        return out


class Typed:
    """What the phone typed, until the view takes it.

    A key that waited longer than two seconds is not typed any more, wherever it waited: in a tunnel, or here behind a long
    paste. A paste that has begun goes on, or half of it would stand there, and so do the engine's own answers.

    Whether somebody looks goes the same way, in its order, but never into an open paste, where it would be text. Whoever
    looks again sees an old picture first: a key from before the present one is late, too."""

    def __init__(self, clock):
        self.clock = clock
        self.waiting: deque[tuple[int | None, bytes]] = deque()
        self.words: deque[bytes] = deque()   # that wait for the end of a paste
        self.asked = 0      # how often SEEN has no answer yet
        self.fresh = 0.0    # keys from before this moment were for an old picture
        self.now = bytearray()
        self.size = 0
        self.tail = b""
        self.pasting = False

    def __len__(self) -> int:
        return self.size + len(self.now)

    def add(self, made_ms: int, data: bytes) -> None:
        if data:
            self.waiting.append((made_ms, data))
            self.size += len(data)

    def looks(self, seen: bool) -> None:
        self.waiting.append((None, SEEN if seen else UNSEEN))

    def present(self) -> None:
        """KOVAN's answer has come."""
        self.asked = max(0, self.asked - 1)
        if not self.asked:
            self.fresh = self.clock()

    def next(self) -> bytearray | None:
        """The bytes that may go now. None: the next ones are too late, and all behind them is thrown away: an Enter
        without the answer before it would be another answer."""
        while not self.now and (self.waiting or self.words):
            if self.words and not self.pasting:
                self.now += self.words.popleft()
                if self.now == SEEN:
                    self.asked, self.fresh = self.asked + 1, float("inf")
                break
            if not self.waiting:
                break
            made, data = self.waiting.popleft()
            if made is None:
                self.words.append(data)
                continue
            self.size -= len(data)
            if not self.pasting and not ANSWERS.fullmatch(data) and (self.clock() - made > LATE_MS or made < self.fresh):
                self.waiting.clear()
                self.size = 0
                return None
            self.now += data
            seen = self.tail + data
            start, end = seen.rfind(PASTE_START), seen.rfind(PASTE_END)
            if start != end:   # one of them is there: the last one counts
                self.pasting = start > end
            self.tail = seen[-5:]
        return self.now


class View:
    """KOVAN's own view of one agent, in a pseudo terminal."""

    over = False   # a write has said that it ended

    def __init__(self, command: list[str], columns: int, rows: int):
        self.master, slave = pty.openpty()
        try:
            tty.setraw(slave)
            self.name = os.ttyname(slave)
            self.size(columns, rows)
            env = {k: v for k, v in os.environ.items()
                   if k not in ("TMUX", "TMUX_PANE", "STY", "ZELLIJ", "SSH_TTY", "SSH_CONNECTION", "KOVAN_LANG", "LANG",
                                "LC_ALL", "LC_CTYPE", "NO_COLOR")}
            env.update(TERM="xterm-256color", COLORTERM="truecolor", LANG="en_US.UTF-8", LC_ALL="en_US.UTF-8")
            self.child = subprocess.Popen(command, stdin=slave, stdout=slave, stderr=subprocess.PIPE, env=env,
                                          start_new_session=True)
        except BaseException:
            os.close(self.master)
            raise
        finally:
            os.close(slave)
        os.set_blocking(self.master, False)

    def size(self, columns: int, rows: int) -> None:
        fcntl.ioctl(self.master, termios.TIOCSWINSZ, struct.pack("HHHH", rows, columns, 0, 0))

    def read(self) -> bytes | None:
        """None: the view has ended."""
        try:
            return os.read(self.master, 32_768) or None
        except BlockingIOError:
            return b""
        except OSError as error:
            if error.errno == errno.EIO:
                return None
            raise

    def write(self, data: bytes) -> int:
        """How much it took. Nothing from a view that is full or that has just ended: a Mac says EIO for the second, which would
        else look like a phone that is gone. That it has ended is what the next read says."""
        try:
            return os.write(self.master, data)
        except BlockingIOError:
            return 0
        except OSError as error:
            if error.errno == errno.EIO:
                self.over = True
                return 0
            raise

    def last_words(self) -> str:
        with contextlib.suppress(subprocess.TimeoutExpired):
            self.child.wait(2)
        os.set_blocking(self.child.stderr.fileno(), False)
        return (self.child.stderr.read() or b"").decode("utf-8", "replace").strip()

    def leave(self) -> None:
        """What KOVAN has already taken is typed to its end, and then the view goes. Without this the end of a long
        text, or a word and Enter just before the app was closed, would be thrown away."""
        end, rest = time.monotonic() + LEAVE_S, LEAVE
        while self.child.poll() is None and time.monotonic() < end:
            # KOVAN throws away what it reads together with this byte, so the byte waits until all before it was read.
            if rest and not self.unread():
                time.sleep(0.05)
                rest = rest[self.write(rest):]
            if select.select([self.master], [], [], 0.05)[0] and self.read() is None:
                return

    def unread(self) -> int:
        """Bytes that were typed and that the view has not read yet."""
        try:
            fd = os.open(self.name, os.O_RDWR | os.O_NOCTTY | os.O_NONBLOCK)
        except OSError:
            return 0
        try:
            # Linux carries typed bytes over to this side a little later. Asked whether it can read, it does so first; without
            # this the answer right behind a write is 0 now and then, though nobody has read.
            select.select([fd], [], [], 0)
            return struct.unpack("i", fcntl.ioctl(fd, termios.FIONREAD, bytes(4)))[0]
        finally:
            os.close(fd)

    def close(self) -> None:
        """It leaves by itself with --last, and closes a paste that is open. Whatever does not leave is ended."""
        if self.child.poll() is None:
            self.child.send_signal(signal.SIGTERM)
            end = time.monotonic() + 3
            while self.child.poll() is None and time.monotonic() < end:
                # A full terminal would keep it from leaving.
                if select.select([self.master], [], [], 0.05)[0] and self.read() is None:
                    break
        try:
            self.child.wait(1)
        except subprocess.TimeoutExpired:
            self.child.kill()
            self.child.wait()
        os.close(self.master)
        self.child.stderr.close()


class Terminal:
    """From the upgrade to the end.

    - open: () -> (command, columns, rows) or raises Ended; it looks who runs in the pane.
    - same: () -> None or raises Ended; whether it is still that agent. Asked behind the first byte of the view, because
      by then the view has bound itself to whoever runs there. No key goes before.
    - pane: () -> (columns, rows) or None, the size of the pane now.
    - listed: () -> whether the phone is still on the list.
    - older: () -> ends what this phone still has here from a line that broke, before it wants the size again.
    - fit: a fit.Fit for this pane, or None: her window gets the size of the phone, on demand.
    - holds: () -> whether a shell is still the program that it was. KOVAN sees its end, but not that it became another one.
      Asked right before each key.
    - shell: () -> whether this is the terminal of a shell, once it is open.
    - lives: () -> whether that program still runs there, for the reason of an end."""

    def __init__(self, sock: ssl.SSLSocket, skew_ms: int, size: tuple[int, int] | None, open, same, pane, listed,
                 clock=lambda: int(time.time() * 1000), fit: Fit | None = None,
                 older=lambda: None, holds=lambda: True, shell=lambda: False, lives=lambda: True):
        self.holds, self.shell, self.lives = holds, shell, lives
        self.older, self.is_cut, self.over = older, False, threading.Event()
        self.fit, self.fitted = fit, None   # None: nothing to tell; else (on, why)
        self.unseen: float | None = None    # since when nobody looks
        self.sock, self.skew, self.asked = sock, skew_ms, size
        self.open, self.same, self.pane, self.listed, self.clock = open, same, pane, listed, clock
        self.to_phone, self.typed = bytearray(), Typed(clock)
        self.sent = self.drawn = 0
        self.held = b""     # the beginning of WIPES, perhaps
        self.bound = False
        self.piece = 0      # bytes that were written and that KOVAN has perhaps not read yet
        self.apart = False  # what comes next must not be read together with them
        self.tail, self.waits = b"", None   # the end of what was sent, and since when KOVAN owes an answer
        self.heard = time.monotonic()

    def cut(self, wait_s: float = 4.0) -> None:
        """Ends it from another thread, with the way back of the window."""
        self.is_cut = True
        self.over.wait(wait_s)

    def tell(self, **words) -> None:
        self.to_phone += frame(TEXT, json.dumps(words, separators=(",", ":")).encode())

    def run(self) -> None:
        self.sock.setblocking(False)
        view = None
        try:
            try:
                command, columns, rows = self.open()
                view = View(command, *(self.asked or (columns, rows)))
                why = self.carry(view, (columns, rows))
                if why is None:
                    self.leave(view)
                    return
                if why == "view":
                    words = view.last_words()
                    why, refusal = ending(words, self.sent > 0)
                    # Whatever KOVAN says of its last look: when the program is gone, that is the reason.
                    if self.sent > 0 and why not in ("agent_ended", "changed") and self.has_ended():
                        why, refusal = "agent_ended", None
                    if why in ("other", "moment"):   # KOVAN's own words can name paths: they stay on this computer's terminal
                        print(f"kovan-app: {time.strftime('%H:%M:%S')} /v2/terminal: {words[-300:]}", file=sys.stderr, flush=True)
                    if why == "moment":
                        # Without an `end` this is a broken line for every phone. It comes again by itself, after 1, 2 and 4
                        # seconds, with all the checks and the present picture.
                        self.finish(frame(CLOSE, struct.pack("!H", AGAIN)))
                        self.listen()
                    else:
                        self.say_end(why, refusal)
                else:
                    self.say_end(why)
                    if why == "late":
                        self.leave(view)
            except Ended as end:
                self.say_end(end.why, end.refusal)
            except Broken as broken:
                self.finish(frame(CLOSE, struct.pack("!H", broken.args[0])))
                self.listen()
        except (OSError, ssl.SSLError):
            pass   # the phone is gone
        finally:
            if self.fit:
                self.fit.end()
            self.over.set()
            if view:
                view.close()

    def has_ended(self) -> bool:
        """A program that ends gives up its paste marks first, and the last one takes the terminal server along: KOVAN may see
        only that. So it is looked at for a moment."""
        end = time.monotonic() + 1
        while self.lives():
            if time.monotonic() > end:
                return False
            time.sleep(0.05)
        return True

    def leave(self, view: View) -> None:
        if not self.bound:
            return
        end = time.monotonic() + LEAVE_S
        while self.typed.next() and time.monotonic() < end:
            self.flush(view)
        # Half a paste, or half a message, is not what the person sent: that view ends at once and closes the paste.
        if not self.typed.pasting and not self.typed.now:
            view.leave()

    def say_end(self, why: str, refusal: str | None = None) -> None:
        if self.fit:   # her window does not wait for the phone
            self.fit.end()
        self.tell(t="end", why=why, **({"refusal": refusal} if refusal else {}))
        self.finish(frame(CLOSE, struct.pack("!H", 1000)))
        self.listen()

    def finish(self, last: bytes) -> None:
        self.to_phone += last
        end = time.monotonic() + 3
        while self.to_phone and time.monotonic() < end:
            select.select([], [self.sock], [], 0.2)
            self.write()

    def listen(self) -> None:
        """Until the phone closes as well, for a moment at most. A socket that is closed over unread bytes takes back what is
        still on its way, and the phone would see a broken line in place of the reason. What is read here goes nowhere."""
        end, left = time.monotonic() + CLOSING_S, CLOSING_MAX
        while left > 0 and (wait := end - time.monotonic()) > 0:
            if not self.sock.pending():
                select.select([self.sock], [], [], wait)
            try:
                data = self.sock.recv(65_536)
            except (ssl.SSLWantReadError, ssl.SSLWantWriteError):
                continue
            if not data:
                return
            left -= len(data)

    def write(self) -> None:
        while self.to_phone:
            try:
                count = self.sock.send(memoryview(self.to_phone)[:16_384])
            except (ssl.SSLWantWriteError, ssl.SSLWantReadError):
                return
            del self.to_phone[:count]

    def carry(self, view: View, pane: tuple[int, int]) -> str | None:
        """Bytes both ways until one side ends. None: the phone has gone, else why it ended."""
        messages, look = Messages(), time.monotonic() + LOOK_S
        follows = self.asked is None
        while True:
            now = time.monotonic()
            listens = len(self.typed) < TYPED_MAX
            if not listens:
                self.heard = now   # its signs of life wait outside, behind a very long paste
            if now - self.heard > SILENT_S or self.is_cut:
                return None
            if self.fit and self.fit.on and self.unseen is not None and now - self.unseen > FIT_REST_S:
                self.unfit("unseen")
            if now >= look or self.fitted:
                look = now + LOOK_S
                if self.fit and self.fit.on and (why := self.fit.lost()):
                    self.unfit(why)
                if not self.listed():
                    return "revoked"
                if not self.holds():
                    return "agent_ended"
                size = self.pane()
                if size and size != pane:
                    pane = size
                    self.tell(t="pane", columns=size[0], rows=size[1])
                    if follows:
                        view.size(*size)
                if self.fitted:
                    on, why = self.fitted
                    self.tell(t="fitted", on=on, **({"why": why} if why else {}))
                    self.fitted = None
            hungry = len(self.to_phone) < WAITING_MAX and self.sent - self.drawn < UNDRAWN_MAX
            # Lines that the phone sent one by one are read one by one, and never many letters at once: that would be a paste for
            # KOVAN. The next message stays where it is meanwhile, and grows old there.
            if self.apart and not view.unread():
                self.apart, self.piece = False, 0
            keys = b"" if self.apart else self.typed.next()
            if keys is None:
                return "late"
            if not self.typed.asked or not hungry:
                self.waits = None
            elif self.waits is None:
                self.waits = now
            elif now - self.waits > PRESENT_S:
                print("kovan-app: /v2/terminal: the view does not say when it shows the present", file=sys.stderr, flush=True)
                return "other"
            # A view that is over is read to its end at once: it holds little, and a key that waits for it would turn this loop for nothing.
            readers = ([view.master] if hungry or view.over else []) + ([self.sock] if listens else [])
            writers = ([self.sock] if self.to_phone else []) + ([view.master] if keys and self.bound else [])
            readable, writable, _ = select.select(readers, writers, [], 0.002 if self.apart and self.typed.waiting else max(0.01, look - now))
            if self.sock in writable:
                self.write()
            if view.master in readable:
                before = self.sent
                if not self.keep(view, pane):
                    return "view"
                if self.sent > before:
                    self.write()
            if view.master in writable:
                if not self.holds():
                    return "agent_ended"
                if written := view.write(keys[:1024]):
                    self.piece += written
                    line = b"\r" in keys[:written] or b"\n" in keys[:written]
                    del keys[:written]
                    self.apart = not keys and (line or self.piece >= PIECE_MAX)
            if self.sock in readable:
                # TLS may hold more than the socket shows, so it is read until nothing is left.
                while len(self.typed) < TYPED_MAX:
                    try:
                        data = self.sock.recv(65_536)
                    except (ssl.SSLWantReadError, ssl.SSLWantWriteError):
                        break
                    if not data:
                        return None
                    self.heard = time.monotonic()
                    for kind, body in messages.take(data):
                        why = self.hear(kind, body, view)
                        if why == "closed":
                            return None
                        if why:
                            return why
                        follows = follows and self.asked is None

    def keep(self, view: View, pane: tuple[int, int] | None = None) -> bool:
        """What the view draws, for the phone. False: the view has ended."""
        data = view.read()
        ended = data is None
        data = self.held + (data or b"")
        whole, wipes, rest = data.partition(WIPES)
        cut = 0 if wipes else next((n for n in range(len(WIPES) - 1, 0, -1) if data.endswith(WIPES[:n])), 0)
        self.held = data[len(data) - cut:] if cut and not ended else b""
        data = whole + rest if wipes or not self.held else data[:-cut]
        if data:
            if not self.sent and pane:   # KOVAN checks everything before its first byte
                self.same()
                self.bound = True
                self.tell(t="open", columns=pane[0], rows=pane[1], fits=self.fit is not None and self.fit.possible(),
                          **({"shell": True} if self.shell() else {}))
            self.sent += len(data)
            self.to_phone += frame(BINARY, data)
            seen = self.tail + data
            at = seen.find(PRESENT)
            while at >= 0:
                at += len(PRESENT)
                self.typed.present()
                self.tell(t="present", bytes=self.sent - len(seen) + at)
                at = seen.find(PRESENT, at)
            self.tail = seen[-len(PRESENT) + 1:]
        return not ended

    def hear(self, kind: int, body: bytes, view: View) -> str | None:
        if kind == CLOSE:
            self.finish(frame(CLOSE, body[:2]))
            return "closed"
        if kind == PING:
            self.to_phone += frame(PONG, body)
        elif kind == BINARY:
            if len(body) < 8:
                raise Broken(1002)
            made = int.from_bytes(body[:8], "big")
            # The way of a message can only add to the difference of the clocks, so the smallest one is the best. A slow
            # opening would else give late keys more time.
            self.skew = min(self.skew, self.clock() - made)
            self.typed.add(made + self.skew, body[8:].replace(LEAVE, b""))
        elif kind == TEXT:
            self.word(body, view)
        return None

    def word(self, body: bytes, view: View) -> None:
        try:
            said = json.loads(body)
        except ValueError:
            raise Broken(1002) from None
        if not isinstance(said, dict):
            raise Broken(1002)
        kind = said.get("t")
        if kind == "size" and fits(said.get("columns"), said.get("rows")):
            self.asked = said["columns"], said["rows"]
            view.size(*self.asked)
        elif kind == "seen" and isinstance(said.get("seen"), bool):
            self.typed.looks(said["seen"])
            self.unseen = None if said["seen"] else self.unseen or time.monotonic()
        elif kind == "fit":
            self.refit(said)
        elif kind == "drawn" and type(said.get("bytes")) is int and self.drawn <= said["bytes"] <= self.sent:
            self.drawn = said["bytes"]

    def refit(self, said: dict) -> None:
        if self.fit is None or ("columns" not in said and "rows" not in said):
            return self.unfit()
        try:
            if not self.fit.on:
                self.older()
            self.fit.begin(said.get("columns"), said.get("rows"))
            self.fitted = True, None
        except fit.Refused as refused:
            self.fitted = False, str(refused)

    def unfit(self, why: str | None = None) -> None:
        if self.fit:
            self.fit.end()
        self.fitted = False, why

    def flush(self, view: View) -> None:
        """What has begun goes out, behind what KOVAN has read, as in carry."""
        end = time.monotonic() + 1
        while view.unread() and time.monotonic() < end:
            time.sleep(0.002)
        while self.typed.now and time.monotonic() < end and self.holds():
            readable, writable, _ = select.select([view.master], [view.master], [], 0.1)
            if readable and not self.keep(view):
                return
            if writable:
                del self.typed.now[:view.write(self.typed.now[:1024])]


def fits(columns: object, rows: object) -> bool:
    return type(columns) is int and type(rows) is int and COLUMNS[0] <= columns <= COLUMNS[1] and ROWS[0] <= rows <= ROWS[1]


class Ended(Exception):
    def __init__(self, why: str, refusal: str | None = None):
        super().__init__(why)
        self.why, self.refusal = why, refusal
