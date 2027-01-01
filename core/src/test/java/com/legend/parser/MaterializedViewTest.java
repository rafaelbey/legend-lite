// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testing.Lean;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An ingest's materialized view, a dataset made by a function of other datasets
 * (docs/designs/2026-12-24-materialized-views-and-availability.md, step 2; register: ingest-function-dataset): the
 * model is built without typing one; a read of it is a read of its table, typed by its function when the read is
 * typed, with the columns its write mode adds; a view reads datasets, views and what a store includes of them; what a
 * view cannot be is refused by name. Nothing lands a view's rows yet: here its table is one the test's own store
 * declares, filled by its test data.
 */
class MaterializedViewTest {

    private static final TestBackend DUCKDB = TestBackends.of(DatabaseType.DuckDB);

    private static final String FEED = """
            ###Lakehouse
            Ingest m::Feed Delta<CSV> writeMode=AppendOnly
            [
              QUOTE( SYMBOL: Varchar(12)[1], AT: Timestamp[1], BID: Decimal(18,4) );
            ]
            Ingest m::Ref Snapshot<CSV> datasetGroup=REF
            [
              INSTRUMENT( SYMBOL: Varchar(12)[1], SECTOR: Varchar(20) ) pk=[ SYMBOL ] writeMode=BatchMilestoned;
            ]
            """;

    private static final String VIEWS = """
            Ingest m::Views datasetGroup=DESK
            [
              QUOTES_BY_SYMBOL( |#I{m::Feed.QUOTE}#->groupBy(~[SYMBOL], ~[QUOTES: x | $x.AT : y | $y->count()]) )
                pk=[ SYMBOL ] writeMode=BatchMilestoned;
              BUSY( |#I{m::Views.QUOTES_BY_SYMBOL}#->latest()->filter(r|$r.QUOTES > 1)->select(~[SYMBOL, QUOTES]) )
                writeMode=AppendOnly;
              BY_SECTOR( |#>{m::DB.QUOTE}#->join(#I{m::Ref.INSTRUMENT}#->latest()->select(~[SYMBOL, SECTOR])
                    ->rename(~SYMBOL, ~S), meta::pure::functions::relation::JoinKind.INNER, {q, i | $q.SYMBOL == $i.S})
                  ->groupBy(~[SECTOR], ~[BEST: x | $x.BID : y | $y->max()]) )
                pk=[ SECTOR ] writeMode=BatchMilestoned;
              EVERY_QUOTE( |#>{m::Feed.QUOTE}# ) writeMode=AppendOnly;
            ]
            """;

    private static final String STORE = """

            ###Relational
            Database m::DB
            (
              include Ingest m::Feed
              include Ingest m::Ref
              include Ingest m::Views
            )
            Database m::Landed
            (
              Schema DESK
              (
                Table QUOTES_BY_SYMBOL (SYMBOL VARCHAR(12) PRIMARY KEY, QUOTES BIGINT, LAKE_DIGEST VARCHAR(64),
                    LAKE_IN_ID BIGINT PRIMARY KEY, LAKE_OUT_ID BIGINT)
                Table BUSY (SYMBOL VARCHAR(12), QUOTES BIGINT)
              )
              Table ELSEWHERE (ID INTEGER PRIMARY KEY)
              View SOME_ELSEWHERE (ID: ELSEWHERE.ID)
            )

            ###Connection
            RelationalDatabaseConnection m::Conn
            {
              store: m::DB; type: DuckDB;
              specification: LocalH2 { testDataSetupCSV: 'DESK\\nQUOTES_BY_SYMBOL\\nSYMBOL,QUOTES,LAKE_DIGEST,LAKE_IN_ID,LAKE_OUT_ID\\nAAPL,2,d1,1,1\\nAAPL,3,d2,2,999999999\\nMSFT,1,d3,1,999999999\\n-\\nDESK\\nBUSY\\nSYMBOL,QUOTES\\nAAPL,2\\nAAPL,3\\n'; };
              auth: DefaultH2;
            }

            ###Runtime
            Runtime m::RT { mappings: []; connections: [ m::DB: [ c: m::Conn ], m::Landed: [ c: m::Conn ] ]; }
            """;

    private static final String MODEL = FEED + VIEWS + STORE;

