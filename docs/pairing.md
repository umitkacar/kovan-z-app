# Pairing a phone with your computer

In a hurry? [Start](start.md) has the four steps, [Troubleshooting](troubleshooting.md) every message. This page explains how pairing works.

Hive-Z, the phone app for KOVAN (Kovan-Z in Turkish), shows your KOVAN sessions, inbox and live terminals on an iPhone, and types into them when you allow it. Pairing takes about a minute and is done once per phone. A phone that was paired before typing came only watches: pair it once more to type.

## Before you start

- KOVAN is installed and has a session running on the computer, for example `kovan start --detach main`, which uses KOVAN's server named `kovan`.
- A clone of this repository, for example in `~/kovan-app`. The commands below run its launcher with the full path; there is no installed `kovan-app` command.
- Python 3.11 or later, built with OpenSSL (for example from Homebrew). macOS `/usr/bin/python3` is not enough, and the launcher says so.
- Best: the computer and the phone are both on your Tailscale network. Without Tailscale, both must be on the same private network, and you start the server with `--host` and the computer's LAN address.

## Steps

1. **On the computer, start the server** and leave it running:

   ```sh
   /opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app serve -L kovan
   ```

   It prints the address it serves and the certificate's SHA-256 fingerprint. `-L NAME` or `-S PATH` chooses which KOVAN server the phone may read; use the one that lists your sessions (`kovan -L kovan inbox --all --json` shows them). Without `-L` or `-S` the server reads tmux's default server, and the phone pairs but shows no sessions.

2. **In a second terminal, show a pairing code:**

   ```sh
   /opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app pair
   ```

   A QR code appears. It is valid once, for 5 minutes. It needs a window of about 61 by 32 characters; if it does not fit, enlarge the window or use `pair --png FILE` and open the image (keep it private). `pair` does not check that the server answers: the window from step 1 must still be open.

3. **On the phone, open Hive-Z, tap Scan pairing code and scan the QR code.** (A pairing link pasted into the app's text field works too.) The phone shows whose code it is, with the name and the address; tap **Pair**. Then it shows a 6-digit code, and the computer shows:

   ```
   A phone asks to pair: "<phone name>". Check that the phone shows 123 456.
   Allow "<phone name>" to read and type? [y/N]
   ```

   If the digits on both screens match and the name is your phone, answer `y`. The app opens your sessions.

Nobody can pair by a QR code without that answer at the computer, and the matching digits show it is your phone that asks. A photo of the QR code alone is not enough.

## When another computer brings the phone

A computer that your phone is paired with can bring it to a second one: [how to do it](start.md#a-second-computer-without-a-code). Nobody answers `y` there. In its place stands that the first computer can run any command on the second already, since it enters it by SSH with your account, that you have written its name into a file, and that the phone asks for your face or passcode.

The second computer gives out a code of its own for that, which works once, for 90 seconds, and only for a phone with a key. The phone then pairs with it directly and keeps its certificate, as always. It shows the beginning of the certificate's fingerprint, and `kovan-app devices` on the second computer shows the same signs: a help and no proof.

What nothing stops: a first computer in wrong hands can name a computer of its own as the second. Whoever cannot be sure of the first scans the QR code.

## Managing phones

```sh
/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app devices            # paired phones: id, name, when paired, last seen
/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app revoke DEVICE_ID   # that phone loses access at once
```

On the phone, Settings, then Unpair, forgets the computer and deletes what the phone needs to reach it.

## When something goes wrong

| You see | Why | Do |
| --- | --- | --- |
| `no Tailscale address found` | Tailscale is off on the computer. | Start Tailscale, or add `--host lan` for your own network. |
| `only a private IPv4 address ... is allowed` | `--host` named a public or wildcard address. | Use the Tailscale or LAN address. |
| The app says the code expired or was refused | More than 5 minutes passed, someone answered `N`, or the code was already used. | Run `pair` again. |
| Paired, but no sessions | `serve` reads another KOVAN server than your sessions. | Restart `serve` with the `-L`/`-S` that lists them. |
| The phone waits and never connects | `serve` is not running; `pair` showed the address it saved last time. | Start `serve`, then run `pair` again. |
| "Computer unreachable" in the app | The server stopped, the computer sleeps, or the phone left the network. | Start `serve` again, or reconnect Tailscale. The app keeps the last data on screen under a banner with the time (phone clock) of the last good reading. |
| The app refuses the computer's certificate | The server's certificate was made again (its state folder was removed). | Unpair on the phone and pair again. The app never accepts a changed certificate on its own. |

## What is kept where

- **The computer** keeps its certificate key and a list of paired phones in its state folder (mode 0700). For each phone it stores only a hash of the token.
- **The phone** keeps its token in the iOS Keychain (readable only while unlocked, this device only, never synced). Screen data stays in memory only, and the app blurs its screen in the app switcher. One exception: the Flow screen remembers the last chosen project name in the app's preferences; unpairing does not clear it.

The API behind the app is described in [contract.md](contract.md).
