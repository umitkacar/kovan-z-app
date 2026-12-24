"""The connection check: a real KOVAN and a real host, and settings as `kovan-app hook --print` writes them."""

import json
import os
import plistlib
import socket
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).parent.parent / "server"))
sys.path.insert(0, str(Path(__file__).parent))
import test_terminal  # noqa: E402
from kovan_app import check, tasks  # noqa: E402
from kovan_app.doors import Doors  # noqa: E402
from kovan_app.kovan import Kovan  # noqa: E402

ROOT = Path(__file__).resolve().parents[1]
APP = ROOT / "server" / "kovan-app"
EXAMPLE = json.loads((ROOT / "tests" / "contract" / "v2" / "check.json").read_text())


def program(path: Path, text: str) -> str:
    path.write_text(text)
    path.chmod(0o700)
    return str(path)


class Questions(unittest.TestCase):
    def setUp(self):
        holder = tempfile.TemporaryDirectory()
        self.addCleanup(holder.cleanup)
        self.home = Path(holder.name).resolve()
        self.state, self.company = self.home / "state", self.home / "company"
        self.state.mkdir(mode=0o700)
        self.company.mkdir()
        self.mine = self.home / ".claude" / "settings.json"
        self.mine.parent.mkdir()
        self.addCleanup(setattr, tasks, "MANAGED", tasks.MANAGED)
        tasks.MANAGED = (self.company,)
        said = subprocess.run([sys.executable, str(APP), "--state-dir", str(self.state), "hook", "--print", "claude"],
                              capture_output=True, text=True, timeout=30)
        self.settings = json.loads(said.stdout)
        self.write(self.settings)

    def write(self, said, file=None):
        (file or self.mine).write_text(said if isinstance(said, str) else json.dumps(said))

    def state_of(self, listens=True):
        return check.questions(self.state, listens, self.home)

    def group(self, **more):
        """The settings with this in the group or in the handler."""
        said = json.loads(json.dumps(self.settings))
        group = said["hooks"]["PermissionRequest"][0]
        for name, value in more.items():
            (group if name == "matcher" else group["hooks"][0])[name] = value
        return said

    def test_what_the_hook_command_prints_is_ok(self):
        self.assertEqual(self.state_of(), "ok")
        self.assertEqual(self.state_of(listens=False), "off", "nobody listens")
        for matcher in ("", "*"):
            self.write(self.group(matcher=matcher))
            self.assertEqual(self.state_of(), "ok")
        self.write({"model": "x", "hooks": {"Stop": [], "PermissionRequest": [{"hooks": [{"type": "command", "command": "true"}]},
                                                                             *self.settings["hooks"]["PermissionRequest"]]}})
        self.assertEqual(self.state_of(), "ok", "beside what stands there")

    def test_nobody_added_it(self):
        for said in ({}, {"hooks": {}}, {"hooks": None}, {"hooks": {"Stop": self.settings["hooks"]["PermissionRequest"]}}, self.group(command="true"),
                     self.group(command="'"), self.group(type="http")):
            self.write(said)
            self.assertEqual(self.state_of(), "off", said)
        self.mine.unlink()
        self.assertEqual(self.state_of(), "off")

    def test_the_hook_of_another_host_or_of_a_place_that_is_gone(self):
        command = self.settings["hooks"]["PermissionRequest"][0]["hooks"][0]["command"]
        for one, other in ((str(self.state), str(self.home / "another")), (f"--state-dir {self.state} ", ""), (str(APP), str(self.home / "kovan-app")),
                           (command.split()[0], str(self.home / "python-of-last-year")), ("hook claude", "devices")):
            self.assertIn(one, command)
            self.write(self.group(command=command.replace(one, other)))
            self.assertEqual(self.state_of(), "off", other)
        self.write(self.group(command=command.replace(f"--state-dir {self.state}", f"--state-dir={self.state}/")))
        self.assertEqual(self.state_of(), "ok", "the same folder, written in another way")
        words = command.split()
        self.write(self.group(command=words[0], args=words[1:]))
        self.assertEqual(self.state_of(), "ok", "a program with its words apart")

    def test_a_hook_for_some_questions_only_is_not_called_good(self):
        for more in ({"matcher": "Bash"}, {"if": "Bash(git *)"}, {"async": True}):
            self.write(self.group(**more))
            self.assertEqual(self.state_of(), "unknown", more)

    def test_hooks_that_do_not_run_here(self):
        self.write(self.settings | {"disableAllHooks": True})
        self.assertEqual(self.state_of(), "off")
        self.write(self.settings | {"disableAllHooks": False})
        self.assertEqual(self.state_of(), "ok")
        rules, more = self.company / "managed-settings.json", self.company / "managed-settings.d"
        more.mkdir()
        for said in ({"allowManagedHooksOnly": True}, {"disableAllHooks": True}, {"strictPluginOnlyCustomization": True},
                     {"strictPluginOnlyCustomization": ["skills", "hooks"]}):
            for file in (rules, more / "10.json", self.home / ".claude" / "remote-settings.json"):
                self.write(said, file)
                self.assertEqual(self.state_of(), "off", (file.name, said))
                file.unlink()
        self.write({"model": "x", "strictPluginOnlyCustomization": ["skills"]}, rules)
        self.assertEqual(self.state_of(), "ok", "a company that leaves the hooks alone")

    def test_a_profile_of_an_administrator(self):
        file = self.home / check.PROFILE
        file.write_bytes(plistlib.dumps({"allowManagedHooksOnly": True}))
        self.assertTrue(check._locks(check._read(file)))
        file.write_bytes(b"no profile")
        with self.assertRaises(check.STRANGE):
            check._read(file)

    def test_what_cannot_be_read_is_unknown_and_never_ok(self):
        rules, more, sent = self.company / "managed-settings.json", self.company / "managed-settings.d", self.home / ".claude" / "remote-settings.json"
        strange = ("no json", "[]", "7", '{"a":"' + "x" * tasks.SETTINGS_MAX + '"}', "[" * 200000, "\x00")
        for text in strange:
            self.write(text)
            self.assertEqual(self.state_of(), "unknown", text[:20])
        for said in ({"hooks": 5}, {"hooks": {"PermissionRequest": 5}}, {"hooks": {"PermissionRequest": [5]}}, {"hooks": {"PermissionRequest": [{"hooks": [5]}]}}):
            self.write(said)
            self.assertEqual(self.state_of(), "unknown", said)
        self.write(self.settings)
        for text in strange:
            self.write(text, rules)
            self.assertEqual(self.state_of(), "unknown", text[:20])
        rules.unlink()
        self.write({"model": "x"}, sent)
        self.assertEqual(self.state_of(), "unknown", "nobody wrote down what this file may say")
        sent.unlink()
        self.mine.unlink()
        os.mkfifo(self.mine)   # reading it would never end
        self.assertEqual(self.state_of(), "unknown")
        self.mine.unlink()
        self.write(self.settings)
        if os.getuid() == 0:
            self.skipTest("NOT RUN in part: root may read everything")
        more.mkdir(mode=0)
        self.addCleanup(more.chmod, 0o700)
        self.assertEqual(self.state_of(), "unknown", "a folder of rules that nobody may look into")
        more.chmod(0o700)
        self.assertEqual(self.state_of(), "ok")
        self.mine.chmod(0)
        self.assertEqual(self.state_of(), "unknown")