    /** {@code query} run on DuckDB, the rows {@code m::Conn} declares landed first. */
    private static List<List<Object>> run(String query) {
        try (Sessions.Session session = DUCKDB.openSession()) {
            return Lean.established(MODEL, query, "m::RT", session).rows();
        }
    }

    /** The SQL {@code query} is sent as. */
    private static String sql(String query) {
        return ((ExecutionPlan.TdsResult) Compiler.query(Compiler.compileModel(MODEL), query).executionPlan("m::RT")
                .root()).sql().statement();
    }

    /** The columns {@code query} answers, each with its type and how many values it holds. */
    private static List<String> columns(String model, String query) {
        return Compiler.query(Compiler.compileModel(model), query).plan("m::RT").columns().stream().map(c -> c.name()
                + ": " + c.type() + "[" + (c.multiplicity().lower() == 1 ? "1" : "0..1") + "]").toList();
    }

    /** {@code views}, an ingest's datasets, compiled with the feed they read: its one error says each of
     *  {@code words}. */
    private static void refused(String views, String... words) {
        List<String> errors = Compiler.compileErrors(FEED + "Ingest m::Views\n[\n" + views + "\n]\n" + STORE);
        assertEquals(1, errors.size(), errors.toString());
        for (String word : words) {
            assertTrue(errors.get(0).contains(word), word + " in: " + errors.get(0));
        }
    }

    @Test
    void aModelWithViewsIsBuiltAndCompiles() {
        assertEquals(List.of(), Compiler.compileErrors(MODEL));
    }

    /** A view has no table in the model: its columns need its function typed, which building a model never does. */
    @Test
    void aViewHasNoTableInTheModel() {
        ModelContext ctx = Compiler.compileModel(MODEL);
        assertTrue(ctx.findOwnTableDefinition("m::Feed", "QUOTE").isPresent());
        assertFalse(ctx.findOwnTableDefinition("m::Views", "QUOTES_BY_SYMBOL").isPresent());
        assertEquals("m::Views.QUOTES_BY_SYMBOL", ctx.findIngestView("m::Views", "QUOTES_BY_SYMBOL").orElseThrow().name());
        assertEquals("m::Views.BUSY", ctx.findIngestView("m::DB", "DESK.BUSY").orElseThrow().name());
        assertFalse(ctx.findIngestView("m::Feed", "QUOTE").isPresent());
    }

    /** A read's columns are the function's, a key's column always one value, then those the write mode adds; an
     *  appended view shows none, as an appended dataset. */
    @Test
    void aViewIsTypedByItsFunction() {
        assertEquals(List.of("SYMBOL: String[1]", "QUOTES: Integer[1]", "LAKE_DIGEST: String[1]", "LAKE_IN_ID: Integer[1]",
                "LAKE_OUT_ID: Integer[1]"), columns(MODEL, "|#I{m::Views.QUOTES_BY_SYMBOL}#"));
        assertEquals(List.of("SYMBOL: String[1]", "QUOTES: Integer[1]"), columns(MODEL, "|#I{m::Views.BUSY}#"));
        assertEquals(List.of("SECTOR: String[1]", "BEST: Number[0..1]", "LAKE_DIGEST: String[1]", "LAKE_IN_ID: Integer[1]",
                "LAKE_OUT_ID: Integer[1]"), columns(MODEL, "|#I{m::Views.BY_SECTOR}#"));
        assertEquals(List.of("SYMBOL: String[1]", "AT: DateTime[1]", "BID: Decimal[0..1]"),
                columns(MODEL, "|#I{m::Views.EVERY_QUOTE}#"));
    }

