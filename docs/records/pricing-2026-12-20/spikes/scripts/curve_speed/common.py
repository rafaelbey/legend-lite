"""What the curve speed scripts share: where the spike's data is, where they write, and a DuckDB with the spike's tables
and n quote sets (the base set, sid 0, and n - 1 made from it), set up as lite's DuckDB sessions run."""
import os, sys, tempfile
import duckdb
HERE = os.path.dirname(os.path.abspath(__file__))
SCRIPTS = os.path.dirname(HERE)
DATA = os.path.join(SCRIPTS, "..", "data")
OUT = os.environ.get("CURVE_SPEED_OUT") or os.path.join(tempfile.gettempdir(), "curve_speed")
os.makedirs(OUT, exist_ok=True)
sys.path.insert(0, SCRIPTS)
from curve_setup_tables import setup

MORE_QUOTES = """INSERT INTO quotes SELECT CAST(g AS INT), "qcurve", "qk", "q" + CAST(((g) % 11) - 5 AS DOUBLE) * CAST(0.0001220703125 AS DOUBLE)
      + CAST(((g * 7 + "qk" * 3 + CASE WHEN "qcurve" = 'EUR_D' THEN 0 ELSE 1 END) % 13) - 6 AS DOUBLE) * CAST(0.000030517578125 AS DOUBLE)
      FROM quotes_base, range(1, N_) gen(g)"""

def connect(n, threads=4):
    c = duckdb.connect()
    c.execute("SET disabled_optimizers = 'projection_pullup'")   # as lite's DuckDB sessions run
    c.execute("SET threads = %d" % threads)
    setup(c, DATA)
    c.execute("DELETE FROM quotes")
    c.execute("INSERT INTO quotes SELECT * FROM quotes_base")
    if n > 1:
        c.execute(MORE_QUOTES.replace("N_", str(n)))
    return c
