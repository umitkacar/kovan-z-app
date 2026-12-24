"""The way of an alert from a computer without a key of Apple's push service to one that has it.

A phone that is paired with both has introduced them: it brings the addresses of the other one, the fingerprint of its
certificate and a slip. The slip is shown to nobody but the computer with that certificate, and it is compared before the first
byte goes out: the same address belongs to another computer in another network."""

from __future__ import annotations

import contextlib
import hashlib
import hmac
import ipaddress
import json
import re
import socket
import ssl
import time

from .signed import raw
from .store import clean_name

# Where computers of a person are: the network at home, and Tailscale's.
OURS = tuple(ipaddress.IPv4Network(net) for net in ("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "100.64.0.0/10"))
PATH = "/v2/pass"
PRINT = re.compile(r"[0-9a-f]{64}")
ADDRESSES = 4
CONNECT_S = 2.0
REACH_S = 4.0        # for all addresses together. The phone waits ten seconds for its answer
ANSWER_S = 15.0      # for the whole answer: the other one speaks with Apple meanwhile
ANSWER_MAX = 16_384
# What the other computer can say about itself. A word of tomorrow is none of them.
WHYS = ("no_key", "other_app", "refused", "address", "no_way", "closed")


class Silent(Exception):
    """Nobody with this certificate was reached, and nothing was said to anybody."""


class Unheard(Exception):
    """It was told, and no answer came. It may have done what it was told."""


def places(found: object) -> list[dict]:
    """The addresses out of what somebody says they are; what cannot be one of ours is left out."""
    good = []
    for one in found if isinstance(found, list) else []:
        host, port = (one.get("host"), one.get("port")) if isinstance(one, dict) else (None, None)
        with contextlib.suppress(ValueError):
            if isinstance(host, str) and type(port) is int and 0 < port < 65_536 and any(ipaddress.IPv4Address(host) in net for net in OURS):
                good.append({"host": host, "port": port})
    return good


def checked(by: object, mine: str, is_here) -> dict:
    """What a phone says about the other computer. ValueError: it is not one, or it is this one."""
    if not isinstance(by, dict):
        raise ValueError("no computer")
    print_, slip, said = by.get("fingerprint"), by.get("slip"), by.get("addresses")
    good = places(said)
    if not isinstance(print_, str) or not PRINT.fullmatch(print_) or print_ == mine or len(raw(slip) or b"") != 32 \
            or not good or not isinstance(said, list) or len(good) != len(said) or len(good) > ADDRESSES or any(is_here(one["host"]) for one in good):
        raise ValueError("no computer, or this one")
    return {"fingerprint": print_, "name": clean_name(by.get("name")), "addresses": good, "slip": slip}


class Ways:
    """Where each of the other computers was found last. In memory: the phone brings its addresses anew at each start of the app."""

    def __init__(self):
        self.known: dict[str, list[dict]] = {}

    def tell(self, by: dict, body: dict, even: bool = False) -> tuple[int, dict]:
        """(status, answer) of the other computer. `even`: a phone waits for the word, so that nobody was there is said after the
        same time whatever stood at the address; else a phone could find out by this computer what does."""
        begin = time.monotonic()
        line = self._reached(by, begin + REACH_S)
        if line is None:
            if even:
                time.sleep(max(0.0, begin + REACH_S - time.monotonic()))
            raise Silent
        try:
            status, said = answered(line, json.dumps(body, separators=(",", ":")).encode())
        except (OSError, ValueError, RecursionError):
            raise Unheard from None
        finally:
            line.close()
        if learned := places(said.get("addresses")):
            self.known[by["fingerprint"]] = [*self.known.get(by["fingerprint"], [])[:1], *learned][:ADDRESSES + 1]
        return status, said

    def _reached(self, by: dict, end: float) -> ssl.SSLSocket | None:
        """The first address behind which the right certificate stands."""
        all = [*self.known.get(by["fingerprint"], []), *by["addresses"]]
        for n, one in enumerate(all):
            left = end - time.monotonic()
            if one in all[:n] or left <= 0:
                continue
            with contextlib.suppress(OSError, ValueError):   # ssl's errors are of this kind too
                line = pinned(one, by["fingerprint"], min(CONNECT_S, left))
                self.known[by["fingerprint"]] = [one, *(other for other in self.known.get(by["fingerprint"], []) if other != one)]
                return line
        return None


def answered(line: ssl.SSLSocket, data: bytes) -> tuple[int, dict]:
    """One call and its answer. The time is that of the whole of it: a computer that hangs can send a letter now and then for hours,
    and whoever waits here has other alerts to bring. The line ends with the answer."""
    end, said = time.monotonic() + ANSWER_S, b""
    line.settimeout(ANSWER_S)
    line.sendall(b"POST %s HTTP/1.1\r\nHost: other\r\nConnection: close\r\nContent-Type: application/json\r\nContent-Length: %d\r\n\r\n%s"
                 % (PATH.encode(), len(data), data))
    while len(said) < ANSWER_MAX:
        left = end - time.monotonic()
        if left <= 0:
            raise TimeoutError
        line.settimeout(left)
        piece = line.recv(ANSWER_MAX - len(said))
        if not piece:
            break
        said += piece
    head, _, text = said.partition(b"\r\n\r\n")
    status, its = re.match(rb"HTTP/1\.[01] ([0-9]{3}) ", head), json.loads(text)
    if status is None or not isinstance(its, dict):
        raise ValueError
    return int(status[1]), its


def pinned(one: dict, print_: str, seconds: float) -> ssl.SSLSocket:
    """A line to the computer with this certificate. No authority has signed it: the phone has seen it, and brought its fingerprint."""
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
    context.check_hostname, context.verify_mode = False, ssl.CERT_NONE
    context.minimum_version = ssl.TLSVersion.TLSv1_2
    plain = socket.create_connection((one["host"], one["port"]), timeout=seconds)
    try:
        line = context.wrap_socket(plain)   # its time is that of the socket, for the whole handshake
    except BaseException:
        plain.close()
        raise
    if not hmac.compare_digest(hashlib.sha256(line.getpeercert(binary_form=True) or b"").hexdigest(), print_):
        line.close()
        raise ssl.SSLError("another certificate")
    return line


def why(status: int, said: dict) -> str | None:
    """What the answer means for the phone. None: it is good. `later`: too much at the moment."""
    if status == 200:
        its = said.get("passing")
        if isinstance(its, dict):
            return None if its.get("state") == "on" else its["why"] if its.get("why") in WHYS else "no_way"
        return None if said.get("result") == "sent" else "no_way"
    if status in (403, 404):   # it knows no such slip (any more), or is an older one that knows none at all
        return "no_slip"
    if status == 409:
        return said["why"] if said.get("why") in WHYS else "no_way"
    return "later"
