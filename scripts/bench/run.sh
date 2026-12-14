#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"

experiment=${1:-}
size=${2:-}
[[ "$experiment" == exp1 ]] || { echo 'Usage: scripts/bench/run.sh exp1 <1k|10k|100k|1m>' >&2; exit 2; }
size_count "$size" >/dev/null
cd "$BENCH_ROOT"
test -s "$BENCH_DATA/$size.dump" || { echo "Missing dump for $size; run scripts/bench/prepare.sh" >&2; exit 1; }
"${COMPOSE[@]}" up -d --build --wait db prometheus backend
commit=$(git rev-parse HEAD)
results="$BENCH_ROOT/docs/benchmarks/results/$experiment/$size"
repetition=1
while [[ -e "$results/$repetition" ]]; do repetition=$((repetition + 1)); done
mkdir -p "$results/$repetition"

threshold_failed=0
for operation in map list assigned mine detail create validate photos login; do
  echo "Warm-up: $experiment $size repetition $repetition $operation"
  restore_dump "$size"
  "${COMPOSE[@]}" run --rm --no-deps --user 0:0 --entrypoint sh photo-storage-init -c 'rm -rf /photos/incidents' >/dev/null
  "${COMPOSE[@]}" run --rm --no-deps \
    -e EXPERIMENT="$experiment" -e SIZE="$size" -e REPETITION="$repetition" \
    -e GIT_COMMIT="$commit" -e OPERATION="$operation" -e WARMUP=1 \
    -e DURATION="${BENCH_WARMUP_DURATION:-30s}" k6 run --include-system-env-vars /scripts/exp1-characterization.js

  echo "Measuring: $experiment $size repetition $repetition $operation"
  restore_dump "$size"
  "${COMPOSE[@]}" run --rm --no-deps --user 0:0 --entrypoint sh photo-storage-init -c 'rm -rf /photos/incidents' >/dev/null
  if "${COMPOSE[@]}" run --rm --no-deps \
    -e EXPERIMENT="$experiment" -e SIZE="$size" -e REPETITION="$repetition" \
    -e GIT_COMMIT="$commit" -e OPERATION="$operation" \
    -e DURATION="${BENCH_DURATION:-2m}" \
    -e K6_WEB_DASHBOARD=true \
    -e K6_WEB_DASHBOARD_EXPORT="/results/$experiment/$size/$repetition/$operation.html" \
    k6 run --include-system-env-vars --out experimental-prometheus-rw /scripts/exp1-characterization.js; then
    :
  else
    code=$?
    if [[ "$code" -ne 99 ]]; then exit "$code"; fi
    threshold_failed=1
  fi
  test -s "$results/$repetition/$operation.json"
  test -s "$results/$repetition/$operation.html"
  echo "Saved $results/$repetition/$operation.json"
done

exit "$threshold_failed"
