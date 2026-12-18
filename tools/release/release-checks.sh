#!/usr/bin/env bash
# The checks every public APK goes through before it is published, shared by publish-github.sh and publish-testing.sh.
# Sourced, not run: the caller has set -euo pipefail, a die() and $root (the repository's top folder).
#
#   rc_tools                    sets $aapt2 and $apksigner (Android SDK build-tools); refuses when one is missing
#   rc_not_debuggable <apk>     refuses a debuggable APK
#   rc_release_key <apk>        refuses unless the signer's SHA-256 is the release key's (pinned below, or
#                               PULSESQUARED_RELEASE_CERT_SHA256), never the repository's test key
#   rc_private_scan <apk>       refuses an APK that holds a private value (host or token), see rc_private_values
#
# Run alone for a check of local APKs (nothing is published, nothing is asked of GitHub):
#   tools/release/release-checks.sh <apk>...

# The release key's certificate (public: README.md names it; the 0.1.468 APKs carry it).
RELEASE_CERT_DEFAULT="eec0c753e1e40a4ed27792936e7056b065db3d8d4c5948c6eed0c4ce9c9cc353"

rc_tools() {
    local sdk bt
    sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}"
    bt="$(ls -d "$sdk"/build-tools/*/ 2>/dev/null | sort -V | tail -1 || true)"
    aapt2="${bt}aapt2"; apksigner="${bt}apksigner"
    [[ -n "$bt" && -x "$aapt2" ]] || die "aapt2 not found (Android SDK build-tools): the APK cannot be checked"
    [[ -x "$apksigner" ]] || die "apksigner not found (Android SDK build-tools): the APK's key cannot be checked"
}

rc_not_debuggable() {
    local manifest
    manifest="$("$aapt2" dump xmltree --file AndroidManifest.xml "$1")" || die "the manifest of $(basename "$1") could not be read"
    if grep -q 'debuggable.*\(true\|0xffffffff\)' <<<"$manifest"; then die "$(basename "$1") is a debuggable build"; fi
}

rc_release_key() {
    local certs digest want test_key
    certs="$("$apksigner" verify --print-certs "$1" 2>/dev/null)" || die "the signature of $(basename "$1") does not verify"
    digest="$(sed -n 's/.*certificate SHA-256 digest: *\([0-9a-fA-F]*\).*/\1/p' <<<"$certs" | head -1 | tr 'A-F' 'a-f')"
    want="$(tr 'A-F' 'a-f' <<<"${PULSESQUARED_RELEASE_CERT_SHA256:-$RELEASE_CERT_DEFAULT}" | tr -d ': ')"
    [[ -n "$digest" ]] || die "the certificate digest of $(basename "$1") could not be read"
    [[ "$(grep -c 'certificate SHA-256 digest' <<<"$certs")" -eq 1 ]] || die "$(basename "$1") has more than one signer"
    test_key="$(keytool -list -v -keystore "$root/app/test-debug.keystore" -storepass android 2>/dev/null \
        | sed -n 's/.*SHA256: *\([0-9A-F:]*\).*/\1/p' | head -1 | tr -d ':' | tr 'A-F' 'a-f' || true)"
    if [[ -n "$test_key" && "$digest" == "$test_key" ]]; then die "$(basename "$1") is signed with the test key"; fi
    if grep -qi "CN=Android Debug" <<<"$certs"; then die "$(basename "$1") is signed with a debug key"; fi
    [[ "$digest" == "$want" ]] || die "$(basename "$1") is not signed with the release key ($digest)"
}

# A property from a properties file (the last line wins, as Gradle reads it); empty when the file or line is not there.
rc_prop() { if [[ -f "$1" ]]; then sed -n "s/^[[:space:]]*$2[[:space:]]*=[[:space:]]*//p" "$1" | tail -1 | tr -d '\r' | sed 's/[[:space:]]*$//'; fi; }
# The host of a URL ("https://a.b:8080/x" is "a.b").
rc_host() { sed -E 's|^[a-zA-Z]+://||; s|^[^@/]*@||; s|[/:?#].*$||' <<<"$1"; }

