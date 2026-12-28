#!/usr/bin/env sh
set -eu

ACTIONLINT_IMAGE="${ACTIONLINT_IMAGE:-rhysd/actionlint:1.7.12}"
RUN_ID="${1:-local}"
CID="er-actionlint-${RUN_ID}"

cleanup() {
    docker rm -f "$CID" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker create --name "$CID" --entrypoint sh -w /repo "$ACTIONLINT_IMAGE" -c 'actionlint -color .github/workflows/*.yml' >/dev/null
docker cp .github "${CID}:/repo/.github"
docker start -a "$CID"
