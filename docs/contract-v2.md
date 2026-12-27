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
| `503 busy` | the computer could not check the signature now, since too much runs on it or its openssl is broken. **That is no word about the phone:** it keeps its key and asks again |

The computer checks the phone, then the signature, then the time, then the random word. Only a good signature is told `clock` or `repeated`, and only then the word is kept.

## Pairing

`POST /v2/pair` as in version 1, with `key` beside `device_name`: the public key, uncompressed (65 bytes), base64url. The claim is signed with that key, without `Kovan-Device` (`pair-claim.json`); a key that is no point of P-256 is refused. The last reply has no token. The person at the computer is asked: `Allow "N" to read and type? [y/N]`.

- `202` with `waiting`: nobody has answered yet, ask again every second.
- `200` with `device_id`: the phone is on the list (`pair-paired.json`). This is said once.
- `403 pairing_refused`: this pairing is over (`pair-refused.json`). The person said no, or the code is wrong, too old, used or taken by another phone; the computer does not say which. The phone forgets the key that it made for it and goes back to the code. When only the `200` was lost on its way, the same question gets this `403` too: the computer then has a phone on its list that nobody uses, and `kovan-app revoke` takes it off.

## A second computer, introduced by the first

A computer that a phone is paired with can enter another one by SSH. Then it can bring the phone what the QR code of that one would have shown, and nothing else. The pairing itself is done between the phone and the second computer, as always.

| Call | Answer |
| --- | --- |
| `GET /v2/machines` | the names of the computers that this one can introduce (`machines.json`), an empty list without any |
| `POST /v2/machines/introduce` with `id`, `name` | `introduced` with `host`, `port`, `fingerprint`, `code` and `name` (`introduce.json`); `409 not_introduced` with `why` (`not-introduced.json`); `400 bad_request`; `503 busy` while another one is under way |

- **Named by the owner.** `kovan-app serve --machines FILE`: the file of `kovan machines`, the owner's alone. Without it nobody is introduced. A phone that comes in can type there and sees every session, so only a computer with `input = true` and without `operator = true` is offered; every other row is there to be watched. Only names go to the phone, no address and no user, and only a name from the file can come back.
- **One fixed command.** The first computer runs `ssh` as its owner would, with the owner's own keys, but without a question or a new host key, and without lending its agent, a port or a screen; there the one program that the running `kovan-app` of the second has put into its own folder. Nothing of the phone stands in the command. A random word goes along. The answer is the one line that begins with the SHA-256 of `kovan-app-introduce-1`, a line end and that word; whatever else a shell prints is passed over, and its fields are read as strictly as a phone reads a QR code. So a computer that allows only another command introduces nobody, also when that command gives back what it hears. The answer has 12 seconds and 16 KB. What ssh itself says goes to no phone and into no log.
- **The code** is confirmed from the start, so it counts once, for 90 seconds, and only for a phone that brings a key; a QR code that stands open there at the same time is another one. It stands in no file of the first computer and in no list of processes. The same `id` of the same phone gives the same answer for a minute, and never a second code; with another name it is `400`. A phone that is taken off the list meanwhile gets no answer.
- **On the phone**, before the call: both names, "You trust B because A says that it is B", Face ID, one computer at a time. Then a new key, the certificate pinned, `POST /v2/pair`. The phone shows the first 16 signs of the fingerprint in groups of four; `kovan-app devices` on the second computer shows the same. That is a help and no proof.
- **Nobody presses "y" at the second computer.** What takes its place is that the first one can run any command there already. `kovan-app devices` says who has introduced a phone; the name is the first computer's own word. `kovan-app revoke --introduced-by NAME` takes those off together, `--introduced` all that no person has confirmed there, whoever brought them, and `kovan-app introductions off` ends it there. That switch is no wall against the first computer, which could turn it on again.
- **Taking back.** `kovan-app revoke` on the first computer names the computers to which it has introduced that phone, with the line for each: the phone may stand there until it is taken off there as well. The first computer never learns whether it has used the code.
- **What nothing stops:** a first computer in wrong hands can name a computer of its own as the second. Whoever cannot be sure of the first uses the QR code.
- `why`: `no_name` it is not in the file (any more); `no_way` SSH did not come through without a question, or not in time; `no_host` no `kovan-app` runs there, or one that cannot do this; `off` introductions are switched off there; `itself` it is the same computer.

## Who is meant

`pin` names the pane and `process` the program in it, both texts of the computer that the phone sends back unread. A pane outlives its agents, so every call that types carries both. If they do not hold any more, nothing is typed: `409 agent_ended` or `409 changed`.

## Calls

| Call | Answer |
| --- | --- |
| `GET /v2/agents`, with `state` the word of the last answer | the sessions of version 1, each pane with `reach`, and the inbox (`agents.json`), with `state`, a word for all of it but the time. When it is still the one that the phone has sent: `same` is true, and neither `data` nor `addresses`. The computer has looked anew, so the phone takes `captured_ms` from this answer too, and what has an `age_ms` is older by the difference. The word is of this phone and of this run of the host, and is compared and nothing else. An older host sends no `state`, and then a phone sends none. `400 bad_request` for a word that is none |
| `GET /v2/terminal?pin&process` | a WebSocket, see below |
| `GET /v2/lines?pin&process` | what stood in her terminal, oldest line first (`lines.json`); `409` as for `refused.json`; `503 busy` while the same phone still reads. An older host says `404` |
| `GET /v2/talk?pin&process`, with `after` a cursor or `before` an item | a page of the talk, oldest first (`talk.json`); `409 changed` when it is another talk now, `409 no_talk` when none is hers for certain |
| `GET /v2/happened`, with `after` a cursor | what the agents did since then, one row for each (`happened.json`); `400 bad_request` for a cursor that is none. An older host says `404` |
| `GET /v2/board` | the tasks of a list that the owner names, the newest first (`board.json`); `409 no_board`, `503 busy`. An older host says `404`, and so does this one without such a list or for a phone that is not named |
| `GET /v2/feed`, with `after` a cursor or `before` a message | the messages of a list that the owner names, the oldest first (`feed.json`); as `board`, and `400 bad_request` for a place that is none |
| `POST /v2/say` | `sent`, or `unknown` when the computer stopped between the id and the key (`say.json`). `409 not_ready` with `why`; `400 bad_text`. The same id never types twice, see Once |
| `POST /v2/say` with `keep` | `sent` or `unknown` as before, or `waits`, or `back` with `why` (`kept.json`) |
| `GET /v2/kept` | what this phone has given, for all agents: what waits, what came back, and for 24 hours what was typed (`kept.json`). `name` is the agent's, also when she has ended. An older host says `404` |
| `POST /v2/say/drop` with `id` | `dropped`, or `unknown`: it is off the list, and nobody knows whether she has read it, or `409 begun`: she has it, or may have it this moment (`kept.json`) |
| `POST /v2/stop` | `stopped`, or `unknown` (`stop.json`). `409 not_ready` with `why`; `400 bad_request`; `503 busy` |
| `POST /v2/answer` | `sent`, or `unknown` (`answer.json`). `409 question_changed` with `by`; `409 not_ready`, `late`; `400 bad_request`; `503 busy` |
| `GET /v2/check` | what this computer can say about itself (`check.json`), also when KOVAN does not answer. An older host says `404` |

