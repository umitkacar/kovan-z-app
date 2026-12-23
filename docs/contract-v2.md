# KOVAN App API contract, version 2

Version 2 lets a phone open an agent's real terminal, read its talk and write to it. Version 1 (`docs/contract.md`) stays as it is. The files in `tests/contract/v2/` are the contract; where this page and a file differ, the file wins, and a change of the wire edits the file first. The transport is that of version 1: HTTPS on a private address, one port, the certificate pinned by the phone.

## Every call is signed

There is no token. The phone makes a P-256 key that never leaves it and gives the public half at pairing. It signs this text, UTF-8, eight lines with one `\n` between two and none at the end (`signature.json`):

```
kovan-app-v2
<fingerprint of the computer's certificate, 64 lowercase hex>
<method>
<path as sent>
<query as sent, percent-encoded, without "?"; an empty line when there is none>
<time in milliseconds since 1970>
<random word: 16 bytes, base64url, 22 characters>
<SHA-256 of the body, lowercase hex; of nothing when there is no body>
```

ECDSA with SHA-256, the signature in DER, base64url without `=`. Headers: `Kovan-Device`, `Kovan-Time`, `Kovan-Nonce`, `Kovan-Signature`. The computer builds the text from the request line as it came.

| Refusal | When |
| --- | --- |
| `401 unauthorized` | no signature, a wrong one, or a phone that is not on the list |
| `401 clock` with `now_ms` | the time is more than 30 seconds away from the computer's, to either side |
| `401 repeated` | the same random word again, or a time before the start of the host |

The computer checks the phone, then the signature, then the time, then the random word. Only a good signature is told `clock` or `repeated`, and only then the word is kept.

## Pairing

`POST /v2/pair` as in version 1, with `key` beside `device_name`: the public key, uncompressed (65 bytes), base64url. The claim is signed with that key, without `Kovan-Device` (`pair-claim.json`); a key that is no point of P-256 is refused. The last reply has no token. The person at the computer is asked: `Allow "N" to read and type? [y/N]`.

- `202` with `waiting`: nobody has answered yet, ask again every second.
- `200` with `device_id`: the phone is on the list (`pair-paired.json`). This is said once.
- `403 pairing_refused`: this pairing is over (`pair-refused.json`). The person said no, or the code is wrong, too old, used or taken by another phone; the computer does not say which. The phone forgets the key that it made for it and goes back to the code. When only the `200` was lost on its way, the same question gets this `403` too: the computer then has a phone on its list that nobody uses, and `kovan-app revoke` takes it off.

## Who is meant

`pin` names the pane and `process` the program in it, both texts of the computer that the phone sends back unread. A pane outlives its agents, so every call that types carries both. If they do not hold any more, nothing is typed: `409 agent_ended` or `409 changed`.

## Calls

| Call | Answer |
| --- | --- |
| `GET /v2/agents` | the sessions of version 1, each pane with `reach`, and the inbox (`agents.json`) |
| `GET /v2/terminal?pin&process` | a WebSocket, see below |
| `GET /v2/lines?pin&process` | what stood in her terminal, oldest line first (`lines.json`); `409` as for `refused.json`; `503 busy` while the same phone still reads. An older host says `404` |
| `GET /v2/talk?pin&process`, with `after` a cursor or `before` an item | a page of the talk, oldest first (`talk.json`); `409 changed` when it is another talk now, `409 no_talk` when none is hers for certain |
| `POST /v2/say` | `sent`, or `unknown` when the computer stopped between the id and the key (`say.json`). `409 not_ready` with `why`; `400 bad_text`. The same id never types twice |
| `POST /v2/stop` | `stopped`, or `unknown` (`stop.json`). `409 not_ready` with `why`; `400 bad_request`; `503 busy` |
| `POST /v2/answer` | `sent`, or `unknown` (`answer.json`). `409 question_changed` with `by`; `400 bad_request`; `503 busy` |

`reach.refusal` says why nobody can type: `split`, `managed`, `no_process`, `old_core`. `columns` and `rows` are the size of the pane. A pane without `reach` has just come or gone. A server whose owner allows nobody to type says `managed` only when a terminal is opened. `screen` has the last lines of an agent that waits for an answer, until the question itself comes as `question`. `talk` says whether the host can give one.

