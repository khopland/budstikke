#!/bin/sh
# Runs the load test in Docker: two nodes, Redis, nginx and the client. Options go to the client.
set -eu
cd "$(dirname -- "$0")"
../mvnw -q --batch-mode --no-transfer-progress -f ../java/pom.xml install -Pwith-examples -DskipTests
compose() { docker compose -f deploy/compose.yml "$@"; }
trap 'compose --profile client down --volumes' EXIT
trap 'exit 130' INT TERM
compose up -d --wait
compose run --rm client "$@"
