#!/usr/bin/env bash
set -euo pipefail
source "$(dirname "$0")/common.sh"

usage() {
  cat >&2 <<'TEXT'
Usage: scripts/bench/run.sh exp1 <1k|10k|100k|1m>
       BENCH_VARIANT=<2a|2b|2c> [BENCH_RATE=<10-200>] scripts/bench/run.sh exp2 <size>
       [BENCH_READ_RATE=10] [BENCH_REGISTER_RATE=2] scripts/bench/run.sh exp3 <size>
       scripts/bench/run.sh exp4 <size> [label]
Exits with 99 when the results are saved but a k6 threshold is not met, and with 98 when more than 1 % of the
requests of an operation failed: its results stay in <operation>.json.failed and it is measured again next time.

BENCH_APP_DIR          checkout of the measured version (default: this one)
BENCH_RESULTS          results directory (default: docs/benchmarks/results)
BENCH_API              reports or incidents (default: the one of the measured version)
BENCH_REPETITION       repetition to run or to finish (default: the next one)
BENCH_OPERATIONS       limits exp1 and exp4 to some operations, such as "map create"
BENCH_DURATION         of each measurement of exp1, exp2 (2b) and exp4 (default: 2m)
BENCH_MINUTE_SECONDS   seconds of each minute of exp3 (default: 60)
BENCH_WARMUP_DURATION  default 30s; 0 skips the warm-up
BENCH_RESTORE          always, or once to keep the data between the operations of a run
TEXT
  exit 2
}

experiment=${1:-}
size=${2:-}
variant=${3:-}
all_operations=(map list assigned mine detail create validate photos login)
[[ "$BENCH_API" == incidents ]] || all_operations+=(indicators)
case "$experiment" in
  exp1) script=exp1-characterization.js; default_operations=${all_operations[*]}; [[ -z "$variant" ]] || usage ;;
  exp2) script=exp2-saturation.js; default_operations=summary; [[ -z "$variant" ]] || usage ;;
  exp3) script=exp3-spike.js; default_operations=spike; [[ -z "$variant" ]] || usage ;;
  exp4) script=exp4-data-volume.js; default_operations='map list cursor'; all_operations=(map list cursor create) ;;
  *) usage ;;
esac
operations=()
case "$experiment" in
  exp1|exp4) read -r -a operations <<< "${BENCH_OPERATIONS:-$default_operations}" ;;
  *) operations=("$default_operations") ;;
esac
size_count "$size" >/dev/null
# The label only names the results directory (<size>-<label>), to compare two versions of the code.
[[ "$variant" =~ ^[a-z0-9-]*$ ]] || usage
if [[ "$experiment" == exp1 || "$experiment" == exp4 ]]; then
  for operation in "${operations[@]}"; do
    [[ " ${all_operations[*]} " == *" $operation "* ]] || usage
  done
fi

run_prefix=''
rate=''
if [[ "$experiment" == exp2 ]]; then
  variant=${BENCH_VARIANT:-}
  [[ "$variant" == 2a || "$variant" == 2b || "$variant" == 2c ]] || {
    echo 'Set BENCH_VARIANT to 2a, 2b or 2c' >&2; exit 2;
  }
  rate=${BENCH_RATE:-25}
  configuration="$variant"
  if [[ "$variant" == 2b ]]; then
    [[ "$rate" =~ ^[0-9]+$ ]] && (( rate >= 10 && rate <= 200 )) || {
      echo 'BENCH_RATE must be an integer from 10 to 200' >&2; exit 2;
    }
    configuration="$variant-rate-$rate"
  fi
  results="$experiment/$size/$configuration"
  run_prefix=run-
elif [[ "$experiment" == exp3 ]]; then
  read_rate=${BENCH_READ_RATE:-10}
  register_rate=${BENCH_REGISTER_RATE:-2}
  [[ "$read_rate" =~ ^[1-9][0-9]*$ && "$register_rate" =~ ^[1-9][0-9]*$ ]] || {
    echo 'BENCH_READ_RATE and BENCH_REGISTER_RATE must be positive integers' >&2; exit 2;
  }
  results="$experiment/$size/rate-$read_rate-$register_rate"
else
  results="$experiment/$size${variant:+-$variant}"
fi

repetition=${BENCH_REPETITION:-}
if [[ -z "$repetition" ]]; then
  repetition=1
  while [[ -e "$BENCH_RESULTS/$results/$run_prefix$repetition" ]]; do repetition=$((repetition + 1)); done
fi
[[ "$repetition" =~ ^[1-9][0-9]*$ ]] || usage
results="$results/$run_prefix$repetition"

