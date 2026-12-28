#!/usr/bin/env sh
set -eu

NODE_IMAGE="${NODE_IMAGE:-node:22.20.0-bookworm-slim}"
RUN_ID="${1:-local}"
FRONTEND_DIR="${FRONTEND_DIR:-frontend}"
CID="er-frontend-${RUN_ID}"

cleanup() {
    docker rm -f "$CID" >/dev/null 2>&1 || true
}
trap cleanup EXIT

docker create \
    --name "$CID" \
    -w /app \
    -e CI=true \
    -e PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD=1 \
    "$NODE_IMAGE" \
    sh -eu -c 'npm ci && npm run typecheck && npm run test:coverage && npm run build' >/dev/null

for item in package.json package-lock.json index.html tsconfig.json vite.config.ts vitest.config.ts src; do
    docker cp "${FRONTEND_DIR}/${item}" "${CID}:/app/${item}"
done

docker start -a "$CID"
