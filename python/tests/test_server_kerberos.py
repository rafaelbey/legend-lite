"""Python through lite's server on Postgres (legend_lite/server.py), as the people a Kerberos server knows: the runners'
shared cases of a load, a refresh and a deploy, as alice; and each person's own rows. Started by
KerberosPythonPostgresTest (//python:server_kerberos_test), at alice's machine, with bob's tickets beside hers."""

import base64
import os
import unittest

import gssapi
import psycopg
import test_deployment
from psycopg.sql import SQL, Identifier
from test_deployment import DEPLOYMENT, TWO

import legend_lite as ll

PORT = int(os.environ["LITE_POSTGRES_PORT"])


def lite(tickets=os.environ["KRB5CCNAME"], hands_on=True):
    """Lite's server as whoever ``tickets`` are of asks it."""

    def ticket():
        flags = gssapi.RequirementFlag.mutual_authentication
        if hands_on:
            flags |= gssapi.RequirementFlag.delegate_to_peer
        context = gssapi.SecurityContext(
            name=gssapi.Name("HTTP@localhost", gssapi.NameType.hostbased_service),
            creds=gssapi.Credentials(usage="initiate", store={"ccache": tickets}),
            mech=gssapi.OID.from_int_seq("1.3.6.1.5.5.2"),
            flags=flags,
        )
        return "Negotiate " + base64.b64encode(context.step()).decode()

    return ll.LiteServer(os.environ["LITE_ADDRESS"], signs_in=ticket)


class ThroughTheServer(test_deployment.TheSharedCases):
    database_type = "Postgres"
    databases = 0

    def admin(self, database="postgres"):
        return psycopg.connect(host="127.0.0.1", port=PORT, user="postgres", dbname=database, autocommit=True)

    def fresh(self):
        ThroughTheServer.databases += 1
        self.database = f"python{ThroughTheServer.databases}"
        with self.admin() as admin:
            admin.execute(SQL("CREATE DATABASE {} OWNER alice").format(Identifier(self.database)))
        with self.admin(self.database) as admin:
            admin.execute("ALTER DEFAULT PRIVILEGES FOR ROLE alice REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC")

    def connection(self):
        at = f"name: '{self.database}'; host: 'localhost'; port: {PORT};"
        return f"type: Postgres; specification: Static {{ {at} }}; auth: DelegatedKerberos;"

    def road(self):
        return {"server": lite()}

    def held(self, sql):
        with self.admin(self.database) as c:
            return [list(row) for row in c.execute(sql).fetchall()]

    def handed(self, model, deployment, asked, files, handed):
        """Another file than the one its request names is refused as it comes, before any run."""
        from legend_lite.deployment import _measured

        said = [{"dataset": d, "name": p.name, **_measured(p)} for d, p in files.items()]
        others = {f["digest"]: self.delivered(f["name"], handed[f["dataset"]]) for f in said}
        with self.assertRaisesRegex(ll.LegendError, "the bytes sent are not those of the SHA-256"):
            lite().command(model, deployment, {"load": {"ingest": asked["ingest"], "files": said}}, others)
        raise ValueError(f"the plan's data '{said[0]['name']}' is not the data it was planned against")

    def test_each_person_reads_their_own_rows_and_may_what_postgres_lets_them(self):
        self.fresh()
        bob = lite(os.environ["BOBS_TICKETS"])
        trades = {"TRADE": self.delivered("trades.csv", TWO)}
        ll.deploy(self.model(), DEPLOYMENT, server=lite())
        ll.load(self.model(), DEPLOYMENT, "feed::Trades", trades, server=lite())
        query = "|#I{feed::Trades.TRADE}#->select(~[ID, QTY])->sort(~ID->ascending())"

        def asks(server):
            return ll.run_query(self.model(), query, DEPLOYMENT, server=server)

        with self.assertRaisesRegex(ll.LegendError, "permission denied"):
            asks(bob)
        with self.admin(self.database) as admin:
            admin.execute(
                "GRANT SELECT ON ALL TABLES IN SCHEMA public TO bob; ALTER TABLE trade ENABLE ROW LEVEL SECURITY;"
                " CREATE POLICY bobs ON trade TO bob USING (symbol = 'MSFT')"
            )
        self.assertEqual(asks(lite()), [{"ID": "a", "QTY": 10}, {"ID": "b", "QTY": 5}])
        self.assertEqual(asks(bob), [{"ID": "b", "QTY": 5}])
        with self.assertRaisesRegex(ll.LegendError, "permission denied"):
            ll.load(self.model(), DEPLOYMENT, "feed::Trades", trades, server=bob)
        with self.assertRaisesRegex(ll.LegendError, "alice@LITE.TEST was not handed on"):
            asks(lite(hands_on=False))
        with self.assertRaises(ll.LegendError) as nobody:
            asks(ll.LiteServer(os.environ["LITE_ADDRESS"]))
        self.assertEqual(nobody.exception.kind, "signIn")


if __name__ == "__main__":
    unittest.main()