class Ways(unittest.TestCase):
    def test_each_kind_of_address(self):
        def ways(*hosts, opened=()):
            doors = Doors(list(hosts), 0, type("Handler", (), {}), None, is_here=lambda _: False, lan=lambda: None, network=lambda _: None)
            for door in doors.doors:
                door.server = object() if door.host in opened else None
            return doors.handler.ways()
        home, tail = "192.168.0.20", "100.64.0.5"
        self.assertEqual(ways(home, tail, opened=[home]), {"wifi": "ok", "tailscale": "off"})
        self.assertEqual(ways(tail, opened=[tail]), {"tailscale": "ok"})
        self.assertEqual(ways(home, "10.0.0.7", opened=[home]), {"wifi": "ok"}, "one that is open is enough")
        self.assertEqual(ways("10.0.0.7", home, opened=[home]), {"wifi": "ok"})
        self.assertEqual(ways("127.0.0.1", opened=["127.0.0.1"]), {}, "the loopback is no way for a phone")


class Live(test_terminal.Live):
    def check(self, phone=None):
        status, body = (phone or self.phone).ask("GET", "/v2/check")
        self.assertEqual(status, 200, body)
        self.assertEqual(set(body), set(EXAMPLE["reply"]["body"]), "no address goes along")
        self.assertEqual([c["id"] for c in body["data"]["checks"]], [c["id"] for c in EXAMPLE["reply"]["body"]["data"]["checks"]])
        for text in (str(self.tmp), str(Path.home()), socket.gethostname(), "127.0.0.1"):
            self.assertNotIn(text, json.dumps(body))
        return {c["id"]: c["state"] for c in body["data"]["checks"]}, body["data"]["kovan_version"]

    @property
    def host(self):
        return self.server.RequestHandlerClass

    def test_the_whole_answer(self):
        self.pane("work", "sleep 60")
        states, version = self.check()
        self.assertEqual((states["kovan"], states["questions"], states["wifi"], states["tailscale"]), ("ok", "off", "unused", "unused"))
        self.assertTrue(version.startswith("kovan "), version)
        self.assertLessEqual(len(version), check.VERSION_MAX)
        self.host.ways = staticmethod(lambda: {"wifi": "ok", "tailscale": "off"})
        settings = subprocess.run([sys.executable, str(APP), "--state-dir", str(self.store.dir), "hook", "--print", "claude"],
                                  capture_output=True, text=True, timeout=30).stdout
        (self.tmp / ".claude").mkdir(exist_ok=True)
        (self.tmp / ".claude" / "settings.json").write_text(settings)
        self.addCleanup(setattr, tasks, "MANAGED", tasks.MANAGED)
        tasks.MANAGED = ()
        states = self.check()[0]
        self.assertEqual((states["questions"], states["wifi"], states["tailscale"]), ("ok", "ok", "off"))
        self.host.desk.close()
        self.assertEqual(self.check()[0]["questions"], "off", "nobody listens any more")

    def test_only_a_phone_of_this_computer_is_told(self):
        self.assertEqual(self.phone.ask("GET", "/v2/check", headers={})[0], 401)
        self.store.revoke(self.phone.id)
        self.assertEqual(self.phone.ask("GET", "/v2/check"), (401, {"version": 2, "error": "unauthorized"}))

    def test_a_kovan_that_does_not_answer_is_no_error_here(self):
        self.pane("work", "sleep 60")
        self.tmux("kill-server")
        self.assertEqual(self.check()[0]["kovan"], "ok", "no session: it is well, and a phone can start the first one")
        self.host.kovan = Kovan(str(self.tmp / "gone"), socket=self.sock)
        states, version = self.check()
        self.assertEqual((states["kovan"], version), ("off", None))
        self.host.kovan = Kovan(program(self.tmp / "silent", "#!/bin/sh\nexit 3\n"), socket=self.sock)
        self.assertEqual((self.check()[0]["kovan"], self.check()[1]), ("off", None))

    def test_an_old_kovan_is_called_old(self):
        self.pane("work", "sleep 60")
        real = test_terminal.KOVAN
        # As 0.9.0-alpha.4 says it: it does not know the question, and answers all others.
        self.host.kovan = Kovan(program(self.tmp / "old", f'''#!/bin/sh
case " $* " in *" --views "*) echo "kovan: use kovan snapshot [--json] [--names] [--clients]" >&2; exit 1;; esac
exec "{real}" "$@"
'''), socket=self.sock)
        self.assertEqual(self.check()[0]["kovan"], "old")
        # One that has a view, and not all that a phone needs of it.
        self.host.kovan = Kovan(program(self.tmp / "older", '#!/bin/sh\necho \'{"version":1,"panes":[],"own_view":["--own-window","--sight"]}\'\n'))
        self.assertEqual(self.check()[0]["kovan"], "old")

    def test_a_version_with_its_commit_and_its_day_is_whole(self):
        whole = f"kovan 0.9.0-alpha.5 ({'0123456789' * 4}, build 2026.12.23-1)"
        self.host.kovan = Kovan(program(self.tmp / "long", f'#!/bin/sh\necho "{whole}"\n'), socket=self.sock)
        self.assertEqual((len(whole), self.check()[1]), (82, whole))

    def test_the_version_is_a_word_of_another_program(self):
        self.host.kovan = Kovan(program(self.tmp / "loud", "#!/bin/sh\nprintf 'kovan \\342\\200\\2561\\033[31m\\n%0200d\\n' 7\n"))
        version = self.check()[1]
        self.assertEqual(len(version), check.VERSION_MAX)
        self.assertTrue(version.startswith("kovan \\u202e1\\u001b[31m 000"), version)
        self.host.kovan = Kovan(program(self.tmp / "bytes", "#!/bin/sh\nprintf 'kovan \\377'\n"))
        self.assertIsNone(self.check()[1])

    def test_the_program_of_a_task(self):
        self.host.tasks.claude = None
        self.assertEqual(self.check()[0]["claude"], "off")
        path = self.tmp / "claude"
        self.host.tasks.claude = program(path, "#!/bin/sh\n")
        self.assertEqual(self.check()[0]["claude"], "ok")
        path.chmod(stat.S_IRUSR)
        self.assertEqual(self.check()[0]["claude"], "off")

    def test_it_reads_alone(self):
        self.pane("work", "sleep 60")

        def files():
            return {str(p): p.lstat().st_mtime_ns for p in self.tmp.rglob("*") if p.is_file() and p.name != "devices.json"}
        self.check()
        before, windows = files(), self.tmux("list-windows", "-a")
        self.check()
        self.assertEqual((files(), self.tmux("list-windows", "-a")), (before, windows))


if __name__ == "__main__":
    unittest.main()
