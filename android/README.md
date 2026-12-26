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

A test that waits for nothing looks like any other one, only slower. For Compose a page counts from ON_RESUME until the next step out. Before `setContent`, and while the app is not in front, each `waitForIdle` and each `runOnIdle` waits two seconds for a page and then goes on without a word. There a test moves the clocks itself (`mainClock.advanceTimeBy`, `idleFor` of the main looper), or changes its state with `runOnUiThread`.

When branches come together, git shows two changes of one line and not a call that the other branch has made wrong. `python3 tools/calls.py` looks for that in seconds, without Gradle: calls that do not fit any more, a name that stands twice, an import, a text or a picture that is not there. It is no compiler, so what it lets pass still has to be built.

## The contract with the computer

`contract/` in the sources has the calls, answers and words of [contract version 2](../docs/contract-v2.md). `ContractTwoTest` reads every file of [tests/contract/v2](../tests/contract/v2) and fails when a new one comes. `PhoneKeys` keeps one key for each computer in the phone's key store. No key that acts signs on a locked phone, on any Android; `NoSignature` says what stood in the way. The alerts have keys of their own that do, and the computer takes those for listening alone.

## Texts

- Every text stands in `app/src/main/res/values/strings.xml` and in `values-tr/strings.xml`, in the words of the iPhone app's [catalog](../ios/KovanApp/Localizable.xcstrings). `TextsTest` fails when one is missing, is empty, takes other arguments or says it in other words, and when a sentence stands in the code. What the iPhone app has no words for is named in `app/src/test/resources/only-here.txt`, one name in a line. Lint fails on a missing translation too.
- `tools/texts.py` carries them over: `page SearchPage` prints the texts of one Swift file as lines to paste, `fix` takes over a Turkish text that has changed, `left` counts what is still missing, and without a word it says what differs. It needs Python only; `tests/test_android_texts.py` tests it.
- The text `language` is not shown. It says which language of the sample hive belongs to the texts on the screen.

## From another app

`share/` takes words and files that a person shares from another app. Any app can call it, so it takes only `content://`, never a file of its own, and no sign that cannot be seen. The page asks where they go; before that no file is read. Then they take the way of the paper clip: `FileBasket`, and the field of the talk or of the new task. Nothing here sends words.

A picture out of the files is called "Photo.jpg", as one out of the photos and one that was shared: its own name can say when it was taken, and [privacy.md](../docs/privacy.md) promises that the time does not go along. Other than on the iPhone, which sends the name, and on purpose. A PDF and a text keep their names.

`Pasted` takes what is pasted or dropped into the field of a talk or of a new task, and a picture that a keyboard offers. Words out of a keyboard come as keys do, also those of its clipboard: no app can tell them apart, so they count as typed. The rest goes the same way, and only from a page that a person sees.

The three words of the icon stand in `Wish`. They are seen outside the door, so they name no agent, no project and no computer. The app makes them itself. One that is fixed in the package Android opens in a way that throws the open page away. They lead by `.Visit`, as the touch on an alert does, and no other app can call that.

Android lays the language that a person has chosen for the app over its pages alone. Whatever stands outside a page (a notice, the bee, the tile, the words of the icon) takes its words from `LanguageStore.speaks`, each time anew, and `NewLanguage` says it once more when the choice changes.

## A file that an agent gives

A table in an agent's words is drawn as one (`TalkTable`, `TableCard`). What is not certainly a table stays the code that it is on the iPhone: rows with more or fewer cells, no line of dashes, one column (a frame around one word could be taken for a button), more than 12 columns, more than 300 cells in all tables of one text, or more than 30 addresses in one row. For the ear a row is one thing that names the column before each cell.

