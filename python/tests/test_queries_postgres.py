"""A query from Python on a Postgres server, on a connection the caller opens with psycopg (legend_lite/queries.py): the
values that every runner of one answers alike, and what is Postgres's own."""

import json
import unittest

import psycopg
from postgres_server import USER, postgres
from psycopg.rows import dict_row
from psycopg.types.json import set_json_loads
from test_queries import TABLE, TheValues

import legend_lite as ll

PORT = 0


def setUpModule():
    global PORT
    PORT = unittest.enterModuleContext(postgres())


class OnPostgres(TheValues):
    def setUp(self):
        at = f"name: 'postgres'; host: '127.0.0.1'; port: {PORT};"
        self.connection = f"type: Postgres; specification: Static {{ {at} }}; auth: Test;"

    @staticmethod
    def opens(user=USER, **more):
        return psycopg.connect(host="127.0.0.1", port=PORT, user=user, dbname="postgres", **more)

    def test_each_value_is_the_one_every_runner_answers_whatever_the_callers_connection_makes_of_it(self):
        self.said(self.connection, self.opens)

        def otherwise():
            opened = self.opens(
                autocommit=True, row_factory=dict_row, options="-c datestyle=German -c timezone=Asia/Tokyo"
            )
            set_json_loads(lambda text: json.loads(text)["none such"], opened)
            return opened

        self.said(self.connection, otherwise)

    def made(self, statements, gone):
        with self.opens(autocommit=True) as admin:
            admin.execute(statements)
        self.addCleanup(self.opens(autocommit=True).execute, gone)

    def test_what_a_query_is_handed_is_compared_as_it_is(self):
        self.compared(self.connection, lambda statements: self.made(statements, "DROP TABLE T"), self.opens)

    def test_two_tables_put_together_keep_what_each_has(self):
        self.together(
            self.connection, lambda statements: self.made(statements, "DROP TABLE T; DROP TABLE U"), self.opens
        )

    def test_a_pivots_keys_and_its_rows_are_read_as_of_one_moment(self):
        self.made("CREATE VIEW T AS SELECT 1 AS ID, current_setting('transaction_isolation') AS S", "DROP VIEW T")
        model = TABLE.replace("{CONNECTION}", self.connection)
        seen = "{n: Integer[1]|#>{t::DB.T}#->filter(r|$r.ID == $n)->pivot(~[S], ~[n: r|$r.ID : y|$y->count()])}"
        self.assertEqual(ll.run_query(model, seen, "t::RT", {"n": 1}, opens=self.opens), [{"repeatable read__|__n": 1}])

    def test_whoever_asks_sees_the_rows_postgres_lets_them_see_and_their_connection_is_closed(self):
        with self.opens(autocommit=True) as admin:
            admin.execute(
                "CREATE TABLE T (ID BIGINT PRIMARY KEY, S VARCHAR(20)); INSERT INTO T VALUES (1, 'alice'), (2, 'bob');"
                " CREATE ROLE alice LOGIN; CREATE ROLE bob LOGIN; CREATE ROLE carol LOGIN; GRANT SELECT ON T TO alice, bob;"
                " ALTER TABLE T ENABLE ROW LEVEL SECURITY; CREATE POLICY own ON T USING (S = current_user)"
            )
        opened = []

        def asked(user):
            def opens():
                opened.append(self.opens(user))
                return opened[-1]

            return ll.run_query(TABLE.replace("{CONNECTION}", self.connection), "|#>{t::DB.T}#", "t::RT", opens=opens)

        self.assertEqual([asked("alice"), asked("bob")], [[{"ID": 1, "S": "alice"}], [{"ID": 2, "S": "bob"}]])
        with self.assertRaisesRegex(psycopg.Error, "permission denied for table t"):
            asked("carol")
        self.assertEqual([c.closed for c in opened], [True, True, True])

    def test_what_is_no_session_of_the_callers_is_refused_by_name(self):
        model = TABLE.replace("{CONNECTION}", self.connection)
        with self.assertRaisesRegex(
            ValueError, "^a query on Postgres runs on a connection its caller opens, .*psycopg"
        ):
            ll.run_query(model, "|1 + 1", "t::RT")


if __name__ == "__main__":
    unittest.main()
