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

- **The version.** Android carries the version of the newest iPhone release whose features it has whole, as the parity list shows, and a repair of Android alone keeps that version and raises only the code. Both are lines in `android/app/build.gradle.kts`: `appVersion` and `appRepair`, 0 to 99 and 0 again with a new version. The code that Android compares comes from the two: 0.5.8 gives 500800, its first repair 500801. A store never takes a code twice, so every package that goes out has a new version or a new repair.
- **The server** says its number with `kovan-app --version`. It is one line, `server/kovan_app/__init__.py`, and is set with the release; between two releases it is that of the last one.
- **Beside a newer iPhone** Android keeps the lower number until it has what is new there: the number says what a person finds in the app, not on which day it was built.
- **The check** reads the finished file and answers with yes or no: who it is, exactly the rights that the manifest names, which parts another app can reach, no backup, nothing of the tests, no key, both languages, the size. Every line has to say yes. `NAMES` is a list of your own, a word in each line, of people and computers that must not stand in a package; it stays outside the repository. A name is found where it stands as a word, not inside another one: `fromAyla` is not found. A right, a part or a way into the app that `AndroidManifest.xml` names itself passes, so read a change of that file.
- **From nothing.** A package for a person is built in a new copy of its commit, never in a folder that has been built in before. A build that goes on from an earlier one takes what that one had merged: the bundle then bears other line numbers beside some texts, and nobody can compare it with one from another computer.
- **One commit, the same bytes.** 95642121 gave the same APK and the same AAB on two computers, one with 8 processors and one with 40. That was one pair and is no promise for the next commit: build it on a second computer and compare. A package for a person still comes out of one build: that one is checked, tried and signed, and nobody builds it once more for the signature. Two commits differ in more than their name, even if nothing of the app has changed. `python3 android/tools/package.py same ONE OTHER` names every file that differs between two.
- **One commit, two packages.** The shrinker that this build brings (R8 9.5.29) makes one of its choices now one way and now the other, also in two builds of the same commit: the type of one parameter in the coroutines library is `ContinuationImpl` in one package and `Continuation` in the next. The app does the same with both, as far as the code says, but `classes.dex` and `baseline.prof` have other bytes. `-Pandroid.r8.threadPoolSize=1` does not end it: of eight builds of 46d2f43d with that switch, each from nothing, four came out one way and four the other. All of one way were the same file, to the last byte. So whoever holds a package against one from another computer builds until the same way comes, which is about every second time, and compares then. By its source R8 9.6 no longer has the fault: look again when the tools are renewed.
- **Shrinking** takes away what no code calls. A name that is only looked up while the app runs needs a line in `android/app/keep.pro`, with its reason. What is missing shows only in a run: `./gradlew connectedTrialAndroidTest -Ptested=trial` runs the tests of a real Android against a second app whose libraries are shrunk like those of the release, and somebody walks through the release itself.
- **The package has no signature.** The key of the store is not in the repository, and nothing here asks for it. The check refuses a package that somebody has signed already. To try a package, sign it with a key that you make for that day and throw away: `keytool -genkeypair`, then `apksigner sign --v1-signing-enabled false --alignment-preserved true`. The first way of signing lays files into the package that Android 10 and later do not read, and one of them bears the name of the key. The second switch leaves every byte of the package where the build has laid it.
- **After the signature** the file is another one than the one that was checked. `python3 android/tools/package.py signed CHECKED SIGNED --certificate SHA256` says whether every byte is still the one that was checked, and nothing but the signature came to it. Take the SHA-256 from whoever has the key, not from the package.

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
