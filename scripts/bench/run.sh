#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"

usage() {
  echo 'Usage: scripts/bench/run.sh exp1 <1k|10k|100k|1m>' >&2
  echo '       BENCH_VARIANT=<2a|2b|2c> [BENCH_RATE=<10-200>] scripts/bench/run.sh exp2 1m' >&2
  echo '       scripts/bench/run.sh exp4 <1k|10k|100k|1m> [label]' >&2
  echo 'BENCH_OPERATIONS="map create" limits exp4 to those operations (map, list, cursor, create)' >&2
  exit 2
}

experiment=${1:-}
size=${2:-}
variant=${3:-}
case "$experiment" in
  exp1) script=exp1-characterization.js; operations=(map list assigned mine detail create validate photos login); [[ -z "$variant" ]] || usage ;;
  exp2) [[ -z "$variant" ]] || usage ;;
  exp4) script=exp4-data-volume.js; read -r -a operations <<< "${BENCH_OPERATIONS:-map list cursor}" ;;
  *) usage ;;
esac
size_count "$size" >/dev/null
# The label only names the results directory (<size>-<label>), to compare two versions of the code.
[[ "$variant" =~ ^[a-z0-9-]*$ ]] || usage
for operation in "${operations[@]}"; do
  [[ "$experiment" != exp4 || "$operation" =~ ^(map|list|cursor|create)$ ]] || usage
done
cd "$BENCH_ROOT"
test -s "$BENCH_DATA/$size.dump" || { echo "Missing dump for $size; run scripts/bench/prepare.sh" >&2; exit 1; }
"${COMPOSE[@]}" build backend
"${COMPOSE[@]}" up -d --build --wait db
commit=$(git rev-parse HEAD)

if [[ "$experiment" == exp2 ]]; then
  [[ "$size" == 1m ]] || { echo 'Experiment 2 uses only the 1m dataset' >&2; exit 2; }
  variant=${BENCH_VARIANT:-}
  [[ "$variant" == 2a || "$variant" == 2b || "$variant" == 2c ]] || {
    echo 'Set BENCH_VARIANT to 2a, 2b or 2c' >&2; exit 2;
  }
  rate=${BENCH_RATE:-25}
  if [[ "$variant" == 2b ]]; then
    [[ "$rate" =~ ^[0-9]+$ ]] && (( rate >= 10 && rate <= 200 )) || {
      echo 'BENCH_RATE must be an integer from 10 to 200' >&2; exit 2;
    }
    configuration="$variant-rate-$rate"
  else
    configuration="$variant"
  fi
  results="$BENCH_ROOT/docs/benchmarks/results/$experiment/$size/$configuration"
  repetition=1
  while [[ -e "$results/run-$repetition" ]]; do repetition=$((repetition + 1)); done
  mkdir -p "$results/run-$repetition"
  duration=${BENCH_DURATION:-2m}

  echo "Warm-up: $experiment $size $configuration repetition $repetition"
  restore_dump "$size"
  "${COMPOSE[@]}" up -d --wait prometheus
  "${COMPOSE[@]}" run --rm --no-deps --user 0:0 --entrypoint sh photo-storage-init -c 'rm -rf /photos/incidents' >/dev/null
  "${COMPOSE[@]}" run --rm --no-deps \
    -e EXPERIMENT="$experiment" -e SIZE="$size" -e VARIANT="$variant" \
    -e RATE="$rate" -e REPETITION="$repetition" -e GIT_COMMIT="$commit" \
    -e WARMUP=1 -e WARMUP_DURATION="${BENCH_WARMUP_DURATION:-30s}" \
    k6 run --include-system-env-vars /scripts/exp2-saturation.js

  echo "Measuring: $experiment $size $configuration repetition $repetition"
  restore_dump "$size"
  "${COMPOSE[@]}" run --rm --no-deps --user 0:0 --entrypoint sh photo-storage-init -c 'rm -rf /photos/incidents' >/dev/null
  run_status=0
  export K6_WEB_DASHBOARD_EXPORT="../../results/$experiment/$size/$configuration/run-$repetition/k6-dashboard.html"
  "${COMPOSE[@]}" run --rm --no-deps \
    -e EXPERIMENT="$experiment" -e SIZE="$size" -e VARIANT="$variant" \
    -e RATE="$rate" -e REPETITION="$repetition" -e GIT_COMMIT="$commit" \
    -e DURATION="$duration" \
    -e K6_WEB_DASHBOARD=true \
    -e K6_WEB_DASHBOARD_EXPORT \
    k6 run --include-system-env-vars --out experimental-prometheus-rw /scripts/exp2-saturation.js || run_status=$?
  if [[ "$run_status" -ne 0 && "$run_status" -ne 99 ]]; then
    echo "k6 failed with exit code $run_status" >&2
    exit "$run_status"
  fi
  test -s "$results/run-$repetition/summary.json"
  test -s "$results/run-$repetition/summary.html"
  test -s "$results/run-$repetition/k6-dashboard.html"
  echo "Saved results in $results/run-$repetition (k6 exit $run_status; threshold failures are expected while locating saturation)."
  exit 0
