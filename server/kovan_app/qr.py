"""A small QR Code encoder (ISO/IEC 18004): byte mode, error correction level M, versions 1-10 (up to 213 bytes).

Written from the standard, following the structure of Project Nayuki's reference implementation (MIT). Enough for one
pairing link; no third-party package is needed on the computer."""

from __future__ import annotations

import struct
import zlib

ECC_CODEWORDS_M = [None, 10, 16, 26, 18, 24, 16, 18, 22, 22, 26]
BLOCKS_M = [None, 1, 1, 1, 2, 2, 4, 4, 4, 5, 5]
FORMAT_BITS_M = 0
MAX_VERSION = 10


def _raw_modules(ver: int) -> int:
    result = (16 * ver + 128) * ver + 64
    if ver >= 2:
        align = ver // 7 + 2
        result -= (25 * align - 10) * align - 55
        if ver >= 7:
            result -= 36
    return result


def _data_codewords(ver: int) -> int:
    return _raw_modules(ver) // 8 - ECC_CODEWORDS_M[ver] * BLOCKS_M[ver]


def _gf_mul(x: int, y: int) -> int:
    z = 0
    for i in reversed(range(8)):
        z = (z << 1) ^ ((z >> 7) * 0x11D)
        z ^= ((y >> i) & 1) * x
    return z


def _rs_divisor(degree: int) -> list[int]:
    result = [0] * (degree - 1) + [1]
    root = 1
    for _ in range(degree):
        for j in range(degree):
            result[j] = _gf_mul(result[j], root)
            if j + 1 < degree:
                result[j] ^= result[j + 1]
        root = _gf_mul(root, 0x02)
    return result


def _rs_remainder(data: list[int], divisor: list[int]) -> list[int]:
    result = [0] * len(divisor)
    for b in data:
        factor = b ^ result.pop(0)
        result.append(0)
        for i, coef in enumerate(divisor):
            result[i] ^= _gf_mul(coef, factor)
    return result


def version_for(length: int) -> int | None:
    """The smallest version that holds `length` bytes, or None when even version MAX_VERSION is too small."""
    for ver in range(1, MAX_VERSION + 1):
        count_bits = 8 if ver <= 9 else 16
        if 4 + count_bits + 8 * length <= _data_codewords(ver) * 8:
            return ver
    return None


