#!/bin/bash
# Build, sign and install the KOVAN iOS app on a phone connected to this Mac by cable.
#   scripts/install-ios.sh [--device <UDID or name>] [--launch] [--release]
# Needs: Xcode, the phone paired with this Mac (Trust), Developer Mode on the phone, and an
# Apple Development identity for the project's team in this Mac's keychain (Xcode signs in
# automatically with -allowProvisioningUpdates). Without --device the one connected phone is used.
# Your Apple team: KOVAN_IOS_TEAM=<team ID> (Xcode > Settings > Accounts); the repository carries no team.
# Exit codes: 0 installed; 2 usage; 3 no usable phone; 4 build failed; 5 install failed; 6 launch failed.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
project="$root/ios/KovanApp.xcodeproj"
scheme=KovanApp
bundle_id=dev.kovan.app
configuration=Debug
device=""
launch=0

while [ $# -gt 0 ]; do
    case "$1" in
        --device) device=${2:?--device needs a UDID or a name}; shift 2 ;;
        --launch) launch=1; shift ;;
        --release) configuration=Release; shift ;;
        -h|--help) sed -n '2,7p' "$0"; exit 0 ;;
        *) echo "install-ios: unknown argument: $1" >&2; exit 2 ;;
    esac
done

fail() { echo "install-ios: $2" >&2; exit "$1"; }
command -v xcodebuild >/dev/null || fail 3 "xcodebuild not found: install Xcode"

# Phones on the cable, as "<UDID> <name>". devicectl lists a usable phone as "available (paired)"
# or as "connected" (measured on the same phone minutes apart; install works in both states).
phones() {
    xcrun devicectl list devices 2>/dev/null |
        awk -v want="$1" '$0 ~ want { for (i = 1; i <= NF; i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) { u = $i; sub(/ +[0-9A-F]{8}-[0-9A-F]{16}.*/, ""); print u " " $0 } }'
}
devices=$(phones 'available \\(paired\\)|  connected  ')
if [ -z "$device" ]; then
    count=$(printf '%s' "$devices" | grep -c . || true)
    [ "$count" -eq 1 ] || fail 3 "connect exactly one paired phone, or pass --device; available now:
${devices:-none}"
    udid=${devices%% *}
else
    udid=$(printf '%s\n' "$devices" | awk -v d="$device" '$1 == d || substr($0, index($0, " ") + 1) == d { print $1 }')
    [ -n "$udid" ] || fail 3 "phone '$device' is not connected and paired; available now:
${devices:-none}"
    # Phones often share a name ("My iPhone"): a name that matches two phones is refused.
    [ "$(printf '%s\n' "$udid" | grep -c .)" -eq 1 ] || fail 3 "'$device' names more than one phone; pass the UDID:
${devices}"
fi
echo "install-ios: phone $udid"

team=${KOVAN_IOS_TEAM:-}
[[ $team =~ ^[A-Z0-9]{10}$ ]] || fail 2 "set KOVAN_IOS_TEAM to your 10-character Apple team ID (Xcode > Settings > Accounts)"
derived="${KOVAN_IOS_DERIVED_DATA:-$root/build/ios}"
log="$derived/build.log"
mkdir -p "$derived"
echo "install-ios: building $scheme ($configuration), log $log"
if ! xcodebuild -project "$project" -scheme "$scheme" -configuration "$configuration" \
    -destination "id=$udid" -derivedDataPath "$derived" -allowProvisioningUpdates DEVELOPMENT_TEAM="$team" build >"$log" 2>&1; then
    grep -E 'error:' "$log" | head -20 >&2 || true
    fail 4 "build failed; see $log"
fi
app="$derived/Build/Products/$configuration-iphoneos/KOVAN.app"
[ -d "$app" ] || fail 4 "no app at $app"
signed=$(codesign -dvv "$app" 2>&1 | sed -n 's/^Authority=//p' | head -1)
echo "install-ios: built $app (signed by: ${signed:-unknown})"

xcrun devicectl device install app --device "$udid" "$app" >"$derived/install.log" 2>&1 ||
    { tail -20 "$derived/install.log" >&2
      if grep -q MismatchedApplicationIdentifierEntitlement "$derived/install.log"; then
          fail 5 "the phone has $bundle_id signed by another team; remove that copy (it deletes its data):
  xcrun devicectl device uninstall app --device $udid $bundle_id"
      fi
      fail 5 "install failed; see $derived/install.log"; }
installed=$(xcrun devicectl device info apps --device "$udid" --bundle-id "$bundle_id" 2>/dev/null | grep -c "$bundle_id" || true)
[ "$installed" -ge 1 ] || fail 5 "$bundle_id is not listed on the phone after install"
echo "install-ios: installed $bundle_id on $udid"

if [ "$launch" -eq 1 ]; then
    xcrun devicectl device process launch --device "$udid" "$bundle_id" >"$derived/launch.log" 2>&1 ||
        { tail -10 "$derived/launch.log" >&2; fail 6 "launch failed (is the phone unlocked?); see $derived/launch.log"; }
    echo "install-ios: launched $bundle_id"
fi
