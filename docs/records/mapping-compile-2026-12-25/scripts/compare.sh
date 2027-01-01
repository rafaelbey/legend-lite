#!/usr/bin/env bash
# Holds the working tree's compiler to a commit's (docs/records/mapping-compile-2026-12-25/HANDOVER.md).
#
#   compare.sh [<commit>]          the commit defaults to HEAD: what is not committed yet against what is
#   compare.sh --time [<commit>]   times a model check of both instead, one run of each in turn in one process (about
#                                  7 minutes, nothing else running: `bazel shutdown` first)
#   compare.sh --random <seed> <models> [<commit>]   asks both of random small models instead (random-models.py); 1,500
#                                  take about two minutes
#   compare.sh --gaps <seed> <models> [<commit>]     the same, with lines lite does not support in them (random-gaps.py)
#
# On the two large models (every project's text; the trading model), every generated function must type to the same
# result and every failure at every edition must read the same; on four probes of good and refused sets, every answer
# must be the same. One line a comparison, IDENTICAL or DIFFERS with the first difference; exit 1 where one differs.
# Core's main sources alone are compiled, by javac: Bazel's own build and tests are run beside this, never instead.
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
here="$PWD/docs/records/mapping-compile-2026-12-25/scripts"
work="${COMPARE_DIR:-${TMPDIR:-/tmp}/legend-lite-compare}"
timing=no
if [ "${1:-}" = "--time" ]; then timing=yes; shift; fi
random=""
writer=random-models
if [ "${1:-}" = "--random" ]; then random="$2 $3"; shift 3; fi
if [ "${1:-}" = "--gaps" ]; then writer=random-gaps; random="$2 $3"; shift 3; fi
base="$(git rev-parse --short=12 "${1:-HEAD}")"
mkdir -p "$work"

echo "building the libraries and the two models"
bazel build //core:product_sql_measure //scripts/corpus:trading_model > "$work/bazel.log" 2>&1 \
  || { tail -20 "$work/bazel.log"; exit 1; }
runfiles="$PWD/bazel-bin/core/product_sql_measure.runfiles"
java="$(ls -d "$runfiles"/*remotejdk*/bin | head -1)"
jars="$(find -L "$runfiles" -name '*.jar' ! -path '*remotejdk*' | sort | tr '\n' ':')"
bash docs/records/pmcd-json-speed-2026-12-15/scripts/make-model.sh "$work/projects.pure"
cp -f bazel-bin/scripts/corpus/trading-model.pure "$work/trading.pure"
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS

# this folder's programs, but the one that runs legend-engine, which its own script compiles with that one's jars, and
# the two that ask the doors, whose classes are not core's
programs=()
for program in "$here"/*.java; do
  case "$(basename "$program")" in
    EngineJson.java | OneCheck.java | Work.java) ;;
    *) programs+=("$program") ;;
  esac
done

# compiled <name> <root>: core's main sources under <root>, and this folder's programs against them, into $work/<name>
compiled() {
  local out="$work/$1"
  rm -rf "$out/classes" "$out/programs"
  mkdir -p "$out/classes" "$out/programs"
  find "$2/core/src/main/java" -name '*.java' > "$out/sources"
  "$java/javac" -nowarn -proc:none -J-Xmx2g -cp "$jars" -d "$out/classes" @"$out/sources" > "$out/javac.log" 2>&1 \
    && "$java/javac" -nowarn -proc:none -cp "$out/classes:$jars" -d "$out/programs" "${programs[@]}" >> "$out/javac.log" 2>&1 \
    || { echo "$1 does not compile:"; grep -v '^Note:' "$out/javac.log" | head -30; return 1; }
}
# run <name> <root> <heap> <program> <argument...>
run() {
  local out="$work/$1" root="$2" heap="$3"
  shift 3
  "$java/java" -Xss256m "-Xmx$heap" -Duser.timezone=GMT \
    -cp "$out/classes:$root/core/src/main/resources:$root/core/src/main/edge:$jars:$out/programs" "$@"
}
answered() {
  mkdir -p "$work/$1/answers"
  run "$1" "$2" 5g com.legend.compiler.spec.Fingerprint "$work/$1/answers" "$work/projects.pure" "$work/trading.pure" \
    > "$work/$1/run.log" 2>&1 || { echo "$1 failed:"; tail -20 "$work/$1/run.log"; return 1; }
}

# the commit's answers are kept for the next run, by the commit and by what was asked of it
asked="$(cat "$work/projects.pure" "$work/trading.pure" "$here"/*.java | sha1sum | cut -c1-12)"
of="$base-$asked"
if [ ! -d "$work/$of/src" ]; then
  mkdir -p "$work/$of/src"
  git archive "$base" core/src/main | tar -x -C "$work/$of/src"
fi

# both sides at once: two compiles, then two runs
wait_both() { local failed=0; wait "$1" || failed=1; wait "$2" || failed=1; [ $failed -eq 0 ] || exit 1; }
echo "compiling $base and the working tree"
if [ -f "$work/$of/compiled" ]; then true; else compiled "$of" "$work/$of/src" && touch "$work/$of/compiled"; fi & a=$!
compiled tree "$PWD" & b=$!
wait_both $a $b

if [ $timing = yes ]; then
  classpath() { echo "$work/$1/classes:$2/core/src/main/resources:$2/core/src/main/edge:$jars"; }
  paired() { "$java/java" -Xss256m -Xmx6g -Duser.timezone=GMT -cp "$work/tree/programs" Paired "$@"; }
  before="$(classpath "$of" "$work/$of/src")"
  # the control: the commit against itself, which reads the machine's noise
  echo "engine door, projects, $base against itself: $(paired "$before" "$before" "$work/projects.pure" engine 140)"
  for door in engine lite; do for model in trading projects; do
    echo "$door door, $model, $base against the tree: $(paired "$before" "$(classpath tree "$PWD")" "$work/$model.pure" $door 140)"
  done; done
  exit 0
fi

if [ -n "$random" ]; then
  models="$work/$writer-${random// /-}.txt"
  # shellcheck disable=SC2086
  python3 "$here/$writer.py" $random "$models"
  random_answers() {
    run "$1" "$2" 3g com.legend.compiler.spec.RandomAnswers "$models" "$work/$1/random.txt" > "$work/$1/random.log" 2>&1
  }
  echo "asking both of $(grep -c '^=== ' "$models") random models"
  random_answers "$of" "$work/$of/src" & a=$!
  random_answers tree "$PWD" & b=$!
  wait_both $a $b
  python3 "$here/random-compare.py" "$work/$of/random.txt" "$work/tree/random.txt"
  exit $?
fi

echo "asking both"
if [ -f "$work/$of/answered" ]; then true; else answered "$of" "$work/$of/src" && touch "$work/$of/answered"; fi & a=$!
answered tree "$PWD" & b=$!
wait_both $a $b
differ=0
for f in "$work/$of/answers"/*.txt; do
  name="$(basename "$f" .txt)"
  if cmp -s "$f" "$work/tree/answers/$name.txt"; then
    echo "IDENTICAL  $name ($(wc -l < "$f") lines)"
  else
    differ=1
    echo "DIFFERS    $name ($(diff "$f" "$work/tree/answers/$name.txt" | grep -c '^[<>]') lines), the first:"
    diff "$f" "$work/tree/answers/$name.txt" | grep '^[<>]' | head -2 | cut -c1-300 || true
  fi
done
exit $differ
