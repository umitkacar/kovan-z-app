# Pairing a phone with your computer

The KOVAN app shows your KOVAN sessions, inbox, pane previews and Flow on an iPhone. It reads only; it never types into a terminal. Pairing takes about a minute and is done once per phone.

## Before you start

- KOVAN is installed and running on the computer (`kovan --version` works).
- Python 3.11 or later, built with OpenSSL (for example from Homebrew). macOS `/usr/bin/python3` is not enough, and the launcher says so.
- Best: the computer and the phone are both on your Tailscale network. Without Tailscale, both must be on the same private network, and you start the server with `--host` and the computer's LAN address.

## Steps

1. **On the computer, start the server** and leave it running:

   ```sh
   kovan-app serve
   ```

   It prints the address it serves and the certificate's SHA-256 fingerprint. Add `--server NAME` or `--socket PATH` to choose which KOVAN server the phone may read.

2. **In a second terminal, show a pairing code:**

   ```sh
   kovan-app pair
   ```

   A QR code appears. It is valid once, for 5 minutes.

3. **On the phone, open the KOVAN app, tap Pair and scan the QR code.** The phone shows a 6-digit code, and the computer shows:

   ```
   A phone asks to pair: "<phone name>". Check that the phone shows 123 456.
   Allow "<phone name>" to pair with this computer? [y/N]
   ```

   If the digits on both screens match and the name is your phone, answer `y`. The app opens your sessions.

Nobody can pair without that answer at the computer, and the matching digits show it is your phone that asks. A photo of the QR code alone is not enough.

## Managing phones

```sh
kovan-app devices          # paired phones: id, name, when paired, last seen
kovan-app revoke DEVICE_ID # that phone loses access at once
```

On the phone, Settings, then Unpair, forgets the computer and deletes its token.

## When something goes wrong

| You see | Why | Do |
| --- | --- | --- |
| `no Tailscale address found` | Tailscale is off on the computer. | Start Tailscale, or pass `--host` with the computer's LAN address. |
| `only a private IPv4 address ... is allowed` | `--host` named a public or wildcard address. | Use the Tailscale or LAN address. |
| The app says the code expired or was refused | More than 5 minutes passed, someone answered `N`, or the code was already used. | Run `kovan-app pair` again. |
| "Mac unreachable" in the app | The server stopped, the computer sleeps, or the phone left the network. | Start `kovan-app serve` again, or reconnect Tailscale. The app shows the last data dimmed with its age. |
| The app refuses the computer's certificate | The server's certificate was made again (its state folder was removed). | Unpair on the phone and pair again. The app never accepts a changed certificate on its own. |

## What is kept where

- **The computer** keeps its certificate key and a list of paired phones in its state folder (mode 0700). For each phone it stores only a hash of the token.
- **The phone** keeps its token in the iOS Keychain (readable only while unlocked, this device only, never synced). Screen data stays in memory only; the app writes none of it to disk, and it blurs its screen in the app switcher.

The API behind the app is described in [contract.md](contract.md).
