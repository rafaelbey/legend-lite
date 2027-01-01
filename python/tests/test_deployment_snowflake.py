"""A load, a refresh, a deploy and a query from Python on Snowflake, on a connection that stands in for one of its
connector's: what is sent, in order, what comes back, and what is refused. On an account itself:
test_deployment_snowflake_live.py."""

import threading
import unittest
import zlib
from decimal import Decimal

import snowflake.connector
import test_deployment
from snowflake.connector import SnowflakeConnection
from snowflake.connector.errors import ProgrammingError
from test_deployment import DEPLOYMENT, TWO

import legend_lite as ll
from legend_lite import compiler
from legend_lite._planned import SnowflakeRefused
from legend_lite._type_facts import RAISE_SENTINEL, RAISE_TOKEN

# as much of a Parquet file as says that it is a whole one
WHOLE_PARQUET = b"PAR1" + bytes(4) + b"PAR1"
LANDED = [("TRADE", 1, False, 2, 2, 0, 0)]


class Cursor:
    def __init__(self, on):
        self.on = on

    def execute(self, sql, values=None):
        self.on.sent.append(sql)
        if values is not None:
            self.on.values.append(values)
        refusal = self.on.refuses(sql)
        if refusal is not None:
            raise ProgrammingError(refusal, errno=100038, sqlstate="22018", sfqid="q1", request_id="r1")
        return self

    def fetchall(self):
        answers = self.on.sent[-1].startswith(("DECLARE", "SELECT"))
        return self.on.answer if answers else [("done",)]

    def upload_stream(self, stream, to):
        stream.seek(0)
        self.on.files[to] = stream.read()


class StandIn(SnowflakeConnection):
    """A connection that keeps what it is sent, and refuses the statements that ``refuses`` has words for."""

    def __init__(self, answer=LANDED, refuses=lambda sql: None, cursor=Cursor):
        self.sent, self.values, self.files, self.closed = [], [], {}, False
        self.answer, self.refuses, self.cursors = answer, refuses, cursor

    def cursor(self, cursor_class=None):
        return self.cursors(self)

    def close(self, retry=True):
        self.closed = True