The phone draws a PDF in a process of its own that has no right of the app (`PdfReader`): what a bad file does to the reader ends there. The words of a page and the addresses in it are read by a second process of the same kind, with a copy of the file of its own (`PdfWords`): it begins with the first tap or long press, or at once for a person who hears the screen, and when it hangs it is ended after five seconds while the pages go on. An end of a mark that is pulled beyond a line stays in that line: Android itself would take the nearest letter, which may stand in the line above. Android can do it since 15; an older phone says at the first touch that it cannot. A newer part of the system (S Extensions 13) brings a reader for this to some phones with 12 to 14, `PdfRendererPreV`: nobody has seen it at work, so it is not used. What comes back is taken for the words of a stranger: only an address that `WebAddress` knows asks to be opened, and beside "Copy" stands what would be copied, for a file can show one thing and hold another. A page that was scanned has no words. A picture has no such wall. The app itself decodes it, one that an agent gave (`GivenInside`) as well as a photo before it is sent (`PhonePress`), as the iPhone app does. A fault in the phone's own decoder would strike inside the app.

## Outside the app

`outside/` has the bee on the home screen (`HomeBee`) and the tile in the quick settings (`BeeTile`). Both show two numbers, who waits and who works, and how old they are; never a name, a question or an address. They read what the app or its listening service has written down, ask no computer and wake no phone, and with nobody having put them there nothing is written down. An app that has a door says no number there, and only that somebody waits; so does the tile on a locked phone.

## One after the other

- From two on, the Inbox and the hive lead through everybody who asks, has stopped at an error, or has finished unseen (`Round`). It has no page of its own: `RoundRow` stands over the field of each one's page, names who comes next and leads there.
- It leads and decides nothing. It never goes on by itself, no answer comes out of the row, and nobody is allowed anything together with others. Whoever asks still comes once more behind the others, and so does each one where something of mine is not certain, has not gone or came back: a message that waits on the phone goes only while her page is open, but for one whose way was cut off. What the computer keeps for her is no doubt. An error is not called seen once a message went to her from there: the next one looks the same.
- The row has one place for both words, so it counts only when it has stood a moment, anew with each word and each name. It stands under the card of her question from the first drawing on: the buttons there do not move, and it is as high with every text: a line that is too long is cut, and TalkBack reads it whole. For the same reason the way in stands under the question of the hive, and in the Inbox under those who wait.
- Each page begins at the talk, also when only her terminal takes the answer: else the keys of the terminal would lie where the finger has just tapped.
- "You have seen them all" is said only by a reading of the last 15 seconds in which every session and the Inbox could be read, the computer knows who is in each pane, and no handoff waits. Whoever waits and cannot be named is counted in its place. There is no button at the end: the way back stands above. The order lives in memory alone and ends when the person goes away.

## The search in the hive

- Android only. From six rows on `HiveSearch` finds an agent by her name, session, folder, task or state, and one state can be chosen by touch. It looks in the reading that the phone has: it asks the computer nothing, and the words are not in the saved state of the page. It closes when the app is left.
- Whoever was found stays in the list until something else is asked, also when her state changes, so that no row moves away under a finger. "Nobody" is never said without the chosen state, and not without a word when a session could not be read.

## A message whose way was cut off

- The phone had no line or was locked in the middle of the call: while the app runs the message goes by itself when the computer is reached again, with the same id, within two hours of the tap. Behind that it comes back, and the person decides. "Take back" stands beside it until it has gone, and whoever touches that has decided, also when the computer is silent. Android only is that her talk may be closed meanwhile. On the iPhone it goes while her talk is open, and there also after a new start of the app.
- The Inbox names every message that waits on the phone and knows the name of its talk, whether the line is gone or the computer did not take it. It stands there until its end is known (`promised` in `TalkRoom`): she has it, the computer has it, the person has it back, or it failed, and then the row says why. A computer that has no room for it is asked again with each look, for the same two hours.
- The wish to have one back (`isWanted`) is on the disk before the computer is asked, also for one that waits there already. As long as no answer has come the phone asks again with each look, also in the next run, and gives the message to nobody. "Send now" takes the wish away.
- It goes only behind the list of the computer, and only with the name of the talk that the person had before them (`talk` in `keep`): in another conversation it is not typed. How old it is says a clock that nobody can set. More than two minutes late it tells her when it was written, and that this was perhaps before her last words (`written_to_her_late`): what she has said since the phone does not know.
- After a new start of the app it goes only while her talk stands before the person: the first look shows it, and the next one lets it go, behind a list of the computer that has come (`isGoing`, `unseen` in `TalkRoom`). From the Inbox and from any other page nothing goes, and there it is a doubt. It has the same id, the same pairing and the name of its talk. Two clocks have to say that it is not two hours old, both in the same start of the phone (`isInTime`): the one can be set, and the other begins anew. A command does not go, for it means the moment in which it was written. The next words wait behind it, so she reads them in their order.
- It goes also while another computer is open (`staying` in `AppModel`): its talk lives on with the line of its own computer, which is asked twice a minute.
- Known: nothing goes while the app is not in front. A command, and a message without the name of its talk, do not go to a computer that is not open: whoever opens another one meanwhile finds them later as a doubt, or as a draft when they never left the phone. One that never left the phone and has no name, because there was no page of her talk yet, goes into the talk that she is in then, but only while her talk is open here. A message that waited on the phone and never left it is a draft after a new start. While her talk has no name, as when her record stands in two project folders, a message that was written below its words waits for it, and after two hours it comes back. Where nobody can type to her for the moment, a message goes only once her page has been opened again.