# A finished operation of this repetition has its JSON: only the others are measured.
pending=()
for operation in "${operations[@]}"; do
  [[ -s "$BENCH_RESULTS/$results/$operation.json" ]] || pending+=("$operation")
done
if (( ${#pending[@]} == 0 )); then
  echo "Already measured: $results"
  exit 0
fi

test -s "$(dump_file "$size")" || { echo "Missing $(dump_file "$size"); run scripts/bench/prepare.sh $size" >&2; exit 1; }
mkdir -p "$BENCH_RESULTS/$results"
"${COMPOSE[@]}" build backend
start_services
commit=$(git -C "$BENCH_APP_DIR" rev-parse HEAD)
git -C "$BENCH_APP_DIR" diff --quiet HEAD -- src/backend docker-compose.yml || commit="$commit-dirty"

restored=''
prepare_state() {
  if [[ "${BENCH_RESTORE:-always}" != once || -z "$restored" ]]; then
    restore_dump "$size"
    restored=1
  fi
  "${COMPOSE[@]}" up -d --wait prometheus
  clear_photos
  clear_cache
}

run_k6() {
  "${COMPOSE[@]}" run --rm --no-deps \
    -e EXPERIMENT="$experiment" -e SIZE="$size" -e VARIANT="$variant" -e RATE="$rate" \
    -e REPETITION="$repetition" -e GIT_COMMIT="$commit" -e OPERATION="$operation" -e API="$BENCH_API" \
    -e RESULTS="$results" -e READ_RATE="${read_rate:-}" -e REGISTER_RATE="${register_rate:-}" \
    -e MINUTE_SECONDS="${BENCH_MINUTE_SECONDS:-}" "$@" "/scripts/$script"
}

warmup_duration=${BENCH_WARMUP_DURATION:-30s}
threshold_failed=0
requests_failed=0
for operation in "${pending[@]}"; do
  prepare_state
  # After the restore, which restarts the backend: the measurement must find the JVM warm. What the warm-up
  # writes stays in the database, and is the same load for every version.
  if [[ "$warmup_duration" != 0 ]]; then
    echo "Warm-up: $results $operation"
    code=0
    run_k6 -e WARMUP=1 -e DURATION="$warmup_duration" k6 run --include-system-env-vars || code=$?
    if (( code != 0 )); then
      echo "The warm-up failed with exit code $code: $results $operation was not measured" >&2
      exit 1
    fi
    clear_cache
  fi

  echo "Measuring: $results $operation"
  rm -f "$BENCH_RESULTS/$results/$operation.json.partial" "$BENCH_RESULTS/$results/$operation.json.failed"
  # Plans and index statistics are only collected by experiment 4.
  [[ "$experiment" != exp4 ]] || reset_db_stats
  html="$results/$operation.html"
  [[ "$experiment" != exp2 ]] || html="$results/k6-dashboard.html"
  code=0
  run_k6 -e DURATION="${BENCH_DURATION:-2m}" \
    -e K6_WEB_DASHBOARD=true -e K6_WEB_DASHBOARD_EXPORT="/results/$html" \
    -e K6_WEB_DASHBOARD_PERIOD="${BENCH_DASHBOARD_PERIOD:-10s}" \
    k6 run --include-system-env-vars --out experimental-prometheus-rw || code=$?
  if (( code != 0 && code != 99 )); then
    echo "k6 failed with exit code $code" >&2
    exit "$code"
  fi
  if [[ -s "$BENCH_RESULTS/$results/$operation.json.failed" ]]; then
    echo "More than 1 % of the requests failed: $results/$operation is not finished" >&2
    requests_failed=1
    # The backend may be down: the next operation starts from a restore.
    restored=''
    continue
  fi
  (( code == 0 )) || threshold_failed=1
  [[ "$experiment" != exp4 ]] || dump_db_stats "$BENCH_RESULTS/$results/$operation"
  test -s "$BENCH_RESULTS/$html"
  # Last: a JSON without .partial is a finished measurement.
  test -s "$BENCH_RESULTS/$results/$operation.json.partial"
  mv "$BENCH_RESULTS/$results/$operation.json.partial" "$BENCH_RESULTS/$results/$operation.json"
  echo "Saved $results/$operation.json (k6 exit $code)"
done

(( requests_failed == 0 )) || exit 98

if [[ "$experiment" == exp4 ]]; then
  # The plans do not depend on the repetition: save them once per size and variant.
  [[ -d "$BENCH_RESULTS/$(dirname "$results")/explain" ]] || "$(dirname "$0")/explain.sh" "$size" "$variant"
fi

(( threshold_failed == 0 )) || exit 99
