#!/usr/bin/env bash
# pair.sh <module folder A> <module folder B> <model> <lite|engine|json> [launches, 4] [pairs, 24]: B against A in Chromium.
# A folder is what bazel-bin/wasm/planner_dir (lite's door) or engine_planner_dir (legend-engine's, `json` or `engine`) holds
# at a commit. Nothing else may run meanwhile; `bazel shutdown` first.
here=$(cd "$(dirname "$0")" && pwd); out=$(mktemp)
for l in $(seq 1 "${5:-4}"); do RAW=1 GC=1 node "$here/pair.mjs" "$1" "$2" "$3" "$4" 10 "${6:-24}" $((l*31)) >> "$out"; done
python3 "$here/pairstat.py" "$out"