## A tap holds for half a minute

- What allows, starts or ends something bears the moment of its tap (`Tap`): a yes, "now" with a message, a new agent, the end of one, and a task that names nobody, since that one can start an agent. Behind 30 seconds, by a clock that goes on while the phone sleeps, `SignedLine` signs it no more, neither at a further try nor over another address. The page says so, and the person taps again; of a message only the "now" is lost, and the words go. A no and a stop are never too late, and go before all others (`Places`).
- A call is signed when it has its line and not before. So a phone that is locked or not in front opens a line once and says nothing on it: it finds only then that it may not sign. When there is no line at all, the key is asked afterwards, for a key that is lost has to be named also when the computer is off.

## A message to several agents

- Android only, and only where the computer keeps a message (`keeps`). The way in stands above the rows of the search, and in a hive too small for a search in its place beside the switch, from two agents on who can get one; at most 20 agents of the open computer. The package `several/` has it: `Choice` (who is ticked), `SeveralRoom` (the calls), `ToSeveral` (what is on the disk), `SeveralPage`.
- Nobody who asks something gets it. Whoever ended with a question is not ticked by itself, and her question stands under her name. A line that the phone writes goes before the words in any case, and says when they were written and that several got them. The message names the talk whose words stood on the last page when it opened (`talk` in `keep`): when her conversation was begun anew since, it comes back. For whoever could not be read there is no such name, and after a lost answer her message is not said again by itself.
- Nothing is sent from the page with the keyboard. All of it stands once more on a page of its own, with her last sentence under each name: one line, which loses its beginning when it is too long, for a question stands at the end. The button there counts only after 0.6 seconds, anew with each other name and with new words of one of them, and not while another app draws over the page (`allowsOnlyInSight`). With a door the phone's lock asks before it goes.
- Nobody gets it twice. The whole list with its ids is on the disk before the first call. A lost answer is a doubt: the same id is asked again within ten minutes, never a new one, and never after the app was ended.
- The calls need the app in front, for the key that signs them. When it leaves, the rest is not sent, and the page says how many are left. "Send to the rest" does not look at them again: hours later one of them may have asked something in words, and what she reads then is the line that says when the message was written.
- The words are never in two places, and never in none. As long as somebody can still get them they lie with the message. Behind a taking back, or when the computer gave one back, they stand in the field again, and whoever did not get them is ticked. The same when an agent has ended or the computer refused them. With a doubt they stay with the message, and stand on its page. Before that `/v2/say/drop` is asked for each: an earlier call can still be on its way, and the same words get a new id only behind its `dropped`, or behind a `back`. A no behind a lost answer is a doubt, too: the first try can still be under way.
- A message that all have goes by itself after a day. Any other stays until the person puts it away, or they would believe that all have it. Before that the computer lets go of each doubt (`/v2/say/drop`): as long as it has one, nothing else of this phone goes to that agent. Without an answer the message stays here. A new message that takes its place carries the ids of its doubts (`owed`) until the computer has let go of them. What is being written goes after 30 days, as every draft. Whoever could not be read gets nothing more behind two hours, also when the clock of the phone was set back.
- **What they have said to it** stands on its page, under each name (`Answers`, `talk/AnswerTo`). The message comes back in her talk with its id; her words behind it, up to the next thing that a person typed, belong to it. The talks are read one behind the other and only while the page is open, and no word goes to the disk. "Answered" stands there only when the computer looked at her after her last word and she rested; it does not say that she has done it. Is a message of a person behind her words, nobody knows whether they were all, and the page says that the talk went on. The host has no sign for whoever was stopped by a person: half a sentence counts as an answer there, and a line on the page says so. A question that ends a long answer stands below it when the rest is cut. Nothing is allowed or sent from there.
- The computer keeps a book for each pairing. After a new one with the same computer whoever waited or was in doubt stays a doubt that nothing ends: the old pairing may still type it.

