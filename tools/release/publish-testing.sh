#!/usr/bin/env bash
# Publish a beta release APK as the one rolling GitHub pre-release "testing" of ExcuseMi/pulse-squared, the way the beta
# build's updater reads it (GitHubReleaseSource.testing): tag testing (moved to the given commit), marked pre-release and
# never latest, assets pulse-squared-testing-<versionCode>.apk and its .sha256 (sha256sum's line); the SHA-256 is also
# added to the notes. The assets of the beta before are removed, so the release holds one beta only.
#
# Usage: tools/release/publish-testing.sh [--dry-run] <apk> <versionCode> <commit> <notes-file>
#   apk          the signed beta release APK, built WITHOUT -Ppulsesquared.builtInServer (assembleBetaRelease with the
#                release key: app/build/outputs/apk/beta/release/app-beta-release.apk)
#   versionCode  the APK's versionCode (its versionName must be 0.1.<versionCode>); newer than the beta published now
#   commit       the commit the tag moves to (pushed to the repository already)
#   notes-file   the release notes (Markdown)
#   --dry-run    check and print the gh commands, publish nothing
#
# The APK is public: it is refused when it holds a private value. Each value below is searched for in every file of the
# APK (dex, resources, assets), as UTF-8 and as UTF-16:
#   PULSESQUARED_PRIVATE_HOST   the own server's host (default: the host of pulsesquared.betaServer in local.properties
#                               or PULSESQUARED_BETA_SERVER); required: no host to search for, no publish
#   PULSESQUARED_PRIVATE_TOKEN  the log upload token (default: PULSESQUARED_LOG_UPLOAD_TOKEN)
#   PULSESQUARED_PRIVATE_MORE   more values, separated by spaces
# The signature must be the release key's: PULSESQUARED_RELEASE_CERT_SHA256 (default: the one README.md names), never
# the test key (app/test-debug.keystore).
# Needs gh (logged in with write access to the repository), git, python3, sha256sum, keytool, and aapt2 and apksigner
# from the Android SDK build-tools.
set -euo pipefail

