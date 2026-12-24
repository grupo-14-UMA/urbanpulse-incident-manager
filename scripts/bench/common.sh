#!/usr/bin/env bash
set -euo pipefail

BENCH_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
export COMPOSE_PROJECT_NAME=urbanpulse-bench
export BENCH_UID=$(id -u) BENCH_GID=$(id -g)
export DB_PORT=15432 SERVER_PORT=18080 MANAGEMENT_PANEL_PORT=18081 PROMETHEUS_PORT=19090 GRAFANA_PORT=13000
BENCH_DATA="$BENCH_ROOT/data/bench"
COMPOSE=(docker compose -f "$BENCH_ROOT/docker-compose.yml" -f "$BENCH_ROOT/docker-compose.benchmark.yml")

size_count() {
  case "$1" in
    1k) echo 1000 ;;
    10k) echo 10000 ;;
    100k) echo 100000 ;;
    1m) echo 1000000 ;;
    *) echo "Size must be 1k, 10k, 100k or 1m" >&2; return 2 ;;
  esac
}

wait_backend() {
  local attempt
  for attempt in $(seq 1 90); do
    if "${COMPOSE[@]}" exec -T backend sh -c 'curl --fail --silent --output /dev/null "http://127.0.0.1:${MANAGEMENT_SERVER_PORT:-8081}/actuator/health"' 2>/dev/null; then
      return
    fi
    sleep 2
  done
  echo 'Backend health check timed out' >&2
  return 1
}

restore_dump() {
  local size=$1
  test -s "$BENCH_DATA/$size.dump" || { echo "Missing $BENCH_DATA/$size.dump; run prepare.sh" >&2; return 1; }
  "${COMPOSE[@]}" stop backend >/dev/null
  # pg_restore cleans all database objects and recreates the exact saved snapshot.
  "${COMPOSE[@]}" exec -T db sh -c 'pg_restore --exit-on-error --clean --if-exists --no-owner --no-acl -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < "$BENCH_DATA/$size.dump"
  "${COMPOSE[@]}" up -d backend >/dev/null
  wait_backend
}
