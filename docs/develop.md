# Build and change the app

[Türkçe](tr/develop.md)

| Folder | What |
|---|---|
| `server/` | `kovan-app serve` and `kovan-app pair`: a small HTTPS server on the computer where KOVAN runs. Python 3.11 or later, no packages to install. It runs KOVAN and its terminal core with fixed arguments and serves the answers to paired phones. |
| `ios/KovanApp/` | The SwiftUI app. An Xcode synchronized folder: files added there are built without editing the project. |
| `ios/KovanKit/` | Data, pairing and rules, without a screen. Its tests run on a Mac. |
| `ios/KovanTerminal/` | The live terminal. [Its own page](../ios/KovanTerminal/README.md) |
| `android/` | The Android app. It is being built, and there is no package of it yet. [Its own page](../android/README.md) |
| `tests/` | Tests of the server against a real KOVAN, of the texts in both languages, and of these pages. |

## Put the app on a phone

You need a Mac with Xcode, an iPhone on a cable (paired, Developer Mode on) and your Apple team ID (10 characters, Xcode > Settings > Accounts).

```sh
KOVAN_IOS_TEAM="ABCDE12345" scripts/install-ios.sh --launch
```

The script builds the app, signs it with your Apple Development identity and installs it. With more than one phone, add `--device` and a UDID from `xcrun devicectl list devices`. The repository carries no team.

## Make a package for Android

You need what [the Android page](../android/README.md) names, and a commit with nothing changed after it.

```sh
(cd android && ./gradlew assembleRelease bundleRelease)
python3 android/tools/package.py check android/app/build/outputs/bundle/release/app-release.aab --names NAMES
python3 android/tools/package.py check android/app/build/outputs/apk/release/app-release-unsigned.apk --names NAMES
```

- **The version.** Android carries the version of the newest iPhone release whose features it has whole, as the parity list shows, and a repair of Android alone keeps that version and raises only the code. Both are lines in `android/app/build.gradle.kts`: `appVersion` and `appRepair`, 0 to 99 and 0 again with a new version. The code that Android compares comes from the two: 0.5.7 gives 500700, its first repair 500701. A store never takes a code twice, so every package that goes out has a new version or a new repair.
- **Beside a newer iPhone** Android keeps the lower number until it has what is new there: the number says what a person finds in the app, not on which day it was built.
- **The check** reads the finished file and answers with yes or no: who it is, exactly the rights that the manifest names, which parts another app can reach, no backup, nothing of the tests, no key, both languages, the size. Every line has to say yes. `NAMES` is a list of your own, a word in each line, of people and computers that must not stand in a package; it stays outside the repository. A name is found where it stands as a word, not inside another one: `fromAyla` is not found. A right, a part or a way into the app that `AndroidManifest.xml` names itself passes, so read a change of that file.
- **The same commit gives the same bytes.** Build it in a second folder and compare: `python3 android/tools/package.py same ONE OTHER` names every file that differs.
- **Shrinking** takes away what no code calls. A name that is only looked up while the app runs needs a line in `android/app/keep.pro`, with its reason. What is missing shows only in a run: `./gradlew connectedTrialAndroidTest -Ptested=trial` runs the tests of a real Android against a second app whose libraries are shrunk like those of the release, and somebody walks through the release itself.
- **The package has no signature.** The key of the store is not in the repository, and nothing here asks for it. The check refuses a package that somebody has signed already. To try a package, sign it with a key that you make for that day and throw away: `keytool -genkeypair`, then `apksigner sign`.

## Test

```sh
(cd ios/KovanKit && swift test)
(cd android && ./gradlew testDebugUnitTest lintDebug)
KOVAN_BIN=/absolute/path/to/kovan python3 -m unittest discover -s tests -t .
```

Tests that need KOVAN or Xcode are skipped by name where there is none.

## Change

- Project settings live in `ios/project.yml`. After a change run `xcodegen generate --spec ios/project.yml` and commit the project too.
- The version in it, 0.2.0 (2), is a placeholder, and a build of your own shows it. A release gets its number when it is built: `xcodebuild … MARKETING_VERSION=0.5.2 CURRENT_PROJECT_VERSION=47`.
- A new text needs an English and a Turkish entry in `ios/KovanApp/Localizable.xcstrings`; a test fails without them.
- A new message for a person belongs in [troubleshooting](troubleshooting.md), in both languages.
