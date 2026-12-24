# KOVAN App API contract, version 1

The wire format is pinned by `docs/server-api.md` and the example requests and replies in `tests/contract/*.json` (both arrive with the server, PR #2). When this page and those files differ, the files win; a wire change edits the vectors first.

The contract between the computer side (`kovan-app serve`, in `server/`) and the phone app (`ios/`). The server reads only KOVAN's own JSON and passes it on. The shapes inside `data` are KOVAN's, defined in KOVAN's `docs/json-api.md`. This file defines what the server adds: transport, pairing, authentication, the envelope, the endpoints and the errors.

Version 1 is read only. No endpoint types into a pane, starts a session or changes KOVAN's state.

## Transport

- **HTTPS only.** By default the server listens on this computer's Tailscale address (100.64.0.0/10).
  - Without Tailscale, `--host` must name a private IPv4 address: loopback, 10/8, 172.16/12 or 192.168/16. `--host lan` is the one of the network now.
  - More than one `--host` is good: `--host lan --host <Tailscale address>` answers a phone at home and outside, with one memory behind both. When the router gives the computer another address, that door follows, but only behind the same router: in a strange network no port opens by itself.
  - A public or wildcard address (0.0.0.0) is refused.
  - Prefer Tailscale: every device on a LAN can reach the pairing endpoint.
- **The certificate is self-signed**, created once with the system `openssl` (EC P-256 named curve, valid 3650 days). The server needs Python 3.11+ built with OpenSSL; the launcher refuses another Python, such as macOS `/usr/bin/python3`.
  - The key and certificate are mode 0600 in the private state directory (mode 0700). The key never leaves the computer.
  - The phone pins the certificate's SHA-256 fingerprint from the pairing link and accepts no other certificate.
  - A new certificate means pairing again: the phone never accepts a changed fingerprint on its own.
- The server writes no request log.

## Pairing

`kovan-app pair` shows a QR code in the terminal (or writes it to an image with `--png FILE`) and waits for the person at the computer. It does not print the link as text. The QR encodes:

```
kovan://pair?v=1&host=<address>&port=<port>&fp=<sha256 hex>&code=<code>&name=<computer name>
```

| Field | Meaning |
| --- | --- |
| `v` | Pairing link version, `1`. |
| `host`, `port` | Where the phone connects. |
| `fp` | SHA-256 of the server certificate (DER), lowercase hex. |
| `code` | One-time code: 32 random bytes, base64url. It is valid for 5 minutes and for one phone. |
| `name` | The computer's name as shown in the app (up to 64 characters). |

The exchange (`POST /v1/pair`, JSON body, at most 4096 bytes):

1. The phone sends `{"code": C, "device_name": N}`. The server binds the code to this phone and answers `202 {"version":1,"status":"waiting","claim":K,"confirm_code":"NNNNNN"}`. `confirm_code` is a random 6-digit number, sent only in this first reply. The phone shows it.
2. On the computer, `kovan-app pair` shows the same 6 digits (`Check that the phone shows NNN NNN.`) and asks `Allow "N" to pair with this computer? [y/N]`. The person checks that the phone in their hand shows the same digits. Nobody is paired without this answer.
3. The phone polls with `{"code": C, "claim": K}` (a `device_name` sent again is ignored).
   - While the person has not answered, the reply is `202 {"version":1,"status":"waiting"}`.
   - After "y": `200 {"version":1,"device_id":D,"token":T,"server_name":S}`.
   - After "N", or when the code expired: `403 {"version":1,"error":"pairing_refused"}`.

Rules the server enforces:
- A wrong code waits 0.5 s before the `403` and cancels nothing: a code has 256 random bits. 5 wrong claims for a code that is known cancel all open codes.
- The device name is cut to 64 printable characters before it is stored or shown.
- The token is 32 random bytes, base64url. The computer stores only its SHA-256 per device, so a copied devices file gives no tokens.
- Tokens do not expire; they end when revoked.

`kovan-app devices` lists paired phones (id, name, paired, last seen). `kovan-app revoke DEVICE_ID` ends a token at once.

The phone keeps the token in the iOS Keychain (`kSecAttrAccessibleWhenUnlockedThisDeviceOnly`): readable only while the phone is unlocked, never synced or restored to another device.

## Authentication

Every `GET` carries `Authorization: Bearer <token>`. A missing, unknown or revoked token returns `401 {"version":1,"error":"unauthorized"}`.

## Envelope

Every successful `GET` returns:

```json
{"version": 1, "captured_ms": 1766000000000, "data": <KOVAN's JSON>}
```

- `version`: this contract's version, `1`. The app refuses a response whose `version` it does not know and shows "Unexpected reply" with the version it got. It never guesses.
- `captured_ms`: when the server answered, in Unix epoch milliseconds (KOVAN's convention).
- `addresses` (only when there is one that a phone can use): where this computer answers now, `[{"host": "192.168.0.20", "port": 8765}, ...]`, in this version and in version 2. The certificate is the same at each. An answer without it says nothing about addresses.
- `data`: KOVAN's output. Its shape is KOVAN's for that command, including KOVAN's own `version`/`schema` fields where present.

## Endpoints

Each endpoint runs fixed `kovan` read commands with argument lists (no shell), on the KOVAN server chosen at `kovan-app serve` start (`-L NAME` or `-S PATH`). The phone cannot change the server. Parameters are checked before KOVAN runs. A bad parameter returns `400` and nothing runs.

Limits:
- Each `kovan` command gets 15 seconds. `/v1/sessions` runs one command plus one per session, so it can take longer in total.
- A command's output over 8 MiB is refused after the command finished (`502`).
- `/v1/health` does not check `kovan --version`'s exit status or size; when it prints nothing, `kovan_version` is `"unknown"`.
- The app gives up on a request after 6 seconds without data, or after 12 seconds in total.

| Endpoint | KOVAN command(s) | `data` |
| --- | --- | --- |
| `GET /v1/health` | `kovan --version` | `{"server_name", "kovan_version", "api"}` |
| `GET /v1/sessions` | `kovan inbox --all --json` for session names, then `kovan -t NAME list` per session | array of `{"session", "id", "panes": [Pane...], "unavailable": bool, "error"?}` |
| `GET /v1/inbox` | `kovan inbox --all --json` | one KOVAN Report. KOVAN's exit 1 (a partial report) is passed on as data, not as an error. |
| `GET /v1/preview?session=S&pane=%25N&lines=N` | `kovan -t S preview %N --json --lines N` | KOVAN preview object (`version` 1). `S` is a session's name as `/v1/sessions` gives it, any letters and blanks, at most 256; `pane` is `%` + 1-9 ASCII digits, sent URL-encoded as `%25N` (a literal `%10` would decode to another byte); `lines` is 1-500, default 40. |
| `GET /v1/projects` | none: reads KOVAN's Flow ledger (`flow-v1.json`) without writing or locking it | array of project names; empty when there is no ledger. |
| `GET /v1/flow?project=P` | `kovan flow P status` | KOVAN Flow Report. `P` follows KOVAN's name rule. |

KOVAN's name rule, for a project: 1-48 characters of ASCII letters, digits, `_` and `-`, not starting with `-`.

## Errors

Errors are JSON: `{"version": 1, "error": "<code>", "detail"?: "<short reason>"}`. `detail` is present only on `400` and `502`; the `401`, `403` and `404` bodies have none. The detail never contains KOVAN's stderr.

| HTTP | `error` | When |
| --- | --- | --- |
| 202 | (not an error) `status: waiting` | Pairing waits for the person at the computer. |
| 400 | `bad_request` | Body size, body not JSON or not an object, or a parameter out of range; nothing ran. |
| 401 | `unauthorized` | Missing, unknown or revoked token. |
| 403 | `pairing_refused` | Wrong, used or expired code; refused at the computer; too many wrong codes. |
| 404 | `not_found` | Unknown endpoint. A `POST` to any path but `/v1/pair` gets it without a token; an unknown `GET` path is checked after the token (`401` first). |
| 502 | `kovan_failed` | KOVAN is not available, failed, or printed output that is not JSON. |

## What the app relies on

- **Polling.** The app polls `/v1/sessions` and `/v1/inbox` together every 3 seconds, only in the foreground. Pull to refresh on the Sessions or Inbox screen sends both requests at once.
- **When the computer cannot be reached.** The app shows a "Computer unreachable" banner above the last data with the time, on the phone's clock, of the last good reading. Old data is never shown without that banner.
- **Screen text is sensitive.** Previews can hold paths, tokens or customer data. In version 1 the app keeps screen data in memory only. The one thing it writes besides the Keychain token is the last chosen Flow project name, in the app's preferences; unpairing does not clear it. Any future on-disk cache must use Data Protection "complete", be excluded from backups, and be wiped on unpair, on a `401` and on revoke. The app blurs its screen whenever it is not the active app, so the app switcher shows no pane text.
- **State.** Branch on KOVAN's `state`, never on `detail`: `detail`'s wording can change between KOVAN releases.
- **Text.** Every text field is data, never markup.

## Versioning

- A change that removes or renames a field, endpoint or error code is version 2. Both sides refuse a version they do not know.
- Adding an optional field or an endpoint stays version 1, and clients ignore unknown fields.
- KOVAN's own `version`/`schema` fields inside `data` follow KOVAN's rules.

## Not in version 1

Typing into a pane, answering prompts, approving actions, starting sessions, push notifications, a relay, several computers at once. Each needs its own design and contract version.
