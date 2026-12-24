"""android/tools/package.py says whether a package of the Android app may go to a person. The packages here are made by Android's own
aapt2 out of the app's own manifest and texts, each with one thing in it that must not be."""
import contextlib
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

        table = b"many|letters|lut|" + b"\xc0\x80" + b"|lut|more|letters"
        for strings, is_there in (((b"Lut;", b"[Lut;", b"[[Lut;", b"Lut0;", b"Llut;", table), False), ((b"plain", b"lut"), True), ((b"Lapp/Lut;",), True), ((b"Llut/a;",), True),
                                  ((b"Llut/" + b"a" * 200 + b";",), True), ((b"x" * 200, b"by Lut; thanks"), True), ((b"Lut;", b"/home/lut/a"), True)):
            with self.subTest(strings):
                package = Bare()
                package.bytes = {"classes.dex": dex(*strings)}
                self.assertEqual(is_there, bool(tool.words_in(package, ["lut"])))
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
                new.writestr(zipfile.ZipInfo(path, (1981, 1, 1, 1, 1, 2)), data)
            for entry in old.infolist():
                put(entry.filename, old.read(entry))
            for path, data in inside.items():
                put(path, data)
            if is_bundle:
                new.writestr("BundleConfig.pb", b"\x0a\x00")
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
                self.assertEqual(["no signature yet"], [n.split(":")[0] for n in self.refused(signed)])
        bundle = self.made(is_bundle=True)
        with zipfile.ZipFile(bundle, "a") as z:
            z.writestr("META-INF/TRIAL.EC", b"1")
        self.assertEqual(["no signature yet: META-INF/TRIAL.EC"], self.refused(bundle))

    def test_a_file_that_stands_there_twice(self):
        file = self.made()
        with warnings.catch_warnings(), zipfile.ZipFile(file, "a") as z:
            warnings.simplefilter("ignore")
            z.writestr("classes.dex", z.read("classes.dex"))
        self.assertEqual(["each file once: classes.dex"], self.refused(file))

    def test_a_second_part_beside_the_app(self):
        bundle = self.made(is_bundle=True)
        with zipfile.ZipFile(bundle, "a") as z:
            z.writestr("later/manifest/AndroidManifest.xml", b"")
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
