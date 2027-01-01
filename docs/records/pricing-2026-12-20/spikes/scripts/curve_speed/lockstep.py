"""Are the quote sets in step? Per curve, rows by (k, it) in the recursion's output: one count per pair means every quote
set took the same rounds for every knot. usage: lockstep.py <variant with lite's rounds, e.g. lite> <quote sets>"""
import sys
import os
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))   # also under python -I
from common import connect
import variants
c = connect(int(sys.argv[2]))
for tname, sql in getattr(variants, sys.argv[1])():
    c.execute("CREATE TEMP TABLE %s AS %s" % (tname, sql))
for t in ("__let15", "__let18"):
    print(t, c.execute("SELECT k, it, count(*) FROM %s GROUP BY k, it ORDER BY k, it" % t).fetchall())
