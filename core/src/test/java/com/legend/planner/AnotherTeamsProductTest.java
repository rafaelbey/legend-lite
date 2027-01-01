// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.error.MappingResolutionException;
import com.legend.executionplan.ExecutionPlan;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Another team's data product on a deployment of one's own (docs/designs/2026-12-29-teams-use-each-others-models.md): read as
 *  the deployment that names it made it, on the same database, and never from the tables behind it. */
class AnotherTeamsProductTest {

    private static final String FILE = "type: DuckDB; specification: DuckDB { path: 'shared.duckdb'; }; auth: Test;";
    private static final String OTHER_FILE = "type: DuckDB; specification: DuckDB { path: 'other.duckdb'; }; auth: Test;";
    private static final String SERVER = "type: Postgres; specification: Static { name: 'lake'; host: 'db'; port: 5432; };"
            + " auth: Test;";
    private static final String ACCOUNT = "type: Snowflake; specification: Snowflake { name: 'LAKE'; account: 'a';"
            + " warehouse: 'WH'; region: 'us-east-2'; role: '%s'; }; auth: Test;";

    /** Two teams, each with a product that reads the other's, by its rows and by a class on them. */
    private static ModelContext model(String desks, String risks) {
        return Compiler.compileModel(text(desks, risks));
    }

    private static String text(String desks, String risks) {
        return """
                ###Lakehouse
                Ingest desk::Trades Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned [ TRADE( ID: BigInt[1], QTY: BigInt ) pk=[ ID ]; ]
                Ingest risk::Limits Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned [ LIMITED( ID: BigInt[1], MOST: BigInt ) pk=[ ID ]; ]
                Ingest risk::Views
                [
                  KEPT( |#P{desk::Book.trades}#->select(~[ID, QTY]) ) pk=[ ID ] writeMode=BatchMilestoned;
                  CLASSED( |desk::Trade.all()->project(~[ID: t|$t.id])->withMapping(desk::Map) ) pk=[ ID ] writeMode=BatchMilestoned;
                ]
                Deployment desk::On { deploys: [ desk::Trades, desk::Book ]; history: desk::Db; }
                Deployment risk::On { deploys: [ risk::Limits, risk::Product ]; history: risk::Db; }
                Deployment risk::Keeps { deploys: [ risk::Views ]; history: risk::Db; }
                Deployment risk::Asks { deploys: [ ]; history: risk::Db; }
                Deployment risk::InATab
                { deploys: [ risk::Limits ]; sources: [ risk::World: [ risk::Limits ] ]; live: risk::Tab keep [ milestoned: current ]; }

                ###DataProduct
                DataProduct desk::Book { accessPoints: [ its [
                  trades: LH(|#I{desk::Trades.TRADE}#->latest()),
                  above: LH(n: Integer[1]|#I{desk::Trades.TRADE}#->latest()->filter(t|$t.QTY > $n)),
                  limited: LH(|risk::Limit.all()->project(~[ID: l|$l.id])->withMapping(risk::Map)) ] ] }
                DataProduct risk::Product { accessPoints: [ its [
                  limits: LH(|#I{risk::Limits.LIMITED}#->latest()),
                  theirs: LH(|#P{desk::Book.trades}#->select(~[ID])),
                  classed: LH(|desk::Trade.all()->project(~[ID: t|$t.id])->withMapping(desk::Map)) ] ] }
                DataProduct any::Undeployed { accessPoints: [ its [ limits: LH(|#I{risk::Limits.LIMITED}#->latest()) ] ] }

                ###Pure
                Class desk::Trade { id: Integer[1]; }
                Class risk::Limit { id: Integer[1]; }
                function desk::rows(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{desk::Book.trades}# }
                function risk::rows(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{risk::Product.limits}# }

                ###Mapping
                Mapping desk::Map ( *desk::Trade: Relation { ~func desk::rows():Relation<Any>[1] id: ID } )
                Mapping risk::Map ( *risk::Limit: Relation { ~func risk::rows():Relation<Any>[1] id: ID } )

                ###Relational
                Database any::DB ( )

                ###Connection
                RelationalDatabaseConnection desk::Db { store: any::DB; %s }
                RelationalDatabaseConnection risk::Db { store: any::DB; %s }
                RelationalDatabaseConnection risk::Tab { store: any::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                RelationalDatabaseConnection risk::World { type: Simulated; specification: Simulated { world: 'desk'; }; auth: Test; }
                """.formatted(desks, risks);
    }

