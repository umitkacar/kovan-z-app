#!/bin/bash
# Make a sealed archive of the iOS app for the App Store or TestFlight, and check it. It uploads nothing.
#   KOVAN_IOS_TEAM=<Apple team ID> scripts/archive-ios.sh VERSION BUILD [OUTPUT_FOLDER]
# VERSION is what a person sees (0.4.0), BUILD a whole number that grows with every upload.
# The store knows the app as io.github.umitkacar.kovanz. That can never be changed after the first upload.
# Only from a clean checkout of what is on origin/main, so that an archive can always be read again.
# Exit codes: 0 archived and checked; 2 usage; 3 not a clean main; 4 archive failed; 5 a check failed.
set -euo pipefail

store_id=io.github.umitkacar.kovanz
root=$(cd "$(dirname "$0")/.." && pwd)
fail() { echo "archive-ios: $2" >&2; exit "$1"; }

[ $# -ge 2 ] && [ $# -le 3 ] || { sed -n '2,8p' "$0"; exit 2; }
version=$1 build=$2
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || fail 2 "VERSION is three numbers, like 0.4.0"
[[ $build =~ ^[1-9][0-9]{0,9}$ ]] || fail 2 "BUILD is a whole number"
team=${KOVAN_IOS_TEAM:-}
[[ $team =~ ^[A-Z0-9]{10}$ ]] || fail 2 "set KOVAN_IOS_TEAM to your 10-character Apple team ID (Xcode > Settings > Accounts)"

head=$(git -C "$root" rev-parse HEAD)
[ -z "$(git -C "$root" status --porcelain --untracked-files=all)" ] || fail 3 "the checkout is not clean"
main=$(git -C "$root" ls-remote --exit-code origin refs/heads/main | cut -f1) || fail 3 "cannot read origin/main"
[ "$main" = "$head" ] || fail 3 "this is ${head:0:12}, and origin/main is ${main:0:12}"

out=${3:-$HOME/Library/Application Support/kovan-app/archives}/$version-$build-${head:0:12}
[ ! -e "$out" ] || fail 3 "$out exists already; take the next BUILD"
mkdir -p "$out"
archive="$out/KovanApp.xcarchive"
echo "archive-ios: $store_id $version ($build) from ${head:0:12}, log $out/archive.log"
xcodebuild archive -project "$root/ios/KovanApp.xcodeproj" -scheme KovanApp -configuration Release \
    -destination 'generic/platform=iOS' -archivePath "$archive" -derivedDataPath "$out/derived" \
    -skipPackagePluginValidation -allowProvisioningUpdates DEVELOPMENT_TEAM="$team" CODE_SIGN_STYLE=Automatic \
    KOVAN_APP_ID="$store_id" MARKETING_VERSION="$version" CURRENT_PROJECT_VERSION="$build" >"$out/archive.log" 2>&1 ||
    { grep -E 'error:' "$out/archive.log" | sort -u | head -10 >&2 || true; fail 4 "the archive failed; see $out/archive.log"; }

# Signed here exactly as an upload signs it, and written to a file instead.
options="$out/ExportOptions.plist"
plutil -create xml1 "$options"
plutil -insert method -string app-store-connect "$options"
plutil -insert destination -string export "$options"
plutil -insert teamID -string "$team" "$options"
plutil -insert signingStyle -string automatic "$options"
plutil -insert manageAppVersionAndBuildNumber -bool false "$options"
# Xcode starts rsync by name and needs the one of Apple.
PATH=/usr/bin:/bin:/usr/sbin:/sbin xcodebuild -exportArchive -archivePath "$archive" -exportOptionsPlist "$options" \
    -exportPath "$out/export" -allowProvisioningUpdates >"$out/export.log" 2>&1 ||
    { grep -E 'error:' "$out/export.log" | sort -u | head -10 >&2 || true; fail 4 "the export failed; see $out/export.log"; }

ipas=("$out"/export/*.ipa)
[ ${#ipas[@]} -eq 1 ] && [ -f "${ipas[0]}" ] || fail 5 "expected one ipa"
mkdir "$out/read"
/usr/bin/ditto -x -k "${ipas[0]}" "$out/read"
app=$(echo "$out"/read/Payload/*.app)
says() { plutil -extract "$1" raw -o - "$app/$2"; }
wants() { [ "$2" = "$3" ] || fail 5 "$1 is \"$2\" and should be \"$3\""; echo "archive-ios: $1 $2"; }
codesign --verify --deep --strict "$app" || fail 5 "the signature is not valid"
wants "identity" "$(says CFBundleIdentifier Info.plist)" "$store_id"
wants "signed identity" "$(codesign -d --entitlements - --xml "$app" 2>/dev/null | plutil -extract application-identifier raw -o - -)" "$team.$store_id"
wants "version" "$(says CFBundleShortVersionString Info.plist)" "$version"
wants "build" "$(says CFBundleVersion Info.plist)" "$build"
wants "name in English" "$(says CFBundleDisplayName en.lproj/InfoPlist.strings)" "Hive-Z"
wants "name in Turkish" "$(says CFBundleDisplayName tr.lproj/InfoPlist.strings)" "Kovan-Z"
[ -f "$app/PrivacyInfo.xcprivacy" ] || fail 5 "the privacy manifest is missing"
# The store refuses an app in which two parts have one identity.
twice=$(find "$app" -name Info.plist -exec plutil -extract CFBundleIdentifier raw -o - {} \; 2>/dev/null | sort | uniq -d)
[ -z "$twice" ] || fail 5 "more than one part is called $twice"
echo "$head $store_id $version $build $(shasum -a 256 "${ipas[0]}" | cut -d' ' -f1)" >"$out/seal"
echo "archive-ios: sealed, nothing uploaded: $archive"
