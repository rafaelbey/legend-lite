"""A query, a data quality rule, a load, a refresh and a deploy from Python on a Snowflake account, by the account whose
properties file the run names, as //core:history_loads_snowflake_test has it. Everything is made in schemas of the test's
own, dropped after. By hand and with the label run-cloud: a run needs the account and costs money."""

import contextlib
import hashlib
import os
import re
import tempfile
import unittest
import uuid
from pathlib import Path

import snowflake.connector
from test_queries import TheValues

import legend_lite as ll

# a Java properties file, which writes a colon or an equals sign after a backslash
SAID = {
    name.strip(): re.sub(r"\\(.)", r"\1", value.strip())
    for name, _, value in (
        line.partition("=")
        for line in Path(os.environ["LEGENDLITE_PCT_CLOUD_PROPERTIES"]).read_text(encoding="utf-8").split("\n")
        if "=" in line and not line.startswith("#")
    )
}
_AT = re.search(r"//([^.]+)\.([^.]+)\.([^.]+)\.snowflakecomputing\.com/.*[?&]role=([^&]+)", SAID["snowflake.url"])
assert _AT is not None, "the account's address says its region, its cloud and a role"
ACCOUNT, REGION, CLOUD, ROLE = _AT.groups()

OWN = f"lite_python_{uuid.uuid4().hex[:8]}"
AT = f"{OWN}::OnSnowflake"
CONNECTION = f"""type: Snowflake;
  specification: Snowflake {{ name: '{SAID["snowflake.database"]}'; account: '{ACCOUNT}'; warehouse: '{SAID["snowflake.warehouse"]}'; region: '{REGION}'; cloudType: '{CLOUD}'; role: '{ROLE}'; }};
  auth: SnowflakePublic {{ publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; }};"""
MODEL = f"""###Lakehouse
Ingest {OWN}::Trades Delta<CSV(parseHeader=true, quoteCharacter='"')> writeMode=AppendOnly datasetGroup={OWN}
[ TRADE( ID: Varchar(20)[1], SYMBOL: Varchar(12)[1], QTY: BigInt[1] ) pk=[ ID ]; ]
Ingest {OWN}::Views datasetGroup={OWN}
[ BY_SYMBOL( |#I{{{OWN}::Trades.TRADE}}#->groupBy(~[SYMBOL], ~[QTY: x | $x.QTY : y | $y->sum()]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned; ]
Ingest {OWN}::Follows datasetGroup={OWN} autoTrigger=true
[ BY_QTY( |#I{{{OWN}::Trades.TRADE}}#->groupBy(~[QTY], ~[TRADES: x | $x.ID : y | $y->count()]) ) pk=[ QTY ] writeMode=BatchMilestoned; ]
Deployment {AT} {{ deploys: [ {OWN}::Trades, {OWN}::Views, {OWN}::Follows, {OWN}::Desk ]; history: {OWN}::Cloud; }}
###DataProduct
DataProduct {OWN}::Desk
{{
  title: 'Desk'
  accessPoints: [ tables ('Its tables') [
    symbols ('What is held of each symbol'): LH(|#I{{{OWN}::Views.BY_SYMBOL}}#),
    held ('What is held of one'): LH(symbol: String[1]|#I{{{OWN}::Views.BY_SYMBOL}}#->filter(v|$v.SYMBOL == $symbol))
  ] ]
}}
###DataQualityValidation
DataQualityRelationValidation {OWN}::TradeRules
{{
  query: |#I{{{OWN}::Trades.TRADE}}#->select(~[ID, SYMBOL, QTY]);
  validations: [ {{ name: 'quantityIsPositive'; assertion: row|$row.QTY > 0; type: ROW_LEVEL; }} ];
}}
###Relational
Database {OWN}::DB ( )
###Connection
RelationalDatabaseConnection {OWN}::Cloud
{{
  store: {OWN}::DB; {CONNECTION}
}}
"""


def opens(**more):
    return snowflake.connector.connect(
        account=f"{ACCOUNT}.{REGION}.{CLOUD}",
        user=SAID["snowflake.property.user"],
        authenticator="SNOWFLAKE_JWT",
        private_key_file=SAID["snowflake.property.private_key_file"],
        private_key_file_pwd=SAID["snowflake.property.private_key_file_pwd"],
        warehouse=SAID["snowflake.warehouse"],
        database=SAID["snowflake.database"],
        role=ROLE,
        **more,
    )


def opens_otherwise():
    """A connection whose own settings are not a new one's: no statement commits, and names are read in any case."""
    return opens(autocommit=False, session_parameters={"QUOTED_IDENTIFIERS_IGNORE_CASE": True})


def asked(sql):
    """A statement of the test's own: its rows."""
    with contextlib.closing(opens()) as c:
        return c.cursor().execute(sql).fetchall()


class AQueryOnAnAccount(TheValues):
    def test_each_value_is_the_one_every_runner_answers_whatever_the_callers_connection_says(self):
        self.said(CONNECTION, opens, where="driver")
        self.said(CONNECTION, opens_otherwise, where="driver")


