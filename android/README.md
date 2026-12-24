# Hive-Z for Android (Kovan-Z in Turkish)

The Android app, in Kotlin and Compose. It is being built, and there is no package of it yet. Without a computer it shows the sample hive. Paired with one, it shows the agents of that computer; the person answers their questions, writes to them, uses their terminals, gives tasks and reads what happened since they looked last.

## Build and test

You need a JDK 21 and an Android SDK with platform 37.1. Say where the SDK is with `ANDROID_HOME`, or with `sdk.dir` in `android/local.properties`.

```sh
cd android
./gradlew testDebugUnitTest lintDebug
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

These tests run on the computer, without a phone. Only the phone's own key store needs a real Android, a phone or an emulator:

```sh
./gradlew connectedDebugAndroidTest
```

Run it with the phone open and with the phone locked by a PIN: some tests need the one, some the other, and a skipped one says what it needs. On Android 12 to 14 a screen lock must be set.

## The contract with the computer

`contract/` in the sources has the calls, answers and words of [contract version 2](../docs/contract-v2.md). `ContractTwoTest` reads every file of [tests/contract/v2](../tests/contract/v2) and fails when a new one comes. `PhoneKeys` keeps one key for each computer in the phone's key store. No key signs on a locked phone, on any Android; `NoSignature` says what stood in the way.

## Texts

- Every text stands in `app/src/main/res/values/strings.xml` and in `values-tr/strings.xml`, in the words of the iPhone app's [catalog](../ios/KovanApp/Localizable.xcstrings). `TextsTest` fails when one is missing, is empty, takes other arguments or says it in other words, and when a sentence stands in the code. Lint fails on a missing translation too.
- `tools/texts.py` carries them over: `page SearchPage` prints the texts of one Swift file as lines to paste, `fix` takes over a Turkish text that has changed, `left` counts what is still missing, and without a word it says what differs. It needs Python only; `tests/test_android_texts.py` tests it.
- The text `language` is not shown. It says which language of the sample hive belongs to the texts on the screen.

## The sample hive

[sample-hive.json](../ios/KovanKit/Sources/KovanKit/Resources/sample-hive.json) is one file for both apps. A change there changes both.

## Pictures

`tools/pictures.py` makes the pictures and the icon out of those of the iPhone app. Its first lines say what it needs. Run it again when those change, and commit the result.

## The work of others

The build writes down every library that goes into the package, with its version and its terms, and the app shows them under Settings. Nobody keeps that list. A new library comes in by itself; when it is under a licence whose text is not in `licences/` yet, the build stops and names both. Put the text there word for word, under the short name of the licence. A licence that names its owner, such as BSD-3-Clause, goes into a folder with the group and the name of its library, and counts for that library alone.

[verification-metadata.xml](gradle/verification-metadata.xml) pins what reads the pairing code, the camera and ZXing, by version and SHA-256. Gradle builds nothing with other bytes. The other libraries are not pinned yet.

## What it does not do yet

No alerts and no changes of files.
