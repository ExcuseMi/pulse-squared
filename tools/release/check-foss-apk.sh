#!/usr/bin/env bash
# Check that an APK is the foss build: its channel marker says foss, it asks for no install permission (no updater) and
# holds no Google Play services, Play Core or Firebase classes. The same rules as app/build.gradle's CheckFossApk.
#
# Usage: tools/release/check-foss-apk.sh <apk>     exit 0: a foss APK; 2: refused, with the reason
# Needs unzip and aapt2 from the Android SDK build-tools (ANDROID_HOME, ANDROID_SDK_ROOT or ~/Android/Sdk).
set -euo pipefail
die() { echo "refused: $*" >&2; exit 2; }

[[ $# -eq 1 ]] || { sed -n '5,6p' "$0" >&2; exit 2; }
apk="$1"
[[ -f "$apk" ]] || die "no APK at $apk"

sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
aapt2="$(ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -1)aapt2"
[[ -x "$aapt2" ]] || die "aapt2 not found (Android SDK build-tools)"

manifest="$("$aapt2" dump xmltree --file AndroidManifest.xml "$apk")" || die "the APK's manifest could not be read"
channel="$(grep -A2 'io.github.excusemi.pulsesquared.CHANNEL' <<<"$manifest" | sed -n 's/.*android:value[^=]*="\([^"]*\)".*/\1/p' | head -1 || true)"
[[ "$channel" == "foss" ]] || die "not a foss build (channel marker '${channel:-none}', not foss)"
grep -q "REQUEST_INSTALL_PACKAGES" <<<"$("$aapt2" dump permissions "$apk")" && die "not a foss build (it asks for REQUEST_INSTALL_PACKAGES)"
for c in com/google/android/gms/ com/google/firebase/ com/google/android/play/; do
    # A count, not grep -q: an early exit would break unzip's pipe and hide the match under pipefail.
    [[ "$(unzip -p "$apk" 'classes*.dex' | grep -ac "L$c" || true)" -gt 0 ]] && die "not a foss build (it holds ${c//\//.} classes)"
done
echo "foss APK: $(basename "$apk")"
