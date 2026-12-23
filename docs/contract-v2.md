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

## Who is meant

`pin` names the pane and `process` the program in it, both texts of the computer that the phone sends back unread. A pane outlives its agents, so every call that types carries both. If they do not hold any more, nothing is typed: `409 agent_ended` or `409 changed`.

## Calls

| Call | Answer |
| --- | --- |
| `GET /v2/agents` | the sessions of version 1, each pane with `reach`, and the inbox (`agents.json`) |
| `GET /v2/terminal?pin&process` | a WebSocket, see below |
| `GET /v2/talk?pin&process`, with `after` a cursor or `before` an item | a page of the talk, oldest first (`talk.json`); `409 changed` when it is another talk now, `409 no_talk` when none is hers for certain |
| `POST /v2/say` | `sent`, or `unknown` when the computer stopped between the id and the key (`say.json`). `409 not_ready` with `why`; `400 bad_text`. The same id never types twice |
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

## A question

Claude Code asks before she does something that needs a permission. She tells it to a hook at the same moment as she shows it at the computer (`kovan-app hook`, which the owner of the computer adds to her settings; without it there is no `question`, and `screen` has the last lines). Whoever answers first counts. The answer goes to her as her hook's word, never as a key.

- **Only the hook makes a question.** Nothing on the screen can look like one. The hook belongs to the very process in the pane, else there is no question.
- **`hash` names this one question**, not its words: the same command asked again has another hash.
- **`command` is all of it:** what would run, or the file with the change. It is text for a person: line ends stay, a control sign or a mark that turns the direction of writing is written out as `\u202e`, and then `command_altered` is true. Longer than 8,192 letters it is cut, and `command_cut` is true. In both cases no choice allows, so the computer refuses it as well.
- **`choices`** are for this one time. An answer for ever, which the computer may offer, is never among them. `answerable: false` means that only the terminal can answer.
- `source` is `hook`. A question that was only read from a screen would say `screen`, and `answerable` false: its hash would name words.
- `tool` is her name for what she wants to use, `title` is a text of the computer, `since_ms` is when she asked. **`detail` is what she says herself** about her command. She can say "Run the tests" over any command, so it is never the head of a card.
- **An answer** older than 2 seconds when it arrives is not given: `409 question_changed`. So is one for a question that somebody answered, that she took back, or that ran out of time. `by` says `desk` or `phone` when that is known.
- **Once.** The id is on the disk before she hears anything. The same id again gives the stored result, with another `n` or `hash` it is `400`, and `503 busy` while it is on its way. When the host stopped in between it is `unknown`, and it is never given again.

## The terminal

An upgrade to WebSocket, signed like any call with an empty body (`terminal.json`). Only `400` and `401` come before the upgrade, because iOS does not show an app the body of a refused one. Every other refusal is an `end` right after it.

- **Size.** Without `columns` and `rows` the terminal has the size of the pane and follows it. With them: 20 to 500 columns, 5 to 300 rows. Looking never changes the pane.
- **Binary messages** are terminal bytes, both ways, cut anywhere. One from the phone begins with its time, 8 bytes, milliseconds since 1970, big endian, and has at most 65,536 bytes with them. The byte `0x1d` would end KOVAN's view, so the computer drops it.
- **Late keys.** A message that is older than 2 seconds when it arrives is not typed: it could answer something that the person did not see. The terminal ends with `late`. The computer takes the difference of the clocks from the signed opening.
- **The last picture.** When a terminal ends, its last picture stays: the computer leaves out the bytes with which KOVAN's view would wipe it.
- **Looking again.** Behind `seen: true` the phone still shows an old picture. It types nothing until `present` has come and that many bytes are drawn. The computer does not type a key from before the present picture either: the terminal ends with `late`.
- **Text messages** are JSON with `t`. From the phone: `size`, `seen` (whether somebody looks), `drawn` (all bytes drawn since the start). From the computer: `open` once, before the first byte, with the size of the pane; `present` once for each `seen: true`, when the picture of now is complete: `bytes` is where it ends, counted from the start; `pane` when that size changes; `end` with `why`, then it closes. An unknown `t` is ignored.
- **Flow.** The computer stops reading at 262,144 bytes that the phone has not drawn.
- **Life.** The phone sends a ping every 5 seconds. After 15 seconds without a sign the computer ends the terminal. A phone taken off the list loses it within 2 seconds. A close without `end` means that the line broke: a new terminal begins with the present picture.
- A phone has at most four terminals: then `refused`, `too_many`.
