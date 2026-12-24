"""Letters of another alphabet that look like Latin ones: "раypal.com" with a Cyrillic "ра". They are named, never forbidden,
since nobody can say from here what was meant. The host finds them, so that every phone says the same."""

from __future__ import annotations

import re
import unicodedata

# Letters that a person takes for a Latin one in most fonts, and the one that they are taken for.
SCRIPTS = {
    "Cyrillic": ("аеорсухіјѕһԁԛԝӏкАВЕКМНОРСТУХІЈЅԚԜҮ", "aeopcyxijshdqwlkABEKMHOPCTYXIJSQWY"),
    "Greek": ("αονρικυχγϲϳΑΒΕΖΗΙΚΜΝΟΡΤΥΧϹͿ", "aovpikuxycjABEZHIKMNOPTYXCJ"),
    "Armenian": ("օոսհցզքգԼՍՏ", "onuhgqpqLUS"),
    "Cherokee": ("ᎪᎬᎠᎡᎢᎻᎫᏦᏞᎷᏢᏒᏚᎳᏃᏴ", "AEDRTHJKLMPRSWZB"),
    # Unicode calls them Latin, and no alphabet of a language here has them. The Turkish ı is not among them.
    "other": ("ɑɡɩɪʟʀɴʏʙʜ", "agiILRNYBH"),
}
SIGNS = dict(zip("∕⁄⧸∶꞉∣ǀ‐‑−․", "///::||---."))   # noqa: B905 - an old Python has to come as far as our word about it
LIKE = {ord(sign): (looks, script) for script, (signs, latin) in SCRIPTS.items() for sign, looks in zip(signs, latin)}  # noqa: B905
WORD = re.compile(r"[^\W_]+")
PROGRAM = re.compile(r"(?:^|(?<=[;|&(]))\s*([^\s;|&()]+)")
MOST = 5


def plain(sign: str) -> str | None:
    """The one ASCII sign that this one is another form of: a full-width "ｃ" or "／", a mathematical "𝐜", a Greek ";"."""
    one = unicodedata.normalize("NFKC", sign)
    return one if len(one) == 1 and one.isascii() and one != sign and not one.isdigit() and not one.isspace() else None


def like(sign: str) -> tuple[str, str] | None:
    """(the Latin letter that it looks like, whose letter it is)."""
    if sign.isascii():
        return None
    if found := LIKE.get(ord(sign)):
        return found
    one = plain(sign)
    return (one, "other") if one and one.isalpha() else None


def like_sign(sign: str) -> str | None:
    """The sign of a command that it looks like. A "/" that is none leads to another computer than one reads."""
    return None if sign.isalpha() else SIGNS.get(sign) or plain(sign)


def alikes(text: str, command: bool = False) -> list[dict]:
    """What reads as something else. A word that holds such letters beside Latin ones, or that consists of them in a name that
    goes on in Latin ("аррӏе.com"), or, in a command, where the name of a program stands. And a piece with Latin letters and
    a sign that only looks like one of a command, as a whole. What is written in another alphabet as a whole is none."""
    found: dict[str, dict] = {}
    programs = set(PROGRAM.findall(text)) if command else set()

    def name(what: str, script: str) -> None:
        odd = dict.fromkeys(sign for sign in what if like(sign) or like_sign(sign))
        found[what] = {"word": what[:80], "letters": "".join(odd)[:20], "script": script,
                       "reads": "".join((like(sign) or (like_sign(sign) or sign,))[0] for sign in what)[:80]}
    for piece in text.split():
        if piece.isascii() or len(found) >= MOST:
            continue
        latin_piece = any(is_latin(sign) for sign in piece)
        if latin_piece and any(like_sign(sign) for sign in piece):
            name(piece, "other")
            continue
        for word in WORD.findall(piece):
            odd = [its for sign in word if (its := like(sign))]
            rest = [sign for sign in word if not like(sign)]
            whole = not any(sign.isalpha() for sign in rest) and (latin_piece or word in programs)
            if odd and (any(is_latin(sign) for sign in rest) or whole):
                name(word, odd[0][1])
    return list(found.values())[:MOST]


def is_latin(sign: str) -> bool:
    return sign.isalpha() and (sign.isascii() or (like(sign) is None and unicodedata.name(sign, "").startswith("LATIN ")))
