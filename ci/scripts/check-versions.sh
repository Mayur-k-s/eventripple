#!/usr/bin/env sh
set -eu

target="${1:-all}"

case "$target" in
    backend)
        (cd backend && ./mvnw -B enforcer:enforce)
        ;;
    sample-apps)
        (cd sample-apps && ./mvnw -B enforcer:enforce)
        ;;
    all)
        (cd backend && ./mvnw -B enforcer:enforce)
        (cd sample-apps && ./mvnw -B enforcer:enforce)
        ;;
    *)
        echo "Usage: $0 [backend|sample-apps|all]" >&2
        exit 2
        ;;
esac
