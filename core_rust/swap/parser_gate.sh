#!/bin/sh
# Copyright 2026 Legend Contributors
# SPDX-License-Identifier: Apache-2.0
#
# THE PARSER GATE'S ONE RE-RUN COMMAND (the owner's seven-item bar, item 6; docs/rust-port/PHASE3_SHIM_DESIGN.md,
# rulings 63-65). From the workspace root:
#
#     core_rust/swap/parser_gate.sh [OUT_DIR]        (BAZEL="bazel ..." and BAZEL_ARGS="--disk_cache=..." are honoured)
#
# 1. main's full suite with ONLY the parser swapped to Rust, held to core_rust/swap/parser/SWAP_DIFFERENCES.tsv and
#    SWAP_REFERENCE.tsv by swap_check.py (item 3). The same run holds, as its own test targets: the front
#    differentials over the saved and the suite inputs (items 1, 2: //rust/lite-front:front_*_differential_test), the
#    seeded mutation test at its lane size (item 4: //rust/lite-front:front_fuzz_test, //rust/lite-ffi:ffi_fuzz_test),
#    the entry-point table and the reach guard (item 5: //core_rust:parser_entry_points_test,
#    //core_rust:parser_reach_guard_test).
# 2. the full suite with the flag unset, held to rust/BASELINE.tsv's targets by the same script's reference
#    (main's own behaviour: nothing moved).
# 3. the benchmark's 10% regression test against the newest committed record (item 7; needs a quiet machine on AC:
#    PARSER_GATE_BENCH=0 skips it, and `python3 rust/tools/parser-bench/bench.py record` takes a new record). It
#    times Rust beside main's Java in the one run (its rows are ratios to Java's): main's jars come from this Bazel
#    (flag unset, by cquery), or from BENCH_JARS when that names a snapshot. A take the machine disturbed gives
#    no verdict (exit 2, NO VERDICT in its log) and is red here: run the step again.
# The mutation test's full size is LITE_FUZZ_SIZE=full on its two targets (docs/rust-port/PARSER_FUZZ.md).
# Exit code: 0 when every step is green; else the number of red steps.
set -u
OUT=${1:-${TMPDIR:-/tmp}/parser-gate.$$}
BAZEL=${BAZEL:-bazel}
mkdir -p "$OUT" || exit 99
red=0
step() { name=$1; shift; echo "== $name"; if "$@" > "$OUT/$name.log" 2>&1; then echo "   green"; else echo "   RED ($OUT/$name.log)"; red=$((red + 1)); fi; }

# shellcheck disable=SC2086
$BAZEL test //... --keep_going ${BAZEL_ARGS:-} --//core_rust:swap=//core_rust:parser \
    --build_event_json_file="$OUT/swapped.bep.json" > "$OUT/swapped.test.log" 2>&1
echo "== swapped suite: bazel exit $? (3 = some test failed: the list decides)"
step swapped-against-the-list python3 core_rust/swap/swap_check.py parser "$OUT/swapped.bep.json" bazel-testlogs
# shellcheck disable=SC2086
step unset-suite $BAZEL test //... --keep_going ${BAZEL_ARGS:-} --build_event_json_file="$OUT/unset.bep.json"
if [ "${PARSER_GATE_BENCH:-1}" != 0 ]; then
    step bench-regress env BENCH_OUT="$OUT/bench" BENCH_BAZEL="$BAZEL" BENCH_BAZEL_ARGS="${BAZEL_ARGS:-}" \
        python3 rust/tools/parser-bench/bench.py regress
fi
echo "parser gate: $red red step(s); logs in $OUT"
exit $red