    private static String sql(ModelContext ctx, String query, String deployment) {
        return Objects.requireNonNull(Compiler.query(ctx, query).plan(deployment).sql()).replaceAll("\\s+", " ");
    }

    @Test
    void itIsReadAsItsOwnTeamDeployedIt() {
        String both = "|#P{desk::Book.trades}#->select(~[ID])->join(#I{risk::Limits.LIMITED}#->latest()->rename(~ID, ~L)->select(~[L]),"
                + " JoinKind.INNER, {t, l|$t.ID == $l.L})";
        ModelContext file = model(FILE, FILE);
        for (String on : List.of("risk::On", "risk::Asks", "desk::On")) {
            assertEquals("SELECT t0.ID AS ID FROM desk__Book.trades AS t0", sql(file, "|#P{desk::Book.trades}#->select(~[ID])", on), on);
            assertEquals("SELECT t0.ID AS ID FROM desk__Book.above(CAST(5 AS BIGINT)) AS t0", sql(file,
                    "|#P{desk::Book.above(5)}#->select(~[ID])", on), on);
        }
        String joined = sql(file, both, "risk::On");
        assertTrue(joined.contains("FROM desk__Book.trades AS") && joined.contains("LIMITED") && !joined.contains("TRADE "), joined);
        assertEquals("SELECT \"t0\".id AS \"ID\" FROM desk__book.trades AS \"t0\"", sql(model(SERVER, SERVER),
                "|desk::Trade.all()->project(~[ID: t|$t.id])->withMapping(desk::Map)", "risk::Asks"));
        // one database, by whichever role each team signs in with
        assertEquals("SELECT \"t0\".\"ID\" AS \"ID\" FROM \"DESK__BOOK\".\"TRADES\" AS \"t0\"", sql(model(ACCOUNT.formatted("DESK"),
                ACCOUNT.formatted("RISK")), "|#P{desk::Book.trades}#->select(~[ID])", "risk::On"));
    }

    @Test
    void whatIsNotThereForItIsRefusedByName() {
        String elsewhere = "the query reads the data product %s, which no deployment of this model deploys on the database of"
                + " risk::On: a product is read as it is deployed, so put it in the deploys of a deployment there, and deploy that";
        assertEquals(elsewhere.formatted("desk::Book"), assertThrows(MappingResolutionException.class, () -> sql(model(OTHER_FILE,
                FILE), "|#P{desk::Book.trades}#", "risk::On")).getMessage());
        ModelContext ctx = model(FILE, FILE);
        assertEquals(elsewhere.formatted("any::Undeployed"), assertThrows(MappingResolutionException.class, () -> sql(ctx,
                "|#P{any::Undeployed.limits}#", "risk::On")).getMessage());
        assertEquals("the query reads the dataset desk::Trades.TRADE: the deployment risk::On does not load it. What another team's"
                + " deployment loads is read through that team's data product, #P{product.accessPoint}#", assertThrows(
                        MappingResolutionException.class, () -> sql(ctx, "|#I{desk::Trades.TRADE}#", "risk::On")).getMessage());
        // its live tables are what a live target holds: no view of another's is there
        String live = assertThrows(MappingResolutionException.class, () -> sql(ctx, "|#P{desk::Book.trades}#", "risk::InATab"))
                .getMessage();
        assertTrue(live.startsWith("the query reads the dataset desk::Trades.TRADE: the deployment risk::InATab does not load it"), live);
    }

    /** What stands behind it is not this deployment's to land, however it is reached. Two teams that read each other's
     *  products are not run round. */
    @Test
    void nothingBehindItIsLandedHere() {
        ModelContext ctx = model(FILE, FILE);
        for (String each : List.of("risk::On", "desk::On", "risk::Keeps", "risk::Asks")) {
            assertEquals(List.of(), DeploymentPlanner.validate(ctx, each), each);
        }
        assertEquals(Set.of(new DataProducts.Dataset("risk::Limits", "LIMITED")), DeploymentPlanner.landed(ctx, "risk::On").datasets());
        assertEquals(Set.of(), DeploymentPlanner.landed(ctx, "risk::Asks").datasets());
        assertEquals(List.of(), Compiler.compileFailures(text(FILE, FILE), com.legend.compiler.spec.edition.Edition.LITE));
    }

