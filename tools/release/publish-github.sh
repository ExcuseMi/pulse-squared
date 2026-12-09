#!/usr/bin/env bash
# Publish a github-flavor release APK as a GitHub release of ExcuseMi/pulse-squared, the way the github build's updater
# reads it (GitHubReleaseSource): tag v0.1.<versionCode>, asset pulse-squared-0.1.<versionCode>.apk and its
# pulse-squared-0.1.<versionCode>.apk.sha256 (sha256sum's line); the SHA-256 is also added to the notes.
#
# Usage: tools/release/publish-github.sh [--dry-run] <apk> <version> <notes-file>
#   apk         the signed github release APK (./gradlew assembleGithubRelease with the release key:
#               app/build/outputs/apk/github/release/app-github-release.apk)
#   version     0.1.N or N, N being the APK's versionCode
#   notes-file  the release notes (Markdown)
#   --dry-run   check and print the gh command, publish nothing
# Needs gh (logged in with write access to the repository), sha256sum and aapt2 from the Android SDK build-tools (the
# APK must be a github build: its channel marker, nothing of the testing build); apksigner is used when it is found.
set -euo pipefail

REPO="ExcuseMi/pulse-squared"
die() { echo "refused: $*" >&2; exit 2; }

dry=0
if [[ "${1:-}" == "--dry-run" ]]; then dry=1; shift; fi
[[ $# -eq 3 ]] || { sed -n '6,14p' "$0" >&2; exit 2; }
apk="$1"; version="$2"; notes="$3"

[[ -f "$apk" ]] || die "no APK at $apk"
[[ -f "$notes" ]] || die "no notes file at $notes"
[[ "$version" =~ ^[0-9]+$ ]] && version="0.1.$version"
[[ "$version" =~ ^0\.1\.([0-9]+)$ ]] || die "version $version is not 0.1.N"
code="${BASH_REMATCH[1]}"
tag="v$version"
name="pulse-squared-$version.apk"

# The Android SDK's tools, newest build-tools first.
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
tool() { ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -1 | sed "s|/\$|/$1|"; }
aapt2="$(tool aapt2)"; apksigner="$(tool apksigner)"

if [[ -x "$aapt2" ]]; then
    badging="$("$aapt2" dump badging "$apk")"
    have_code="$(sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" <<<"$badging" | head -1)"
    have_name="$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<<"$badging" | head -1)"
    [[ "$have_code" == "$code" ]] || die "the APK's versionCode is $have_code, not $code"
    [[ "$have_name" == "$version" ]] || die "the APK's versionName is $have_name, not $version"
    # The github build's own marker (app/src/github/AndroidManifest.xml), and nothing of the testing build: the beta APK
    # has the same id, key and updater, and would bring log upload and remote help to every github install.
    manifest="$("$aapt2" dump xmltree --file AndroidManifest.xml "$apk")" || die "the APK's manifest could not be read"
    grep -q "REQUEST_INSTALL_PACKAGES" <<<"$("$aapt2" dump permissions "$apk")" || die "not a github build (no updater permission)"
    channel="$(grep -A2 'io.github.excusemi.pulsesquared.CHANNEL' <<<"$manifest" | sed -n 's/.*android:value[^=]*="\([^"]*\)".*/\1/p' | head -1 || true)" 
    [[ "$channel" == "github" ]] || die "not a github build (channel marker '${channel:-none}', not github)"
    grep -q "remotehelp\|RemoteSessionReceiver" <<<"$manifest" && die "not a github build (the testing build's remote help is in it)"
else
    die "aapt2 not found (Android SDK build-tools): the APK cannot be checked to be a github build"
fi
if [[ -x "$apksigner" ]]; then
    certs="$("$apksigner" verify --print-certs "$apk")" || die "the APK's signature does not verify"
    grep -qi "CN=Android Debug" <<<"$certs" && die "the APK is signed with the debug key"
else
    echo "apksigner not found: the APK's signature is not checked" >&2
fi

gh release view "$tag" --repo "$REPO" >/dev/null 2>&1 && die "release $tag exists already"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cp "$apk" "$work/$name"
(cd "$work" && sha256sum "$name" > "$name.sha256")
sha="$(cut -d' ' -f1 "$work/$name.sha256")"
{ cat "$notes"; printf '\n\nSHA-256 (%s): %s\n' "$name" "$sha"; } > "$work/notes.md"

target="$(git -C "$(dirname "$0")/../.." rev-parse HEAD)"
cmd=(gh release create "$tag" --repo "$REPO" --target "$target" --title "Pulse Squared $version"
     --notes-file "$work/notes.md" --latest "$work/$name" "$work/$name.sha256")
if [[ $dry -eq 1 ]]; then
    printf '%q ' "${cmd[@]}"; echo
    echo "sha256 $sha"
    exit 0
fi
"${cmd[@]}"
echo "published $tag: $name ($sha)"