`reach.refusal` says why nobody can type: `split`, `managed`, `no_process`, `old_core`. `managed`: KOVAN on this computer lets one look and not type, by its owner's own rule; every pane says so, and a question can still be answered. `columns` and `rows` are the size of the pane. A pane without `reach` has just come or gone. A server whose owner allows nobody to type says `managed` only when a terminal is opened. `screen` has the last lines of an agent that waits for an answer, until the question itself comes as `question`. `talk` says whether the host can give one.

**An agent that rests while a program of hers runs on.** KOVAN's `state` is `working` then, with `work_mode` `background`: her turn has ended, and a server, a watch or a long command that she started is still open. She takes a text, so `POST /v2/say` types it, and a phone shows her at rest with the word "background". `working` without a `work_mode`, or with `waiting` (helpers of her own work for her), is her work.

`done_ms` in `reach` says when an agent whose `state` is `done` had her last word, by the computer's clock. It is null for every other state, and when the computer cannot know it: only Claude Code and Codex keep a record of their own, and only its time is read. A phone that has shown this end keeps the number. The same number is the same end; another one is a new end, also when the phone was away in between. Without a number nobody takes an end for one that was seen. An older host does not send it.

**A KOVAN without any session is no failure.** After each start of the computer it is so: `sessions` is empty then, and `502 kovan_failed` is not said. A person can start the first agent from the phone.

**Too late** is a stop, a closing, a new agent, a task that names nobody (it can begin a new agent) or an answer that was more than 2 seconds on its way: `409 not_ready`, `late`. A task for somebody is never too late. The seconds count from the signature of each try and not from the tap. A phone that got no answer asks again with the same id, signed anew, for up to half a minute, and shows that it still tries. The half minute counts from the tap, by a clock that goes on while the phone sleeps, and is asked before every signature. A "no" and a stop may go later: they can hit only the question and the turn that the person saw. That can hit nothing else: the wish is bound to the turn, the moment or the question that the person saw, and its id counts once.

**Not typed, for certain.** When KOVAN is too slow, or the disk is full, before the first key of a message has gone out, `say` answers `409 not_ready`, `unknown`, and the phone sends it again by itself. It says so only of an id that the computer has just looked up and not found; where it cannot look, it stays with `502`, since an earlier try may have been typed.

`502 kovan_failed` means that KOVAN does not answer on the computer, `404 not_found` a call that this host does not know.

## The talk

It comes from the record that Claude Code writes itself, and only when that record names the very process in the pane. Other agents have no talk yet.

- **Items never change.** An item keeps its `id`, and what was once given stays as it is. So work comes as an item when something else follows it. What still goes on is `doing`: the same counts and steps, without an id, or null. It is new at every reading.
- **Me** is only what a person typed there, at the computer or from a phone. What programs report to the agent is left out, and so are the thoughts of the agent and the work of its helpers.
- **Size.** A page has 30 items, an answer to `after` at most 200: then ask again with the new cursor. A text has at most 16,384 letters (`cut`), a piece of work the last 40 steps; the counts are those of all.
- `read` and `edited` count files, `ran` commands. `refused` counts the steps that somebody, a rule or a hook said No to before they began: they carry `"refused": true` and are in none of the other three, since nothing was read, changed or run. `failed` counts them too, for a phone that does not know the word: whoever does takes them off. A step that was cancelled or broken off may have run, so it is one that failed; so is a No that Claude Code does not mark as one before the step. After `409 changed` begin again without `after`.

## A message

`POST /v2/say` types one message and sends it, as a person at the computer would, or it types nothing.

- **When.** Only while the agent waits for a word, no question stands there, nobody scrolls in her pane, and the field in which a person writes is empty. Else `409 not_ready`. A message never answers a question.
- **How.** The text is pasted, the computer reads the screen, and only when exactly this text stands in the field is it sent. She has taken it when it stands in her own record, or, for a text that begins with `/`, when the field is empty again, when it has opened its menu or ended her. If somebody at the computer typed in between, or none of that shows within some seconds, the answer is `unknown`: the person looks at the terminal. A hook of the owner's can hold the words back for a while: the computer waits up to 12 seconds more, and a phone that asks again meanwhile hears `503 busy`.
- **No key that can mean Yes.** A question can open between the last look and the key, and Enter would allow what nobody has read. So the message is sent by Claude Code's own key for "send now" (ctrl+x ctrl+s), which answers no question. With a Claude Code that nobody has tried (`SENDS` in `talk.py`), the computer tries that key once, on a message to one who rests, and her own record says whether it did its work; if not, the message goes by Enter, and so do the next ones to this version for a day. One whose owner has keys of his own for it always gets Enter. `kovan-app check` says at the computer by which key a message goes. When a question does open in that moment, Claude Code can lay the text aside: the answer is `unknown`, and ctrl+s in the empty field brings it back.
- **Now, in the middle of her work.** With `"now": true` a message is typed although she works, by that key and never by Enter. When she talks, she breaks off her sentence and reads it; what she had said stays. A command that runs goes on in the background, and she reads it in the same turn. `reach.now` says that this agent takes such a message at the moment; an older host does not send it, and then a phone offers nothing. When only her version of Claude Code stands in the way, `reach.now_why` says how, and a phone tells the person why the button is missing: `untried`, nobody has tried the key with it; `fails`, it does not work with it on this computer; `own_keys`, the owner has keys of his own for it. Else it is null, and a word that the phone does not know is none. Everything else stays as it is: no question, nobody who scrolls, an empty field. `409 not_ready`, `working` still comes when somebody at the computer has written to her and she has not read it yet, or has laid a draft aside: the key would hurry the one or take the place of the other. It comes for a text that begins with `/` as well, and for a tap that was more than 2 seconds on its way. Nothing was typed then, and the message waits as before; the same id may come again with or without `now`. It never goes to a version that this computer has only learned: that the key sends does not show what it does in a question. `kovan-app check --try` shows that, when the owner asks for it, on an agent of its own, and then `now` is open for this version on this computer. While she rests, `now` changes nothing.
- **Once.** The id is on the disk before the first key. The same id again gives the stored answer; the same id with another text is `400 bad_request`. `503 busy` means that this very message is still being typed: ask again with the same id. The computer keeps the last 500 ids of each phone, with a fingerprint of the text and not the text; an id older than those is a new one to it. So a phone asks again only about a message that it still shows as under way, and a new message has a new id.
- **Text.** At most 16,384 bytes, line ends and tabs, no other control signs. A `!` at the beginning gets a blank before it, because it would make a command for the shell of the text. A `/` stays what it is for the agent.
- In the talk the message comes back with its id as `said`, once on a page: the same words typed at the computer behind it have none.

## A message that waits at the computer

An agent who is not free takes no message. With `keep` the computer takes it in her place and types it when she is free; the phone may be locked or gone meanwhile.

