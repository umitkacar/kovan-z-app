<p align="center"><img src="docs/ui/logo.png" width="96" alt="Hive-Z: the queen bee"></p>

<h1 align="center">Hive-Z</h1>

<p align="center"><img src="docs/media/hero-en.gif" width="100%" alt="The hive at work: workers fly out of the gate and home again, one does the waggle dance on the comb, the queen looks on. Hive-Z, your coding agents, one hive."></p>

<p align="center">
  <img src="https://img.shields.io/badge/iPhone-iOS%2017%2B-F5A623?style=for-the-badge&logo=apple&logoColor=white" alt="iPhone, iOS 17 or later">
  <img src="https://img.shields.io/badge/English%20%C2%B7%20T%C3%BCrk%C3%A7e-8A5200?style=for-the-badge" alt="English and Turkish">
  <img src="https://img.shields.io/badge/no%20account-no%20server%20of%20ours-2F6B33?style=for-the-badge" alt="No account, no server of ours">
  <img src="https://img.shields.io/badge/license-Apache%202.0-3B2212?style=for-the-badge" alt="Apache 2.0">
</p>

<p align="center">
  <a href="docs/start.md"><img src="docs/media/card-start-en.png" width="48%" alt="Start in ten minutes"></a>
  <a href="docs/start.md#allow-and-deny-on-the-phone"><img src="docs/media/card-answer-en.png" width="48%" alt="Answer with one tap"></a>
  <a href="docs/privacy.md"><img src="docs/media/card-private-en.png" width="48%" alt="Yours alone"></a>
  <a href="docs/develop.md"><img src="docs/media/card-build-en.png" width="48%" alt="Build it yourself"></a>
</p>

**Your agents, one hive, in your pocket.** Hive-Z is the phone app for [KOVAN](https://github.com/umitkacar/kovan-z). In Turkish its name is Kovan-Z.

An Android app is being built. There is no package yet.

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

**Write to her, or speak.** Your words go into her talk, with a photo or a PDF if you like. If she is working, they [go when she is ready](docs/start.md#write-to-an-agent-that-is-working), or at once when you tap Send now.

<p align="center">
  <img src="docs/ui/hive-en.png" width="200" alt="The hive: one agent needs you, and its question stands there with Allow and Deny">
  <img src="docs/ui/answer-en.png" width="200" alt="The talk with an agent: its last words, and its question with the whole command">
  <img src="docs/ui/terminal-en.png" width="200" alt="The live terminal of an agent, with a question on the screen">
  <img src="docs/ui/pair-en.png" width="200" alt="Pairing: six digits to compare with the computer">
</p>

<p align="center"><sub>Pictures from the sample hive.</sub></p>

<p align="center"><img src="docs/media/buzz-en.svg" width="100%" alt=""></p>

## The hive speaks as bees do

<img src="docs/media/dance.gif" width="300" align="right" alt="A worker bee does the waggle dance on the comb: a straight run that wiggles, a loop back, the run again.">

A bee that has found flowers comes home and **dances**. The straight run tells the others where, the wiggle tells how far. Nobody has to fly out and look.

Your agents tell you the same way. KOVAN reads what each one is doing, and the hive shows it:

- **flying**: she works;
- **home with honey**: she is done;
- **resting in her cell**: standby, ready for new work;
- **at the queen, calling**: she needs you, with the question and the whole command;
- **the queen asleep**: the computer is out of reach, and what you see is the last reading, with its time.

You read the hive in one look, as a bee reads a dance.

<br clear="right">

<p align="center"><img src="docs/media/buzz-en.svg" width="100%" alt=""></p>

## Start

**What you need**
- an iPhone or iPad with iOS 17 or later;
- a Mac or Linux computer with [KOVAN](https://github.com/umitkacar/kovan-z), Python 3.11 or later and Git;
- both on the same Wi-Fi, or both on [Tailscale](https://tailscale.com), which also works away from home.
<!-- until the App Store has it -->
- For now also a Mac with Xcode. This is an early release and not in the App Store yet; you [put it on your phone](docs/develop.md#put-the-app-on-a-phone) by cable.
<!-- /until the App Store has it -->

The newest version is **1.2.0** of 27 December 2026: [what is new in it](https://github.com/umitkacar/kovan-z-app/releases/latest).

1. On your Mac or Linux computer, install [KOVAN](https://github.com/umitkacar/kovan-z) and [the small server](docs/start.md#1-get-the-small-server), and start your agent in KOVAN.
2. Start the server and leave its window open: `kovan-app serve -L kovan --host lan`
3. In a second window, show a code: `kovan-app pair`
4. Scan it with the iPhone. When both show the same six digits, answer `y` on the computer.

[Every step, with the commands to copy](docs/start.md) · it also has a text that you can give to Claude Code or Codex, and they do the computer's part.

## Yours alone

- **Nobody in between.** The phone talks to your own computer, over your Wi-Fi or Tailscale. No account, no server of ours, no tracking. [Privacy](docs/privacy.md)
- **Nobody pairs without you.** A code works once, for five minutes. The computer asks you before a phone may read and type. Another computer of yours can [bring a phone there](docs/start.md#a-second-computer-without-a-code) only if you have written its name into a file yourself, and the phone asks for your face or passcode.
- **Lost your phone?** One command cuts it off.

## Good to know

- English and Turkish.

## The family

| | For |
|---|---|
| [KOVAN](https://github.com/umitkacar/kovan-z) | your agents in the terminal of your computer: open source, Ubuntu and macOS |
| Hive-Z Desktop | the same agents in a window of its own; in testing, not available for download |
| **Hive-Z App**, this repository | your agents on your phone; in Turkish it is called Kovan-Z |
| [Mesh-Z](https://github.com/umitkacar/mesh-z) | company AI: a team of agents whose every result is checked; commercial |

**Product catalogue**, eight pages: [English (PDF)](https://github.com/umitkacar/mesh-z/blob/main/catalogue/Hive-Z-Mesh-Z-EN.pdf) · [Türkçe (PDF)](https://github.com/umitkacar/mesh-z/blob/main/catalogue/Kovan-Z-Mesh-Z-TR.pdf)

## More

| For you | For developers |
|---|---|
| [Start](docs/start.md) | [Build and change the app](docs/develop.md) |
| [Troubleshooting](docs/troubleshooting.md) | [Contract 1](docs/contract.md) and [contract 2](docs/contract-v2.md) between phone and computer |
| Keep the server running [on a Mac](docs/run-on-mac.md), [on Linux](docs/run-on-linux.md) | [Server API](docs/server-api.md) |
| [How pairing works](docs/pairing.md) | [What moves from the terminal to the phone](docs/parity.md) |

Copyright 2026 Dr. Ümit Kaçar. License: Apache-2.0, like KOVAN.
