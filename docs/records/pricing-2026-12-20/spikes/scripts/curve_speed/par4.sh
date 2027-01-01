#!/bin/bash
# Four processes at once, one thread each, N quote sets each (default 25000): numpy's floor, then DuckDB (lean6n,
# unrolled). DuckDB 2.0.1 and numpy in ${PYTHON:-python3}; run 'bench.py lite N' once first for the reference.
cd "$(dirname "$0")"
P=${PYTHON:-python3}
NP=../curve_np_floor.py
N=${1:-25000}
echo "numpy x4:"; for i in 1 2 3 4; do OMP_NUM_THREADS=1 OPENBLAS_NUM_THREADS=1 $P -I $NP $N LINEAR_ZERO | cut -c1-80 & done; wait
for v in lean6n unrolled; do echo "$v x4:"; for i in 1 2 3 4; do $P -I bench.py $v $N 1 3 | head -1 | cut -c1-110 & done; wait; done
