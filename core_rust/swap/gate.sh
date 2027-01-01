#!/bin/sh
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
#
# A LAYER'S GATE, ONE RE-RUN COMMAND (the owner's seven-item bar, item 6; docs/rust-port/PHASE3_SHIM_DESIGN.md,
# rulings 63-67). From the workspace root:
#
#     core_rust/swap/gate.sh LAYER [OUT_DIR]     LAYER = parser | sql
#     (core_rust/swap/parser_gate.sh and core_rust/swap/sql_gate.sh are this script with the layer said;
#      BAZEL="bazel ..." and BAZEL_ARGS="--disk_cache=..." are honoured)
#
# 1. main's full suite with ONLY that layer swapped to Rust (--//core_rust:swap=//core_rust:LAYER), held to
#    core_rust/swap/LAYER/SWAP_DIFFERENCES.tsv and SWAP_REFERENCE.tsv by swap_check.py (item 3). The same run holds,
#    as its own test targets, the layer's differentials over the saved and the suite inputs (items 1, 2), its seeded
#    mutation tests at their lane size (item 4) and its entry-point table and reach guard (item 5):
#      parser  //rust/lite-front:front_*_differential_test; //rust/lite-front:front_fuzz_test,
#              //rust/lite-ffi:ffi_fuzz_test; //core_rust:parser_entry_points_test, :parser_reach_guard_test
#      sql     //rust/lite-dialect:dialect_differential_test, :dialect_crash_test, //rust/lite-sql:mir_round_trip_test;
#              //rust/lite-dialect:dialect_fuzz_test, //rust/lite-ffi:ffi_dialect_fuzz_test;
#              //core_rust:sql_entry_points_test, :sql_reach_guard_test
# 2. the full suite with the flag unset (main's own behaviour: nothing moved).
# 3. the layer's benchmark's 10% regression test (item 7; needs a quiet machine on AC: GATE_BENCH=0 -- or, for the
#    parser, the older PARSER_GATE_BENCH=0 -- skips it). The parser's: against its newest committed record (`python3
#    rust/tools/parser-bench/bench.py record` takes a new one), its rows ratios to Java's of the same run. SQL
#    generation's, since 2027-01-01: Rust's own numbers against its newest committed reference (`bench.py sql
#    reference`, docs/rust-port/SQL_BENCH.md, "The redesign of the 10% test"), Java timed beside as the machine's
#    control. Main's jars come from this Bazel (flag unset, by cquery), or from BENCH_JARS when that names a snapshot.
#    A take the machine disturbed gives no verdict (exit 2, NO VERDICT in its log) and is red here: run the step
#    again.
# The mutation tests' full size is LITE_FUZZ_SIZE=full on the layer's two targets (docs/rust-port/PARSER_FUZZ.md,
# SQL_FUZZ.md).
# Exit code: 0 when every step is green; else the number of red steps (98: no such layer; 99: no OUT_DIR).
set -u
LAYER=${1:-}
case "$LAYER" in
    parser) BENCH_LAYER="" ;;
    sql) BENCH_LAYER="sql" ;;
    *) echo "usage: core_rust/swap/gate.sh parser|sql [OUT_DIR]" >&2; exit 98 ;;
esac
OUT=${2:-${TMPDIR:-/tmp}/$LAYER-gate.$$}
BAZEL=${BAZEL:-bazel}
mkdir -p "$OUT" || exit 99
red=0
step() { name=$1; shift; echo "== $name"; if "$@" > "$OUT/$name.log" 2>&1; then echo "   green"; else echo "   RED ($OUT/$name.log)"; red=$((red + 1)); fi; }

# shellcheck disable=SC2086
$BAZEL test //... --keep_going ${BAZEL_ARGS:-} "--//core_rust:swap=//core_rust:$LAYER" \
    --build_event_json_file="$OUT/swapped.bep.json" > "$OUT/swapped.test.log" 2>&1
echo "== swapped suite: bazel exit $? (3 = some test failed: the list decides)"
step swapped-against-the-list python3 core_rust/swap/swap_check.py "$LAYER" "$OUT/swapped.bep.json" bazel-testlogs
# shellcheck disable=SC2086
step unset-suite $BAZEL test //... --keep_going ${BAZEL_ARGS:-} --build_event_json_file="$OUT/unset.bep.json"
BENCH=${GATE_BENCH:-1}
if [ "$LAYER" = parser ]; then BENCH=${PARSER_GATE_BENCH:-$BENCH}; fi
if [ "$BENCH" != 0 ]; then
    # shellcheck disable=SC2086
    step bench-regress env BENCH_OUT="$OUT/bench" BENCH_BAZEL="$BAZEL" BENCH_BAZEL_ARGS="${BAZEL_ARGS:-}" \
        python3 rust/tools/parser-bench/bench.py $BENCH_LAYER regress
fi
echo "$LAYER gate: $red red step(s); logs in $OUT"
exit $red
