"""Teams that use each other's data (docs/designs/2026-12-29-teams-use-each-others-models.md), the same on every database: the
desk loads trades and prices and publishes a product, a class on it and a data space that names the product; RISK joins
its own limits to the desk's class and asks on its own deployment; FINANCE deploys nothing and asks too. Every number is
worked out by hand."""

import datetime
import tempfile
import threading
import unittest
from collections.abc import Mapping
from decimal import Decimal
from pathlib import Path
from types import MappingProxyType
from typing import Any

import legend_lite as ll

TRADES = "ID,SYMBOL,QTY\nt1,AAPL,100\nt2,AAPL,-30\nt3,MSFT,50\nt4,TSLA,10\n"
PRICES = "SYM,PX\nAAPL,200.5\nMSFT,400\nTSLA,10\n"
LIMITS = "SYM,MOST\nAAPL,10000\nMSFT,25000\n"
# AAPL 100 - 30 = 70 at 200.5, MSFT 50 at 400, TSLA 10 at 10; TSLA has no limit
WORTH = {"AAPL": Decimal(14035), "MSFT": Decimal(20000), "TSLA": Decimal(100)}
MOST = {"AAPL": Decimal(10000), "MSFT": Decimal(25000), "TSLA": None}

# {o}: the packages' own prefix; {c}: the database, as a connection says it; {d}, {r}: the schemas of the teams' tables
MODEL = """
###Lakehouse
Ingest {o}desk::Trades Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup={d}
[ TRADE( ID: Varchar(20)[1], SYMBOL: Varchar(12)[1], QTY: BigInt[1] ) pk=[ ID ]; ]
Ingest {o}desk::Prices Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup={d}
[ PRICE( SYM: Varchar(12)[1], PX: Decimal(18,4)[1] ) pk=[ SYM ]; ]
Deployment {o}desk::On {{ deploys: [ {o}desk::Trades, {o}desk::Prices, {o}desk::Book ]; history: {o}desk::Db; }}

Ingest {o}risk::Limits Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup={r}
[ LIMIT_OF( SYM: Varchar(12)[1], MOST: Decimal(18,2)[1] ) pk=[ SYM ]; ]
Ingest {o}risk::Kept datasetGroup={r}
[
  WORTH( |#P{{{o}desk::Book.positions}}#->select(~[SYMBOL, VALUE]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned;
  HELD( |#I{{{o}risk::Kept.WORTH}}#->latest()->join(#P{{{o}desk::Book.positions}}#->select(~[SYMBOL, QTY])->rename(~SYMBOL, ~S),
    JoinKind.INNER, {{w, p|$w.SYMBOL == $p.S}})->select(~[SYMBOL, VALUE, QTY]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned;
]
Deployment {o}risk::On {{ deploys: [ {o}risk::Limits, {o}risk::Product ]; history: {o}risk::Db; }}
Deployment {o}risk::Shares {{ deploys: [ {o}risk::Kept, {o}risk::Over ]; history: {o}risk::Db; }}

Deployment {o}fin::On {{ deploys: [ ]; history: {o}fin::Db; }}
Deployment {o}fin::Shares {{ deploys: [ {o}fin::Seen ]; history: {o}fin::Db; }}

###DataProduct
DataProduct {o}desk::Book
{{
  title: 'Book'
  accessPoints: [
    model ('Its classes') Model {{ mapping: {o}desk::Held; }} [ ],
    tables ('Its tables') [
      positions ('What is held of each symbol'): LH(|#I{{{o}desk::Trades.TRADE}}#->latest()
        ->groupBy(~[SYMBOL], ~[QTY: t|$t.QTY : y|$y->sum()])
        ->join(#I{{{o}desk::Prices.PRICE}}#->latest(), JoinKind.INNER, {{a, b|$a.SYMBOL == $b.SYM}})
        ->extend(~[VALUE: r|$r.QTY * $r.PX])->select(~[SYMBOL, QTY, VALUE])),
      trades_of ('The trades of one symbol'): LH(symbol: String[1]|#I{{{o}desk::Trades.TRADE}}#->latest()
        ->filter(t|$t.SYMBOL == $symbol)->select(~[ID, SYMBOL, QTY])),
      known ('The trades known now, by their class'): LH(|{o}desk::Trade.all(%latest)
        ->project(~[ID: t|$t.id, QTY: t|$t.qty])->withMapping({o}desk::Loaded))
    ]
  ]
}}
DataProduct {o}risk::Product
{{
  title: 'Limits'
  accessPoints: [
    model ('Its classes') Model {{ mapping: {o}risk::Limited; }} [ ],
    tables ('Its tables') [ limits ('The limits'): LH(|#I{{{o}risk::Limits.LIMIT_OF}}#->latest()->select(~[SYM, MOST])) ]
  ]
}}
DataProduct {o}risk::Over
{{
  accessPoints: [
    tables ('Its tables') [
      worth: LH(|#P{{{o}desk::Book.positions}}#->select(~[SYMBOL, VALUE])),
      kept: LH(|#I{{{o}risk::Kept.HELD}}#->latest()->select(~[SYMBOL, VALUE, QTY])),
      counted: LH(|#P{{{o}desk::Book.positions}}#->extend(~[N: p|{o}risk::trades($p.SYMBOL)])->select(~[SYMBOL, N]))
    ]
  ]
}}
DataProduct {o}fin::Seen
{{
  accessPoints: [
    tables ('Its tables') [
      worth: LH(|#P{{{o}risk::Over.worth}}#->select(~[SYMBOL])),
      kept: LH(|#P{{{o}risk::Over.kept}}#->select(~[SYMBOL]))
    ]
  ]
}}

###DataSpace
DataSpace {o}desk::Positions
{{
  executionContexts: [ {{ name: 'model'; mappingProvider: {o}desk::Book.model; }} ];
  defaultExecutionContext: 'model';
}}
DataSpace {o}risk::Space
{{
  executionContexts: [ {{ name: 'model'; mappingProvider: {o}risk::Product.model; }} ];
  defaultExecutionContext: 'model';
}}

###Pure
Class {o}desk::Position {{ symbol: String[1]; qty: Integer[1]; value: Decimal[1]; }}
Class <<temporal.processingtemporal>> {o}desk::Trade {{ id: String[1]; qty: Integer[1]; }}
Class <<temporal.processingtemporal>> {o}desk::Shown {{ id: String[1]; qty: Integer[1]; }}
Class {o}risk::Limit {{ symbol: String[1]; most: Decimal[1]; }}
Association {o}risk::Position_Limit {{ position: {o}desk::Position[0..1]; limit: {o}risk::Limit[0..1]; }}
Association {o}fin::Position_Limit {{ held: {o}desk::Position[0..1]; allowed: {o}risk::Limit[0..1]; }}
function {o}desk::positions(): meta::pure::metamodel::relation::Relation<Any>[1] {{ #P{{{o}desk::Book.positions}}# }}
function {o}desk::loaded(): meta::pure::metamodel::relation::Relation<Any>[1] {{ #I{{{o}desk::Trades.TRADE}}# }}
function {o}desk::known(): meta::pure::metamodel::relation::Relation<Any>[1] {{ #P{{{o}desk::Book.known}}# }}
function {o}risk::trades(of: String[1]): Integer[1] {{ #P{{{o}desk::Book.trades_of($of)}}#->size() }}
function {o}risk::limits(): meta::pure::metamodel::relation::Relation<Any>[1] {{ #P{{{o}risk::Product.limits}}# }}

###Mapping
Mapping {o}desk::Held
(
  *{o}desk::Position: Relation {{ ~func {o}desk::positions():Relation<Any>[1] symbol: SYMBOL, qty: QTY, value: VALUE }}
)
Mapping {o}desk::Loaded ( *{o}desk::Trade: Relation {{ ~func {o}desk::loaded():Relation<Any>[1] id: ID, qty: QTY }} )
Mapping {o}desk::Known ( *{o}desk::Shown: Relation {{ ~func {o}desk::known():Relation<Any>[1] id: ID, qty: QTY }} )
Mapping {o}risk::Limited ( *{o}risk::Limit: Relation {{ ~func {o}risk::limits():Relation<Any>[1] symbol: SYM, most: MOST }} )
Mapping {o}risk::Joined
(
  include dataspace {o}desk::Positions
  include mapping {o}risk::Limited
  {o}risk::Position_Limit: ModelJoin
  {{
    {{position: {o}desk::Position[1], limit: {o}risk::Limit[1]|$position.symbol == $limit.symbol}}
  }}
)
Mapping {o}fin::Joined
(
  include dataspace {o}desk::Positions
  include dataspace {o}risk::Space
  {o}fin::Position_Limit: ModelJoin
  {{
    {{held: {o}desk::Position[1], allowed: {o}risk::Limit[1]|$held.symbol == $allowed.symbol}}
  }}
)

###Relational
Database {o}desk::DB ( )

###Connection
RelationalDatabaseConnection {o}desk::Db {{ store: {o}desk::DB; {c} }}
RelationalDatabaseConnection {o}risk::Db {{ store: {o}desk::DB; {c} }}
RelationalDatabaseConnection {o}fin::Db {{ store: {o}desk::DB; {c} }}
"""