    /** A read of a view is a read of its table, in the schema its ingest's dataset group names, however it is written:
     *  by the ingest, as a table of the ingest's database, or as one of a store that includes the ingest. */
    @Test
    void aViewsRowsAreItsTables() {
        assertEquals(List.of(List.of("AAPL", 2L, "d1", 1L, 1L), List.of("AAPL", 3L, "d2", 2L, 999999999L),
                List.of("MSFT", 1L, "d3", 1L, 999999999L)),
                run("|#I{m::Views.QUOTES_BY_SYMBOL}#->sort([~SYMBOL->ascending(), ~LAKE_IN_ID->ascending()])"));
        assertEquals(List.of(List.of("AAPL", 3L), List.of("MSFT", 1L)),
                run("|#I{m::Views.QUOTES_BY_SYMBOL}#->latest()->select(~[SYMBOL, QUOTES])->sort(~SYMBOL->ascending())"));
        assertEquals(List.of(List.of("AAPL", 2L), List.of("AAPL", 3L)),
                run("|#I{m::Views.BUSY}#->sort(~QUOTES->ascending())"));
        assertEquals("SELECT t0.SYMBOL AS SYMBOL\nFROM \"DESK\".\"QUOTES_BY_SYMBOL\" AS t0\nWHERE t0.QUOTES > 1",
                sql("|#I{m::Views.QUOTES_BY_SYMBOL}#->filter(r|$r.QUOTES > 1)->select(~[SYMBOL])"));
        for (String written : List.of("#>{m::Views.BUSY}#", "#>{m::Views.DESK.BUSY}#", "#>{m::DB.BUSY}#",
                "#>{m::DB.DESK.BUSY}#")) {
            assertEquals(sql("|#I{m::Views.BUSY}#"), sql("|" + written), written);
            assertEquals(run("|#I{m::Views.BUSY}#->sort(~QUOTES->ascending())"),
                    run("|" + written + "->sort(~QUOTES->ascending())"), written);
        }
    }

    /** Each view of a loop is refused, with the way round from it. */
    @Test
    void aViewThatReadsItselfIsRefusedWithTheWayRound() {
        List<String> errors = Compiler.compileErrors(FEED + """
                Ingest m::Views
                [
                  A( |#I{m::Views.B}#->select(~[SYMBOL]) ) writeMode=AppendOnly;
                  B( |#I{m::Views.C}#->select(~[SYMBOL]) ) writeMode=AppendOnly;
                  C( |#I{m::Views.A}#->select(~[SYMBOL]) ) writeMode=AppendOnly;
                ]
                """ + STORE);
        assertEquals(3, errors.size(), errors.toString());
        assertTrue(errors.get(0).contains("the view m::Views.A reads itself (m::Views.A -> m::Views.B -> m::Views.C ->"
                + " m::Views.A): a view's function cannot read its own view"), errors.get(0));
        assertTrue(errors.get(1).contains("m::Views.B -> m::Views.C -> m::Views.A -> m::Views.B"), errors.get(1));
    }

    @Test
    void whatAViewCannotBeIsRefusedByName() {
        refused("V( |#I{m::Feed.QUOTE}#->select(~[SYMBOL]) ) writeMode=BatchMilestoned;", "'V'", "names no key");
        refused("V( |#I{m::Feed.QUOTE}#->size() ) writeMode=AppendOnly;",
                "in the view 'm::Views.V': its function returns Integer, not a relation");
        refused("V( |#I{m::Feed.QUOTE}#->select(~[AT]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned;",
                "the view m::Views.V's key 'SYMBOL'", "[AT]");
        refused("V( |#I{m::Feed.QUOTE}#->select(~[SYMBOL]) ) pk=[ SYMBOL ] writeMode=BatchMilestoned"
                + " ingestPartitionColumns=[ DAY ];", "the view m::Views.V's partition 'DAY'", "[SYMBOL]");
        refused("V( |#I{m::Ref.INSTRUMENT}#->latest() ) pk=[ SYMBOL ] writeMode=BatchMilestoned;",
                "the view m::Views.V's function gives the column 'LAKE_DIGEST'", "its batch milestoning adds");
        refused("V( |#>{m::Landed.ELSEWHERE}#->filter(r|$r.ID > 0) ) writeMode=AppendOnly;",
                "the view m::Views.V's function reads the table 'ELSEWHERE' of m::Landed", "no ingest makes");
        refused("V( |#I{m::Feed.NOPE}#->select(~[SYMBOL]) ) writeMode=AppendOnly;", "in the view 'm::Views.V'",
                "has no dataset 'NOPE'");
        // what a file-fed dataset is held to in its key, its partitions and what it is sorted by
        refused("V( |#I{m::Feed.QUOTE}#->select(~[SYMBOL]) ) writeMode=AppendOnly storageLayoutClusterColumns=[ AT ];",
                "the view m::Views.V is sorted by 'AT' (storageLayoutClusterColumns), which is not one of its function's"
                        + " columns, [SYMBOL]");
        String document = "V( |#I{m::Feed.QUOTE}#->extend(~DOC: r | $r.SYMBOL->toVariant())->select(~[SYMBOL, DOC]) ) ";
        refused(document + "pk=[ DOC ] writeMode=BatchMilestoned;",
                "the view m::Views.V's key 'DOC' is a document (Variant), which rows are not told or sorted by");
        refused(document + "pk=[ SYMBOL ] writeMode=BatchMilestoned ingestPartitionColumns=[ DOC ];",
                "the view m::Views.V's partition 'DOC' is a document (Variant)");
        refused(document + "writeMode=AppendOnly storageLayoutClusterColumns=[ DOC ];",
                "the view m::Views.V is sorted by 'DOC' (storageLayoutClusterColumns), which is a document (Variant)");
    }

