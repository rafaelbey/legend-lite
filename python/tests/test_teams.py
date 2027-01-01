"""Teams that use each other's data (teams.py) on one DuckDB file, which has no accounts."""

import duckdb
import teams


class OnAFile(teams.Teams):
    accounts = False

    def connection(self):
        file = (self.folder / "shared.duckdb").as_posix()
        return f"type: DuckDB; specification: DuckDB {{ path: '{file}'; }}; auth: Test;"

    def session(self, team):
        return {}

    def sql(self, team, statement):
        with duckdb.connect(self.folder / "shared.duckdb") as c:
            return c.execute(statement).fetchall()

    def give(self, team, product, views, functions, to):
        pass

    def test_a_product_over_a_function_that_an_earlier_lite_deployed(self):
        self.all_there()
        # its text calls its rows as any statement of that lite did
        rows = 'SELECT t0.ID AS ID, t0.SYMBOL AS SYMBOL, t0.QTY AS QTY FROM "desk_tables"."TRADE" AS t0'
        where = "t0.LAKE_OUT_ID = 999999999 AND t0.SYMBOL = CAST(symbol AS VARCHAR)"
        made = f'SELECT * FROM ({rows} WHERE {where}) AS "of" (ID, SYMBOL, QTY)'
        with duckdb.connect(self.folder / "shared.duckdb") as c:
            c.execute(f"CREATE OR REPLACE MACRO desk__Book.trades_of(symbol) AS TABLE {made}")
        self.deploy("risk", deployment="Shares")
        counted = [("AAPL", 2), ("MSFT", 1), ("TSLA", 1)]
        self.assertEqual(sorted(self.ask("risk", "|#P{@risk::Over.counted}#")), counted)
