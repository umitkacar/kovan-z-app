# Keep the server running on a Mac

`kovan-app serve` must run on the Mac while the phone is used. This page gives the commands. Nothing here installs a login item or a background service: start it yourself, in a terminal window you keep open.

## Once

- KOVAN installed and a KOVAN server running (for example `kovan start --detach main`).
- Python 3.11 or newer built with OpenSSL, for example Homebrew's `/opt/homebrew/bin/python3`. macOS's `/usr/bin/python3` (3.9, LibreSSL) is refused by the launcher.
- Tailscale on the Mac and on the phone, signed in to the same tailnet. `serve` listens on the Mac's Tailscale address by default; use `--host <LAN address>` only on a network you trust.
- If your tailnet has access rules (ACLs or grants), they must let the phone reach the Mac on the `serve` port (8765 unless you pass `--port`). Otherwise the phone times out while the Mac sees nothing. Allow the port, or run `serve --host <LAN address>` with the phone on the same Wi-Fi.
- A clone of this repository, for example in `~/kovan-app`.

## Start

Open a terminal window for the server and leave it open:

```sh
caffeinate -is /opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app serve
```

- `caffeinate -is` keeps the Mac from sleeping while the server runs (a sleeping Mac cannot answer the phone). Closing the window or Ctrl-C stops both.
- KOVAN's default server is used. Add `-L NAME` or `-S /path/to/socket` for another one, and `--kovan /absolute/path/to/kovan` if `kovan` is not on `PATH`.
- The first line names the address and the certificate SHA-256. The certificate and the paired phones are kept in `~/.local/state/kovan-app/` (0700), so a restart keeps every pairing.

## Pair a phone

In a second terminal window:

```sh
/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app pair
```

Scan the QR with the KOVAN app. When the phone asks, the window shows the phone's name and 6 digits: answer `y` only if the phone shows the same digits. The code is valid for 5 minutes and for one phone.

## Look after it

| Task | Command |
| --- | --- |
| List paired phones | `kovan-app devices` |
| Unpair a phone (its next request is refused) | `kovan-app revoke DEVICE_ID` |
| After a Mac restart | run the Start command again; phones stay paired |
| The phone says the server is unreachable | is the Start window still open, is the Mac awake, is Tailscale on (both sides)? Do the tailnet's access rules allow the phone to the `serve` port? |
| The phone says the certificate changed | the state folder was replaced: pair the phone again |

## Optional: start at login

Starting the server at login with a LaunchAgent is possible, but it is a standing change to the Mac: decide it on purpose. A LaunchAgent would run the same Start command (`/usr/bin/caffeinate -is /opt/homebrew/bin/python3 <clone>/server/kovan-app serve`) with `RunAtLoad` and `KeepAlive`, and write its output to a log file. Pairing still needs a person at a terminal.
