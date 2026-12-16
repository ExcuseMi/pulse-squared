#!/usr/bin/env bash
# Guards of publish-github.sh and check-foss-apk.sh, run with --dry-run (nothing is published).
# Usage: tools/release/publish-github-selftest.sh <github-apk> <foss-apk>
#   github-apk  a github release APK (e.g. one downloaded from the releases)
#   foss-apk    a foss APK (assembleFossRelease; unsigned is fine: the checks before the signature are tested)
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
[[ $# -eq 2 ]] || { sed -n '3,5p' "$0" >&2; exit 2; }
github="$1"; foss="$2"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
echo "notes" > "$work/notes.md"
fail=0

expect() { # expect WHAT EXIT_WANTED REASON_PART -- COMMAND...
    local what="$1" want="$2" reason="$3"; shift 4
    local out rc; out="$("$@" 2>&1)"; rc=$?
    if [[ $rc -eq $want && "$out" == *"$reason"* ]]; then echo "ok   $what"
    else echo "FAIL $what (exit $rc): $out"; fail=1; fi
}

code_of() { "$(ls -d "${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"/build-tools/*/ | sort -V | tail -1)aapt2" dump badging "$1" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" | head -1; }
gcode="$(code_of "$github")"; fcode="$(code_of "$foss")"

expect "the foss APK passes the foss check" 0 "foss APK" -- "$here/check-foss-apk.sh" "$foss"
expect "the github APK fails the foss check" 2 "not a foss build" -- "$here/check-foss-apk.sh" "$github"
expect "a github APK given as the foss APK is refused" 2 "the foss APK is not a foss build" -- \
    "$here/publish-github.sh" --dry-run "$github" "$gcode" "$work/notes.md" "$github"
expect "a foss APK given as the github APK is refused" 2 "not a github build" -- \
    "$here/publish-github.sh" --dry-run "$foss" "$fcode" "$work/notes.md" "$foss"
if [[ "$gcode" != "$fcode" ]]; then
    expect "a foss APK of another version is refused" 2 "the foss APK's versionCode is not $gcode" -- \
        "$here/publish-github.sh" --dry-run "$github" "$gcode" "$work/notes.md" "$foss"
fi
expect "the foss APK (or --no-foss) must be named" 2 "" -- "$here/publish-github.sh" --dry-run "$github" "$gcode" "$work/notes.md"
expect "a missing foss APK is refused" 2 "no foss APK" -- \
    "$here/publish-github.sh" --dry-run "$github" "$gcode" "$work/notes.md" "$work/none.apk"
exit $fail
