#!/usr/bin/env bash
# Spikes S1 and S5 of docs/ARROW_DATA_PATH_PLAN_2026_12_06.md (P1), from a cold shell, with no arguments:
# docs/records/arrow-p1-spikes-2026-12-08/S1-S5-duckdb-ffm.md reports what this prints.
#
#   1. the pinned DuckDB JDBC jar, its sha256 checked against tools/deps/jars_table.bzl's pin;
#   2. the spike compiled into a work directory OUTSIDE the repository (nothing is written in the tree);
#   3. the scorecard's 10M x 5 BENCH table regenerated;
#   4. every timed number, each mode in its own JVM, a warm-up and then REPS reps, median and min in milliseconds;
#   5. the leak check (25 full cycles) and the planted leak (4 cycles, each batch's release skipped);
#   6. the value check: three IPC streams written and read by pyarrow against the JDBC route's getters;
#   7. S5, the sharing spike.
# The machine's load (ps, sorted by CPU) is printed before and after the timings: on a shared machine every
# timing is preliminary.
#
# Environment (all optional):
#   S1S5_JAR      the duckdb_jdbc-1.5.6.0.jar to use (default: Bazel's fetched copy if found, else Maven Central
#                 into the work directory); its sha256 must equal the pin either way
#   JAVA_HOME     a JDK of 22 or later (FFM); default the Temurin 25 this was measured on
#   S1S5_WORK     the work directory (default: a new one under $TMPDIR); about 2.2 GB at its peak
#   S1S5_REPS     reps after the warm-up for the ADBC and hybrid rows (default 7); S1S5_JDBC_REPS for JDBC (5)
#   S1S5_PYTHON   a Python of 3.10 or later for step 6's venv (default: the newest python3.1x on PATH)
#   S1S5_VALUES   0 skips step 6 (it makes a venv and installs pyarrow 23.0.1 from PyPI with --require-hashes,
#                 the hashes of tools/python/requirements_lock.txt)
#   S1S5_KEEP     1 keeps the 512 MB streams and the JDBC dump after the value check
set -euo pipefail
HOME=${HOME:-$(eval echo "~$(id -un)")}   # a shell started with an empty environment

HERE=$(cd "$(dirname "$0")" && pwd)
ROOT=$(cd "$HERE/../../.." && pwd)
PIN_COORD="org.duckdb:duckdb_jdbc:1.5.6.0"
PIN_SHA=04ae3375d7c40dc88dc9bf0014b82ba5e66715564584af4e3abea39c7ba144d3
ROWS=10000000
REPS=${S1S5_REPS:-7}
JDBC_REPS=${S1S5_JDBC_REPS:-5}
JAVA_HOME=${JAVA_HOME:-/Library/Java/JavaVirtualMachines/temurin-25.jdk/Contents/Home}
WORK=${S1S5_WORK:-$(mktemp -d "${TMPDIR:-/tmp}/s1s5.XXXXXX")}
mkdir -p "$WORK"
WORK=$(cd "$WORK" && pwd)
case "$WORK/" in "$ROOT"/*) echo "S1S5_WORK must be outside the repository ($ROOT)" >&2; exit 2 ;; esac

sha256() { if command -v sha256sum >/dev/null; then sha256sum "$1" | cut -d' ' -f1; else shasum -a 256 "$1" | cut -d' ' -f1; fi; }
load() {   # head closes the pipe early: ps's SIGPIPE is not a failure
  if [ "$(uname)" = Darwin ]; then ps -Ao pcpu,comm -r | head || true; else ps -Ao pcpu,comm --sort=-pcpu | head || true; fi
}
say() { printf '\n==== %s\n' "$*"; }

# ---- 1. the jar ---------------------------------------------------------------------------------------------------
JAR=${S1S5_JAR:-}
if [ -z "$JAR" ]; then
  for c in "$HOME"/.local/graalvm/bazel-root/*/external/+product_jars+duckdb_jdbc/jar/duckdb_jdbc-1.5.6.0.jar \
           /private/var/tmp/_bazel_"$(id -un)"/*/external/+product_jars+duckdb_jdbc/jar/duckdb_jdbc-1.5.6.0.jar \
           "$HOME"/.cache/bazel/_bazel_"$(id -un)"/*/external/+product_jars+duckdb_jdbc/jar/duckdb_jdbc-1.5.6.0.jar; do
    if [ -f "$c" ]; then JAR=$c; break; fi
  done
fi
if [ -z "$JAR" ]; then
  mkdir -p "$WORK/dl-jar"
  JAR="$WORK/dl-jar/duckdb_jdbc-1.5.6.0.jar"
  curl -fsSL -o "$JAR" https://repo1.maven.org/maven2/org/duckdb/duckdb_jdbc/1.5.6.0/duckdb_jdbc-1.5.6.0.jar
fi
GOT=$(sha256 "$JAR")
if [ "$GOT" != "$PIN_SHA" ]; then echo "$JAR: sha256 $GOT, the pin is $PIN_SHA" >&2; exit 1; fi

say "setup"
echo "work directory: $WORK"
echo "jar: $JAR ($PIN_COORD, sha256 $GOT = the pin)"
echo "commit: $(git -C "$ROOT" rev-parse HEAD 2>/dev/null || echo unknown)"
"$JAVA_HOME/bin/java" -version 2>&1 | head -2 || true
if [ "$(uname)" = Darwin ]; then
  echo "machine: $(sysctl -n machdep.cpu.brand_string), $(sysctl -n hw.ncpu) cores, $(( $(sysctl -n hw.memsize) / 1073741824 )) GB," \
       "macOS $(sw_vers -productVersion)"
else
  echo "machine: $(uname -srm), $(nproc) cores"
