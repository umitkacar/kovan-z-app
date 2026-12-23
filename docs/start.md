# Start: your agents on your iPhone

[Türkçe](tr/start.md)

About ten minutes, once. After that, opening the app is enough.

**You need**
- a Mac or a Linux computer with [KOVAN](https://github.com/umitkacar/kovan-z#quick-start) and an agent running in it;
- Python 3.11 or later on that computer (on a Mac: `brew install python`);
- an iPhone with iOS 17 or later. The app is not in the App Store yet: [put it on your phone](develop.md#put-the-app-on-a-phone) from a Mac with Xcode;
- both on the same Wi-Fi, or both on [Tailscale](https://tailscale.com). Tailscale also works away from home.

## 1. Get the small server

It runs on your computer and answers only your own phones.

```sh
git clone https://github.com/umitkacar/kovan-z-app.git ~/kovan-app
echo 'alias kovan-app="python3 ~/kovan-app/server/kovan-app"' >> ~/.zshrc
```

Open a new terminal window. `kovan-app --help` must answer. (With bash, write `~/.bashrc` instead of `~/.zshrc`.)

## 2. Start it

```sh
kovan-app serve -L kovan
```

Leave this window open. On a Mac, `caffeinate -is` in front keeps the computer awake: `caffeinate -is python3 ~/kovan-app/server/kovan-app serve -L kovan`.

No Tailscale? Then name the computer's own address: `kovan-app serve -L kovan --host 192.168.1.20`. On a Mac, `ipconfig getifaddr en0` shows it.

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

Something else happened? [Troubleshooting](troubleshooting.md) has the answer for each message.

Later: [keep the server running](run-on-mac.md) · [how pairing protects you](pairing.md) · [privacy](privacy.md)
