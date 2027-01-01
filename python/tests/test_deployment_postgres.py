"""A load, a refresh and a deploy from Python on a Postgres server, on connections the caller opens with psycopg: the
runners' shared cases (test_deployment.py), which Java's runner answers there too (//core:deployment_cases_postgres_test),
and what is Postgres's own."""

import functools
import unittest

import psycopg
import test_deployment
from postgres_server import USER, postgres
from psycopg.rows import dict_row
from psycopg.sql import SQL, Identifier
from test_deployment import DEPLOYMENT, TWO

import legend_lite as ll
from legend_lite import _planned

PORT = 0
# what a server's, a role's or a database's own settings may say of every connection, which one's options stand in for
SET_OTHERWISE = "-c datestyle=German -c extra_float_digits=0 -c default_transaction_isolation=serializable"


def setUpModule():
    global PORT
    PORT = unittest.enterModuleContext(postgres())


class OnPostgres(test_deployment.OnAFile):
    """A database of the server's for each case, where an administrator has turned off that everybody may call a new
    function, and the files delivered to it."""

    database_type = "Postgres"
    databases = 0

    def fresh(self):
        OnPostgres.databases += 1
        self.database = f"history{OnPostgres.databases}"
        with psycopg.connect(host="127.0.0.1", port=PORT, user=USER, dbname="postgres", autocommit=True) as admin:
            admin.execute(SQL("CREATE DATABASE {}").format(Identifier(self.database)))
        with self.opens(autocommit=True) as admin:
            admin.execute("ALTER DEFAULT PRIVILEGES REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC")

    def connection(self):
        at = f"name: '{self.database}'; host: '127.0.0.1'; port: {PORT};"
        return f"type: Postgres; specification: Static {{ {at} }}; auth: Test;"

    def opens(self, user=USER, **more):
        return psycopg.connect(host="127.0.0.1", port=PORT, user=user, dbname=self.database, **more)

    def session(self):
        return _planned.Postgres(self.opens())

    def held(self, sql):
        with self.opens() as c:
            return [list(row) for row in c.execute(sql).fetchall()]


class TheSharedCasesOnPostgres(OnPostgres, test_deployment.TheSharedCases):
    pass


