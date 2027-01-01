// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.error.LegendCompileException;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A query asked through a data space, {@code ->from(space)}, and where one runs that is given no place
 *  (docs/designs/2026-12-29-teams-use-each-others-models.md, 4): whoever only asks writes nothing. */
class AskedThroughADataSpaceTest {

    private static final String MODEL = """
            ###Lakehouse
            Ingest desk::Trades Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned [ TRADE( ID: BigInt[1], QTY: BigInt ) pk=[ ID ]; ]
            Ingest risk::Limits Snapshot<CSV(parseHeader=true, quoteCharacter='"')> writeMode=BatchMilestoned [ LIMITED( ID: BigInt[1], MOST: BigInt ) pk=[ ID ]; ]
            Deployment desk::On { deploys: [ desk::Trades, desk::Book ]; history: desk::Db; }
            Deployment risk::On { deploys: [ risk::Limits, risk::Product ]; history: risk::Db; }

            ###DataProduct
            DataProduct desk::Book { accessPoints: [ model Model { mapping: desk::Map; } [ ], its [
              trades: LH(|#I{desk::Trades.TRADE}#->latest()),
              above: LH(n: Integer[1]|#I{desk::Trades.TRADE}#->latest()->filter(t|$t.QTY > $n)) ] ] }
            DataProduct risk::Product { accessPoints: [ its [ limits: LH(|#I{risk::Limits.LIMITED}#->latest()) ] ] }
            DataProduct any::Undeployed { accessPoints: [ its [ limits: LH(|#I{risk::Limits.LIMITED}#->latest()) ] ] }

            ###DataSpace
            DataSpace desk::Space
            {
              executionContexts: [
                { name: 'product'; mappingProvider: desk::Book.model; },
                { name: 'tables'; mapping: desk::Held; defaultRuntime: desk::Rt; }
              ];
              defaultExecutionContext: 'product';
            }
            DataSpace desk::NoDefault { executionContexts: [ { name: 'product'; mappingProvider: desk::Book.model; } ]; }

            ###Pure
            Class desk::Trade { id: Integer[1]; }
            Class <<temporal.processingtemporal>> desk::Dated { id: Integer[1]; }
            function desk::rows(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{desk::Book.trades}# }
            function desk::asked(): meta::pure::metamodel::relation::Relation<Any>[1]
            {
              desk::Trade.all()->project(~[ID: t|$t.id])->from(desk::Space)
            }

            ###Mapping
            Mapping desk::Map
            (
              *desk::Trade: Relation { ~func desk::rows():Relation<Any>[1] id: ID }
              *desk::Dated: Relation { ~func desk::rows():Relation<Any>[1] id: ID }
            )
            Mapping desk::Held ( *desk::Trade: Relational { id: [any::DB]HELD.ID } )

            ###Relational
            Database any::DB ( Table HELD ( ID BIGINT PRIMARY KEY ) )

            ###Runtime
            Runtime desk::Rt { mappings: [ desk::Held ]; connections: [ any::DB: [ c: desk::Db ] ]; }

            ###Connection
            RelationalDatabaseConnection desk::Db { store: any::DB; type: DuckDB; specification: DuckDB { path: 'shared.duckdb'; }; auth: Test; }
            RelationalDatabaseConnection risk::Db { store: any::DB; type: DuckDB; specification: DuckDB { path: 'shared.duckdb'; }; auth: Test; }
            """;

    private static final ModelContext CTX = Compiler.compileModel(MODEL);
    private static final String TRADES = "|desk::Trade.all()->project(~[ID: t|$t.id])";

    private static String sql(ModelContext ctx, String query, @com.legend.base.Nullable String place) {
        return Objects.requireNonNull(Compiler.query(ctx, query).plan(place).sql()).replaceAll("\\s+", " ");
    }

    private static void refused(String words, ModelContext ctx, String query) {
        assertEquals(words, assertThrows(LegendCompileException.class, () -> sql(ctx, query, null)).getMessage());
    }

    @Test
    void itsDefaultContextSaysTheMappingAndItsProductThePlace() {
        String through = sql(CTX, TRADES + "->withMapping(desk::Map)", "desk::On");
        assertEquals("SELECT t0.ID AS ID FROM desk__Book.trades AS t0", through);
        for (String each : List.of("->from(desk::Space)", "->from(desk::Space->get('product'))", "->withMapping(desk::Map)")) {
            assertEquals(through, sql(CTX, TRADES + each, null), each);
        }
        assertEquals(through, sql(CTX, "|let key = 'product'; desk::Trade.all()->project(~[ID: t|$t.id])->from(desk::Space->get($key));",
                null));
        assertEquals("desk::On", Compiler.query(CTX, "|desk::asked()").runtime(null));
        // a team that has a deployment of its own on that database asks there
        assertEquals("risk::On", Compiler.query(CTX, TRADES + "->from(desk::Space)").runtime("risk::On"));
        assertEquals(through, sql(CTX, TRADES + "->from(desk::Space)", "risk::On"));
    }

    @Test
    void aContextThatNamesARuntimeRunsThere() {
        assertEquals("desk::Rt", Compiler.query(CTX, TRADES + "->from(desk::Space->get('tables'))").runtime(null));
        assertEquals(sql(CTX, TRADES + "->from(desk::Held, desk::Rt)", null), sql(CTX, TRADES + "->from(desk::Space->get('tables'))",
                null));
    }

