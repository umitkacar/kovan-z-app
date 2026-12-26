"""The runtime gate: the server refuses a Python whose TLS cannot serve iPhones."""
import os
import ssl
import subprocess
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "server"))
from kovan_app.cli import runtime_problem  # noqa: E402


class RuntimeGate(unittest.TestCase):
    def test_libressl_is_refused(self):
        self.assertIn("LibreSSL 2.8.3", runtime_problem((3, 9, 6), "LibreSSL 2.8.3"))
        self.assertIsNotNone(runtime_problem((3, 13, 0), "LibreSSL 3.3.6"))

    def test_old_python_is_refused(self):
        self.assertIn("3.10.14", runtime_problem((3, 10, 14), "OpenSSL 3.4.0 22 Oct 2024"))

    def test_this_python_with_openssl_passes(self):
        self.assertIsNone(runtime_problem((3, 11, 0), "OpenSSL 3.0.13 30 Jan 2024"))
        if not ssl.OPENSSL_VERSION.startswith("LibreSSL") and sys.version_info >= (3, 11):
            self.assertIsNone(runtime_problem())

    def test_the_program_loads_without_what_an_old_python_lacks(self):
        """Python 3.9 of macOS has no tomllib. Loaded at the top it would end the program before its own word about the version."""
        server = str(Path(__file__).resolve().parent.parent / "server")
        run = subprocess.run([sys.executable, "-B", "-c", f"import sys; sys.path.insert(0, {server!r}); sys.modules['tomllib'] = None; import kovan_app.cli"],
                             capture_output=True, text=True, timeout=60)
        self.assertEqual(run.returncode, 0, run.stderr)

    def test_main_refuses_a_libressl_python(self):
        system = "/usr/bin/python3"
        if not os.path.exists(system):
            self.skipTest("no /usr/bin/python3 here")
        probe = subprocess.run([system, "-c", "import ssl; print(ssl.OPENSSL_VERSION)"], capture_output=True, text=True)
        if not probe.stdout.startswith("LibreSSL"):
            self.skipTest(f"{system} is not LibreSSL here")
        server = str(Path(__file__).resolve().parent.parent / "server")
        run = subprocess.run([system, "-c", f"import sys; sys.path.insert(0, {server!r}); "
                              "from kovan_app.cli import main; sys.exit(main(['devices']))"],
                             capture_output=True, text=True, timeout=60)
        self.assertEqual(run.returncode, 2, run.stderr)
        self.assertIn("needs Python 3.11+ built with OpenSSL", run.stderr)


if __name__ == "__main__":
    unittest.main()
