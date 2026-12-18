#!/usr/bin/env bash
set -euo pipefail

BENCH_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
export COMPOSE_PROJECT_NAME=urbanpulse-bench
export BENCH_UID=$(id -u) BENCH_GID=$(id -g)
export DB_PORT=15432 SERVER_PORT=18080 MANAGEMENT_PANEL_PORT=18081 PROMETHEUS_PORT=19090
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
  if "${COMPOSE[@]}" exec -T db sh -c 'template="${POSTGRES_DB}_bench_template_$1"; psql -v template="$template" -U "$POSTGRES_USER" -d postgres -tAc "SELECT 1 FROM pg_database WHERE datname = :'\''template'\''" | grep -q 1' sh "$size"; then
    "${COMPOSE[@]}" exec -T db sh -c 'template="${POSTGRES_DB}_bench_template_$1"; dropdb --if-exists -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" --template "$template" "$POSTGRES_DB"' sh "$size"
    "${COMPOSE[@]}" up -d backend >/dev/null
    wait_backend
    return
  fi
  # Migrate an empty database first, then replace only application data with
  # the snapshot. Restoring the schema before Flyway starts makes Flyway try
  # to apply V1 over tables that already exist.
  "${COMPOSE[@]}" exec -T db sh -c 'dropdb --if-exists -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" "$POSTGRES_DB"'
  "${COMPOSE[@]}" up -d backend >/dev/null
  wait_backend
  "${COMPOSE[@]}" stop backend >/dev/null
  "${COMPOSE[@]}" exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c '\''TRUNCATE TABLE "StatusChange", "Incident", "Attachment", "Category", "User", "Role", "Status", flyway_schema_history CASCADE'\''' >/dev/null
  "${COMPOSE[@]}" exec -T db sh -c 'pg_restore --data-only --disable-triggers --exit-on-error --no-owner --no-acl -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < "$BENCH_DATA/$size.dump"
  "${COMPOSE[@]}" exec -T db sh -c 'createdb -U "$POSTGRES_USER" --template "$POSTGRES_DB" "${POSTGRES_DB}_bench_template_$1"' sh "$size"
  "${COMPOSE[@]}" up -d backend >/dev/null
  wait_backend
}