REPO="ExcuseMi/pulse-squared"
TAG="testing"
RELEASE_CERT_DEFAULT="eec0c753e1e40a4ed27792936e7056b065db3d8d4c5948c6eed0c4ce9c9cc353"
die() { echo "refused: $*" >&2; exit 2; }

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
dry=0
if [[ "${1:-}" == "--dry-run" ]]; then dry=1; shift; fi
[[ $# -eq 4 ]] || { sed -n '7,13p' "$0" >&2; exit 2; }
apk="$1"; code="$2"; commit="$3"; notes="$4"

[[ -f "$apk" ]] || die "no APK at $apk"
[[ -f "$notes" ]] || die "no notes file at $notes"
[[ "$code" =~ ^[0-9]+$ && "$code" -gt 0 ]] || die "versionCode $code is not a number"
version="0.1.$code"
name="pulse-squared-$TAG-$code.apk"

# The Android SDK's tools, newest build-tools first.
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
tool() { ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -1 | sed "s|/\$|/$1|"; }
aapt2="$(tool aapt2)"; apksigner="$(tool apksigner)"
[[ -x "$aapt2" ]] || die "aapt2 not found (Android SDK build-tools): the APK cannot be checked to be a beta build"
[[ -x "$apksigner" ]] || die "apksigner not found (Android SDK build-tools): the APK's key cannot be checked"

# A beta build of this versionCode.
badging="$("$aapt2" dump badging "$apk")"
have_code="$(sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p" <<<"$badging" | head -1)"
have_name="$(sed -n "s/.*versionName='\([^']*\)'.*/\1/p" <<<"$badging" | head -1)"
[[ "$have_code" == "$code" ]] || die "the APK's versionCode is $have_code, not $code"
[[ "$have_name" == "$version" ]] || die "the APK's versionName is $have_name, not $version"
manifest="$("$aapt2" dump xmltree --file AndroidManifest.xml "$apk")" || die "the APK's manifest could not be read"
channel="$(grep -A2 'io.github.excusemi.pulsesquared.CHANNEL' <<<"$manifest" | sed -n 's/.*android:value[^=]*="\([^"]*\)".*/\1/p' | head -1 || true)"
[[ "$channel" == "beta" ]] || die "not a beta build (channel marker '${channel:-none}', not beta)"
grep -q "REQUEST_INSTALL_PACKAGES" <<<"$("$aapt2" dump permissions "$apk")" || die "not a beta build (no updater permission)"
grep -q 'debuggable.*\(true\|0xffffffff\)' <<<"$manifest" && die "the APK is a debug build"

# The release key, never the test key.
certs="$("$apksigner" verify --print-certs "$apk" 2>/dev/null)" || die "the APK's signature does not verify"
digest="$(sed -n 's/.*certificate SHA-256 digest: *\([0-9a-fA-F]*\).*/\1/p' <<<"$certs" | head -1 | tr 'A-F' 'a-f')"
want="$(tr 'A-F' 'a-f' <<<"${PULSESQUARED_RELEASE_CERT_SHA256:-$RELEASE_CERT_DEFAULT}" | tr -d ': ')"
test_key="$(keytool -list -v -keystore "$root/app/test-debug.keystore" -storepass android 2>/dev/null \
    | sed -n 's/.*SHA256: *\([0-9A-F:]*\).*/\1/p' | head -1 | tr -d ':' | tr 'A-F' 'a-f' || true)"
[[ -n "$digest" ]] || die "the APK's certificate digest could not be read"
[[ -n "$test_key" && "$digest" == "$test_key" ]] && die "the APK is signed with the test key"
[[ "$digest" == "$want" ]] || die "the APK is not signed with the release key ($digest)"

# No private value anywhere in the APK.
prop() { [[ -f "$root/local.properties" ]] && sed -n "s/^$1=//p" "$root/local.properties" | tail -1 || true; }
server="${PULSESQUARED_BETA_SERVER:-$(prop 'pulsesquared\.betaServer')}"
host="${PULSESQUARED_PRIVATE_HOST:-$(sed -E 's|^[a-zA-Z]+://||; s|[/:].*$||' <<<"$server")}"
token="${PULSESQUARED_PRIVATE_TOKEN:-${PULSESQUARED_LOG_UPLOAD_TOKEN:-}}"
[[ -n "$host" ]] || die "no private host to search for: set PULSESQUARED_PRIVATE_HOST (or pulsesquared.betaServer)"
[[ ${#host} -ge 4 ]] || die "the private host '$host' is too short to search for"
[[ -n "$token" ]] || echo "warning: no token to search for (PULSESQUARED_PRIVATE_TOKEN or PULSESQUARED_LOG_UPLOAD_TOKEN)" >&2
read -r -a more <<<"${PULSESQUARED_PRIVATE_MORE:-}"
found="$(python3 -I - "$apk" "$host" ${token:+"$token"} "${more[@]}" <<'PY'
import sys, zipfile
apk, values = sys.argv[1], [v for v in sys.argv[2:] if v]
needles = [(i, enc) for i, v in enumerate(values) for enc in (v.encode("utf-8"), v.encode("utf-16-le"))]
hits = set()
with zipfile.ZipFile(apk) as z:
    for info in z.infolist():
        data = z.read(info)
        for i, enc in needles:
            if enc in data:
                hits.add("value %d in %s" % (i + 1, info.filename))
print("\n".join(sorted(hits)))
PY
)" || die "the APK could not be searched"
[[ -z "$found" ]] || die "the APK holds a private value (built with pulsesquared.builtInServer?): $(tr '\n' ' ' <<<"$found")"

# The commit, and a versionCode newer than the beta published now (the updater offers only a newer one).
target="$(git -C "$root" rev-parse --verify "$commit^{commit}")" || die "no commit $commit here"
exists=0
if current="$(gh release view "$TAG" --repo "$REPO" --json assets,isPrerelease -q '.' 2>/dev/null)"; then
    exists=1
    old_assets="$(python3 -I -c 'import json,sys; [print(a["name"]) for a in json.load(sys.stdin)["assets"]]' <<<"$current")"
    old_code="$(sed -n "s/^pulse-squared-$TAG-\([0-9]*\)\.apk$/\1/p" <<<"$old_assets" | sort -n | tail -1)"
    [[ -z "$old_code" || "$code" -gt "$old_code" ]] || die "versionCode $code is not newer than the published beta $old_code"
fi

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cp "$apk" "$work/$name"
(cd "$work" && sha256sum "$name" > "$name.sha256")
sha="$(cut -d' ' -f1 "$work/$name.sha256")"
{ cat "$notes"; printf '\n\nBeta %s (versionCode %s), commit %s\n\nSHA-256 (%s): %s\n' "$version" "$code" "$target" "$name" "$sha"; } > "$work/notes.md"
title="Pulse Squared beta $version"

# The steps. An existing release: the tag moves to the commit, then the notes, the new APK goes up and only then the
# old one is removed (the release never stands without an APK). None yet: one create.
cmds=()
add() { cmds+=("$(printf '%q ' "$@")"); }
if [[ $exists -eq 1 ]]; then
    add gh api -X PATCH "repos/$REPO/git/refs/tags/$TAG" -f sha="$target" -F force=true --silent
    add gh release edit "$TAG" --repo "$REPO" --target "$target" --title "$title" --notes-file "$work/notes.md" --prerelease --latest=false
    add gh release upload "$TAG" --repo "$REPO" "$work/$name" "$work/$name.sha256"
    while IFS= read -r a; do
        if [[ -n "$a" && "$a" != "$name" && "$a" != "$name.sha256" ]]; then add gh release delete-asset "$TAG" "$a" --repo "$REPO" --yes; fi
    done <<<"$old_assets"
else
    add gh release create "$TAG" --repo "$REPO" --target "$target" --title "$title" --notes-file "$work/notes.md" \
        --prerelease --latest=false "$work/$name" "$work/$name.sha256"
fi

if [[ $dry -eq 1 ]]; then
    for c in "${cmds[@]}"; do echo "$c"; done
    echo "sha256 $sha"
    exit 0
fi
for c in "${cmds[@]}"; do eval "$c"; done
echo "published $TAG: $name ($sha) at $target"
