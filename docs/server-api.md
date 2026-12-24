# Server API (version 1)

This page is about version 1, which only reads. The live terminal and typing are [version 2](contract-v2.md).

Run it from a clone (there is no installed `kovan-app` command): `/opt/homebrew/bin/python3 server/kovan-app serve -L kovan` (Tailscale address by default, or `--host` with a LAN address; `-L NAME` or `-S SOCKET` picks the KOVAN server: use the one that lists your sessions, `kovan` for sessions made by a plain `kovan start`), then `/opt/homebrew/bin/python3 server/kovan-app pair` in another terminal and scan the QR. `server/kovan-app devices` and `server/kovan-app revoke ID` manage phones. `--state-dir DIR` goes before the subcommand. Python 3.11+ built with OpenSSL (not macOS's `/usr/bin/python3`, which is 3.9 with LibreSSL: the launcher refuses it; use for example `/opt/homebrew/bin/python3 server/kovan-app ...`) and the system `openssl`; no other dependency.

`kovan-app serve` runs on the computer where KOVAN runs. It serves KOVAN's own JSON to paired phones over HTTPS. Version 1 only reads: it runs a fixed set of `kovan` commands with fixed arguments and never sends keys to a pane.

## Transport and trust

- HTTPS on a private address only: Tailscale (100.64.0.0/10), LAN (10/8, 172.16/12, 192.168/16) or loopback. A public address is refused at start.
- The certificate is self-signed (P-256, named curve: Apple's TLS refuses explicit curve parameters), made at first start, and **pinned** by the phone: the pairing QR carries the SHA-256 of the certificate (DER bytes, lowercase hex). The phone must refuse any other certificate, even one a system CA would trust.
- Every `GET` needs `Authorization: Bearer <token>`. A missing, unknown or revoked token gets `401`. `POST` exists only for `/v1/pair`; a `POST` to another path gets `404` without a token check.

## Pairing

`kovan-app pair` prints a QR code (or writes it as a PNG with `--png FILE`); it does not print the link as text. The QR encodes:

```
kovan://pair?v=1&host=100.64.0.7&port=8765&fp=<64 hex>&code=<43 base64url>&name=<computer name>
```

| Field | Meaning |
| --- | --- |
| `v` | Pairing format, `1`. Refuse anything else. |
| `host`, `port` | Where `serve` listens. |
| `fp` | SHA-256 of the server certificate (DER), 64 lowercase hex characters. Pin it. |
| `code` | One-time pairing code, 32 random bytes in base64url (43 characters). Valid for 5 minutes and for one phone. |
| `name` | Display name of the computer (URL-encoded). |

Nobody is paired silently: `kovan-app pair` stays open and, when a phone claims the code, shows the phone's name and a 6-digit code (`Check that the phone shows 482 913.`) and asks the person at the computer `Allow "<device name>" to pair with this computer? [y/N]`. It refuses to run without a terminal.

The phone, over the pinned connection:

1. Claims the code:

   ```
   POST /v1/pair
   Content-Type: application/json

   {"code": "<code from the QR>", "device_name": "My iPhone"}
   ```

   `202 {"version": 1, "status": "waiting", "claim": "<43 base64url>", "confirm_code": "<6 digits>"}`. The code is now bound to this phone; another phone presenting it is refused. Show "Confirm on your computer" and the 6-digit `confirm_code` large (for example `482 913`): the computer shows the same digits, and the person allows the phone only when both match.
2. Polls about once a second with the claim (no `device_name` needed):

   ```
   POST /v1/pair
   {"code": "<code>", "claim": "<claim>"}
   ```

   - `202 {"version": 1, "status": "waiting"}`: the person has not answered yet.
   - `200 {"version": 1, "device_id": "<16 hex>", "token": "<43 base64url>", "server_name": "<name>"}`: allowed. Store `token` in the Keychain (`kSecAttrAccessibleWhenUnlockedThisDeviceOnly`) with `host`, `port` and `fp`. The code is used up.
   - `403 {"version": 1, "error": "pairing_refused"}`: refused, expired, or claimed by another phone. Stop and ask for a new QR.

A code lives 5 minutes. After 5 refused pairing requests every pending code is cancelled; run `kovan-app pair` again.

## Envelope

Every `200` answer of a read endpoint is:

```json
{"version": 1, "captured_ms": 1797766815000, "data": <KOVAN's JSON, unchanged>}
```

Errors are `{"version": 1, "error": "<code>"}`, plus `"detail": "<short reason>"` on `400` and `502` only:

| Status | `error` | When |
| --- | --- | --- |
| 400 | `bad_request` | A parameter fails validation. |
| 401 | `unauthorized` | No token, unknown token or revoked device. |
| 404 | `not_found` | Unknown path. |
| 403 | `pairing_refused` | `POST /v1/pair` refused: wrong, expired, used or claimed code, or the person said no. |
| 502 | `kovan_failed` | KOVAN exited with an error (for example, no server running). `detail` is always `KOVAN is not available`; KOVAN's own message is printed on the computer only. |

## Read endpoints (GET, token required)

| Path | KOVAN command | `data` |
| --- | --- | --- |
| `/v1/health` | `kovan --version` | `{"server_name", "kovan_version", "api": 1}` |
| `/v1/sessions` | `kovan [-L/-S] inbox --all --json` for the session names, then `kovan [-L/-S] -t NAME list` per session | array of `{session, id, panes: [Pane], unavailable}`; `error` (string) when `unavailable` is true: always `KOVAN could not list this session`; KOVAN's own message is printed on the computer only. Pane = KOVAN's `list` object (docs/json-api.md, `list`). |
| `/v1/inbox` | `kovan [-L/-S] inbox --all --json` | Report `{captured_ms, items, complete, working, idle, unknown, errors, ...}`. A partial report (`complete: false`) is still `200`. |
| `/v1/preview?session=S&pane=%25N&lines=40` | `kovan [-L/-S] -t S preview %N --json --lines 40` | `{version, pane, lines, truncated}`. `session` is a name as `/v1/sessions` gives it, URL-encoded, `pane` is `%` + digits (URL-encode `%` as `%25`), `lines` 1-500 (default 40). |
| `/v1/projects` | none: KOVAN has no verb that lists Flow projects, so the server reads KOVAN's Flow ledger (`$XDG_STATE_HOME/kovan/flow-v1.json` or `~/.local/state/kovan/flow-v1.json`) read only, without a lock (KOVAN replaces it atomically) | sorted array of project names (strings) from the ledger's workers and jobs; `[]` when there is no ledger yet |
| `/v1/flow?project=P` | `kovan [-L/-S] flow P status` | Flow Report `{project, workers, jobs}` |

Pane `state` values: `working`, `blocked`, `idle`, `done`, `down`, `unknown`. Treat unknown values as `unknown`. Ignore unknown fields: KOVAN is a pre-release and adds fields.

## Contract vectors

`tests/contract/*.json` are example requests and replies for every exchange above: `qr.json` (the QR text and its fields), `pair-claim`, `pair-waiting`, `pair-paired`, `pair-refused`, one file per read endpoint and the `401`, `400`, `404` and `502` errors. Each reply vector has `status` and `body`. The server's tests check that every live reply has every member of its vector with the same JSON type (`null` in a vector matches anything) and that error bodies are exactly the vector's; the iOS tests decode the same files. **A wire change edits the vectors first.** Values in the vectors are examples (times, ids and tokens differ at run time).

## Devices

`kovan-app devices` lists paired phones (id, name, paired, last seen). `kovan-app revoke DEVICE_ID` removes one; its next request gets `401`. Only the SHA-256 of each token is stored, in a `0600` file inside a `0700` state directory.