class QR:
    def __init__(self, data: bytes):
        ver = version_for(len(data))
        if ver is None:
            raise ValueError(f"{len(data)} bytes do not fit in a version {MAX_VERSION} QR code")
        count_bits = 8 if ver <= 9 else 16
        self.version, self.size = ver, ver * 4 + 17
        self.modules = [[False] * self.size for _ in range(self.size)]
        self.function = [[False] * self.size for _ in range(self.size)]
        self._draw_function_patterns()
        codewords = self._codewords(data, count_bits)
        self._draw_codewords(self._add_ecc_and_interleave(codewords))
        self.mask = min(range(8), key=self._penalty_for)
        self._apply_mask(self.mask)
        self._draw_format_bits(self.mask)

    # Function patterns -------------------------------------------------------------------------------------------
    def _set(self, x: int, y: int, dark: bool) -> None:
        self.modules[y][x] = dark
        self.function[y][x] = True

    def _alignment_positions(self) -> list[int]:
        if self.version == 1:
            return []
        count = self.version // 7 + 2
        step = (self.version * 8 + count * 3 + 5) // (count * 4 - 4) * 2
        return list(reversed([self.size - 7 - i * step for i in range(count - 1)] + [6]))

    def _draw_function_patterns(self) -> None:
        for i in range(self.size):
            self._set(6, i, i % 2 == 0)
            self._set(i, 6, i % 2 == 0)
        for cx, cy in ((3, 3), (self.size - 4, 3), (3, self.size - 4)):
            for dy in range(-4, 5):
                for dx in range(-4, 5):
                    x, y = cx + dx, cy + dy
                    if 0 <= x < self.size and 0 <= y < self.size:
                        self._set(x, y, max(abs(dx), abs(dy)) not in (2, 4))
        positions = self._alignment_positions()
        last = len(positions) - 1
        for i, x in enumerate(positions):
            for j, y in enumerate(positions):
                if (i, j) in ((0, 0), (0, last), (last, 0)):
                    continue
                for dy in range(-2, 3):
                    for dx in range(-2, 3):
                        self._set(x + dx, y + dy, max(abs(dx), abs(dy)) != 1)
        self._draw_format_bits(0)   # reserves the format area; redrawn with the chosen mask at the end
        if self.version >= 7:
            rem = self.version
            for _ in range(12):
                rem = (rem << 1) ^ ((rem >> 11) * 0x1F25)
            bits = self.version << 12 | rem
            for i in range(18):
                dark = (bits >> i) & 1 != 0
                a, b = self.size - 11 + i % 3, i // 3
                self._set(a, b, dark)
                self._set(b, a, dark)

    def _draw_format_bits(self, mask: int) -> None:
        data = FORMAT_BITS_M << 3 | mask
        rem = data
        for _ in range(10):
            rem = (rem << 1) ^ ((rem >> 9) * 0x537)
        bits = (data << 10 | rem) ^ 0x5412

        def bit(i):
            return (bits >> i) & 1 != 0

        for i in range(6):
            self._set(8, i, bit(i))
        self._set(8, 7, bit(6))
        self._set(8, 8, bit(7))
        self._set(7, 8, bit(8))
        for i in range(9, 15):
            self._set(14 - i, 8, bit(i))
        for i in range(8):
            self._set(self.size - 1 - i, 8, bit(i))
        for i in range(8, 15):
            self._set(8, self.size - 15 + i, bit(i))
        self._set(8, self.size - 8, True)

    # Data --------------------------------------------------------------------------------------------------------
    def _codewords(self, data: bytes, count_bits: int) -> list[int]:
        bits: list[int] = []

        def append(value, length):
            bits.extend((value >> i) & 1 for i in reversed(range(length)))

        append(0b0100, 4)
        append(len(data), count_bits)
        for byte in data:
            append(byte, 8)
        capacity = _data_codewords(self.version) * 8
        append(0, min(4, capacity - len(bits)))
        append(0, -len(bits) % 8)
        pad = 0xEC
        while len(bits) < capacity:
            append(pad, 8)
            pad ^= 0xEC ^ 0x11
        return [int("".join(map(str, bits[i:i + 8])), 2) for i in range(0, len(bits), 8)]

    def _add_ecc_and_interleave(self, data: list[int]) -> list[int]:
        blocks_n, ecc_len = BLOCKS_M[self.version], ECC_CODEWORDS_M[self.version]
        raw = _raw_modules(self.version) // 8
        short_n = blocks_n - raw % blocks_n
        short_len = raw // blocks_n
        divisor = _rs_divisor(ecc_len)
        blocks, k = [], 0
        for i in range(blocks_n):
            chunk = data[k:k + short_len - ecc_len + (0 if i < short_n else 1)]
            k += len(chunk)
            ecc = _rs_remainder(chunk, divisor)
            if i < short_n:
                chunk = chunk + [0]
            blocks.append(chunk + ecc)
        result = []
        for i in range(len(blocks[0])):
            for j, block in enumerate(blocks):
                if i != short_len - ecc_len or j >= short_n:
                    result.append(block[i])
        return result

    def _draw_codewords(self, data: list[int]) -> None:
        i = 0
        right = self.size - 1
        while right >= 1:
            if right == 6:
                right = 5
            for vert in range(self.size):
                for j in range(2):
                    x = right - j
                    upward = ((right + 1) & 2) == 0
                    y = self.size - 1 - vert if upward else vert
                    if not self.function[y][x] and i < len(data) * 8:
                        self.modules[y][x] = (data[i >> 3] >> (7 - (i & 7))) & 1 != 0
                        i += 1
            right -= 2

    # Masks -------------------------------------------------------------------------------------------------------
    @staticmethod
    def _mask_bit(mask: int, x: int, y: int) -> bool:
        return [
            (x + y) % 2 == 0, y % 2 == 0, x % 3 == 0, (x + y) % 3 == 0,
            (x // 3 + y // 2) % 2 == 0, x * y % 2 + x * y % 3 == 0,
            (x * y % 2 + x * y % 3) % 2 == 0, ((x + y) % 2 + x * y % 3) % 2 == 0,
        ][mask]

    def _apply_mask(self, mask: int) -> None:
        for y in range(self.size):
            for x in range(self.size):
                if not self.function[y][x] and self._mask_bit(mask, x, y):
                    self.modules[y][x] = not self.modules[y][x]

    def _penalty_for(self, mask: int) -> int:
        self._apply_mask(mask)
        self._draw_format_bits(mask)
        score = self._penalty()
        self._apply_mask(mask)   # XOR again restores the unmasked symbol
        return score

    def _penalty(self) -> int:
        m, n = self.modules, self.size
        score = 0
        lines = [m[y] for y in range(n)] + [[m[y][x] for y in range(n)] for x in range(n)]
        finder = [True, False, True, True, True, False, True]
        for line in lines:
            run, colour = 0, None
            for cell in line + [None]:
                if cell == colour:
                    run += 1
                else:
                    if run >= 5:
                        score += run - 2
                    run, colour = 1, cell
            padded = [False] * 4 + line + [False] * 4
            for i in range(len(padded) - 6):
                if padded[i:i + 7] == finder and (padded[max(0, i - 4):i] == [False] * 4
                                                  or padded[i + 7:i + 11] == [False] * 4):
                    score += 40
        for y in range(n - 1):
            for x in range(n - 1):
                if m[y][x] == m[y][x + 1] == m[y + 1][x] == m[y + 1][x + 1]:
                    score += 3
        dark, total = sum(map(sum, m)), n * n
        score += max(0, (abs(dark * 20 - total * 10) + total - 1) // total - 1) * 10
        return score

    # Output ------------------------------------------------------------------------------------------------------
    def terminal(self, border: int = 4) -> str:
        """Two module rows per text line with half blocks; dark modules black on a white field (ANSI colours)."""
        size = self.size + 2 * border

        def dark(x, y):
            x, y = x - border, y - border
            return 0 <= x < self.size and 0 <= y < self.size and self.modules[y][x]

        lines = []
        for y in range(0, size, 2):
            row = []
            for x in range(size):
                top, bottom = dark(x, y), (y + 1 < size and dark(x, y + 1))
                row.append(f"\x1b[{30 if top else 97};{40 if bottom else 107}m▀")
            lines.append("".join(row) + "\x1b[0m")
        return "\n".join(lines)

    def png(self, scale: int = 8, border: int = 4) -> bytes:
        """A greyscale PNG of the symbol, for tests and for showing on a screen without a terminal."""
        size = (self.size + 2 * border) * scale
        rows = []
        for py in range(size):
            y = py // scale - border
            row = bytearray([0])
            for px in range(size):
                x = px // scale - border
                on = 0 <= x < self.size and 0 <= y < self.size and self.modules[y][x]
                row.append(0 if on else 255)
            rows.append(bytes(row))

        def chunk(kind, body):
            return struct.pack(">I", len(body)) + kind + body + struct.pack(">I", zlib.crc32(kind + body))

        header = struct.pack(">IIBBBBB", size, size, 8, 0, 0, 0, 0)
        return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(b"".join(rows), 9))
                + chunk(b"IEND", b""))
