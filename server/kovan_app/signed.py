"""Who sent a request of contract 2: the phone's own signature over everything that matters in it."""

from __future__ import annotations

import base64
import os
import re
import subprocess
import threading
import time
from collections import deque

from . import tls

PURPOSE = "kovan-app-v2"
WINDOW_MS = 30_000
NONCES_MAX = 20_000   # for one phone inside the window; more is no person
PATIENCE_S = 5        # for openssl; then the phone hears "busy" and asks once more
# Of P-256 (FIPS 186): the prime and b. The curve is y² = x³ - 3x + b.
P = 0xFFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF
B = 0x5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B
SPKI = bytes.fromhex("3059301306072a8648ce3d020106082a8648ce3d030107034200")   # what stands before the point


class Pace:
    """Whether a call was long on its way. The clocks of the two may differ and a way can only add to the difference, so the
    smallest one of the last minutes is the best."""

    LATE_MS, WINDOW_S = 2_000, 300

    def __init__(self):
        self.seen: dict[str, deque[tuple[float, int]]] = {}
        self.lock = threading.Lock()

    def late(self, who: str, difference_ms: int) -> bool:
        now = time.monotonic()
        with self.lock:
            mine = self.seen.setdefault(who, deque(maxlen=64))
            mine.append((now, difference_ms))
            return difference_ms - min(ms for at, ms in mine if now - at <= self.WINDOW_S) > self.LATE_MS


class Refused(Exception):
    """The word for the phone, and whether it may know the time of this computer."""

    def __init__(self, word: str = "unauthorized"):
        super().__init__(word)
        self.word = word


def raw(text: object, longest: int = 128) -> bytes | None:
    """base64url without "=", and nothing else."""
    if not isinstance(text, str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,%d}" % longest, text) or len(text) % 4 == 1:
        return None
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def point(key: object) -> bytes | None:
    """The 65 bytes of a public key that lies on P-256."""
    data = raw(key)
    if data is None or len(data) != 65 or data[0] != 4:
        return None
    x, y = int.from_bytes(data[1:33], "big"), int.from_bytes(data[33:], "big")
    return data if x < P and y < P and (y * y - (x * x * x - 3 * x + B)) % P == 0 else None


def signed_text(fingerprint: str, method: str, path: str, query: str, at: str, nonce: str, digest: str, purpose: str = PURPOSE) -> bytes:
    return "\n".join([purpose, fingerprint, method, path, query, at, nonce, digest]).encode()


# A signature that is good, for certain: whoever says no to this one can say nothing about another. Its key was thrown away.
KNOWN = (base64.b64decode("BLqtcz6rEVU+8+Xu15jLVo+i6AUE2sVsb1TtDspIEBqCV7DVMpFVR9T06Gy0gw7+ySeCSK4zvFS6RxCLBpLoxrc="),
         b"kovan-app: can this openssl say yes?",
         base64.b64decode("MEUCIGwbgMs+4jntSAejMOt/Ya6KS7ByPn0Fq2tVCOb5uyw5AiEAioiU0ooSbpz/p3RamRPyYu9So9CkKb5Fa5Zpe6o/zfI="))


class Unsure(Exception):
    """This computer could not check a signature: too much runs on it, or its openssl is broken. That is no word about the phone.
    One that hears "unauthorized" takes itself for removed and throws its key away."""


def verify(key: bytes, text: bytes, signature: bytes) -> bool:
    """A no is said only by an openssl that has just said yes to a good signature, and says no again. Its words do not tell a
    wrong signature from a fault of its own (measured with LibreSSL 3.3.6 and OpenSSL 4.1.1), and its exit code is 1 for both."""
    if asked(key, text, signature) == 0:
        return True
    if asked(*KNOWN) != 0 or (again := asked(key, text, signature)) not in (0, 1):
        raise Unsure
    return again == 0


def asked(key: bytes, text: bytes, signature: bytes) -> int:
    """The system's openssl decides. Key and signature go through pipes, so nothing is written to a disk."""
    pem = b"-----BEGIN PUBLIC KEY-----\n" + base64.encodebytes(SPKI + key) + b"-----END PUBLIC KEY-----\n"
    ends = []
    try:
        for data in (pem, signature):   # far less than a pipe holds
            read, write = os.pipe()
            ends.append(read)
            with os.fdopen(write, "wb") as pipe:
                pipe.write(data)
        done = subprocess.run([tls.openssl(), "dgst", "-sha256", "-verify", f"/dev/fd/{ends[0]}", "-signature",
                               f"/dev/fd/{ends[1]}"], input=text, capture_output=True, pass_fds=ends, timeout=PATIENCE_S)
        return done.returncode
    except (OSError, RuntimeError, subprocess.SubprocessError):
        raise Unsure from None
    finally:
        for end in ends:
            os.close(end)


class Gate:
    """Checks each request once: the phone, then the signature, then the time, then the random word."""

    def __init__(self, fingerprint: str, clock=lambda: int(time.time() * 1000), purpose: str = PURPOSE):
        self.fingerprint, self.purpose = fingerprint, purpose
        self.clock = clock
        self.started = clock()
        self.lock = threading.Lock()
        self.words: dict[str, dict[str, int]] = {}

    def check(self, who: str | None, key: bytes | None, headers, method: str, target: str, digest: str) -> int:
        """The time that the phone gave, in milliseconds. `target` is the request line's own, never rebuilt.
        `digest` is the SHA-256 of the body: of what was read, or for a file what the phone says before anything is read.
        `who` is None for a claim: anybody can sign one with a key of his own, so no word is kept for it. Its code works
        only once."""
        at, nonce = headers.get("Kovan-Time", ""), headers.get("Kovan-Nonce", "")
        signature = raw(headers.get("Kovan-Signature", ""))
        word = raw(nonce, 22)
        if key is None or signature is None or word is None or len(word) != 16 or not re.fullmatch(r"[0-9]{1,15}", at):
            raise Refused()
        path, _, query = target.partition("?")
        if not verify(key, signed_text(self.fingerprint, method, path, query, at, nonce, digest, self.purpose), signature):
            raise Refused()
        now, given = self.clock(), int(at)
        if abs(now - given) > WINDOW_MS:
            raise Refused("clock")
        if who is None:
            return given
        with self.lock:
            words = self.words.setdefault(who, {})
            for old in [w for w, when in words.items() if when < now - WINDOW_MS]:
                del words[old]
            # What came before the start could have been used before it: that memory is gone.
            if given < self.started or nonce in words or len(words) >= NONCES_MAX:
                raise Refused("repeated")
            words[nonce] = given
        return given
