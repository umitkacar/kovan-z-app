# Troubleshooting

[Türkçe](tr/troubleshooting.md) · Find what you see, do what stands beside it.

**First, three quick looks.** They solve most of it.
1. Is the computer awake, and is the window with `kovan-app serve` still open?
2. Are the phone and the computer on the same Wi-Fi, or is Tailscale on at both?
3. Pull the hive down to read again.

## On the phone

| You see | What it means | What to do |
|---|---|---|
| `Computer unreachable` | The server window is closed, the computer sleeps, or the phone left the network. What you see is the last reading, with its time. | The three quick looks above. The app also tries again by itself. |
| `The computer did not answer, or it is not the one from this code.` | The server is not running, or the code is from another start. | Look at the server window, run `kovan-app pair` again and scan the new code. |
| `Not paired: the computer said no, the code expired, or another phone used it.` | A code works once, for 5 minutes. | Run `kovan-app pair` again. |
| `Allow local network access, then pairing continues` | iOS is asking whether the app may talk to your computer. | Tap Allow. If you tapped no: Settings, Privacy & Security, Local Network, and turn the app on. |
| `No KOVAN sessions on this computer.` | The server reads another KOVAN than your agents use. | Start it with the name your sessions use, usually `kovan-app serve -L kovan`. `kovan -L kovan inbox --all --json` must show them. |
| `The live terminal needs a newer KOVAN on the computer.` | The computer's KOVAN or the server is older than the app. | Update KOVAN, run `git -C ~/kovan-app pull`, and start the server again. |
| `Watching only. Her window on the computer has more than one pane.` | In a split window a key could reach the wrong agent. | Give the agent a window of her own, or look and write at the computer. |
| `She waits for your answer.` and no Allow or Deny | Claude Code does not hand its questions over yet, or this session is older than the setting. | [Add the setting](start.md#allow-and-deny-on-the-phone) and start a new session. Until then answer in the terminal. Other agents have no such buttons yet. |
| `This question can only be answered in the terminal.` | It is not a yes or no: she shows a plan, or asks you to choose. | Tap to open the terminal and answer there. |
| `Turn on dictation for this language in the keyboard settings of the phone, then try again.` | The phone turns speech into text by itself, and has to have the language for it. | Settings of the phone, General, Keyboard: switch dictation on and choose the language. Wait a moment on Wi-Fi, then try again. |
| `This phone cannot turn this language into text by itself, so it does not listen.` | Your phone or its iOS has no such language of its own. The app does not send your voice anywhere else. | Write, or use the microphone key of the keyboard, under Apple's own rules. |
| `Look whether SSH works between them without a password.` | The first computer did not get into the second one, or SSH wanted to ask something. | On the first computer, type `ssh -o BatchMode=yes studio true` with the name from your file. It must end without a word. Enter it once by hand if it does not know the other one yet. A key with a passphrase needs an SSH agent that the server knows, too. |
| `or it is an older one. Start it there, then try again.` | On the second computer no `kovan-app serve` runs with this account, or its version cannot do this yet. | Start it there. For a newer version: `git -C ~/kovan-app pull` there, then start it again. |
| `Introductions are switched off on` and a name | Somebody has typed `kovan-app introductions off` there. | Scan its code, or type `kovan-app introductions on` there. |
| The first computer "does not know" the other one "any more" | Its name has gone out of the file, or `input = true` is missing. | Look into the file that stands behind `--machines`, then pull the hive down. |
| Letters too small, or lines cut off | The window on the computer is wider than the phone. | Spread two fingers, drag, or turn the phone on its side. |

## On the computer

| You see | What it means | What to do |
|---|---|---|
| `command not found: kovan-app` | This window does not know the short name yet. | Open a new terminal window, or do [step 1](start.md#1-get-the-small-server) again. |
| `kovan not found: pass --kovan /absolute/path/to/kovan` | The KOVAN installer leaves your PATH alone, so the server does not find it. | `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc` (on Ubuntu `~/.bashrc`), then a new window. Or add `--kovan` with the path the installer printed. |
| `This computer's firewall is on.` | The firewall of Ubuntu lets no phone in until you allow it. The phone says `Computer unreachable`, or that the computer did not answer; `curl` on the computer itself works all the same. An older server says nothing about it: look with `sudo ufw status`. | `sudo ufw allow from 192.168.0.0/24 to any port 8765 proto tcp`, with your own network in place of `192.168.0.0/24` (what stands behind `inet` in `ip -4 addr`, but not the line with `127.0.0.1`), and with the port that the server names. To take it back: `sudo ufw delete` and the rest of the same line. Another firewall, such as `firewalld` on Fedora, stops a phone in the same way, and `kovan-app` does not see it. |
| `needs Python 3.11+ built with OpenSSL` | This is the old Python that comes with macOS. | `brew install python`, then a new terminal window. |
| `port ... cannot be opened` | Another program has this port, or another `kovan-app serve` runs with a folder of its own. | Use the one that runs, or take another port: add `--port 8766`, and pair again. |
| `no Tailscale address found` | Tailscale is off. | Start Tailscale, or add `--host lan` for your own network. |
| `this window is too small for the code` | A new terminal window is often lower than the code, and a camera reads nothing of a half. | Make the window larger: the code appears by itself. Or `kovan-app pair --png code.png`, and open the picture. |
| `no server is running` | `kovan-app serve` has ended. | Start `kovan-app serve` in another window, leave it open, and run `kovan-app pair` again. |
| `only a private IPv4 address` | `--host` names an address that the whole internet could reach. | Use the address in your own network, such as `192.168.0.20`. |
| `is no address of this computer for the moment` | The computer has left that network, or Tailscale is off. | Nothing. The address opens again by itself when it is back. Phones that are paired stay paired. If the computer has a new address for good and there is no Tailscale, pair once more. |
| `runs already with this state folder` | `serve` runs in another window. | Use that one, or stop it there with Ctrl-C. |
| `names no computer that can be introduced` | The file behind `--machines` has no computer with both `ssh` and `input = true`. | [Look at the smallest file that works](start.md#a-second-computer-without-a-code), then start the server again. |
| ``start `kovan-app serve` first`` | `pair` needs the server. | Start `kovan-app serve -L kovan` in another window. |
| `the pairing code expired` | More than 5 minutes have passed. | Run `kovan-app pair` again. |
| The QR code does not fit | The window is too small. The program says how large it has to be. | Enlarge the window, or run `kovan-app pair --png code.png` and open the picture. Delete it afterwards. |

## My phone is lost

| Type | What it does |
| --- | --- |
| `kovan-app devices` | shows your phones, each with its ID |
| `kovan-app revoke DEVICE_ID` | this one is out at once |

Do this on each computer that you have paired with the phone: each lets it in or out by itself.

Your agents keep running.

## Nothing here fits

[Open an issue](https://github.com/umitkacar/kovan-z-app/issues) with the message you see, your iOS version and the output of `kovan --version`. Leave out addresses, codes and anything private.
