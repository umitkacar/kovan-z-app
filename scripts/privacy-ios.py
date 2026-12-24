#!/usr/bin/env python3
"""privacy-ios.py KOVAN.app : whether the app says why it uses what Apple wants a reason for.

Apple reads the programs themselves, the parts of others in them too, and refuses an app whose PrivacyInfo.xcprivacy leaves out a
kind that it finds. So the programs are read here in the same way: the app and each extension, every one against the file in its own
folder. Says each kind that is used and not declared, and ends with 1; the other way round is only a line."""

import plistlib
import re
import subprocess
import sys
from pathlib import Path

KIND = "NSPrivacyAccessedAPICategory"
# "Describing use of required reason API" at developer.apple.com: names of C and of keys, and names of methods.
USES = {
    "FileTimestamp": ({"stat", "fstat", "lstat", "fstatat", "getattrlist", "fgetattrlist", "getattrlistat", "getattrlistbulk", "NSFileCreationDate", "NSFileModificationDate",
                       "NSURLCreationDateKey", "NSURLContentModificationDateKey"}, {"creationDate", "modificationDate", "fileModificationDate"}),
    "SystemBootTime": ({"mach_absolute_time"}, {"systemUptime"}),
    "DiskSpace": ({"statfs", "fstatfs", "statvfs", "fstatvfs", "NSFileSystemFreeSize", "NSFileSystemSize", "NSURLVolumeTotalCapacityKey", "NSURLVolumeAvailableCapacityKey",
                   "NSURLVolumeAvailableCapacityForImportantUsageKey", "NSURLVolumeAvailableCapacityForOpportunisticUsageKey"}, set()),
    "ActiveKeyboards": (set(), {"activeInputModes"}),
    "UserDefaults": ({"OBJC_CLASS_$_NSUserDefaults"}, set()),
}


def used(program: Path) -> dict[str, list[str]]:
    listed = subprocess.run(["nm", "-u", str(program)], capture_output=True, text=True, check=True).stdout
    names = {line.split()[-1].removeprefix("_") for line in listed.splitlines() if line.strip()}
    if not names:
        raise SystemExit(f"{program}: nothing can be read out of it")
    methods = {word.decode() for word in re.findall(rb"(?<=\0)[A-Za-z]{8,40}(?=\0)", program.read_bytes())}
    found = {kind: sorted(calls & names | said & methods) for kind, (calls, said) in USES.items()}
    return {kind: names for kind, names in found.items() if names}


def declared(bundle: Path) -> dict[str, list[str]]:
    file = bundle / "PrivacyInfo.xcprivacy"
    if not file.exists():
        return {}
    rows = plistlib.loads(file.read_bytes()).get("NSPrivacyAccessedAPITypes", [])
    return {row["NSPrivacyAccessedAPIType"].removeprefix(KIND): row.get("NSPrivacyAccessedAPITypeReasons", []) for row in rows}


def main(app: Path) -> int:
    missing = 0
    for bundle in [app, *sorted((app / "PlugIns").glob("*.appex"))]:
        name = plistlib.loads((bundle / "Info.plist").read_bytes())["CFBundleExecutable"]
        uses, says = used(bundle / name), declared(bundle)
        for kind, names in uses.items():
            if not says.get(kind):
                missing += 1
                print(f"{bundle.name}: uses {', '.join(names)} and gives no reason: {KIND}{kind} is missing in PrivacyInfo.xcprivacy", file=sys.stderr)
        for kind in says.keys() - uses.keys():
            print(f"{bundle.name}: gives a reason for {kind} and does not use it any more")
    return 1 if missing else 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        raise SystemExit("privacy-ios.py KOVAN.app")
    raise SystemExit(main(Path(sys.argv[1])))