    /** A view that keeps business dates takes them from its function's columns, which are days or times. */
    @Test
    void whatAViewsBusinessDatesCannotBeIsRefusedByName() {
        String dated = "V( |#I{m::Feed.QUOTE}#->select(~[SYMBOL, AT]) ) pk=[ SYMBOL ] businessTemporalField=AT"
                + " writeMode=BatchMilestonedBusinessTemporal;";
        assertEquals(List.of(), Compiler.compileErrors(FEED + "Ingest m::Views\n[\n  " + dated + "\n]\n" + STORE));
        refused(dated.replace("Field=AT", "Field=DAY"), "the view m::Views.V's rows' dates come from 'DAY', which is not one of"
                + " its function's columns, [SYMBOL, AT]");
        refused(dated.replace("Field=AT", "Field=SYMBOL").replace("[ SYMBOL ]", "[ AT ]"),
                "the view m::Views.V's rows' dates come from 'SYMBOL', which is a String");
        refused(dated.replace("[ SYMBOL ]", "[ AT ]"), "'V'", "names no key");
        refused(dated.replace(" writeMode", " ingestPartitionColumns=[ AT ] writeMode"),
                "is partitioned by 'AT', the day a row starts");
        refused(dated.replace("->select(~[SYMBOL, AT])", "->extend(~LAKE_FROM: r|$r.AT)"),
                "the view m::Views.V's function gives the column 'LAKE_FROM'", "its batch milestoning adds");
    }

    /** A plain read of an ingest's table through a store that includes the ingest is a view, whichever of the two
     *  ingests the model writes first; where the store finds a table of its own by the name first, it is none. */
    @Test
    void aPlainReadThroughAStoreIsAViewWhereAnIngestMakesTheTable() {
        String feed = "Ingest m::Feed Delta<CSV> writeMode=AppendOnly [ QUOTE( SYMBOL: Varchar(12)[1], BID:"
                + " Decimal(18,4) ); ]\n";
        String over = "Ingest m::Over [ V( |#>{m::DB.QUOTE}# ) writeMode=AppendOnly; ]\n";
        String store = "###Relational\nDatabase m::DB ( include Ingest m::Feed )\n";
        for (String model : List.of("###Lakehouse\n" + feed + over + store, "###Lakehouse\n" + over + feed + store)) {
            ModelContext ctx = Compiler.compileModel(model);
            assertTrue(ctx.findIngestView("m::Over", "V").isPresent(), model);
            assertFalse(ctx.findOwnTableDefinition("m::Over", "V").isPresent(), model);
            assertEquals(List.of(), Compiler.compileErrors(model), model);
            assertEquals(List.of("SYMBOL", "BID"), names(ctx, "|#I{m::Over.V}#"), model);
        }
        String raw = "###Relational\nDatabase m::Raw ( Table QUOTE (SYMBOL VARCHAR(12) PRIMARY KEY) )\n"
                + "Database m::DB ( include m::Raw include Ingest m::Feed )\n";
        for (String model : List.of("###Lakehouse\n" + feed + over + raw, "###Lakehouse\n" + over + feed + raw)) {
            ModelContext ctx = Compiler.compileModel(model);
            assertFalse(ctx.findIngestView("m::Over", "V").isPresent(), model);
            assertEquals(List.of("SYMBOL"), ctx.findOwnTableDefinition("m::Over", "V").orElseThrow().columns().stream()
                    .map(c -> c.name()).toList(), model);
        }
    }

