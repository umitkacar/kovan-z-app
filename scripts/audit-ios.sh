#!/bin/bash
# audit-ios.sh DEVICE_ID OUT : Apple's audit for accessibility over the sample hive, on a phone of yours. It puts an app of its own
# there ("Hive-Z audit") and touches no pairing. Lay the phone down while it runs: it stops when another app comes to the front. KOVAN_IOS_TEAM names your Apple team. `audit-ios.sh build` only compiles.
# AUDIT_PAIRED=<the id of an app that is paired with a computer of trial> adds the pages that only a paired phone has; nothing is typed
# and nothing is answered there. AUDIT_LINK=<its pairing link> pairs an app that is not paired yet. AUDIT_ONLY="testFurther testPaired" walks these alone.
set -euo pipefail
cd "$(dirname "$0")/../ios"; D=${KOVAN_IOS_DERIVED_DATA:-build/audit}
command -v xcodegen >/dev/null || { echo "xcodegen is needed: brew install xcodegen" >&2; exit 2; }
xcodegen generate --quiet --spec audit.yml
all=(-project KovanAudit.xcodeproj -scheme KovanAudit -derivedDataPath "$D" -skipPackagePluginValidation)
if [ "${1:-}" = build ]; then
  xcodebuild "${all[@]}" -destination 'generic/platform=iOS' CODE_SIGNING_ALLOWED=NO build-for-testing | grep -E "error:|TEST BUILD" || exit 1
  exit 0
fi
[ $# = 2 ] && [[ ${KOVAN_IOS_TEAM:-} =~ ^[A-Z0-9]{10}$ ]] || { echo "audit-ios.sh DEVICE_ID OUT, with KOVAN_IOS_TEAM set; or: audit-ios.sh build" >&2; exit 2; }
export TEST_RUNNER_AUDIT_PAIRED=${AUDIT_PAIRED:-} TEST_RUNNER_AUDIT_LINK=${AUDIT_LINK:-}
for one in ${AUDIT_ONLY:-}; do all+=("-only-testing:KovanAudit/AuditWalk/$one"); done
mkdir -p "$2"; [ ! -e "$2/audit.xcresult" ] || { echo "$2/audit.xcresult is there already" >&2; exit 2; }
xcodebuild "${all[@]}" -destination "id=$1" -resultBundlePath "$2/audit.xcresult" DEVELOPMENT_TEAM="$KOVAN_IOS_TEAM" test > "$2/log.txt" 2>&1 && whole=yes || whole=no
{ printf 'letters\tpage\tkind\twhat\tname\tplace\n'; { grep -a "^AUDIT	" "$2/log.txt" || true; } | cut -f2- | sort -u; } > "$2/finds.tsv"
grep -a "^AUDIT-" "$2/log.txt" || true
echo "$(($(wc -l < "$2/finds.tsv") - 1)) finds in $2/finds.tsv"; cut -f3 "$2/finds.tsv" | tail -n +2 | sort | uniq -c | sort -rn
[ $whole = yes ] || { echo "THE WALK DID NOT COME TO ITS END, so this is not the whole list; see $2/log.txt" >&2; exit 1; }
