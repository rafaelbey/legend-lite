"""A query from Python on its runtime's own database (legend_lite/queries.py), held to the values that every runner of one
answers alike (engine-client/test/fixtures/typed-answers.json): on DuckDB here, on a Postgres server
(test_queries_postgres.py) and on a Snowflake account (test_deployment_snowflake_live.py)."""

import datetime
import json
import os
import tempfile
import unittest
from decimal import Decimal
from pathlib import Path
from typing import Any

import duckdb

import legend_lite as ll
from legend_lite import _planned, _types

TYPED = json.loads(Path(os.environ["LEGEND_LITE_TYPED_ANSWERS"]).read_text(encoding="utf-8"))
RUNTIME = TYPED["runtime"]
VARIANT = "meta::pure::metamodel::variant::Variant"
TABLE = """###Relational
Database t::DB ( Table T ( ID BIGINT PRIMARY KEY, S VARCHAR(20) ) )
###Connection
RelationalDatabaseConnection t::On { store: t::DB; {CONNECTION} }
###Mapping
Mapping t::M ( )
###Runtime
Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ db: t::On ] ]; }
"""


def value(column_type, text):
    """The Python value that ``text`` says, of a column of ``column_type``; a list's, each of its own."""
    if isinstance(text, list):
        return [value(column_type, one) for one in text]
    if text is None or _types.is_string(column_type):
        return text
    if _types.plain_type(column_type) == "Any":
        return json.loads(text)
    if column_type == "StrictTime":
        return datetime.time.fromisoformat(text)
    if _types.is_strict_date(column_type):
        return datetime.date.fromisoformat(text)
    if _types.is_date_time(column_type) or (_types.is_date(column_type) and "T" in text):
        return datetime.datetime.fromisoformat(text)
    if _types.is_boolean(column_type):
        return text == "true"
    whole = _types.is_integer(column_type) or (_types.is_number(column_type) and text.isdigit())
    return (int if whole else Decimal if _types.is_decimal(column_type) else float)(text)