    /** An incremental view is typed and read as a dataset is. A dataset's incoming rows have its own columns, its digest
     *  where it keeps one, then the batch each came in; its incoming milestoned rows have a plain read's columns. Which
     *  batches a view has not read is a refresh's to say, so a query that reads them itself is refused by name when it is
     *  planned; so is a read of them as of a batch, and one of a dataset that declares the column they add. */
    @Test
    void anIncrementalViewIsTypedAndItsIncomingRowsAreARefreshsToRead() {
        String model = FEED + "Ingest m::Views\n[\n  V( |#I{m::Feed.QUOTE|incoming}#->select(~[SYMBOL, LAKE_BATCH_ID]) )"
                + " writeMode=AppendOnly;\n]\n" + STORE;
        assertEquals(List.of(), Compiler.compileErrors(model));
        ModelContext ctx = Compiler.compileModel(model);
        assertEquals(List.of("SYMBOL", "LAKE_BATCH_ID"), names(ctx, "|#I{m::Views.V}#"));
        assertEquals(List.of("SYMBOL", "AT", "BID", "LAKE_BATCH_ID", "LAKE_APPEND_TIME"), names(ctx,
                "|#I{m::Feed.QUOTE|incoming}#"));
        assertEquals(names(ctx, "|#I{m::Feed.QUOTE}#"), names(ctx, "|#I{m::Feed.QUOTE|incomingMilestoned}#"));
        assertEquals(List.of("SYMBOL", "SECTOR", "LAKE_DIGEST", "LAKE_BATCH_ID", "LAKE_APPEND_TIME"), names(ctx,
                "|#I{m::Ref.INSTRUMENT|incoming}#"));
        assertEquals(names(ctx, "|#I{m::Ref.INSTRUMENT}#"), names(ctx, "|#I{m::Ref.INSTRUMENT|incomingMilestoned}#"));
        for (String word : List.of("incoming", "incomingMilestoned")) {
            RuntimeException e = assertThrows(RuntimeException.class, () -> Compiler.query(ctx, "|#I{m::Feed.QUOTE|" + word
                    + "}#").executionPlan("m::RT"), word);
            assertTrue(String.valueOf(e.getMessage()).contains("the query reads the rows of the batches of the table QUOTE"
                    + " of m::Feed that a materialized view has not read yet (|incoming): only a view's function reads"
                    + " them, as a refresh lands the view"), e.getMessage());
        }
        RuntimeException past = assertThrows(RuntimeException.class, () -> Compiler.query(ctx, "|#I{m::Feed.QUOTE|incoming}#"
                + "->forVectorJSON('{\"m__Feed\": {\"batchId\": 1}}')").resultType());
        assertTrue(String.valueOf(past.getMessage()).contains("by the batches a materialized view has not read yet"
                + " (|incoming), which are no rows as of a batch"), past.getMessage());
        String named = "###Lakehouse\nIngest m::Named Delta<CSV> writeMode=AppendOnly\n[\n  T( ID: Varchar(4)[1],"
                + " lake_batch_id: BigInt );\n  U( ID: Varchar(4)[1], Lake_Append_Time: BigInt );\n]\n";
        ModelContext clashing = Compiler.compileModel(named);
        for (Map.Entry<String, String> column : Map.of("T", "lake_batch_id", "U", "Lake_Append_Time").entrySet()) {
            RuntimeException clash = assertThrows(RuntimeException.class, () -> Compiler.query(clashing, "|#I{m::Named."
                    + column.getKey() + "|incoming}#").resultType());
            assertTrue(String.valueOf(clash.getMessage()).contains("which declares the column " + column.getValue()
                    + ": its incoming rows have one of that name, the batch each came in or its time"), clash.getMessage());
            // as milestoned its rows are the dataset's own, the column among them
            assertEquals(names(clashing, "|#I{m::Named." + column.getKey() + "}#"), names(clashing, "|#I{m::Named."
                    + column.getKey() + "|incomingMilestoned}#"));
        }
    }