- **When.** `reach.keeps` says that this computer keeps messages for this agent. A phone that does not see the word sends no `keep` and asks neither of the two new paths.
- **`keep` has two things.** `line` says when the message was written, in the language of the person, in square brackets, at most 200 letters, one line: "[Written at 14:38, before your last words]". The computer has no words of its own for an agent. `seen_ms` is the `at_ms` of her last word that stood on the phone's page when the person wrote, 0 when there was none. It is the computer's own time, so no clock of the phone counts, and a message that was written without a network is judged by what the person saw.
- **`talk`** in `keep` is the `source` of the talk that the person had before them. A message can be long on its way, and she can be in another conversation by then: it is not typed there and comes back, `cleared`. A phone sends it whenever it has a page of her talk, and gives a message again by itself only with it.
- **`always`** in `keep`, true: the line is typed in any case, for a message to several agents for example, so that she knows of it. It can be left out.
- **`old_ms`** in `keep` is how long ago the person gave the message by a tap, by a clock of the phone that goes on while it sleeps. A new tap begins anew, a try that the phone makes by itself does not. A phone that cannot say it leaves it out. The two hours count from that tap and not from the coming: one that waited on the phone for an hour and a half has half an hour left here, and one that is older than two hours comes back at once, `late`. The phone sends it with every try, for that moment; the first one that is taken counts. It can be left out: then the two hours begin when the computer takes the message. An older computer does not read it.
- **An old Yes is no answer.** She may have ended her turn with "Shall I delete the old folder?", and the message says "yes, go on" to something else. So when she has said anything behind `seen_ms`, or when her record cannot be read, `line` is typed before the words, and she knows that it is no answer. That is so for a message that goes at once as well. In the talk the line is left out, and the item has `written_ms`. A text with `/` can bear no line: it comes back, `spoken`.
- **`waits`** with `why`, a word as in `409 not_ready`, and `until_ms`: two hours from the tap, see `old_ms`. It is typed as any message: when she has rested for two seconds, never into a question or a draft, once. It is bound to the process and to the conversation. The same id with the same words says at any time what has become of it: `waits`, `sent`, `unknown` or `back`. An id that this phone has used is never new again; the computer keeps the last 500 of each phone. What is missing in `GET /v2/kept` says nothing: a phone asks with the id.
- **`back`** means that it was not typed, but for `uncertain`. `late`: two hours are over. `ended`: she is gone. `cleared`: her conversation is over (`/clear`, `/resume`). `spoken`: see above. `refused`: nobody can type there. `no_file`: a file of it is gone. `uncertain`: the computer stopped between the word on the disk and the key, or her record does not show it; it turns into `sent` when her record has it after all. It stands in `GET /v2/kept` for 24 hours, or until `drop`. `dropped`: it was taken back, also when the message itself comes only behind that; it does not stand in the list.
- **In order.** One phone's messages for one agent go in the order in which they were given, one for each turn of hers. While it is uncertain what became of one, none of this phone goes behind it; those of another phone do. `now` lets the first one go at once, never a later one.
- **Limits.** Five of one phone for one agent, fifty in all. One more, or a full disk: `409 not_ready` as without `keep`, and the message stays on the phone. Never does a computer say `waits` for something that is not on its disk. Neither `409 not_ready` nor any other error says that the words are nowhere.
- **The same words get a new id only behind `dropped`, or behind `back` with another reason than `uncertain`.** An earlier try can still be on its way, and no answer to a later one knows of it. So a phone that wants to give the words anew, or back into the field, or without `keep`, asks `POST /v2/say/drop` first. `dropped`: none of its tries is ever typed, also one that comes later. `409 begun`: she has it, or may have it. `unknown`, for one that was `uncertain`: her record was looked at once more and does not have it; it is off the list and never typed again, but she may have read it, so only a person who knows that may give the words anew. No answer, or `502`: not known, and it asks again.
- **What is kept:** the words, in a file for the owner only, until they are typed, taken back or come back; then they are gone from it. Each phone sees and takes back only its own. A phone that is taken off the list takes its messages along, also in the last moment.

## Her commands

`GET /v2/commands?pin&process` lists what a person can write to this agent with a `/` in front (`commands.json`), so that nobody has to know it by heart. An older host says `404`, and then the phone shows no list.

- **A tap writes, it does not send.** The name and a blank go into the phone's field, and the person sends it as any message, by `/v2/say`.
- **Where they come from.** The files of the owner (`~/.claude`) and of the folder in which she works, `commands/NAME.md` (in a folder of its own it is `FOLDER:NAME`) and `skills/NAME/SKILL.md`, and what Claude Code has written into her own record as her list, for those of a plugin. `of` says which, and the list has that order: `project`, `owner`, `other`.
- **A command can do more than a sentence.** Its author can let her use some tools without a question while it runs, and lines of a shell in it run as soon as it is called. So a command of a project, which came with the project, is set apart from the owner's own on the phone.
- **The same name twice** is once in the list, as the one that Claude Code calls. The kind decides first: any skill goes before any command, also one of the project before the owner's. Among two of one kind the owner's goes before that of the project.
- **Only what a person can use.** A command whose file says that Claude alone may call it is left out. One that only a person may call is in it, though she herself does not know it.
- **Only name, sentence and hint** go to the phone, never the text of a command. The sentence is that of its author, out of the head of the file and cut at 200 letters, or empty when the head has none: it says what the author claims and not what the command does.
- A command that was written while she runs may be unknown to her for some seconds. Written once more, she takes it.
- Commands that Claude Code has built in (`/model`, `/compact`) are not listed; they can be written as ever. At most 300. An agent that is not Claude Code has an empty list.

## Stop

`POST /v2/stop` presses Esc once for an agent that works, as a person at the computer would.

- **`turn`** in `reach` names the turn in which she works now, and is null while she does not, and where nobody can type (`refusal`), for a stop is a key like any other. `stop` sends it back: a turn that is over meanwhile is `409 not_ready`, `over`, and the next one goes on.
- While a question stands there, Esc would say No to it: `409 not_ready`, `question`. The person answers the question instead.
- **A tap that comes too late** presses nothing: `409 not_ready`, `late`. The turn may well go on, so a phone never takes it for stopped.
- `stopped` means that this turn is over. `unknown` means that the key went out and nobody saw the end within 4 seconds. The same id presses nothing a second time.
- **She goes on with what waits in her terminal.** Messages that were written to her while she worked are not stopped: Claude Code takes them all in one new turn, within a second. `queued` beside `stopped` says how many there were right before the key, those of a person at the computer and those of any phone; notices of her own do not count. 0: none. It is left out when nobody knows, and an older computer never says it. A message that the computer keeps (`keep`) is not among them: it goes when she rests.
- When she had not begun to answer yet and nothing waits, Claude Code puts the message back into the field at the computer. The next `say` is then `draft` until somebody empties it.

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

## A file from her

An agent gives the person a file, on purpose, with a command at the computer: `kovan-app give FILE`. Nothing is guessed from her words, no phone names a path, and no path leaves the computer.

| Call | Answer |
| --- | --- |
| `GET /v2/talk` | has `given` beside `items`: the files of this talk, the oldest first, at most 20 (`talk.json`). An older host leaves it out |
| `GET /v2/given?id` | the file itself (`given.json`); `404 no_file` when it is gone; `503 busy` while two are loaded; `400 bad_request` |
| `POST /v2/given/forget` with `id` | `forgotten`, also when it is gone already |

- **Who gives** is looked up and not said: the command belongs to an agent in a pane of this KOVAN, as a question does. The file comes into her talk of that moment. Nobody else can give one.
- **What is taken:** PDF, PNG and JPEG up to 20,000,000 bytes, UTF-8 text up to 1,000,000, known by what is in them. No page of the web, no SVG, no archive, no program. A plain file of the owner, below the home or in a folder for temporary files, with no part of its way hidden, and not in the Library. The computer asks the open file where it stands, so a link leads nowhere else. Else she reads why not, and nothing comes to the phone.
- **It is a copy of that moment.** What she does to the file later changes nothing. `sha256` is that of the copy: the phone checks what it has loaded.
- **Not in her record:** a given file has no place among the `items`. The phone sets it in by `at_ms`.
- **On the phone** it is loaded by a tap and never by itself, and shown by its `kind`, never by the ending of its `name`. It is kept nowhere unless the person saves it.
- **What is kept:** the copies for seven days, the last 20 of a talk and 200 MB in all, in the state folder of `kovan-app` for its owner only (0600). They go earlier when the person says so, and when the last phone is taken off the list.
- **How she learns it:** `kovan-app give --print claude` prints a sentence for the owner's `CLAUDE.md`. Nothing is written there from here.