    /** Two products that read each other through classes, each team's planned by itself, are refused by their names, asked and
     *  deployed, wherever that is and whatever else would be refused of them. */
    @Test
    void aCircleThroughClassesIsRefusedByName() {
        for (String database : List.of(FILE, SERVER)) {
            String classes = text(database, database).replace("limits: LH(|#I{risk::Limits.LIMITED}#->latest())",
                    "limits: LH(|desk::Trade.all()->project(~[ID: t|$t.id, MOST: t|$t.id])->withMapping(desk::Map))");
            String past = "risk::Limit.all(%2026-01-01)->project(~[ID: l|$l.id, QTY: l|$l.id])->withMapping(risk::Map)";
            for (String each : List.of(
                    classes.replace(TRADES, "trades: LH(|" + past.replace("%2026-01-01", "") + ")"),
                    classes.replace(TRADES, "trades: LH(|" + past.replace("%2026-01-01", "%latest") + ")").transform(
                            AnotherTeamsProductTest::dated),
                    classes.replace(TRADES, "trades: LH(|" + past + ")").transform(AnotherTeamsProductTest::dated),
                    classes.replace(TRADES, "trades: LH(|#P{risk::Product.limits}#->rename(~MOST, ~QTY)->concatenate(" + past + "))")
                            .transform(AnotherTeamsProductTest::dated))) {
                ModelContext ctx = Compiler.compileModel(each);
                for (String on : List.of("desk::On", "risk::On", "risk::Asks")) {
                    round(() -> sql(ctx, "|#P{desk::Book.trades}#", on));
                    round(() -> sql(ctx, "|#P{risk::Product.limits}#", on));
                }
                round(() -> AccessPointPlanner.deploy(ctx, "desk::On"));
                round(() -> AccessPointPlanner.deploy(ctx, "risk::On"));
            }
        }
    }

    /** {@code model}, RISK's class one of processing dates. */
    private static String dated(String model) {
        assertTrue(model.contains(" risk::Limit { id"), model);
        return model.replace(" risk::Limit { id", " <<temporal.processingtemporal>> risk::Limit { id");
    }

    private static final String TRADES = "trades: LH(|#I{desk::Trades.TRADE}#->latest())";

    private static void round(org.junit.jupiter.api.function.Executable asked) {
        String said = String.valueOf(assertThrows(RuntimeException.class, asked).getMessage());
        assertTrue(said.contains(" reads itself (") && said.contains("desk::Book.trades -> ") && said.contains("risk::Product.limits -> "),
                said);
    }

    /** A product over it is deployed over what its own team deployed, once that is there and may be read. */
    @Test
    void aProductOverItStandsOnWhatIsDeployed() {
        for (String database : List.of(FILE, SERVER, ACCOUNT)) {
            List<String> sent = statements(AccessPointPlanner.deploy(model(database.replace("%s", "R"), database.replace("%s", "R")), "risk::On"));
            String view = sent.stream().filter(s -> s.contains("CREATE OR REPLACE VIEW") && s.toLowerCase(Locale.ROOT).replace("\"", "").contains(
                    "risk__product.theirs ")).findFirst().orElseThrow().toLowerCase(Locale.ROOT).replace("\"", "");
            assertTrue(view.contains("from desk__book.trades as") && !view.contains("lake_out_id"), view);
            assertTrue(sent.stream().filter(s -> s.toLowerCase(Locale.ROOT).replace("\"", "").contains(
                    "from desk__book.trades_refreshed as")).findFirst().orElseThrow().startsWith("SELECT"), sent.toString());
        }
    }

    /** However it is read: a state view names those of the teams before it in turn, so each that named one twice would make
     *  what a chain of teams costs double with every team. */
    @Test
    void aStateViewReadsEachOtherTeamsOnce() {
        for (String database : List.of(FILE, SERVER, ACCOUNT)) {
            String its = text(database.replace("%s", "R"), database.replace("%s", "R")).replace("deploys: [ risk::Limits, risk::Product ]",
                    "deploys: [ risk::Limits, risk::Views, risk::Product ]").replace("theirs: LH(|#P{desk::Book.trades}#->select(~[ID]))",
                            "theirs: LH(|#P{desk::Book.trades}#->select(~[ID])->concatenate(#P{desk::Book.above(5)}#->select(~[ID]))"
                                    + "->concatenate(#I{risk::Views.KEPT}#->latest()->select(~[ID])))");
            String view = statements(AccessPointPlanner.deploy(Compiler.compileModel(its), "risk::On")).stream().map(s -> s.toLowerCase(
                    Locale.ROOT).replace("\"", "")).filter(s -> s.contains("create or replace view risk__product.theirs_refreshed "))
                    .findFirst().orElseThrow();
            for (String other : List.of("trades", "above")) {
                // Postgres is sent the same text twice, the second for where the first may not take the place of what is there
                int texts = database.equals(SERVER) ? 2 : 1;
                assertEquals(1 + texts, view.split("desk__book." + other + "_refreshed ", -1).length, other + " in " + view);
            }
        }
    }