class TheValues(unittest.TestCase):
    """What every database answers, for the test case of each."""

    def said(self, connection, opens=None, where="rows", **road):
        """Each case's rows as they were answered and as they should be, written alike: a type beside each value (a
        decimal's digits and a NaN are in its text), and a document by what it holds. What a case is handed is what Python has
        for each type. ``where``: the case's field for what is answered there instead of what every runner answers."""
        for case in TYPED["cases"]:
            with self.subTest(case["name"]):
                params = {name: value(*typed) for name, typed in case.get("params", {}).items()}

                def asked(case=case, params=params):
                    model = TYPED["model"].replace("{CONNECTION}", connection)
                    return ll.run_query(model, case["query"], RUNTIME, params, opens=opens, **road)

                should_be = case.get(where, case["rows"])
                if isinstance(should_be, str):
                    with self.assertRaises(ll.LegendError) as refused:
                        asked()
                    self.assertEqual(str(refused.exception), should_be)
                    continue
                rows = asked()
                names, types = zip(*case["columns"], strict=True)
                self.assertEqual([list(row) for row in rows], [list(names)] * len(should_be))
                for row, its in zip(rows, should_be, strict=True):
                    for column_type, answered, text in zip(types, row.values(), its, strict=True):
                        if column_type == VARIANT:
                            self.assertEqual(json.loads(answered), json.loads(text))
                        else:
                            self.assertEqual(repr(answered), repr(value(column_type, text)))

    def compared(self, connection, makes, opens=None):
        """What a query is handed, beside a table that ``makes`` makes: a decimal by all its digits, where a text would be
        read by those of the column; a list as one value; and a number as the kind it is."""
        model = TABLE.replace("{CONNECTION}", connection).replace(
            "S VARCHAR(20)", "S VARCHAR(20), P DECIMAL(18,4), MADE TIMESTAMP"
        )
        makes(
            "CREATE TABLE T (ID BIGINT PRIMARY KEY, S VARCHAR(20), P DECIMAL(18,4), MADE TIMESTAMP); INSERT INTO T VALUES"
            " (1, 'a', 1.0001, '2026-12-26 10:00:00.5'), (2, 'b?', 1.0002, NULL), (3, NULL, NULL, NULL)"
        )

        def ids(query, **params):
            asked = f"{query}->select(~ID)->sort(~ID->ascending())}}"
            return [r["ID"] for r in ll.run_query(model, asked, "t::RT", params, opens=opens)]

        above = "{d: Decimal[1]|#>{t::DB.T}#->filter(r|$r.P->toOne() > $d)"
        self.assertEqual([ids(above, d=d) for d in (Decimal("1.00005"), "1.00005", "1.0001")], [[1, 2], [1, 2], [2]])
        among = (
            "{l: Integer[*], s: String[*], t: DateTime[*]|#>{t::DB.T}#->filter(r|$r.ID->in($l)"
            " || $r.S->toOne()->in($s) || $r.MADE->toOne()->in($t))"
        )
        at = datetime.datetime.fromisoformat("2026-12-26T11:00:00.5+01:00")
        given = [([1], ["b?"], None), ([], [], []), ([3], None, [at])]
        self.assertEqual([ids(among, l=n, s=s, t=t) for n, s, t in given], [[1, 2], [], [1, 3]])
        finer = r"^the list parameter 't' holds 2026-12-26T10:00:00\.123456700, which has more fraction digits than"
        with self.assertRaisesRegex(ValueError, finer):
            ids(among, t=["2026-12-26T10:00:00.1234567"])
        past = "{x: Number[1]|#>{t::DB.T}#->filter(r|$r.ID > $x)"
        self.assertEqual([ids(past, x=x) for x in (1, Decimal("1.5"), 2.5, "2.0")], [[2, 3], [2, 3], [3], [3]])
        # what is computed with a small number fits in 64 bits, whatever the driver would send it as
        square = "{x: Number[1], n: Integer[1]|#>{t::DB.T}#->filter(r|($x * $x > $r.ID) && ($n * $n > $r.ID))"
        for x in (30_000, 100_000, 3_000_000_000, Decimal("1.8"), 1.8):
            self.assertEqual(ids(square, x=x, n=100_000), [1, 2, 3])
        none = "{x: Number[0..1]|#>{t::DB.T}#->filter(r|$x->isEmpty() || ($r.ID > $x->toOne()))"
        self.assertEqual([ids(none, x=None), ids(none, x=2)], [[1, 2, 3], [3]])
        alone = "{x: Number[0..1]|#>{t::DB.T}#->filter(r|$x->isEmpty())"
        self.assertEqual([ids(alone, x=None), ids(alone, x=2)], [[1, 2, 3], []])

    def together(self, connection, makes, opens=None):
        """Two tables that ``makes`` makes, put together as they are, each column of numbers that the second one keeps as
        another type: decimals of other places, whole numbers and decimals, and floating-point numbers and others."""
        # each column's type in the one table and in the other, and its value
        columns: dict[str, tuple[str, str, Any, Any]] = {
            "D": ("NUMERIC(10,2)", "NUMERIC(10,4)", Decimal("1.5"), Decimal("2.2525")),
            "W": ("BIGINT", "NUMERIC(38,0)", 5, 7),
            "X": ("BIGINT", "NUMERIC(10,4)", 1, Decimal("2.2525")),
            "F": ("DOUBLE", "NUMERIC(10,4)", 0.5, 2.25),
            "M": ("NUMERIC(10,1)", "DOUBLE", 1.5, 2.25),
            "Y": ("BIGINT", "DOUBLE", 1, 2.25),
        }
        tables = ["ID BIGINT PRIMARY KEY, " + ", ".join(f"{c} {its[i]}" for c, its in columns.items()) for i in (0, 1)]
        model = TABLE.replace("{CONNECTION}", connection).replace(
            "Table T ( ID BIGINT PRIMARY KEY, S VARCHAR(20) )", f"Table T ( {tables[0]} ) Table U ( {tables[1]} )"
        )
        rows = [", ".join(str(its[i]) for its in columns.values()) for i in (2, 3)]
        makes(
            f"CREATE TABLE T ({tables[0]}); INSERT INTO T VALUES (1, {rows[0]});"
            f" CREATE TABLE U ({tables[1]}); INSERT INTO U VALUES (2, {rows[1]})".replace("DOUBLE", "DOUBLE PRECISION")
        )

        def asked(steps, tables=("T", "U")):
            both = "|" + "->concatenate(".join(f"#>{{t::DB.{table}}}#" for table in tables) + ")"
            return [list(row.values()) for row in ll.run_query(model, both + steps, "t::RT", opens=opens)]

        for column, (_, _, first, second) in columns.items():
            for tables in (("T", "U"), ("U", "T")):
                with self.subTest(column, first=tables[0]):
                    total, most = (f"->groupBy(~[], ~[s: r|$r.{column} : v|$v->{by}()])" for by in ("sum", "max"))
                    self.assertEqual([asked(total, tables), asked(most, tables)], [[[first + second]], [[second]]])
                    by_it = asked(f"->sort(~{column}->descending())->select(~[ID, {column}])", tables)
                    self.assertEqual(by_it, [[2, second], [1, first]])
                    more = f"->extend(~m: r|$r.{column}->toOne() + 1)->select(~[ID, m])->sort(~ID->ascending())"
                    self.assertEqual(asked(more, tables), [[1, first + 1], [2, second + 1]])