## Projects and tasks

A project is a folder on the computer, a task is one text for an agent, and nobody keeps a board by hand: each state is read from what the agent really does. Only Claude Code has tasks yet.

| Call | Answer |
| --- | --- |
| `GET /v2/projects` | the folders in which Claude Code works or has worked (`projects.json`) |
| `GET /v2/tasks`, with `project` | the tasks of all phones, newest first (`tasks.json`). `mine` is true for one that this phone has given; an older computer does not say it |
| `POST /v2/tasks` | the new task (`task-new.json`); `409 no_project`, `409 no_claude` and `409 not_ready`, `late` (only for a task that names nobody), `409 agent_ended`, `409 too_many` (50 are open); `400 bad_text` |
| `POST /v2/tasks/drop` | `dropped`, while nobody has begun it, else `409 begun` (`task-drop.json`) |
| `POST /v2/tasks/forget` | `forgotten`: a finished task goes, with its text and its result; `409 open` while it is not finished |

- **Projects come from the computer.** The phone sends an `id` from the list and never a path. A folder that is gone, a link in its place, one of another user and one among temporary files are not on it. `asks` is about a new agent there: true only when nothing in the owner's settings speaks against it, false when a mode, a rule for a whole tool or the sandbox takes the question away, null when nobody can tell. The phone says so before the task is given.
- **Who gets a task.** `agent` names one, and then only this very process: when she has ended, nobody else gets it. With null the computer takes only an agent that tasks have started in this project, who rests and in whose talk nobody else has said anything, else it starts a new Claude Code in the folder, in a session `kovan-` and the name of the folder, where a person finds her at the computer. She has her owner's settings; no call sets or loosens a permission. It never goes into a talk of the person: an agent who rests may have asked something in plain words, and the text would be her answer. At most three of these agents have work at the same time, and at most eight run. The limit of three applies both to reuse and to a new start. A task that names an agent neither counts toward that limit nor waits for a place.
- **Files with a task.** `files` names one to four, as with a message (`task-files.json`), and `409 no_file` comes when one of them is not there. While the task is listed, the same id with other files is `400 bad_request`. A computer that takes them says `with_tasks: true` in `GET /v2/file`; an older one would start the task without them and not say so, therefore a phone asks first and else offers no file here. While the task waits its files stay: seven days do not take them, nor does a new file that needs the room (that one gets `507 no_room`), and `/v2/file/forget` says `503 busy`. When one is gone all the same, because somebody took it out of the folder, nothing is typed: `unknown` with `no_file`. Once the text is typed, or the task dropped, they are files like any other. A phone that is taken off the list takes its waiting tasks and all its files along.
- **`waiting`** means that the text is still at the computer. It is typed as `/v2/say` types, so never into a question or a draft, as soon as she is free; the phone may sleep meanwhile. `why` is `busy`, `draft`, `starting`, `trust` (Claude Code asks something at her start, most often whether the folder can be trusted: a person answers that in her terminal, and `agent` names her already) or `full` (three have work, or eight run).
- **`working`** is the turn that began with this text, **`needs_you`** a question in it, **`done`** its end. `result` is the last thing that she said in it, at most 2,000 letters (`result_cut`); `null` for a turn that ended without a word.
- **`unknown`**: a person looks, and nothing is typed a second time. `no_project`: the folder was no longer available before launch, nobody started and `typed` is false (an older host says `ended`). `ended`: she was gone before anybody saw the end. `cleared`: her conversation was begun anew (`/clear`, `/resume`), and the words were not written for the next one; `typed` says which of the two it is: false, she never got the task, true, she had it and nobody can say what became of it. An older host says `ended` for the first and `done` without a result for the second, and sends no `typed`. `late`: it waited for 24 hours. `uncertain`: nobody knows whether the text was typed. `refused`: nobody can type there.
- **A phone that is taken off the list** gives no orders any more: what it has given and nobody has begun is dropped, right before the typing at the latest. What is finished stays, it belongs to the computer.
- **What is kept:** the texts and results of the last 200 tasks, on the computer alone, for its owner only (0600), in the state folder of `kovan-app`. So they are in the backups of the computer as well.
- **Retries after removal.** The same book keeps the last 1,000 removed task ids across restarts, including tasks dropped before typing, finished tasks forgotten from any phone and tasks displaced by the 200-task limit. Each receipt keeps the id, originating phone id, final state and reason, and creation, state-change and typing times. It keeps no text, result, folder or file names. There is no time limit. After 1,000 later removals the host can no longer recognize that id.
- While the receipt remains, a repeat from the original phone returns `200` with `task.forgotten: true` and the final state. A dropped task reports `unknown`, `why: dropped`, `typed: false`. The reply echoes only the current request's project and text for those fields. It has no files, `agent` and `result` are null and `result_cut` is false. No row returns to the list and no work starts. Another phone using that id gets `400 bad_request` after the usual request checks.

## A new agent, and the end of one

| Call | Answer |
| --- | --- |
| `POST /v2/agents/new` with `id`, `project` | the new agent (`agent-new.json`); `409 no_project`, `409 no_claude`, `409 too_many` (eight run that a phone or a task has started); `400 bad_request` |
| `POST /v2/agents/close` with `id`, `pin`, `process`, `moment` | `closed`, or `unknown` (`agent-close.json`); `409 agent_ended`, `409 changed`, `409 not_ready` with `why`, `409 refused` |

