"""Files from the phone. What a file may be; then the real host over TLS with a stand-in for the agent; then Claude Code
herself, who must have the file in front of her."""

import contextlib
import hashlib
import http.client
import io
import json
import os
import secrets
import struct
import sys
import tempfile
import threading
import time
import unittest
import uuid
import zlib
from pathlib import Path
from urllib.parse import quote

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_say  # noqa: E402
from kovan_app import cli, files  # noqa: E402

V2 = Path(__file__).resolve().parent / "contract" / "v2"


def png():
    def chunk(kind, data):
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", 8, 8, 8, 2, 0, 0, 0)) + chunk(
        b"IDAT", zlib.compress((b"\0" + b"\xff\x80\0" * 8) * 8)) + chunk(b"IEND", b"")


def jpeg(*tags, order="<", start=8, more=b""):
    """The head of a photo whose Exif has these tags."""
    tiff = {"<": b"II*\0", ">": b"MM\0*"}[order] + struct.pack(order + "I", start) + bytes(start - 8) + struct.pack(
        order + "H", len(tags)) + b"".join(struct.pack(order + "HHII", tag, 4, 1, 0) for tag in tags) + bytes(4)
    part = b"Exif\0\0" + tiff
    return b"\xff\xd8\xff\xe1" + struct.pack(">H", len(part) + 2) + part + PICTURE + more + b"\xff\xd9"


PICTURE = b"\xff\xda\0\x08\1\1\0\0\x3f\0\0\0"


