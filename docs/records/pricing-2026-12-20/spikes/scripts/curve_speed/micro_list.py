import time, duckdb
c = duckdb.connect(); c.execute("SET threads = 4")
c.execute("CREATE TABLE zs AS SELECT g AS sid, [0.0] || list_transform(range(12), lambda i: 0.02 + i * 0.001 + g * 1e-9) AS zs FROM range(100000) t(g)")
c.execute("""CREATE TABLE dates AS SELECT list(seg ORDER BY i) AS seg, list(da ORDER BY i) AS da, list(db ORDER BY i) AS db FROM
   (SELECT i, 1 + (i % 12) AS seg, 0.1 + i * 0.01 AS da, 0.2 + i * 0.02 AS db FROM range(76) t(i))""")
def t(label, sql):
    t0 = time.perf_counter(); c.execute(sql); print("%-40s %.3f s" % (label, time.perf_counter() - t0))
t("lists: 76 DFs per sid, list_transform", """CREATE OR REPLACE TABLE dfs AS SELECT sid,
   list_transform(range(1, 77), lambda i: exp(0.0 - (d.da[i] * z.zs[d.seg[i]] + d.db[i] * z.zs[d.seg[i] + 1]))) AS dfs FROM zs z, dates d""")
print(c.execute("SELECT sum(list_sum(dfs)) FROM dfs").fetchone())
c.execute("CREATE TABLE zrows AS SELECT sid, generate_subscripts(zs, 1) AS k, unnest(zs) AS z FROM zs")
c.execute("CREATE TABLE drows AS SELECT i + 1 AS i, 1 + (i % 12) AS seg, 0.1 + i * 0.01 AS da, 0.2 + i * 0.02 AS db FROM range(76) t(i)")
t("rows: 76 DFs per sid, two joins", """CREATE OR REPLACE TABLE dfr AS SELECT a.sid, d.i, exp(0.0 - (d.da * a.z + d.db * b.z)) AS dv
   FROM drows d JOIN zrows a ON a.k = d.seg JOIN zrows b ON b.sid = a.sid AND b.k = d.seg + 1""")
print(c.execute("SELECT sum(dv) FROM dfr").fetchone())
t("rows to lists: list(dv ORDER BY i)", "CREATE OR REPLACE TABLE dfl AS SELECT sid, list(dv ORDER BY i) AS dfs FROM dfr GROUP BY sid")
c.execute("""CREATE TABLE st AS SELECT k, list_transform(range(20), lambda j: 1 + ((k * 7 + j * 3) % 76)) AS idx,
   list_transform(range(20), lambda j: 0.25 + j * 0.001) AS yf FROM range(1, 12) t(k)""")
t("dot products: 11 per sid, 20 terms", """CREATE OR REPLACE TABLE an AS SELECT d.sid, s.k, list_dot_product(s.yf, list_select(d.dfs, s.idx)) AS an
   FROM dfs d, st s""")
print(c.execute("SELECT count(*), sum(an) FROM an").fetchone())