- **New.** Claude Code starts in a folder of `/v2/projects`, in a session `kovan-` and the name of the folder, with her owner's settings; no call sets or loosens a permission, and `asks` of the project says before whether she will ask. She is an agent of the person: no task ever goes to her by itself. `agent` names her as soon as she runs, within 3 seconds, else it is null and `/v2/agents` has her a moment later. The same id never starts a second one, also not after a host that fell while it started her: then `agent` is null. A question at her start, such as whether the folder can be trusted, is answered by a person in her terminal.
- **No Claude Code there.** `409 no_claude`: `kovan-app` looked for `claude` on its own `PATH` when it began and found none. Nothing was started and nothing was kept. A program that begins with the computer has a shorter `PATH` than a terminal, so this can be so although `claude` works at the desk; after the path is put right `kovan-app` has to be started anew. `502 kovan_failed` is something else: there the host cannot say what is wrong with KOVAN.
- **Nobody there yet.** When KOVAN has no session at all, the host begins it before the first agent, as `kovan start --detach` at the desk does: its server, and the session `main` with the owner's own shell. It does so only when a person asks for a new agent or has given a task for which one has to be started, also when that task has waited over a new start of the computer; never for a reading or a look of its own, and never where somebody else leads the server. Both go on when `kovan-app` ends.
- **Close.** The computer asks that very process to end (SIGTERM), by its number and its start, when it stands in front in that pane. No key is typed, so nothing can reach what stands behind her. A window of her own goes with her; in a shell the shell stays, and its terminal too.
- **What is lost and what is not** (measured with Claude Code 2.1.356): her talk is whole in her own record, and `claude --resume` at the computer takes it up again. What she was about to do does not happen. A program that she runs in the background ends with her, and a line that somebody has half written at the computer would be gone. `background: true` in `reach` says that such a program runs, also while she rests: the phone names it before it asks.
- **What the person saw counts.** `moment` is the one of `reach`: a word for what she does and since when, which a phone gives back and does not read. When she has begun something else meanwhile, asks something, has said words that nobody has read, or a program of hers runs now, it is `409 not_ready` with `over`: the phone shows what she does now and asks again. A wish that comes too late is `late`. All of it is looked at once more right before the signal.
- **Nobody loses what is being written.** When something stands in her field that nobody has sent, it is `409 not_ready` with `draft`; `scrolled` and `unknown` as for a message. A question that stood there already when the person looked is no hindrance, and is not answered; one that has come since is something else than the person saw, and `over` as above.
- **Only where `reach` says `closes: true`.** That is Claude Code, where the phone may type and `moment` is known; `folder` is where she works; of other agents nobody has measured how they end, and a plain shell is no agent. It is `false` too for a Claude Code that runs behind a small program of hers, as where she may use the screen of a Mac: her talk is there as with any other, and nobody has measured what becomes of her when that program ends.
- **Once.** The same id again gives the stored answer. `unknown`: she was asked and still runs after 5 seconds. She is never ended by force.
- An open task of hers becomes `unknown`, `ended`.

## The connection check

For a person who asks why something does not work. Each check has an `id` and a `state`. It reads alone: it starts, repairs and changes nothing. No path, no address, no user and no words of a settings file are in it. The phone asks when the person opens the page or presses "again", not by itself. A word that the phone does not know is shown as not known, never as good.

| `id` | `ok` | else |
| --- | --- | --- |
| `kovan` | it answers and can do what a phone needs, also when it has no session yet | `off`: no answer. `old`: it cannot give a terminal to a phone (`old_core`) |
| `claude` | the program is found, so a task can start an agent. Nobody asks whether she is signed in | `off` |
| `questions` | the owner's settings call the hook of this very `kovan-app` for every question, and it listens | `off`: nobody added it, nobody listens, or hooks do not run here (`disableAllHooks`, or a company allows only its own). `unknown`: some settings cannot be read, or the hook is called for some questions only |
| `wifi`, `tailscale` | this address is open for phones now | `off`: it was named at the start and is not open now. `unused`: the owner does not serve it |

- `questions` is about a new session of Claude Code. One that began before the hook was added does not use it, and a project can have settings of its own; the computer does not say either.
- `kovan_version` is KOVAN's own word, cleaned and cut, for a person who asks for help; null when it says none. The phone decides nothing from it.
- A computer that sleeps, is off or is on another network cannot answer at all. What that means, the phone says by itself.

## What happened

For a phone that has not looked for a while. Every five seconds the host looks at the notes that Claude Code writes about herself, and keeps what has changed in a short book of its own. Only Claude Code tells it yet; another agent has no row, and neither has one that runs outside this KOVAN.

- **One row for an agent, not one for each event**, the latest first: how often a turn of hers was over (`finished`) and when last, how often she asked (`asked`) and when last, when she began and when she ended, if that was since then. At most 100 rows; `more` says that older ones were left out.
- **The mark is the phone's.** It keeps the `cursor`, sends it as `after`, and moves it when the person has seen the page. A cursor is a place in the book and not a time: a clock that is set back neither hides a row nor brings an old one again, and no reading moves the mark of another phone.
- **Without `after`** it is the last 24 hours. `since_ms` says from when on the answer tells.
- **`complete: false`** means that something may be missing, and the page says so: `kovan-app` did not look for half a minute or longer, the book was begun anew, or it does not keep any more all that followed the mark. What is told is true all the same. A computer that sleeps leaves no gap, since its agents sleep with it. A cursor of an older book is no refusal: it gets the last 24 hours.
- **`finished` is the end of a turn, however it came**, also when a person stopped her. It does not say that the work is good or done. A program that she has started may go on behind her; when it ends, that is no second end. What happens twice between two looks counts once.
- **`ended_ms`** is when the computer saw that she was gone: up to five seconds late, or its first look after a gap.
- `session`, `pane` and `name` are those of `GET /v2/agents`, as they were then. `pin` and `process` open her page while she is there.
- **Never in it:** a word of a talk, a question, a command, a task, a title, a path.
- **What is kept:** names, states and times, for seven days and at most 5,000 changes, on the computer alone, for its owner only (0600), in the state folder of `kovan-app`.

## A board and a feed

A person whose agents keep a list of tasks and a list of messages reads both on the phone. **The host reads two files and runs nothing.** A small program of the person's own writes them. Kovan's own tasks and talks are something else and are not mixed in.

`boards.json` in the state folder of `kovan-app`, written by hand, 0600:

```json
{"name": "Garden", "tasks": "/path/of/tasks", "messages": "/path/of/messages", "phones": ["<id>"], "never": ["<name>"]}
```

- **Only the phones that are named there see it.** Every other one gets the `404` of an older host. `kovan-app devices` prints the ids. Without `phones` nobody sees anything.
- It is read anew for every call. When it is broken, a link, not the owner's own, can be written by others, or has a key that nobody knows, it counts as none, for every phone. The last good one does not live on. `tasks` or `messages` may be missing.
- `kovan-app board` says at the computer what is wrong, and which phones see it. A phone never hears it.

**The files.** One JSON object a line, UTF-8, every line ended.

| File | Fields |
| --- | --- |
| tasks, the first line | `count`, how many lines follow; `written_ms` |
| tasks, each other line | `id`, `title`, `state` (`waiting`, `working`, `checking`, `done`), `owner`, `checker` or null, `changed_ms` |
| messages | `id`, `from`, `to`, `text`, `sent_ms`, `answers` (an id) or null, `checked`, `reaches` (true, false, or null for not known) |

- **Tasks are written anew as a whole:** a new file beside the old one, finished, then renamed over it. When the number of lines is not `count`, or the last one has no end, it is half a list: `503 busy`, the phone keeps what it shows and asks again. When it stays so for a minute it is `409 no_board`.
- **Messages are only added at the end.** A line without its end is not there yet.
- **`checked` is the word of the program that writes the list**, not of KOVAN: true only when it looked at a signature and that was good. The phone says it so. Anything but `true` is false. `reaches: false` means that the message woke nobody.
- **Each file is looked at where it is read:** opened without following a link, then owner, kind, rights and size are asked of the open file. "Others" are also a group that may write it, unless nobody but the owner is in that group, as Ubuntu makes one for every person. 1 MB of tasks at most; of the messages the last 4 MB.
- **What does not fit is not guessed at.** It is left out and counted in `left_out`: a field that is missing or of another kind, an id a second time.
- **`never`** holds names that do not leave this computer. A row in which one of them stands is left out as a whole and counted, wherever it stands. Capitals, other forms of a letter and letters that look like it count as the same, and so do I, ı, İ and i. Whatever follows the name, it counts, also an ending without an apostrophe; a word that only has it inside or at its end does not. A last letter that changes before an ending (`Irmak`, `Irmağın`) is another name: write both.
- At most 200 tasks, `more` says that there are others. 30 messages a page, at most 200 behind a cursor; then the next call goes on from the new `cursor`. A title has 200 letters and a text 4,000 at most, `cut` says that it was longer. `look_alikes` as for a question, only when there are any.
- **`complete: false`:** the cursor is of another file, of an older one, or from before the last start of `kovan-app`. The newest page comes.
- Only these fields leave the computer. The host cannot see that a word in a text is a secret: its writer has to keep it out.
- A text is shown as it is. No link in it opens, and nothing in it runs.

