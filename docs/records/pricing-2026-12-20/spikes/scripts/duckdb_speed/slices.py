"""Lite's scenario statement over the whole book: 8 slices one after another, each in a fresh DuckDB (whole, it needs more
memory than this machine has). usage: slices.py [threads]"""
import sys, time
from common import session, swaps
from swaps import lite
sql, times = lite("_scenarios"), []
for i in range(8):
    c = session(int(sys.argv[1]) if len(sys.argv) > 1 else 4); swaps(c, shards=8, shard=i)
    t0 = time.perf_counter(); n = len(c.execute(sql).fetchnumpy()["npv"]); times.append(time.perf_counter() - t0); c.close()
print("lite, 8 slices: %.1f s in all, %.2f to %.2f s each" % (sum(times), min(times), max(times)))