`502 kovan_failed` means that KOVAN does not answer on the computer, `404 not_found` a call that this host does not know.

## The talk

It comes from the record that Claude Code writes itself, and only when that record names the very process in the pane. Other agents have no talk yet.

- **Items never change.** An item keeps its `id`, and what was once given stays as it is. So work comes as an item when something else follows it. What still goes on is `doing`: the same counts and steps, without an id, or null. It is new at every reading.
- **Me** is only what a person typed there, at the computer or from a phone. What programs report to the agent is left out, and so are the thoughts of the agent and the work of its helpers.
- **Size.** A page has 30 items, an answer to `after` at most 200: then ask again with the new cursor. A text has at most 16,384 letters (`cut`), a piece of work the last 40 steps; the counts are those of all.
- `read` and `edited` count files, `ran` commands. After `409 changed` begin again without `after`.

## A message

`POST /v2/say` types one message and Enter, as a person at the computer would, or it types nothing.

- **When.** Only while the agent waits for a word, no question stands there, nobody scrolls in her pane, and the field in which a person writes is empty. Else `409 not_ready`. A message never answers a question.
- **How.** The text is pasted, the computer reads the screen, and only when exactly this text stands in the field comes Enter. If somebody at the computer typed in between, or the field did not become empty, the answer is `unknown`: the person looks at the terminal.
- **Once.** The id is on the disk before the first key. The same id again gives the stored answer; the same id with another text is `400 bad_request`. `503 busy` means that this very message is still being typed: ask again with the same id. The computer keeps the last 500 ids of each phone, with a fingerprint of the text and not the text.
- **Text.** At most 16,384 bytes, line ends and tabs, no other control signs. A `!` at the beginning gets a blank before it, because it would make a command for the shell of the text. A `/` stays what it is for the agent.
- In the talk the message comes back with its id as `said`.

## Stop

`POST /v2/stop` presses Esc once for an agent that works, as a person at the computer would.

- **`turn`** in `reach` names the turn in which she works now, and is null while she does not. `stop` sends it back: a turn that is over meanwhile is `409 not_ready`, `over`, and the next one goes on. So is a tap that is older than 2 seconds.
- While a question stands there, Esc would say No to it: `409 not_ready`, `question`. The person answers the question instead.
- `stopped` means that this turn is over. `unknown` means that the key went out and nobody saw the end within 4 seconds. The same id presses nothing a second time.
- When she had not begun to answer yet, Claude Code puts the message back into the field at the computer. The next `say` is then `draft` until somebody empties it.

## Files

A photo or a file from the phone, for the agent who hears the next words.

| Call | Answer |
| --- | --- |
| `GET /v2/file` | what this computer takes (`file-limits.json`); an older one says `404` |
| `POST /v2/file?id&name`, the body is the file itself | the file (`file.json`); `400 bad_file` with `why`, `400 bad_request`, `413 too_long`, `507 no_room`, `503 busy` |
| `POST /v2/file/forget` with `id` | `{"result": "forgotten"}`, also when it is gone already; `503 busy` while a message names it and ten seconds longer |
| `POST /v2/say` with `files`, one to four ids (`say-files.json`) | as before; `409 no_file` when one of them is not there (any more). Nothing is typed |

- **The signature comes first.** The header `Kovan-Body` holds the SHA-256 of the file in 64 small hexadecimal signs, and the same stands in the last line of the signed text. The computer checks it before it reads the body: whoever is not on the list makes it read nothing. With `Expect: 100-continue` a phone hears a refusal before it sends; without it the line may simply break. Other bytes than were signed are `bad_file`, `broken`, and so is a photo whose parts do not follow each other.
- **Once.** The phone makes the `id`, a UUID. The same id with the same bytes gives the same answer, with other bytes it is `400 bad_request`. One file at a time for each phone, two in all, a minute for each.
- **What is taken.** JPEG, PNG and PDF up to 10,000,000 bytes, and text in UTF-8 up to 250,000: of a longer one Claude Code would show the agent nothing and not say so. More is `too_long`. The computer looks at the bytes and not at the name; anything else is `bad_file`, `kind`.
- **Photos.** The phone writes a photo anew as JPEG, at most 2,000 points on the long side, without place, time and camera. A photo that still says where it was taken is `bad_file`, `place`. A PDF goes as it is, with everything that its maker has left inside.
- **Where it stands.** In a folder of KOVAN App for the owner only (0700, files 0600), never in a project, so that nobody commits it by mistake. The name on the disk is made by the computer. The name of the phone is only shown.
- **How she gets it.** One line before the words names the files as Claude Code wants it. She has photos and text at once, of a text the first 1,000 lines. A PDF she has to open, and unless her owner allows everything she asks for that first: such a question names the way on the disk, because a question shows all of what it is about.
- **In the talk** the words stand without that line, and `files` has a `name` and a `kind` for each, `gone` when it is not there any more (`talk-files.json`). What a person wrote at the computer stays as it is.
- **Words are needed.** A file alone is `400 bad_text`.
- **How long.** Seven days after the last use. All together have 200 MB, then the oldest go, and what is just being typed stays. When a phone is taken off the list, its files go too.

