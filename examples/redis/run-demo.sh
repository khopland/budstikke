#!/bin/sh
set -eu

EXAMPLE_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
ROOT=$(CDPATH= cd -- "$EXAMPLE_DIR/../.." && pwd)

cleanup() {
  trap - INT TERM EXIT
  test -z "${SERVER_1_PID:-}" || kill "$SERVER_1_PID" 2>/dev/null || true
  test -z "${SERVER_2_PID:-}" || kill "$SERVER_2_PID" 2>/dev/null || true
  test -z "${FRONTEND_PID:-}" || kill "$FRONTEND_PID" 2>/dev/null || true
  test -z "${REDIS_STARTED:-}" || docker compose -f "$EXAMPLE_DIR/compose.yml" down
}
trap cleanup INT TERM EXIT

docker compose -f "$EXAMPLE_DIR/compose.yml" up -d --wait
REDIS_STARTED=1
"$ROOT/mvnw" -f "$ROOT/java/pom.xml" install -DskipTests
"$ROOT/mvnw" -f "$EXAMPLE_DIR/backend/pom.xml" package spring-boot:repackage -DskipTests

JAR=$(find "$EXAMPLE_DIR/backend/target" -maxdepth 1 -name '*.jar' ! -name '*.original' -print -quit)
test -n "$JAR"

INSTANCE_ID=server-1 SERVER_PORT=8080 java -jar "$JAR" &
SERVER_1_PID=$!
INSTANCE_ID=server-2 SERVER_PORT=8081 java -jar "$JAR" &
SERVER_2_PID=$!

(
  cd "$EXAMPLE_DIR/frontend"
  corepack pnpm install --frozen-lockfile
  exec corepack pnpm dev
) &
FRONTEND_PID=$!

echo "Demo starting at http://localhost:5173 (Ctrl-C stops both apps and Redis)"
wait
