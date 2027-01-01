"""The curve spike's tables on DuckDB, for the sharded runs (curve_shard.py)."""
ddl = [
 'CREATE TABLE cals ("cal" VARCHAR(10) NOT NULL, "ci" INTEGER NOT NULL)',
 'CREATE TABLE holiday ("hcal" VARCHAR(10) NOT NULL, "hd" DATE NOT NULL)',
 'CREATE TABLE knots ("curve" VARCHAR(10) NOT NULL, "pillar" VARCHAR(5) NOT NULL, "kd" DATE NOT NULL, "z" DOUBLE NOT NULL)',
 'CREATE TABLE curves ("curve" VARCHAR(10) NOT NULL, "cid" INTEGER NOT NULL, "interp" VARCHAR(20) NOT NULL, "extrap" VARCHAR(20) NOT NULL)',
 'CREATE TABLE legs ("trade" INTEGER NOT NULL, "leg" INTEGER NOT NULL, "dir" INTEGER NOT NULL, "kind" VARCHAR(8) NOT NULL, "ccy" VARCHAR(3) NOT NULL, "notional" DOUBLE NOT NULL, "start_d" DATE NOT NULL, "end_d" DATE NOT NULL, "months" INTEGER NOT NULL, "cal" VARCHAR(10) NOT NULL, "bdc" VARCHAR(4) NOT NULL, "eom" INTEGER NOT NULL, "paycal" VARCHAR(10) NOT NULL, "paylag" INTEGER NOT NULL, "dc" VARCHAR(10) NOT NULL, "rate" DOUBLE NOT NULL, "idx" VARCHAR(10) NOT NULL, "lookback" INTEGER NOT NULL, "lockout" INTEGER NOT NULL, "shift" INTEGER NOT NULL)',
 'CREATE TABLE indices ("idx" VARCHAR(10) NOT NULL, "tenor" INTEGER NOT NULL, "fixdays" INTEGER NOT NULL, "icl" VARCHAR(10) NOT NULL, "ibdc" VARCHAR(4) NOT NULL, "ieom" INTEGER NOT NULL, "idc" VARCHAR(10) NOT NULL, "pcurve" VARCHAR(10) NOT NULL)',
 'CREATE TABLE fras ("trade" INTEGER NOT NULL, "fidx" VARCHAR(10) NOT NULL, "fv" DATE NOT NULL, "fm" DATE NOT NULL, "k" DOUBLE NOT NULL, "notional" DOUBLE NOT NULL, "dir" INTEGER NOT NULL)',
 'CREATE TABLE deposits ("trade" INTEGER NOT NULL, "ccy" VARCHAR(3) NOT NULL, "notional" DOUBLE NOT NULL, "ds" DATE NOT NULL, "de" DATE NOT NULL, "k" DOUBLE NOT NULL, "dc" VARCHAR(10) NOT NULL)',
 'CREATE TABLE days ("n" INTEGER NOT NULL)',
 'CREATE TABLE scen ("sid" INTEGER NOT NULL, "scurve" VARCHAR(10) NOT NULL, "spillar" VARCHAR(5) NOT NULL, "dz" DOUBLE NOT NULL)',
 'CREATE TABLE cinst ("curve" VARCHAR(10) NOT NULL, "k" INTEGER NOT NULL, "kind" VARCHAR(4) NOT NULL, "trade" INTEGER NOT NULL, "label" VARCHAR(5) NOT NULL)',
 'CREATE TABLE quotes ("sid" INTEGER NOT NULL, "qcurve" VARCHAR(10) NOT NULL, "qk" INTEGER NOT NULL, "q" DOUBLE NOT NULL)',
]
def setup(c, data):
    """The spike's tables on the DuckDB connection c, filled from the data directory; quotes_base keeps the base quote set (sid 0)."""
    for d in ddl:
        c.execute(d)
    for f in ("lr_data.sql", "curve_data.sql"):
        for line in open(data + "/" + f):
            if line.strip():
                c.execute(line.strip().rstrip(";"))
    c.execute("INSERT INTO days SELECT range FROM range(0, 10000)")
    c.execute("INSERT INTO curves VALUES ('EUR_D', 1, 'LINEAR_ZERO', 'FLAT_FWD'), ('EUR_3M', 2, 'LINEAR_ZERO', 'FLAT_FWD'), ('USD_D', 3, 'LINEAR_ZERO', 'FLAT_FWD')")
    c.execute("CREATE TABLE quotes_base AS SELECT * FROM quotes")