## Projects and tasks

A project is a folder on the computer, a task is one text for an agent, and nobody keeps a board by hand: each state is read from what the agent really does. Only Claude Code has tasks yet.

| Call | Answer |
| --- | --- |
| `GET /v2/projects` | the folders in which Claude Code works or has worked (`projects.json`) |
| `GET /v2/tasks`, with `project` | the tasks, newest first (`tasks.json`) |
| `POST /v2/tasks` | the new task (`task-new.json`); `409 no_project`, `409 agent_ended`, `409 too_many` (50 are open); `400 bad_text` |
| `POST /v2/tasks/drop` | `dropped`, while nobody has begun it, else `409 begun` (`task-drop.json`) |
| `POST /v2/tasks/forget` | `forgotten`: a finished task goes, with its text and its result; `409 open` while it is not finished |

- **Projects come from the computer.** The phone sends an `id` from the list and never a path. A folder that is gone, a link in its place, one of another user and one among temporary files are not on it. `asks` is about a new agent there: true only when nothing in the owner's settings speaks against it, false when a mode, a rule for a whole tool or the sandbox takes the question away, null when nobody can tell. The phone says so before the task is given.
- **Who gets a task.** `agent` names one, and then only this very process: when she has ended, nobody else gets it. With null the computer takes only an agent that tasks have started in this project, who rests and in whose talk nobody else has said anything, else it starts a new Claude Code in the folder, in a session `kovan-` and the name of the folder, where a person finds her at the computer. She has her owner's settings; no call sets or loosens a permission. It never goes into a talk of the person: an agent who rests may have asked something in plain words, and the text would be her answer. At most three of these agents have work at the same time, and at most eight run.
- **`waiting`** means that the text is still at the computer. It is typed as `/v2/say` types, so never into a question or a draft, as soon as she is free; the phone may sleep meanwhile. `why` is `busy`, `draft`, `starting`, `trust` (Claude Code asks something at her start, most often whether the folder can be trusted: a person answers that in her terminal, and `agent` names her already) or `full` (three have work, or eight run).
- **`working`** is the turn that began with this text, **`needs_you`** a question in it, **`done`** its end. `result` is the last thing that she said in it, at most 2,000 letters (`result_cut`).
- **`unknown`**: a person looks, and nothing is typed a second time. `ended`: she was gone before anybody saw the end. `late`: it waited for 24 hours. `uncertain`: nobody knows whether the text was typed. `refused`: nobody can type there.
- **A phone that is taken off the list** gives no orders any more: what it has given and nobody has begun is dropped, right before the typing at the latest. What is finished stays, it belongs to the computer.
- **What is kept:** the texts and results of the last 200 tasks, on the computer alone, for its owner only (0600), in the state folder of `kovan-app`. So they are in the backups of the computer as well.

## A question

Claude Code asks before she does something that needs a permission. She tells it to a hook at the same moment as she shows it at the computer (`kovan-app hook`, which the owner of the computer adds to her settings; without it there is no `question`, and `screen` has the last lines). Whoever answers first counts. The answer goes to her as her hook's word, never as a key.

