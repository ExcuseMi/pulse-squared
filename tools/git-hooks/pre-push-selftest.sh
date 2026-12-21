#!/usr/bin/env bash
# The pre-push guard against private history, on a throwaway repo pair (nothing is pushed anywhere else).
# Usage: tools/git-hooks/pre-push-selftest.sh
set -uo pipefail
hook="$(cd "$(dirname "$0")" && pwd)/pre-push"
work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
export GIT_AUTHOR_NAME=t GIT_AUTHOR_EMAIL=t@t GIT_COMMITTER_NAME=t GIT_COMMITTER_EMAIL=t@t
git init -q --bare "$work/public.git"
git init -q -b main "$work/repo"; cd "$work/repo"
git remote add public "$work/public.git"
ln -sf "$hook" .git/hooks/pre-push
fail=0
expect() { # expect WHAT 0|1 -- COMMAND...
    local what="$1" want="$2"; shift 3
    if "$@" >/dev/null 2>&1; then rc=0; else rc=1; fi
    if [[ $rc -eq $want ]]; then echo "ok   $what"; else echo "FAIL $what (exit $rc)"; fail=1; fi
}
echo a > f; git add f; git commit -qm "Pulse Squared 0.1.1"
git push -q --no-verify public main:testing && git fetch -q public
# Private history: two commits the public repo does not have.
echo b > f; git commit -qam "private: work in progress"; echo c > f; git commit -qam "private: more"
expect "two private commits to a branch are refused" 1 -- git push public HEAD:testing
expect "private history to a new branch is refused" 1 -- git push public HEAD:refs/heads/leak
expect "private history as a tag is refused" 1 -- git push public HEAD:refs/tags/leak
snap="$(git commit-tree "HEAD^{tree}" -p refs/remotes/public/testing -m "Pulse Squared 0.1.2")"
expect "a snapshot onto public/testing goes" 0 -- git push public "$snap:refs/heads/testing"
git fetch -q public
merge="$(git commit-tree "HEAD^{tree}" -p refs/remotes/public/testing -p HEAD -m "Pulse Squared 0.1.3")"
expect "a snapshot with a second parent is refused" 1 -- git push public "$merge:refs/heads/testing"
stale="$(git commit-tree "HEAD^{tree}" -p "$snap^" -m "Pulse Squared 0.1.3")"
expect "a snapshot onto an old tip is refused" 1 -- git push public "$stale:refs/heads/testing"
signed="$(printf 'Pulse Squared 0.1.3\n\nCo-Authored-By: someone <noreply@anthropic.com>\n' | git commit-tree "HEAD^{tree}" -p refs/remotes/public/testing -F -)"
expect "a snapshot with an attribution line is refused" 1 -- git push public "$signed:refs/heads/testing"
# Someone else moved public/testing: the tracking here is stale and the message says to fetch.
git clone -q -b testing "$work/public.git" "$work/other"
(cd "$work/other" && echo d > f && git commit -qam "Pulse Squared 0.1.4" && git push -q origin HEAD:testing)
late="$(git commit-tree "HEAD^{tree}" -p refs/remotes/public/testing -m "Pulse Squared 0.1.4")"
expect "a push on a stale tracking is refused" 1 -- git push public "$late:refs/heads/testing"
msg="$(git push public "$late:refs/heads/testing" 2>&1)"
if [[ "$msg" == *"run git fetch public"* ]]; then echo "ok   the stale tracking says to fetch"; else echo "FAIL the stale tracking says to fetch: $msg"; fail=1; fi
git fetch -q public
expect "a tag on a public commit goes" 0 -- git push public "$snap:refs/tags/testing-v2"
expect "another remote is not checked" 0 -- bash -c "printf 'refs/heads/main %s refs/heads/main 0000000000000000000000000000000000000000\n' $(git rev-parse HEAD) | '$hook' origin https://example.invalid/other.git"
exit $fail
