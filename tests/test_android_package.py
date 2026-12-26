"""android/tools/package.py says whether a package of the Android app may go to a person. The packages here are made by Android's own
aapt2 out of the app's own manifest and texts, each with one thing in it that must not be."""
import contextlib
import hashlib
import importlib.util
import io
import os
import random
import re
import shutil
import struct
import subprocess
import tempfile
import unittest
import warnings
import zipfile
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("android_package", ROOT / "android/tools/package.py")
tool = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tool)

SDK = Path(os.environ.get("ANDROID_HOME") or "/nowhere")
AAPT = next(iter(sorted(SDK.glob("build-tools/*/aapt2"), reverse=True)), None)
PLATFORM = next(iter(sorted(SDK.glob("platforms/android-3[6-9]*/android.jar"), reverse=True)), None)
COMMIT = "0123abcd"
VERSION, REPAIR = tool.set_in_build("appVersion"), int(tool.set_in_build("appRepair"))
# What the libraries add, as Gradle writes it into the manifest.
ADDED = f"""<permission android:name="{tool.OWN_RIGHT}" android:protectionLevel="signature" /><uses-permission android:name="{tool.OWN_RIGHT}" />"""
# The manifest takes a beginning away with a word for Gradle, which aapt2 does not know: here stands what Gradle leaves.
TAKEN_OUT = '<meta-data android:name="androidx.emoji2.text.EmojiCompatInitializer" tools:node="remove" />'
BEGINS = '<meta-data android:name="{}" android:value="androidx.startup" />'
RECEIVER = """<receiver android:name="androidx.profileinstaller.ProfileInstallReceiver" android:exported="true" android:permission="android.permission.DUMP" />"""


class Bare(tool.Package):
    """A package that is nothing but its files."""
    def __init__(self):
        pass

    to_read = property(tool.Package.to_read.func)


class WithoutAndroid(unittest.TestCase):
    """What needs no Android SDK."""

    def test_a_later_version_has_a_higher_code(self):
        versions = ["0.4.0", "0.5.5", "0.5.10", "0.6.0", "0.10.0", "1.0.0", "1.0.1", "2.0.0"]
        codes = [tool.code_of(v, 0) for v in versions]
        self.assertEqual(sorted(set(codes)), codes)
        self.assertGreater(tool.code_of(VERSION, REPAIR), 4, "a package with the code 4 is installed already")

    def test_a_repair_is_above_its_version_and_below_the_next_one(self):
        self.assertEqual([500700, 500701, 500799, 500800], [tool.code_of("0.5.7", 0), tool.code_of("0.5.7", 1), tool.code_of("0.5.7", 99), tool.code_of("0.5.8", 0)])
        for version, later in (("0.5.7", "0.5.8"), ("0.5.999", "0.6.0"), ("0.999.999", "1.0.0")):
            codes = [tool.code_of(version, 0), tool.code_of(version, 1), tool.code_of(version, 99), tool.code_of(later, 0)]
            self.assertEqual(sorted(set(codes)), codes)

    def test_what_leaves_no_room_for_its_code_is_refused(self):
        self.assertLessEqual(tool.code_of("20.999.999", 99), 2_100_000_000)
        for version, repair in (("0.5.7", 100), ("0.5.7", -1), ("0.5.1000", 0), ("0.1000.0", 0), ("21.0.0", 0)):
            with self.assertRaises(ValueError, msg=f"{version} {repair}"):
                tool.code_of(version, repair)

    def test_the_build_makes_the_code_by_the_same_sum(self):
        """Gradle does not run here, so the lines of the build file are held as they stand. The package itself is asked for its code by the check."""
        build = (tool.APP / "build.gradle.kts").read_text(encoding="utf-8")
        for line in ("require(major <= 20 && minor < 1_000 && patch < 1_000 && appRepair in 0..99)", "(major * 1_000_000 + minor * 1_000 + patch) * 100 + appRepair\n", "versionCode = appCode\n", "versionName = appVersion\n"):
            self.assertEqual(1, build.count(line), line)

    def test_the_app_id_is_the_one_of_the_build(self):
        self.assertIn(f'applicationId = "{tool.ID}"', (tool.APP / "build.gradle.kts").read_text(encoding="utf-8"))

    def test_what_is_an_address_of_a_net_of_ones_own_and_what_is_not(self):
        sign, letters = tool.AN_ADDRESS
        for is_one, text in ((True, "10.20.0.5"), (True, "10.0.0.7"), (True, "192.168.0.44"), (True, "https://192.168.7.7:8443/"), (True, "172.16.0.1"), (True, "172.31.9.9"),
                             (True, "100.64.0.1"), (True, "100.101.102.103"), (True, "100.127.1.1"), (True, "fd7a:115c:a1e0::1"), (True, "somebody.tail1234.ts.net"),
                             (False, "10.20.30"), (False, "1.10.20.30.40"), (False, "172.15.0.1"), (False, "172.32.0.1"), (False, "100.63.0.1"), (False, "100.128.0.1"), (False, "8.8.8.8"),
                             (False, "ab:fd:7a:11:5c"), (False, "*.c.ts.net"), (False, "facts.networking")):
            with self.subTest(text):
                self.assertEqual(is_one, any(one in text.encode() for one in letters) and sign.search(text.encode()) is not None)

    def test_what_is_a_folder_of_a_computer(self):
        sign, letters = tool.A_FOLDER
        for is_one, text in ((True, "/home/somebody/a.kt"), (True, "/Users/somebody/a.kt"), (True, "/root/work/a.kt"), (True, "/srv/build/a.kt"), (True, "/mnt/disk-1/a.kt"),
                             (True, "C:\\Users\\somebody"), (False, "Landroid/media/AudioManager;"), (False, "/home/"), (False, "res/root/a/b")):
            with self.subTest(text):
                self.assertEqual(is_one, any(one in text.encode() for one in letters) and sign.search(text.encode()) is not None)

    def test_a_name_is_found_as_a_word_and_in_both_ways_of_writing(self):
        cases = {"a.txt": (b"made by Ayla.", True), "b.txt": (b"Aylas and MAYLA", False), "c.dex": (b"\x00\x06ayla_1\x00", True), "g.dex": (b"\x00\x01ayla\x02\xff", False),
                 "d.xml": ("AYLA".encode("utf-16-le"), True), "ayla.txt": (b"-", True), "e.flac": (b"\x01\x02Ayla\x03", False), "f.flac": (b"ARTIST=Ayla\x00", True)}
        for name, (data, is_there) in cases.items():
            with self.subTest(name):
                package = Bare()
                package.bytes = {name: data}
                self.assertEqual(is_there, bool(tool.words_in(package, ["ayla"])))
        package.bytes = {"a.txt": "Von Ümit und ÇAĞLA".encode()}  # Longer words are looked for in every byte.
        self.assertEqual(["ümit in a.txt", "çağla in a.txt"], tool.words_in(package, ["ümit", "çağla"]))
        for text in (b"made by MARTHA", b"made by Martha", "MARTHA".encode("utf-16-le")):
            package.bytes = {"a.txt": text}
            self.assertEqual(["martha in a.txt"], tool.words_in(package, ["martha"]), text)
        package.bytes = {"assets/PublicSuffixDatabase.list": b"ayla.example"}
        self.assertEqual([], tool.words_in(package, ["ayla"]), "a list of the whole internet has every word")
        # In capitals a Turkish i keeps its dot, and Python writes it without one.
        for text in ("ÜMİT", "ÜMIT", "ümit"):
            package.bytes = {"a.txt": text.encode()}
            self.assertEqual(["ümit in a.txt"], tool.words_in(package, ["ümit"]), text)

    def test_what_the_shrinker_calls_a_class_is_no_name(self):
        def dex(*strings: bytes) -> bytes:
            """The head of a DEX file, its table of strings, and the strings."""
            at, table, said = 0x70 + 4 * len(strings), b"", b""
            for s in strings:
                table += struct.pack("<I", at + len(said))
                # A number above 127 takes two bytes.
                said += (bytes([len(s)]) if len(s) < 128 else bytes([len(s) & 0x7F | 0x80, len(s) >> 7])) + s + b"\0"
            return (b"dex\n039\0").ljust(0x38, b"\0") + struct.pack("<II", len(strings), 0x70) + b"\0" * 0x30 + table + said

        table = b"many|letters|lut|" + b"\xc0\x80" + b"|lut|more|letters" * 1000
        for strings, is_there in (((b"Lut;", b"[Lut;", b"[[Lut;", b"Lut0;", b"Llut;", b"Lut<", table), False), ((b"by lut" + b"\xc0\x80" + b" thanks",), True), ((b"Llut/a<",), True), ((b"by lut " * 2000,), True), ((b"plain", b"lut"), True), ((b"Lapp/Lut;",), True), ((b"Llut/a;",), True),
                                  ((b"Llut/" + b"a" * 200 + b";",), True), ((b"x" * 200, b"by Lut; thanks"), True), ((b"Lut;", b"/home/lut/a"), True)):
            with self.subTest(strings):
                package = Bare()
                package.bytes = {"classes.dex": dex(*strings)}
                self.assertEqual(is_there, bool(tool.words_in(package, ["lut"])))
        # One file that holds several is not read as if it were one.
        package.bytes = {"classes.dex": dex(b"plain").replace(b"039", b"041") + b"\0\x06by lut\0"}
        self.assertEqual(["lut in classes.dex"], tool.words_in(package, ["lut"]))
        # What only looks like a DEX file is read as any other file.
        package.bytes = {"classes.dex": b"dex\n039\0" + b"\0\x03lut\0"}
        self.assertEqual(["lut in classes.dex"], tool.words_in(package, ["lut"]))

    def test_the_map_names_somebody_only_in_our_own_classes(self):
        package = Bare()
        other, ours = "androidx.colors.Table -> a.b:\n", f"{tool.ID}.Pages -> a.c:\n"
        for text, is_there in ((other + "    float[] lut -> j", False), (other + "    float[] j -> a\n" + ours + "    float[] lut -> j", True), (ours + "    int a -> b\n" + other + "    float[] lut -> j", False),
                               (ours + "    void read(int) -> lut", False), (f"{tool.ID}.lut.Pages -> a.c:", True), (f"{tool.ID}.Pages -> lut:", False),
                               (ours + '# {"id":"sourceFile","fileName":"Lut.kt"}', True), (ours + '# {"id":"com.android.tools.r8.residualsignature","signature":"(Lut;)V"}', False)):
            package.bytes = {"BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map": f"# compiler: R8\n{text}\n".encode()}
            self.assertEqual(is_there, bool(tool.words_in(package, ["lut"])), text)