- **Only the hook makes a question.** Nothing on the screen can look like one. The hook belongs to the very process in the pane, else there is no question.
- **`hash` names this one question**, not its words: the same command asked again has another hash.
- **`command` is all of it:** what would run, or the file with the change. It is text for a person: line ends stay, a control sign or a mark that turns the direction of writing is written out as `\u202e`, and then `command_altered` is true. Longer than 8,192 letters it is cut, and `command_cut` is true. In both cases no choice allows, so the computer refuses it as well.
- **`choices`** are for this one time. An answer for ever, which the computer may offer, is never among them. `answerable: false` means that only the terminal can answer.
- **What a phone does with the `role`** of a choice, whichever host asks. `allow` and `deny` answer at once, `always` (an answer for ever) is asked once more wherever it stands, and a role that the phone does not know is `other`. The two words "Allow" and "Deny" alone may stand only for one yes and one no, with at most one `always` and nothing else beside them. Else every choice has its own words. `questions` in `agents.json` has an example of each, with `plain` and with the `n` in `asks_once_more`; this host itself asks only the first one.
- `source` is `hook`. A question that was only read from a screen would say `screen`, and `answerable` false: its hash would name words.
- `tool` is her name for what she wants to use, `title` is a text of the computer, `since_ms` is when she asked. **`detail` is what she says herself** about her command. She can say "Run the tests" over any command, so it is never the head of a card.
- **An answer** older than 2 seconds when it arrives is not given: `409 question_changed`. So is one for a question that somebody answered, that she took back, or that ran out of time. `by` says `desk` or `phone` when that is known.
- **Once.** The id is on the disk before she hears anything. The same id again gives the stored result, with another `n` or `hash` it is `400`, and `503 busy` while it is on its way. When the host stopped in between it is `unknown`, and it is never given again.

## The terminal

An upgrade to WebSocket, signed like any call with an empty body (`terminal.json`). Only `400` and `401` come before the upgrade, because iOS does not show an app the body of a refused one. Every other refusal is an `end` right after it.

- **Size.** Without `columns` and `rows` the terminal has the size of the pane and follows it. With them: 20 to 500 columns, 5 to 300 rows. Looking never changes the pane.
- **Binary messages** are terminal bytes, both ways, cut anywhere. One from the phone begins with its time, 8 bytes, milliseconds since 1970, big endian, and has at most 65,536 bytes with them. The byte `0x1d` would end KOVAN's view, so the computer drops it.
- **Late keys.** A message that is older than 2 seconds when it arrives is not typed: it could answer something that the person did not see. The terminal ends with `late`. The computer takes the difference of the clocks from the signed opening. The two seconds end when KOVAN takes the key: what it has taken it types to the end, as a terminal does with what was typed ahead. That is some milliseconds for a key or a word, and can be seconds for hundreds of keys at once on a busy computer.
- **A shell stays.** When the program in front is a shell and the first program of the pane, `open` says `shell: true`: programs come and go in it, and the terminal ends with the shell, or when it becomes another program (`exec`). The list names the other program with the same `pin` meanwhile: a phone does not close such a terminal for that, only the computer ends it. This is for the terminal alone: messages, answers, stops and the talk belong to a program, also in the pane of a shell. The terminal of anything else ends with it, as that of an agent does, because a key for her would else reach what stands behind her. An older KOVAN ends the one of a shell with the first command: without `shell` a phone should not say that an agent has ended when the pane has none.
- **A shell again.** With `shell=1` in the query a phone names a shell whose terminal it had, by the same `pin` and `process`: after a broken line another program may stand in front, an editor or an agent. The computer opens it only when this very process, by its number and its start, is still the first program of that pane and still a shell. Else it says `agent_ended` or `changed`, as without the word.
- **The last picture.** When a terminal ends, its last picture stays: the computer leaves out the bytes with which KOVAN's view would wipe it.
- **Looking again.** Behind `seen: true` the phone still shows an old picture. It types nothing until `present` has come and that many bytes are drawn. The computer does not type a key from before the present picture either: the terminal ends with `late`.
- **Text messages** are JSON with `t`. From the phone: `size`, `seen` (whether somebody looks), `drawn` (all bytes drawn since the start). From the computer: `open` once, before the first byte, with the size of the pane; `present` once for each `seen: true`, when the picture of now is complete: `bytes` is where it ends, counted from the start; `pane` when that size changes; `end` with `why`, then it closes. An unknown `t` is ignored.
- **Fit to the phone.** The one thing that changes something on the computer without a key, and only on demand. `open` says `fits: true` when the host can do it here. `fit` with `columns` and `rows` (40 to 300, 10 to 200) gives her window this size, `fit` alone gives the old one back. The answer is `fitted` with `on`; `pane` with the true size comes before it: a terminal program on the computer that holds the window allows no more rows than its own. `on: false` with `why` means that the phone did not ask for it or cannot have it: `changed` (somebody at the computer gave another size, and that one counts), `split` (more panes in the window), `unseen`, `refused` (another phone has it; the same phone ends its own older terminal with it, another window would change, or the limits).
- **The old size comes back** at the end of the terminal, 20 seconds after `seen: false`, and also when the host is killed. The window's own option for its size is then as it was. A program that draws on the ordinary screen writes its last lines again at each change of the width, so some lines stand twice in her history on the computer.
- **Flow.** The computer stops reading at 262,144 bytes that the phone has not drawn.
- **Life.** The phone sends a ping every 5 seconds. After 15 seconds without a sign the computer ends the terminal. A phone taken off the list loses it within 2 seconds. A close without `end` means that the line broke: a new terminal begins with the present picture.
- A phone has at most four terminals: then `refused`, `too_many`.

