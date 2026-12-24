"""Where the iPhone app may connect. iOS asks its own rule after the pinned certificate was accepted, and no test of the kit
meets that rule: a Mac runs those tests outside an app. So the rule itself is read here."""

import plistlib
import re
import unittest
from ipaddress import ip_address, ip_network
from pathlib import Path

IOS = Path(__file__).resolve().parents[1] / "ios"


class Network(unittest.TestCase):
    def setUp(self):
        self.rule = plistlib.loads((IOS / "KovanApp-Info.plist").read_bytes())["NSAppTransportSecurity"]

    def test_home_and_tailscale_and_nothing_else(self):
        self.assertEqual(self.rule, {"NSAllowsLocalNetworking": True, "NSExceptionDomains": {
            "100.64.0.0/10": {"NSExceptionAllowsInsecureHTTPLoads": True}}})

    def test_the_range_is_the_one_that_the_app_calls_tailscale(self):
        """Ways.swift takes an address for Tailscale by its first two numbers."""
        source = (IOS / "KovanKit/Sources/KovanKit/Ways.swift").read_text()
        low, high = map(int, re.search(r"n\[0\] == 100, \((\d+)\.\.\.(\d+)\)\.contains\(n\[1\]\)", source).groups())
        allowed = [ip_network(domain) for domain in self.rule["NSExceptionDomains"]]
        for second in range(256):
            for end in ("0.0", "255.255"):
                one = ip_address(f"100.{second}.{end}")
                self.assertEqual(any(one in network for network in allowed), low <= second <= high, one)

    def test_the_app_never_speaks_plain_http(self):
        for file in (IOS / "KovanKit/Sources").rglob("*.swift"):
            for line in file.read_text().splitlines():
                self.assertNotRegex(line.split("//  ")[0], r'scheme = "http"|"http://\\\(', file.name)


if __name__ == "__main__":
    unittest.main()
