# Keep the server running on Linux

First time here? Begin with [Start](start.md). There the server runs in a window that stays open. This page is for a computer that shall answer the phone without that window, also after a restart. Tried on Ubuntu 24.04.

## Switch it on

Three things have to be there first: `kovan` and `~/kovan-app` as in [Start](start.md), and the server that you have started by hand once, so that you know its line.

This writes one file of your own and needs no `sudo`:

```sh
mkdir -p ~/.config/systemd/user
cat > ~/.config/systemd/user/kovan-app.service <<'END'
[Unit]
Description=The phone's server of Kovan-Z

[Service]
ExecStart=/bin/bash -lc 'exec python3 ~/kovan-app/server/kovan-app serve -L kovan --host lan'
Restart=on-failure
RestartSec=5
KillMode=process

[Install]
WantedBy=default.target
END
```

Is your line another one, for example with a Tailscale address? Then write yours behind `exec`. Stop the server in its window with Ctrl-C, since only one runs at a time, and then:

```sh
systemctl --user enable --now kovan-app
```

It runs from now on whenever you are logged in. Shall it also run when nobody is, for example on a computer without a screen? Then once:

```sh
loginctl enable-linger
```

Written like this, the server begins without anything of an agent. When an agent starts `serve` by hand all the same, it forgets what it knows to belong to the session of that agent, so no agent that a phone starts gets it. What sounds like it and is not known stays, and `serve` names it at its start. Your own settings and your sign-in stay.

Leave `KillMode=process` where it is. An agent that you start from the phone can be a child of this server, and without that line she would end with it.

## Look after it

| Task | Command |
| --- | --- |
| Does it run? | `systemctl --user status kovan-app` |
| What did it say? | `journalctl --user -u kovan-app -n 20` |
| Start it again, after an update or a change of the file | `systemctl --user daemon-reload`, then `systemctl --user restart kovan-app` |
| Pair a phone | `kovan-app pair` in a large window, as in [Start](start.md#3-show-the-code) |
| Stop it until the next start of the computer | `systemctl --user stop kovan-app` |

Paired phones stay paired. After a restart of the computer the hive is empty: start the first agent from the phone, or type `kovan start` at the computer.

## When the phone does not find it

- **The firewall of Ubuntu** lets no phone in when it is switched on: [one line](troubleshooting.md#on-the-computer).
- **The computer sleeps.** On a desktop switch Automatic Suspend off under Settings, Power.
- **Another address.** The router can give the computer a new one. The server follows by itself; a phone learns it over Tailscale, or you pair once more.

## When it finds the computer and no agent starts

The connection check in the app says that Claude Code is not found. A service does not read `~/.bashrc`, and some installers name the folder of `claude` there alone, for example those of Node. In a terminal in which `claude` works:

```sh
c=$(type -P claude) && echo "export PATH=\"$(dirname "$c"):\$PATH\"" >> ~/.profile
systemctl --user restart kovan-app
```

You have a `~/.bash_profile`? Then name that file in place of `~/.profile`.

## Take it off again

```sh
systemctl --user disable --now kovan-app
loginctl disable-linger
```

Then delete `~/.config/systemd/user/kovan-app.service`. The second line only if you had switched that on, and nothing else of yours needs it. The rest is in [Start](start.md#take-it-off-again).