### What the bytes are

They are not what the program prints. KOVAN's own view paints its picture for the phone, and it uses these signs alone. `CSI` is `ESC [`.

| Signs | What a phone does |
| --- | --- |
| `CSI row;column H` | the cursor goes there, counted from 1 |
| `CSI 2 K`, then text | wipes the row in which the cursor stands and writes it anew from its first cell. No text comes elsewhere, and never more than the width |
| `CSI 2 J` | wipes everything |
| `CSI ... m` | 0, 1, 2, 3, 4 (`4:0` to `4:5`), 5, 7, 8, 9, 21, 53 (the terminal core writes it `5:3`), 30 to 37, 39, 90 to 97, 40 to 47, 49, 100 to 107, and 38, 48, 58 with `5;n` or `2;r;g;b`, also with colons |
| `CSI ?25 h`, `l` | the cursor is shown, or hidden |
| `CSI n SP q` | the form of the cursor |
| `CSI ?1`, `?2004`, `?1000`, `?1002`, `?1003` with `h`, `l` | what the program asked of its terminal: the other arrow keys, marks around a paste, the mouse |
| `CSI ?7`, `?1005`, `?1006`, `?1049` with `h`, `l`; `?1007` with `h`, `l`, `s`, `r` | nothing |
| `CSI 5 n` | answers `CSI 0 n` |
| `CSI ?2004 $ p` | answers `CSI ?2004;1 $ y`, or `;2` while there are no marks |
| `CSI ?1007 $ p` | answers `CSI ?1007;2 $ y`, always |

- **Nothing else comes:** no line end, tab or bell, no scrolling, inserting or deleting, no title, link, picture or clipboard, whatever a program prints. A phone that meets another sign says that its picture is not certain, sends no key and opens the terminal anew.
- **Nothing else goes out by itself:** the three answers are all that a phone may say without its person, in their order and before any later key.
- **A sign takes the cells that it has on the computer.** `tests/contract/terminal/widths.json` has the ones that are easily wrong. A joined sign belongs to the cell before it.
- `tests/contract/terminal` has seven recorded streams: `b` are bytes, `w` is a word of the computer, and `p` is the true picture at that moment.

### Reading back

`GET /v2/lines` gives the lines of her terminal as plain text, to search in them or to read a long output without the wheel.

- **It only reads.** No key, no scrolling, nothing changes in her window. Whoever may open the terminal could turn the wheel through the same lines.
- **What comes.** The last 5,000 rows above the screen and the screen itself, 1,000,000 bytes at most; `more` says that older ones exist: a search has then not seen all. What the width of the window has broken into rows is one line again, blanks at the end of a line are left out, and so are the empty lines at the end.
- **`alternate: true`** means that her program draws on the alternate screen, where nothing is kept that scrolls away: only the present screen comes, and older lines are not to be had here. Claude Code does so unless her owner has set `"tui": "default"` or `CLAUDE_CODE_DISABLE_ALTERNATE_SCREEN=1` (measured with 2.1.356). Her words are in the talk in any case.
- **It is one moment.** The lines have no names and do not go on; ask again for the new ones. Some may stand twice, see "The old size comes back".
- **The search is the phone's.** What a person looks for does not go to the computer, and the phone keeps the lines only while the page is open.