## A message that only the phone knows of

- The rule of the Inbox (`CameBack`) is one: a message stands there as soon as nobody looks into her talk and only this phone knows of it. While that talk lives the row reads its state from there (`One.going`) and says whether the phone brings it there by itself or it waits for her page (`One.isHeld`). It says nothing that her talk would not say.
- "Not sent yet" stands there a minute after the person has sent it, and never of one that was tried: that one is a doubt, also when the list of the computer does not name it any more. The phone does not conclude it from a silent computer. It writes down that it is about to send before it does (`tried`), so what has no such mark never left.
- "Open her talk and stay there until it has gone" is said only while the hive is live and she runs in it; not of a command, nor of one from an earlier pairing. Behind two hours it says that it came back.
- Showing it sends nothing. It goes by itself where the rules above let it, and nowhere else.
- Its words are on no computer for certain, so its note stays until the person sends it, takes it back or removes it. Every other note of a talk goes when nobody has touched it for 30 days (`TalkMemory.prune`), and all of them go with Unpair.
- When its words go to another agent, her own talk does not hand it over once more (`TalkRoom.leaves`).

## For the ear, and for large letters

- What a finger does by dragging, staying or pinching has an action beside it, for a screen reader and for a switch: a message and a line of the terminal are copied, the terminal goes to older lines and changes its size, a picture grows.
- From a letter size of 1.5 on, `hasLargeLetters` puts signs above their words and gives names room for all of their letters. `OneLine` is for a name whose end counts.
- `EveryPageTest` walks through the pages by day and by night, on a wide glass, and with the largest letters in both languages. `PageCheck` names what is cut, pale, hidden, too small for a finger or without a word for the ear. What stays as it is on purpose stands in the test with its reason.

## Sentences of one's own

What a person writes again and again can be kept: a message of theirs by staying on it, or the text in the field out of the list. `OwnSentences` holds at most 30, each of 500 letters at most, in `sentences.json` in the folder that no backup takes along. It lies beside the pairings and not in one of them: the sentences are the same for every computer, and unpairing leaves them. Settings say how many there are and take all of them off. The sample hive has none of them: only its Settings do, for whoever has unpaired the last computer.

They stand in the list of her commands, above these. A tap writes one at the cursor (`FieldWords.puts`), behind a marked word and never in its place, and sends nothing. The list opens with "/" beside the empty field, and by staying in a field that is not empty. For the ear both are actions.

The field of a new task has the same list, without commands: its row stands below "Add a photo or a file" as soon as one sentence is kept.

## A key that allows

A yes to a question counts only when the first line of its command that has a word in it, or without a command its title, has stood on the glass for a moment in one piece since that question is there, with no page and no window of the app over it: `QuestionCard` measures it itself, whatever moved the page, and a touch before that leads to the beginning. A no waits for nothing.

A button that can allow something (her question, the one that asks once more, ending an agent, pairing by a link, the keys below the terminal), and the two that send to several agents or to the rest of them, since they begin up to twenty turns, takes a touch only while no other app's window lies over the page, and a key only when the person went to it with Tab or an arrow, at least 600 ms ago and without leaving the window (`allowsOnlyInSight`, `ChosenByKey`). Where Android cannot keep other windows away, before 12, a key never allows. The page says why nothing happened. Two things stay open: what a screen reader or a switch presses comes neither as a touch nor as a key, so it is not held back, or somebody with a switch could allow nothing; and whoever types into the terminal answers there with one key, as at the computer.

## A real keyboard

