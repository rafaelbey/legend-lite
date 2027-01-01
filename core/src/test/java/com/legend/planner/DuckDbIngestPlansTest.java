// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.exec.Sessions;
import com.legend.executionplan.DatabaseType;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlanJson;
import com.legend.model.ConnectionDefinition;
import com.legend.sql.dialect.DuckDb;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AN INGEST'S PLANS, ON DUCKDB (docs/DESK_DATA_ROADMAP_2026_10_29.md C0, the user's go of 2026-11-14): a dataset's
 * landing planned once from its declaration -- the table made empty as declared, each batch put in by the dataset's
 * write mode from the relation the host attaches by name, its retention kept by arrival at a tenth of it -- each a
 * HOST_SESSION load that survives its JSON and runs on DuckDB as planned. A time retention, a partition that is no part
 * of its dataset's key, a table no ingest makes, a table no Database declares, are refused by name.
 */
class DuckDbIngestPlansTest {

    private static final String MODEL = """
            ###Lakehouse
            Ingest t::Feed Delta<JSON>
            [
              PRINTS( SYMBOL: Varchar(8), SEQ: BigInt[1], PRICE: Double ) pk=[ SEQ ] writeMode=AppendOnly retention=LastRows(20);
              QUOTES( SYMBOL: Varchar(8)[1], BID: Double ) pk=[ SYMBOL ] writeMode=BatchMilestoned;
            ]
            Ingest t::Masters Delta<JSON> deleteIndicator=DeleteIndicator(deleteField='GONE', deleteValues=['true'])
            [
              NAMES( ID: Varchar(8)[1], NAME: Varchar(20), GONE: Boolean ) pk=[ ID ] writeMode=BatchMilestoned;
            ]
            Ingest t::StartOfDay Snapshot<CSV(parseHeader=true, quoteCharacter='"')>
            [
              HELD( ID: Varchar(8)[1], QTY: Double ) pk=[ ID ] writeMode=BatchMilestoned;
              MARKS( ID: Varchar(8)[1], PX: Double ) pk=[ ID ] writeMode=AppendOnly;
            ]

            ###Relational
            Database t::DB
            (
              include Ingest t::Feed
              include Ingest t::Masters
              include Ingest t::StartOfDay
              Table OWN (ID INTEGER PRIMARY KEY)
            )
            """;

    private static IngestPlanner.Plans plans(String model, String table) {
        return IngestPlanner.plans(new DuckDb(), DatabaseType.DuckDB,
                new LoadPlanner.DeclaredTable(com.legend.Compiler.compileModel(model), "t::DB", "default", table), "batch");
    }

    private static ExecutionPlan.Load load(ExecutionPlan plan) {
        assertEquals(plan, PlanJson.read(PlanJson.write(plan)), "the plan survives its JSON");
        ExecutionPlan.Load load = (ExecutionPlan.Load) plan.root();
        assertEquals(ExecutionPlan.Load.Cadence.HOST_SESSION, load.cadence());
        return load;
    }

    /** The plan's load run on {@code st}, as a host runs it: each statement as it is, an attach the host's -- here the
     *  test's: {@code held}'s rows made the relation the plan names. */
    private static void run(Fixture st, ExecutionPlan plan, String held) throws Exception {
        ExecutionPlan.Load load = load(plan);
        for (ExecutionPlan.LoadStep step : load.steps()) {
            switch (step) {
                case ExecutionPlan.LoadStep.Statement s -> st.execute(s.sql());
                case ExecutionPlan.LoadStep.Statements s -> {
                    for (var sql : load.plannedStatements(s)) {
                        st.execute(sql.text());
                    }
                }
                case ExecutionPlan.LoadStep.Attach a -> {
                    assertEquals("batch", a.held());
                    assertEquals(ExecutionPlan.Reach.DATABASE, a.reach());
                    st.execute("CREATE TABLE \"" + a.as() + "\" AS " + held);
                }
                default -> throw new AssertionError("an ingest's plan holds statements and its attach: " + step);
            }
        }
    }

