#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"
mkdir -p "$BENCH_DATA"
cd "$BENCH_ROOT"

for size in 1k 10k 100k 1m; do
  count=$(size_count "$size")
  echo "Preparing $size ($count incidents)"
  "${COMPOSE[@]}" up -d --build --wait db backend prometheus
  "${COMPOSE[@]}" stop backend >/dev/null
  "${COMPOSE[@]}" exec -T db sh -c 'dropdb --if-exists -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" "$POSTGRES_DB"'
  "${COMPOSE[@]}" up -d backend >/dev/null
  wait_backend
  "${COMPOSE[@]}" exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < scripts/bench/seed-benchmark-actors.sql
  node scripts/generate-synthetic-incidents.mjs "$count"
  "${COMPOSE[@]}" exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < scripts/bench/seed-benchmark-actors.sql
  "${COMPOSE[@]}" exec -T db sh -c 'pg_dump -Fc -U "$POSTGRES_USER" "$POSTGRES_DB"' > "$BENCH_DATA/$size.dump.tmp"
  mv "$BENCH_DATA/$size.dump.tmp" "$BENCH_DATA/$size.dump"
  echo "Saved $BENCH_DATA/$size.dump"
done