    /** A view is read as a dataset is: as it was at a batch, and by the record of its batches, each under the columns
     *  the same read of a dataset shows. And a view's function may read the record of a dataset's batches. */
    @Test
    void aViewsPastAndItsRecordAreReadAsADatasets() {
        ModelContext ctx = Compiler.compileModel(MODEL);
        String at = "->forVectorJSON('{\"m__Views\": {\"batchId\": 2}}')";
        for (String view : List.of("m::Views.QUOTES_BY_SYMBOL", "m::Views.BUSY")) {
            assertEquals(names(ctx, "|#I{" + view + "}#"), names(ctx, "|#I{" + view + "}#" + at), view);
            assertEquals(names(ctx, "|#I{m::Feed.QUOTE|metadata}#"), names(ctx, "|#I{" + view + "|metadata}#"), view);
        }
        assertEquals(names(ctx, "|#I{m::Views.BUSY}#"), names(ctx, "|#>{m::DB.BUSY}#" + at), "through a store");
        String model = FEED + "Ingest m::Views\n[\n  BATCHES( |#I{m::Feed.QUOTE|metadata}#->select(~[table_name,"
                + " table_batch_id]) ) pk=[ table_batch_id ] writeMode=BatchMilestoned;\n]\n" + STORE;
        assertEquals(List.of(), Compiler.compileErrors(model));
        assertEquals(List.of("table_name", "table_batch_id", "LAKE_DIGEST", "LAKE_IN_ID", "LAKE_OUT_ID"),
                names(Compiler.compileModel(model), "|#I{m::Views.BATCHES}#"));
    }

    /** A name is looked up in one order, a view found where a table of its ingest would be: a store that reaches a view
     *  through one store it includes, and a table of the same name through a later one, reads the view, whoever asks; and
     *  the table where the two are the other way round. */
    @Test
    void aViewIsFoundWhereATableOfItsIngestWouldBe() {
        String ingests = """
                ###Lakehouse
                Ingest t::Feed Delta<CSV> writeMode=AppendOnly [ Q( ID: Varchar(20)[1], BID: BigInt ); ]
                Ingest t::A Delta<CSV> writeMode=AppendOnly [ X( |#I{t::Feed.Q}# ) writeMode=AppendOnly; ]
                Ingest t::W
                [
                  V( |#>{t::DB.X}# ) writeMode=AppendOnly;
                  F( |#>{t::DB.X}#->filter(r|1 == 1) ) writeMode=AppendOnly;
                ]
                """;
        String viewFirst = ingests + """
                ###Relational
                Database t::Raw
                (
                  Table X ( milestoning( business(BUS_FROM=FD, BUS_THRU=TD) ) RAWCOL VARCHAR(12) PRIMARY KEY, FD DATE,
                    TD DATE )
                  Table PLAIN ( ID INTEGER PRIMARY KEY, FD DATE, TD DATE )
                )
                Database t::Dated
                (
                  Table PLAIN ( milestoning( business(BUS_FROM=FD, BUS_THRU=TD) ) ID INTEGER PRIMARY KEY, FD DATE, TD DATE )
                )
                Database t::Mid ( include Ingest t::A )
                Database t::DB ( include t::Mid include t::Raw include t::Dated )
                """;
        ModelContext view = Compiler.compileModel(viewFirst);
        assertEquals(List.of(), Compiler.compileErrors(viewFirst));
        assertEquals("t::A", view.findDatasetOwner("t::DB", "X").orElseThrow());
        assertTrue(view.findIngestView("t::DB", "X").isPresent());
        assertFalse(view.findTable("t::DB", "X").isPresent(), "a mapping, or any reader of a table, finds none");
        assertFalse(view.findTableMilestoning("t::DB", "X").isPresent(), "nor the dates of a later store's table");
        // a table's dates are its own too: one that says none takes none from a later store's table of its name
        assertFalse(view.findTableMilestoning("t::DB", "PLAIN").isPresent());
        assertTrue(view.findTableMilestoning("t::Dated", "PLAIN").isPresent());
        assertTrue(view.findIngestView("t::W", "V").isPresent());
        for (String read : List.of("|#>{t::DB.X}#", "|#I{t::W.V}#", "|#I{t::W.F}#")) {
            assertEquals(List.of("ID", "BID"), names(view, read), read);
        }
        String tableFirst = viewFirst.replace("include t::Mid include t::Raw include t::Dated", "include t::Dated"
                + " include t::Raw include t::Mid");
        ModelContext table = Compiler.compileModel(tableFirst);
        assertEquals("t::Raw", table.findDatasetOwner("t::DB", "X").orElseThrow());
        assertFalse(table.findIngestView("t::DB", "X").isPresent());
        assertFalse(table.findIngestView("t::W", "V").isPresent(), "a plain read of a store's table");
        for (String read : List.of("|#>{t::DB.X}#", "|#I{t::W.V}#")) {
            assertEquals(List.of("RAWCOL", "FD", "TD"), names(table, read), read);
        }
        assertTrue(table.findTableMilestoning("t::DB", "X").isPresent());
        assertTrue(table.findTableMilestoning("t::DB", "PLAIN").isPresent());
        assertEquals(List.of("the view t::W.F's function reads the table 'X' of t::DB, which no ingest makes: a view reads"
                + " datasets, and a dataset read straight from a store's table is a plain read of it, |#>{db.table}#"),
                Compiler.compileErrors(tableFirst));
    }

