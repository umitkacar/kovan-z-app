# Build and change the app

| Folder | What |
|---|---|
| `server/` | `kovan-app serve` and `kovan-app pair`: a small HTTPS server on the computer where KOVAN runs. Python 3.11 or later, no packages to install. It runs KOVAN and its terminal core with fixed arguments and serves the answers to paired phones. |
| `ios/KovanApp/` | The SwiftUI app. An Xcode synchronized folder: files added there are built without editing the project. |
| `ios/KovanKit/` | Data, pairing and rules, without a screen. Its tests run on a Mac. |
| `ios/KovanTerminal/` | The live terminal. [Its own page](../ios/KovanTerminal/README.md) |
| `android/` | The Android app, today with the sample hive only. [Its own page](../android/README.md) |
| `tests/` | Tests of the server against a real KOVAN, of the texts in both languages, and of these pages. |

## Put the app on a phone

You need a Mac with Xcode, an iPhone on a cable (paired, Developer Mode on) and your Apple team ID (10 characters, Xcode > Settings > Accounts).

```sh
KOVAN_IOS_TEAM="ABCDE12345" scripts/install-ios.sh --launch
```

The script builds the app, signs it with your Apple Development identity and installs it. With more than one phone, add `--device` and a UDID from `xcrun devicectl list devices`. The repository carries no team.

## Test

```sh
(cd ios/KovanKit && swift test)
(cd android && ./gradlew testDebugUnitTest lintDebug)
KOVAN_BIN=/absolute/path/to/kovan python3 -m unittest discover -s tests -t .
```

Tests that need KOVAN or Xcode are skipped by name where there is none.

## Change

- Project settings live in `ios/project.yml`. After a change run `xcodegen generate --spec ios/project.yml` and commit the project too.
- A new text needs an English and a Turkish entry in `ios/KovanApp/Localizable.xcstrings`; a test fails without them.
- A new message for a person belongs in [troubleshooting](troubleshooting.md), in both languages.
