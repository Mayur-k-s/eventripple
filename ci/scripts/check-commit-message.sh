#!/usr/bin/env sh
set -eu

PATTERN='^(feat|fix|refactor|test|docs|chore|build|ci|perf)(\([a-z0-9-]+\))?: .+'

check_subject() {
    commit="$1"
    subject=$(git log -1 --pretty=%s "$commit")
    echo "Checking commit ${commit}: ${subject}"
    if ! printf '%s\n' "$subject" | grep -Eq "$PATTERN"; then
        echo "ERROR: Commit message must follow Conventional Commits (e.g. feat(scope): ..., fix: ..., ci: ...)"
        exit 1
    fi
}

if [ "$#" -eq 2 ]; then
    base="$1"
    head="$2"
    commits=$(git rev-list --no-merges "${base}..${head}")
    if [ -z "$commits" ]; then
        echo "No non-merge commits found in ${base}..${head}."
        exit 0
    fi
    for c in $commits; do
        check_subject "$c"
    done
else
    check_subject HEAD
fi

echo "Commit message check passed."