# one team of a round of three, each of which has its neighbour's product in its model and knows no further
ONE = """
###Lakehouse
Ingest {o}{t}::Feed Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup={g}
[ {n}_ROWS( ID: Varchar(20)[1] ) pk=[ ID ]; ]
Ingest {o}{t}::Views datasetGroup={g}
[ {n}_KEPT( |{of}->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
Deployment {o}{t}::Round {{ deploys: [ {o}{t}::Feed, {o}{t}::Views, {o}{t}::Out ]; history: {o}{t}::Db; }}
###DataProduct
DataProduct {o}{t}::Out
{{ accessPoints: [ tables ('Its tables') [ held: LH(|#I{{{o}{t}::Views.{n}_KEPT}}#->latest()->select(~[ID])) ] ] }}
###Relational
Database {o}{t}::DB ( )
###Connection
RelationalDatabaseConnection {o}{t}::Db {{ store: {o}{t}::DB; {c} }}
"""

# one of two teams that read each other, with nothing in a circle: its views, and its access points
OF_TWO = """
###Lakehouse
Ingest {o}{t}::Feed Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned datasetGroup={g}
[ {n}_ROWS( ID: Varchar(20)[1] ) pk=[ ID ]; ]
Ingest {o}{t}::Views datasetGroup={g} [ {views} ]
Deployment {o}{t}::Round {{ deploys: [ {o}{t}::Feed, {o}{t}::Views, {o}{t}::Out ]; history: {o}{t}::Db; }}
###DataProduct
DataProduct {o}{t}::Out {{ accessPoints: [ tables ('Its tables') [ {points} ] ] }}
###Relational
Database {o}{t}::DB ( )
###Connection
RelationalDatabaseConnection {o}{t}::Db {{ store: {o}{t}::DB; {c} }}
"""


