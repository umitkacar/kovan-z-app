# From the terminal to the phone

What a person does in a terminal with KOVAN and its agents, and where the app does it.

- **OWN**: a screen or a button of the app.
- **LIVE**: through the live terminal in the app, which carries every key.
- **PC**: stays on the computer, with the reason.
- **Never**: the app will not do it, with the reason.

**From** is the first version of the app that has it. A row whose version is out names the tests that prove it; a later row has "planned". `tests/test_parity.py` keeps this honest: it fails when a version is out and one of its rows has no test, when a named test does not exist, when a row that stays on the computer gives no reason, and when KOVAN has a command that is not in this file.

## In an agent's terminal

| What | How | From | Where in the app, or the reason | Tests |
|---|---|---|---|---|
| Read the last lines | OWN | 0.2 | An agent's page. The live terminal takes its place in 0.3 | server `LiveServer.test_paired_phone_reads_kovan_json_and_revocation_is_immediate`, ios `ClientTests.testInboxPreviewFlow` |
| Read the screen | LIVE | 0.3 | Terminal, in colours, as it changes | ios `ScreenLinkTests.testItAsksForWhatItHasNotSeenAndNamesTheSizeBeforeThePicture`, ios `CanvasTests.testARecordedViewIsDrawn`, ios `LiveTests.testTheSizeOfHerPaneArrives` |
| Read the talk | OWN | 0.3 | Talk: my messages, the agent's, its work in one line. Claude Code only; for another agent the terminal opens | server `Talk.test_what_was_said_and_done`, server `WhoseRecord.test_the_number_and_the_start_of_the_process_count`, ios `TalkRoomTests.testItOpensAtTheFirstThingIHaveNotRead` |
| Write a request | OWN | 0.3 | Talk, when the agent is ready and its input box is empty | server `Disturbed.test_it_is_typed_once_and_then_sent`, server `Disturbed.test_who_is_not_ready_gets_nothing`, ios `TalkRoomTests.testAMessageGoesToAReadyAgentAndDisappearsWhenItIsInTheTalk` |
| Answer a question | LIVE | 0.3 | Terminal, the keys below it | server `LiveTerminal.test_colours_come_and_turkish_letters_go_byte_for_byte`, ios `SessionTests.testKeysArriveInTheOrderInWhichTheyWereMade` |
| Answer a question with a button | OWN | 0.4 | The queen and Talk; yes or no, for Claude Code with its setting | server `Asking.test_yes_and_no_each_once`, ios `AnsweringTests.testOneTapIsOneAnswer`, ios `AnsweringTests.testAThumbOnItsWayDoesNotMeetTheNextQuestion` |
| Answer from the lock screen | OWN | 0.5 | The alert, with Face ID | planned |
| Stop: Esc | LIVE | 0.3 | Terminal keys | ios `LiveTests.testEscapeAndShiftTabArriveAsOneKeyEach` |
| Stop: Ctrl-C | LIVE | 0.3 | Terminal: ctrl, then the letter on the keyboard | ios `CanvasTests.testControlAndCStopsAndLetsGo` (needs UIKit: runs as a Mac Catalyst test) |
| Stop with a button | OWN | 0.4 | Talk, beside what she does now | server `ClaudeCode.test_she_stops_and_goes_on_with_the_next_message`, ios `StoppingTests.testOneTapStopsTheTurnThatStandsThere` |
| Look back | LIVE | 0.3 | Terminal, scroll | ios `CanvasTests.testOlderLinesCanBeSeenAndTheEndComesBack` |
| Search in the terminal | OWN | 0.4 | The magnifier on an agent's page: the talk and the older lines of the terminal, searched on the phone | server `Back.test_all_that_she_has_written`, ios `OldLinesTests.testAsATurkishReaderTypes`, ios `OldLinesTests.testATalkIsReadWithWhoAndWhen` |
| Paste | LIVE | 0.3 | Terminal | server `LiveTerminal.test_a_large_paste_arrives_whole_as_one` |
| Select and copy | LIVE | 0.4 | Terminal, on the spot | ios `CanvasTests.testAWordIsMarkedByALongPressAndCopied` (needs UIKit: runs as a Mac Catalyst test) |
| Change the mode: Shift-Tab | LIVE | 0.3 | Terminal keys | ios `LiveTests.testEscapeAndShiftTabArriveAsOneKeyEach` |
| Slash commands | LIVE | 0.3 | Typed in the terminal | server `LiveTerminal.test_colours_come_and_turkish_letters_go_byte_for_byte`, ios `SessionTests.testKeysArriveInTheOrderInWhichTheyWereMade` |
| Slash commands from a list | OWN | 0.5 | Talk | planned |
| Give a photo or a file | OWN | 0.4 | Talk, the paper clip beside the field: photos, PDF and text, always with a sentence | server `Sent.test_a_file_and_the_words_that_go_with_it`, ios `TalkRoomTests.testAFileGoesWithTheWordsAndNeverAlone`, ios `ContractTwoVectorTests.testAPhotoLeavesItsPlaceOnThePhone` |
| Speak | OWN | 0.4 | Talk, Turkish and English | planned |
| Use a plain shell | LIVE | 0.4 | Terminal. It stays while programs come and go in it | server `Shell.test_programs_come_and_go`, server `Shell.test_it_ends_with_the_shell`, ios `OpenedPaneTests.testAShellStaysWhileAnotherProgramIsInFront` |
| Mouse and links | LIVE | 0.4 | Terminal; a link shows its address first | planned |
| Close an agent | OWN | 0.4 | Its page; asks once | planned |
| Fit the window to the phone | OWN | 0.4 | Terminal, a button; the old size comes back | server `Fits.test_there_and_back`, server `Fits.test_a_size_that_somebody_gave_at_the_computer_stays`, server `Fits.test_only_while_somebody_looks` |
| Split, resize and move windows | PC | | The layout belongs to a large screen | |
| Pictures drawn inside the terminal | PC | | KOVAN's view does not carry them; Talk shows files | |
| What a program puts on the clipboard | Never | | It could replace what the person copied | |

