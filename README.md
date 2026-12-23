# Hive-Z

**Your agents, one hive, in your pocket.** Hive-Z is the phone app for [KOVAN](https://github.com/umitkacar/KOVAN). In Turkish its name is Kovan-Z.

[Türkçe](README.tr.md) · [Start in ten minutes](docs/start.md) · [Something does not work](docs/troubleshooting.md)

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/ui/opening-dark.gif">
    <img src="docs/ui/opening-light.gif" width="270" alt="The app opens: workers fly in and out of the hive, the queen rises above it, and the camera flies through the gate into the app">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/ui/hive-dark.png">
    <img src="docs/ui/hive-light.png" width="270" alt="The hive screen: the queen with the words 1 agent needs you, and a comb with one worker bee for each agent">
  </picture>
</p>

Claude Code, Codex and your other agents work on your computer. You are at the kitchen table. Which one waits for you?

**One look at the queen is enough.** She is calm when nobody waits, she calls when somebody does, and she sleeps when the computer is out of reach. Every worker bee is one of your agents: out flying while she works, home with honey when she is done.

**Tap a bee and look into her terminal.** The real one, live and in its colours. Nothing moves on your computer while you look. You can type there too.

**Answer with one tap.** When Claude Code asks for permission, you see the whole command and tap Allow or Deny. The answer goes only to that question. Claude Code needs [one setting](docs/start.md) for it.

<p align="center">
  <img src="docs/ui/hive-en.png" width="200" alt="The hive: one agent needs you, and its question stands there with Allow and Deny">
  <img src="docs/ui/answer-en.png" width="200" alt="The talk with an agent: its last words, and its question with the whole command">
  <img src="docs/ui/terminal-en.png" width="200" alt="The live terminal of an agent, with a question on the screen">
  <img src="docs/ui/pair-en.png" width="200" alt="Pairing: six digits to compare with the computer">
</p>

<p align="center"><sub>Pictures from the sample hive.</sub></p>

## Start

1. Run [KOVAN](https://github.com/umitkacar/KOVAN) and your agents on your Mac or Linux computer.
2. Start the small server there: `kovan-app serve -L kovan`
3. Show a code: `kovan-app pair`
4. Scan it with the iPhone and compare six digits.

[Every step, with the commands to copy](docs/start.md)

## Yours alone

- **Nobody in between.** The phone talks to your own computer, over your Wi-Fi or Tailscale. No account, no server of ours, no tracking. [Privacy](docs/privacy.md)
- **Nobody pairs without you.** A code works once, for five minutes. The computer asks you before a phone may read and type.
- **Lost your phone?** One command cuts it off.

## Good to know

- Early release. The app is not in the App Store yet; you [put it on your phone](docs/develop.md#put-the-app-on-a-phone) with Xcode.
- English and Turkish. iPhone with iOS 17 or later.

## More

| For you | For developers |
|---|---|
| [Start](docs/start.md) | [Build and change the app](docs/develop.md) |
| [Troubleshooting](docs/troubleshooting.md) | [Contract 1](docs/contract.md) and [contract 2](docs/contract-v2.md) between phone and computer |
| [Keep the server running](docs/run-on-mac.md) | [Server API](docs/server-api.md) |
| [How pairing works](docs/pairing.md) | [What moves from the terminal to the phone](docs/parity.md) |

License: Apache-2.0, like KOVAN.