class OnAnAccount(unittest.TestCase):
    def setUp(self):
        asked(f"CREATE SCHEMA {OWN}")
        self.addCleanup(self.dropped)
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)

    def dropped(self):
        for _, name, *_ in asked(f"SHOW TERSE SCHEMAS LIKE '{OWN}%'"):
            asked(f'DROP SCHEMA "{name}"')

    def load(self, name, rows, request):
        path = self.folder / name
        path.write_text("ID,SYMBOL,QTY\n" + rows, encoding="utf-8")
        return self.landed(ll.load(MODEL, AT, f"{OWN}::Trades", {"TRADE": path}, request=request, opens=opens))

    @staticmethod
    def landed(answer):
        return [list(row.values()) for row in answer]

    def test_a_large_file_a_file_at_its_address_a_refresh_and_a_deploy(self):
        ll.deploy(MODEL, AT, opens=opens)
        many = 1_500_000  # 26 MB, more than a part holds
        rows = "".join(f'"r{n}","S{n % 5}",{n % 10}\n' for n in range(many))
        # the marked ingest that reads it follows, and is left as it is where the same load is given again
        follows = [10, 10, 0, 0, f"{OWN}::Trades 1"]
        self.assertEqual(
            self.load("large.csv", rows, "large"),
            [["TRADE", 1, False, many, many, 0, 0], ["BY_QTY", 1, False, *follows]],
        )
        self.assertEqual(
            self.load("large.csv", rows, "large"),
            [["TRADE", 1, True, many, many, 0, 0], ["BY_QTY", 1, True, *follows]],
        )
        with self.assertRaisesRegex(Exception, "^the request large has landed with other files"):
            self.load("small.csv", "x,S1,1\n", "large")
        with self.assertRaisesRegex(Exception, "^the file 'bad.csv', line 3: its column QTY is not a whole number"):
            self.load("bad.csv", "x,S1,1\ny,S1,many\n", "bad")
        asked(f"CREATE STAGE {OWN}.LANDING")
        asked(
            f"COPY INTO '@{OWN}.LANDING/day/more.csv' FROM (SELECT 'a' AS ID, 'S9' AS SYMBOL, 7 AS QTY)"
            " FILE_FORMAT = (TYPE = CSV COMPRESSION = NONE FIELD_OPTIONALLY_ENCLOSED_BY = '\"') SINGLE = TRUE HEADER = TRUE"
        )
        more = {"addresses": {"TRADE": "@LANDING/day/more.csv"}, "request": "more", "opens": opens_otherwise}
        landed, followed = self.landed(ll.load(MODEL, AT, f"{OWN}::Trades", **more))
        self.assertEqual(landed, ["TRADE", 2, False, 1, 1, 0, 0])
        self.assertEqual((followed[:3], followed[-1]), (["BY_QTY", 2, False], f"{OWN}::Trades 2"))
        (refreshed,) = self.landed(ll.refresh(MODEL, AT, f"{OWN}::Views", opens=opens_otherwise))
        self.assertEqual(refreshed[:5], ["BY_SYMBOL", 1, False, 6, 6])
        desk = f"{OWN.upper()}__DESK"
        self.assertEqual(
            self.landed(ll.deploy(MODEL, AT, opens=opens_otherwise)),
            [
                [f"{OWN}::Desk.symbols", f"{desk}.SYMBOLS", "view"],
                [f"{OWN}::Desk.held", f"{desk}.HELD", "function"],
                [f"{OWN}::Desk.refreshed", f"{desk}.REFRESHED", "view"],
                [f"{OWN}::Desk.refreshed_from", f"{desk}.REFRESHED_FROM", "view"],
            ],
        )
        self.assertEqual(asked(f"SELECT QTY FROM TABLE({desk}.HELD('S9'))"), [(7,)])
        held = f"|#P{{{OWN}::Desk.symbols}}#->filter(r|$r.SYMBOL == 'S9')->select(~[SYMBOL, QTY])"
        self.assertEqual(ll.run_query(MODEL, held, AT, opens=opens), [{"SYMBOL": "S9", "QTY": 7}])
        self.assertEqual(asked(f"SELECT COUNT(*), SUM(QTY) FROM {desk}.SYMBOLS"), [(6, many * 9 // 2 + 7)])
        (broken,) = ll.check_rule(MODEL, f"{OWN}::TradeRules", AT, rows=1, opens=opens)
        (row,) = broken.pop("rows")
        self.assertEqual((broken, row["QTY"]), ({"rule": "quantityIsPositive", "breaks": many // 10}, 0))
        said = "".join(f"\x1e\x1f\x1d{c}\x1e\x1f\x1d{row[c]}" for c in ("DQ_RULE_NAME", "ID", "QTY", "SYMBOL"))
        self.assertEqual(row["DQ_LOGICAL_DEFECT_ID"], hashlib.md5(said.encode()).hexdigest())


if __name__ == "__main__":
    unittest.main()
