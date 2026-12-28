#!/usr/bin/env sh
set +x
set -eu

BACKEND_IMAGE="$1"
RUN_ID="${2:-local}"
MYSQL_IMAGE="${MYSQL_IMAGE:-mysql:8.4.13.1}"
RABBITMQ_IMAGE="${RABBITMQ_IMAGE:-rabbitmq:4.4.2-management}"

SMOKE_NET="er-smoke-${RUN_ID}"
SMOKE_MYSQL="er-smoke-mysql-${RUN_ID}"
SMOKE_RABBIT="er-smoke-rabbit-${RUN_ID}"
SMOKE_APP="er-smoke-app-${RUN_ID}"

cleanup() {
    docker rm -f "$SMOKE_APP" "$SMOKE_MYSQL" "$SMOKE_RABBIT" >/dev/null 2>&1 || true
    docker network rm "$SMOKE_NET" >/dev/null 2>&1 || true
}
trap cleanup EXIT

DB_PASS=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
ROOT_PASS=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
MQ_PASS=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
JWT_KEY=$(head -c 36 /dev/urandom | od -An -tx1 | tr -d ' \n')

docker network create "$SMOKE_NET" >/dev/null

docker run -d --name "$SMOKE_MYSQL" --network "$SMOKE_NET" \
    -e MYSQL_DATABASE=eventripple_smoke \
    -e MYSQL_USER=smoke \
    -e MYSQL_PASSWORD="$DB_PASS" \
    -e MYSQL_ROOT_PASSWORD="$ROOT_PASS" \
    "$MYSQL_IMAGE" >/dev/null

docker run -d --name "$SMOKE_RABBIT" --network "$SMOKE_NET" \
    -e RABBITMQ_DEFAULT_USER=smoke \
    -e RABBITMQ_DEFAULT_PASS="$MQ_PASS" \
    "$RABBITMQ_IMAGE" >/dev/null

echo "Waiting for ephemeral MySQL..."
i=0
until docker exec -e MYSQL_PWD="$ROOT_PASS" "$SMOKE_MYSQL" mysqladmin ping -h 127.0.0.1 -u root --silent >/dev/null 2>&1; do
    i=$((i + 1))
    if [ "$i" -ge 30 ]; then
        echo "Ephemeral MySQL did not become healthy"
        exit 1
    fi
    sleep 2
done

echo "Waiting for ephemeral RabbitMQ..."
i=0
until docker exec "$SMOKE_RABBIT" rabbitmq-diagnostics -q ping >/dev/null 2>&1; do
    i=$((i + 1))
    if [ "$i" -ge 30 ]; then
        echo "Ephemeral RabbitMQ did not become healthy"
        exit 1
    fi
    sleep 2
done

docker run -d --name "$SMOKE_APP" --network "$SMOKE_NET" \
    -e SPRING_PROFILES_ACTIVE=dev \
    -e SERVER_PORT=8080 \
    -e DB_HOST="$SMOKE_MYSQL" \
    -e DB_PORT=3306 \
    -e DB_NAME=eventripple_smoke \
    -e DB_USER=smoke \
    -e DB_PASSWORD="$DB_PASS" \
    -e RABBITMQ_HOST="$SMOKE_RABBIT" \
    -e RABBITMQ_PORT=5672 \
    -e RABBITMQ_USER=smoke \
    -e RABBITMQ_PASSWORD="$MQ_PASS" \
    -e JWT_SECRET="$JWT_KEY" \
    -e EVENTRIPPLE_NOTIFY_MODE=mock \
    "$BACKEND_IMAGE" >/dev/null

echo "Waiting for ephemeral EventRipple app..."
i=0
until docker exec "$SMOKE_APP" curl -fsS http://127.0.0.1:8080/actuator/health/readiness 2>/dev/null | grep -q '"status":"UP"'; do
    i=$((i + 1))
    if [ "$i" -ge 45 ]; then
        echo "Smoke app failed readiness check:"
        docker logs --tail 60 "$SMOKE_APP" || true
        exit 1
    fi
    sleep 2
done

echo "Readiness:"
docker exec "$SMOKE_APP" curl -fsS http://127.0.0.1:8080/actuator/health/readiness
echo ""
echo "Health:"
HEALTH=$(docker exec "$SMOKE_APP" curl -fsS http://127.0.0.1:8080/actuator/health)
echo "$HEALTH" | grep -q '"status":"UP"' || { echo "Health not UP: $HEALTH"; exit 1; }
echo "Smoke test passed with status UP (no dev data touched)."
