"""ChaCha20-Poly1305 of RFC 8439, for sealing only: Python has none of its own, and openssl's commands offer none.

A phone opens it with Apple's CryptoKit. The host never opens anything with this, and it seals short texts of its own, one
at a time, so how long it takes says nothing to anybody. tests/seal-rfc8439.json has the examples of the RFC."""

from __future__ import annotations

import struct

WORD = 0xFFFFFFFF
ROUNDS = ((0, 4, 8, 12), (1, 5, 9, 13), (2, 6, 10, 14), (3, 7, 11, 15), (0, 5, 10, 15), (1, 6, 11, 12), (2, 7, 8, 13), (3, 4, 9, 14))


def block(key: bytes, counter: int, nonce: bytes) -> bytes:
    """64 bytes of the stream (2.3)."""
    if len(key) != 32 or len(nonce) != 12 or not 0 <= counter <= WORD:
        raise ValueError("a key of 32 bytes, a nonce of 12 and a counter of 32 bits")
    begin = struct.unpack("<16I", b"expand 32-byte k" + key + struct.pack("<I", counter) + nonce)
    s = list(begin)
    for _ in range(10):
        for a, b, c, d in ROUNDS:
            for first, second, left in ((a, d, 16), (c, b, 12), (a, d, 8), (c, b, 7)):
                s[first] = (s[first] + s[b if first == a else d]) & WORD
                mixed = s[second] ^ s[first]
                s[second] = (mixed << left | mixed >> 32 - left) & WORD
    return struct.pack("<16I", *((x + y) & WORD for x, y in zip(s, begin, strict=True)))


def stream(key: bytes, counter: int, nonce: bytes, text: bytes) -> bytes:
    """The text under the stream (2.4)."""
    pad = b"".join(block(key, counter + n, nonce) for n in range((len(text) + 63) // 64))
    return bytes(x ^ y for x, y in zip(text, pad, strict=False))


def tag(key: bytes, data: bytes) -> bytes:
    """Poly1305 (2.5). `key` is used for this one text and never again."""
    r, s, sum = int.from_bytes(key[:16], "little") & 0x0FFFFFFC0FFFFFFC0FFFFFFC0FFFFFFF, int.from_bytes(key[16:32], "little"), 0
    for at in range(0, len(data), 16):
        sum = (sum + int.from_bytes(data[at:at + 16] + b"\x01", "little")) * r % (2 ** 130 - 5)
    return ((sum + s) % 2 ** 128).to_bytes(16, "little")


def seal(key: bytes, nonce: bytes, text: bytes, bound: bytes) -> bytes:
    """The sealed text and its tag (2.8). `bound` goes in the open and cannot be changed either."""
    def filled(data: bytes) -> bytes:
        return data + bytes(-len(data) % 16)
    out = stream(key, 1, nonce, text)
    return out + tag(block(key, 0, nonce)[:32], filled(bound) + filled(out) + struct.pack("<QQ", len(bound), len(out)))