class Kinds(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.path = Path(holder.name) / "x"

    def kind(self, data):
        self.path.write_bytes(data)
        try:
            return files.kind_of(self.path)
        except files.BadFile as bad:
            return f"bad {bad}"
        except files.TooLong:
            return "too long"

    def test_what_it_is_stands_in_the_file(self):
        for data, want in ((png(), "png"), (jpeg(0x0112), "jpeg"), (b"%PDF-1.7\n...", "pdf"), ("Günaydın,\r\n\tşğü 🐝\n\f".encode(), "text"),
                           (b"\xef\xbb\xbfwith a mark", "text"), (b"#!/bin/sh\necho", "text"), (b"MZ\x90\0", "bad kind"), (b"PK\3\4", "bad kind"),
                           (b"a\0b", "bad kind"), (b"\xff\xfea\0", "bad kind"), ("a\u202eb".encode(), "bad kind"), (b"\x1b[31mred", "bad kind"),
                           (b" %PDF-", "text"), (b"a" * files.TEXT_MAX, "text"), (b"a" * (files.TEXT_MAX + 1), "too long"),
                           (b"a\0" * files.TEXT_MAX, "bad kind")):
            self.assertEqual(self.kind(data), want, data[:20])

    def test_a_photo_that_says_where_it_was_taken(self):
        for data in (jpeg(0x8825), jpeg(0x0112, 0x8825), jpeg(0x0112, 0x8825, order=">"), jpeg(0x8825, start=40),
                     jpeg(0x0112, more=jpeg(0x8825)), jpeg(0x0112, more=b'<x exif:GPSLatitude="1"/>'),
                     png() + b"eXIf" + jpeg(0x8825)[12:]):
            self.assertEqual(self.kind(data), "bad place", data[:40])
        for data in (jpeg(), jpeg(0x0112, 0x8769), *(jpeg(more=b"Exif\0\0" + odd) for odd in (b"II*\0\xff\xff\xff\xff", b"II", b"??", b"II*\0\x08\0\0\0\xff\xff"))):
            self.assertEqual(self.kind(data), "jpeg", data[:40])

    def test_a_photo_must_be_one(self):
        whole = jpeg(0x0112)
        cut, filled = whole.index(PICTURE), whole.index(PICTURE)
        for data in (whole[:cut], whole[:cut + 3], b"\xff\xd8\xff", whole[:cut] + b"x" + whole[cut:], b"\xff\xd8\xff\xe1\0\1" + whole[2:],
                     b"\xff\xd8\xff" + b"x" * 90, png()[:30], png()[:8] + png()[33:], png()[:8] + b"\xff" * 50):
            self.assertEqual(self.kind(data), "bad broken", data[:40])
        self.assertEqual(self.kind(whole[:filled] + b"\xff\xff" + whole[filled:]), "jpeg")

    def test_a_photo_that_was_made_to_keep_us_busy(self):
        block = b"Exif\0\0II*\0\x08\0\0\0\xff\xff"
        for photo in (jpeg(more=(block + bytes(400)) * 2_000 + bytes(800_000)), jpeg(more=block * 600_000)[:files.SIZE_MAX],
                      b"\xff\xd8" + b"\xff\xe1\0\2" * 2_000_000, png()[:33] + b"\0\0\0\0tEXt\0\0\0\0" * 700_000):
            start = time.process_time()   # what it costs, whoever else works on this computer
            self.kind(photo)
            self.assertLess(time.process_time() - start, 8, len(photo))


class Sent(test_say.Disturbed):
    for name in dir(test_say.Disturbed):
        if name.startswith("test_"):
            locals()[name] = None
    del name

    def setUp(self):
        super().setUp()
        self.files = self.server.RequestHandlerClass.files
        self.folder = self.tmp / "phones" / "files"

    def put(self, data=None, name="photo.png", id=None, phone=None, digest=None, length=None, body=None, **headers):
        """(status, answer). `body` when other bytes go than were announced."""
        phone, data = phone or self.phone, png() if data is None else data
        digest = digest or hashlib.sha256(data).hexdigest()
        target = f"/v2/file?id={id or uuid.uuid4()}&name={quote(name)}"
        conn = http.client.HTTPSConnection(*phone.address, context=phone.context, timeout=20)
        try:
            conn.putrequest("POST", target)
            for key, value in {**phone.headers("POST", target, data), "Kovan-Body": digest,
                               "Content-Length": str(len(data) if length is None else length), **headers}.items():
                conn.putheader(key, value)
            conn.endheaders()
            conn.send(data if body is None else body)
            reply = conn.getresponse()
            return reply.status, json.loads(reply.read())
        finally:
            conn.close()

    def breaks_off(self):
        """A line that breaks after half of the file."""
        target = f"/v2/file?id={uuid.uuid4()}&name=x"
        conn = http.client.HTTPSConnection(*self.phone.address, context=self.phone.context, timeout=5)
        conn.request("POST", target, png()[:20], {**self.phone.headers("POST", target, png()), "Kovan-Body": hashlib.sha256(png()).hexdigest(),
                                                  "Content-Length": str(len(png()))})
        self.until(lambda: self.here())
        self.assertTrue(self.here()[0].endswith(".part"))
        conn.close()
        self.until(lambda: not self.files.coming)

    def until(self, true):
        end = time.monotonic() + 5
        while not true() and time.monotonic() < end:
            time.sleep(0.01)
        self.assertTrue(true())

    def here(self):
        return sorted(os.listdir(self.folder)) if self.folder.exists() else []

    def tell(self, who, ids, text="What is this?", id=None, phone=None):
        return (phone or self.phone).ask("POST", "/v2/say", {"id": id or str(uuid.uuid4()), "pin": who[0], "process": who[1],
                                                             "text": text, "files": ids})

    def example(self, name):
        reply = json.loads((V2 / f"{name}.json").read_text())["reply"]
        return reply["status"], reply["body"]

    def test_a_file_and_the_words_that_go_with_it(self):
        id, other = str(uuid.uuid4()).upper(), str(uuid.uuid4())
        self.assertEqual(self.put(id=id, name="Ada\u202e's \"photo\"\n.png"),
                         (200, {"version": 2, "file": {"id": id, "name": "Ada's \"photo\".png", "kind": "png", "size": len(png())}}))
        self.assertEqual(self.put(b"%PDF-1.4 x", id=other)[1]["file"]["kind"], "pdf")
        self.assertEqual([os.stat(p).st_mode & 0o777 for p in (self.folder, *self.folder.iterdir())], [0o700, 0o600, 0o600])
        who, said = self.agent(), str(uuid.uuid4())
        self.assertEqual(self.tell(who, [id.lower(), other], id=said), (200, {"version": 2, "result": "sent"}))
        typed = self.log().decode()
        self.assertRegex(typed, rf'^\x1b\[200~@"{self.folder}/[0-9a-f]{{16}}\.png" @"{self.folder}/[0-9a-f]{{16}}\.pdf"\n'
                                r'What is this\?\x1b\[201~\r$')
        self.assertEqual(self.tell(who, [id, other], id=said)[1]["result"], "sent", "the same id again")
        self.assertEqual(self.tell(who, [id], id=said)[0], 400, "with other files it is another message")
        self.assertEqual(self.tell(who, [], id=said)[0], 400)
        clock = self.files.clock
        self.files.clock = lambda: clock() + files.REST_S * 1000 + 1
        for again in (lambda: self.phone.ask("POST", "/v2/file/forget", {"id": id}), lambda: self.put(id=id)):   # gone, and sent anew
            self.assertEqual(again()[0], 200)
            self.assertEqual(self.tell(who, [id, other], id=said)[1]["result"], "sent", "it stays the same message")
        self.assertEqual(self.log().decode(), typed)

    def test_the_talk_shows_the_name_and_never_the_way(self):
        id, said = str(uuid.uuid4()).upper(), str(uuid.uuid4())
        self.put(id=id, name="Garden.png")
        who = self.agent()
        self.tell(who, [id], id=said)
        line = self.log().decode()[6:-7]
        own = f'Look at @"{self.folder}/0123456789abcdef.png"\nplease'
        note = json.loads(self.note.read_text())
        place = self.tmp / ".claude" / "projects" / "x"
        place.mkdir(parents=True)

        def items():
            now = time.strftime("%Y-%m-%dT%H:%M:%S.500Z", time.gmtime(time.time() + 1))
            (place / f"{note['sessionId']}.jsonl").write_text("".join(json.dumps(
                {"type": "user", "origin": {"kind": "human"}, "message": {"content": t}, "timestamp": now, "cwd": "/"}) + "\n" for t in (line, own)))
            return self.phone.ask("GET", f"/v2/talk?pin={who[0]}&process={who[1]}")[1]["data"]["items"]
        first, second = items()
        self.assertEqual((first["text"], first["files"], first["said"]), ("What is this?", [{"name": "Garden.png", "kind": "png"}], said))
        self.assertEqual((second["text"], "files" in second), (own, False), "what a person wrote stays as it is")
        clock = self.files.clock
        self.files.clock = lambda: clock() + files.REST_S * 1000 + 1
        self.assertEqual(self.phone.ask("POST", "/v2/file/forget", {"id": id})[1]["result"], "forgotten")
        first = items()[0]
        self.assertEqual((first["text"], first["files"], first["said"]), ("What is this?", [{"name": "", "kind": "gone"}], said))

    def test_the_examples_of_a_message_with_files(self):
        """What the example asks for is sent as it stands, and the host answers with the talk of the other one."""
        asked = json.loads((V2 / "say-files.json").read_text())["request"]["body"]
        want = self.example("talk-files")[1]["data"]
        for id, name in zip(asked["files"], ("Garden.jpg", "Second.jpg")):
            self.put(jpeg(), id=id, name=name)
        who = self.agent()
        self.assertEqual(self.phone.ask("POST", "/v2/say", {**asked, "pin": who[0], "process": who[1]}), self.example("say-files"))
        clock = self.files.clock
        self.files.clock = lambda: clock() + files.REST_S * 1000 + 1
        self.phone.ask("POST", "/v2/file/forget", {"id": asked["files"][1]})
        place = self.tmp / ".claude" / "projects" / "x"
        place.mkdir(parents=True)
        (place / f"{json.loads(self.note.read_text())['sessionId']}.jsonl").write_text(json.dumps(
            {"type": "user", "origin": {"kind": "human"}, "message": {"content": self.log().decode()[6:-7]}, "cwd": "/",
             "timestamp": time.strftime("%Y-%m-%dT%H:%M:%S.500Z", time.gmtime(time.time() + 1))}) + "\n")
        data = self.phone.ask("GET", f"/v2/talk?pin={who[0]}&process={who[1]}")[1]["data"]
        self.assertEqual(set(data), set(want))
        self.assertEqual([{**i, "id": "", "at_ms": 0} for i in data["items"]], [{**i, "id": "", "at_ms": 0} for i in want["items"]])

    def test_whoever_is_not_on_the_list_makes_us_read_nothing(self):
        stranger = type(self.phone)(self.tmp, self.server.server_address, self.phone.fingerprint)
        stranger.id = self.phone.id   # knows the id and not the key
        reads, before = [], files.Files.take
        self.addCleanup(setattr, files.Files, "take", before)
        files.Files.take = lambda *a: reads.append(a)
        target = f"/v2/file?id={uuid.uuid4()}&name=x"
        for phone, change in ((stranger, {}), (self.phone, {"Kovan-Body": "0" * 64}), (self.phone, {"Kovan-Device": "0" * 16})):
            conn = http.client.HTTPSConnection(*phone.address, context=phone.context, timeout=5)
            conn.putrequest("POST", target)
            for key, value in {**phone.headers("POST", target, png()), "Kovan-Body": hashlib.sha256(png()).hexdigest(),
                               "Content-Length": "9000000", **change}.items():
                conn.putheader(key, value)
            conn.endheaders()   # and not one byte of the body
            self.assertEqual(conn.getresponse().status, 401)
            conn.close()
        self.assertEqual((reads, self.here()), ([], []))

    def test_a_phone_that_asks_first_hears_when_it_may_send(self):
        def ask(length, id):
            target = f"/v2/file?id={id}&name=x"
            conn = http.client.HTTPSConnection(*self.phone.address, context=self.phone.context, timeout=5)
            self.addCleanup(conn.close)
            conn.putrequest("POST", target)
            for key, value in {**self.phone.headers("POST", target, png()), "Kovan-Body": hashlib.sha256(png()).hexdigest(),
                               "Content-Length": str(length), "Expect": "100-continue"}.items():
                conn.putheader(key, value)
            conn.endheaders()
            return conn
        id = uuid.uuid4()
        conn = ask(len(png()), id)
        self.assertEqual(conn.sock.recv(25), b"HTTP/1.1 100 Continue\r\n\r\n")
        conn.send(png())
        self.assertEqual(conn.getresponse().status, 200)
        self.assertEqual(ask(len(png()), id).getresponse().status, 200, "it is here: nothing has to be sent again")
        self.assertEqual(ask(files.SIZE_MAX + 1, uuid.uuid4()).getresponse().status, 413)

    def test_what_does_not_fit_leaves_nothing(self):
        broken = (400, {"version": 2, "error": "bad_file", "why": "broken"})
        self.assertEqual(self.put(body=png()[:-1] + b"x"), broken, "other bytes than were signed")
        self.breaks_off()
        self.assertEqual(self.put(b"PK\3\4"), (400, {"version": 2, "error": "bad_file", "why": "kind"}))
        self.assertEqual(self.put(jpeg(0x8825)), self.example("bad-file"))
        self.assertEqual(self.put(length=files.SIZE_MAX + 1), self.example("too-long"))
        for bad in ({"length": "0"}, {"length": "-1"}, {"length": "1x"}, {"id": "../x"}, {"digest": "x"}, {"Transfer-Encoding": "chunked"}):
            self.assertEqual(self.put(**bad), (400, {"version": 2, "error": "bad_request"}), bad)
        self.assertEqual(self.here(), [])
        self.assertEqual(self.put(b"x" * 200_000)[0], 200, "and the way is free again")

    def test_the_limits_can_be_asked(self):
        status, body = self.phone.ask("GET", "/v2/file")
        self.assertEqual((status, body), self.example("file-limits"))
        for kind, most in body["limits"].items():
            data = {"jpeg": jpeg(), "png": png(), "pdf": b"%PDF-", "text": b""}[kind]
            data += b"x" * (most - len(data))
            self.assertEqual(self.put(data)[1]["file"]["kind"], kind)
        self.assertEqual(self.put(b"x" * (body["limits"]["text"] + 1)), self.example("too-long"))
        self.assertEqual(len(self.here()), 4)

    def test_one_id_is_one_file(self):
        id = str(uuid.uuid4())
        first = self.put(id=id)
        self.assertEqual(self.put(id=id), first)
        self.assertEqual(self.put(id=id, name="other name"), first)
        self.assertEqual(self.put(b"other bytes", id=id), (400, {"version": 2, "error": "bad_request"}))
        self.assertEqual(len(self.here()), 1)
        self.assertEqual((self.folder / self.here()[0]).read_bytes(), png())

    def test_another_phone_can_neither_use_nor_take_away(self):
        id, other = str(uuid.uuid4()), self.paired()
        self.put(id=id)
        who = self.agent()
        self.assertEqual(self.tell(who, [id], phone=other), self.example("no-file"))
        self.assertEqual(other.ask("POST", "/v2/file/forget", {"id": id}), (200, {"version": 2, "result": "forgotten"}))
        self.assertEqual((len(self.here()), self.log()), (1, b""))

    def test_nothing_is_typed_without_the_file(self):
        who, id = self.agent(), str(uuid.uuid4())
        self.put(id=id)
        for ids in ([str(uuid.uuid4())], [id, str(uuid.uuid4())]):
            self.assertEqual(self.tell(who, ids), self.example("no-file"))
        for ids in ("x", ["x"], [id, id.upper()], [5], [str(uuid.uuid4()) for _ in range(5)], {id: 1}):
            self.assertEqual(self.tell(who, ids), (400, {"version": 2, "error": "bad_request"}), ids)
        self.assertEqual(self.tell(who, [id], text="x" * 16_380), (400, {"version": 2, "error": "bad_text"}), "with the line it is too long")
        self.assertEqual(self.tell(who, [id], text=" ")[1]["error"], "bad_text", "a file alone says nothing")
        (self.folder / self.here()[0]).write_bytes(b"x")
        self.assertEqual(self.tell(who, [id]), self.example("no-file"), "somebody has changed it")
        os.unlink(self.folder / self.here()[0])
        self.assertEqual(self.tell(who, [id]), self.example("no-file"), "somebody has taken it away")
        self.assertEqual(self.put(id=id)[0], 200)
        self.assertEqual(len(self.here()), 1, "and the phone can bring it again")
        self.assertEqual(self.phone.ask("POST", "/v2/file/forget", {"id": id})[1]["result"], "forgotten")
        self.assertEqual(self.tell(who, [id]), self.example("no-file"))
        self.assertEqual((self.here(), self.log()), ([], b""))

    def test_a_file_of_a_message_under_way_stays(self):
        who, id, got = self.agent("slow"), str(uuid.uuid4()), []
        self.put(id=id)
        thread = threading.Thread(target=lambda: got.append(self.tell(who, [id])))
        thread.start()
        end = time.monotonic() + 8
        while not self.log() and time.monotonic() < end:
            time.sleep(0.02)
        room = files.ROOM
        self.addCleanup(setattr, files, "ROOM", room)
        files.ROOM = len(png())
        self.assertEqual(self.put(b"another one"), self.example("no-room"))
        self.assertEqual(self.phone.ask("POST", "/v2/file/forget", {"id": id}), self.example("busy"))
        clock = self.files.clock
        self.files.clock = lambda: clock() + files.KEEP_MS + 1
        self.files.sweep(now=True)
        self.files.clock = clock
        self.assertEqual((len(self.here()), got), (1, []))
        thread.join()
        self.assertEqual(got[0][1]["result"], "sent")
        self.assertEqual(self.phone.ask("POST", "/v2/file/forget", {"id": id}), self.example("busy"), "she may be about to open it")
        self.assertEqual(len(self.here()), 1)

    def test_one_at_a_time_and_two_in_all(self):
        phones = [self.phone, self.paired(), self.paired()]
        data, lines = b"x" * 100_000, []
        for phone in phones[:2]:
            target = f"/v2/file?id={uuid.uuid4()}&name=x"
            conn = http.client.HTTPSConnection(*phone.address, context=phone.context, timeout=20)
            self.addCleanup(conn.close)
            conn.putrequest("POST", target)
            for key, value in {**phone.headers("POST", target, data), "Kovan-Body": hashlib.sha256(data).hexdigest(),
                               "Content-Length": str(len(data))}.items():
                conn.putheader(key, value)
            conn.endheaders()
            conn.send(data[:1000])
            lines.append(conn)
            self.until(lambda: len(self.files.coming) == len(lines))
            if phone is self.phone:
                self.assertEqual(self.put()[0], 503, "one for each phone")
        self.assertEqual(self.put(phone=phones[2]), self.example("busy"), "two in all")
        self.files.sweep(now=True)
        for conn in lines:   # the sweep has left them alone
            conn.send(data[1000:])
            self.assertEqual(conn.getresponse().status, 200)
        self.assertEqual(self.put(phone=phones[2])[0], 200)

    def test_the_old_ones_go_first(self):
        clock, ids = self.files.clock, [str(uuid.uuid4()) for _ in range(4)]
        self.addCleanup(setattr, files, "ROOM", files.ROOM)
        files.ROOM = 30
        for n, id in enumerate(ids[:3]):
            self.files.clock = lambda n=n: clock() + n * 1000
            self.assertEqual(self.put(b"%d" % n * 10, id=id)[0], 200)
        self.files.clock = lambda: clock() + 60_000
        with self.files.held_for(self.phone.id, [ids[0].upper()]):   # used: now the second is the oldest
            pass
        self.files.clock = lambda: clock() + 120_000
        self.assertEqual(self.put(b"3" * 5, id=ids[3])[0], 200)
        self.assertEqual({(self.folder / f).read_bytes()[:1] for f in self.here()}, {b"0", b"2", b"3"})
        self.files.clock = lambda: clock() + 61_000 + files.KEEP_MS
        self.files.sweep(now=True)
        self.assertEqual([(self.folder / f).read_bytes()[:1] for f in self.here()], [b"3"])
        self.assertEqual(self.put(b"0" * 10, id=ids[0])[0], 200, "sent again it is there again")

    def test_a_file_that_does_not_come_takes_nobody_s_place(self):
        self.addCleanup(setattr, files, "ROOM", files.ROOM)
        files.ROOM = 30
        self.assertEqual([self.put(b"%d" % n * 10)[0] for n in range(3)], [200] * 3)
        there = self.here()
        self.assertEqual(self.put(b"\x00" * 10)[1]["error"], "bad_file")
        for name, piece in (("broken off", b""), ("other bytes", b"3" * 10)):
            with self.subTest(name), self.assertRaises(files.BadFile):
                self.files.take(self.phone.id, str(uuid.uuid4()), "x", "0" * 64, 10, lambda most, piece=piece: piece, lambda: True)
        self.assertEqual(self.here(), there)
        self.assertEqual(self.put(b"4" * 10)[0], 200)
        self.assertEqual({(self.folder / f).read_bytes()[:1] for f in self.here()}, {b"1", b"2", b"4"})

    def test_a_disk_that_is_nearly_full(self):
        self.addCleanup(setattr, files, "FREE_MIN", files.FREE_MIN)
        files.FREE_MIN = 10**18
        self.assertEqual(self.put(), self.example("no-room"))
        self.assertEqual(self.here(), [])

    def test_a_phone_that_is_taken_off_takes_its_files_along(self):
        other = self.paired()
        self.put()
        self.put(b"stays", phone=other)
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(cli.main(["--state-dir", str(self.store.dir), "revoke", self.phone.id]), 0)
        self.assertEqual([(self.folder / f).read_bytes() for f in self.here()], [b"stays"])
        self.assertNotIn(self.phone.id, (self.store.dir / "files.json").read_text())

    def test_a_phone_that_goes_while_its_file_comes(self):
        def read(most):
            self.store.revoke(self.phone.id)
            return png()
        with self.assertRaises(files.NoFile):
            self.files.take(self.phone.id, str(uuid.uuid4()), "x", hashlib.sha256(png()).hexdigest(), len(png()), read,
                            lambda: self.store.phone(self.phone.id) is not None)
        self.assertEqual(self.here(), [])

    def test_what_a_stop_in_the_middle_has_left(self):
        self.put()
        kept = self.here()
        for left in ("0123456789abcdef.part", "0123456789abcdef.png"):
            (self.folder / left).write_bytes(b"x")
        (self.folder / "notes.txt").write_bytes(b"not ours")
        self.files.sweep(now=True)
        self.assertEqual(self.here(), sorted([*kept, "notes.txt"]))

    def test_a_folder_that_others_can_read_is_not_used(self):
        self.folder.mkdir(mode=0o755)
        self.assertEqual(self.put(), self.example("no-room"))
        self.assertEqual(self.here(), [])


class WithClaudeCode(test_say.ClaudeCode):
    for name in dir(test_say.ClaudeCode):
        if name.startswith("test_"):
            locals()[name] = None
    del name
    put = Sent.put

    def test_she_has_it_in_front_of_her(self):
        """A photo, and a text with words so long that her field shows only "[Pasted text]" for them."""
        heard, post = [], test_say.Api.do_POST

        def do_post(api):
            raw = api.rfile.read(int(api.headers["Content-Length"]))
            said = json.loads(raw or b"{}")
            if said.get("tools") and "count_tokens" not in api.path:
                heard.append(json.dumps(said["messages"]))
            api.rfile = io.BytesIO(raw)
            post(api)
        test_say.Api.do_POST = do_post
        self.addCleanup(setattr, test_say.Api, "do_POST", post)
        who, _ = self.start()
        if self.asks_first():
            self.tmux("send-keys", "-t", "work", "Escape")
            self.until("idle")
        word = secrets.token_hex(8)
        for data, words, proof in ((png(), "What is this?", '"type": "image"'),
                                   (f"the word is {word}\n".encode(), "\n".join(f"line {n}" for n in range(60)), word)):
            id = str(uuid.uuid4())
            self.assertEqual(self.put(data, id=id)[0], 200)
            self.assertEqual(self.phone.ask("POST", "/v2/say", {"id": id, "pin": who[0], "process": who[1], "text": words, "files": [id]}),
                             (200, {"version": 2, "result": "sent"}), self.tmux("capture-pane", "-p", "-t", "work"))
            time.sleep(0.5)
            self.until("idle")   # and no question about reading outside her folder
            self.assertIn(proof, heard[-1])
            talk = self.phone.ask("GET", f"/v2/talk?pin={who[0]}&process={who[1]}")[1]["data"]["items"]
            mine = [i for i in talk if i["who"] == "me"][-1]
            self.assertEqual((mine["text"], mine["files"][0]["name"], mine.get("said")), (words, "photo.png", id))


if __name__ == "__main__":
    unittest.main()
