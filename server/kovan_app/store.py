"""Paired devices and one-time pairing codes, kept in a private state directory.

Only SHA-256 digests of tokens and codes are written. Every change takes an exclusive lock and replaces the file
atomically, so `serve`, `pair` and `revoke` can run at the same time."""

from __future__ import annotations

import base64
import contextlib
import fcntl
import hashlib
import hmac
import json
import os
import secrets
import stat
import sys
import time
from pathlib import Path

INTRODUCED_TTL_MS = 90 * 1000   # nobody presses a key for it, so it lives for a moment only
PAIRING_TTL_MS = 5 * 60 * 1000
MAX_BAD_CODES = 5
DEVICE_NAME_MAX = 64


def b64url(raw: bytes) -> str:
    return base64.urlsafe_b64encode(raw).rstrip(b"=").decode("ascii")


def digest(secret: str) -> str:
    return hashlib.sha256(secret.encode("utf-8")).hexdigest()


def now_ms() -> int:
    return int(time.time() * 1000)


def default_state_dir() -> Path:
    base = os.environ.get("XDG_STATE_HOME") or os.path.join(os.path.expanduser("~"), ".local", "state")
    return Path(base) / "kovan-app"


def private_dir(path: Path) -> Path:
    """Create the directory 0700, or refuse one that is not ours, not a directory or open to others."""
    path.mkdir(mode=0o700, parents=True, exist_ok=True)
    info = os.lstat(path)
    if not stat.S_ISDIR(info.st_mode) or info.st_uid != os.getuid():
        raise PermissionError(f"{path}: not a directory owned by this user")
    if info.st_mode & 0o077:
        raise PermissionError(f"{path}: must not be readable by others (chmod 700)")
    return path


def clean_name(name: object) -> str:
    text = name if isinstance(name, str) else ""
    text = "".join(ch for ch in text if ch.isprintable())[:DEVICE_NAME_MAX].strip()
    return text or "phone"


