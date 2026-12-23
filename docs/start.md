# Start: your agents on your iPhone

[Türkçe](tr/start.md)

About ten minutes, once. After that, opening the app is enough.

**You need**
- a Mac or a Linux computer with KOVAN and an agent running in it: [from zero, line by line](https://github.com/umitkacar/kovan-z/blob/main/docs/from-zero.md);
- Python 3.11 or later on that computer (on a Mac: `brew install python`);
- an iPhone with iOS 17 or later. The app is not in the App Store yet: [put it on your phone](develop.md#put-the-app-on-a-phone) from a Mac with Xcode;
- both on the same Wi-Fi, or both on [Tailscale](https://tailscale.com). Tailscale also works away from home.

## Let your agent do the computer's part

Paste this into Claude Code or Codex:

```text
Set up the computer's side of Hive-Z for me. First read
https://raw.githubusercontent.com/umitkacar/kovan-z-app/main/docs/start.md
and do steps 1 and 2.

- KOVAN has to be there first. Is it missing? Then read
  https://raw.githubusercontent.com/umitkacar/kovan-z/main/docs/from-zero.md
- Show me each command, and what it changes, before you run it.
- Look at what is there already and install only what is missing.
- I run everything with sudo myself: give me the command, then wait.
- Change no file in ~/.claude without showing me the change first.
- "kovan-app serve" has to keep running in a window of its own. Tell me
  the line, and I start it there.
- Leave "kovan-app pair" to me: it shows a code, and I compare six
  digits and answer y. Never print or keep that code.
- Switch no protection off: no permission mode, no firewall, no
  keychain. If a step seems to need that, stop and tell me.
- When a step fails, stop and show me the message.
```

## 1. Get the small server

It runs on your computer and answers only your own phones.

```sh
git clone https://github.com/umitkacar/kovan-z-app.git ~/kovan-app
mkdir -p ~/.local/bin
printf '#!/bin/sh\nexec python3 "$HOME/kovan-app/server/kovan-app" "$@"\n' > ~/.local/bin/kovan-app
chmod +x ~/.local/bin/kovan-app
```

`kovan-app --help` must answer. `command not found`? Then your terminal does not know the folder yet. Once: `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc` (on Ubuntu `~/.bashrc`), then a new terminal window.

## 2. Start it

```sh
kovan-app serve -L kovan
```

It says `kovan not found`? The KOVAN installer leaves your PATH alone. Tell your shell once where it put `kovan`, then open a new window: `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc`. Or name the program: `kovan-app serve -L kovan --kovan ~/.local/bin/kovan` (the installer printed the path at its end).

Leave this window open. On a Mac, `caffeinate -is` in front keeps the computer awake: `caffeinate -is kovan-app serve -L kovan`.

No Tailscale? Then at home only: `kovan-app serve -L kovan --host lan`.

## 3. Show the code

In a second window:

```sh
kovan-app pair
```

## 4. Scan it

Open Hive-Z on the iPhone, tap **Scan pairing code**, and allow the camera and the local network. Both screens show the same six digits. The computer asks whether this phone may read and type: answer `y`.

**That is all.** Your agents appear as bees. While the app is open, the queen calls when one of them needs you. Tap a bee to look into her terminal.

## Allow and Deny on the phone

Claude Code can hand its questions to your phone. It needs one setting for that, and you add it yourself:

```sh
kovan-app hook --print claude
```

This prints a few lines and changes nothing. Put them into `~/.claude/settings.json` on the computer, beside what stands there. If the file has a `hooks` part already, add only the inner part, `PermissionRequest`. Sessions of Claude Code that you start after that show **Allow** and **Deny** on the phone. The question stands at the computer too, and the first answer counts.

Without this setting you answer in the terminal, also from the phone.

## Send a photo or a file

In the talk with an agent, tap the paper clip beside the field, choose up to four photos, PDFs or text files, and write one sentence to go with them. The phone takes the place, the time and the camera out of a photo; a PDF goes as it is.

The agent reads what you send. Send only files whose origin you know: a PDF, and even a picture that somebody sent you, can hold written orders for the agent. [What stays on your computer](privacy.md)

## At home and outside

At home the phone talks to your computer directly, over your Wi-Fi. Outside it goes through [Tailscale](https://tailscale.com), your own private network: keep it on, on the phone and on the computer. Hive-Z changes from one to the other by itself, and you pair only once. For both ways, start the server with both addresses; `tailscale ip -4` shows the second one:

```sh
kovan-app serve -L kovan --host lan --host 100.64.0.10
```

You need no SSH, and there is no server of ours in between. The connection is encrypted from the phone to your computer on both ways. Tailscale helps the two find each other; when no direct way exists, its servers pass on data that they cannot read.

## Take it off again

1. On the phone: Settings, **Unpair this phone**.
2. Did you add the setting for Allow and Deny? Take the `PermissionRequest` part with `kovan-app` out of `~/.claude/settings.json` first, or Claude Code calls a program that is gone.
3. Close the window with `kovan-app serve`.
4. Delete the folder `~/kovan-app` and the file `~/.local/bin/kovan-app`. The pairings, tasks and files stand in `~/.local/state/kovan-app`: delete that folder, too.

Something else happened? [Troubleshooting](troubleshooting.md) has the answer for each message.

Later: [keep the server running](run-on-mac.md) · [how pairing protects you](pairing.md) · [privacy](privacy.md)
