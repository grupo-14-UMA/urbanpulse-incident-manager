#!/usr/bin/env bash
# Measures v0.3.0 (the baseline) and this checkout (the final version) in one session: experiments 1 and 3,
# and 2 with a few rates, three repetitions each. Run it again with the same arguments to resume it.
set -euo pipefail
source "$(dirname "$0")/common.sh"

usage() {
  cat >&2 <<'TEXT'
Usage: scripts/bench/session.sh [--short] [baseline] [final]
Without a version it measures both, in turns.
--short    checks the whole harness in a few minutes: 10k incidents, one repetition, short measurements
           and warm-ups. Its results go to data/bench/short and are not for publishing.

BENCH_BASELINE_DIR   checkout of v0.3.0 (default: a worktree in data/bench/v0.3.0, created if missing)
BENCH_RATES          rates of experiment 2 (default: "20 50 100"; with --short, "10")
BENCH_REPETITIONS    default 3; with --short, 1
BENCH_SPIKE_RATES    rates of experiment 3, as <map readings>:<registrations> (default: "10:2 40:8")
TEXT
  exit 2
}

short=0
versions=()
for argument in "$@"; do
  case "$argument" in
    --short) short=1 ;;
    baseline|final) versions+=("$argument") ;;
    *) usage ;;
  esac
done
(( ${#versions[@]} > 0 )) || versions=(baseline final)
spike_rates=${BENCH_SPIKE_RATES:-10:2 40:8}
for rate in $spike_rates; do
  [[ "$rate" =~ ^[1-9][0-9]*:[1-9][0-9]*$ ]] || usage
done

if (( short )); then
  size=10k
  rates=${BENCH_RATES:-10}
  repetitions=${BENCH_REPETITIONS:-1}
  results_root="$BENCH_DATA/short"
  export BENCH_DURATION=10s BENCH_MINUTE_SECONDS=10 BENCH_WARMUP_DURATION=5s BENCH_RESTORE=once BENCH_DASHBOARD_PERIOD=1s
else
  size=1m
  rates=${BENCH_RATES:-20 50 100}
  repetitions=${BENCH_REPETITIONS:-3}
  results_root="$BENCH_ROOT/docs/benchmarks/results"
fi

baseline_dir=${BENCH_BASELINE_DIR:-$BENCH_DATA/v0.3.0}
# common.sh disables the path conversion of Git Bash, and git does not understand /c/...
if command -v cygpath >/dev/null 2>&1; then baseline_dir=$(cygpath -m "$baseline_dir"); fi
if [[ " ${versions[*]} " == *' baseline '* && ! -d "$baseline_dir" ]]; then
  git -C "$BENCH_ROOT" worktree add --detach "$baseline_dir" v0.3.0
fi

app_dir() {
  if [[ "$1" == baseline ]]; then echo "$baseline_dir"; else echo "$BENCH_ROOT"; fi
}

# Runs another script of the harness on a version.
on_version() {
  local version=$1 script=$2
  shift 2
  BENCH_APP_DIR=$(app_dir "$version") BENCH_RESULTS="$results_root/$version" BENCH_API='' \
    "$BENCH_ROOT/scripts/bench/$script" "$@"
}

# The results of a version come from one commit and one configuration.
for version in "${versions[@]}"; do
  directory="$results_root/$version"
  settings="commit=$(git -C "$(app_dir "$version")" rev-parse HEAD)
size=$size
exp2_rates=$rates
exp3_rates=$spike_rates
warmup=${BENCH_WARMUP_DURATION:-30s} without restart"
  mkdir -p "$directory"
  if [[ ! -e "$directory/session.txt" ]]; then
    printf '%s\n' "$settings" > "$directory/session.txt"
  elif [[ "$(tr -d '\r' < "$directory/session.txt")" != "$settings" ]]; then
    echo "$directory has results of another commit or configuration:" >&2
    diff <(tr -d '\r' < "$directory/session.txt") <(printf '%s\n' "$settings") >&2 || true
    echo 'Move or delete that directory to start a new session.' >&2
    exit 1
  fi
done

for version in "${versions[@]}"; do
  dump=$(BENCH_APP_DIR=$(app_dir "$version") bash -c 'source "$1"; dump_file "$2"' bash "$BENCH_ROOT/scripts/bench/common.sh" "$size")
  [[ -s "$dump" ]] || on_version "$version" prepare.sh "$size"
done

failed=()
measure() {
  local code=0
  on_version "$@" || code=$?
  if (( code == 98 )); then
    failed+=("$1 $3 ${BENCH_RATE:-} repetition $BENCH_REPETITION")
  elif (( code != 0 && code != 99 )); then
    echo "Stopped at $1 $3, repetition $BENCH_REPETITION. Run the same command to resume." >&2
    exit "$code"
  fi
}

# The versions take turns in each repetition, so that a change in the machine affects both.
for (( repetition = 1; repetition <= repetitions; repetition++ )); do
  export BENCH_REPETITION=$repetition
  for version in "${versions[@]}"; do
    measure "$version" run.sh exp1 "$size"
    for rate in $spike_rates; do
      BENCH_READ_RATE=${rate%:*} BENCH_REGISTER_RATE=${rate#*:} BENCH_RATE=$rate measure "$version" run.sh exp3 "$size"
    done
    for rate in $rates; do
      BENCH_VARIANT=2b BENCH_RATE=$rate measure "$version" run.sh exp2 "$size"
    done
  done
done

# From the saved results, which include the ones measured before the session was resumed.
missed=()
for version in "${versions[@]}"; do
  while read -r file; do
    [[ -z "$file" ]] || missed+=("${file#"$results_root/"}")
  done < <(grep -rl --include='*.json' '"thresholdsMet": false' "$results_root/$version"/exp[123]/"$size" | sort)
done

if (( ${#failed[@]} > 0 )); then
  echo 'Not finished, because more than 1 % of the requests failed:' >&2
  printf '  %s\n' "${failed[@]}" >&2
  echo 'Run the same command to measure them again.' >&2
else
  echo "Session finished."
fi
echo "Results in $results_root/{$(IFS=,; echo "${versions[*]}")}"
if (( ${#missed[@]} > 0 )); then
  echo 'Saved, but with a k6 threshold not met:'
  printf '  %s\n' "${missed[@]}"
fi
(( ${#failed[@]} == 0 )) || exit 1