    /** Rows kept of it are staged by the statement that asks which state of it they are of. */
    @Test
    void whatIsKeptOfItSaysWhichStateItIsOf() {
        for (String database : List.of(FILE, SERVER, ACCOUNT)) {
            List<String> sent = statements(HistoryPlanner.refresh(model(database.replace("%s", "R"), database.replace("%s", "R")), "risk::Keeps", "risk::Views", Set.of()));
            String staged = sent.stream().map(s -> s.toLowerCase(Locale.ROOT).replace("\"", "")).filter(s -> s.contains(
                    "from desk__book.trades as") && s.contains("create")).findFirst().orElseThrow();
            assertTrue(staged.contains("from desk__book.trades_refreshed as") && staged.contains("__number_1"), staged);
        }
    }

    /** A view over it is worked out after the team's own views are landed and their batch recorded, on every database: what its
     *  team has deployed since may stand on one of them. */
    @Test
    void aViewOverItFollowsTheTeamsOwnViewsAndTheirRecord() {
        for (String database : List.of(FILE, SERVER, ACCOUNT)) {
            ModelContext ctx = Compiler.compileModel(text(database.replace("%s", "R"), database.replace("%s", "R")).replace(
                    "  CLASSED(", "  OWN( |#I{risk::Limits.LIMITED}#->latest()->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned;\n"
                            + "  LAST( |#I{risk::Limits.LIMITED}#->latest()->select(~[MOST])->distinct() ) pk=[ MOST ]"
                            + " writeMode=BatchMilestoned;\n  CLASSED(").replace("deploys: [ risk::Views ]",
                                    "deploys: [ risk::Limits, risk::Views ]"));
            String sent = String.join(" ;; ", statements(HistoryPlanner.refresh(ctx, "risk::Keeps", "risk::Views", Set.of())))
                    .toLowerCase(Locale.ROOT).replace("\"", "").replace("''", "'");
            int reads = sent.indexOf(" as __number_1");
            for (String own : List.of("own", "last")) {
                int landed = sent.indexOf("insert into " + own + " (");
                int recorded = sent.indexOf("select '" + own + "' as table_name");
                assertTrue(landed >= 0 && recorded >= 0 && Math.max(landed, recorded) < reads, own + " at " + landed + ", " + recorded
                        + ", " + reads + ": " + sent);
            }
        }
    }

    @Test
    void whoeverDeploysOrRefreshesOverItIsSentToItsOwnersListOfRights() {
        ModelContext ctx = Compiler.compileModel(text(SERVER, SERVER).replace("risk::Keeps { deploys: [ risk::Views ]",
                "risk::Keeps { deploys: [ risk::Limits, risk::Views ]"));
        String note = "It reads the data product desk::Book, which another deployment makes, desk::On: it needs the list of whoever"
                + " reads that product too, among the rights of desk::On, from whoever gives those";
        Map<String, List<String>> noted = NeededRights.of(ctx, "risk::Keeps").accounts().stream().collect(Collectors.toMap(
                NeededRights.Account::does, a -> a.notes().stream().filter(n -> n.startsWith("It reads the data product")).toList()));
        assertEquals(Map.of("gives rights on risk::Keeps", List.of(), "deploys risk::Keeps", List.of(note), "loads risk::Limits",
                List.of(), "refreshes risk::Views", List.of(note)), noted);
        // and that list has what is read of it: its rows, and which state they are in
        List<String> owners = NeededRights.of(ctx, "desk::On").accounts().stream().filter(a -> a.does().equals("reads desk::Book"))
                .flatMap(a -> a.rights().stream()).map(com.legend.sql.dialect.AccountRights.Right::statement).toList();
        for (String view : List.of("desk__book.trades ", "desk__book.trades_refreshed ")) {
            assertTrue(owners.stream().anyMatch(r -> r.contains(view)), view + owners);
        }
    }

