#!/usr/bin/env bash
# Saves EXPLAIN (ANALYZE, BUFFERS) of the experiment 4 queries on the restored dump of a size.
# Usage: scripts/bench/explain.sh <1k|10k|100k|1m> [current|index]
# The parameters are the ones of load-tests/exp4-data-volume.js: the same centres, three viewport
# spans, VALIDATED + one Categoría + created 7 to 180 days ago, and page 21 of the cursor chain.
set -euo pipefail
source "$(dirname "$0")/common.sh"

size=${1:-}
variant=${2:-current}
size_count "$size" >/dev/null
[[ "$variant" == current || "$variant" == index ]] || { echo 'Variant must be current or index' >&2; exit 2; }
cd "$BENCH_ROOT"
label=$size
[[ "$variant" == index ]] && label="$size-index"
out="$BENCH_ROOT/docs/benchmarks/results/exp4/$label/explain"
mkdir -p "$out"

"${COMPOSE[@]}" up -d --wait db
restore_dump "$size"
apply_variant "$variant"
analyze_db
reset_db_stats

# Map query of IncidentRepository.findWithinBounds, as an operator, without optional filters.
# Literal status ids (what a partial index predicate can match) and a prepared statement forced
# to a generic plan (what the application does after five executions with bind parameters).
map_query='SELECT incident."id", incident."title", incident."description", ST_Y(incident."location"), ST_X(incident."location"),
    category."id", category."name", incident."status_id", incident."created_at", incident."priority"
  FROM "Incident" incident LEFT JOIN "Category" category ON category."id" = incident."category_id"
  WHERE ST_Intersects(incident."location", ST_MakeEnvelope(%s, %s, %s, %s, 4326))
    AND incident."status_id" IN (1, 2, 4, 5)
  LIMIT 501'

# Centres 1 (Centro, dense), 8 (El Palo) and 12 (Campanillas); spans 0.003, 0.008 and 0.015.
i=0
for centre in '36.7214 -4.4214' '36.7225 -4.3560' '36.6720 -4.5570'; do
  read -r lat lon <<< "$centre"
  for span in 0.003 0.008 0.015; do
    i=$((i + 1))
    west=$(awk "BEGIN { print $lon - $span }"); east=$(awk "BEGIN { print $lon + $span }")
    south=$(awk "BEGIN { print $lat - $span }"); north=$(awk "BEGIN { print $lat + $span }")
    # shellcheck disable=SC2059
    query=$(printf "$map_query" "$west" "$south" "$east" "$north")
    echo "EXPLAIN (ANALYZE, BUFFERS) $query;" | psql_db -f - > "$out/map-$i-centre-$lat-span-$span.txt"
  done
done

generic_query=$(printf "$map_query" '$1' '$2' '$3' '$4')
psql_db -f - > "$out/map-generic-plan.txt" <<SQL
SET plan_cache_mode = force_generic_plan;
PREPARE map_generic(double precision, double precision, double precision, double precision) AS $generic_query;
EXPLAIN (ANALYZE, BUFFERS) EXECUTE map_generic(-4.4294, 36.7184, -4.4134, 36.7244);
SQL

# First page of the filtered list sorted by date (findNextPage without cursor).
psql_db -f - > "$out/list-filtered-first-page.txt" <<'SQL'
EXPLAIN (ANALYZE, BUFFERS)
SELECT incident.* FROM "Incident" incident
WHERE TRUE AND incident."status_id" = 2 AND incident."category_id" = 1
  AND incident."created_at" >= now() - interval '180 days' AND incident."created_at" < now() - interval '7 days'
ORDER BY incident."created_at" DESC, incident."id" DESC
LIMIT 21;
SQL

# Page 21 of the cursor chain, or the last page when the size has fewer (1k). The cursor is the last
# row of the previous page: with 20 rows per page, page 21 starts after row 400, which is OFFSET 399.
# With a single page there is no cursor: the offset is negative and the query fails.
psql_db -f - > "$out/cursor-page-21.txt" <<'SQL'
SELECT created_at AS cursor_created_at, id AS cursor_id FROM "Incident"
WHERE status_id = 2 ORDER BY created_at DESC, id DESC
  OFFSET (SELECT LEAST(20, (count(*) - 1) / 20) * 20 - 1 FROM "Incident" WHERE status_id = 2) LIMIT 1 \gset
EXPLAIN (ANALYZE, BUFFERS)
SELECT incident.* FROM "Incident" incident
WHERE incident."status_id" = 2
  AND (incident."created_at", incident."id") < (:'cursor_created_at', :cursor_id)
ORDER BY incident."created_at" DESC, incident."id" DESC
LIMIT 21;
SQL

dump_db_stats "$out/after-explain"
echo "Saved plans in $out"
