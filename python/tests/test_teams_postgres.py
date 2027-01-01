"""Teams that use each other's data (teams.py) on a Postgres server, each team an account of its own."""

import concurrent.futures
import functools
import unittest

import psycopg
import teams
from postgres_server import USER, postgres
from psycopg.sql import SQL, Identifier

PORT = 0
TEAMS = ("desk", "risk", "fin")


def setUpModule():
    global PORT
    PORT = unittest.enterModuleContext(postgres())
    with psycopg.connect(host="127.0.0.1", port=PORT, user=USER, dbname="postgres", autocommit=True) as admin:
        for team in TEAMS:
            admin.execute(SQL("CREATE ROLE {} LOGIN").format(Identifier(team)))


class OnPostgres(teams.Teams):
    databases = 0
    longest = 63

    def setUp(self):
        super().setUp()
        OnPostgres.databases += 1
        self.database = f"shared{OnPostgres.databases}"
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
        return {"opens": functools.partial(self.opens, team)}

    def sql(self, team, statement):
        with self.opens(team) as c:
            said = c.execute(statement)
            return said.fetchall() if said.description else []

    def give(self, team, product, views, functions, to):
        schema, reader = product.replace("::", "__").lower(), Identifier(to)
        with self.opens(team) as c:
            c.execute(SQL("GRANT USAGE ON SCHEMA {} TO {}").format(Identifier(schema), reader))
            for view in views:
                c.execute(SQL("GRANT SELECT ON {} TO {}").format(Identifier(schema, view), reader))
            for function in functions:
                call = SQL("GRANT EXECUTE ON FUNCTION {}(VARCHAR) TO {}")
                c.execute(call.format(Identifier(schema, function), reader))

    def test_teams_that_deploy_and_refresh_at_once_each_go_through(self):
        self.shared()
        # its refresh reads the desk's in another order than the desk deploys them
        first = "FIRST( |#P{desk::Book.known}#->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned;"
        both = self.model(("[\n  WORTH(", f"[\n  {first}\n  WORTH("))
        self.give("desk", "desk::Book", ["known", "known_refreshed"], [], to="risk")
        self.deploy("risk", both, "Shares")
        acts = (
            lambda: self.deploy("desk", both),
            lambda: self.deploy("risk", both, "Shares"),
            lambda: self.refresh(both),
        )
        with concurrent.futures.ThreadPoolExecutor(len(acts)) as teams_:
            done = [teams_.submit(lambda act=act: [act() for _ in range(12)]) for act in acts]
        for each in done:
            self.assertEqual(len(each.result()), 12)
