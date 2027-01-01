#!/bin/bash
# Interleaved timings, one thread, 100k quote sets: numpy's floor and the hand-written variants, twice over.
# usage: runall.sh <variant>...  (DuckDB 2.0.1 and numpy in ${PYTHON:-python3}; run 'bench.py lite 100000' once first)
cd "$(dirname "$0")"
P=${PYTHON:-python3}
NP=../curve_np_floor.py
for pass in 1 2; do
  OMP_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1 $P -I $NP 100000 LINEAR_ZERO
  for v in "$@"; do $P -I bench.py $v 100000 1 3 | head -1; done
done