# The private values, one per line: every host a build could take its server from (the places app/build.gradle reads
# pulsesquared.betaServer: the Gradle properties of the user and of the project, local.properties, the environment;
# and PULSESQUARED_LOG_UPLOAD_URL), and every log upload token kept on this machine. Each place is searched, not only
# the one the build would take first: the scan does not depend on how the APK was built.
rc_private_values() {
    local gradle_home="${GRADLE_USER_HOME:-$HOME/.gradle}" conf="$HOME/.config/pulsesquared" v
    {
        echo "${PULSESQUARED_PRIVATE_HOST:-}"
        for v in "$(rc_prop "$gradle_home/gradle.properties" 'pulsesquared\.betaServer')" \
                 "$(rc_prop "$root/gradle.properties" 'pulsesquared\.betaServer')" \
                 "$(rc_prop "$root/local.properties" 'pulsesquared\.betaServer')" \
                 "${PULSESQUARED_BETA_SERVER:-}" "${PULSESQUARED_LOG_UPLOAD_URL:-}"; do
            if [[ -n "$v" ]]; then rc_host "$v"; fi
        done
        true
    } | sed '/^$/d' | sort -u | sed 's/^/host /'
    {
        echo "${PULSESQUARED_PRIVATE_TOKEN:-}"
        echo "${PULSESQUARED_LOG_UPLOAD_TOKEN:-}"
        if [[ -f "$conf/log-upload-token" ]]; then tr -d ' \r\n' <"$conf/log-upload-token"; echo; fi
        if [[ -f "$conf/release.env" ]]; then sed -n "s/^\(export \)\{0,1\}PULSESQUARED_LOG_UPLOAD_TOKEN=['\"]\{0,1\}\([^'\"]*\)['\"]\{0,1\}$/\2/p" "$conf/release.env"; fi
        true
    } | sed '/^$/d' | sort -u | sed 's/^/token /'
    # Split on blanks only (read -a never globs), empty ones skipped.
    local more=()
    read -r -a more <<<"${PULSESQUARED_PRIVATE_MORE:-}" || true
    for v in "${more[@]}"; do if [[ -n "$v" ]]; then printf 'more %s\n' "$v"; fi; done
}

rc_private_scan() {
    local values found
    values="$(rc_private_values)"
    grep -q '^host ' <<<"$values" || die "no private host to search for: set PULSESQUARED_PRIVATE_HOST (or pulsesquared.betaServer)"
    grep -q '^token ' <<<"$values" || die "no token to search for: set PULSESQUARED_PRIVATE_TOKEN (or keep ~/.config/pulsesquared/log-upload-token)"
    if grep '^host ' <<<"$values" | awk 'length($2) < 4 { bad = 1 } END { exit !bad }'; then die "a private host is too short to search for"; fi
    if grep '^token ' <<<"$values" | awk 'length($2) < 16 { bad = 1 } END { exit !bad }'; then die "a token is too short to search for"; fi
    # The values go in the environment of the search only, never on a command line (ps shows those).
    found="$(RC_VALUES="$values" python3 -I - "$1" <<'PY'
import os, sys, zipfile
values = [l.split(" ", 1) for l in os.environ["RC_VALUES"].splitlines() if " " in l]
needles = [(kind, n, enc) for n, (kind, v) in enumerate(values, 1) for enc in (v.encode("utf-8"), v.encode("utf-16-le"))]
hits = set()
with zipfile.ZipFile(sys.argv[1]) as z:
    for info in z.infolist():
        data = z.read(info)
        for kind, n, enc in needles:
            if enc in data:
                hits.add("%s %d in %s" % (kind, n, info.filename))
print("\n".join(sorted(hits)))
PY
)" || die "$(basename "$1") could not be searched"
    [[ -z "$found" ]] || die "$(basename "$1") holds a private value (built with pulsesquared.builtInServer?): $(tr '\n' ' ' <<<"$found")"
}

# Run alone: every check on each APK given.
if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    set -euo pipefail
    die() { echo "refused: $*" >&2; exit 2; }
    root="$(cd "$(dirname "$0")/../.." && pwd)"
    [[ $# -ge 1 ]] || { sed -n '12,13p' "$0" >&2; exit 2; }
    rc_tools
    for a in "$@"; do
        [[ -f "$a" ]] || die "no APK at $a"
        rc_not_debuggable "$a"; rc_release_key "$a"; rc_private_scan "$a"
        echo "ok: $(basename "$a") (not debuggable, release key, no private value)"
    done
fi
