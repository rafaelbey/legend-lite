"""A load, a refresh, a deploy and a query from Python on Iceberg tables in a catalog, a Polaris of this program's own, on
the DuckDB file its model names, which lite opens and signs in by the variables the model names, and on connections of the
caller's: the runners' shared cases (test_deployment.py), and what is a catalog's own."""

import contextlib
import json
import os
import threading
import unittest
import warnings
from pathlib import Path
from unittest import mock

import duckdb
import test_deployment
from polaris_server import ID, SECRET, polaris, warehouse
from test_deployment import DEPLOYMENT, SETTINGS, TWO, Watched

import legend_lite as ll
from legend_lite import _planned, _runs, _sessions, compiler
from legend_lite.deployment import _measured

ADDRESS = ""
WRONG = "of-somebody-else"
# what DuckDB says of a commit that the catalog refused for another's
CLASH = (
    "TransactionContext Error: Failed to commit: Failed to commit Iceberg transaction: Request to"
    " 'http://127.0.0.1:8181/api/catalog/v1' returned a non-200 status code (Conflict_409). \n message: why\n type:"
    " CommitFailedException\n reason: Conflict\n"
)
# DuckDB's own extensions as Python's package carries them: it downloads one that it is not given
CONFIG = {**SETTINGS, "extension_directory": os.environ["LEGEND_LITE_DUCKDB_EXTENSIONS"]}


def setUpModule():
    global ADDRESS
    ADDRESS = unittest.enterModuleContext(polaris())
    # a database that lite opens looks for DuckDB's extensions where every program of this user's does
    home = Path(os.environ["TEST_TMPDIR"], "home").resolve()
    (home / ".duckdb").mkdir(parents=True, exist_ok=True)
    (home / ".duckdb" / "extensions").symlink_to(os.environ["LEGEND_LITE_DUCKDB_EXTENSIONS"], target_is_directory=True)
    unittest.enterModuleContext(mock.patch.dict(os.environ, HOME=str(home), LAKE_ID=ID, LAKE_SECRET=SECRET))


class InACatalog(test_deployment.OnAFile):
    """A catalog of the server's and a DuckDB file for each case, and the files delivered to it."""

    catalogs = 0

    def setUp(self):
        super().setUp()
        self.fresh()

    def fresh(self):
        InACatalog.catalogs += 1
        self.lake = self.folder / f"lake{InACatalog.catalogs}"
        self.warehouse = warehouse(ADDRESS, self.lake)
        self.file = self.folder / f"history{InACatalog.catalogs}.duckdb"
        self.name = f"{self.warehouse} at {ADDRESS.split('/')[2]}"
        self.signs_in, self.attaches = self.statements()

    def connection(self):
        return f"type: DuckDB; specification: DuckDB {{ path: '{self.file.as_posix()}'; }}; auth: Test;"

    def model(self):
        """The shared cases' own, its tables in the catalog."""
        catalog = (
            f"RelationalDatabaseConnection feed::Catalog {{ store: feed::DB; type: Iceberg; specification: Iceberg {{ uri:"
            f" '{ADDRESS}/catalog'; warehouse: '{self.warehouse}'; }}; auth: UserNamePassword {{ userNameVaultReference:"
            " 'LAKE_ID'; passwordVaultReference: 'LAKE_SECRET'; }; }\n"
        )
        there = "history: feed::History as Iceberg(catalog=feed::Catalog, namespace='main');"
        its = "RelationalDatabaseConnection feed::History"
        return super().model().replace("history: feed::History;", there).replace(its, catalog + its)

    def statements(self):
        """The two that sign a session in by an id and a secret, as a plan has them."""
        plan, _ = compiler.command_plan(self.model(), DEPLOYMENT, {"deploy": {}})
        (catalog,) = _runs.command_connection(plan)["catalogs"]
        return [catalog["signsIn"][0]["statement"], catalog["attach"]]

    def opens(self, file=None):
        """A connection of the caller's own, signed in already."""
        connection = duckdb.connect(file or self.file, config=CONFIG)
        connection.execute(self.signs_in, [ID, SECRET])
        connection.execute(self.attaches)
        return connection

    def in_memory(self):
        """Another program's connection to the catalog, on a database that no other of these is on."""
        return self.opens(":memory:")

    def deployed(self):
        """The deployment's tables made in the catalog, and the file its model names left unmade."""
        ll.deploy(self.model(), DEPLOYMENT, opens=self.in_memory)

    def held(self, sql):
        """What the catalog and the file hold. An ingest's record is its own there, and a view stands in the file."""
        with contextlib.closing(self.opens()) as c:
            c.execute(f'USE "{self.name}".main')
            its = [
                f"SELECT * FROM {name}"
                for (name,) in c.execute(
                    "SELECT table_name FROM information_schema.tables WHERE table_catalog = ? AND table_name LIKE"
                    " 'batch_metadata_%' ORDER BY 1",
                    [self.name],
                ).fetchall()
            ]
            sql = sql.replace("FROM batch_metadata", f"FROM ({' UNION ALL '.join(its)})")
            sql = sql.replace("FROM feed__desk.", f"FROM {self.file.stem}.feed__desk.")
            return [list(row) for row in c.execute(sql).fetchall()]


