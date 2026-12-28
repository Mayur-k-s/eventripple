#!/usr/bin/env sh
set -eu

BACKEND_IMAGE="${1:?Usage: $0 <image-tag>}"
docker build -t "$BACKEND_IMAGE" backend
