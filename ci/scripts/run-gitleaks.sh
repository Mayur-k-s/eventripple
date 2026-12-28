#!/usr/bin/env sh
set -eu

GITLEAKS_IMAGE="${GITLEAKS_IMAGE:-ghcr.io/gitleaks/gitleaks:v8.30.1}"
RUN_ID="${1:-local}"
CID="er-gitleaks-${RUN_ID}"

cleanup() {
    docker rm -f "$CID" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker create --name "$CID" "$GITLEAKS_IMAGE" detect --source=/repo --redact --no-banner >/dev/null
docker cp . "${CID}:/repo"
docker start -a "$CID"
