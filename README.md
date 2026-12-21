# KOVAN App

A phone companion for [KOVAN](https://github.com/umitkacar/KOVAN): see your sessions, panes, inbox and flow from an iPhone.

- `server/`: `kovan-app serve` and `kovan-app pair` on the Mac. It reads only KOVAN's own JSON (`kovan list`, `home`, `inbox`, `preview`, `flow`) and serves it over HTTPS to paired phones. It never sends keys to a pane.
- `ios/`: the SwiftUI app. Pair by scanning one QR (certificate pinned, device token in the Keychain).
- `docs/`: [pairing guide](docs/pairing.md), the [API contract](docs/contract.md) and [keeping the server running on a Mac](docs/run-on-mac.md).

Status: MVP in progress. Read only: the phone shows state; it does not type into terminals.

License: Apache-2.0 (as KOVAN).

## iOS app on a phone (developer build)

`KOVAN_IOS_TEAM=<your Apple team ID> scripts/install-ios.sh --device <UDID> [--launch]` builds `ios/KovanApp.xcodeproj`, signs it with your Apple Development identity for that team (the repository carries no team), and installs it on a phone connected by cable (paired, Developer Mode on). `xcrun devicectl list devices` shows the UDIDs.

The app code lives in `ios/KovanApp/`, an Xcode synchronized folder: files added there are built without editing the project. Project settings live in `ios/project.yml`; after changing it, run `xcodegen generate --spec ios/project.yml` and commit the regenerated project.
