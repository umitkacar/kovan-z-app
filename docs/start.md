# Start: your agents on your iPhone

[Türkçe](tr/start.md)

About ten minutes, once. After that, opening the app is enough.

<!-- until the App Store has it -->
> **For now you need a Mac with Xcode.** Only from there does the app come onto the iPhone today, by cable: [how](develop.md#put-the-app-on-a-phone), and it takes some minutes more. With a Linux computer alone you can set up the computer's side, and the phone waits until the app is in the App Store.
<!-- /until the App Store has it -->

**You need**
- a Mac or a Linux computer with KOVAN and Claude Code, or another agent running in KOVAN: [from zero, line by line](https://github.com/umitkacar/kovan-z/blob/main/docs/from-zero.md);
- Python 3.11 or later and Git on that computer (on a Mac: `brew install python`; on Ubuntu: `sudo apt install git`);
- an iPhone with iOS 17 or later, with the app on it;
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

At home, in your own network:

```sh
kovan-app serve -L kovan --host lan
```

With Tailscale on the computer and on the phone, also from outside:

```sh
kovan-app serve -L kovan
```

It says `kovan not found`? The KOVAN installer leaves your PATH alone. Tell your shell once where it put `kovan`, then open a new window: `echo 'export PATH="$HOME/.local/bin:$PATH"' >> ~/.zshrc` (on Ubuntu `~/.bashrc`). Or name the program: add `--kovan ~/.local/bin/kovan` to your line (the installer printed the path at its end).

Leave this window open. On a Mac, `caffeinate -is` in front keeps the computer awake: `caffeinate -is kovan-app serve -L kovan --host lan`. On an Ubuntu desktop switch Automatic Suspend off under Settings, Power. A computer that sleeps cannot answer the phone.

On Ubuntu with its firewall switched on, the phone finds nothing until you let it in: [one line](troubleshooting.md#on-the-computer).

## 3. Show the code

In a second window, and make it large: the code needs more room than a new window has. When it is too small, the program says how large it has to be, and the code appears by itself.

```sh
kovan-app pair
```

## 4. Scan it

Open Hive-Z on the iPhone, tap **Scan pairing code**, and allow the camera and the local network. Both screens show the same six digits. The computer asks whether this phone may read and type: answer `y`.

**That is all.** Your agents appear as bees. While the app is open, the queen calls when one of them needs you. Tap a bee to look into her terminal. From eight agents on, **Find an agent** stands over the list.

**More than one computer?** Pair each of them the same way, up to eight. One is open at a time: tap its name above the hive to change. What you write goes only to the computer whose name stands there. The first can also [bring the phone to the others](#a-second-computer-without-a-code).

**A computer where you only look.** KOVAN can be set up so that nobody types from outside. The app says so beside the agent. You can read there and answer her questions, and not write.

## After a restart of the computer

Open a terminal and type the line of step 2. Paired phones stay paired. The hive is empty then: start the first agent from the phone, or type `kovan start` at the computer. KOVAN asks there whether it shall bring your windows back: <kbd>Enter</kbd> does it, without the agents in them, and beside each one stands the line that lets her go on, such as `claude --continue`.

## Allow and Deny on the phone

Claude Code can hand its questions to your phone. It needs one setting for that, and you add it yourself:

```sh
kovan-app hook --print claude
```

This prints a few lines and changes nothing. Put them into `~/.claude/settings.json` on the computer, beside what stands there. If the file has a `hooks` part already, add only the inner part, `PermissionRequest`. Sessions of Claude Code that you start after that show **Allow** and **Deny** on the phone. The question stands at the computer too, and the first answer counts. That of a helper agent waits on the phone first, and comes onto the computer's screen when somebody uses the window of her agent there.

Without this setting you answer in the terminal, also from the phone.

## Write to an agent that is working

Write as ever. While she works, your computer keeps the message and gives it to her when she is ready, for two hours at most. The page says until when. You can lock the phone or close the app. If she has said something new since you wrote, she is told at what time you wrote it.

What could not be given to her comes back and says why. It stands in her talk, or in the **Inbox** under **Not delivered yet**, and nothing is sent again by itself. Changed your mind about one that has not gone yet? Swipe its row to the left and tap **Remove**; the app asks first.

If the page says **Keep this talk open until then**, the message waits on your phone and goes only while the talk is open. The computer's `kovan-app` is older, or it keeps as many messages for this agent as it can, which is five.

When the connection breaks while you send, the app asks the computer what became of the message. It does not send it a second time by itself. If no answer comes, it says that the message may have arrived. Look at the terminal then, before you send it again.

- **Take back** puts the words into the text field, as soon as the computer has let go of the message.
- **Send now** does not wait. She breaks off her sentence and reads your message; a command that runs goes on in the background. You see this button with Claude Code, when the computer knows its version. If it is missing after an update of Claude Code, type `kovan-app check --try` on the computer. It tries the key on an agent of its own, without your account and without the net. That takes about five minutes, ten at most.

While an agent asks you something, no message goes to her. Answer her first.

## Speak a message

In the talk, tap the microphone beside the field and speak. The words come into the field while you speak; tap again to end, read them, and send them yourself. The phone understands them on its own, in the language of the app. It needs dictation switched on for that language: Settings of the phone, General, Keyboard. [What becomes of your voice](privacy.md)

## Pick a command from the list

In the talk, tap `/` beside the field, or type it. You see the commands that this agent knows: yours, those of the project and those of plugins. A tap puts one into the field, and you send it yourself. A command of a project came with the project, and some let the agent do things without asking you: read what it is before you send it.

A command that was written a moment ago can be unknown to the agent for some seconds. Claude Code's own commands, such as `/compact`, are not in the list; type them as ever.

## Send a photo or a file

In the talk with an agent, tap the paper clip beside the field, choose up to four photos, PDFs or text files, and write one sentence to go with them. The phone takes the place, the time and the camera out of a photo; a PDF goes as it is.

A new task can take files along in the same way.

The agent reads what you send. Send only files whose origin you know: a PDF, and even a picture that somebody sent you, can hold written orders for the agent. [What stays on your computer](privacy.md)

## Get a file from your agent

An agent can put a PDF, a picture or a text file into its talk on your phone. Teach it once: run `kovan-app give --print claude` on the computer and add the lines that it prints to `~/.claude/CLAUDE.md`. A new session of Claude Code knows it then.

After that, ask in the talk: "Make a PDF of it and give it to me on the phone." The file comes as a card. A tap loads and shows it, and you choose whether to save or share it. The computer keeps its copy for seven days at most. [What stays where](privacy.md)

## See what has changed

On the page of an agent, open the menu at the top and tap **Changes in this folder**. You see which files differ from the last commit in Git, and a tap shows the lines of one. You only read here: nothing is staged, taken back or committed from the phone.

Three things to know. Git knows what has changed and not who did it, so not every change must be from this agent. What the agent has committed already is not in the list. And files that often hold a secret, such as `.env`, are named without their lines: look at them at the computer. This works for Claude Code in a folder that is kept with Git.

## Which agents have finished

The **Inbox** shows first who waits for you, and below, under **News**, who is done. An agent that you have opened leaves the news. You can also tap **Seen** on her row, or **All seen** beside the head; **Undo** takes it back. She comes back when she has finished something new, also when the app was closed meanwhile. Whoever waits for you stays until you have answered.

This works for Claude Code and Codex; another agent stays in the news until she works again. Each phone remembers by itself what you have seen there.

## At home and outside

At home the phone talks to your computer directly, over your Wi-Fi. Outside it goes through [Tailscale](https://tailscale.com), your own private network: keep it on, on the phone and on the computer. Hive-Z changes from one to the other by itself, and you pair only once. For both ways, end the server that runs (<kbd>Ctrl</kbd>+<kbd>C</kbd> in its window; your agents go on) and start it with both addresses; `tailscale ip -4` shows the second one:

```sh
kovan-app serve -L kovan --host lan --host 100.64.0.10
```

You need no SSH, and there is no server of ours in between. The connection is encrypted from the phone to your computer on both ways. Tailscale helps the two find each other; when no direct way exists, its servers pass on data that they cannot read.

## A second computer without a code

The computer that your phone is paired with can bring the phone to another one of yours. You need not go there to scan a code.

Three things have to be there first:
- `kovan-app serve` runs on both computers, and the phone can reach both: in the same Wi-Fi, or over Tailscale.
- The first computer enters the second one by SSH without a password, with the account that runs `kovan-app` there. Try it on the first: `ssh -o BatchMode=yes studio true` must end without a word. In place of `studio` stands your own name from `~/.ssh/config`, or `you@192.168.0.20`.
- A file on the first computer names the second one. Have you made one for `kovan machines` already? Then use that. If not:

```sh
mkdir -p ~/.config/kovan-app
cat >> ~/.config/kovan-app/machines.toml <<'END'

[[machine]]
name = "studio"
ssh = "studio"
input = true
END
chmod 600 ~/.config/kovan-app/machines.toml
```

`name` is what the phone shows, `ssh` is what you type behind `ssh`. `input = true` says that you want to type there. Without it a computer is only there to be watched, and the phone is not offered it.

For one more computer change both names and run these lines again: it is added below, and what stands there stays. A name may stand there only once.

Now end the server that runs on the first computer (<kbd>Ctrl</kbd>+<kbd>C</kbd> in its window; your agents go on) and start it with this file. Add what you use in step 2, such as `--host lan`:

```sh
kovan-app serve -L kovan --machines ~/.config/kovan-app/machines.toml
```

**On the phone** open **Settings**, **Computers**. (When you have two already, a tap on the name above the hive leads there as well.) Under "Known to" and the name of the first computer stands the other one. Tap it, then **Add studio**, and show your face or type the passcode of the phone. Nobody has to answer `y` at the second computer.

**What you trust:** the phone takes the second computer for yours because the first one says so. If you are not sure of the first, scan the code at the second one instead.

**Take it back**, on the second computer:

| Type | What it does |
| --- | --- |
| `kovan-app devices` | shows each phone, with its ID and who has brought it |
| `kovan-app revoke DEVICE_ID` | this one is out at once |
| `kovan-app revoke --introduced-by NAME` | all that this computer has brought are out |
| `kovan-app introductions off` | nobody brings one any more |

A phone that you take off the first computer stays on the second until you take it off there too; `revoke` on the first tells you where. And `introductions off` is no wall: whoever can enter that computer by SSH can switch it on again.

## Take it off again

1. On the phone: Settings, **Connection details**, **Unpair this phone**. Do this before you delete the app: iOS can keep the pairing.
2. Did you add the setting for Allow and Deny? Take the `PermissionRequest` part with `kovan-app` out of `~/.claude/settings.json` first, or Claude Code calls a program that is gone. Did you add the lines of `kovan-app give --print claude` to `~/.claude/CLAUDE.md`? Take them out as well.
3. Close the window with `kovan-app serve`.
4. Delete the folder `~/kovan-app` and the file `~/.local/bin/kovan-app`. The pairings, tasks and files stand in `~/.local/state/kovan-app`: delete that folder, too. Did you start `serve` with `--state-dir`, or do you use `XDG_STATE_HOME`? Then they stand there.

Something else happened? [Troubleshooting](troubleshooting.md) has the answer for each message.

Later: keep the server running [on a Mac](run-on-mac.md) or [on Linux](run-on-linux.md) · [how pairing protects you](pairing.md) · [privacy](privacy.md)
