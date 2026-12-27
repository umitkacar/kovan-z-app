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
| Answer from the lock screen | OWN | 0.5 | The alert, with Face ID: Deny, and Allow only when the whole command can be seen | server `Told.test_a_question_that_nobody_answers`, ios `LockScreenAnswerTests.testEachButtonGivesItsOwnChoiceToThisQuestion`, ios `HiveAlertTests.testAllowNeedsTheWholeCommandOnTheGlass`, ios `LockScreenAnswerTests.testItSaysThatNothingWasSentOnlyWhenThatIsCertain` |
| Stop: Esc | LIVE | 0.3 | Terminal keys | ios `LiveTests.testEscapeAndShiftTabArriveAsOneKeyEach` |
| Stop: Ctrl-C | LIVE | 0.3 | Terminal: ctrl, then the letter on the keyboard | ios `CanvasTests.testControlAndCStopsAndLetsGo` (needs UIKit: runs as a Mac Catalyst test) |
| Stop with a button | OWN | 0.4 | Talk, beside what she does now | server `ClaudeCode.test_she_stops_and_goes_on_with_the_next_message`, ios `StoppingTests.testOneTapStopsTheTurnThatStandsThere` |
| Look back | LIVE | 0.3 | Terminal, scroll | ios `CanvasTests.testOlderLinesCanBeSeenAndTheEndComesBack` |
| Search in the terminal | OWN | 0.4 | The magnifier on an agent's page: the talk and the older lines of the terminal, searched on the phone | server `Back.test_all_that_she_has_written`, ios `OldLinesTests.testAsATurkishReaderTypes`, ios `OldLinesTests.testATalkIsReadWithWhoAndWhen` |
| Paste | LIVE | 0.3 | Terminal | server `LiveTerminal.test_a_large_paste_arrives_whole_as_one` |
| Select and copy | LIVE | 0.4 | Terminal, on the spot | ios `CanvasTests.testAWordIsMarkedByALongPressAndCopied` (needs UIKit: runs as a Mac Catalyst test) |
| Change the mode: Shift-Tab | LIVE | 0.3 | Terminal keys | ios `LiveTests.testEscapeAndShiftTabArriveAsOneKeyEach` |
| Slash commands | LIVE | 0.3 | Typed in the terminal | server `LiveTerminal.test_colours_come_and_turkish_letters_go_byte_for_byte`, ios `SessionTests.testKeysArriveInTheOrderInWhichTheyWereMade` |
| Slash commands from a list | OWN | 0.5 | Talk: `/` beside the field shows the commands of this agent; a tap writes one into the field and sends nothing. Claude Code only | server `Asked.test_hers_the_owners_and_those_of_the_project`, server `WithClaudeCode.test_what_stands_in_the_list_can_be_written`, ios `HerCommandsTests.testTheExampleOfTheContract`, ios `ComputerSourceTests.testHerCommandsAreReadAndAnOlderComputerHasNone` |
| Give a photo or a file | OWN | 0.4 | Talk, the paper clip beside the field: photos, PDF and text, always with a sentence | server `Sent.test_a_file_and_the_words_that_go_with_it`, ios `TalkRoomTests.testAFileGoesWithTheWordsAndNeverAlone`, ios `ContractTwoVectorTests.testAPhotoLeavesItsPlaceOnThePhone` |
| Take a file from the agent | OWN | 0.4 | Talk: what she gives with `kovan-app give` is a card in it; a tap loads and shows it: PDF, pictures and text | server `FromAnAgent.test_from_her_hand_to_the_phone`, ios `GivenFileTests.testATapLoadsItAndLeavingItsPageTakesItAway`, ios `ComputerSourceTests.testAFileOfHersIsLoadedWholeOrNotAtAll` |
| Give a task | OWN | 0.4 | Tasks: a sentence for a project, with photos and files; an agent of its own begins, and the page says when it is done | server `Given.test_nobody_is_there_so_one_is_started`, ios `TaskRoomTests.testFilesGoWithTheTaskAndOnlyWithThisOne`, ios `TaskRoomTests.testTheTaskWaitsForItsFiles`, ios `ComputerSourceTests.testTasksAreGivenTakenBackAndRead` |
| Speak | OWN | 0.4 | Talk, the microphone in the field: Turkish and English, understood on the phone, never sent by itself | ios `SpokenWordsTests.testWhatStoodThereStays`, ios `SpokenWordsTests.testAfterAPauseItMayBeginAnew`, ios `SpokenWordsTests.testNothingHeardChangesNothing` |
| Use a plain shell | LIVE | 0.4 | Terminal. It stays while programs come and go in it | server `Shell.test_programs_come_and_go`, server `Shell.test_it_ends_with_the_shell`, ios `OpenedPaneTests.testAShellStaysWhileAnotherProgramIsInFront` |
| Links | OWN | 0.4 | Talk and terminal: a tap shows the whole address first, a second one opens it; http and https alone. The finger scrolls as the wheel does | ios `WebAddressTests.testThePersonReadsWhatWouldBeOpened`, ios `AddressAtTests.testALongOneGoesOnInTheNextLine`, ios `CanvasTests.testATapOnAnAddressAsksForThePage` (needs UIKit: runs as a Mac Catalyst test) |
| Close an agent | OWN | 0.4 | Her page; asks once and says what ends with her. Claude Code | server `Closed.test_that_very_process_ends_and_no_key_is_typed`, server `Closed.test_only_what_the_person_saw`, ios `BeginningAndEndTests.testSheIsClosedAsThePersonSawHer`, ios `BeginningAndEndTests.testWhenSomethingHappensTheButtonGoes` |
| Fit the window to the phone | OWN | 0.4 | Terminal, a button; the old size comes back | server `Fits.test_there_and_back`, server `Fits.test_a_size_that_somebody_gave_at_the_computer_stays`, server `Fits.test_only_while_somebody_looks` |
| Several computers | OWN | 0.5 | The name above the hive: one is open at a time, each with a pairing, a key and drafts of its own | ios `ComputersTests.testASecondComputerNoLongerTakesThePlaceOfTheFirst`, ios `ComputersTests.testATapGoesToTheComputerOnWhoseCardItWas` |
| The same project on two computers | OWN | 0.5 | On the page of an agent and of a new task: where else it is open, on which branch, and whether both have something uncommitted. It holds nobody back | ios `OtherComputersTests.testTheSameProjectOnAnotherComputer` |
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
| `launch` | OWN | 0.4 | New agent: Claude Code in a folder that the computer names | server `New.test_she_runs_in_the_folder_and_is_named`, server `New.test_a_host_that_fell_in_between_starts_no_second_one`, ios `BeginningAndEndTests.testOneTapStartsHerWhereSheAsks` |
| `start` | OWN | 0.4 | New agent: Claude Code in a folder that the computer names | server `New.test_she_runs_in_the_folder_and_is_named`, server `New.test_a_host_that_fell_in_between_starts_no_second_one`, ios `BeginningAndEndTests.testOneTapStartsHerWhereSheAsks` |
| `demo` | OWN | 0.4 | The sample hive, from the first page | ios `SampleSourceTests.testTheHiveShowsSevenAgentsThatCanBeReached`, ios `SampleSourceTests.testTheSampleKeepsItsTalksApart` |
| `wait` | OWN | 0.5 | The alert, when the app is closed. Where the computer, or another one of the same person, has the key of the app's publisher | server `Told.test_a_question_that_nobody_answers`, server `Told.test_the_number_is_nought_when_nobody_waits`, ios `AlertSwitchTests.testNothingIsAskedBeforeThePersonWantsIt`, server `ByWay.test_a_question_comes_by_way_of_the_other_computer`, ios `AlertWayTests.testTheOneWithTheKeyHearsOfItFirst` |
| `timeline` | OWN | 0.5 | What happened, in the Inbox: who finished, asked, began or ended since I looked last. Claude Code only | server `Happening.test_turns_questions_and_an_end`, server `Happening.test_only_a_place_in_this_book`, ios `HappenedRoomTests.testTheFirstLookIsTheLastDayAndTheNextOneBeginsBehindIt`, ios `HappenedRoomTests.testEachComputerHasItsOwnMark` |
| `review` | OWN | 0.5 | Changes in this folder, in the menu of an agent's page: what differs from the last commit, new files too, and the lines of one file. Reading only; Claude Code only | server `Read.test_everything_since_the_last_commit`, server `Read.test_no_program_of_the_project_runs`, server `Read.test_a_kind_that_often_holds_a_secret`, ios `ChangesTests.testTheListThenOneFile`, ios `ChangesTests.testWhateverIsNoPlainNoIsASecret` |
| `machines` | PC | | A list of computers for the desk. The phone has pairings of its own and does not read it: see "Several computers" | |
| `roster` | PC | | As `machines` | |
| `doctor` | OWN | 0.5 | Connection check, in the connection details: each way as the phone sees it, and what the computer says about itself | server `Questions.test_what_the_hook_command_prints_is_ok`, ios `ConnectionCheckTests.testTailscaleThatIsOffInThePhone`, ios `ConnectionCheckTests.testAWordThatNobodyKnowsIsNeverGood`, ios `ComputerSourceTests.testTheConnectionIsLookedAtFromBothEnds` |
| `task` | PC | | Notes, lanes and a board for each terminal: the page Tasks takes their place on the phone | |
| `board` | PC | | As `task` | |
| `lane` | PC | | As `task` | |
| `handoff` | PC | | Work handed from one agent to another is led at the computer; on the phone a person gives a task | |
| `accept` | PC | | As `handoff` | |
| `cancel` | PC | | As `handoff` | |
| `history` | PC | | As `handoff` | |
| `restore` | PC | | As `handoff` | |
| `flow` | PC | | Rules by which agents pass work on among themselves: led at the computer; on the phone a person gives a task | |
| `question` | PC | | Reads a question off the screen and cannot answer it. The phone has it from Claude Code itself, with its buttons, and the live terminal for every other agent | |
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

## Not in the app for Android, on purpose

A computer of contract version 1 cannot be used from Android. The app asks for [version 2](contract-v2.md) when it pairs, says that the kovan-app on the computer is too old, and what the owner does about it: update it, then run the pair command again. The iPhone app still lets such a computer be watched.