fi

# ---- 2. compile ---------------------------------------------------------------------------------------------------
"$JAVA_HOME/bin/javac" -Xlint:-options -d "$WORK/classes" "$HERE"/src/spike/*.java "$HERE/Version.java" \
  "$ROOT"/arrow_ipc/src/main/java/com/legend/arrowipc/*.java "$ROOT"/base/src/main/java/com/legend/base/Nullable.java
cd "$WORK"   # S5 opens ":memory:NAME" through the C API, which DuckDB reads as a file in the working directory
JAVA=("$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED "-XX:ErrorFile=$WORK/hs_err_%p.log" -cp "$WORK/classes:$JAR")
DB="$WORK/bench.duckdb"
LOG="$WORK/run.log"
: > "$LOG"
run() { "${JAVA[@]}" "$@" 2>&1 | tee -a "$LOG"; }

# ---- 3. the table -------------------------------------------------------------------------------------------------
say "the BENCH table, the plan, the ADBC driver table"
run Version
run spike.S1 gen "$DB" "$ROWS"
run spike.S1 explain "$DB"
run spike.S1 table

# ---- 4. the timings -----------------------------------------------------------------------------------------------
say "machine load before the timings (ps, by CPU)"
load
say "JDBC, a getter per cell ($JDBC_REPS reps after a warm-up)"
run spike.S1 jdbc "$DB" "$ROWS" "$JDBC_REPS"
for f in none copy lengths; do
  say "ADBC, framer $f ($REPS reps after a warm-up)"
  run spike.S1 adbc "$DB" "$ROWS" "$REPS" "$f"
done
for spec in "2048 none" "2048 lengths" "2048 lengths stream" "122880 lengths"; do
  say "hybrid: JDBC executes, its Arrow export read through FFM ($spec; $REPS reps after a warm-up)"
  # shellcheck disable=SC2086
  run spike.S1 hybrid "$DB" "$ROWS" "$REPS" $spec
done
say "machine load after the timings (ps, by CPU)"
load

# ---- 5. leaks -----------------------------------------------------------------------------------------------------
say "leak: 25 full ADBC cycles (heap fixed and pre-touched, so RSS is not the heap growing)"
LEAKJVM=(-Xms512m -Xmx512m -XX:+AlwaysPreTouch -XX:NativeMemoryTracking=summary)
"$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED "${LEAKJVM[@]}" "-XX:ErrorFile=$WORK/hs_err_%p.log" \
  -cp "$WORK/classes:$JAR" spike.S1 leak "$DB" "$ROWS" 25 none 2>&1 | tee -a "$LOG"
say "planted leak: 4 cycles, each batch's release skipped (what each witness sees)"
"$JAVA_HOME/bin/java" --enable-native-access=ALL-UNNAMED "${LEAKJVM[@]}" "-XX:ErrorFile=$WORK/hs_err_%p.log" \
  -cp "$WORK/classes:$JAR" spike.S1 leak "$DB" "$ROWS" 4 arrays 2>&1 | tee -a "$LOG"

# ---- 6. values ----------------------------------------------------------------------------------------------------
if [ "${S1S5_VALUES:-1}" != 0 ]; then
  say "values: pyarrow reads each IPC stream; compared with the JDBC route's getters"
  if [ ! -x "$WORK/venv/bin/python" ]; then
    PY=
    for c in ${S1S5_PYTHON:-} python3.13 python3.12 python3.11 python3.10 python3; do
      if command -v "$c" >/dev/null && "$c" -c 'import sys; sys.exit(sys.version_info < (3, 10))'; then PY=$c; break; fi
    done
    if [ -z "$PY" ]; then echo "no Python 3.10 or later (pyarrow 23's wheels need one); set S1S5_PYTHON" >&2; exit 1; fi
    "$PY" -m venv "$WORK/venv"
    awk '/^pyarrow==/{p=1} p{print} p&&!/\\$/{exit}' "$ROOT/tools/python/requirements_lock.txt" > "$WORK/pyarrow-req.txt"
    "$WORK/venv/bin/pip" install --quiet --require-hashes --only-binary=:all: -r "$WORK/pyarrow-req.txt"
  fi
  "$WORK/venv/bin/python" -c 'import pyarrow; print("pyarrow", pyarrow.__version__)'
  run spike.S1 dump "$DB" "$ROWS" "$WORK/jdbc-dump"
  run spike.S1 file "$DB" "$ROWS" "$WORK/adbc-lengths.arrows" lengths
  run spike.S1 file "$DB" "$ROWS" "$WORK/adbc-copy.arrows" copy
  run spike.S1 hfile "$DB" "$ROWS" "$WORK/hybrid.arrows" 2048
  for s in adbc-lengths adbc-copy hybrid; do
    echo "-- $s"
    "$WORK/venv/bin/python" -I "$HERE/compare.py" "$WORK/$s.arrows" "$WORK/jdbc-dump" | tee -a "$LOG"
  done
  echo "-- where two runs' bytes differ (adbc-lengths against adbc-copy, written by two runs)"
  "$WORK/venv/bin/python" -I "$HERE/where_bytes_differ.py" "$WORK/adbc-lengths.arrows" "$WORK/adbc-copy.arrows" \
    | tee -a "$LOG"
  if [ "${S1S5_KEEP:-0}" != 1 ]; then rm -rf "$WORK"/*.arrows "$WORK/jdbc-dump"; fi
fi

# ---- 7. S5 --------------------------------------------------------------------------------------------------------
say "S5: one image, and every way to share a database between JDBC and FFM"
run spike.S5 "$WORK/s5"

say "every RESULT line (the whole output: $LOG)"
grep '^RESULT' "$LOG"