class OnDuckDb(TheValues):
    def setUp(self):
        folder = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        self.addCleanup(folder.cleanup)
        self.path = Path(folder.name, "lake.duckdb")
        self.connection = f"type: DuckDB; specification: DuckDB {{ path: '{self.path.as_posix()}'; }}; auth: Test;"

    def made(self):
        """The model's file, a row in its table."""
        with duckdb.connect(self.path, config={**_planned.FIXED_SETTINGS}) as c:
            c.execute("CREATE TABLE T (ID BIGINT PRIMARY KEY, S VARCHAR); INSERT INTO T VALUES (1, 'a'), (2, 'b')")

    def test_each_value_is_the_one_every_runner_answers(self):
        self.said("type: DuckDB; specification: DuckDB { }; auth: Test;", None)

    def test_what_a_query_is_handed_is_compared_as_it_is(self):
        def makes(statements):
            with duckdb.connect(self.path, config={**_planned.FIXED_SETTINGS}) as c:
                c.execute(statements)

        self.compared(self.connection, makes)

    def test_two_tables_put_together_keep_what_each_has(self):
        def makes(statements):
            with duckdb.connect(self.path, config={**_planned.FIXED_SETTINGS}) as c:
                c.execute(statements)

        self.together(self.connection, makes)

    def test_the_models_file_is_opened_to_be_read_alone_or_the_callers_own_connection(self):
        model = TABLE.replace("{CONNECTION}", self.connection)
        query = "|#>{t::DB.T}#->filter(r|$r.ID > 1)"
        with self.assertRaisesRegex(Exception, "database does not exist"):
            ll.run_query(model, query, "t::RT")
        self.assertFalse(self.path.exists(), "a query makes no database")
        self.made()
        self.assertEqual(ll.run_query(model, query, "t::RT"), [{"ID": 2, "S": "b"}])
        self.assertEqual(ll.run_query(model, ll.parse(query), "t::RT"), [{"ID": 2, "S": "b"}])
        opened = []

        def opens():
            opened.append(duckdb.connect(config={**_planned.FIXED_SETTINGS}))
            opened[-1].execute("CREATE TABLE T AS SELECT 7 AS ID, 'mine' AS S")
            return opened[-1]

        self.assertEqual(ll.run_query(model, query, "t::RT", opens=opens), [{"ID": 7, "S": "mine"}])
        with self.assertRaisesRegex(duckdb.Error, "closed"):
            opened[0].execute("SELECT 1")
        with self.assertRaisesRegex(ValueError, "projection_pullup"):
            ll.run_query(model, query, "t::RT", opens=duckdb.connect)

    def test_what_is_not_run_is_refused_by_name(self):
        def refused(query, words, connection=self.connection, **params):
            with self.assertRaisesRegex(ValueError, words):
                ll.run_query(
                    TABLE.replace("{CONNECTION}", connection), query, "t::RT", params, opens=lambda: self.fail("opened")
                )

        many = "{n: Integer[1], s: String[1], d: Decimal[1], day: StrictDate[1]|$n + $s->length()}"
        refused(
            many,
            r"^no value for the parameter\(s\) n:Integer\[1\], day:StrictDate\[1\]; values their parameters do not take:"
            r" \[parameter 's' \(String\[1\]\): given 1\.5 \(Decimal\): a String is a string; parameter 'd' \(Decimal\[1\]\):"
            r" given 2026-12-10 \(date\): a Decimal is its plain digits as text\]$",
            s=Decimal("1.5"),
            d=datetime.date(2026, 12, 10),
        )
        refused(
            "{day: StrictDate[1]|$day}",
            r"parameter 'day' \(StrictDate\[1\]\): there is no 2026-02-30",
            day="2026-02-30",
        )
        bigquery = (
            "specification: BigQuery { projectId: 'p'; defaultDataset: 'd'; }; auth: GCPApplicationDefaultCredentials;"
        )
        refused("|1 + 1", "a query on a BigQuery database is not run from Python yet", f"type: BigQuery; {bigquery}")
        ones = "1" * 39
        with self.assertRaisesRegex(ValueError, rf"^the decimal 0\.{ones} has 39 digits; DuckDB's DECIMAL holds 38$"):
            ll.run_query(
                TYPED["model"].replace("{CONNECTION}", "type: DuckDB; specification: DuckDB { }; auth: Test;"),
                "{d: Decimal[1]|$d}",
                RUNTIME,
                {"d": Decimal(f"0.{ones}")},
            )


if __name__ == "__main__":
    unittest.main()