| Key | What it does |
|---|---|
| Enter, Shift+Enter | sends or gives what stands in the field; a new line. On the glass Enter makes a line. In a message to several agents it leads to the last page and sends nothing. |
| Ctrl+1, 2, 3 | the hive, the Inbox, the settings |
| Ctrl+Shift+1, 2, 3 | the same, also out of her terminal, which takes every other key with Ctrl |
| Ctrl+N, Ctrl+F | a new task; the search of the hive or of her talk |
| Ctrl+J | the next one of a round |
| Escape | back, but in her terminal it is hers |
| Tab, Shift+Tab | on and back, also out of a field: a message gets no tab |
| Page Up, Page Down | the pages of the talk, while the hands stay in the field; those of the search, while they stay in its field; after the first Tab, the names on the last page of a message to several, the changes in a folder and in one file, and a given file |

A page says with `OnCommand` what a key does while it is there and nothing lies over it. `Commands` hears only of keys that no field, no button and no terminal took, and gives the same to Android's own list (Meta and /). Whoever leads away from a page tells it so (`Left`): it is left as by its own way back.

In her terminal the keys are hers. But on a phone that cannot keep other apps' windows away (Android 10 and 11), no key of a real keyboard answers a question there: while she may ask something, only Escape and the arrows go to her, each with nothing else held, and the page says that it takes a touch. A reading that is older than five seconds, or not certain, counts as a question. Once a key was held back, the next ones are too, until somebody touches the page: half a line would be worse than none. Known: letters that are tapped on the phone's own keyboard still go to her, for a touch has opened it. And the app hears of a question with the next reading, about three seconds later at most, and a key that is pressed before that still goes to her.

`Marks` draws the ring around the place where somebody stands. A place that is cut to a shape of its own gives that shape to it.

No key reaches these yet: copying one message or one line, marking in a PDF and an address in it, the older lines of a terminal, the size of its letters and of a picture, her whole name over a bar that cuts it, and the mark "seen" of one row in the Inbox; what is wider than the page in her talk, a table or code; and keeping a sentence, and in her talk the list of them while something stands in the field.

## The sample hive

[sample-hive.json](../ios/KovanKit/Sources/KovanKit/Resources/sample-hive.json) is one file for both apps. A change there changes both.

`SampleComputer` answers the calls of the [contract](../docs/contract-v2.md) out of it, in the place of a computer. So the sample has no pages of its own: a page that a computer fills is filled here too. A call that it does not know it refuses as an older computer does. Nothing of a visit goes over a network, and what a visitor writes goes with the visit.

Her terminal there is painted by `SampleScreen` as KOVAN paints a real one. Known: in the sample one cannot look back in the terminal. The last 40 rows stand there, which holds each script as it begins. More is not there, and no page says so: files that go along with a message or a task, her commands, the terminal in the search, and the board. As at a computer, an agent of Codex cannot be closed.

## Pictures

`tools/pictures.py` makes the pictures and the icon out of those of the iPhone app. Its first lines say what it needs. Run it again when those change, and commit the result.

`tools/screens.py` takes pictures of the app's own pages on an emulator, all of them from the sample hive, in the sizes that Google Play takes. It refuses a phone, and it sends nothing anywhere.

## The work of others

The build writes down every library that goes into the package, with its version and its terms, and the app shows them under Settings. Nobody keeps that list. A new library comes in by itself; when it is under a licence whose text is not in `licences/` yet, the build stops and names both. Put the text there word for word, under the short name of the licence. A licence that names its owner, such as BSD-3-Clause, goes into a folder with the group and the name of its library, and counts for that library alone.

[verification-metadata.xml](gradle/verification-metadata.xml) holds the SHA-256 of every file that Gradle fetches: the libraries of the app and of its tests, the plugins, the compilers and lint. Nothing is built with other bytes, or with a file that is not in it. So a new version of a library is not built until its sums are written: change it in the build file, then `tools/sums.py write`, `control` and `compare`, with an empty folder outside the repository. The first writes the list, the second shows that a build falls when one sum is another, the third holds the sums against those that the repositories publish.

## What it does not do yet

Alerts work only while the phone keeps its line to the computer: no push service wakes it.

When the last computer ends the alerts, one quiet notice says so until the page of the alerts has been read. A restart of the phone takes that notice away before, for without alerts nothing of the app begins by itself. The settings still say it.
