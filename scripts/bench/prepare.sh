#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"
mkdir -p "$BENCH_DATA"
cd "$BENCH_ROOT"

if (( $# == 0 )); then
  sizes=(1k 10k 100k 1m)
else
  sizes=("$@")
  for size in "${sizes[@]}"; do size_count "$size" >/dev/null; done
fi

for size in "${sizes[@]}"; do
  count=$(size_count "$size")
  echo "Preparing $size ($count incidents)"
  "${COMPOSE[@]}" build backend
  # The database may hold the schema of another version, where this backend does not start: replace it first.
  start_services
  "${COMPOSE[@]}" stop backend >/dev/null
  pause_exporters
  "${COMPOSE[@]}" exec -T db sh -c 'dropdb --force --if-exists -U "$POSTGRES_USER" "${POSTGRES_DB}_bench_template_$1"' sh "v${BENCH_SCHEMA}_$size"
  "${COMPOSE[@]}" exec -T db sh -c 'dropdb --force --if-exists -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" "$POSTGRES_DB"'
  "${COMPOSE[@]}" up -d backend >/dev/null
  wait_backend
  resume_exporters
  "${COMPOSE[@]}" exec -T db sh -c 'psql -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < "$BENCH_APP_DIR/scripts/bench/seed-benchmark-actors.sql"
  node_command=node
  if ! command -v "$node_command" >/dev/null 2>&1; then
    for candidate in "/c/Program Files/nodejs/node.exe" "/c/Program Files (x86)/nodejs/node.exe" "/mnt/c/Program Files/nodejs/node.exe" "/mnt/c/Program Files (x86)/nodejs/node.exe"; do
      if [[ -x "$candidate" ]]; then
        node_command=$candidate
        break
      fi
    done
    if [[ "$node_command" == node ]] && command -v cmd.exe >/dev/null 2>&1; then
      windows_node=$(cmd.exe /c where node 2>/dev/null | tr -d '\r' | head -n 1)
      if [[ -n "$windows_node" ]] && command -v cygpath >/dev/null 2>&1; then
        node_command=$(cygpath -u "$windows_node")
      fi
    fi
  fi
  "$node_command" "$BENCH_APP_DIR/scripts/generate-synthetic-incidents.mjs" "$count"
  "${COMPOSE[@]}" exec -T db sh -c 'pg_dump -Fc -U "$POSTGRES_USER" "$POSTGRES_DB"' > "$(dump_file "$size").tmp"
  mv "$(dump_file "$size").tmp" "$(dump_file "$size")"
  echo "Saved $(dump_file "$size")"
done