# where a case gives an ingest's tables to another of another name, the first one's records stay: each ingest has its own here
LEFT = [
    [None, f"main.{kind}_feed__{ingest}", "table of no ingest it deploys"]
    for kind in ("batch_lock", "batch_metadata")
    for ingest in ("slips", "slipviews")
]


class TheSharedCasesInACatalog(InACatalog, test_deployment.TheSharedCases):
    def road(self):
        """On the file the model names, which lite opens and signs in."""
        return {}

    def session(self):
        return _planned.Database(self.opens())

    def landed(self, deployment, step, says):
        return [row for row in super().landed(deployment, step, says) if row not in LEFT]


class ALoadInACatalog(InACatalog):
    def setUp(self):
        super().setUp()
        self.deployed()

    def load(self, text=TWO, **more):
        files = {"TRADE": self.delivered("trades.csv", text)}
        return ll.load(self.model(), DEPLOYMENT, "feed::Trades", files, **more)

    def test_two_first_loads_at_once_each_land_a_batch_of_their_own(self):
        # two programs', then two of one program's, which sign in to the catalog on one file
        for opens in (self.in_memory, None):
            with self.subTest(opens):
                self.fresh()
                self.deployed()
                self.two_first_loads_at_once(opens)

    def two_first_loads_at_once(self, opens):
        start, landed, failed = threading.Barrier(2), [], []

        def one(row):
            file = self.delivered(f"{row}.csv", f"ID,SYMBOL,QTY,PX,AT\n{row},AAPL,1,,\n")
            start.wait()
            try:
                landed.extend(ll.load(self.model(), DEPLOYMENT, "feed::Trades", {"TRADE": file}, opens=opens))
            except Exception as e:  # noqa: BLE001 -- shown below
                failed.append(e)

        threads = [threading.Thread(target=one, args=(row,)) for row in ("a", "b")]
        for t in threads:
            t.start()
        for t in threads:
            t.join()
        self.assertEqual(failed, [])
        self.assertEqual(sorted(row["batch"] for row in landed), [1, 2])
        self.assertEqual(self.held("SELECT count(*), count(DISTINCT lake_in_id) FROM trade"), [[2, 2]])

    def test_loads_at_once_all_land(self):
        self.load()
        self.all_land_at_once(self.in_memory)

    def test_a_load_that_fails_half_way_leaves_nothing_of_any_table(self):
        day = {
            "POSITION": self.delivered("positions.csv", "DAY,SYMBOL,QTY\n2026-12-21,AAPL,1\n"),
            "LIMITS": self.delivered("limits.csv", "DESK,MOST\nd1,1.5\n"),
        }
        said = [{"dataset": d, "name": p.name, **_measured(p)} for d, p in day.items()]
        plan, _ = compiler.command_plan(
            self.model(), DEPLOYMENT, {"load": {"ingest": "feed::Positions", "files": said}}
        )
        read = json.loads(plan)
        steps = read["root"]["steps"]
        # once everything is written, and before any of it is committed
        answer = next(n for n, step in enumerate(steps) if step["_type"] == "tdsResult")
        written = [step["sql"]["statement"] for step in steps[:answer] if step["_type"] == "update"]
        for table in ("position", "limits", "batch_metadata_feed__positions", "batch_lock_feed__positions"):
            self.assertTrue(any(f'"{table}"' in statement for statement in written), table)
        fails = {**steps[answer]["sql"], "statement": "SELECT error('half way')"}
        steps.insert(answer, {"_type": "effect", "sql": fails})
        with (
            contextlib.closing(_planned.Database(self.opens())) as database,
            self.assertRaisesRegex(Exception, "half way"),
        ):
            _runs.run_command(
                _planned.plan_from_answer(json.dumps(read)),
                database,
                {f["digest"]: day[f["dataset"]] for f in said},
                compiler.file_lines("DuckDB"),
            )
        for table in ("position", "limits", "batch_metadata_feed__positions", "batch_lock_feed__positions"):
            self.assertEqual(self.held(f"SELECT * FROM {table}"), [], table)
        rows = ll.load(self.model(), DEPLOYMENT, "feed::Positions", day)
        self.assertEqual({row["dataset"]: row["batch"] for row in rows}, {"POSITION": 1, "LIMITS": 1})

    def test_a_question_over_two_tables_reads_them_as_of_one_batch(self):
        def day(symbol, desk):
            return {
                "POSITION": self.delivered("positions.csv", f"DAY,SYMBOL,QTY\n2026-12-21,{symbol},1\n"),
                "LIMITS": self.delivered("limits.csv", f"DESK,MOST\n{desk},1.5\n"),
            }

        def lands(symbol, desk, opens=self.in_memory):
            ll.load(self.model(), DEPLOYMENT, "feed::Positions", day(symbol, desk), opens=opens)

        lands("AAPL", "d1", None)
        both = (
            "#I{feed::Positions.POSITION}#->latest()->select(~[SYMBOL])->concatenate("
            "#I{feed::Positions.LIMITS}#->latest()->select(~[DESK])->rename(~DESK, ~SYMBOL))"
        )
        sent = []

        def meanwhile(statement):
            """A load lands once the last batches have been asked for, and before the tables are read."""
            if statement.startswith("SELECT") and sent and sent[-1].startswith("SET VARIABLE"):
                # in a run of its own, as another program's is
                other = threading.Thread(target=lands, args=("MSFT", "d2"))
                other.start()
                other.join()
            sent.append(statement)

        def asked(query, opens=None):
            return ll.run_query(self.model(), query, DEPLOYMENT, opens=opens)

        query = f"|{both}->sort(~SYMBOL->ascending())"
        was, now = [{"SYMBOL": "AAPL"}, {"SYMBOL": "d1"}], [{"SYMBOL": "MSFT"}, {"SYMBOL": "d2"}]
        self.assertEqual(asked(query, lambda: Watched(self.in_memory(), meanwhile)), was)
        self.assertEqual(asked(query), now)
        # and one whose columns the rows name, which is two statements
        pivot = f"|{both}->extend(~ONE: r|1)->pivot(~SYMBOL, ~[N: r|$r.ONE : n|$n->sum()])"
        self.assertEqual(asked(pivot), [{"MSFT__|__N": 1, "d2__|__N": 1}])
        with self.assertRaisesRegex(ValueError, "run_query"):
            ll.plan(self.model(), ll.parse(query), DEPLOYMENT)

    def files_of(self, table):
        return self.held(f"SELECT count(*) FROM iceberg_files('{table}')")[0][0]

    def row(self, n, **more):
        (landed,) = self.load(f"ID,SYMBOL,QTY,PX,AT\nn{n},AAPL,1,,\n", **more)
        self.assertEqual((landed["batch"], landed["inserted"]), (n, 1))

    def test_a_tables_small_files_are_joined_once_there_are_twenty(self):
        for n in range(1, 20):
            self.row(n, opens=self.in_memory)
        self.assertEqual(self.files_of("trade"), 19)
        with warnings.catch_warnings():
            warnings.simplefilter("error")
            self.row(20, opens=self.in_memory)
        self.assertEqual(self.files_of("trade"), 1)
        self.assertEqual(self.held("SELECT count(*), count(DISTINCT id) FROM trade"), [[20, 20]])

    def test_a_load_whose_small_files_are_not_joined_has_landed_and_says_so(self):
        for n in range(1, 20):
            self.row(n, opens=self.in_memory)
        # a first column that no reader can read: a load reads only which batch each row came in, a joining the whole rows
        spoilt = min((self.lake / "main" / "trade" / "data").glob("*.parquet"))
        with open(spoilt, "r+b") as file:
            file.seek(len("PAR1"))
            file.write(b"\xff" * 16)
        with self.assertWarnsRegex(UserWarning, "the small files of the table TRADE are not compacted: .") as warned:
            self.row(20, opens=self.in_memory)
        self.assertEqual(warned.filename, __file__)
        self.assertEqual(self.files_of("trade"), 20)

    def test_small_files_that_another_came_before_are_left_for_the_next_load_and_nothing_is_said(self):
        met = []

        def meets(statement):
            if "iceberg_rewrite_data_files" in statement:
                met.append(statement)
                raise duckdb.TransactionException(CLASH)

        with warnings.catch_warnings():
            warnings.simplefilter("error")
            self.row(1, opens=lambda: Watched(self.in_memory(), meets))
        self.assertEqual(len(met), 3)

    def refused(self, opens, words):
        """Why a load on what ``opens`` answers is refused, its connection closed and nothing sent of its plan."""
        opened, sent = [], []

        def watched():
            opened.append(opens())
            return Watched(opened[-1], sent.append)

        with self.assertRaisesRegex(Exception, words) as raised:
            self.load(opens=watched)
        for connection in opened:
            with self.assertRaisesRegex(duckdb.ConnectionException, "closed"):
                connection.execute("SELECT 1")
        self.assertEqual([statement for statement in sent if "duckdb_" not in statement], [])
        return str(raised.exception)

    def test_a_connection_that_is_signed_in_to_no_such_catalog_is_signed_in(self):
        sent = []
        landed = self.load(opens=lambda: Watched(duckdb.connect(config=CONFIG), sent.append))
        self.assertEqual([(row["batch"], row["inserted"]) for row in landed], [(1, 2)])
        asked = [statement for statement in sent if "duckdb_" not in statement]
        self.assertEqual(asked[:2], [self.signs_in, self.attaches])
        self.assertFalse(self.file.exists(), "the file the model names is not opened")
        # and one that is signed in is left as it is, and asked for no secret
        sent.clear()
        with mock.patch.dict(os.environ):
            del os.environ["LAKE_SECRET"]
            self.load(opens=lambda: Watched(self.in_memory(), sent.append))
        self.assertNotIn(self.attaches, sent)

    def test_a_variable_that_is_not_set_is_refused_by_its_name_before_anything_is_opened(self):
        files = {"TRADE": self.delivered("trades.csv", TWO)}
        for variable, given in (("LAKE_ID", None), ("LAKE_SECRET", None), ("LAKE_SECRET", " ")):
            for run in (
                lambda: ll.load(self.model(), DEPLOYMENT, "feed::Trades", files),
                lambda: ll.refresh(self.model(), DEPLOYMENT, "feed::Views"),
                lambda: ll.deploy(self.model(), DEPLOYMENT),
                lambda: ll.run_query(self.model(), "|#I{feed::Trades.TRADE}#", DEPLOYMENT),
            ):
                with mock.patch.dict(os.environ), self.assertRaises(ValueError) as refused:
                    del os.environ[variable]
                    if given is not None:
                        os.environ[variable] = given
                    run()
                self.assertEqual(
                    str(refused.exception),
                    f"connection 'feed::Catalog' signs in with the environment variable {variable}, which is not set",
                )
                self.assertFalse(self.file.exists())

    def test_a_connection_with_something_else_by_the_catalogs_name_is_refused_before_anything_is_sent(self):
        def another(attaches, *values):
            connection = duckdb.connect(config=CONFIG)
            if values:
                connection.execute(self.signs_in, values)
            connection.execute(attaches)
            return connection

        other = warehouse(ADDRESS, self.folder / "other")
        for attaches, values in (
            (f"ATTACH ':memory:' AS \"{self.name}\"", ()),
            (self.attaches.replace(f"'{self.warehouse}'", f"'{other}'"), (ID, SECRET)),
            (self.attaches.replace("//127.0.0.1", "//localhost"), (ID, SECRET)),
        ):
            self.refused(
                lambda attaches=attaches, values=values: another(attaches, *values),
                f"something else attached as {self.name} than the model's catalog, {self.warehouse} at {ADDRESS}",
            )

    def test_a_run_never_uses_the_sign_in_of_another_on_the_same_file(self):
        plan, _ = compiler.command_plan(self.model(), DEPLOYMENT, {"deploy": {}})
        connection = _runs.command_connection(plan)
        another = (
            "signed in to .* already, and not by lite with the id and the secret that connection 'feed::Catalog' names"
        )

        def asks():
            return ll.run_query(self.model(), "|#I{feed::Trades.TRADE}#->select(~[ID])", DEPLOYMENT)

        def refused(words, run):
            with mock.patch.dict(os.environ, LAKE_SECRET=WRONG), self.assertRaisesRegex(Exception, words):
                run()

        with _sessions.session(connection, None):
            self.assertEqual([row["batch"] for row in self.load()], [1])
            refused(another, self.load)
        with _sessions.session(connection, None, query=True):
            self.assertEqual(len(asks()), 2)
            refused(another, asks)
        # once the other has ended, the catalog itself is asked
        refused("Unauthorized_401", self.load)
        refused("Unauthorized_401", asks)
        # and what the program attached to the file itself, lite does not know as whom
        with contextlib.closing(duckdb.connect(self.file, config={**_planned.FIXED_SETTINGS})) as own:
            own.execute(self.signs_in, [ID, SECRET])
            own.execute(self.attaches)
            with self.assertRaisesRegex(ValueError, another):
                self.load()

    def test_a_connection_in_a_transaction_of_its_own_makes_no_table(self):
        def opens():
            connection = self.in_memory()
            connection.begin()
            return connection

        self.fresh()
        for run in (lambda: ll.deploy(self.model(), DEPLOYMENT, opens=opens), lambda: self.load(opens=opens)):
            with self.assertRaisesRegex(duckdb.TransactionException, "within a transaction"):
                run()
        self.assertEqual(
            self.held("SELECT schema_name FROM information_schema.schemata WHERE catalog_name LIKE 'w%'"), []
        )

    def test_no_secret_is_in_a_plan_or_in_what_any_failure_says(self):
        plan, _ = compiler.command_plan(self.model(), DEPLOYMENT, {"deploy": {}})
        self.assertIn("LAKE_SECRET", plan)
        connection = duckdb.connect(config=CONFIG)
        self.addCleanup(connection.close)
        failures: list[BaseException] = []
        with self.assertNoLogs(), warnings.catch_warnings(record=True) as warned:
            warnings.simplefilter("always")
            for secret, opens, words in (
                (WRONG, None, "Unauthorized_401"),
                (WRONG, connection.cursor, "Unauthorized_401"),
                (SECRET, None, "THIRTEENCHARS|has more than"),
                (SECRET, connection.cursor, "THIRTEENCHARS|has more than"),
            ):
                with (
                    mock.patch.dict(os.environ, LAKE_SECRET=secret),
                    self.assertRaisesRegex(Exception, words) as raised,
                ):
                    self.load("ID,SYMBOL,QTY,PX,AT\nb,THIRTEENCHARS,1,,\n", opens=opens)
                failures.append(raised.exception)
        said = [plan, repr(connection), repr(_planned.Database(connection)), *(str(w.message) for w in warned)]
        while failures:
            failure = failures.pop()
            said += [str(failure), repr(failure)]
            failures += [e for e in (failure.__cause__, failure.__context__) if e is not None]
        for text in said:
            self.assertNotIn(SECRET, text)
            self.assertNotIn(WRONG, text)


if __name__ == "__main__":
    unittest.main()