    private static List<String> rows(Fixture st, String sql) {
        List<String> out = new ArrayList<>();
        for (List<Object> row : st.rows(sql)) {
            out.add(String.valueOf(row.get(0)));
        }
        return out;
    }

    @Test
    void anAppendedDatasetIsMadeLandedAndKeptByArrival() throws Exception {
        IngestPlanner.Plans p = plans(MODEL, "PRINTS");
        assertEquals(2L, p.keepEvery(), "kept when a tenth of its retention has arrived");
        assertTrue(load(p.land()).steps().stream().anyMatch(s -> s instanceof ExecutionPlan.LoadStep.Attach a
                && a.as().equals("__land_PRINTS")), "the batch is attached as the planner's relation");
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            run(st, p.make(), null);
            assertEquals(List.of("0"), rows(st, "SELECT count(*) FROM PRINTS"), "made empty");
            assertEquals(List.of("SYMBOL VARCHAR", "SEQ BIGINT", "PRICE DOUBLE"), rows(st, "SELECT column_name || ' ' "
                    + "|| data_type FROM information_schema.columns WHERE table_name = 'PRINTS' ORDER BY ordinal_position"));
            // the batch's columns in another order: put in by name
            for (int batch = 0; batch < 3; batch++) {
                run(st, p.land(), "SELECT 100.0 + " + (batch * 10) + " + i AS PRICE, 'AAPL' AS SYMBOL, "
                        + (batch * 10) + " + i AS SEQ FROM range(10) t(i)");
            }
            assertEquals(List.of("30"), rows(st, "SELECT count(*) FROM PRINTS"));
            assertEquals(List.of("0"), rows(st, "SELECT count(*) FROM information_schema.tables WHERE table_name = "
                    + "'__land_PRINTS'"), "the attached relation dropped after it lands");
            run(st, p.keep(), null);
            assertEquals(List.of("10 29 20"), rows(st, "SELECT min(SEQ) || ' ' || max(SEQ) || ' ' || count(*) FROM PRINTS"),
                    "the latest 20 by arrival kept");
            assertEquals(List.of("110.0"), rows(st, "SELECT PRICE FROM PRINTS WHERE SEQ = 10"));
            // arrival, not value: a batch whose sequence falls as it arrives, and the latest 20 to arrive are kept
            run(st, p.land(), "SELECT 0.0 AS PRICE, 'MSFT' AS SYMBOL, -1 - i AS SEQ FROM range(25) t(i)");
            run(st, p.keep(), null);
            assertEquals(List.of("-25 -6 20"), rows(st, "SELECT min(SEQ) || ' ' || max(SEQ) || ' ' || count(*) FROM PRINTS"));
            // a table holding fewer than its retention loses none
            run(st, p.keep(), null);
            assertEquals(List.of("20"), rows(st, "SELECT count(*) FROM PRINTS"));
        }
    }

    /** A batch milestoned dataset kept current (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5): each key's last row of a
     *  batch its version, its milestoning columns the database's -- its batch the table's next, the open batch id, a
     *  64-character digest -- and no retention. */
    @Test
    void aMilestonedDatasetKeepsEachKeysCurrentVersionAndNoRetention() throws Exception {
        IngestPlanner.Plans p = plans(MODEL, "QUOTES");
        assertNull(p.keep());
        assertNull(p.keepEvery());
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            run(st, p.make(), null);
            run(st, p.land(), "SELECT * FROM (VALUES ('AAPL', 1.0), ('MSFT', 10.0), ('AAPL', 3.0)) t(SYMBOL, BID)");
            run(st, p.land(), "SELECT * FROM (VALUES ('MSFT', 12.0)) t(SYMBOL, BID)");
            assertEquals(List.of("AAPL 3.0 1 999999999 64", "MSFT 12.0 2 999999999 64"), rows(st, "SELECT SYMBOL || ' '"
                    + " || BID || ' ' || LAKE_IN_ID || ' ' || LAKE_OUT_ID || ' ' || length(LAKE_DIGEST) FROM QUOTES"
                    + " ORDER BY SYMBOL"));
        }
    }

    /** The ingest's delete indicator: a key's last row it marks removes the key; an unmarked one is its version. */
    @Test
    void aDeleteIndicatorsRowRemovesItsKey() throws Exception {
        IngestPlanner.Plans p = plans(MODEL, "NAMES");
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            run(st, p.make(), null);
            run(st, p.land(), "SELECT * FROM (VALUES ('A', 'Apple', false), ('B', 'Bank', false), ('C', 'Corp', false))"
                    + " t(ID, NAME, GONE)");
            run(st, p.land(), "SELECT * FROM (VALUES ('A', 'Apple Inc', false), ('B', NULL, true), ('Z', NULL, true),"
                    + " ('C', NULL, true), ('C', 'Corp 2', NULL)) t(ID, NAME, GONE)");
            assertEquals(List.of("A Apple Inc 2", "C Corp 2 2"), rows(st, "SELECT ID || ' ' || NAME || ' ' || LAKE_IN_ID"
                    + " FROM NAMES ORDER BY ID"));
        }
    }

    /** A snapshot is the whole set each time (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5, "the whole table replaced"): a
     *  key the next snapshot does not hold is gone and every row is the latest batch's, the batch still the table's
     *  next; an appended table holds the latest snapshot alone; an empty snapshot empties both. A delta's batch, the
     *  tests above, is the changes: a key it does not name stays. */
    @Test
    void aSnapshotReplacesTheWholeSet() throws Exception {
        IngestPlanner.Plans held = plans(MODEL, "HELD");
        IngestPlanner.Plans marks = plans(MODEL, "MARKS");
        String keyed = "SELECT ID || ' ' || QTY || ' ' || LAKE_IN_ID || ' ' || LAKE_OUT_ID FROM HELD ORDER BY ID";
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            run(st, held.make(), null);
            run(st, held.land(), "SELECT * FROM (VALUES ('A', 1.0), ('B', 2.0), ('C', 3.0)) t(ID, QTY)");
            assertEquals(List.of("A 1.0 1 999999999", "B 2.0 1 999999999", "C 3.0 1 999999999"), rows(st, keyed));
            run(st, held.land(), "SELECT * FROM (VALUES ('A', 1.5), ('C', 3.0), ('D', 4.0)) t(ID, QTY)");
            assertEquals(List.of("A 1.5 2 999999999", "C 3.0 2 999999999", "D 4.0 2 999999999"), rows(st, keyed),
                    "B, which the second snapshot does not hold, is gone; C, unchanged, is the second batch's too");
            run(st, held.land(), "SELECT * FROM (VALUES ('A', 1.5)) t(ID, QTY) WHERE false");
            assertEquals(List.of("0"), rows(st, "SELECT count(*) FROM HELD"), "an empty snapshot holds no key");

            run(st, marks.make(), null);
            run(st, marks.land(), "SELECT * FROM (VALUES ('A', 10.0), ('B', 20.0), ('C', 30.0)) t(ID, PX)");
            run(st, marks.land(), "SELECT * FROM (VALUES ('A', 11.0), ('D', 40.0)) t(ID, PX)");
            assertEquals(List.of("A 11.0", "D 40.0"), rows(st, "SELECT ID || ' ' || PX FROM MARKS ORDER BY ID"),
                    "the latest snapshot alone, never appended to the one before");
            run(st, marks.land(), "SELECT * FROM (VALUES ('A', 11.0)) t(ID, PX) WHERE false");
            assertEquals(List.of("0"), rows(st, "SELECT count(*) FROM MARKS"));
        }
    }

    private static final String VIEWS = """
            ###Relational
            Database t::Topics
            (
              Table "tp.trades.v1" (ID VARCHAR(20) PRIMARY KEY, DESK VARCHAR(8), QTY BIGINT, D DECIMAL(30, 20))
            )

            ###Lakehouse
            Ingest t::Seen Delta<JSON>
            [
              TRADES( |#>{t::Topics."tp.trades.v1"}# ) pk=[ ID ] writeMode=AppendOnly;
              BIG( |#I{t::Seen.TRADES}#->filter(r|$r.QTY > 100)->select(~[ID, DESK, QTY]) ) writeMode=AppendOnly;
            ]
            Ingest t::Views
            [
              BY_DESK( |#I{t::Seen.TRADES}#->groupBy(~[DESK], ~[QTY: x | $x.QTY : y | $y->sum()]) ) pk=[ DESK ]
                writeMode=BatchMilestoned;
              BUSY( |#I{t::Views.BY_DESK}#->filter(r|$r.QTY > 150)->select(~[DESK, QTY]) ) writeMode=AppendOnly;
              PLACES( |#I{t::Seen.TRADES}#->groupBy(~[DESK], ~[D: x | $x.D : y | $y->sum()])->rename(~DESK, ~ID)
                ->concatenate(#I{t::Seen.TRADES}#->select(~[ID, D])) ) writeMode=AppendOnly;
            ]
            Ingest t::Late
            [
              LATE( |#I{t::Seen.TRADES|incoming}#->select(~[ID, QTY]) ) writeMode=AppendOnly;
            ]
            Deployment t::D
            {
              deploys: [ t::Seen, t::Views ]; sources: [ t::World: [ t::Topics ] ];
              live: t::InTab keep [ appended: LastRows(500) ];
            }
            Deployment t::WithLate
            {
              deploys: [ t::Seen, t::Late ]; sources: [ t::World: [ t::Topics ] ];
              live: t::InTab keep [ appended: LastRows(500) ];
            }

            ###Relational
            Database t::DB
            (
              include Ingest t::Seen
              include Ingest t::Views
              include Ingest t::Late
            )

            ###Connection
            RelationalDatabaseConnection t::InTab { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
            RelationalDatabaseConnection t::World
            {
              store: t::Topics; type: Simulated; specification: Simulated { world: 'market'; }; auth: Test;
            }
            """;

    /** A function that reads a class, for a view to call. */
    private static final String CLASSED = """
            ###Pure
            Class t::Trade { id: String[1]; }
            function t::ids(): meta::pure::metamodel::relation::Relation<(ID: String[1])>[1]
            {
              t::Trade.all()->project(~[ID: x|$x.id])->from(t::M, t::RT)
            }

            ###Mapping
            Mapping t::M ( *t::Trade: Relational { ~mainTable [t::DB]TRADES id: [t::DB]TRADES.ID } )

            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ c: t::InTab ] ]; }
            """;

    private static IngestPlanner.Plans viewPlans(com.legend.compiler.element.ModelContext ctx, String table) {
        return viewPlans(ctx, table, "t::D");
    }

    private static IngestPlanner.Plans viewPlans(com.legend.compiler.element.ModelContext ctx, String table,
            String deployment) {
        return IngestPlanner.plans(new DuckDb(), DatabaseType.DuckDB, new LoadPlanner.DeclaredTable(ctx, "t::DB", "default",
                table), "batch", deployment);
    }

    /** A view's land plan run on {@code st}, as a host runs a plan of writes: each statement as it is, in one
     *  transaction. */
    private static void land(Fixture st, ExecutionPlan plan) {
        assertEquals(plan, PlanJson.read(PlanJson.write(plan)), "the plan survives its JSON");
        st.execute("BEGIN");
        try {
            for (ExecutionPlan.Node step : ((ExecutionPlan.Sequence) plan.root()).steps()) {
                st.execute(switch (step) {
                    case ExecutionPlan.Update u -> u.sql().statement();
                    case ExecutionPlan.Effect e -> e.sql().statement();
                    default -> throw new AssertionError("a view's land plan holds its writes: " + step);
                });
            }
        } catch (RuntimeException e) {
            st.execute("ROLLBACK");
            throw e;
        }
        st.execute("COMMIT");
    }

    /** A materialized view on a live target is a real table of its function's rows
     *  (docs/designs/2026-12-24-materialized-views-and-availability.md, "The tab and Deephaven"): its land plan attaches
     *  no batch and puts in what its function answers now, the whole set each time, a view kept by key its current rows;
     *  the plans say what it reads, so a host lands it after each change to one of those, a view after the views it
     *  reads. A value its table would change refuses the run, which leaves the view as it was. */
    @Test
    void aViewsRowsAreItsFunctionsTheWholeSetEachTime() throws Exception {
        com.legend.compiler.element.ModelContext ctx = com.legend.Compiler.compileModel(VIEWS);
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::D"));
        IngestPlanner.Plans trades = viewPlans(ctx, "TRADES");
        IngestPlanner.Plans big = viewPlans(ctx, "BIG");
        IngestPlanner.Plans byDesk = viewPlans(ctx, "BY_DESK");
        IngestPlanner.Plans busy = viewPlans(ctx, "BUSY");
        assertNull(trades.reads(), "a dataset is no view");
        assertEquals(List.of("TRADES"), big.reads());
        assertEquals(List.of("TRADES"), byDesk.reads());
        assertEquals(List.of("BY_DESK"), busy.reads());
        assertNull(big.keep(), "a view's rows are its function's: nothing is kept by arrival");
        String keyed = "SELECT DESK || ' ' || QTY || ' ' || LAKE_OUT_ID FROM BY_DESK ORDER BY DESK";
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            for (IngestPlanner.Plans p : List.of(trades, big, byDesk, busy)) {
                run(st, p.make(), null);
            }
            // before any batch a view holds what its function answers of no rows
            for (IngestPlanner.Plans p : List.of(big, byDesk, busy)) {
                land(st, p.land());
            }
            assertEquals(List.of("0"), rows(st, "SELECT count(*) FROM BIG"));
            run(st, trades.land(), "SELECT * FROM (VALUES ('a', 'x', 120, 1.5), ('b', 'x', 40, 2.5), ('c', 'y', 90, 0.5)) t(ID, DESK, QTY, D)");
            for (IngestPlanner.Plans p : List.of(big, byDesk, busy)) {
                land(st, p.land());
            }
            assertEquals(List.of("a x 120"), rows(st, "SELECT ID || ' ' || DESK || ' ' || QTY FROM BIG ORDER BY ID"));
            assertEquals(List.of("x 160 999999999", "y 90 999999999"), rows(st, keyed));
            assertEquals(List.of("x 160"), rows(st, "SELECT DESK || ' ' || QTY FROM BUSY ORDER BY DESK"));
            // one more batch: each view is its function's rows again, never added to what it held
            run(st, trades.land(), "SELECT * FROM (VALUES ('d', 'y', 200, 1.5), ('e', 'z', 10, 1.5)) t(ID, DESK, QTY, D)");
            for (IngestPlanner.Plans p : List.of(big, byDesk, busy)) {
                land(st, p.land());
            }
            assertEquals(List.of("a x 120", "d y 200"), rows(st, "SELECT ID || ' ' || DESK || ' ' || QTY FROM BIG ORDER BY ID"));
            assertEquals(List.of("x 160 999999999", "y 290 999999999", "z 10 999999999"), rows(st, keyed));
            assertEquals(List.of("x 160", "y 290"), rows(st, "SELECT DESK || ' ' || QTY FROM BUSY ORDER BY DESK"));
            // a view landed before the view it reads holds that one's rows as they were: a host lands it after
            run(st, trades.land(), "SELECT * FROM (VALUES ('f', 'z', 500, 1.5)) t(ID, DESK, QTY, D)");
            land(st, busy.land());
            assertEquals(List.of("x 160", "y 290"), rows(st, "SELECT DESK || ' ' || QTY FROM BUSY ORDER BY DESK"));
            land(st, byDesk.land());
            land(st, busy.land());
            assertEquals(List.of("x 160", "y 290", "z 510"), rows(st, "SELECT DESK || ' ' || QTY FROM BUSY ORDER BY DESK"));
            // a row of more places than the totals before it: the view's column has them
            IngestPlanner.Plans places = viewPlans(ctx, "PLACES");
            run(st, places.make(), null);
            land(st, places.land());
            List<String> before = rows(st, "SELECT ID || ' ' || D FROM PLACES ORDER BY ID");
            assertEquals(9, before.size());
            run(st, trades.land(), "SELECT 'g' AS ID, 'z' AS DESK, 6 AS QTY, CAST('1.12345678901234567891' AS DECIMAL(30, 20))"
                    + " AS D");
            land(st, places.land());
            List<String> after = rows(st, "SELECT ID || ' ' || D FROM PLACES ORDER BY ID");
            assertEquals(before.size() + 1, after.size());
            assertTrue(after.contains("g 1.12345678901234567891"), after.toString());
        }
        // the batches a view has not read yet are a history target's: a live one keeps none. That is said of the view
        // and of nothing else its deployment lands: by its plans, by the list of tables and by a query that reads it
        String late = "the view t::Late.LATE reads the batches it has not read yet (|incoming): a live target keeps no"
                + " batches, so an incremental view is for a history target";
        assertTrue(assertThrows(IllegalArgumentException.class, () -> viewPlans(ctx, "LATE", "t::WithLate")).getMessage()
                .contains(late));
        assertEquals(List.of(), DeploymentPlanner.validate(ctx, "t::WithLate"));
        List<DeploymentPlanner.Table> listed = DeploymentPlanner.tables(ctx);
        DeploymentPlanner.Table unlanded = listed.stream().filter(t -> t.name().equals("LATE")).findFirst().orElseThrow();
        assertEquals(List.of(), unlanded.on());
        assertEquals("the deployment t::WithLate's live target cannot land it: " + late, unlanded.why());
        assertEquals(List.of("t::D", "t::WithLate"), listed.stream().filter(t -> t.name().equals("TRADES")).findFirst()
                .orElseThrow().on());
        assertTrue(String.valueOf(assertThrows(RuntimeException.class, () -> com.legend.Compiler.query(ctx,
                "|#I{t::Late.LATE}#").executionPlan("t::WithLate")).getMessage()).contains("the query reads the materialized"
                        + " view t::Late.LATE, which its live target cannot land (" + late + ")"));
        // a view is computed once and kept: its function asks for no clock, no reader and no value drawn afresh, as on
        // a history target
        List<List<String>> asks = List.of(
                List.of("$r.ID == currentUserId()", "asks who is querying"),
                List.of("now() > %2020-01-01T00:00:00", "reads the clock (its statement asks the database for the time)"),
                List.of("today() > %2020-01-01", "reads the clock (its statement asks the database for today's date)"),
                List.of("random() > 0.5", "draws a value afresh at each run (a random number, a new identifier)"),
                List.of("$r.ID != generateGuid()", "draws a value afresh at each run (a random number, a new identifier)"));
        for (List<String> asked : asks) {
            com.legend.compiler.element.ModelContext asking = com.legend.Compiler.compileModel(VIEWS.replace(
                    "|#I{t::Seen.TRADES|incoming}#->select(~[ID, QTY])",
                    "|#I{t::Seen.TRADES}#->filter(r | " + asked.get(0) + ")->select(~[ID, QTY])"));
            String refused = "the view t::Late.LATE's function " + asked.get(1) + ": a view's rows are computed once"
                    + " and kept, and the whole set put in again would be other rows";
            assertTrue(assertThrows(IllegalArgumentException.class, () -> viewPlans(asking, "LATE", "t::WithLate"))
                    .getMessage().contains(refused), asked.get(0));
            assertEquals("the deployment t::WithLate's live target cannot land it: " + refused, DeploymentPlanner.tables(
                    asking).stream().filter(t -> t.name().equals("LATE")).findFirst().orElseThrow().why(), asked.get(0));
        }
        // a view over a class, here read by a function it calls, is landed after the tables the class is mapped to
        IngestPlanner.Plans classed = viewPlans(com.legend.Compiler.compileModel(VIEWS.replace(
                "|#I{t::Seen.TRADES|incoming}#->select(~[ID, QTY])", "|t::ids()") + CLASSED), "LATE", "t::WithLate");
        assertEquals(List.of("TRADES"), classed.reads());
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            run(st, trades.make(), null);
            run(st, classed.make(), null);
            run(st, trades.land(), "SELECT * FROM (VALUES ('a', 'x', 120, 1.5), ('b', 'x', 40, 2.5)) t(ID, DESK, QTY, D)");
            land(st, classed.land());
            assertEquals(List.of("a", "b"), rows(st, "SELECT ID FROM LATE ORDER BY ID"));
        }
        // and a view's plans are asked for with the deployment its function is planned on
        assertTrue(assertThrows(IllegalArgumentException.class, () -> IngestPlanner.plans(new DuckDb(), DatabaseType.DuckDB,
                new LoadPlanner.DeclaredTable(ctx, "t::DB", "default", "BIG"), "batch")).getMessage().contains(
                        "the view t::Seen.BIG lands its function's rows over what a deployment lands"));
    }

    /** A partitioned dataset's snapshot is the whole set of the partitions it has rows in and says nothing of the
     *  others, an appended one's partition a null too. */
    @Test
    void aPartitionedSnapshotReplacesItsPartitions() throws Exception {
        String model = MODEL.replace("HELD( ID: Varchar(8)[1], QTY: Double ) pk=[ ID ]",
                "HELD( ID: Varchar(8)[1], DAY: StrictDate, QTY: Double ) pk=[ ID, DAY ] ingestPartitionColumns=[ DAY ]")
                .replace("MARKS( ID: Varchar(8)[1], PX: Double ) pk=[ ID ]",
                        "MARKS( ID: Varchar(8)[1], DAY: StrictDate, PX: Double ) pk=[ ID ] ingestPartitionColumns=[ DAY ]");
        IngestPlanner.Plans held = plans(model, "HELD");
        IngestPlanner.Plans marks = plans(model, "MARKS");
        String keyed = "SELECT DAY || ' ' || ID || ' ' || QTY || ' ' || LAKE_IN_ID FROM HELD ORDER BY 1";
        String appended = "SELECT coalesce(CAST(DAY AS VARCHAR), 'none') || ' ' || ID || ' ' || PX FROM MARKS ORDER BY 1";
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            run(st, held.make(), null);
            run(st, held.land(), "SELECT * FROM (VALUES ('A', DATE '2026-12-21', 1.0), ('B', DATE '2026-12-21', 2.0))"
                    + " t(ID, DAY, QTY)");
            run(st, held.land(), "SELECT * FROM (VALUES ('A', DATE '2026-12-22', 3.0)) t(ID, DAY, QTY)");
            assertEquals(List.of("2026-12-21 A 1.0 1", "2026-12-21 B 2.0 1", "2026-12-22 A 3.0 2"), rows(st, keyed));
            run(st, held.land(), "SELECT * FROM (VALUES ('B', DATE '2026-12-21', 4.0)) t(ID, DAY, QTY)");
            assertEquals(List.of("2026-12-21 B 4.0 3", "2026-12-22 A 3.0 2"), rows(st, keyed));
            run(st, held.land(), "SELECT * FROM (VALUES ('B', DATE '2026-12-21', 4.0)) t(ID, DAY, QTY) WHERE false");
            assertEquals(List.of("2026-12-21 B 4.0 3", "2026-12-22 A 3.0 2"), rows(st, keyed), "it has no partition");

            run(st, marks.make(), null);
            run(st, marks.land(), "SELECT * FROM (VALUES ('A', DATE '2026-12-21', 1.0), ('B', NULL, 2.0)) t(ID, DAY, PX)");
            run(st, marks.land(), "SELECT * FROM (VALUES ('C', NULL, 3.0)) t(ID, DAY, PX)");
            assertEquals(List.of("2026-12-21 A 1.0", "none C 3.0"), rows(st, appended));
        }
    }

    /** A query on a deployment, by its name where a runtime's stands: run on its live target's database, over the rows
     *  its ingests' plans landed there. */
    @Test
    void aQueryOnADeploymentReadsTheRowsItLoaded() throws Exception {
        String model = MODEL + """
                ###Connection
                RelationalDatabaseConnection t::InTab { store: t::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                RelationalDatabaseConnection t::World
                {
                  store: t::DB; type: Simulated; specification: Simulated { world: 'market'; }; auth: Test;
                }

                ###Lakehouse
                Deployment t::Morning
                {
                  deploys: [ t::Book ];
                  sources: [ t::World: [ t::StartOfDay ] ];
                  live: t::InTab keep [ appended: all, milestoned: current ];
                }

                ###DataProduct
                DataProduct t::Book
                {
                  accessPoints: [
                    g [
                      above: LH(qty: Float[1]|#>{t::DB.HELD}#->latest()->filter(r|$r.QTY > $qty)->select(~[ID, QTY]))
                    ]
                  ]
                }
                """;
        IngestPlanner.Plans held = IngestPlanner.plans(new DuckDb(), DatabaseType.DuckDB, new LoadPlanner.DeclaredTable(
                com.legend.Compiler.compileModel(model), "t::DB", "default", "HELD"), "batch", "t::Morning");
        try (Sessions.Session c = TestBackends.of(ConnectionDefinition.DatabaseType.DuckDB).openSession();
                Fixture st = Fixture.on(c)) {
            run(st, held.make(), null);
            run(st, held.land(), "SELECT * FROM (VALUES ('A', 1.0), ('B', 2.0), ('C', 3.0)) t(ID, QTY)");
            assertEquals(List.of(List.of("B", 2.0), List.of("C", 3.0)), com.legend.testing.Lean.run(model,
                    "|#P{t::Book.above(1.5)}#->sort(~ID->ascending())", "t::Morning", c).rows());
            assertEquals(List.of(List.of(3L)), com.legend.testing.Lean.run(model, "|#I{t::StartOfDay.HELD}#->size()",
                    "t::Morning", c).rows());
        }
    }

    @Test
    void whatAHostTableCannotLandIsRefusedByName() {
        var time = assertThrows(IllegalArgumentException.class, () -> plans(
                MODEL.replace("retention=LastRows(20)", "retention=Last('PT30S')"), "PRINTS"));
        assertTrue(time.getMessage().contains("keeps Last('PT30S'), which reads when each row arrived"), time.getMessage());
        var parts = assertThrows(IllegalArgumentException.class, () -> plans(MODEL.replace(
                "pk=[ ID ] writeMode=BatchMilestoned;\n  MARKS", "pk=[ ID ] writeMode=BatchMilestoned"
                        + " ingestPartitionColumns=[ QTY ];\n  MARKS"), "HELD"));
        assertTrue(parts.getMessage().contains("the ingest t::StartOfDay's dataset HELD is partitioned by [QTY]"
                + " (ingestPartitionColumns), which its key [ID] does not hold"), parts.getMessage());
        var beside = assertThrows(IllegalArgumentException.class, () -> plans(MODEL.replace(", GONE: Boolean", ""), "NAMES"));
        assertTrue(beside.getMessage().contains("the ingest t::Masters's dataset NAMES has no column 'GONE', the field its"
                + " ingest's delete indicator reads"), beside.getMessage());
        var own = assertThrows(IllegalArgumentException.class, () -> plans(MODEL, "OWN"));
        assertTrue(own.getMessage().contains("is the Database t::DB's own, not an ingest's dataset"), own.getMessage());
        var none = assertThrows(IllegalArgumentException.class, () -> plans(MODEL, "NOPE"));
        assertTrue(none.getMessage().contains("declares no table default.NOPE"), none.getMessage());
    }
}