class Store:
    def __init__(self, state_dir: Path, clock=now_ms):
        self.dir = private_dir(state_dir)
        self.file = self.dir / "devices.json"
        self.lock_file = self.dir / "devices.lock"
        self.clock = clock
        self.unkept = False   # the last use could not be written down, and that was said

    @contextlib.contextmanager
    def _locked(self):
        fd = os.open(self.lock_file, os.O_RDWR | os.O_CREAT, 0o600)
        try:
            fcntl.flock(fd, fcntl.LOCK_EX)
            yield
        finally:
            fcntl.flock(fd, fcntl.LOCK_UN)
            os.close(fd)

    def _read(self) -> dict:
        try:
            with open(self.file, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            data = {}
        data.setdefault("devices", [])
        data.setdefault("codes", [])
        data.setdefault("bad_codes", 0)
        return data

    def _write(self, data: dict) -> None:
        tmp = self.dir / f".devices.{os.getpid()}.tmp"
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            json.dump(data, handle, indent=1, sort_keys=True)
            handle.write("\n")
        os.replace(tmp, self.file)

    @staticmethod
    def make_code() -> str:
        return b64url(secrets.token_bytes(32))

    def new_code(self, code: str | None = None, by: dict | None = None) -> tuple[str, int]:
        """Store a one-time pairing code (a new one, or `code` from make_code) and return it with its expiry (epoch
        ms). Expired codes are dropped. `pair` makes the code first, so a Ctrl-C at any later moment knows what to
        close. `by`: another computer has asked for it, and no person is asked here; one such code lives for each of them."""
        code = code or self.make_code()
        with self._locked():
            data = self._read()
            now = self.clock()
            data["codes"] = [c for c in data["codes"] if c["expires_ms"] > now]
            expires = now + (INTRODUCED_TTL_MS if by else PAIRING_TTL_MS)
            if by:
                data["codes"] = [c for c in data["codes"] if c.get("by", {}).get("fingerprint") != by["fingerprint"] or c.get("state") == "used"]
            data["codes"].append({"digest": digest(code), "expires_ms": expires, **({"by": by} if by else {})})
            data["bad_codes"] = 0
            self._write(data)
        return code, expires

    def redeem(self, code: object, device_name: object = None, claim: object = None, key: str | None = None,
               version: int = 1) -> dict | None:
        """One step of pairing for the phone. A code moves open -> claimed -> confirmed (or denied) -> used.

        First call (no claim) on an open code: bind it to this phone and answer {"status": "waiting", "claim": K};
        the person at the computer is asked. Later calls must carry K: "waiting" until the person answers, then the
        device token once (the code is used up). None = refused: unknown, expired, denied, used, or claimed by someone
        else. A used code stays until it expires as this pairing's receipt: `pending` names the device it made.
        Contract 2 brings the phone's public key with the first call, and its phone gets no token."""
        if not isinstance(code, str) or not 1 <= len(code) <= 128:
            code = ""
        wanted = digest(code)
        with self._locked():
            data = self._read()
            now = self.clock()
            live = [c for c in data["codes"] if c["expires_ms"] > now]
            fewer = len(live) < len(data["codes"])
            data["codes"] = live
            match = next((c for c in live if hmac.compare_digest(c["digest"], wanted)), None)
            if match is None:   # 256 random bits are not guessed. If this cancelled anything, a stranger could stop every pairing
                if fewer:       # nor does a stranger make this computer write as often as they like
                    self._write(data)
                return None
            state = match.get("state", "open")
            if (state == "open") != (claim is None) or (
                    state != "open" and match.get("version", 1) != version) or (
                    state != "open" and not (isinstance(claim, str) and len(claim) <= 128
                                             and hmac.compare_digest(match["claim_digest"], digest(claim)))):
                data["bad_codes"] += 1
                if data["bad_codes"] >= MAX_BAD_CODES:   # cancel every pending code; receipts of used ones stay
                    data["codes"] = [c for c in data["codes"] if c.get("state") == "used"]
                self._write(data)
                return None
            if state == "open" and match.get("by") and version != 2:
                return None   # who only watches has no key of its own, and is introduced by nobody
            if state == "open":
                new_claim = b64url(secrets.token_bytes(32))
                # Shown on the phone and at the computer: the person checks that the phone in their hand is the
                # one asking, not another device that saw the same QR.
                confirm = f"{secrets.randbelow(1_000_000):06d}"
                match.update(state="confirmed" if match.get("by") else "claimed", claim_digest=digest(new_claim), device_name=clean_name(device_name),
                             confirm_code=confirm, version=version, key=key)
                self._write(data)
                return {"status": "waiting", "claim": new_claim, "confirm_code": confirm}
            if state == "claimed":
                return {"status": "waiting"}
            if state == "used":
                return None   # the token went out once; the receipt stays for `pair`
            if state != "confirmed":
                live.remove(match)
                self._write(data)
                return None
            token = b64url(secrets.token_bytes(32)) if version == 1 else None
            device = {"id": secrets.token_hex(8), "name": match["device_name"], "token_digest": token and digest(token),
                      "key": match.get("key"), "paired_ms": now, "last_seen_ms": None, **({"by": match["by"]} if match.get("by") else {})}
            data["devices"].append(device)
            match.update(state="used", device_id=device["id"])
            self._write(data)
        return {"status": "paired", "device_id": device["id"], **({"token": token} if token else {})}

    def pending(self, code: str) -> dict | None:
        """The computer's view of its own code while it lives, else None: {"state", "device_name", "confirm_code",
        "device_id"}; device_id is set once the state is "used" (this code's phone collected its token)."""
        wanted = digest(code)
        data = self._read()
        now = self.clock()
        for c in data["codes"]:
            if c["expires_ms"] > now and hmac.compare_digest(c["digest"], wanted):
                return {"state": c.get("state", "open"), "device_name": c.get("device_name"),
                        "confirm_code": c.get("confirm_code"), "device_id": c.get("device_id"),
                        "types": c.get("version", 1) > 1}
        return None

    def answer(self, code: str, allow: bool) -> bool:
        """The person's answer for a claimed code. False when the code is gone or not waiting for an answer."""
        wanted = digest(code)
        with self._locked():
            data = self._read()
            for c in data["codes"]:
                if hmac.compare_digest(c["digest"], wanted) and c.get("state") == "claimed" \
                        and c["expires_ms"] > self.clock():
                    c["state"] = "confirmed" if allow else "denied"
                    self._write(data)
                    return True
        return False

    def cancel(self, code: str) -> str | None:
        """The person stopped `pair`: the code stops working at once, whether or not a phone scanned it. Returns the
        state it had ("open", "claimed", "confirmed"), "used" when the phone already has its token (nothing to
        cancel), or None when the code is gone."""
        wanted = digest(code)
        with self._locked():
            data = self._read()
            for c in data["codes"]:
                if hmac.compare_digest(c["digest"], wanted) and c["expires_ms"] > self.clock():
                    state = c.get("state", "open")
                    if state in ("open", "claimed", "confirmed"):
                        c["state"] = "denied"
                        self._write(data)
                    return state
        return None

    def authenticate(self, token: object) -> dict | None:
        if not isinstance(token, str) or not 1 <= len(token) <= 128:
            return None
        wanted = digest(token)
        data = self._read()
        for device in data["devices"]:
            if device["token_digest"] and hmac.compare_digest(device["token_digest"], wanted):
                return device
        return None

    def phone(self, device_id: object) -> dict | None:
        """A phone of contract 2, known by its key."""
        if not isinstance(device_id, str):
            return None
        return next((d for d in self._read()["devices"] if d["id"] == device_id and d.get("key")), None)

    def listen(self, device_id: str, key: str | None) -> dict | None:
        """The key with which this phone listens while it is locked, or none any more. It lies in the entry of the phone, so whoever takes
        the phone off takes it away with the same writing. The phone as it is then, None when it is not on the list."""
        with self._locked():
            data = self._read()
            device = next((d for d in data["devices"] if d["id"] == device_id and d.get("key")), None)
            if device is None:
                return None
            if key is None:
                device.pop("listens", None)
            else:
                device["listens"] = {"key": key, "since_ms": self.clock(), "heard_ms": None}
            self._write(data)
            return device

    def listened(self, device_id: str, every_ms: int = 60_000) -> None:
        """Its last call to listen. That is no use of the phone by a person, so `last_seen_ms` stays as it is."""
        with self._only_a_help(), self._locked():
            data = self._read()
            its = next((d["listens"] for d in data["devices"] if d["id"] == device_id and d.get("listens")), None)
            if its and (its["heard_ms"] or 0) + every_ms <= self.clock():
                its["heard_ms"] = self.clock()
                self._write(data)
                self.unkept = False

    def touch(self, device_id: str, every_ms: int = 60_000) -> None:
        """Record last use, at most once per `every_ms`, so reads do not rewrite the file each time."""
        with self._only_a_help(), self._locked():
            data = self._read()
            now = self.clock()
            for device in data["devices"]:
                if device["id"] == device_id and (device["last_seen_ms"] or 0) + every_ms <= now:
                    device["last_seen_ms"] = now
                    self._write(data)
                    self.unkept = False
                    break

    @contextlib.contextmanager
    def _only_a_help(self):
        """A time that is written down for the owner, and no more: a disk that is full must not make this computer silent for its phones."""
        try:
            yield
        except OSError as error:
            if not self.unkept:   # once, and not with every call
                print(f"kovan-app: nothing can be written in {self.dir}: {error.strerror or error}. Phones can look, and a message cannot be "
                      "sent before there is room again", file=sys.stderr, flush=True)
            self.unkept = True

    def devices(self) -> list[dict]:
        return [{**{k: d[k] for k in ("id", "name", "paired_ms", "last_seen_ms")}, **({"introduced_by": d["by"]} if d.get("by") else {}),
                 **({"listens": {k: d["listens"][k] for k in ("since_ms", "heard_ms")}} if d.get("listens") else {})}
                for d in self._read()["devices"]]

    def revoke(self, device_id: str) -> bool:
        with self._locked():
            data = self._read()
            kept = [d for d in data["devices"] if d["id"] != device_id]
            if len(kept) == len(data["devices"]):
                return False
            data["devices"] = kept
            self._write(data)
        return True
