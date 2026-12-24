"""The addresses on which this computer answers its phones: one in the network at home, one of Tailscale.

One handler stands behind all of them, so a signature, a message and a count are the same thing at each. When the network
at home gives this computer another address, the door follows. It follows only inside the network in which it was opened:
in a café or a hotel no port opens by itself."""

from __future__ import annotations

import fcntl
import ipaddress
import os
import re
import subprocess
import sys
import threading
from collections.abc import Callable
from pathlib import Path

from .http import (
    ALLOWED_NETWORKS,
    Server,
    address_is_here,
    check_bind_address,
    lan_address,
)

CHECK_S = 3            # how often the addresses are looked at
NETWORK_EVERY = 5      # and at each how many looks the network itself, which takes two small programs
MISSING_LOOKS = 2      # a Wi-Fi that joins again drops its address for a moment


def is_home(host: str) -> bool:
    """An address that a router gives out. Tailscale's and the loopback never change."""
    return any(ipaddress.IPv4Address(host) in network for network in ALLOWED_NETWORKS[1:4])


def _said(*command: str) -> str:
    try:
        return subprocess.run(command, capture_output=True, text=True, timeout=3, check=False,
                              env={"PATH": "/usr/bin:/bin:/usr/sbin:/sbin", "LC_ALL": "C"}).stdout
    except (OSError, subprocess.SubprocessError):
        return ""


def _routers() -> list[str]:
    if sys.platform == "darwin":
        return re.findall(r"^default\s+(\d+\.\d+\.\d+\.\d+)\s", _said("/usr/sbin/netstat", "-rn", "-f", "inet"), re.M)
    try:   # Linux: the address is a hexadecimal number, last byte first
        rows = [line.split() for line in Path("/proc/net/route").read_text(encoding="ascii").splitlines()[1:]]
    except (OSError, UnicodeError):
        return []
    return [".".join(str(byte) for byte in reversed(bytes.fromhex(row[2]))) for row in rows
            if len(row) > 2 and row[1] == "00000000" and re.fullmatch(r"[0-9A-Fa-f]{8}", row[2])]


def _hardware(router: str) -> str | None:
    if sys.platform == "darwin":
        found = re.search(r" at ([0-9a-f:]{11,17}) on ", _said("/usr/sbin/arp", "-n", router))
        return found.group(1) if found else None
    try:
        rows = [line.split() for line in Path("/proc/net/arp").read_text(encoding="ascii").splitlines()[1:]]
    except (OSError, UnicodeError):
        return None
    return next((row[3] for row in rows if len(row) > 3 and row[0] == router and row[3] != "00:00:00:00:00:00"), None)


def network_of(host: str) -> str | None:
    """Which network an address of this computer is in: its router, by address and by hardware. None: not known now.
    Many homes have a router at 192.168.0.1, so its address alone says nothing."""
    near = [router for router in _routers() if router.split(".")[:2] == host.split(".")[:2] and is_home(router)]
    near.sort(key=lambda router: router.split(".")[:3] != host.split(".")[:3])
    hardware = _hardware(near[0]) if near else None
    return f"{near[0]} {hardware}" if hardware else None


class Door:
    """One address that the person named."""

    def __init__(self, host: str):
        self.host = host
        self.server: Server | None = None
        self.home: str | None = None    # the network in which it was opened first
        self.missing = 0
        self.abroad = 0


