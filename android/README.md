# Hive-Z for Android (Kovan-Z in Turkish)

The Android app, in Kotlin and Compose. It is being built, and there is no package of it yet. Without a computer it begins with the way to pair one, and one tap from there is the sample hive. Paired with one, it shows the agents of that computer; the person answers their questions, writes to them, uses their terminals, gives tasks and reads what happened since they looked last.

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

When branches come together, git shows two changes of one line and not a call that the other branch has made wrong. `python3 tools/calls.py` looks for that in seconds, without Gradle: calls that do not fit any more, a name that stands twice, an import, a text or a picture that is not there. It is no compiler, so what it lets pass still has to be built.

## The contract with the computer

`contract/` in the sources has the calls, answers and words of [contract version 2](../docs/contract-v2.md). `ContractTwoTest` reads every file of [tests/contract/v2](../tests/contract/v2) and fails when a new one comes. `PhoneKeys` keeps one key for each computer in the phone's key store. No key that acts signs on a locked phone, on any Android; `NoSignature` says what stood in the way. The alerts have keys of their own that do, and the computer takes those for listening alone.

## Texts

- Every text stands in `app/src/main/res/values/strings.xml` and in `values-tr/strings.xml`, in the words of the iPhone app's [catalog](../ios/KovanApp/Localizable.xcstrings). `TextsTest` fails when one is missing, is empty, takes other arguments or says it in other words, and when a sentence stands in the code. Lint fails on a missing translation too.
- `tools/texts.py` carries them over: `page SearchPage` prints the texts of one Swift file as lines to paste, `fix` takes over a Turkish text that has changed, `left` counts what is still missing, and without a word it says what differs. It needs Python only; `tests/test_android_texts.py` tests it.
- The text `language` is not shown. It says which language of the sample hive belongs to the texts on the screen.

## From another app

`share/` takes words and files that a person shares from another app. Any app can call it, so it takes only `content://`, never a file of its own, and no sign that cannot be seen. The page asks where they go; before that no file is read. Then they take the way of the paper clip: `FileBasket`, and the field of the talk or of the new task. Nothing here sends words.

`Pasted` takes what is pasted or dropped into the field of a talk or of a new task, and a picture that a keyboard offers. Words out of a keyboard come as keys do, also those of its clipboard: no app can tell them apart, so they count as typed. The rest goes the same way, and only from a page that a person sees.

The two words of the icon stand in `Wish`. They are seen outside the door, so they name no agent, no project and no computer.

Android lays the language that a person has chosen for the app over its pages alone. Whatever stands outside a page (a notice, the bee, the tile, the words of the icon) takes its words from `LanguageStore.speaks`, each time anew, and `NewLanguage` says it once more when the choice changes.

## A file that an agent gives

The phone draws a PDF in a process of its own that has no right of the app (`PdfReader`): what a bad file does to the reader ends there. A picture has no such wall. The app itself decodes it, one that an agent gave (`GivenInside`) as well as a photo before it is sent (`PhonePress`), as the iPhone app does. A fault in the phone's own decoder would strike inside the app.

## The sample hive

[sample-hive.json](../ios/KovanKit/Sources/KovanKit/Resources/sample-hive.json) is one file for both apps. A change there changes both.

`SampleComputer` answers the calls of the [contract](../docs/contract-v2.md) out of it, in the place of a computer. So the sample has no pages of its own: a page that a computer fills is filled here too. A call that it does not know it refuses as an older computer does. Nothing of a visit goes over a network, and what a visitor writes goes with the visit.

## Pictures

`tools/pictures.py` makes the pictures and the icon out of those of the iPhone app. Its first lines say what it needs. Run it again when those change, and commit the result.

`tools/screens.py` takes pictures of the app's own pages on an emulator, all of them from the sample hive, in the sizes that Google Play takes. It refuses a phone, and it sends nothing anywhere.

## The work of others

The build writes down every library that goes into the package, with its version and its terms, and the app shows them under Settings. Nobody keeps that list. A new library comes in by itself; when it is under a licence whose text is not in `licences/` yet, the build stops and names both. Put the text there word for word, under the short name of the licence. A licence that names its owner, such as BSD-3-Clause, goes into a folder with the group and the name of its library, and counts for that library alone.

[verification-metadata.xml](gradle/verification-metadata.xml) pins what reads the pairing code, the camera and ZXing, by version and SHA-256. Gradle builds nothing with other bytes. The other libraries are not pinned yet.

## What it does not do yet

Alerts work only while the phone keeps its line to the computer: no push service wakes it.
