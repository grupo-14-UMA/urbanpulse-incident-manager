#!/usr/bin/env bash
set -euo pipefail

BENCH_ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
if command -v cygpath >/dev/null 2>&1; then
  BENCH_ROOT=$(cygpath -m "$BENCH_ROOT")
fi
# The checkout of the measured version: this one, or for example a worktree of v0.3.0. Its backend, its
# docker-compose.yml and its dataset are used; the scripts, the k6 tests and the limits are always these.
BENCH_APP_DIR=$(cd "${BENCH_APP_DIR:-$BENCH_ROOT}" && pwd)
BENCH_RESULTS=${BENCH_RESULTS:-$BENCH_ROOT/docs/benchmarks/results}
mkdir -p "$BENCH_RESULTS"
BENCH_RESULTS=$(cd "$BENCH_RESULTS" && pwd)
if command -v cygpath >/dev/null 2>&1; then
  BENCH_APP_DIR=$(cygpath -m "$BENCH_APP_DIR")
  BENCH_RESULTS=$(cygpath -m "$BENCH_RESULTS")
  export MSYS_NO_PATHCONV=1
fi
export BENCH_ROOT BENCH_RESULTS

# The last migration names the dumps and the templates: one of another schema is never restored.
BENCH_SCHEMA=$(ls "$BENCH_APP_DIR/src/backend/src/main/resources/db/migration" | sed -n 's/^V\([0-9]*\)__.*/\1/p' | sort -n | tail -n 1)
# How an incident is registered: with a report since V13, directly before.
if [[ -z "${BENCH_API:-}" ]]; then
  if (( BENCH_SCHEMA >= 13 )); then BENCH_API=reports; else BENCH_API=incidents; fi
fi
# Each version has its own image, and none replaces the one of the development environment.
export BENCH_IMAGE_TAG="v$BENCH_SCHEMA"
# A worktree has no .env.
export COMPOSE_ENV_FILES="$BENCH_ROOT/.env"
[[ -f "$COMPOSE_ENV_FILES" ]] || COMPOSE_ENV_FILES="$BENCH_ROOT/.env.example"
export COMPOSE_PROJECT_NAME=urbanpulse-bench
export BENCH_UID=$(id -u) BENCH_GID=$(id -g)
export DB_PORT=15432 SERVER_PORT=18080 MANAGEMENT_PANEL_PORT=18081 PROMETHEUS_PORT=19090 GRAFANA_PORT=13000
export RABBITMQ_PORT=25672 RABBITMQ_MANAGEMENT_PORT=25673 REDIS_PORT=26379
BENCH_DATA="$BENCH_ROOT/data/bench"
COMPOSE=(docker compose -f "$BENCH_APP_DIR/docker-compose.yml" -f "$BENCH_ROOT/docker-compose.benchmark.yml")

size_count() {
  case "$1" in
    1k) echo 1000 ;;
    10k) echo 10000 ;;
    100k) echo 100000 ;;
    1m) echo 1000000 ;;
    *) echo "Size must be 1k, 10k, 100k or 1m" >&2; return 2 ;;
  esac
}

dump_file() {
  echo "$BENCH_DATA/$1-v$BENCH_SCHEMA.dump"
}

# Starts the database, and the broker and the cache when the measured version has them: without them the
# backend works, but the events wait in the outbox and the indicators are computed in each request.
# --remove-orphans stops the services that only another measured version has.
start_services() {
  local services=(db) service
  while read -r service; do
    case "$service" in
      rabbitmq|redis) services+=("$service") ;;
    esac
  done < <("${COMPOSE[@]}" config --services | tr -d '\r')
  "${COMPOSE[@]}" up -d --remove-orphans --wait "${services[@]}"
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