## KOVAN's commands

| Command | How | From | Where in the app, or the reason | Tests |
|---|---|---|---|---|
| `list` | OWN | 0.2 | Hive and List | server `LiveServer.test_paired_phone_reads_kovan_json_and_revocation_is_immediate`, ios `ClientTests.testSessionsDecodeAndNeverInventState`, ios `PaneLookTests.testOnlyPanesWithAnAgentAreInTheHive` |
| `home` | OWN | 0.2 | Hive: every session of the server | ios `HiveStoryTests.testTheSamePaneIdInTwoSessionsIsTwoWorkers`, ios `HiveStoryTests.testTheTallyCountsStates` |
| `desk` | OWN | 0.2 | Hive: who works, rests, waits. Typing comes with the live terminal in 0.3 | ios `PaneLookTests.testEveryStateWithAndWithoutAttention`, ios `HiveStoryTests.testEveryChangeOfPlace` |
| `inbox` | OWN | 0.2 | Inbox | server `LiveServer.test_paired_phone_reads_kovan_json_and_revocation_is_immediate`, ios `InboxNoticeTests.testIncompleteEmptyInboxCannotGiveAnAllClear` |
| `preview` | OWN | 0.2 | An agent's page. The live terminal takes its place in 0.3 | server `LiveServer.test_paired_phone_reads_kovan_json_and_revocation_is_immediate`, ios `ClientTests.testPreviewVersionMustBeOne` |
| `snapshot` | OWN | 0.3 | Hive | server `LiveTerminal.test_agents_say_who_can_be_reached`, ios `ComputerSourceTests.testTheAgentsAndHowTheyAreReached` |
| `next` | OWN | 0.3 | Hive: the queen carries the oldest question | ios `HiveCallTests.testNobodyWaitsNobodyCalls`, ios `HiveCallTests.testTheFirstOneWhoWaitsCallsWithHerOwnQuestion` |
| `launch` | OWN | 0.4 | New agent | planned |
| `start` | OWN | 0.4 | New agent | planned |
| `demo` | OWN | 0.4 | The sample hive, from the first page | ios `SampleSourceTests.testTheHiveShowsSevenAgentsThatCanBeReached`, ios `SampleSourceTests.testTheSampleKeepsItsTalksApart` |
| `wait` | OWN | 0.5 | The alert | planned |
| `timeline` | OWN | 0.5 | What happened | planned |
| `task` | OWN | 0.5 | An agent's page | planned |
| `board` | OWN | 0.5 | An agent's page | planned |
| `lane` | OWN | 0.5 | An agent's page | planned |
| `handoff` | OWN | 1.0 | Inbox | planned |
| `accept` | OWN | 1.0 | Inbox | planned |
| `cancel` | OWN | 1.0 | Inbox | planned |
| `history` | OWN | 1.0 | Inbox | planned |
| `restore` | OWN | 1.0 | Inbox | planned |
| `flow` | OWN | 1.0 | Inbox: status, show, mail, ask, answer. Agents and scripts call the rest (enroll, submit, tick, serve, result) | planned |
| `review` | OWN | 1.0 | Read the changes | planned |
| `machines` | OWN | 1.0 | Several computers | planned |
| `roster` | OWN | 1.0 | Several computers | planned |
| `doctor` | OWN | 1.0 | Connection check | planned |
| `transfer` | PC | | Moves work between two agents' files; perhaps later | |
| `save-workspace` | PC | | Saves the window layout of the computer; perhaps later | |
| `recover-workspace` | PC | | Rebuilds the window layout of the computer; perhaps later | |
| `open` | PC | | Opens the sidebar inside a terminal | |
| `classify` | PC | | A tool for scripts: reads a screen from its input | |
| `observe` | PC | | A tool for scripts: reads an agent's events from its input | |
| `report` | PC | | Agents call it to say their state | |
| `hook` | PC | | An agent's own hook calls it | |
| `sidebar` | PC | | Draws the sidebar inside a terminal | |
| `checkpoints` | PC | | Lists the saved window layouts of the computer | |
| `browse` | PC | | Opens a browser window on the computer | |
| `remote` | PC | | Starts KOVAN over SSH from a terminal | |
| `fleet` | PC | | Combines saved files on the computer | |