    @Test
    void whatWouldBeOtherRowsEachTimeIsNotKept() {
        for (Map.Entry<String, String> asks : Map.of("now()", "reads the clock", "meta::pure::functions::runtime::currentUserId()",
                "asks who is querying").entrySet()) {
            String its = text(FILE, FILE).replace("trades: LH(|#I{desk::Trades.TRADE}#->latest())",
                    "trades: LH(|#P{desk::Book.asks}#->select(~[ID, QTY])), asks: LH(|#I{desk::Trades.TRADE}#->latest()->extend(~A: t|"
                            + asks.getKey() + "))");
            String kept = its.replace("KEPT( |#P{desk::Book.trades}#->select(~[ID, QTY]) )",
                    "KEPT( |#P{desk::Book.asks}#->select(~[ID, QTY]) )");
            String said = assertThrows(IllegalArgumentException.class, () -> HistoryPlanner.refresh(Compiler.compileModel(kept),
                    "risk::Keeps", "risk::Views", Set.of())).getMessage();
            assertTrue(said.startsWith("the view risk::Views.KEPT reads desk::Book.asks of another team, and that access point's"
                    + " function " + asks.getValue()), said);
            assertTrue(Compiler.compileFailures(kept, com.legend.compiler.spec.edition.Edition.LITE).toString().contains(
                    "reads desk::Book.asks of another team"));
        }
    }

    /** A view over a product that reads the view, through as many teams as there are, would be behind for ever: told by the
     *  functions' types, or, through a class, as its refresh is planned. */
    @Test
    void aCircleThroughAnotherTeamIsRefused() {
        String deploys = text(FILE, FILE).replace("deploys: [ risk::Limits, risk::Product ]",
                "deploys: [ risk::Limits, risk::Views, risk::Product ]");
        String round = deploys.replace("theirs: LH(|#P{desk::Book.trades}#->select(~[ID]))",
                "theirs: LH(|#I{risk::Views.KEPT}#->latest()->select(~[ID, QTY]))").replace(
                        "trades: LH(|#I{desk::Trades.TRADE}#->latest())", "trades: LH(|#P{risk::Product.theirs}#)");
        assertTrue(circle(round).endsWith("the access point desk::Book.trades reads itself (desk::Book.trades -> risk::Product.theirs"
                + " -> risk::Views.KEPT -> desk::Book.trades): an access point's function cannot read its own access point"), circle(round));
        String classed = deploys.replace("limits: LH(|#I{risk::Limits.LIMITED}#->latest())",
                "limits: LH(|#I{risk::Views.KEPT}#->latest())").replace("trades: LH(|#I{desk::Trades.TRADE}#->latest())",
                        "trades: LH(|risk::Limit.all()->project(~[ID: l|$l.id, QTY: l|$l.id])->withMapping(risk::Map))");
        assertEquals("the view risk::Views.KEPT reads itself (risk::Views.KEPT -> desk::Book.trades -> risk::Product.limits ->"
                + " risk::Views.KEPT): a view's function cannot read its own view", circle(classed));
    }

    private static String circle(String model) {
        return String.valueOf(assertThrows(RuntimeException.class, () -> HistoryPlanner.refresh(Compiler.compileModel(model),
                "risk::On", "risk::Views", Set.of())).getMessage());
    }

    private static List<String> statements(ExecutionPlan plan) {
        return ((ExecutionPlan.Sequence) plan.root()).all().stream().map(step -> switch (step) {
            case ExecutionPlan.Effect e -> e.sql().statement();
            case ExecutionPlan.Check c -> c.sql().statement();
            case ExecutionPlan.TdsResult r -> r.sql().statement();
            case ExecutionPlan.Update u -> u.sql().statement();
            case ExecutionPlan.Keyed k -> throw new IllegalStateException("a deployment reads no keys");
            case ExecutionPlan.Load l -> "a load";
            case ExecutionPlan.Constant c -> throw new IllegalStateException("a deployment answers what the database holds");
            case ExecutionPlan.Sequence s -> throw new IllegalStateException("a sequence inside a sequence");
        }).toList();
    }

    /** It is listed on each deployment that reads it, as a query is planned. */
    @Test
    void itIsListedWhereItIsRead() {
        ModelContext ctx = model(FILE, FILE);
        for (DeploymentPlanner.Table t : DeploymentPlanner.tables(ctx)) {
            if (t.name().equals("trades")) {
                assertEquals(List.of("desk::On", "risk::On", "risk::Keeps", "risk::Asks"), t.on(), t.toString());
            } else if (t.of().equals("any::Undeployed")) {
                assertEquals(List.of("risk::InATab"), t.on(), t.toString());
            } else if (t.name().equals("TRADE")) {
                assertEquals(List.of("desk::On"), t.on(), t.toString());
            }
        }
    }
}
