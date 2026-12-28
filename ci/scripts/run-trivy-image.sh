#!/usr/bin/env sh
set -eu

TRIVY_IMAGE="${TRIVY_IMAGE:-aquasec/trivy:0.77.0}"
TRIVY_CACHE_VOLUME="${TRIVY_CACHE_VOLUME:-eventripple-trivy-cache}"
TARGET_IMAGE="$1"

docker run --rm \
    -v /var/run/docker.sock:/var/run/docker.sock \
    -v "${TRIVY_CACHE_VOLUME}:/root/.cache/" \
    "$TRIVY_IMAGE" image \
    --scanners vuln \
    --timeout 10m \
    --severity HIGH,CRITICAL \
    --exit-code 1 \
    --no-progress \
    "$TARGET_IMAGE"