# PostgreSQL cannot drop a database, or use it as a template, while another session is connected to
# it, and the exporters keep one open. Stops the running ones and saves them for resume_exporters.
pause_exporters() {
  paused_exporters=()
  local service
  while read -r service; do
    case "$service" in
      postgres-exporter|postgres-exporter-statements) paused_exporters+=("$service") ;;
    esac
  done < <("${COMPOSE[@]}" --profile observability ps --services --status running | tr -d '\r')
  (( ${#paused_exporters[@]} == 0 )) || "${COMPOSE[@]}" stop "${paused_exporters[@]}" >/dev/null
}

resume_exporters() {
  (( ${#paused_exporters[@]} == 0 )) || "${COMPOSE[@]}" start "${paused_exporters[@]}" >/dev/null
}

restore_dump() {
  local size=$1 dump template
  dump=$(dump_file "$size")
  template="v${BENCH_SCHEMA}_$size"
  test -s "$dump" || { echo "Missing $dump; run prepare.sh" >&2; return 1; }
  "${COMPOSE[@]}" stop backend >/dev/null
  pause_exporters
  if "${COMPOSE[@]}" exec -T db sh -c 'template="${POSTGRES_DB}_bench_template_$1"; psql -U "$POSTGRES_USER" -d postgres -tAc "SELECT datname FROM pg_database" | grep -Fxq "$template"' sh "$template"; then
    "${COMPOSE[@]}" exec -T db sh -c 'template="${POSTGRES_DB}_bench_template_$1"; dropdb --force --if-exists -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" --template "$template" "$POSTGRES_DB"' sh "$template"
    analyze_db
    "${COMPOSE[@]}" up -d backend >/dev/null
    wait_backend
    resume_exporters
    return
  fi
  # Migrate an empty database first, then replace only application data with
  # the snapshot. Restoring the schema before Flyway starts makes Flyway try
  # to apply V1 over tables that already exist.
  "${COMPOSE[@]}" exec -T db sh -c 'dropdb --force --if-exists -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" "$POSTGRES_DB"'
  "${COMPOSE[@]}" up -d backend >/dev/null
  wait_backend
  "${COMPOSE[@]}" stop backend >/dev/null
  # Every table of the application, whatever the version: not the history of Flyway nor the tables of PostGIS.
  psql_db -q -f - >/dev/null <<'SQL'
SELECT 'TRUNCATE TABLE ' || string_agg(class.oid::regclass::text, ', ') || ' CASCADE'
FROM pg_class AS class
WHERE class.relkind IN ('r', 'p') AND class.relnamespace = 'public'::regnamespace
  AND class.relname <> 'flyway_schema_history'
  AND NOT EXISTS (SELECT 1 FROM pg_depend WHERE classid = 'pg_class'::regclass AND objid = class.oid AND deptype = 'e')
\gexec
SQL
  # Keep the Flyway history of the fresh schema. pg_restore cannot exclude a table: it restores the
  # entries of a list, and this one leaves the history out.
  "${COMPOSE[@]}" exec -T db sh -ec '
    trap "rm -f /tmp/bench.dump /tmp/bench.list" EXIT
    cat > /tmp/bench.dump
    pg_restore --list /tmp/bench.dump | grep -v flyway_schema_history > /tmp/bench.list
    pg_restore --data-only --use-list=/tmp/bench.list --disable-triggers --exit-on-error --no-owner --no-acl -U "$POSTGRES_USER" -d "$POSTGRES_DB" /tmp/bench.dump' < "$dump"
  analyze_db
  "${COMPOSE[@]}" exec -T db sh -c 'createdb -U "$POSTGRES_USER" --template "$POSTGRES_DB" "${POSTGRES_DB}_bench_template_$1"' sh "$template"
  "${COMPOSE[@]}" up -d backend >/dev/null
  wait_backend
  resume_exporters
}

# The local photo storage of docker-compose.benchmark.yml. Needs the backend running.
clear_photos() {
  "${COMPOSE[@]}" exec -T backend rm -rf /tmp/urbanpulse-photos/incidents
}

# The cached indicators belong to the data before the restore.
clear_cache() {
  if "${COMPOSE[@]}" ps --services --status running | tr -d '\r' | grep -Fxq redis; then
    "${COMPOSE[@]}" exec -T redis sh -c 'REDISCLI_AUTH=$REDIS_PASSWORD redis-cli flushall' >/dev/null
  fi
}

psql_db() {
  "${COMPOSE[@]}" exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -X -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"' sh "$@"
}

# pg_restore does not restore planner statistics, and reset_db_stats also clears the counters that
# trigger autovacuum: without this, the planner would work blind for the whole run.
analyze_db() {
  psql_db -q -c 'VACUUM ANALYZE' >/dev/null
}

# Statistics of the measured run only: restores leave counters from the restore itself.
reset_db_stats() {
  psql_db -q -c 'SELECT pg_stat_reset()' >/dev/null
  if [[ "$(psql_db -At -c "SELECT count(*) FROM pg_extension WHERE extname = 'pg_stat_statements'")" == 1 ]]; then
    psql_db -q -c 'SELECT pg_stat_statements_reset()' >/dev/null
  fi
}

# Index usage always; per-query statistics when pg_stat_statements is installed (#145).
dump_db_stats() {
  local prefix=$1
  psql_db -c 'SELECT relname, indexrelname, idx_scan, idx_tup_read, idx_tup_fetch, pg_size_pretty(pg_relation_size(indexrelid)) AS size FROM pg_stat_user_indexes WHERE relname = '"'Incident'"' ORDER BY idx_scan DESC' > "$prefix.index-usage.txt"
  if [[ "$(psql_db -At -c "SELECT count(*) FROM pg_extension WHERE extname = 'pg_stat_statements'")" == 1 ]]; then
    psql_db -c 'SELECT calls, round(mean_exec_time::numeric, 3) AS mean_ms, round(total_exec_time::numeric, 1) AS total_ms, rows, shared_blks_hit, shared_blks_read, left(query, 200) AS query FROM pg_stat_statements WHERE query ILIKE '"'%Incident%'"' ORDER BY total_exec_time DESC LIMIT 20' > "$prefix.pg-stat-statements.txt"
  else
    echo 'pg_stat_statements is not installed in this database' > "$prefix.pg-stat-statements.txt"
  fi
}
