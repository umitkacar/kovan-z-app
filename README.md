# KOVAN App

A phone companion for [KOVAN](https://github.com/umitkacar/KOVAN): see your sessions, panes, inbox and flow from an iPhone.

- `server/`: `kovan-app serve` and `kovan-app pair` on the Mac. It runs only KOVAN's read commands (`kovan --version`, `inbox`, `list`, `preview`, `flow`) and serves their JSON over HTTPS to paired phones. It never sends keys to a pane.
- `ios/`: the SwiftUI app. Pair by scanning one QR (certificate pinned, device token in the Keychain).
- `docs/`: [keeping the server running on a Mac](docs/run-on-mac.md) (start here), the [pairing guide](docs/pairing.md), the [API contract](docs/contract.md) and the [server API](docs/server-api.md).

There is no installed `kovan-app` command: run the launcher from your clone, for example `/opt/homebrew/bin/python3 ~/kovan-app/server/kovan-app serve -L kovan`.

Status: MVP in progress. Read only: the phone shows state; it does not type into terminals.

License: Apache-2.0 (as KOVAN).

## iOS app on a phone (developer build)

```sh
KOVAN_IOS_TEAM="ABCDE12345" scripts/install-ios.sh --device "00008110-000000000000001E" --launch
```

Replace the team ID (10 characters, Xcode > Settings > Accounts) and the phone's UDID with yours; leave out `--launch` to install without starting the app. The script builds `ios/KovanApp.xcodeproj`, signs it with your Apple Development identity for that team (the repository carries no team), and installs it on a phone connected by cable (paired, Developer Mode on). `xcrun devicectl list devices` shows the UDIDs. Without `--device` the one connected phone is used.

The app code lives in `ios/KovanApp/`, an Xcode synchronized folder: files added there are built without editing the project. Project settings live in `ios/project.yml`; after changing it, run `xcodegen generate --spec ios/project.yml` and commit the regenerated project.