## A question

Claude Code asks before she does something that needs a permission. She tells it to a hook at the same moment as she shows it at the computer (`kovan-app hook`, which the owner of the computer adds to her settings; without it there is no `question`, and `screen` has the last lines). Whoever answers first counts. The answer goes to her as her hook's word, never as a key.

- **Only the hook makes a question.** Nothing on the screen can look like one. The hook belongs to the very process in the pane, else there is no question.
- **`hash` names this one question**, not its words: the same command asked again has another hash.
- **`command` is all of it:** what would run, or the file with the change. It is text for a person: line ends stay, a control sign or a mark that turns the direction of writing is written out as `\u202e`, and so are the marks of a letter that bears more of them than any language puts there, for they would be drawn over the lines around it. Then `command_altered` is true. Longer than 8,192 letters it is cut, and `command_cut` is true. In both cases no choice allows, so the computer refuses it as well. A setting that the computer has no words for stands in a line of its own at the end, as `{"timeout": 600000}`. When a part is missing or is not what it has to be (a command that is no text, a change without its new words, a path with a line end in it, a tool without a name), the whole request stands there as it came, `command_altered` is true and nothing allows; the same for a tool whose name is longer than 120 letters or has signs that nobody sees. Her own question (`kind` `choice`) stands there in lines: `[Colour] Which colour?` and below it `- Red: a warm one` for each choice, with an empty line between two questions; one of another shape than this computer knows stands there as it came, in JSON, and so does whatever else she sends with it, below the last one. Neither that nor a plan (`kind` `plan`) is a command, so a phone draws a sign of the shell only before a `permission`, or before a question of a kind that it does not know and that can be allowed: whatever a yes lets run looks like a command.
- **Names below a question** (`name`, `window`, `task` and the other words of a pane, and the agent's name in an alert) have the marks written out that would be drawn over the lines around them, and nothing else. A `window` that bears only the file name of her program, for Claude Code her version (`2.1.358`), has the name of her folder in its place; at the computer nothing is renamed. `session` stays as it is, for a phone names her by it: a phone draws the card above whatever stands below it. For one that does not, no question has a choice that allows while a session with such a name is there, and `command_altered` is true. `altered_by` is `session_name` then, when nothing else stands in the way: another name for the session helps. Else it is null, and an older host does not send it.
- **`own_words`** are the few words that this host itself puts among hers, each with its `code`, its `text` and the `line` of `command` (from 0) at whose end it stands: `everywhere`, "(everywhere in the file)", for a change of every place, and `several`, "(more than one can be chosen)". A phone says a code that it knows in its own language, in that place and nowhere else, for she can write the same words; one that it does not know stays as it is. An older host does not send them.
- **`look_alikes`** names up to five words of the command that read as something else: letters of another alphabet which look like Latin ones, as "раypal.com" with a Cyrillic "ра", and signs that only look like one of a command, as the "∕" in "github.com∕evil.example", which leads to another computer. Each has the `word`, those `letters`, the `script` (`Cyrillic`, `Greek`, `Armenian`, `Cherokee`, or `other` for signs like a full-width "ｃ"), and how it `reads`. The phone marks such a word and says it in words. It forbids nothing, since nobody can say from here what was meant; only from the lock screen such a question cannot be allowed. A word written in another alphabet as a whole is not named, but where the name of a program stands. An empty list does not say that a command is harmless. Each session has the same for its name.
- **`choices`** are for this one time. An answer for ever, which the computer may offer, is never among them. `answerable: false` means that only the terminal can answer.
- **What a phone does with the `role`** of a choice, whichever host asks. `allow` and `deny` answer at once, `always` (an answer for ever) is asked once more wherever it stands, and a role that the phone does not know is `other`. The two words "Allow" and "Deny" alone may stand only for one yes and one no, with at most one `always` and nothing else beside them. Else every choice has its own words. `questions` in `agents.json` has an example of each, with `plain` and with the `n` in `asks_once_more`; this host itself asks only the first one.
- `source` is `hook`. A question that was only read from a screen would say `screen`, and `answerable` false: its hash would name words.
- `tool` is her name for what she wants to use, `title` is a text of the computer, `since_ms` is when she asked. **`detail` is what she says herself** about her command. She can say "Run the tests" over any command, so it is never the head of a card.
- **An answer that comes too late** is not given: `409 not_ready`, `late`. The question may stand there as it did. An answer is `409 question_changed` for a question that somebody answered, that she took back, or that ran out of time. `by` says `desk` or `phone` when that is known.
- **Once.** The id is on the disk before she hears anything. The same id again gives the stored result, with another `n` or `hash` it is `400`, and `503 busy` while it is on its way. When the host stopped in between it is `unknown`, and it is never given again.

## An alert

An agent asks, and nobody is at the computer. The person's own computer tells the phone, and Apple carries it, since nothing else reaches an iPhone that sleeps. No server of ours takes part.

| Call | Answer |
| --- | --- |
| `POST /v2/alerts` with `address`, `app`, `key`, `key_id` | `alerts` with `state` and `why` (`alerts.json`). The phone sends it whenever the app starts, since iOS may give another address |
| `GET /v2/alerts` | the same `alerts`, for the page of settings |
| `POST /v2/alerts/try` | `sent` when Apple has taken an alert of the kind `hello` for this phone, `unknown` when no answer came. `409 not_ready` with the `why` of the state, or `off`; `503 busy` within ten seconds of the last one |
| `POST /v2/alerts/off` | `state` is `off`: address and key are gone from the computer. So they are after `kovan-app revoke` |

- **Off until the person switches it on**, on the phone and on the computer. The computer sends only with a key of Apple's push service that its owner names: `kovan-app serve --alerts FILE`. The file is the owner's alone (0600, in a folder 0700, no link) and is one JSON object: `key`, the name of the key's own file beside it (the `.p8` from Apple, 0600 as well), `key_id`, `team` and `app`, the bundle id that the key is for. Both are looked at when the host starts. To end it for good, revoke the key at Apple. The host keeps no copy, and writes neither the key nor its number into a log, an answer or the list of processes.
- **`why` when the state is `unavailable`:** `no_key` the owner has named none, or the file is not as it has to be; `other_app` the key is for another app than the one that asks, as for a build from Xcode; `refused` Apple does not take the key any more, as after it was revoked: the host then stops sending until it is started anew; `address` Apple does not know the phone's address any more: it is forgotten, and the app sends a new one at its next start; `no_way` the computer has no `curl` with HTTP/2, or did not reach Apple the last time.
- **When.** An agent has waited for ten seconds, by a question or at something that only the terminal can answer, and nobody has answered. One alert for one question. When it is over, a second one takes its place without a sound. A host that was started anew has forgotten whom it has told: a question that still stands comes once more. At most twenty in an hour for one phone; behind that only the number on the app moves, with the next one. A phone from which no signed call has come for 14 days gets none any more: its address is forgotten (`address`), and the app brings it again at its next start.
- **Who has stopped.** Her last turn ended in an error (the line broke, a limit is reached, the sign-in is over), Claude Code no longer tries by itself, and nobody has done anything since for ten seconds. There is one alert for all of them together, `stopped`: with `agent`, `pin` and `process` for one, with `count` alone for two or more. It makes a sound once; when another one stops or one goes on, it is replaced without a sound. When none is left `over` takes its place, with the name of one who stood still last, and only then a new one can sound again, six times in an hour at most; what comes behind that replaces the last one without a sound. So an agent who is sent into the same error again and again takes no question its place. An error from before the host was started counts in the number on the icon and makes no alert. The place of this alert on the phone stays the same when the host is started anew. The host reads this in her own record; the error, its text and its number are not in the alert.
- **What Apple can read** (`alert.json`): the phone's address, the app, the team, the number of agents that wait, when, whether it makes a sound, which alert takes the place of which, and the network address of the computer. No name, no folder, no command, also not their length: what is sealed is always filled up to 2,048 bytes. The words in the open say "An agent needs you" and stand in the app.
- **The seal** is ChaCha20-Poly1305 (RFC 8439) with the key that the phone made, twelve random bytes for each alert, and `kovan-app-alert-1`, a line end and `key_id` as the data that is bound to it. `key` opens alerts and does nothing else: it signs no call. The phone makes another one each time it switches alerts on. Whoever can read the computer's disk can read this key, and there also what the alerts are about.
- **What is in it:** `kind` (`question`, `waiting`, `stopped`, `over`, `hello`), the agent's name, `pin`, `process` (not in `hello`, nor in `stopped` with a `count`), `at_ms`, and for a question its `hash`, `title`, `command` and `choices` as in `agents.json`. What does not fit is cut, `command_cut` is true, and no choice allows. `detail`, her own words, is not in it. A phone that cannot open it, or finds a kind that it does not know, shows the words in the open and no button.
- **`passes` and `by`** in `alerts` are for a person with several computers, see the next part. An older host sends neither.
- **An answer goes by `/v2/answer`, signed, and by nothing else.** An alert proves nothing and permits nothing: the computer looks at the question again, as always. The key that signs can be read only while the phone is unlocked, so Allow and Deny both ask for Face ID or the code first. Allow stands there only when the whole command can be seen; else the alert opens the app. When the computer is out of reach the alert says that nothing was sent.

## An alert by way of another computer

One computer of a person has a key of Apple's push service, another one has none. The key is never copied. The one without seals the alert for the phone as always and hands it to the one with the key, which brings it to Apple. The phone, paired with both, introduces them (`pass.json`).

| Call | Answer |
| --- | --- |
| `POST /v2/pass/slip` with `for`, `name`, `slip`, `address`, `app`, to the one with the key | `passing` with `state` and `why`. `for` is the fingerprint of the other computer, `slip` 32 random bytes of the phone. The same again is no harm; another slip for the same `for` ends the one before |
| `POST /v2/alerts` with `by`, to the one without | `alerts` as always, and `by` in it names the computer by whose way they go. In the call `by` has `fingerprint`, `name`, `addresses` (at most four) and `slip` |
| `POST /v2/pass` with `slip` alone | between the computers: `passing`, and nothing is sent |
| `POST /v2/pass` with `slip`, `id`, `place`, `count`, `quiet`, `sealed` | between the computers: `sent`, or `unknown` when Apple did not answer. `403 no_slip`, `409 not_ready` with `why`, `503 busy`, `400 bad_request` |
| `GET /v2/pass` | `passes_for`: for whom this computer passes on, one row for each slip |
| `POST /v2/pass/end` with `for`, or with an `id` of the list | `ended`, also when it was not there any more |

- **`POST /v2/pass` is the one call without a signature.** The slip is its only right, and it can wake one phone and nothing else. The computer with the key builds all that Apple gets; from the other one come a number, whether it makes a sound, and a sealed text of exactly the one length. The place on the phone is made out of the slip and `place`, so an alert of another computer is never replaced. `place` stands in no answer and in no list.
- **Of a slip only the SHA-256 is kept**, with the phone, its address, the app and `for`. It ends when the phone is taken off the list, which is looked up each time, when the phone or the owner ends it, when Apple does not know the address any more, and when the phone has not called this computer for 14 days.
- **What a person has ended stays ended.** The app gives its slip again at each start. One that somebody has ended by its `id`, on a phone or at the computer, is not taken again: `passing` says `no_slip`. Only a new slip, when the person switches the alerts off and on, begins anew.
- **Limits:** 30 calls with one slip in a minute, 30 alerts with a sound in an hour, two at a time, four of all slips. The body has five seconds. A place is taken only behind a slip that is known, so whoever has none holds nobody up.
- **One step only.** A computer without a key of its own passes nothing on.
- **How it is reached.** Only at private IPv4 addresses, never at one of the computer itself. The certificate is compared with the fingerprint that the phone has brought, and only then the first byte goes out. Whatever goes wrong before that is `silent`, after the same time, so that nobody finds out by this computer what stands at an address.
- **The computer uses `by` only when its own key cannot serve.** With a key of its own it answers `by: null`, and the phone ends the slip. Each phone has one way and never two.
- **Not twice.** While no certain answer has come, the same alert is brought again with the same `id`, and what Apple has is not sent again for an hour. The `id` is random: the place of the alert about the stopped is always the same. An `unknown` is sent again: better twice than never.
- **The number on the app** is that of all computers of this phone, as the one with the key has heard it within the hour. Its own count goes in when this phone wants its alerts.
- **When the other computer sleeps** the alert waits, for as long as she does, and is tried again every 30 seconds. Nobody can tell a phone that sleeps that the way is closed: the page of settings says it.
- **`why`, two words more:** `silent` nobody with this certificate was reached; `no_slip` the slip is not known there (any more), and the phone brings a new one at its next start. `closed` is the owner's own word: `kovan-app passing off`. With `by` beside it every `why` is that of the other computer.
- **At the computer** `kovan-app devices` says for whom a phone lets it pass on, when last and how to end it, and at the other one by whose way the alerts go. `kovan-app passing off` ends both kinds there: nothing is passed on, and nothing is handed over.
- **What the computer with the key learns:** how many wait at the other one, when, and whether it makes a sound. It cannot open the text: the phone has another key for each computer.

## A phone that listens by itself

For a phone that no push service wakes. It keeps one call open to the person's own computer and hears one digit. Nobody stands in between, and nothing leaves the two devices.

| Call | Answer |
| --- | --- |
| `POST /v2/listen/on` with `listen_key`, signed with the key of the pairing | `listens` is true (`listen.json`). A new key takes the place of the old one. `400 bad_request`: no key of P-256, or the key of the pairing itself |
| `GET /v2/listen?turn=W`, signed with the key that listens | `turn` and `waits`, when the state is no longer the one of `W`, or after 240 seconds with the same `W`. The first call sends no `turn` |
| `POST /v2/listen/off`, signed with the key of the pairing | `listens` is false: the key is gone from the computer |

- **Two keys.** The key of the pairing signs only on an unlocked phone, and that stays so. The other one works while the phone is locked, and so it opens this one door: the first line of its signed text is `kovan-app-listen-1` in place of `kovan-app-v2`, and the computer looks it up for `GET /v2/listen` alone. Neither key can stand in for the other. The random words of the two are kept apart, so whoever holds the one cannot use up those of the other.
- **What it hears.** `waits` is 1 when somebody has waited for ten seconds by a question or at something that only the terminal can answer, by the very rule of an alert, else 0. No number, no name, no folder, no command and no time, and the answer is as long in one state as in the other. When another one begins to wait while somebody waits already, `waits` stays 1 and `turn` is a new one: else a question that stands for hours would cover a permission. When one of several has got her answer, nothing changes. **An agent that has stopped at an error does not make it 1:** one digit cannot say two things, and an agent that fails again and again would cover the question of another one. The app shows the error when it is opened.
- **`turn` is the name of a state**, 16 random bytes, base64url. It is compared and nothing else: it does not count. A new one with `waits` 1 behind another one with 1 says that somebody new waits, and not who or how many; a phone that was not listening meanwhile hears one new `turn`, however many have come and gone. A `turn` that the computer does not know gets the present state at once.
- **Refusals** are those of every signed call. `401 clock` counts for this line alone: the phone takes nothing from it for its other key. `401 unauthorized` means that the listening is over; the phone deletes its key. `503 busy` with `why`: `full`, eight phones listen already, or `late`, KOVAN has not answered, also in the middle of a call that waits: after 30 seconds without a word of KOVAN nobody knows whether the state is still the same; a word that the phone does not know is none. `429 too_often`: more than twenty calls of one phone in a minute.
- **One call for each phone.** A second one ends the first without an answer. A phone that hangs up leaves its place within a second.
- **How it ends:** `off`, `kovan-app revoke --listening ID`, which leaves the pairing as it is, or `kovan-app revoke ID`. A call that is open then hears `401 unauthorized` within a second or two. `kovan-app devices` says since when a phone listens and when it was last heard. The computer cannot know that a phone was paired anew: the old entry stands on the list until the person takes it off, and the phone deletes its old key by itself.
- **It is no sign of life.** Alerts of Apple stop for a phone from which nothing else has come for 14 days, whether it listens or not.
- **It proves nothing and permits nothing.** Whoever holds an unlocked phone's key learns that somebody waits, and nothing that can be used. Somebody in the same network sees that the phone keeps a line to this computer, and roughly when an answer comes.

## Changes

What is not committed yet in the folder in which an agent works. It is read and never written: nothing is staged, reverted or committed from a phone.

| Call | Answer |
| --- | --- |
| `GET /v2/changes?pin&process` | the folder, its branch, what it is compared with, and the files (`changes.json`). No line of any file |
| `GET /v2/change?pin&process&id` | the lines of one file (`change.json`); `409 no_change` when it is not in the list any more |

Both: `409 no_repository`, `409 too_slow`, `503 busy` while the same phone still reads or two others do, and `409` as for `refused.json`. An older host says `404`.

- **Nobody knows whose changes they are.** git knows what differs from the last commit and not who did it, and what she has committed already is not in it. So no page says "her changes".
- **Compared with** `base`, the last commit: everything since then, staged or not, and new files as well. `base` is null when there is no commit yet; then every file is new. `branch` is null when none is checked out. An ignored file is never named, and the inside of a submodule is not looked at.
- **Whose folder:** the one that Claude Code names for herself, and of the repository only what lies below it. An agent of another kind, a folder without git, a repository of another user and the owner's whole home are `no_repository`. So is a folder whose `.git` names a repository somewhere else, unless that one says itself that the folder is its place, as a linked tree and a submodule do; one made with `--separate-git-dir` does not say so.
- **No path comes from a phone.** `id` is made by the host. For a file the host makes its list anew and looks the id up in it. `stamp` is in both answers: another one means that the file has changed in between, and the numbers of its lines with it.
- **Nothing of the project runs.** A repository can bring programs that git starts even when it is only asked what has changed: a watcher, filters, its own way to compare. The host lets git work with settings of its own in an empty folder, so that those of the project and of the owner do not count, and gives it a copy of the index. Only the owner's own list of files to ignore is taken over, as a text. So nothing is locked or written in the project, and the agent's own git beside it does not notice.
- **To know:** a file that a filter turns into another form (Git LFS, `autocrlf`) can stand in the list though its author would call it unchanged.
- **A kind of file that often holds a secret** is named, with `secret` true and without a line: `.env`, `.env.*`, `.netrc`, `.npmrc`, `.pypirc`, `.pgpass`, `.htpasswd`, `.git-credentials`, `*.pem`, `*.key`, `*.p8`, `*.p12`, `*.ppk`, `*.jks`, `*.keystore`, `*.kdbx`, `id_*` and `credentials*`, in any folder and in small or capital letters. It is no lock, since the terminal shows such a file; it keeps a secret off the glass when somebody only scrolls.
- **Lines** are data and stand there as in a question: a control sign or a mark that turns the writing is written out, and then `altered` is true; `look_alikes` names words of the new lines that read as something else. `crlf` says once that every line shown ends as on Windows; when only some do, the sign stands behind those. A link shows where it leads and is not followed. A `binary` file has no lines.
- **Limits:** 300 files, and `more` is true when there are others; of one file 2,000 lines, 2,000 letters of each and 256 KB in all, and `cut` is true. All of git's work has 10 seconds. `too_slow` is also the word when there is a repository and git cannot come to an end with it, as in a clone that has only a part.

## The same project on two computers

A person can have one project on two computers, with an agent in each, and nobody sees it until git refuses. The phone is the one place that knows both, so it can say so. It holds nobody back.

`reach.project` in `GET /v2/agents` is `{"same", "branch", "open"}` or null (`agents.json`). It is about the folder that Claude Code names for herself, as with `/v2/changes`.

- **`same`** is a word made out of the address of the project's remote: `origin`, else the only one there is. Equal words mean the same project. It is the first 16 bytes, base64url without `=`, of SHA-256 over `kovan-app-project-1`, a line end and `host/path`. User, password, port, query, slashes around the path and a `.git` at its end are taken away, and all is in small letters. A short name of the owner's (`insteadOf`) counts as what it stands for.
- **The address never leaves the computer**, not to a phone, not into a log and not into a file. The word is no secret: whoever knows the address can make it too.
- **`branch`** is null when none is checked out. **`open`** is true when a file that git knows differs from the last commit; new files are not looked for. It is null when git was not done in time.
- **Null, or no such field from an older host, means that nobody can tell**: no repository, no remote, several and none named `origin`, a remote that is a folder, or not looked at yet. The phone says nothing then, and it never says that nobody else works on a project.
- **No reading waits for git.** The host looks beside it, one folder at a time, at most 5 seconds each and every 30 seconds, or every ten minutes where git itself had to work for longer than one, two times in a row; a busy computer does not count. What it saw of the files more than 90 seconds ago it calls null. When no phone has asked for two minutes it looks no more. git runs as for the changes: nothing of the project is started, locked or written.
- **On the phone** the words of the computers that are not open come with the reading that it does every 30 seconds anyway, and stand in its memory alone.
- **What it misses:** a computer that is off, another agent than Claude Code, a fork, and a host that one of the two writes by a name of its own from its ssh settings. A server that tells large letters from small ones in a path would be taken for one project.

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
- **Life.** The phone sends a ping at least every 7 seconds. After 15 seconds without a sign the computer ends the terminal. A phone taken off the list loses it within 2 seconds. A close without `end` means that the line broke: a new terminal begins with the present picture. The computer closes so by itself, with 1001, when it could not look at the pane for a moment, because it is busy or tmux stands still: nobody has ended, and a phone comes again.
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
