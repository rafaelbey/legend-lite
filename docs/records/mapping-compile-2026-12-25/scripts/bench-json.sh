#!/usr/bin/env bash
# RECORD (docs/records/mapping-compile-2026-12-25): the benchmark of record, legend-engine's door. S0 is the work folder, as in bench.sh.
# bench-json.sh <rounds>: the model in JSON to every compiler (legend-engine's door), as bench.sh runs the text.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
S0=/tmp/claude-0/s/042001204567/scratchpad; S=$S0/s6; B=$S/bench; OUT=$B/results-json.txt; : > $OUT; cd /tmp
module() { case $1 in start) echo $S/chrome/start/engine;; now) echo $S/chrome/main4/engine;; phase1) echo $S/chrome/p633b/engine;; esac; }
for round in $(seq 1 $1); do
  case $((round % 3)) in 1) order="start now phase1";; 2) order="now phase1 start";; 0) order="phase1 start now";; esac
  for m in projects trading; do
    echo "jvm legend-engine json $m $round $($B/ej/run.sh time $B/$m.json 60 2>&1 | tail -1 | cut -c1-150)" >> $OUT
    for b in $order; do echo "jvm $b json $m $round $($B/one.sh $b json $B/$m.json 60 2>&1 | tail -1 | cut -c1-120)" >> $OUT; done
    for b in $order; do echo "chrome $b json $m $round $(node $B/chrome-one.mjs $(module $b) $B/$m.json json 6 15 2>&1 | tail -1 | cut -c1-140)" >> $OUT; done
  done
done
echo finished >> $OUT
