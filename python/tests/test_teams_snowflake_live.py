"""Teams that use each other's data (teams.py) on the Snowflake account whose properties file the run names, in schemas of the
test's own, dropped after. The desk is the role that the file names. RISK and FINANCE are another of the user's roles, one
that may use the database and has a warehouse, with no secondary role beside it: it is given the desk's product and the
schemas of RISK's own, and nothing else. By hand and with the label run-cloud."""

import contextlib
import functools
import json
import unittest
import uuid

import teams
from test_deployment_snowflake_live import CONNECTION, ROLE, SAID, opens


def asked(connection, sql):
    return connection.cursor().execute(sql).fetchall()


class OnAnAccount(teams.Teams):
    """``theirs``: the other role, and the warehouse it may use."""

    theirs: tuple[str, str]

    @classmethod
    def setUpClass(cls):
        with contextlib.closing(opens()) as c:
            roles = json.loads(asked(c, "SELECT CURRENT_AVAILABLE_ROLES()")[0][0])
            for role in roles:
                if role in (ROLE, "PUBLIC"):
                    continue
                given = asked(c, f'SHOW GRANTS TO ROLE "{role}"')
                may = {(on, name) for _, what, on, name, *_ in given if what == "USAGE"}
                houses = sorted(name for on, name in may if on == "WAREHOUSE")
                if houses and ("DATABASE", SAID["snowflake.database"]) in may:
                    cls.theirs = (role, houses[0])
                    return
        raise unittest.SkipTest("the user has no second role that may use the database and a warehouse")

    def setUp(self):
        super().setUp()
        self.own = f"lite_teams_{uuid.uuid4().hex[:8]}_"
        self.schemas = {"d": f"{self.own}desk_tables", "r": f"{self.own}risk_tables", "f": f"{self.own}fin_tables"}
        self.addCleanup(self.dropped)
        with contextlib.closing(opens()) as c:
            asked(c, f"CREATE SCHEMA {self.schemas['d']}")
            # what an administrator makes for a team whose role may make no schema
            for schema in (
                self.schemas["r"],
                self.schemas["f"],
                *(f"{self.own}{its}" for its in ("risk__Product", "risk__Over", "fin__Seen", "risk__Out", "fin__Out")),
            ):
                asked(c, f"CREATE SCHEMA {schema}")
                asked(c, f'GRANT ALL ON SCHEMA {schema} TO ROLE "{self.theirs[0]}"')

    def dropped(self):
        with contextlib.closing(opens()) as c:
            for _, name, *_ in asked(c, f"SHOW TERSE SCHEMAS LIKE '{self.own}%'"):
                asked(c, f'DROP SCHEMA "{name}"')

    def connection(self):
        return CONNECTION

    def other(self, **more):
        c = opens(**more)
        asked(c, "USE SECONDARY ROLES NONE")
        asked(c, f'USE ROLE "{self.theirs[0]}"')
        asked(c, f'USE WAREHOUSE "{self.theirs[1]}"')
        asked(c, f'USE DATABASE "{SAID["snowflake.database"]}"')
        return c

    def session(self, team):
        return {"opens": opens if team == "desk" else functools.partial(self.other)}

    def sql(self, team, statement):
        with contextlib.closing(self.session(team)["opens"]()) as c:
            return asked(c, statement)

    def give(self, team, product, views, functions, to):
        if team != "desk":
            return
        schema, role = f"{self.own}{product.replace('::', '__')}", f'ROLE "{self.theirs[0]}"'
        with contextlib.closing(opens()) as c:
            asked(c, f"GRANT USAGE ON SCHEMA {schema} TO {role}")
            for view in views:
                asked(c, f"GRANT SELECT ON VIEW {schema}.{view} TO {role}")
            for function in functions:
                asked(c, f"GRANT USAGE ON FUNCTION {schema}.{function}(VARCHAR) TO {role}")