class Doors:
    def __init__(self, hosts: list[str], port: int, handler: type, context, *, changed: Callable[[], None] = lambda: None,
                 say: Callable[[str], None] = lambda text: print(text, file=sys.stderr, flush=True),
                 is_here: Callable[[str], bool] = address_is_here, lan: Callable[[], str | None] = lan_address,
                 network: Callable[[str], str | None] = network_of):
        for host in hosts:
            check_bind_address(host)
        self.doors = [Door(host) for host in dict.fromkeys(hosts)]
        self.port, self.handler, self.context = port, handler, context
        self.changed, self.say = changed, say
        self.is_here, self.lan, self.network = is_here, lan, network
        self.looks = 0
        self.lock = threading.Lock()
        handler.addresses, handler.ways = self.addresses, self.ways

    def open(self) -> bool:
        """Opens what is here now. False: nothing is. A port that another program holds is an error of its own."""
        for door in self.doors:
            if self.is_here(door.host):
                self._open(door, door.host)
        return any(door.server for door in self.doors)

    def addresses(self) -> list[dict]:
        """Where a phone finds this computer now. The loopback is for tests and for nobody else."""
        return [{"host": host, "port": self.port} for host in self.hosts() if not host.startswith("127.")]

    def ways(self) -> dict[str, str]:
        """For the check: `ok` while an address of this kind is open, `off` while the one that was named is not. No word: not served."""
        found = {}
        for door in list(self.doors):
            if not door.host.startswith("127."):
                way = "wifi" if is_home(door.host) else "tailscale"
                found[way] = "ok" if door.server or found.get(way) == "ok" else "off"
        return found

    def hosts(self) -> list[str]:
        return [door.host for door in list(self.doors) if door.server]

    def _open(self, door: Door, host: str) -> None:
        server = Server((host, self.port), self.handler, self.context)
        self.port = server.server_address[1]   # the first one may have asked for any free port
        door.host, door.server, door.missing, door.abroad = host, server, 0, 0
        if door.home is None and is_home(host):
            door.home = self.network(host)
        threading.Thread(target=server.serve_forever, name="kovan-app-https", daemon=True).start()

    def _close(self, door: Door) -> None:
        server, door.server = door.server, None
        if server:
            server.shutdown()
            server.server_close()

    def look(self) -> None:
        """One look at all addresses. Everything that changes is said once, in the window and to the phones."""
        self.looks += 1
        with self.lock:
            before = self.hosts()
            for door in self.doors:
                try:
                    self._look(door)
                except OSError as error:   # the port is held by another program for the moment: again at the next look
                    if door.server is None and door.missing == 0:
                        self.say(f"kovan-app: {door.host}:{self.port} cannot be opened: {error.strerror or error}")
                        door.missing = 1
            if self.hosts() != before:
                self.changed()

    def _look(self, door: Door) -> None:
        here = self.is_here(door.host)
        if here and door.server and door.home is None and is_home(door.host):
            door.home = self.network(door.host)   # the router could not be named at the start; soon it can
        if here and door.server and is_home(door.host) and door.home and self.looks % NETWORK_EVERY == 0:
            # The same number can be given out by another router. One strange look may be a Wi-Fi between two states.
            now = self.network(door.host)
            door.abroad = door.abroad + 1 if now not in (None, door.home) else 0
            if door.abroad >= 2:
                self._close(door)
                self.say(f"kovan-app: another network gives this computer {door.host}. That address is closed here"
                         f"{self._rest()}. To answer phones in this network too, start serve again.")
            return
        if here:
            door.missing = 0
            if door.server is None and self._may_open(door, door.host):
                self._open(door, door.host)
                self.say(f"kovan-app: {door.host} is here again: serving https://{door.host}:{self.port}")
            return
        door.missing += 1
        new = self.lan() if is_home(door.host) else None
        if new and new != door.host and new not in self.hosts() and door.home and self.network(new) == door.home:
            old = door.host
            self._close(door)
            self._open(door, new)
            self.say(f"kovan-app: the network gave this computer another address: {old} is {new} now. "
                     f"Serving https://{new}:{self.port}; paired phones find it by themselves.")
        elif door.server and door.missing >= MISSING_LOOKS:
            self._close(door)
            self.say(f"kovan-app: {door.host} is no address of this computer for the moment{self._rest()}. "
                     + ("It opens again when it is back." if door.home or not is_home(door.host)
                        else "Its network could not be named, so start serve again when it is back."))

    def _may_open(self, door: Door, host: str) -> bool:
        # Without a known home every network looks like home. Then a person opens it, and not this program.
        return not is_home(host) or (door.home is not None and self.network(host) == door.home)

    def _rest(self) -> str:
        hosts = self.hosts()
        return f"; phones reach it at {' and '.join(hosts)}" if hosts else "; no phone reaches it now"

    def close(self) -> None:
        with self.lock:
            for door in self.doors:
                self._close(door)

    def serve_until(self, stopped: threading.Event, check_s: float = CHECK_S) -> None:
        while not stopped.wait(check_s):
            self.look()


class OneServer:
    """Only one serve on a state folder. A second one would have a memory of its own for the messages it has typed and the
    signatures it has seen, and each would count once more."""

    def __init__(self, state: Path):
        self.file = os.open(state / "serve.lock", os.O_RDWR | os.O_CREAT | os.O_CLOEXEC | os.O_NOFOLLOW, 0o600)
        try:
            fcntl.flock(self.file, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            os.close(self.file)
            raise RuntimeError("kovan-app serve runs already with this state folder; stop it first (Ctrl-C there)") from None

    def leave(self) -> None:
        os.close(self.file)   # the lock goes with it, also when this program is killed
