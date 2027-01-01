#!/usr/bin/env bash
# RECORD (docs/records/mapping-compile-2026-12-25): the benchmark of record. S0 is the work folder: a build a folder under
# s6/bench/jvm (its classes and sources) and s6/chrome (its browser modules), one.sh starting OneCheck on one of them.
# bench.sh <rounds>: every cell in a process of its own, one at a time, the builds' order turned each round.
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS
S0=/tmp/claude-0/s/042001204567/scratchpad; S=$S0/s6; B=$S/bench; R=/home/user/legend-lite/bazel-bin/tools/engine-runner/compile_all_bench; OUT=$B/results.txt; : > $OUT; cd /tmp
model() { [ $1 = projects ] && echo $S0/big/model.pure || echo $B/trading.pure; }
module() { case $1 in start) echo $S/chrome/start/$2;; now) echo $S/chrome/main4/$2;; phase1) echo $S/chrome/p633b/$2;; esac; }
for round in $(seq 1 $1); do
  case $((round % 3)) in 1) order="start now phase1";; 2) order="now phase1 start";; 0) order="phase1 start now";; esac
  for m in projects trading; do
    for d in engine lite; do
      for b in $order; do echo "jvm $b $d $m $round $($B/one.sh $b $d $(model $m) 60 2>&1 | tail -1 | cut -c1-150)" >> $OUT; done
      for b in $order; do echo "chrome $b $d $m $round $(node $B/chrome-one.mjs $(module $b $d) $(model $m) $d 6 15 2>&1 | tail -1 | cut -c1-160)" >> $OUT; done
    done
    $R engine --model $(model $m) --runs 20 > $B/le-$m-$round.txt 2>&1
    echo "jvm legend-engine engine $m $round $(python3 - $B/le-$m-$round.txt <<'PY'
import re,sys,statistics as st
r=[tuple(map(float,x)) for x in re.findall(r'parse_ms=([\d.]+) compile_ms=([\d.]+) total_ms=([\d.]+) ok=true',open(sys.argv[1]).read())]
l=r[len(r)//2:]
print('median %.1f fastest %.1f first %.0f parse %.1f compile %.1f runs %d'%(st.median(x[2] for x in l),min(x[2] for x in l),r[0][2],st.median(x[0] for x in l),st.median(x[1] for x in l),len(r)))
PY
)" >> $OUT
  done
done
echo finished >> $OUT