class ALoadOnPostgres(OnPostgres):
    def setUp(self):
        super().setUp()
        self.fresh()
        ll.deploy(self.model(), DEPLOYMENT, opens=self.opens)

    def load(self, text=TWO, name="trades.csv", **more):
        files = {"TRADE": self.delivered(name, text)}
        return ll.load(self.model(), DEPLOYMENT, "feed::Trades", files, **{"opens": self.opens, **more})

    def test_a_connection_of_any_settings_lands_all_of_it_or_nothing_and_is_closed(self):
        opened = []

        def opens():
            opened.append(self.opens(autocommit=True, row_factory=dict_row))
            return opened[-1]

        with self.assertRaisesRegex(
            ll.LegendError, "^the file 'bad.csv', line 3: the text in its column SYMBOL has more"
        ):
            self.load("ID,SYMBOL,QTY,PX,AT\na,AAPL,1,,\nb,THIRTEENCHARS,1,,\n", "bad.csv", opens=opens)
        self.assertEqual(self.held("SELECT id FROM trade UNION ALL SELECT table_name FROM batch_metadata"), [])
        landed = {"dataset": "TRADE", "batch": 1, "already_landed": False, "incoming": 2, "inserted": 2}
        self.assertEqual(self.load(opens=opens), [{**landed, "updated": 0, "terminated": 0}])
        self.assertEqual([c.closed for c in opened], [True, True, True])

    def test_a_person_given_the_product_alone_reads_it_and_none_of_its_tables(self):
        self.load()

        def allowed(*made):
            with self.opens() as c:
                for one in made:
                    c.execute(one)

        def theirs(query, params=None):
            opens = functools.partial(self.opens, user="reader")
            return ll.run_query(self.model(), query, DEPLOYMENT, params, opens=opens)

        trades = "|#P{feed::desk.trades}#->select(~[ID, QTY])->sort(ascending(~ID))"
        allowed("CREATE ROLE reader LOGIN")
        with self.assertRaisesRegex(
            Exception,
            r"this account may not read feed::desk.trades \(feed__desk.trades\): ask for access to it."
            " The database says: permission denied for schema feed__desk",
        ):
            theirs(trades)
        allowed(
            "GRANT USAGE ON SCHEMA feed__desk TO reader",
            "GRANT SELECT ON feed__desk.trades TO reader",
            "GRANT EXECUTE ON FUNCTION feed__desk.trades_of(VARCHAR) TO reader",
        )
        self.assertEqual(theirs(trades), [{"ID": "a", "QTY": 10}, {"ID": "b", "QTY": 5}])
        a_symbols = "{of: String[1]|#P{feed::desk.trades_of($of)}#->groupBy(~[SYMBOL], ~[QTY: t|$t.QTY : y|$y->sum()])}"
        self.assertEqual(theirs(a_symbols, {"of": "MSFT"}), [{"SYMBOL": "MSFT", "QTY": 5}])
        with self.assertRaisesRegex(Exception, "permission denied for table trade"):
            theirs("|#I{feed::Trades.TRADE}#")
        allowed("DROP VIEW feed__desk.trades")
        with self.assertRaisesRegex(
            Exception,
            r"feed::desk.trades \(feed__desk.trades\) is not there as this model has it: deploy "
            rf'{DEPLOYMENT} first. The database says: relation "feed__desk.trades" does not exist',
        ):
            theirs(trades)

    def test_every_line_is_checked_as_postgres_reads_it(self):
        # its COPY ends at such a line, and would land the first row alone
        with self.assertRaisesRegex(Exception, r"the file 'trades.csv': line 3 is only \\\."):
            self.load("ID,SYMBOL,QTY,PX,AT\na,AAPL,1,,\n\\.\nb,MSFT,1,,\n")

    def test_what_is_no_session_of_the_callers_is_refused_by_name(self):
        with self.assertRaisesRegex(ValueError, rf"opens=lambda: psycopg.connect\(host='127.0.0.1', port={PORT}, "):
            self.load(opens=None)
        with self.assertRaisesRegex(
            TypeError, r"runs on a psycopg.Connection \(psycopg 3\), and opens answered a object"
        ):
            self.load(opens=object)
        latin = self.opens(client_encoding="latin1")
        with self.assertRaisesRegex(ValueError, "open it with client_encoding='utf8'"):
            self.load(opens=lambda: latin)
        self.assertTrue(latin.closed)
        busy = self.opens()
        busy.execute("SELECT 1")
        with self.assertRaisesRegex(ValueError, "in a transaction already, and a command is one of its own"):
            self.load(opens=lambda: busy)
        self.assertTrue(busy.closed)

    def test_a_row_nobody_changed_is_the_same_row_whatever_the_connections_settings(self):
        def landed(quantity, **options):
            positions = f"DAY,SYMBOL,QTY\n2026-12-21,AAPL,1\n2026-12-22,MSFT,{quantity}\n"
            files = {
                "POSITION": self.delivered("positions.csv", positions),
                "LIMITS": self.delivered("limits.csv", "DESK,MOST\nd1,0.1234567890123456\n"),
            }
            rows = ll.load(self.model(), DEPLOYMENT, "feed::Positions", files, opens=lambda: self.opens(**options))
            return {row["dataset"]: (row["inserted"], row["updated"], row["terminated"]) for row in rows}

        self.assertEqual(landed(2), {"POSITION": (2, 0, 0), "LIMITS": (1, 0, 0)})
        self.assertEqual(landed(3, options=SET_OTHERWISE), {"POSITION": (0, 1, 0), "LIMITS": (0, 0, 0)})

    def test_loads_at_once_all_land(self):
        self.load()
        self.all_land_at_once(lambda: self.opens(options=SET_OTHERWISE))


if __name__ == "__main__":
    unittest.main()