    /** The names of the columns {@code query} answers. */
    private static List<String> names(ModelContext ctx, String query) {
        return com.legend.compiler.element.type.Type.relationSchema(Compiler.query(ctx, query).resultType().type())
                .columns().stream().map(c -> c.name()).toList();
    }

    /** A dataset made by a plain read of a store's own table is what it was: a pull or a stream, its columns the
     *  table's, and no view. */
    @Test
    void aPlainReadOfAStoresTableIsNoView() {
        ModelContext ctx = Compiler.compileModel("""
                ###Lakehouse
                Ingest m::Pulled Snapshot<CSV> schedule=Daily('06:00', 'UTC')
                [
                  ELSEWHERE( |#>{m::Landed.ELSEWHERE}# );
                ]

                ###Relational
                Database m::Landed ( Table ELSEWHERE (ID INTEGER PRIMARY KEY) )
                """);
        assertTrue(ctx.findOwnTableDefinition("m::Pulled", "ELSEWHERE").isPresent());
        assertFalse(ctx.findIngestView("m::Pulled", "ELSEWHERE").isPresent());
    }

    /** A query that reads a view where no table of its is: the model's refusal, never a table of another name. */
    @Test
    void aViewNoStoreOffersIsNotRead() {
        RuntimeException e = assertThrows(RuntimeException.class, () -> sql("|#>{m::Landed.BY_SECTOR}#"));
        assertTrue(String.valueOf(e.getMessage()).contains("unknown table 'BY_SECTOR'"), e.getMessage());
    }

    /** No mapping maps a view: one whose table is a view is refused when the model is loaded, however it reaches it,
     *  so the typing of a mapping's sets reads tables and stores' own views alone. */
    @Test
    void aMappingOntoAViewIsRefusedAtLoad() {
        assertEquals(List.of(), Compiler.compileErrors(MODEL + MAPPED));
        refusedAtLoad("", "~mainTable [m::Mapped] DESK.BUSY  name: [m::Mapped] DESK.BUSY.SYMBOL",
                "Can't find table 'DESK.BUSY'");
        refusedAtLoad("", "name: [m::Mapped] DESK.BUSY.SYMBOL", "Can't find table 'DESK.BUSY'");
        refusedAtLoad("Join Busy(DESKS.SYMBOL = DESK.BUSY.SYMBOL)",
                "~mainTable [m::Mapped] DESKS  name: [m::Mapped]@Busy | DESK.BUSY.SYMBOL",
                "Can't find table 'DESK.BUSY'");
        refusedAtLoad("View OF_BUSY (NAME: DESK.BUSY.SYMBOL)",
                "~mainTable [m::Mapped] OF_BUSY  name: [m::Mapped] OF_BUSY.NAME",
                "The table 'BUSY' can't be found in the schema 'DESK'");
    }

    /** A store of what the ingests' store includes and a table of its own, and a class mapped from that table. */
    private static final String MAPPED = """

            ###Relational
            Database m::Mapped
            (
              include m::DB
              Table DESKS (SYMBOL VARCHAR(12) PRIMARY KEY)
            )

            ###Pure
            Class m::Symbol { name: String[1]; }

            ###Mapping
            Mapping m::M
            (
              *m::Symbol: Relational { ~mainTable [m::Mapped] DESKS  name: [m::Mapped] DESKS.SYMBOL }
            )
            """;

    /** The model that maps the class by {@code set}, its store holding {@code store} too, has one error, which says
     *  {@code words}. */
    private static void refusedAtLoad(String store, String set, String words) {
        String table = "Table DESKS (SYMBOL VARCHAR(12) PRIMARY KEY)";
        String model = MODEL + MAPPED.replace(table, table + " " + store).replace(
                "~mainTable [m::Mapped] DESKS  name: [m::Mapped] DESKS.SYMBOL", set);
        assertTrue(model.contains(store) && model.contains(set), model);
        List<String> errors = Compiler.compileErrors(model);
        assertEquals(1, errors.size(), set + ": " + errors);
        assertTrue(errors.get(0).contains(words), set + ": " + errors);
    }
}
