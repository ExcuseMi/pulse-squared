#!/usr/bin/env bash
# Publish a beta release APK as the one rolling GitHub pre-release "testing" of ExcuseMi/pulse-squared, the way the beta
# build's updater reads it (GitHubReleaseSource.testing): tag testing (moved to the given commit), marked pre-release and
# never latest, assets pulse-squared-testing-<versionCode>.apk and its .sha256 (sha256sum's line); the SHA-256 is also
# added to the notes. The assets of the beta before are removed, so the release holds one beta only.
#
# Usage: tools/release/publish-testing.sh [--dry-run] <apk> <versionCode> <commit> <notes-file>
#   apk          the signed beta release APK, built WITHOUT -Ppulsesquared.builtInServer (assembleBetaRelease with the
#                release key: app/build/outputs/apk/beta/release/app-beta-release.apk)
#   versionCode  the APK's versionCode (its versionName must be 0.1.<versionCode>); newer than the beta published now,
#                or equal to it to finish a run that broke off (then the published APK must be this same file)
#   commit       the commit the tag moves to: on public/testing or public/main as last fetched here (git fetch public)
#   notes-file   the release notes (Markdown)
#   --dry-run    check and print the gh commands, publish nothing
#
# The APK is public: it goes through release-checks.sh (not debuggable; signed with the release key, pinned there or
# PULSESQUARED_RELEASE_CERT_SHA256, never the test key app/test-debug.keystore; no private value: every host the build
# could take its server from, as app/build.gradle reads pulsesquared.betaServer, and PULSESQUARED_LOG_UPLOAD_URL's,
# and every log upload token kept here, searched in every file of the APK as UTF-8 and UTF-16; PULSESQUARED_PRIVATE_HOST,
# PULSESQUARED_PRIVATE_TOKEN and PULSESQUARED_PRIVATE_MORE add values).
# Needs gh (logged in with write access to the repository), git, python3, sha256sum, keytool, and aapt2 and apksigner
# from the Android SDK build-tools.
set -euo pipefail

REPO="ExcuseMi/pulse-squared"
TAG="testing"
die() { echo "refused: $*" >&2; exit 2; }

here="$(cd "$(dirname "$0")" && pwd)"
root="$(cd "$here/../.." && pwd)"
# shellcheck source=release-checks.sh
source "$here/release-checks.sh"
dry=0
if [[ "${1:-}" == "--dry-run" ]]; then dry=1; shift; fi
[[ $# -eq 4 ]] || { sed -n '7,14p' "$0" >&2; exit 2; }
apk="$1"; code="$2"; commit="$3"; notes="$4"

[[ -f "$apk" ]] || die "no APK at $apk"
[[ -f "$notes" ]] || die "no notes file at $notes"
[[ "$code" =~ ^[0-9]+$ && "$code" -gt 0 ]] || die "versionCode $code is not a number"
version="0.1.$code"
name="pulse-squared-$TAG-$code.apk"

rc_tools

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
rc_not_debuggable "$apk"

# The release key, never the test key; no private value anywhere in the APK.
rc_release_key "$apk"
rc_private_scan "$apk"

# The commit: here and on the public repository's testing (or main) branch as last fetched (git fetch public first).
target="$(git -C "$root" rev-parse --verify "$commit^{commit}")" || die "no commit $commit here"
on_public=0
for ref in refs/remotes/public/testing refs/remotes/public/main; do
    if git -C "$root" rev-parse --verify --quiet "$ref" >/dev/null && git -C "$root" merge-base --is-ancestor "$target" "$ref"; then on_public=1; fi
done
[[ $on_public -eq 1 ]] || die "commit $commit is not on public/testing or public/main (push it, then git fetch public)"

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
cp "$apk" "$work/$name"
(cd "$work" && sha256sum "$name" > "$name.sha256")
sha="$(cut -d' ' -f1 "$work/$name.sha256")"

# A versionCode newer than the beta published now (the updater offers only a newer one). The same versionCode only to
# finish a run that broke off: the APK published under it must be this very file (same SHA-256); then its upload is
# done again over the old one (--clobber) and the rest follows.
exists=0
if current="$(gh release view "$TAG" --repo "$REPO" --json assets,isPrerelease -q '.' 2>/dev/null)"; then
    exists=1
    old_assets="$(python3 -I -c 'import json,sys; [print(a["name"]) for a in json.load(sys.stdin)["assets"]]' <<<"$current")"
    old_code="$(sed -n "s/^pulse-squared-$TAG-\([0-9]*\)\.apk$/\1/p" <<<"$old_assets" | sort -n | tail -1)"
    if [[ -n "$old_code" && "$code" -eq "$old_code" ]]; then
        mkdir "$work/published"
        gh release download "$TAG" --repo "$REPO" --pattern "$name" --dir "$work/published" >/dev/null 2>&1 \
            || die "versionCode $code is published already and its APK could not be read to compare"
        published_sha="$(sha256sum "$work/published/$name" | cut -d' ' -f1)"
        [[ "$published_sha" == "$sha" ]] || die "versionCode $code is published already with another APK (sha $published_sha); build a newer versionCode"
        echo "versionCode $code is published already as this same APK: finishing that run"
    else
        [[ -z "$old_code" || "$code" -gt "$old_code" ]] || die "versionCode $code is not newer than the published beta $old_code"
    fi
fi
{ cat "$notes"; printf '\n\nBeta %s (versionCode %s), commit %s\n\nSHA-256 (%s): %s\n' "$version" "$code" "$target" "$name" "$sha"; } > "$work/notes.md"
title="Pulse Squared beta $version"

# The steps. An existing release: the tag moves to the commit, then the notes, the new APK goes up and only then the
# old one is removed (the release never stands without an APK). None yet: one create.
cmds=()
add() { cmds+=("$(printf '%q ' "$@")"); }
if [[ $exists -eq 1 ]]; then
    add gh api -X PATCH "repos/$REPO/git/refs/tags/$TAG" -f sha="$target" -F force=true --silent
    add gh release edit "$TAG" --repo "$REPO" --target "$target" --title "$title" --notes-file "$work/notes.md" --prerelease --latest=false
    # --clobber replaces an asset of the same name (a run that broke off). Should this upload break off too, the release
    # may hold no APK of this versionCode for a moment; the next run then finds the older code (or none) and uploads
    # as new, so running it again recovers. The updater refuses a download that does not match the notes' sha.
    add gh release upload "$TAG" --repo "$REPO" "$work/$name" "$work/$name.sha256" --clobber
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