class Teams(unittest.TestCase):
    """The story. A database says how each team signs in (``session``) and how one gives another its product (``give``)."""

    own = ""
    schemas: Mapping[str, str] = MappingProxyType({"d": "desk_tables", "r": "risk_tables", "f": "fin_tables"})
    # whether a database has accounts, so that a team given nothing is refused
    accounts = True
    # the bytes of a name that it keeps, where that is few
    longest: int | None = None

    def setUp(self):
        folder = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.files = 0

    def connection(self):
        """The database, as a model's connection says one."""
        raise NotImplementedError

    def session(self, team) -> dict[str, Any]:
        """How ``team`` runs a command and a query: the arguments that say so."""
        raise NotImplementedError

    def give(self, team, product, views, functions, to):
        """``team`` gives ``to`` its deployed ``product``: these views and functions of it, and nothing else."""
        raise NotImplementedError

    def model(self, *edits):
        text = MODEL.format(o=self.own, c=self.connection(), **self.schemas)
        for before, after in edits:
            self.assertIn(before, text)
            text = text.replace(before, after)
        return text

    def deploy(self, team, model=None, deployment="On"):
        return ll.deploy(model or self.model(), f"{self.own}{team}::{deployment}", **self.session(team))

    def load(self, team, ingest, dataset, rows):
        self.files += 1
        path = self.folder / f"{dataset}{self.files}.csv"
        path.write_text(rows, encoding="utf-8")
        return ll.load(
            self.model(), f"{self.own}{team}::On", f"{self.own}{team}::{ingest}", {dataset: path}, **self.session(team)
        )

    def refresh(self, model=None, **more):
        """RISK's refresh of what it keeps: whether each view had landed already, and what it says it read."""
        kept = f"{self.own}risk::Kept"
        rows = ll.refresh(model or self.model(), f"{self.own}risk::Shares", kept, **{**self.session("risk"), **more})
        return {row["dataset"]: (row["already_landed"], row["read"]) for row in rows}

    def sql(self, team, statement):
        """The rows of a statement of ``team``'s own."""
        raise NotImplementedError

    def refreshed(self, team, product):
        """The number and the digest of each access point of ``product``, as whoever may use it reads them."""
        schema = (self.own + product).replace("::", "__")
        rows = self.sql(team, f"SELECT access_point, number, digest FROM {schema}.refreshed")
        return {str(point).rpartition(".")[2]: (int(number), digest) for point, number, digest in rows}

    def behind(self, team, product):
        """What each access point of ``product`` reads of other teams: whether itself, and the number it did."""
        schema = (self.own + product).replace("::", "__")
        rows = self.sql(team, f"SELECT DISTINCT access_point, reads, direct, number FROM {schema}.refreshed_from")
        said = {
            (str(a).rpartition(".")[2], str(r).removeprefix(self.own)): (d, n if n is None else int(n))
            for a, r, d, n in rows
        }
        self.assertEqual(len(said), len(rows), rows)
        return said

    def ask(self, team, query, params=None, model=None, on=None):
        """The rows of ``query``, where ``@`` stands for the packages' prefix, on ``team``'s own deployment."""
        return self.rows(team, query, model, f"{self.own}{on or team}::On", params)

    def rows(self, team, query, model=None, *place):
        """The rows of ``query``, asked by ``team`` where ``place`` says, or naming none."""
        asked = query.replace("@", self.own)
        return [tuple(row.values()) for row in ll.run_query(model or self.model(), asked, *place, **self.session(team))]

    def refused(self, words, call, *given, **named):
        with self.assertRaises(Exception) as said:
            call(*given, **named)
        for each in words:
            self.assertIn(each.replace("@", self.own).lower(), str(said.exception).lower())

    def all_there(self):
        self.deploy("risk")
        self.deploy("desk")
        self.load("desk", "Trades", "TRADE", TRADES)
        self.load("desk", "Prices", "PRICE", PRICES)
        self.load("risk", "Limits", "LIMIT_OF", LIMITS)

    def test_each_team_asks_on_its_own_deployment_with_rights_on_the_others_product_alone(self):
        positions = "|#P{@desk::Book.positions}#->sort(ascending(~SYMBOL))"
        self.deploy("risk")
        not_there = ["@desk::Book.positions", "is not there as this model has it", "deploy @desk::On first"]
        self.refused(not_there, self.ask, "risk", positions)
        self.all_there()
        if self.accounts:
            self.refused(["may not read", "@desk::Book.positions", "ask for access to it"], self.ask, "risk", positions)
        self.give("desk", "desk::Book", ["positions", "known"], ["trades_of"], to="risk")
        held = [("AAPL", 70, WORTH["AAPL"]), ("MSFT", 50, WORTH["MSFT"]), ("TSLA", 10, WORTH["TSLA"])]
        self.assertEqual(self.ask("risk", positions), held)
        self.assertEqual(
            sorted(self.ask("risk", "{s: String[1]|#P{@desk::Book.trades_of($s)}#}", {"s": "AAPL"})),
            [("t1", "AAPL", 100), ("t2", "AAPL", -30)],
        )
        # given a value of the row beside it, by a function that is given one
        each = "|#P{@desk::Book.positions}#->extend(~[N: p|@risk::trades($p.SYMBOL)])->select(~[SYMBOL, N])"
        self.assertEqual(sorted(self.ask("risk", each)), [("AAPL", 2), ("MSFT", 1), ("TSLA", 1)])
        # RISK's class beside the desk's, by a model join over the desk's data space
        both = "|@desk::Position.all()->project(~[s: x|$x.symbol, v: x|$x.value, m: x|$x.limit.most])"
        both += "->sort(ascending(~s))"
        joined = [(symbol, WORTH[symbol], MOST[symbol]) for symbol in ("AAPL", "MSFT", "TSLA")]
        self.assertEqual(self.ask("risk", both + "->withMapping(@risk::Joined)"), joined)
        over = "|@desk::Position.all()->filter(x|$x.value > $x.limit.most)->project(~[s: x|$x.symbol])"
        self.assertEqual(self.ask("risk", over + "->withMapping(@risk::Joined)"), [("AAPL",)])
        # FINANCE deploys nothing, and uses the classes of both
        self.give("desk", "desk::Book", ["positions"], [], to="fin")
        self.give("risk", "risk::Product", ["limits"], [], to="fin")
        self.assertEqual(self.ask("fin", both.replace("limit.", "allowed.") + "->withMapping(@fin::Joined)"), joined)
        self.assertEqual(self.deploy("fin"), [])
        # what is not a team's own
        theirs = "|#I{@desk::Trades.TRADE}#"
        self.refused(["@risk::On does not load it", "through that team's data product"], self.ask, "risk", theirs)
        if self.accounts:
            self.refused([], self.ask, "risk", theirs, on="desk")

    def test_who_only_asks_names_the_data_space_and_writes_nothing(self):
        self.all_there()
        self.give("desk", "desk::Book", ["positions"], ["trades_of"], to="fin")
        self.give("risk", "risk::Product", ["limits"], [], to="fin")
        worth = "|@desk::Position.all()->project(~[s: x|$x.symbol, v: x|$x.value])->sort(ascending(~s))"
        for through in ("@desk::Positions", "@desk::Positions->get('model')"):
            self.assertEqual(self.rows("fin", f"{worth}->from({through})"), list(WORTH.items()))
        self.assertEqual(sorted(self.rows("fin", "|#P{@desk::Book.trades_of('MSFT')}#")), [("t3", "MSFT", 50)])
        most = "|@desk::Position.all()->project(~[s: x|$x.symbol, m: x|$x.allowed.most])->sort(ascending(~s))"
        self.assertEqual(self.rows("fin", most + "->withMapping(@fin::Joined)"), list(MOST.items()))
        # the desk's product in a second database: which one is the asker's to say
        second = self.model(
            (
                f"Deployment {self.own}fin::On {{ deploys: [ ];",
                f"Deployment {self.own}fin::On {{ deploys: [ {self.own}desk::Trades, {self.own}desk::Prices, {self.own}desk::Book ];",
            ),
            (
                f"RelationalDatabaseConnection {self.own}fin::Db {{ store: {self.own}desk::DB; {self.connection()} }}",
                (
                    f"RelationalDatabaseConnection {self.own}fin::Db {{ store: {self.own}desk::DB; type: DuckDB; specification: DuckDB "
                    "{ path: 'another.duckdb'; }; auth: Test; }"
                ),
            ),
        )
        words = ["@desk::Book", "in more than one database", "@desk::On, @fin::On", "the caller's to say"]
        self.refused(words, self.rows, "fin", worth + "->from(@desk::Positions)", second)
        self.assertEqual(
            self.rows("fin", worth + "->from(@desk::Positions)", second, f"{self.own}desk::On"), list(WORTH.items())
        )

    def test_what_the_desk_has_not_deployed_changes_nothing_for_anyone(self):
        self.all_there()
        self.give("desk", "desk::Book", ["positions"], [], to="risk")
        newer = self.model(
            ("VALUE: r|$r.QTY * $r.PX]", "VALUE: r|$r.QTY * $r.PX * 2, FEE: r|$r.QTY * 3]"),
            ("->select(~[SYMBOL, QTY, VALUE]))", "->select(~[SYMBOL, QTY, VALUE, FEE]))"),
        )
        worth = "|#P{@desk::Book.positions}#->select(~[SYMBOL, VALUE])->sort(ascending(~SYMBOL))"
        self.assertEqual(self.ask("risk", worth, model=newer), list(WORTH.items()))
        fee = "|#P{@desk::Book.positions}#->select(~[SYMBOL, FEE])->sort(ascending(~SYMBOL))"
        words = ["@desk::Book.positions", "is not there as this model has it", "deploy @desk::On first", "FEE"]
        self.refused(words, self.ask, "risk", fee, model=newer)
        self.deploy("desk", newer)
        self.assertEqual(self.ask("risk", worth, model=newer), [(s, v * 2) for s, v in WORTH.items()])
        self.assertEqual(self.ask("risk", fee, model=newer), [("AAPL", 210), ("MSFT", 150), ("TSLA", 30)])

    def test_a_class_with_dates_reads_a_product_that_is_itself_written_over_one(self):
        self.all_there()
        self.give("desk", "desk::Book", ["known"], [], to="risk")
        # t1 is corrected, t4 is gone and t5 is new
        self.load("desk", "Trades", "TRADE", "ID,SYMBOL,QTY\nt1,AAPL,60\nt2,AAPL,-30\nt3,MSFT,50\nt5,TSLA,7\n")
        shown = "|@desk::Shown.all(%latest)->project(~[id: x|$x.id, qty: x|$x.qty])->sort(ascending(~id))"
        shown += "->withMapping(@desk::Known)"
        for team in ("desk", "risk"):
            past = shown.replace("%latest", f"%{datetime.date(2026, 12, 1)}")
            if team == "desk" and not self.accounts:
                # a file's own product is worked out from its tables for a class with dates
                for asked in (shown, past):
                    self.refused(["asked with a processing date", "what it is mapped to reads"], self.ask, team, asked)
                continue
            self.assertEqual(self.ask(team, shown), [("t1", 60), ("t2", -30), ("t3", 50), ("t5", 7)])
            self.refused(["a class with a date is not read yet from @desk::Book.known"], self.ask, team, past)

    def shared(self):
        """The desk's product is RISK's to read, and RISK's is FINANCE's, each with what says when it was refreshed."""
        records = ["refreshed", "refreshed_from"]
        states = ["positions_refreshed", "trades_of_refreshed"]
        self.all_there()
        self.give("desk", "desk::Book", ["positions", *states], ["trades_of"], to="risk")
        self.deploy("risk", deployment="Shares")
        self.give("risk", "risk::Over", ["worth", "kept", "worth_refreshed", "kept_refreshed", *records], [], to="fin")
        self.deploy("fin", deployment="Shares")

    def held(self):
        rows = self.ask("risk", "|#P{@risk::Over.kept}#->sort(ascending(~SYMBOL))")
        return {symbol: (value, quantity) for symbol, value, quantity in rows}

    def test_a_team_keeps_and_shares_what_it_works_out_over_anothers_product(self):
        self.all_there()
        if self.accounts:
            # what is read first, then what says its state: each is asked for before anything is made
            views, functions = [], []
            for each, given in (("positions", views), ("trades_of", functions), ("positions_refreshed", views)):
                self.refused([f"@desk::Book.{each}", "ask for access to it"], self.deploy, "risk", deployment="Shares")
                given.append(each)
                self.give("desk", "desk::Book", views, functions, to="risk")
            words = ["@desk::Book.trades_of_refreshed", "ask for access to it"]
            self.refused(words, self.deploy, "risk", deployment="Shares")
        self.shared()
        self.assertEqual(self.held(), {})
        counted = [("AAPL", 2), ("MSFT", 1), ("TSLA", 1)]
        self.assertEqual(sorted(self.ask("risk", "|#P{@risk::Over.counted}#")), counted)
        # one batch of each of the desk's two feeds; RISK's own first
        positions = f"{self.own}desk::Book.positions"
        first = {"WORTH": (False, f"{positions} 2"), "HELD": (False, f"{self.own}risk::Kept 1, {positions} 2")}
        self.assertEqual(self.refresh(), first)
        worth = {"AAPL": (WORTH["AAPL"], 70), "MSFT": (WORTH["MSFT"], 50), "TSLA": (WORTH["TSLA"], 10)}
        self.assertEqual(self.held(), worth)
        self.assertEqual({done for done, _ in self.refresh().values()}, {True})
        # what is read straight moves by itself; what is kept, as RISK refreshes it
        self.load("desk", "Prices", "PRICE", PRICES.replace("400", "401"))
        self.assertEqual(self.held(), worth)
        # what is counted is of the positions and of the trades
        self.assertEqual(
            {k: n for k, (n, _) in self.refreshed("risk", "risk::Over").items()}, {"worth": 3, "kept": 1, "counted": 4}
        )
        seen = {
            ("worth", "risk::Over.worth"): (True, 3),
            ("worth", "desk::Book.positions"): (False, 3),
            ("kept", "risk::Over.kept"): (True, 1),
            ("kept", "desk::Book.positions"): (False, 2),
        }
        self.assertEqual(self.behind("fin", "fin::Seen"), seen)
        self.assertEqual({done for done, _ in self.refresh().values()}, {False})
        self.assertEqual(self.held()["MSFT"], (Decimal(20050), 50))
        self.assertEqual({k: n for k, (n, _) in self.refreshed("fin", "fin::Seen").items()}, {"worth": 3, "kept": 2})
        # another logic with no row landed: behind too, and told all the way
        before = self.refreshed("fin", "fin::Seen")
        twice = self.model(("$r.QTY * $r.PX]", "$r.QTY * $r.PX * 2]"))
        self.deploy("desk", twice)
        after = self.refreshed("fin", "fin::Seen")
        self.assertEqual(after["worth"][0], before["worth"][0])
        self.assertNotEqual(after["worth"][1], before["worth"][1])
        self.assertEqual({done for done, _ in self.refresh(twice).values()}, {False})
        self.assertEqual(self.held()["MSFT"], (Decimal(40100), 50))
        # no row at all is of a state too
        none = self.model(
            ("->select(~[SYMBOL, QTY, VALUE]))", "->select(~[SYMBOL, QTY, VALUE])->filter(r|$r.QTY > 100))")
        )
        self.deploy("desk", none)
        self.refused(["the snapshot of WORTH is empty"], self.refresh, none)
        empty = ["WORTH", "HELD"]
        self.assertEqual(self.refresh(none, may_be_empty=empty)["WORTH"], (False, f"{positions} 3"))
        self.assertEqual(self.held(), {})
        self.assertEqual({done for done, _ in self.refresh(none, may_be_empty=empty).values()}, {True})

    def test_what_the_desk_lands_while_risk_refreshes_is_in_it_whole_or_not_at_all(self):
        if not self.accounts:
            self.skipTest("a DuckDB file is one writer's at a time")
        self.shared()
        price, landing = 400, True

        def lands():
            nonlocal price
            while landing:
                self.load("desk", "Prices", "PRICE", PRICES.replace("400", str(price + 1)))
                price += 1

        desk = threading.Thread(target=lands)
        desk.start()
        try:
            for _ in range(6):
                try:
                    read = self.refresh()["WORTH"][1]
                except Exception as moved:  # noqa: BLE001 -- the database's own, of no one class
                    self.assertIn(f"changed while {self.own}risk::Kept was refreshed", str(moved))
                    continue
                # number 2 is the price of 400, and each load after it one more
                number = int(read.rpartition(" ")[2])
                self.assertEqual(self.held()["MSFT"], (Decimal(50 * (398 + number)), 50), read)
        finally:
            landing = False
            desk.join()
        self.refresh()
        self.assertEqual(self.held()["MSFT"], (Decimal(50 * price), 50))

    def test_a_product_that_an_earlier_lite_deployed_is_read_as_ever_and_built_on_once_it_is_deployed_again(self):
        self.all_there()
        self.give("desk", "desk::Book", ["positions"], ["trades_of"], to="risk")
        schema = (self.own + "desk::Book").replace("::", "__")
        points = "positions", "trades_of", "known"
        for name in ("refreshed", "refreshed_from", *(f"{point}_refreshed" for point in points)):
            self.sql("desk", f"DROP VIEW {schema}.{name}")
        asked = "|#P{@desk::Book.positions}#->select(~[SYMBOL, VALUE])->sort(ascending(~SYMBOL))"
        self.assertEqual(self.ask("risk", asked), list(WORTH.items()))
        words = ["@desk::Book.positions_refreshed", "is not there as this model has it", "deploy @desk::On first"]
        self.refused(words, self.deploy, "risk", deployment="Shares")
        # what was given on the access points stays, and what is new is given
        self.deploy("desk")
        self.assertEqual(self.ask("risk", asked), list(WORTH.items()))
        self.give("desk", "desk::Book", ["positions_refreshed", "trades_of_refreshed"], [], to="risk")
        self.deploy("risk", deployment="Shares")
        self.assertEqual({done for done, _ in self.refresh().values()}, {False})

    def test_the_name_of_an_access_points_state_is_lites_and_needs_room(self):
        self.all_there()
        point = f"%s: LH(|#I{{{self.own}desk::Prices.PRICE}}#->latest()->select(~[SYM])),\n      known ('The"
        clashes = self.model(("known ('The", point % "Known_Refreshed"))
        words = [
            "@desk::Book.Known_Refreshed has the name of the view that legend-lite makes beside known",
            "another name",
        ]
        self.refused(words, self.deploy, "desk", clashes)
        # one that ends so and stands beside none is anybody's
        self.deploy("desk", self.model(("known ('The", point % "last_refreshed")))
        if self.longest is None:
            return
        long = "p" * (self.longest - len("_refreshed") + 1)
        text = self.model(
            ("known ('The", point % long),
            (
                "Book.positions}#->select(~[SYMBOL, VALUE]) )",
                f"Book.{long}}}#->extend(~[VALUE: p|1])->rename(~SYM, ~SYMBOL) )",
            ),
        )
        told = {row["access_point"]: row["kind"] for row in self.deploy("desk", text) if row["access_point"]}
        self.assertIn("would be longer than", told[f"{self.own}desk::Book.{long}_refreshed"])
        self.refused(
            [f"@desk::Book.{long}", "is not kept or shared", "would be longer than"],
            self.deploy,
            "risk",
            text,
            "Shares",
        )

    def test_a_view_of_a_column_of_anothers_that_is_not_deployed(self):
        self.all_there()
        text = self.model()
        kept = text[text.index("[\n  WORTH(") : text.index(f"Deployment {self.own}risk::On")]
        now = f"#P{{{self.own}desk::Book.known}}#->select(~[ID, QTY])"
        # as it is, with no column named: what a database that folds a bare name has to be told
        whole = f"WHOLE( |#P{{{self.own}desk::Book.known}}# ) pk=[ ID ] writeMode=BatchMilestoned;"
        model = text.replace(kept, f"[\n  NOW( |{now} ) pk=[ ID ] writeMode=BatchMilestoned;\n  {whole}\n]\n").replace(
            f"{self.own}risk::Kept, {self.own}risk::Over", f"{self.own}risk::Kept"
        )
        self.give("desk", "desk::Book", ["known", "known_refreshed"], [], to="risk")
        self.deploy("risk", model, "Shares")
        self.assertEqual(
            {name: done for name, (done, _) in self.refresh(model).items()}, {"NOW": False, "WHOLE": False}
        )
        for kept in ("NOW", "WHOLE"):
            self.assertEqual(self.sql("risk", f"SELECT COUNT(*) FROM {self.schemas['r']}.{kept}")[0][0], 4)
        self.assertEqual({done for done, _ in self.refresh(model).values()}, {True})
        # the desk's text has a column that it has not deployed
        its = f"QTY: t|$t.qty])->withMapping({self.own}desk::Loaded"
        self.assertIn(its, model)
        newer = model.replace(its, its.replace("])", ", TWICE: t|$t.qty * 2])"))
        newer = newer.replace(now, now.replace("QTY]", "QTY, TWICE]"))
        words = ["@desk::Book.known", "is not there as this model has it", "deploy @desk::On first", "TWICE"]
        self.refused(words, self.deploy, "risk", newer, "Shares")
        self.refused(words, self.refresh, newer)
        self.assertEqual({done for done, _ in self.refresh(model).values()}, {True})

    def one(self, team, of=None):
        """``team``'s part of the round, its rows those of ``of``'s product, or of its own feed."""
        name, group = team.upper(), self.schemas[team[0]]
        rows = f"#I{{{self.own}{team}::Feed.{name}_ROWS}}#->latest()"
        if of is not None:
            rows = f"#P{{{self.own}{of}::Out.held}}#"
        return ONE.format(o=self.own, t=team, n=name, g=group, of=rows, c=self.connection())

    def test_a_round_of_three_that_no_model_has_whole_is_refused_by_the_deploy_that_closes_it(self):
        shared = ["held", "held_refreshed", "refreshed_from"]
        desk = self.one("desk")
        for team, model, to in (
            ("desk", desk, "risk"),
            ("risk", self.one("risk", "desk") + desk, "fin"),
            ("fin", self.one("fin", "risk") + self.one("risk"), "desk"),
        ):
            self.deploy(team, model, "Round")
            self.give(team, f"{team}::Out", shared, [], to=to)
            if team == "desk":
                path = self.folder / "rows.csv"
                path.write_text("ID\na\nb\n", encoding="utf-8")
                feed = f"{self.own}desk::Feed"
                ll.load(model, f"{self.own}desk::Round", feed, {"DESK_ROWS": path}, **self.session("desk"))
            views = f"{self.own}{team}::Views"
            (kept,) = ll.refresh(model, f"{self.own}{team}::Round", views, **self.session(team))
            self.assertEqual((kept["already_landed"], kept["inserted"]), (False, 2))
        # FINANCE read a state of RISK's, and of the desk behind that it says the name alone
        rows = self.sql(
            "fin", f"SELECT reads, direct, number FROM {self.own}fin__Out.refreshed_from ORDER BY direct DESC"
        )
        self.assertEqual(
            [tuple(r) for r in rows],
            [(f"{self.own}risk::Out.held", True, 1), (f"{self.own}desk::Out.held", False, None)],
        )
        closes = self.one("desk", "fin") + self.one("fin")
        words = ["@desk::Out.held reads @fin::Out.held, which stands on @desk::Out.held"]
        self.refused(words, self.deploy, "desk", closes, "Round")
        still = ll.run_query(
            desk, f"|#P{{{self.own}desk::Out.held}}#", f"{self.own}desk::Round", **self.session("desk")
        )
        self.assertEqual(sorted(row["ID"] for row in still), ["a", "b"])

    def of_two(self, team, views, points):
        """``team``'s part, each view and access point of what its text reads: a feed, a view or an access point, by its path."""
        name = f"{team.upper()}_ROWS"

        def read(of):
            each = [
                f"#P{{{self.own}{path}}}#" if "::Out." in path else f"#I{{{self.own}{path}}}#->latest()" for path in of
            ]
            first, *more = (f"{rows}->select(~[ID])" for rows in each)
            return first + "".join(f"->concatenate({rows})" for rows in more) + "->distinct()"

        # a product keeps its columns' types, whatever it comes to read: a text of any length
        as_text = "->extend(~T: r|$r.ID->toString())->select(~[T])->rename(~T, ~ID)"
        return OF_TWO.format(
            o=self.own,
            t=team,
            n=name.removesuffix("_ROWS"),
            g=self.schemas[team[0]],
            c=self.connection(),
            views=" ".join(f"{k}( |{read(of)} ) pk=[ ID ] writeMode=BatchMilestoned;" for k, of in views.items()),
            points=", ".join(f"{p}: LH(|{read(of)}{as_text})" for p, of in points.items()),
        )

    def test_a_refresh_by_a_text_older_than_what_the_other_team_deployed(self):
        """The desk has come to read a view of RISK's, and RISK's model does not say so yet."""
        self.by_an_older_text(["risk::Feed.RISK_ROWS"], stuck=False)

    def test_a_refresh_by_an_older_text_whose_view_would_stand_on_itself(self):
        """The same, where RISK's view reads the desk's product too."""
        self.by_an_older_text(["risk::Feed.RISK_ROWS", "desk::Out.other"], stuck=True)

    def by_an_older_text(self, theirs, stuck):
        feed = "desk::Feed.DESK_ROWS"
        views = {"FIRST": ["desk::Out.one"], "OWN": theirs, "THIRD": ["desk::Out.other"]}
        risk = self.of_two("risk", views, {"own": ["risk::Views.OWN"]})
        points = {"one": [feed], "other": [feed]}
        older = risk + self.of_two("desk", {"HELD": [feed]}, points)
        newer = risk + self.of_two("desk", {"HELD": [feed]}, points | {"one": [feed, "risk::Out.own"]})
        given = {
            "desk": ("risk", ["one", "one_refreshed", "other", "other_refreshed"]),
            "risk": ("desk", ["own", "own_refreshed"]),
        }

        def deployed(team, model):
            self.deploy(team, model, "Round")
            self.give(team, f"{team}::Out", given[team][1], [], to=given[team][0])

        def loaded(team, *rows):
            self.files += 1
            path = self.folder / f"two{self.files}.csv"
            path.write_text("\n".join(["ID", *rows, ""]), encoding="utf-8")
            its = {f"{team.upper()}_ROWS": path}
            ll.load(older, f"{self.own}{team}::Round", f"{self.own}{team}::Feed", its, **self.session(team))

        def refreshed(model):
            place = f"{self.own}risk::Round", f"{self.own}risk::Views"
            return {row["already_landed"] for row in ll.refresh(model, *place, **self.session("risk"))}

        deployed("desk", older)
        deployed("risk", older)
        loaded("desk", "a", "b")
        loaded("risk", "x")
        self.assertEqual(refreshed(older), {False})
        deployed("desk", newer)
        loaded("risk", "y")
        if stuck:
            words = ["@desk::Out.one stands on @risk::Out.own as it is deployed", "refresh @risk::Views by a model"]
            self.refused(words, refreshed, older)
        by = newer if stuck else older
        self.assertEqual(refreshed(by), {False})
        rows = self.sql("risk", f"SELECT ID FROM {self.schemas['r']}.FIRST WHERE LAKE_OUT_ID = 999999999")
        self.assertEqual(sorted(row[0] for row in rows), ["a", "b", "y"])
        self.assertEqual(refreshed(by), {True})