@unittest.skipUnless(AAPT and PLATFORM, "needs ANDROID_HOME with build-tools and the platform 36 or later")
class AndroidPackage(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.shared = Path(tempfile.mkdtemp())
        cls.addClassCleanup(shutil.rmtree, cls.shared)
        cls.res = cls.shared / "res.zip"
        subprocess.run([AAPT, "compile", "--dir", tool.APP / "src/main/res", "-o", cls.res], check=True, capture_output=True)
        cls.manifest = (tool.APP / "src/main/AndroidManifest.xml").read_text(encoding="utf-8").replace("${applicationId}", tool.ID) \
            .replace(TAKEN_OUT, "".join(map(BEGINS.format, sorted(tool.BEGINNINGS)))).replace("<manifest ", f'<manifest package="{tool.ID}" ').replace("<application", ADDED + "<application").replace("</application>", RECEIVER + "</application>")

    def setUp(self):
        self.folder = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.folder)
        self.names = self.folder / "names"
        self.names.write_text("Ayla\nkutup\n", encoding="utf-8")

    @staticmethod
    def row(path: str) -> zipfile.ZipInfo:
        """A file as the build writes it down in the table: always the same time and the same rights."""
        e = zipfile.ZipInfo(path, (1981, 1, 1, 1, 1, 2))
        e.create_system, e.create_version, e.extract_version, e.external_attr = 3, 0, 0, 0o100644 << 16
        return e

    def made(self, manifest=None, files=None, is_bundle=False, name="app", version=VERSION, code=None, res=None, target=None, least=None, commit=COMMIT, says_sources=False) -> Path:
        source = self.folder / "AndroidManifest.xml"
        source.write_text(manifest or self.manifest, encoding="utf-8")
        linked, out = self.folder / f"{name}.linked", self.folder / f"{name}.{'aab' if is_bundle else 'apk'}"
        subprocess.run([AAPT, "link", "-I", PLATFORM, "--manifest", source, "-o", linked, "--version-code", str(code or tool.code_of(version, REPAIR)), "--version-name", version,
                        "--min-sdk-version", least or tool.set_in_build("minSdk"), "--target-sdk-version", target or tool.set_in_build("targetSdk"),
                        *(["--proto-format"] if is_bundle else []), *([] if says_sources else ["--exclude-sources"]), res or self.res], check=True, capture_output=True, text=True)
        inside = {"classes.dex": b"dex\n039\0" + f"\x08{commit}\0".encode()} | (files or {})
        with zipfile.ZipFile(linked) as old, zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED, compresslevel=1) as new:
            def put(path, data):
                if is_bundle:
                    path = f"base/{'manifest/' if path == 'AndroidManifest.xml' else 'dex/' if path.endswith('.dex') else ''}{path}"
                new.writestr(self.row(path), data)
            for entry in old.infolist():
                put(entry.filename, old.read(entry))
            for path, data in inside.items():
                put(path, data)
            if is_bundle:
                new.writestr(self.row("BundleConfig.pb"), b"\x0a\x00")
        return out

    def said(self, *words) -> tuple[int, str]:
        with contextlib.redirect_stdout(io.StringIO()) as out:
            return tool.main([str(w) for w in words]), out.getvalue()

    def refused(self, file: Path, *more) -> list[str]:
        """The questions that are answered with no."""
        code, words = self.said("check", file, "--commit", COMMIT, *(more or ("--names", self.names)))
        found = [line[5:] for line in words.splitlines() if line.startswith("NO ")]
        self.assertEqual(1 if found else 0, code, words)
        return found

    def test_a_good_package_has_no_no(self):
        for is_bundle in (False, True):
            with self.subTest(is_bundle=is_bundle):
                self.assertEqual([], self.refused(self.made(is_bundle=is_bundle)))

    def one_no(self, question: str, found: str = "", **how) -> None:
        for is_bundle in (False, True):
            with self.subTest(question, is_bundle=is_bundle):
                no = self.refused(self.made(is_bundle=is_bundle, **how))
                self.assertEqual(1, len(no), no)
                self.assertTrue(no[0].startswith(question + ": "), no)
                self.assertIn(found, no[0])

    def changed(self, old: str, new: str) -> str:
        self.assertIn(old, self.manifest)
        return self.manifest.replace(old, new, 1)

    def test_who_it_is(self):
        self.one_no("application id", f"{tool.ID}.debug", manifest=self.changed(f'package="{tool.ID}"', f'package="{tool.ID}.debug"'))
        self.one_no("application id", "shared with some.other", manifest=self.changed("<manifest ", '<manifest android:sharedUserId="some.other" '))
        self.one_no("version", "9.9.9", version="9.9.9")
        self.one_no("version", "(3)", code=3)
        self.one_no("version", str(tool.code_of(VERSION, REPAIR + 1)), code=tool.code_of(VERSION, REPAIR + 1))
        self.one_no("targetSdk", "35", target="35")
        self.one_no("minSdk", "28", least="28")
        self.one_no("made of this commit, with nothing changed", commit="deadbeef")
        self.one_no("made of this commit, with nothing changed", commit=COMMIT + "+")

    def test_a_right_that_the_manifest_does_not_name(self):
        rights = "exactly the rights that the manifest names"
        new = '<uses-permission android:name="android.permission.READ_CONTACTS" />'
        self.one_no(rights, "new: android.permission.READ_CONTACTS", manifest=self.changed("<application", new + "<application"))
        self.one_no(rights, "new: android.permission.READ_CONTACTS", manifest=self.changed("<application", new.replace("permission a", "permission-sdk-23 a") + "<application"))
        self.one_no(rights, "gone: android.permission.CAMERA", manifest=self.changed('<uses-permission android:name="android.permission.CAMERA" />', ""))

    def test_the_own_right_is_for_nobody_else(self):
        self.one_no("the right of its own is for itself alone", manifest=self.changed(' android:protectionLevel="signature"', ' android:protectionLevel="normal"'))

    def test_a_part_that_others_reach(self):
        parts = "no other app reaches more than the manifest names"
        self.one_no(parts, "PdfReader", manifest=self.changed('".talk.PdfReader" android:exported="false"', '".talk.PdfReader" android:exported="true"'))
        self.one_no(parts, "ListensAgain", manifest=self.changed('android:enabled="false" android:exported="false"', 'android:enabled="false"'))
        # A tile of the quick settings is open, and a right that the system alone has stands before it.
        self.one_no(parts, "BeeTile", manifest=self.changed('android:permission="android.permission.BIND_QUICK_SETTINGS_TILE"', ""))
        self.one_no(parts, "ProfileInstallReceiver", manifest=self.changed(' android:permission="android.permission.DUMP"', ""))
        self.one_no(parts, "androidx.activity.ComponentActivity", manifest=self.changed("</application>", '<activity android:name="androidx.activity.ComponentActivity" android:exported="true" /></application>'))

    def test_what_a_package_for_a_person_never_allows(self):
        for word in ("debuggable", "testOnly"):
            self.one_no("nobody can look into it while it runs", manifest=self.changed("<application", f'<application android:{word}="true"'))
        self.one_no("no backup", manifest=self.changed('android:allowBackup="false"', 'android:allowBackup="true"'))
        self.one_no("no backup", manifest=self.changed('android:dataExtractionRules="@xml/nothing_leaves"', ""))
        self.one_no("nobody can look into it while it runs", manifest=self.changed("</application>", '<profileable android:shell="true" /></application>'))
        self.one_no("no backup", manifest=self.changed("<application", '<application android:fullBackupContent="true"'))
        self.one_no("nothing goes out in clear text", "rules", manifest=self.changed("<application", '<application android:networkSecurityConfig="@xml/languages"'))
        self.one_no("nothing goes out in clear text", manifest=self.changed("<application", '<application android:usesCleartextTraffic="true"'))

    def test_what_does_not_belong_in_it(self):
        self.one_no("no code of the tests", "org/junit/", files={"classes2.dex": b"\0\x10Lorg/junit/Test;\0"})
        self.one_no("no code of the tests", "ui-test", files={"META-INF/androidx.compose.ui_ui-test-manifest.version": b"1"})
        self.one_no("no key", files={"assets/a": b"-----BEGIN " + b"PRIVATE KEY-----"})
        self.one_no("no key", files={"assets/a.jks": b"1"})
        self.one_no("no key", files={"assets/a": b"\xfe\xed\xfe\xed\0\0\0\2" + bytes(40)})
        self.one_no("no folder and no address of a computer", "/home/", files={"classes2.dex": b"\0" + b"/home/" + b"somebody/work/a.kt\0"})
        self.one_no("no folder and no address of a computer", "10.", files={"assets/a": b"at " + b"10.20" + b".30.40"})
        self.one_no("no name of a person or a computer", "Ayla in", files={"assets/a": "von AYLA".encode()})

    def test_what_is_too_much(self):
        self.one_no("no file larger than it may be", "assets/a", files={"assets/a": bytes(tool.MOST_FOR_A_FILE + 1)})
        self.one_no("nothing in it twice", files={"assets/a": b"7" * 5000, "assets/b": b"7" * 5000})
        noise = random.Random(5)
        self.one_no("size for a phone", files={f"assets/{i}": noise.randbytes(tool.MOST_FOR_A_FILE) for i in range(tool.MOST_FOR_A_PHONE // tool.MOST_FOR_A_FILE + 1)})

    @unittest.skipUnless(str(ROOT).startswith(("/home/", "/Users/")), "needs a checkout in the folder of a person")
    def test_a_bundle_that_says_where_its_texts_lay(self):
        no = self.refused(self.made(is_bundle=True, says_sources=True))
        self.assertEqual(["no folder and no address of a computer"], [n.split(":")[0] for n in no])

    def test_what_begins_with_the_app(self):
        begins, emoji = "nothing else begins with the app", "androidx.emoji2.text.EmojiCompatInitializer"
        self.assertIn(TAKEN_OUT, (tool.APP / "src/main/AndroidManifest.xml").read_text(encoding="utf-8"))
        first = BEGINS.format(min(tool.BEGINNINGS))
        self.one_no(begins, f"new: {emoji}", manifest=self.changed(first, first + BEGINS.format(emoji)))
        self.one_no(begins, "new: some.library.Provider", manifest=self.changed("</application>", '<provider android:name="some.library.Provider" android:authorities="a.b" android:exported="false" /></application>'))
        boot = '<receiver android:name="some.library.Boot" android:exported="false"><intent-filter><action android:name="android.intent.action.BOOT_COMPLETED" /></intent-filter></receiver>'
        self.one_no(begins, "new: some.library.Boot", manifest=self.changed("</application>", boot + "</application>"))
        self.one_no(begins, "new: some.library.Factory", manifest=self.changed("<application", '<application android:appComponentFactory="some.library.Factory"'))
        self.one_no(begins, "some.library.App", manifest=self.changed("<application", '<application android:name="some.library.App"'))

    def test_a_package_that_runs_tests(self):
        runner = f'<instrumentation android:name="some.other.Runner" android:targetPackage="{tool.ID}" />'
        self.one_no("nothing that runs tests", "some.other.Runner", manifest=self.changed("<application", runner + "<application"))
        self.one_no("nothing that runs tests", "android.test.runner", manifest=self.changed("</application>", '<uses-library android:name="android.test.runner" /></application>'))

    def test_words_of_the_icon_that_are_fixed(self):
        """Android opens those in a way that throws away the open page. The app makes its own while it runs."""
        fixed = '<meta-data android:name="android.app.shortcuts" android:resource="@xml/languages" />'
        self.one_no("no words of the icon that are fixed in the package", f"{tool.ID}.MainActivity: android.app.shortcuts", manifest=self.changed("</activity>", fixed + "</activity>"))

    @unittest.skipUnless(shutil.which("keytool"), "needs a Java with keytool")
    def test_a_package_that_somebody_signed_already(self):
        """A key that is made here and thrown away with the folder, as for a trial in an emulator."""
        key, word = self.folder / "key.p12", "thrown away"
        subprocess.run(["keytool", "-genkeypair", "-keystore", key, "-storetype", "PKCS12", "-storepass", word, "-alias", "trial", "-keyalg", "EC", "-groupname", "secp256r1",
                        "-validity", "2", "-dname", "CN=trial"], check=True, capture_output=True)
        file = self.made()
        for way in (["--v1-signing-enabled", "false"], ["--v1-signing-enabled", "true", "--v2-signing-enabled", "false", "--v3-signing-enabled", "false", "--min-sdk-version", "23"]):
            with self.subTest(way=way):
                signed = self.folder / "signed.apk"
                subprocess.run([AAPT.parent / "apksigner", "sign", "--ks", key, "--ks-pass", f"pass:{word}", "--out", signed, *way, file], check=True, capture_output=True)
                self.assertEqual(["nothing beside the files", "no signature yet"], [n.split(":")[0] for n in self.refused(signed)])
        bundle = self.made(is_bundle=True)
        with zipfile.ZipFile(bundle, "a") as z:
            z.writestr(self.row("META-INF/TRIAL.EC"), b"1")
        self.assertEqual(["no signature yet: META-INF/TRIAL.EC"], self.refused(bundle))

    def key(self, name: str) -> tuple[Path, str]:
        """A key that is thrown away with the folder, and the SHA-256 of its certificate."""
        key = self.folder / f"{name}.p12"
        words = ["-keystore", key, "-storetype", "PKCS12", "-storepass", "thrown away", "-alias", "trial"]
        subprocess.run(["keytool", "-genkeypair", *words, "-keyalg", "EC", "-groupname", "secp256r1", "-validity", "2", "-dname", f"CN={name}"], check=True, capture_output=True)
        return key, hashlib.sha256(subprocess.run(["keytool", "-exportcert", *words], check=True, capture_output=True).stdout).hexdigest()

    def sign(self, file: Path, key: Path, name="signed", after: Path | None = None, more=()) -> Path:
        """`after` is an older key that signs as well."""
        out = self.folder / f"{name}.apk"
        signers = [w for key in filter(None, (after, key)) for w in ("--next-signer", "--ks", key, "--ks-pass", "pass:thrown away")][1:]
        subprocess.run([AAPT.parent / "apksigner", "sign", *signers, "--min-sdk-version", "29", "--v1-signing-enabled", "false", "--v4-signing-enabled", "false",
                        "--alignment-preserved", "true", *more, "--out", out, file], check=True, capture_output=True)
        return out

    def not_signed(self, checked: Path, file: Path, certificate: str) -> list[str]:
        code, said = self.said("signed", checked, file, "--certificate", certificate)
        no = [line[5:].split(":")[0] for line in said.splitlines() if line.startswith("NO")]
        self.assertEqual(int(bool(no)), code, said)
        self.assertEqual(7, len(said.splitlines()), said)
        return no

    @unittest.skipUnless(shutil.which("keytool"), "needs a Java with keytool")
    def test_a_signed_package_is_the_checked_one_and_nothing_else(self):
        file = self.made()
        (key, sha), (other, another) = self.key("trial"), self.key("other")
        good = self.sign(file, key)
        self.assertEqual([], self.not_signed(file, good, sha))
        self.assertEqual([], self.not_signed(file, good, ":".join(re.findall("..", sha.upper()))), "as keytool writes it")
        said = self.said("signed", file, good, "--certificate", sha)[1]
        for one in (file, good):
            self.assertIn(hashlib.sha256(one.read_bytes()).hexdigest(), said)
        self.assertEqual(["it is of this certificate alone"], self.not_signed(file, good, another))
        self.assertEqual(["it is of this certificate alone"], self.not_signed(file, self.sign(file, other, name="by-another"), sha))
        self.assertIn("the checked one has no signature and nothing beside its files", self.not_signed(good, good, sha))

    @unittest.skipUnless(shutil.which("keytool"), "needs a Java with keytool")
    def test_another_package_under_the_right_key(self):
        """A file more, a file less, another content, the files of the old way of signing, and files that have moved."""
        file, more = self.made(), self.made(files={"assets/more.txt": b"1"}, name="more")
        key, sha = self.key("trial")
        dex = self.made(files={"classes.dex": b"dex\n039\0" + COMMIT.encode() + b"other"}, name="dex")
        for checked, other, found in ((file, more, "only in s.apk: assets/more.txt"), (more, file, "only in more.apk: assets/more.txt"), (file, dex, "other content: classes.dex")):
            signed = self.sign(other, key, name="s")
            self.assertEqual(["every byte of the checked one"], self.not_signed(checked, signed, sha))
            self.assertIn(found, self.said("signed", checked, signed, "--certificate", sha)[1])
        # The old way of signing lays files beside the others, and one bears the name that the key has at home.
        code, said = self.said("signed", file, self.sign(file, key, name="old", more=("--v1-signing-enabled", "true")), "--certificate", sha)
        self.assertEqual((1, 1), (code, said.count("only in old.apk: META-INF/TRIAL.EC")), said)
        code, said = self.said("signed", file, self.sign(file, key, name="moved", more=("--alignment-preserved", "false")), "--certificate", sha)
        self.assertEqual((1, 1), (code, said.count("--alignment-preserved true")), said)

    @unittest.skipUnless(shutil.which("keytool"), "needs a Java with keytool")
    def test_no_signature_and_one_that_does_not_hold(self):
        file = self.made()
        key, sha = self.key("trial")
        good = self.sign(file, key)
        self.assertTrue({"every byte of the checked one", "nothing in the block but the signature", "the signature holds", "it is of this certificate alone",
                         "it is no key of a debug build"} <= set(self.not_signed(file, file, sha)))
        # Another sum in what is signed: the last part that a phone reads, and everything lies where it was.
        head, parts, rest = self.block(good)
        changed = [(number, part[:40] + bytes([part[40] ^ 1]) + part[41:]) if i < 2 else (number, part) for i, (number, part) in enumerate(parts)]
        no = self.not_signed(file, self.with_block(head, changed, rest), sha)
        self.assertIn("the signature holds", no)
        self.assertFalse({"every byte of the checked one", "nothing in the block but the signature"} & set(no), no)
        data = bytearray(good.read_bytes())
        data[data.index(b"dex\n039\0") + 5] ^= 1
        (broken := self.folder / "broken.apk").write_bytes(data)
        with self.assertRaisesRegex(SystemExit, "is damaged"):
            self.said("signed", file, broken, "--certificate", sha)

    def block(self, file: Path) -> tuple[bytes, list[tuple[int, bytes]], bytes]:
        """What stands before the signing block, its parts, and what stands behind it."""
        data = file.read_bytes()
        end = data.rfind(b"APK Sig Block 42")
        at = begin = end + 8 - struct.unpack_from("<Q", data, end - 8)[0]
        parts, at = [], begin + 8
        while at < end - 8:
            size, number = struct.unpack_from("<QI", data, at)
            parts.append((number, data[at + 12:at + 8 + size]))
            at += 8 + size
        return data[:begin], parts, data[end + 16:]

    def with_block(self, head: bytes, parts: list[tuple[int, bytes]], rest: bytes) -> Path:
        inside = b"".join(struct.pack("<QI", len(part) + 4, number) + part for number, part in parts)
        size = struct.pack("<Q", len(inside) + 24)
        rest = rest[:-6] + struct.pack("<I", len(head) + len(inside) + 32) + rest[-2:]
        (out := self.folder / "with-block.apk").write_bytes(head + size + inside + size + b"APK Sig Block 42" + rest)
        return out

    @unittest.skipUnless(shutil.which("keytool"), "needs a Java with keytool")
    def test_what_anybody_can_write_into_the_block_without_the_key(self):
        """The signature holds each time, so a phone takes the package."""
        file = self.made()
        key, sha = self.key("trial")
        head, parts, rest = self.block(self.sign(file, key))
        self.assertEqual([*tool.WAYS_OF_SIGNING, tool.FILLING], [number for number, _ in parts])
        self.assertEqual([], self.not_signed(file, self.with_block(head, parts, rest), sha))
        two, three, (_, filling) = parts
        # Android 10 and later read the third way and leave the second alone. It may be there, and then it has to be ours.
        self.assertEqual([], self.not_signed(file, self.with_block(head, [three, parts[2]], rest), sha))
        long = lambda data: struct.pack("<I", len(data)) + data
        words = long(long(long(b"a hidden word" * 99) + long(long(b"1234" + long(b"5"))) + long(b"6")))
        self.assertEqual(["the signature holds"], self.not_signed(file, self.with_block(head, [(two[0], words), three, parts[2]], rest), sha))
        another = self.block(self.sign(file, self.key("another")[0], "another"))[1][0]
        self.assertEqual(["it is of this certificate alone"], self.not_signed(file, self.with_block(head, [another, three, parts[2]], rest), sha))
        word = b"a hidden word" * 3
        for what, changed in {"a part with a number of its own": [*parts, (0x504B4453, word)],
                              "words in the filling": [two, three, (tool.FILLING, word + filling[len(word):])],
                              "a filling twice": [*parts, (tool.FILLING, filling)],
                              "words behind the second way": [(two[0], two[1] + word), *parts[1:]],
                              "words behind the third way": [two, (three[0], three[1] + word), parts[2]],
                              "a second part of the second way": [*parts, (two[0], word)]}.items():
            with self.subTest(what=what):
                self.assertEqual(["nothing in the block but the signature"], self.not_signed(file, self.with_block(head, changed, rest), sha))

    def test_a_block_that_is_not_what_it_says(self):
        """Without a key: the parts inside one signer, and lengths that lie."""
        def long(data: bytes) -> bytes:
            return struct.pack("<I", len(data)) + data

        def block(*parts: tuple[int, bytes]) -> bytes:
            inside = b"".join(struct.pack("<QI", len(part) + 4, number) + part for number, part in parts)
            size = struct.pack("<Q", len(inside) + 24)
            return size + inside + size + b"APK Sig Block 42"

        def way(number: int, signature=long(b"1234" + long(b"signed")), behind=b"", signers=1) -> tuple[int, bytes]:
            versions = b"" if number == two else b"12345678"
            return number, long(long(long(b"content") + versions + long(signature) + long(b"key") + behind) * signers)
        two, three = tool.WAYS_OF_SIGNING
        good = block(way(two), way(three), (tool.FILLING, bytes(9)))
        self.assertEqual([], tool.in_the_block(good))
        for number in (two, three):
            for bad in (way(number, behind=b"word"), way(number, behind=long(b"word")), way(number, signers=2), way(number, signature=long(b"1234" + long(b"signed")) * 2),
                        way(number, signature=long(b"1234" + long(b"signed") + b"word")), (number, b""), (number, b"\xff" * 9)):
                self.assertEqual([f"{number:#x} is more than one signature"], tool.in_the_block(block(bad)), bad)
        self.assertEqual(["0x1b93ad61"], tool.in_the_block(block((0x1B93AD61, b""))))
        for bad in (good[:3] + b"\1" + good[4:], good[:-24] + b"\1" + good[-23:], b"", good[8:]):
            self.assertEqual(["its two lengths differ"], tool.in_the_block(bad))
        size = struct.pack("<Q", 30)
        self.assertEqual(["a part that does not fit"], tool.in_the_block(size + b"hidden" + size + b"APK Sig Block 42"))
        size = struct.pack("<Q", 40)
        self.assertEqual(["a part that does not fit"], tool.in_the_block(size + struct.pack("<QI", 99, two) + b"1234" + size + b"APK Sig Block 42"))

    @unittest.skipUnless(shutil.which("keytool"), "needs a Java with keytool")
    def test_an_older_key_before_ours(self):
        """Every signature holds. The one that a phone of today reads names our key alone, and Android trusts the older one too."""
        file = self.made()
        (old, _), (key, sha) = self.key("old"), self.key("trial")
        word = ("--ks-pass", "pass:thrown away")
        subprocess.run([AAPT.parent / "apksigner", "rotate", "--out", line := self.folder / "line", "--old-signer", "--ks", old, *word, "--new-signer", "--ks", key, *word],
                       check=True, capture_output=True)
        file_of_both = self.sign(file, key, "both", after=old, more=("--lineage", line, "--rotation-min-sdk-version", "28"))
        self.assertEqual(["it is of this certificate alone", "no older key goes before it"], self.not_signed(file, file_of_both, sha))

    @unittest.skipUnless(shutil.which("keytool"), "needs a Java with keytool")
    def test_the_key_of_a_debug_build_signs_nothing_for_a_person(self):
        file = self.made()
        key, sha = self.key("Android Debug")
        self.assertEqual(["it is no key of a debug build"], self.not_signed(file, self.sign(file, key), sha))

    def test_what_stands_in_the_archive_and_in_no_file(self):
        """What a reader of files does not show. The signature covers it, so it has to be found before."""
        def no(change, says: str, is_bundle=False) -> None:
            file = self.made(is_bundle=is_bundle)
            change(file)
            self.assertEqual([f"nothing beside the files: {says}"], self.refused(file))

        def rewritten(change):
            def run(file: Path) -> None:
                with zipfile.ZipFile(file) as z:
                    files = [(e, z.read(e)) for e in z.infolist()]
                with zipfile.ZipFile(file, "w", zipfile.ZIP_DEFLATED) as z:
                    for e, data in files:
                        change(z, e)
                        z.writestr(e, data)
            return run

        def comment(file: Path) -> None:
            with zipfile.ZipFile(file, "a") as z:
                z.comment = b"a hidden word"

        def a_length_that_lies(file: Path) -> None:
            file.write_bytes(file.read_bytes()[:-2] + b"\5\0")

        def a_second_end(file: Path) -> None:
            """The end for archives of more than 4 GB, before the usual one. A reader takes the one or the other."""
            data = file.read_bytes()
            files, size, table = struct.unpack_from("<HII", data, len(data) - 12)
            large = struct.pack("<4sQHHIIQQQQ", b"PK\6\6", 44, 45, 45, 0, 0, files, files, size, table) + struct.pack("<4sIQI", b"PK\6\7", 0, table + size, 1)
            file.write_bytes(data[:-22] + large + data[-22:])

        def of_a_file(z: zipfile.ZipFile, e: zipfile.ZipInfo) -> None:
            e.comment = b"a hidden word" if e.filename == "classes.dex" else b""

        def beside_its_name(extra: bytes):
            def run(z: zipfile.ZipFile, e: zipfile.ZipInfo) -> None:
                e.extra = extra if e.filename == "classes.dex" else b""
            return run

        def between(z: zipfile.ZipFile, e: zipfile.ZipInfo) -> None:
            if e.filename == "classes.dex":
                z.fp.write(b"hidden")
                z.start_dir = z.fp.tell()

        def at_the_end(file: Path) -> None:
            data = file.read_bytes()
            table = struct.unpack_from("<I", data, len(data) - 6)[0]
            file.write_bytes(data[:table] + b"hidden" + data[table:-6] + struct.pack("<I", table + 6) + data[-2:])

        def in_the_stream(file: Path, packed=zlib.compress(b"short")[2:-4] + b"hidden") -> None:
            """A file whose packed bytes end before the length says so."""
            with zipfile.ZipFile(file, "a") as z:
                z.writestr(self.row("assets/z.txt"), b"")
            data = file.read_bytes()
            at = data.index(b"assets/z.txt") - 30
            table = struct.unpack_from("<I", data, len(data) - 6)[0]
            sizes = struct.pack("<III", zlib.crc32(b"short"), len(packed), 5)
            local = bytearray(data[at:table])
            local[8:10], local[14:26] = struct.pack("<H", 8), sizes
            rows = bytearray(data[table:-6])
            row = rows.index(b"assets/z.txt") - 46
            rows[row + 10:row + 12], rows[row + 16:row + 28] = struct.pack("<H", 8), sizes
            file.write_bytes(data[:at] + local + packed + rows + struct.pack("<I", table + len(packed)) + data[-2:])

        def longer_than_it_says(file: Path) -> None:
            """The table names five bytes. The stream holds them, and more: readers cut that off, or call it damaged."""
            in_the_stream(file, zlib.compress(b"short, and a hidden word")[2:-4])

        def in_the_head(at: int):
            """The head of a file says something else than the table."""
            def run(file: Path) -> None:
                data = bytearray(file.read_bytes())
                data[data.index(b"classes.dex") - 30 + at] ^= 1
                file.write_bytes(data)
            return run

        def another_number_of_files(file: Path) -> None:
            data = bytearray(file.read_bytes())
            data[-14] ^= 1
            file.write_bytes(data)

        def a_folder_with_something_in_it(file: Path) -> None:
            with zipfile.ZipFile(file, "a") as z:
                z.writestr(self.row("assets/more#"), b"hidden")
            file.write_bytes(file.read_bytes().replace(b"assets/more#", b"assets/more/"))
        for is_bundle in (False, True):
            no(comment, "behind the table", is_bundle)
        no(a_length_that_lies, "behind the table")
        no(a_second_end, "behind the table")
        no(rewritten(of_a_file), "a comment: classes.dex")
        # The second one has the form of a time, as an AAB has it there.
        for extra in (struct.pack("<HH", 0xCAFE, 6) + b"hidden", b"UT\5\0\1HIDE"):
            no(rewritten(beside_its_name(extra)), "beside its name: classes.dex, beside its name: classes.dex")
        file = self.made()
        rewritten(beside_its_name(b"UT\5\0\1\0\0\0\0"))(file)
        self.assertEqual([], self.refused(file))
        no(rewritten(between), "before classes.dex")
        no(at_the_end, "between the files and their table")
        no(in_the_stream, "behind assets/z.txt")
        no(longer_than_it_says, "behind assets/z.txt")
        # The time, the sum, and a length: no reader here looks at them.
        for at in (10, 14, 22):
            no(in_the_head(at), "another head: classes.dex")
        no(another_number_of_files, "behind the table")
        no(a_folder_with_something_in_it, "a folder: assets/more/")
        # In an AAB the sum and the lengths stand behind each file. They have to be those of the table.
        file, stream = self.made(is_bundle=True), io.BytesIO()
        def one_way(*_):
            raise OSError("a stream that goes one way, as the build writes")
        stream.seek = one_way
        with zipfile.ZipFile(file) as old, zipfile.ZipFile(stream, "w", zipfile.ZIP_DEFLATED) as new:
            for e in old.infolist():
                new.writestr(self.row(e.filename), old.read(e), zipfile.ZIP_DEFLATED)
        data = bytearray(stream.getvalue())
        self.assertIn(b"PK\7\x08", data)
        file.write_bytes(data)
        self.assertEqual([], self.refused(file))
        data[data.index(b"PK\7\x08") + 4] ^= 1
        file.write_bytes(data)
        self.assertEqual(["nothing beside the files: another head: base/manifest/AndroidManifest.xml"], self.refused(file))
        file = self.made(files={"assets/none/": b""})
        self.assertEqual(["nothing beside the files: a folder: assets/none/"], self.refused(file))
        # A word in a file that calls itself a folder is found like any other.
        file = self.made(files={"assets/more#": b"by kutup"})
        file.write_bytes(file.read_bytes().replace(b"assets/more#", b"assets/more/"))
        self.assertEqual(2, len(self.refused(file)), self.refused(file))

    def test_words_in_a_row_of_the_table(self):
        """Who made a file and what it needs is shown by no reader, and one and the same word in the head and in the table is no difference."""
        def in_the_table(at: int, word: bytes) -> Path:
            """In the head too, where that says the same: then no comparison finds it."""
            file = self.made()
            data = bytearray(file.read_bytes())
            head, row = data.index(b"classes.dex") - 30, data.rindex(b"classes.dex") - 46
            data[row + at:row + at + len(word)] = word
            if 6 <= at < 16:
                data[head + at - 2:head + at - 2 + len(word)] = word
            file.write_bytes(data)
            return file
        # Who made it, what it needs, the marks, the time, the disk, the inner and the outer rights.
        for at, word in ((4, b"HI"), (6, b"\x15\0"), (8, b"\0\x40"), (12, b"HIDE"), (34, b"HI"), (36, b"HI"), (38, b"HIDE")):
            with self.subTest(at=at):
                self.assertEqual(["nothing beside the files: in the table: classes.dex"], self.refused(in_the_table(at, word)))
        # No reader here opens a file of tomorrow or a locked one. That is said in a sentence.
        for at, word in ((6, b"HI"), (8, b"\1\0")):
            with self.subTest(at=at), self.assertRaisesRegex(SystemExit, "is damaged"):
                self.said("check", in_the_table(at, word), "--commit", COMMIT)

    def test_words_in_the_last_row_of_the_table(self):
        """Behind it comes no other one that would not be found any more, and a reader takes less than was said without a word."""
        for is_bundle in (False, True):
            file = self.made(is_bundle=is_bundle)
            good = file.read_bytes()
            self.assertEqual([], self.refused(file))
            # The lengths of the name, of what stands beside it and of the comment.
            for at, word in ((28, b"HI"), (30, b"HIDE"), (32, b"HI")):
                data = bytearray(good)
                last = data.rindex(b"PK\1\2")
                data[last + at:last + at + len(word)] = word
                file.write_bytes(data)
                with self.subTest(at=at, is_bundle=is_bundle):
                    self.assertIn("nothing beside the files: behind the table", self.refused(file))

    def test_what_no_reader_can_open_is_said_in_a_sentence(self):
        """A table that would begin before the file, a way of packing that no Android knows, a name in no letters, and a file that goes on behind the end."""
        file = self.made()
        good = file.read_bytes()
        head, row = good.index(b"classes.dex") - 30, good.rindex(b"classes.dex") - 46
        with zipfile.ZipFile(file) as z:
            # The last file but one: it may go as far as the last one says that it begins.
            before, last = sorted(e.header_offset for e in z.infolist())[-2], good.rindex(b"PK\1\2")
        for lies in ({len(good) - 6: b"\xff\xff\xff\x7f"}, {head + 8: b"\x0c\0", row + 10: b"\x0c\0"}, {row + 8: b"\0\x08", row + 46: b"\xff"}, {before + 28: b"\xff\xff", last + 42: b"\xff\xff\xff\0"}):
            data = bytearray(good)
            for at, word in lies.items():
                data[at:at + len(word)] = word
            file.write_bytes(data)
            with self.subTest(lies=lies), self.assertRaisesRegex(SystemExit, "is damaged"):
                self.said("check", file, "--commit", COMMIT)

    def test_words_between_the_table_and_the_end(self):
        """No reader finds the files any more. That is said in a sentence too."""
        file = self.made()
        file.write_bytes(file.read_bytes()[:-22] + b"hidden" + file.read_bytes()[-22:])
        with self.assertRaisesRegex(SystemExit, "is damaged"):
            self.said("check", file, "--commit", COMMIT)

    def test_a_certificate_that_is_none_and_a_bundle_are_refused(self):
        file, bundle = self.made(), self.made(is_bundle=True, name="bundle")
        for words in ((file, file, "--certificate", "12:34"), (bundle, bundle, "--certificate", "a" * 64)):
            with self.assertRaises(SystemExit):
                self.said("signed", *words)

    def test_a_file_that_stands_there_twice(self):
        file = self.made()
        with warnings.catch_warnings(), zipfile.ZipFile(file, "a") as z:
            warnings.simplefilter("ignore")
            z.writestr(self.row("classes.dex"), z.read("classes.dex"))
        self.assertEqual(["each file once: classes.dex"], self.refused(file))

    def test_a_second_part_beside_the_app(self):
        bundle = self.made(is_bundle=True)
        with zipfile.ZipFile(bundle, "a") as z:
            z.writestr(self.row("later/manifest/AndroidManifest.xml"), b"")
        self.assertEqual(["one part, the app itself: base, later"], self.refused(bundle))

    def test_a_folder_or_an_address_in_the_manifest(self):
        """In an APK its texts have two bytes for a letter."""
        for value in ("10.20" + ".30.40", "/home/" + "somebody/work"):
            self.one_no("no folder and no address of a computer", value[:6],
                        manifest=self.changed("</application>", f'<meta-data android:name="x" android:value="{value}" /></application>'))

    def test_another_way_in(self):
        question = "what comes in and which apps are looked for, as the manifest names it"
        send = '<intent-filter><action android:name="android.intent.action.SEND" /><category android:name="android.intent.category.DEFAULT" /><data android:mimeType="*/*" /></intent-filter>'
        self.one_no(question, "another way into io.github.umitkacar.kovanz.MainActivity", manifest=self.changed("<intent-filter>", send + "<intent-filter>"))
        self.one_no(question, "another way into", manifest=self.changed('android:host="pair"', 'android:host="other"'))
        self.one_no(question, "other apps are looked for", manifest=self.changed("<application", '<queries><package android:name="some.other.app" /></queries><application'))

    def test_nobody_says_there_are_no_names_without_a_list(self):
        file = self.made()
        self.assertEqual(["no name of a person or a computer: nobody said which: --names FILE"], self.refused(file, "--commit", COMMIT))
        self.names.write_text("\n", encoding="utf-8")
        self.assertEqual(1, len(self.refused(file)), "an empty list is none")

    def test_a_text_in_one_language_only(self):
        res = self.folder / "res"
        shutil.copytree(tool.APP / "src/main/res", res)
        file = res / "values-tr/strings.xml"
        file.write_text(re.sub(r"<string name=\"hive\">.*?</string>", "", file.read_text(encoding="utf-8")), encoding="utf-8")
        one = self.folder / "res.zip"
        subprocess.run([AAPT, "compile", "--dir", res, "-o", one], check=True, capture_output=True)
        self.one_no("English and Turkish", "in one only: hive", res=one)

    def test_a_package_without_the_texts(self):
        """Some short ones have to stay in both languages: one of the two is also the name of something else in the resources, and would stand there alone."""
        for is_bundle in (False, True):
            stay: set[str] = set()
            for _ in range(5):
                file = self.made(res=self.without_texts(stay), is_bundle=is_bundle)
                alone = tool.languages(tool.Package(file))[1]
                if not alone:
                    break
                stay |= set(alone)
            self.assertLess(len(stay), 50)
            no = self.refused(file)
            self.assertEqual(1, len(no), no)
            self.assertRegex(no[0], r"^English and Turkish: \d+ texts in both$")

    def without_texts(self, stay: set[str]) -> Path:
        res = self.folder / "res"
        shutil.rmtree(res, ignore_errors=True)
        shutil.copytree(tool.APP / "src/main/res", res)
        names = "|".join(map(re.escape, sorted(stay))) or "-"
        for folder in ("values", "values-tr"):
            for file in (res / folder).glob("*.xml"):
                file.write_text(re.sub(rf'(<(?:string|item)\b(?! name="(?:android:[^"]*|{names})")[^>]*>)[^<]*<', r"\1x<", file.read_text(encoding="utf-8")), encoding="utf-8")
        out = self.folder / "res.zip"
        subprocess.run([AAPT, "compile", "--dir", res, "-o", out], check=True, capture_output=True)
        return out

    def test_a_library_for_small_pages_of_memory(self):
        """A library of the SDK for this computer: it was made for pages of 4 KB."""
        library = min((AAPT.parent / "lib64").glob("*.so"), key=lambda f: f.stat().st_size, default=None)
        if library is None or tool.page_of(library.read_bytes()) >= tool.PAGE:
            self.skipTest("the build-tools have no library for small pages")
        no = self.refused(self.made(files={"lib/x86_64/libone.so": library.read_bytes()}))
        self.assertTrue(any(n.startswith("libraries for phones with large pages of memory: ") for n in no), no)

    def test_the_store_leaves_out_the_code_for_other_phones(self):
        package = tool.Package(self.made(files={"lib/arm64-v8a/a.so": random.Random(1).randbytes(3000), "lib/x86/a.so": random.Random(2).randbytes(9000)}, is_bundle=True))
        sizes = package.size_by_phone()
        self.assertEqual({"arm64-v8a", "x86"}, sizes.keys())
        self.assertAlmostEqual(6000, sizes["x86"] - sizes["arm64-v8a"], delta=50)

    def test_two_packages_file_by_file(self):
        one, again = self.made(name="one"), self.made(name="again")
        self.assertEqual((0, "the same bytes\n"), self.said("same", one, again))
        code, words = self.said("same", one, self.made(name="other", commit="deadbeef", files={"assets/new": b"1"}))
        self.assertEqual(1, code)
        self.assertRegex(words, r"only in .*other\.apk: assets/new")
        self.assertRegex(words, r"other content: classes\.dex, \d+ and \d+ bytes, from byte 9\b")
        later = self.folder / "later.apk"
        with zipfile.ZipFile(one) as old, zipfile.ZipFile(later, "w", zipfile.ZIP_DEFLATED) as new:
            for entry in old.infolist():
                new.writestr(zipfile.ZipInfo(entry.filename, (2026, 1, 1, 0, 0, 0)), old.read(entry))
        self.assertIn("packed in another way: classes.dex", self.said("same", one, later)[1])
        signed = self.folder / "signed.apk"
        signed.write_bytes(one.read_bytes() + b"\0")
        self.assertIn("the same files, and other bytes between them", self.said("same", one, signed)[1])


if __name__ == "__main__":
    unittest.main()
