#!/usr/bin/env bash
# Guards of publish-github.sh and check-foss-apk.sh, run with --dry-run (nothing is published, nothing is asked of
# GitHub: gh is replaced by a stand-in that refuses every call).
# Usage: tools/release/publish-github-selftest.sh <github-apk> <foss-apk> [<other-apk>]
#   github-apk  a github release APK (e.g. one downloaded from the releases)
#   foss-apk    a foss APK (assembleFossRelease; unsigned is fine: the checks before the signature are tested)
#   other-apk   optional: an APK that is no github release (a beta, a debug or test-key build): it must be refused
set -uo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
[[ $# -ge 2 ]] || { sed -n '4,7p' "$0" >&2; exit 2; }
github="$1"; foss="$2"; other="${3:-}"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
mkdir "$work/bin"; printf '#!/bin/sh\necho "gh stand-in: not called in a self test" >&2\nexit 1\n' > "$work/bin/gh"; chmod +x "$work/bin/gh"
export PATH="$work/bin:$PATH"
commit="$(git -C "$here/../.." rev-parse --verify --quiet refs/remotes/public/main || echo HEAD)"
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
    "$here/publish-github.sh" --dry-run "$github" "$gcode" "$commit" "$work/notes.md" "$github"
expect "a foss APK given as the github APK is refused" 2 "not a github build" -- \
    "$here/publish-github.sh" --dry-run "$foss" "$fcode" "$commit" "$work/notes.md" "$foss"
if [[ "$gcode" != "$fcode" ]]; then
    expect "a foss APK of another version is refused" 2 "the foss APK's versionCode is not $gcode" -- \
        "$here/publish-github.sh" --dry-run "$github" "$gcode" "$commit" "$work/notes.md" "$foss"
fi
expect "the foss APK (or --no-foss) must be named" 2 "" -- "$here/publish-github.sh" --dry-run "$github" "$gcode" "$commit" "$work/notes.md"
expect "the commit must be named" 2 "" -- "$here/publish-github.sh" --dry-run "$github" "$gcode" "$work/notes.md" --no-foss
# A commit that is here but not on public/main (nothing written into the repository): the newest such of this checkout.
off=""
for c in $(git -C "$here/../.." rev-list --max-count=200 HEAD); do
    if ! git -C "$here/../.." merge-base --is-ancestor "$c" "$commit" 2>/dev/null; then off="$c"; break; fi
done
if [[ -n "$off" ]]; then
    expect "a commit that is not on public/main is refused" 2 "not on public/main" -- \
        "$here/publish-github.sh" --dry-run "$github" "$gcode" "$off" "$work/notes.md" --no-foss
else
    echo "skip a commit that is not on public/main (every commit here is on it)"
fi
if [[ -n "$other" ]]; then
    expect "an APK that is no github release is refused" 2 "refused" -- \
        "$here/publish-github.sh" --dry-run "$other" "$(code_of "$other")" "$commit" "$work/notes.md" --no-foss
fi
expect "the github APK alone passes (dry run, the release command printed)" 0 "gh release create v0.1.$gcode" -- \
    "$here/publish-github.sh" --dry-run "$github" "$gcode" "$commit" "$work/notes.md" --no-foss
expect "a missing foss APK is refused" 2 "no foss APK" -- \
    "$here/publish-github.sh" --dry-run "$github" "$gcode" "$commit" "$work/notes.md" "$work/none.apk"
exit $fail
