# Keep the server running on a Mac

First time here? Begin with [Start](start.md). This page has the details for every day.

`kovan-app serve` must run on the Mac while the phone is used. This page gives the commands. Nothing here installs a login item or a background service: start it yourself, in a terminal window you keep open.

## Once

- KOVAN installed and a KOVAN session running, for example `kovan start --detach main`. Without `-L` or `-S`, `kovan start` puts the session on KOVAN's dedicated server named `kovan`, so check it there: `kovan -L kovan -t main list` must print JSON. (A plain `kovan list` outside tmux asks a different server and can fail.)
- Python 3.11 or newer built with OpenSSL, for example Homebrew's `/opt/homebrew/bin/python3`. macOS's `/usr/bin/python3` (3.9, LibreSSL) is refused by the launcher.
- Tailscale on the Mac and on the phone, signed in to the same tailnet. `serve` listens on the Mac's Tailscale address by default; use `--host <LAN address>` only on a network you trust.
- If your tailnet has access rules (ACLs or grants), they must let the phone reach the Mac on the `serve` port (8765 unless you pass `--port`). Otherwise the phone times out while the Mac sees nothing. Allow the port, or run `serve --host <LAN address>` with the phone on the same Wi-Fi.
- A clone of this repository, for example in `~/kovan-app`. There is no installed `kovan-app` command: every command below runs the launcher from the clone with its full path.
- A LAN address can change: the router may give the Mac a new one (DHCP) after a restart or a Wi-Fi rejoin, and a phone learns the new one only from the Mac itself, over an address that still works. So name the Tailscale address as well (`--host lan --host <Tailscale address>`): it does not change. With a LAN address alone, give the Mac a DHCP reservation in the router, or pair again after a change.

## Start

Open a terminal window for the server and leave it open:

```sh
caffeinate -is /opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app serve -L kovan
```

- `caffeinate -is` keeps the Mac from sleeping while the server runs (a sleeping Mac cannot answer the phone). Closing the window or Ctrl-C stops both.
- `-L kovan` is the server `kovan start` used above. The phone sees exactly the server `serve` names: use the same `-L NAME` or `-S /absolute/path/to/socket` as the `kovan` commands that list your sessions. Without `-L` or `-S`, `serve` reads tmux's default server, and the phone pairs but shows no sessions.
- Before you pair, check that this server lists the sessions you expect: `kovan -L kovan inbox --all --json`.
- Add `--kovan /absolute/path/to/kovan` if `kovan` is not on `PATH`.
- To reach the Mac at home and outside, name both addresses: `--host lan --host <Tailscale address>`. `tailscale ip -4` shows the second one.
- `serve` looks at its addresses every 3 seconds and never stops because of them. When the router gives the Mac another address, it follows; a phone that can also reach the Tailscale address learns the new one from there. In a strange network it opens nothing by itself, and says so. It refuses to start when the Mac has none of the addresses you named.
- Only one `serve` runs on a state folder; a second one is refused.
- If the computer's name is too long for the pairing QR (a Turkish letter takes up to six bytes in it), `serve` shortens it at a letter and says so.
- The first line names the address and the certificate SHA-256. Its hint says `kovan-app pair`; run it with the full launcher path as below.
- The certificate and the paired phones are kept in `$XDG_STATE_HOME/kovan-app/` when `XDG_STATE_HOME` is set, otherwise in `~/.local/state/kovan-app/` (0700), so a restart keeps every pairing. Every window must see the same folder: if `XDG_STATE_HOME` differs between them, pass the same `--state-dir DIR` to every command, before the subcommand (`... server/kovan-app --state-dir DIR serve -L kovan`).

## Pair a phone

In a second terminal window:

```sh
/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app pair
```

The QR needs a window of about 61 columns by 32 rows. If it does not fit, enlarge the window, or write it to an image with `pair --png FILE` and open that file; keep the file private and remove it after pairing.

`pair` does not check that the server answers. Keep the Start window open; if the server stopped, start it again first, then run `pair` for a new QR.

Scan the QR with Hive-Z. When the phone asks, the window shows the phone's name and 6 digits: answer `y` only if the phone shows the same digits. The code is valid for 5 minutes and for one phone. Ctrl-C in that window closes the code at once, whether or not the phone has scanned it. The window ends with the ID of the phone this code paired (`revoke` takes that ID).

## Look after it

| Task | Command |
| --- | --- |
| List paired phones | `/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app devices` |
| Unpair a phone (its next request is refused) | `/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app revoke DEVICE_ID` |
| Allow and Deny on the phone, for Claude Code | `/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app hook --print claude` prints a setting; add it to `~/.claude/settings.json` yourself, beside what stands there, and start a new session |
| After a Mac restart | start KOVAN's session, then run the Start command again; phones stay paired |
| The phone is paired but shows no sessions | `serve` reads another server than your sessions: stop it and start it with the same `-L`/`-S` that lists them |
| The phone says the server is unreachable | is the Start window still open, is the Mac awake, is Tailscale on (both sides)? Do the tailnet's access rules allow the phone to the `serve` port? From another computer, `curl -k https://ADDRESS:8765/v1/health` answers `401` when the server is really reachable at that address; a timeout means it is not. |
| `serve` says "is no address of this computer for the moment" | the Mac has left that network, or Tailscale is off. The address opens again by itself when it is back; the other one keeps working |
| `serve` says "another network gives this computer" that address | you are in a strange network, and the port is closed there on purpose. Start `serve` again to answer phones in it too |
| The phone says the certificate changed | the state folder was replaced: pair the phone again |

## Optional: start at login

Starting the server at login with a LaunchAgent is possible, but it is a standing change to the Mac: decide it on purpose. A LaunchAgent would run the same Start command (`/usr/bin/caffeinate -is /opt/homebrew/bin/python3 <clone>/server/kovan-app serve -L kovan`, with an explicit `--state-dir` because a LaunchAgent's environment differs from your terminal's) with `RunAtLoad` and `KeepAlive`, and write its output to a log file. Pairing still needs a person at a terminal.