    @Test
    void aProductIsAskedWhereItIsDeployed() {
        assertEquals(sql(CTX, "|#P{desk::Book.trades}#", "desk::On"), sql(CTX, "|#P{desk::Book.trades}#", null));
        assertEquals(sql(CTX, "|#P{desk::Book.above(5)}#", "desk::On"), sql(CTX, "|#P{desk::Book.above(5)}#", null));
        assertEquals("risk::On", Compiler.query(CTX, "|#P{risk::Product.limits}#->select(~[ID])->join(#P{desk::Book.trades}#->rename(~ID,"
                + " ~T), JoinKind.INNER, {l, t|$l.ID == $t.T})").runtime(null));
        refused("no deployment of the model deploys the data product any::Undeployed, so which one a query on it runs on is the"
                + " caller's to say", CTX, "|#P{any::Undeployed.limits}#");
        refused(Compiler.NO_RUNTIME, CTX, TRADES + "->withMapping(desk::Held)");
    }

    @Test
    void whereItIsDeployedInMoreThanOnePlaceTheCallerSaysWhich() {
        String more = MODEL.replace("###DataProduct\n", "Deployment desk::Test { deploys: [ desk::Trades, desk::Book ]; history: desk::%s; }\n"
                + "\n###DataProduct\n") + "\n###Connection\nRelationalDatabaseConnection desk::TestDb { store: any::DB; type: DuckDB;"
                + " specification: DuckDB { path: 'test.duckdb'; }; auth: Test; }\n";
        ModelContext two = Compiler.compileModel(more.formatted("TestDb"));
        String which = "the data product desk::Book, which the query reads, is deployed in more than one database, by desk::On,"
                + " desk::Test: which one it runs on is the caller's to say";
        refused(which, two, TRADES + "->from(desk::Space)");
        refused(which, two, "|#P{desk::Book.trades}#");
        // risk's is on one of the two alone, so a query on both runs there
        assertEquals("desk::On", Compiler.query(two, "|#P{desk::Book.trades}#->select(~[ID])->concatenate(#P{risk::Product.limits}#"
                + "->select(~[ID]))").runtime(null));
        ModelContext apart = Compiler.compileModel(more.formatted("TestDb").replace("desk::Test { deploys: [ desk::Trades, desk::Book ]",
                "desk::Test { deploys: [ risk::Limits, risk::Product ]").replace("risk::On { deploys: [ risk::Limits, risk::Product ]",
                "risk::On { deploys: [ risk::Limits ]"));
        refused("the data products [desk::Book, risk::Product], which the query reads, are deployed in no one database", apart,
                "|#P{desk::Book.trades}#->select(~[ID])->concatenate(#P{risk::Product.limits}#->select(~[ID]))");
        // two deployments of one database are one place
        assertEquals("desk::On", Compiler.query(Compiler.compileModel(more.formatted("Db")), "|#P{desk::Book.trades}#").runtime(null));
    }

    @Test
    void itIsNamedWhereverTheClassIsStillOne() {
        for (String each : List.of("", "->filter(t|$t.id > 1)", "->limit(5)")) {
            String at = "|desk::Trade.all()%s" + each + "%s->project(~[ID: t|$t.id])%s";
            String last = sql(CTX, at.formatted("", "", "->from(desk::Space)"), "desk::On");
            assertEquals(last, sql(CTX, at.formatted("->from(desk::Space)", "", ""), null), each);
            assertEquals(last, sql(CTX, at.formatted("", "->from(desk::Space)", ""), null), each);
        }
    }

    /** Which products a query reads is asked before it has a place, and what may be asked of one is its place's to say. */
    @Test
    void aClassWithDatesIsAskedWhereItsProductIsDeployed() {
        ModelContext server = Compiler.compileModel(MODEL.replace("type: DuckDB; specification: DuckDB { path: 'shared.duckdb'; };",
                "type: Postgres; specification: Static { name: 'lake'; host: 'nowhere'; port: 1; };"));
        String rows = "->project(~[ID: t|$t.id])->from(desk::Space)";
        for (String each : List.of("|desk::Dated.all(%2026-12-01)" + rows, "|desk::Dated.allVersions()" + rows,
                "{day: Date[1]|desk::Dated.all($day)" + rows + "}", TRADES + "->from(desk::Space)->concatenate(desk::Dated.all(%2026-12-01)"
                        + rows + ")")) {
            assertEquals("desk::On", Compiler.query(CTX, each).runtime(null), each);
            assertEquals(sql(CTX, each, "desk::On"), sql(CTX, each, null), each);
            String why = assertThrows(com.legend.error.NotImplementedException.class, () -> sql(server, each,
                    null)).getMessage();
            assertTrue(why.startsWith("a class with a date is not read yet from desk::Book.trades, which desk::On deploys: "), why);
        }
        assertEquals(sql(server, "|desk::Dated.all(%latest)" + rows, "desk::On"), sql(server, "|desk::Dated.all(%latest)" + rows, null));
    }

    @Test
    void whatADataSpaceDoesNotSayIsRefusedByName() {
        refused("The data space desk::NoDefault has no default execution context: name the one to ask through,"
                + " ->from(desk::NoDefault->get('...'))", CTX, TRADES + "->from(desk::NoDefault)");
        refused("The key value provided is not present in the dataspace contexts", CTX, TRADES + "->from(desk::Space->get('none'))");
        assertEquals("desk::On", Compiler.query(CTX, TRADES + "->from(desk::NoDefault->get('product'))").runtime(null));
    }
}