fi

label=$size
[[ -z "$variant" ]] || label="$size-$variant"
results="$BENCH_ROOT/docs/benchmarks/results/$experiment/$label"
repetition=1
while [[ -e "$results/$repetition" ]]; do repetition=$((repetition + 1)); done
mkdir -p "$results/$repetition"

# Plans and index statistics are only collected by experiment 4.
prepare_state() {
  restore_dump "$size"
  if [[ "$experiment" == exp4 ]]; then
    analyze_db
  fi
  "${COMPOSE[@]}" up -d --wait prometheus
  "${COMPOSE[@]}" run --rm --no-deps --user 0:0 --entrypoint sh photo-storage-init -c 'rm -rf /photos/incidents' >/dev/null
}

threshold_failed=0
for operation in "${operations[@]}"; do
  echo "Warm-up: $experiment $label repetition $repetition $operation"
  prepare_state
  "${COMPOSE[@]}" run --rm --no-deps \
    -e EXPERIMENT="$experiment" -e SIZE="$size" -e VARIANT="$variant" -e REPETITION="$repetition" \
    -e GIT_COMMIT="$commit" -e OPERATION="$operation" -e WARMUP=1 \
    -e DURATION="${BENCH_WARMUP_DURATION:-30s}" k6 run --include-system-env-vars "/scripts/$script"

  echo "Measuring: $experiment $label repetition $repetition $operation"
  prepare_state
  [[ "$experiment" != exp4 ]] || reset_db_stats
  if "${COMPOSE[@]}" run --rm --no-deps \
    -e EXPERIMENT="$experiment" -e SIZE="$size" -e VARIANT="$variant" -e REPETITION="$repetition" \
    -e GIT_COMMIT="$commit" -e OPERATION="$operation" \
    -e DURATION="${BENCH_DURATION:-2m}" \
    -e K6_WEB_DASHBOARD=true \
    -e K6_WEB_DASHBOARD_EXPORT="/results/$experiment/$label/$repetition/$operation.html" \
    k6 run --include-system-env-vars --out experimental-prometheus-rw "/scripts/$script"; then
    :
  else
    code=$?
    if [[ "$code" -ne 99 ]]; then exit "$code"; fi
    threshold_failed=1
  fi
  [[ "$experiment" != exp4 ]] || dump_db_stats "$results/$repetition/$operation"
  test -s "$results/$repetition/$operation.json"
  test -s "$results/$repetition/$operation.html"
  echo "Saved $results/$repetition/$operation.json"
done

if [[ "$experiment" == exp4 ]]; then
  # The plans do not depend on the repetition: save them once per size and variant.
  [[ -d "$results/explain" ]] || "$(dirname "$0")/explain.sh" "$size" "$variant"
fi

exit "$threshold_failed"
