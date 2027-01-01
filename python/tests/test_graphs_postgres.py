"""Made-up graphs of teams (graphs.py) on a Postgres server, each team an account of its own."""

import concurrent.futures
import contextlib
import functools
import unittest

import graphs
import psycopg
from postgres_server import USER, postgres
from psycopg.sql import SQL, Identifier

PORT = 0
TEAMS = [f"team{letter.lower()}" for letter in graphs.LETTERS]


def setUpModule():
    global PORT
    PORT = unittest.enterModuleContext(postgres())
    with psycopg.connect(host="127.0.0.1", port=PORT, user=USER, dbname="postgres", autocommit=True) as admin:
        for team in TEAMS:
            admin.execute(SQL("CREATE ROLE {} LOGIN").format(Identifier(team)))


class OnPostgres(graphs.Graphs):
    worlds = 0
    waited = psycopg.errors.LockNotAvailable

    def begins(self, world):
        OnPostgres.worlds += 1
        self.database = f"graph{OnPostgres.worlds}"
        with psycopg.connect(host="127.0.0.1", port=PORT, user=USER, dbname="postgres", autocommit=True) as admin:
            admin.execute(SQL("CREATE DATABASE {}").format(Identifier(self.database)))
        with self.opens(USER, autocommit=True) as admin:
            for team in TEAMS:
                its = Identifier(team)
                admin.execute(SQL("GRANT CREATE ON DATABASE {} TO {}").format(Identifier(self.database), its))
                revoked = SQL("ALTER DEFAULT PRIVILEGES FOR ROLE {} REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC")
                admin.execute(revoked.format(its))

    def connection(self):
        at = f"name: '{self.database}'; host: '127.0.0.1'; port: {PORT};"
        return f"type: Postgres; specification: Static {{ {at} }}; auth: Test;"

    def opens(self, user, **more):
        return psycopg.connect(host="127.0.0.1", port=PORT, user=user, dbname=self.database, **more)

    def session(self, team):
        return {"opens": functools.partial(self.opens, TEAMS[team])}

    def hurried(self, team):
        return {"opens": functools.partial(self.opens, TEAMS[team], options="-c lock_timeout=300")}

    def meanwhile(self, team, at, what):
        sent = 0

        class Counts(psycopg.Cursor):
            def execute(self, query, *given, **named):
                nonlocal sent
                its = "_refreshed" in str(query) and "__number_1" in str(query) and "CREATE" in str(query)
                sent += its
                if its and sent == at:
                    # as another person: what runs here plans nothing
                    with concurrent.futures.ThreadPoolExecutor(1) as another:
                        another.submit(what).result()
                return super().execute(query, *given, **named)

        return {"opens": functools.partial(self.opens, TEAMS[team], cursor_factory=Counts)}

    @contextlib.contextmanager
    def reads(self):
        with self.opens(USER) as c:
            yield lambda statement: c.execute(statement).fetchall()

    def give(self, team):
        schema, readers = (
            Identifier(self.schema(team).lower()),
            SQL(", ").join(Identifier(t) for t in TEAMS if t != TEAMS[team]),
        )
        with self.opens(TEAMS[team]) as c:
            c.execute(SQL("GRANT USAGE ON SCHEMA {} TO {}").format(schema, readers))
            c.execute(SQL("GRANT SELECT ON ALL TABLES IN SCHEMA {} TO {}").format(schema, readers))