class OnSnowflake(test_deployment.OnAFile):
    def connection(self):
        return (
            "type: Snowflake; specification: Snowflake { name: 'LAKE'; account: 'acme'; warehouse: 'WH'; region: 'eu'; };"
            " auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };"
        )

    def load(self, on, *files, ingest="feed::Trades", **more):
        delivered = {dataset: self.delivered(name, content) for dataset, name, content in files}
        return ll.load(self.model(), DEPLOYMENT, ingest, delivered, **{"opens": lambda: on, **more})

    def texts(self, command):
        """The statements of a command's plan, its session's first."""
        steps = compiler.deployment_plan(self.model(), DEPLOYMENT, command)["plan"]["root"]["steps"]
        first = steps[0]
        out = [*(first["target"] if first["_type"] == "load" else first["sql"]["target"])["session"]]
        for step in steps:
            if step["_type"] == "load":
                out += [part["sql"] for part in step["steps"] if part["_type"] == "statement"]
            else:
                out.append(step["sql"]["statement"])
        return out

    def test_a_file_goes_to_the_stage_its_plan_names_and_the_plans_text_is_sent_as_it_is(self):
        on = StandIn()
        (row,) = self.load(on, ("TRADE", "it's trades.csv", TWO))
        self.assertEqual((row["dataset"], row["batch"], row["already_landed"], row["incoming"]), ("TRADE", 1, False, 2))
        ((to, sent),) = on.files.items()
        self.assertEqual((to, zlib.decompress(sent).decode()), ('@"__LANDED_1"/it_s_trades.csv', TWO))
        self.assertTrue(on.closed)
        self.assertEqual(sum("COPY INTO" in sql for sql in on.sent), 1)
        refreshed = StandIn([("BY_SYMBOL", 1, False, 2, 2, 0, 0, "feed::Trades 1")])
        ll.refresh(self.model(), DEPLOYMENT, "feed::Views", opens=lambda: refreshed)
        self.assertEqual(refreshed.sent, self.texts({"refresh": {"ingest": "feed::Views"}}))
        deployed = StandIn([("feed::desk.trades", "FEED__DESK.TRADES", "view")])
        ll.deploy(self.model(), DEPLOYMENT, opens=lambda: deployed)
        self.assertEqual(deployed.sent, self.texts({"deploy": {}}))

    def test_what_follows_a_load_is_refreshed_each_on_a_session_of_its_own(self):
        opened = []

        def opens():
            n = len(opened) + 1
            row = (f"of {n}", 1, False, 1, 1, 0, 0)
            opened.append(
                StandIn(
                    [row if n == 1 else (*row, "feed::Moves 1")],
                    # the load is the first, and the second refresh is refused
                    refuses=lambda sql: "LOW is locked" if n == 3 and sql.startswith("DECLARE") else None,
                )
            )
            return opened[-1]

        with self.assertRaises(ll.NotRefreshed) as ended:
            self.load(None, ("MOVE", "moves.csv", "ID,SKU,QTY\na,X,1\n"), ingest="feed::Moves", opens=opens)
        self.assertEqual([row["dataset"] for row in ended.exception.rows], ["of 1", "of 2", "of 4"])
        passed_by = "it reads the views of feed::Low, not refreshed"
        self.assertEqual(ended.exception.failed, {"feed::Low": "LOW is locked", "feed::Calls": passed_by})
        for on, ingest in zip(opened[1:], ["feed::Moves", "feed::Low", "feed::Busy"], strict=True):
            self.assertEqual(on.sent, self.texts({"refresh": {"ingest": ingest}}))
        self.assertTrue(all(on.closed for on in opened))

    def test_a_large_file_is_sent_in_parts_cut_between_its_rows(self):
        on = StandIn()
        rows = [f'{n},"a\n{n % 7}",{n},,\n' for n in range(1_500_000)]
        top = "ID,SYMBOL,QTY,PX,AT\n"
        self.load(on, ("TRADE", "large.csv", top + "".join(rows)))
        parts = {
            int(to.partition("-after-line-")[2] or 0): zlib.decompress(sent).decode() for to, sent in on.files.items()
        }
        self.assertGreater(len(parts), 1)
        self.assertEqual({to.partition("-after")[0] for to in on.files}, {'@"__LANDED_1"/large.csv'})
        self.assertTrue(all(part.startswith(top) for part in parts.values()))
        self.assertEqual("".join(parts[after][len(top) :] for after in sorted(parts)), "".join(rows))

    def test_small_files_go_side_by_side_and_the_first_that_failed_is_told(self):
        together = threading.Barrier(3, timeout=60)

        class Meeting(Cursor):
            def upload_stream(self, stream, to):
                together.wait()
                super().upload_stream(stream, to)

        class Refusing(Cursor):
            def upload_stream(self, stream, to):
                if "a.csv" not in to:
                    raise OSError(f"no room for {to}")

        files = [self.delivered(name, TWO.replace("a,", f"{name[0]},")) for name in ("a.csv", "b.csv", "c.csv")]
        on = StandIn(cursor=Meeting)
        ll.load(self.model(), DEPLOYMENT, "feed::Trades", {"TRADE": files}, opens=lambda: on)
        self.assertEqual(sorted(on.files), [f'@"__LANDED_1"/{i}/{n}.csv' for i, n in enumerate("abc", 1)])
        with self.assertRaisesRegex(Exception, "^the file 'b.csv': no room for "):
            ll.load(
                self.model(),
                DEPLOYMENT,
                "feed::Trades",
                {"TRADE": files},
                opens=lambda: StandIn(cursor=Refusing),
            )

    def test_a_parquet_file_is_sent_as_it_is(self):
        on = StandIn([("MARK", 1, False, 2, 2, 0, 0, None)])
        marks = {"MARK": self.delivered("marks.parquet", WHOLE_PARQUET)}
        ll.load(self.model(), "feed::OfParquet", "feed::Marks", marks, opens=lambda: on)
        self.assertEqual(on.files, {'@"__LANDED_1"/marks.parquet': WHOLE_PARQUET})

    def test_a_file_named_by_its_address_is_read_where_it_is(self):
        on = StandIn()
        at = {"TRADE": "@LANDING/day/trades.csv"}
        self.load(on, addresses=at, request="eod")
        files = [{"dataset": "TRADE", "address": at["TRADE"]}]
        asked = {"load": {"ingest": "feed::Trades", "files": files, "request": "eod"}}
        self.assertEqual((on.files, on.sent), ({}, self.texts(asked)))
        with self.assertRaisesRegex(Exception, "the load needs an id of its own"):
            self.load(StandIn(), addresses=at)

    def test_a_refusal_is_told_in_lites_words_or_in_snowflakes(self):
        said = {"dataset": "TRADE", "name": "trades.csv", "size": 1, "digest": "a" * 64}
        load = {"load": {"ingest": "feed::Trades", "files": [said]}}
        plan = compiler.deployment_plan(self.model(), DEPLOYMENT, load)["plan"]
        sites = plan["root"]["steps"][-1]["sql"]["sites"]
        (site,) = (s["n"] for s in sites if s["kind"] == "FILE_HEADER_DIFFERS")
        raised = f"Numeric value '{RAISE_SENTINEL}{RAISE_TOKEN}{site}{RAISE_SENTINEL}' is not recognized"
        ours = StandIn(refuses=lambda sql: raised if sql.startswith("DECLARE") else None)
        with self.assertRaisesRegex(
            ll.LegendError, "^the file 'trades.csv': its header is not the columns the model declares"
        ) as refused:
            self.load(ours, ("TRADE", "trades.csv", TWO))
        self.assertEqual((refused.exception.kind, refused.exception.raise_), ("data", "fileHeaderDiffers"))
        self.assertIsInstance(refused.exception.__cause__, SnowflakeRefused)
        around = "Uncaught exception of type 'STATEMENT_ERROR' on line 1 at position 9 : "
        theirs = StandIn(refuses=lambda sql: f"{around * 2}Insufficient privileges" if "CREATE" in sql else None)
        with self.assertRaisesRegex(RuntimeError, "^Insufficient privileges$"):
            self.load(theirs, ("TRADE", "trades.csv", TWO))
        self.assertTrue(ours.closed and theirs.closed)

    def test_what_is_no_session_of_the_callers_is_refused_by_name(self):
        trades = ("TRADE", "trades.csv", TWO)
        with self.assertRaisesRegex(
            ValueError, r"opens=lambda: snowflake.connector.connect\(database='LAKE', warehouse='WH'"
        ):
            self.load(None, trades, opens=None)
        with self.assertRaisesRegex(
            TypeError, "runs on a snowflake.connector.SnowflakeConnection, and opens answered a object"
        ):
            self.load(object(), trades)

    def test_a_query_is_its_plans_text_and_answers_by_its_columns_types(self):
        query = "|#I{feed::Trades.TRADE}#->select(~[ID, QTY])->extend(~[HALF: r|1.5D])"
        # the connector reads a number with no digits after its point as an int, whatever its column is
        on = StandIn([("a", Decimal(10), 2), ("b", None, None)])
        rows = ll.run_query(self.model(), query, DEPLOYMENT, opens=lambda: on)
        self.assertEqual([repr(v) for v in rows[0].values()], ["'a'", "10", "Decimal('2')"])
        self.assertEqual(rows[1], {"ID": "b", "QTY": None, "HALF": None})
        root = compiler.operation(
            "query/plan", {"model": self.model(), "query": ll.parse(query), "runtime": DEPLOYMENT}
        )["plan"]["root"]
        self.assertEqual(on.sent, [*root["sql"]["target"]["session"], root["sql"]["statement"]])
        self.assertTrue(on.closed)
        theirs = StandIn(refuses=lambda sql: "Insufficient privileges" if sql.startswith("SELECT") else None)
        with self.assertRaisesRegex(RuntimeError, "^Insufficient privileges$"):
            ll.run_query(self.model(), query, DEPLOYMENT, opens=lambda: theirs)
        self.assertTrue(theirs.closed)
        with self.assertRaisesRegex(
            ValueError, r"^a query on Snowflake .*snowflake.connector.connect\(database='LAKE'"
        ):
            ll.run_query(self.model(), query, DEPLOYMENT)

    def test_what_a_query_takes_goes_beside_its_text(self):
        query = "{desk: String[1], least: Decimal[1]|#I{feed::Trades.TRADE}#->filter(t|($t.SYMBOL == $desk) && ($t.QTY > $least))->select(~[ID])}"
        taken = {"least": "1.50", "desk": "it's 'FX'"}
        on = StandIn([("a",)])
        self.assertEqual(ll.run_query(self.model(), query, DEPLOYMENT, taken, opens=lambda: on), [{"ID": "a"}])
        self.assertEqual((on.values, on.paramstyle), ([["it's 'FX'", Decimal("1.50")]], "qmark"))
        self.assertEqual((on.sent[-1].count("?"), "FX" in on.sent[-1]), (2, False))
        has = next(c for c in SnowflakeConnection.__mro__ if "paramstyle" in vars(c))
        self.addCleanup(setattr, has, "paramstyle", vars(has)["paramstyle"])
        type.__delattr__(has, "paramstyle")  # none before 5.0
        with self.assertRaisesRegex(
            ImportError, "^a value is handed to Snowflake by its connector's version 5 or later"
        ):
            ll.run_query(self.model(), query, DEPLOYMENT, taken, opens=StandIn)

    def test_an_older_connector_does_all_but_send_a_file(self):
        class Old(Cursor):
            upload_stream = property()  # none before 5.3

        # and before 5.0 the connector's own module names a cursor of dictionaries alone
        self.addCleanup(setattr, snowflake.connector, "SnowflakeCursor", snowflake.connector.SnowflakeCursor)
        del snowflake.connector.SnowflakeCursor
        refreshed = StandIn([("BY_SYMBOL", 1, False, 2, 2, 0, 0, "feed::Trades 1")], cursor=Old)
        (row,) = ll.refresh(self.model(), DEPLOYMENT, "feed::Views", opens=lambda: refreshed)
        self.assertEqual(row["batch"], 1)
        (row,) = self.load(StandIn(cursor=Old), addresses={"TRADE": "@LANDING/day/trades.csv"}, request="eod")
        self.assertEqual(row["inserted"], 2)
        with self.assertRaisesRegex(Exception, "the file 'trades.csv': .* by its connector's version 5.3 or later"):
            self.load(StandIn(cursor=Old), ("TRADE", "trades.csv", TWO))


if __name__ == "__main__":
    unittest.main()
