// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;
import com.legend.executionplan.PlanJson;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.protocol.ProtocolEmitter;
import com.legend.protocol.ProtocolReader;
import com.legend.protocol.PureComposer;
import com.legend.protocol.SourceInformation;
import com.legend.protocol.spec.IngestAccessor;
import com.legend.protocol.spec.IngestAccessor.Qualifier;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testing.Lean;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * An ingest's dataset read as a relation, {@code #I{ingest.DATASET}#}, and the current rows of a relation that keeps
 * versions, {@code ->latest()} (docs/designs/2026-12-22-lakehouse-end-to-end.md, step 1; register: ingest-accessor,
 * lakehouse-latest): parsed at every door, legend-pure's legacy graph fetch rooted at a class named {@code I}
 * unchanged at the platform door; run on DuckDB, the read the dataset's table read by {@code #>{...}#}, in the same
 * SQL, and the current rows the filter on {@code LAKE_OUT_ID}; what lite does not read refused by name;
 * legend-studio's JSON read and written back byte for byte.
 */
class IngestAccessorTest {

    private static final TestBackend DUCKDB = TestBackends.of(DatabaseType.DuckDB);

    private static final String MODEL = """
            ###Lakehouse
            Ingest m::Feed Delta<JSON>
            [
              TRADES( ID: Int[1], NAME: Varchar(10) ) pk=[ ID ] writeMode=AppendOnly;
              QUOTES( ID: Int[1], NAME: Varchar(10) ) pk=[ ID ] writeMode=BatchMilestoned;
            ]
            Ingest m::Risk Snapshot<CSV> datasetGroup=DESK
            [
              CAPS( ID: Int[1], CAP: Int ) pk=[ ID ] writeMode=BatchMilestoned;
              'my caps'( ID: Int[1] ) pk=[ ID ] writeMode=BatchMilestoned;
            ]

            ###Relational
            Database m::DB
            (
              include Ingest m::Feed
              include Ingest m::Risk
              Table KEPT (ID INTEGER PRIMARY KEY, NAME VARCHAR(10), LAKE_IN_ID BIGINT PRIMARY KEY, LAKE_OUT_ID BIGINT)
              Table WORDED (ID INTEGER PRIMARY KEY, LAKE_OUT_ID VARCHAR(10))
            )

            ###Connection
            RelationalDatabaseConnection m::Conn
            {
              store: m::DB; type: DuckDB;
              specification: LocalH2 { testDataSetupCSV: 'default\\nTRADES\\nID,NAME\\n1,a\\n2,b\\n-\\ndefault\\nQUOTES\\nID,NAME,LAKE_DIGEST,LAKE_IN_ID,LAKE_OUT_ID\\n1,a,d1,1,2\\n2,b,d2,1,999999999\\n3,c,d3,2,999999999\\n-\\nDESK\\nCAPS\\nID,CAP,LAKE_DIGEST,LAKE_IN_ID,LAKE_OUT_ID\\n7,70,d7,1,999999999\\n-\\ndefault\\nKEPT\\nID,NAME,LAKE_IN_ID,LAKE_OUT_ID\\n1,a,1,2\\n1,b,2,999999999\\n2,c,1,1\\n'; };
              auth: DefaultH2;
            }

            ###Pure
            function m::current(): Integer[1]
            {
              #I{m::Feed.QUOTES}#->latest()->size()
            }
            Class m::Quote { id: Integer[1]; name: String[0..1]; }
            function m::quotes(): meta::pure::metamodel::relation::Relation<Any>[1] { #I{m::Feed.QUOTES}#->latest() }
            function m::at(f: meta::pure::metamodel::function::Function<{->meta::pure::metamodel::relation::Relation<Any>[1]}>[1]): Any[*]
            {
              $f->eval()->forVectorJSON('{"m__Feed": {"batchId": 1}}')
            }

            ###Mapping
            Mapping m::M
            (
              *m::Quote: Relation { ~func m::quotes():Relation<Any>[1] id: ID, name: NAME }
            )

            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c: m::Conn ] ]; }
            """;

    private static final String LATEST = "meta::external::catalog::dataProduct::transformation::latest";

    /** {@code query} run on DuckDB, the rows {@code m::Conn} declares landed first. */
    private static List<List<Object>> run(String query) {
        return run(MODEL, query);
    }

    private static List<List<Object>> run(String model, String query) {
        try (Sessions.Session session = DUCKDB.openSession()) {
            return Lean.established(model, query, "m::RT", session).rows();
        }
    }

    /** The whole plan: its SQL, its slots and its columns. */
    private static String plan(String query) {
        return PlanJson.write(Compiler.query(Compiler.compileModel(MODEL), query).executionPlan("m::RT"));
    }

    private static void refused(String query, String... words) {
        RuntimeException e = assertThrows(RuntimeException.class, () -> run(query), query);
        for (String word : words) {
            assertTrue(String.valueOf(e.getMessage()).contains(word), word + " in: " + e.getMessage());
        }
    }

    /** The part of the Lakehouse {@code query} is refused for: the first refusal's in the causes that names one. */
    private static @com.legend.base.Nullable LakehouseFeature part(String query) {
        for (Throwable t = assertThrows(RuntimeException.class, () -> run(query), query); t != null; t = t.getCause()) {
            if (t instanceof NotImplementedException refusal && refusal.lakehouse() != null) {
                return refusal.lakehouse();
            }
        }
        return null;
    }

    /** What the Lakehouse does not build yet is refused under the name of its part of the Lakehouse, which the parity
     *  catalog has no feature for; a mistake of the query's own names none. */
    @Test
    void aRefusalOfWhatIsNotBuiltNamesItsPartOfTheLakehouse() {
        String at = "->forVectorJSON('{\"m__Feed\": {\"batchId\": 1}}')";
        // the batches a view has not read yet are its refresh's to read: a query's own mistake, which names no part
        assertNull(part("|#I{m::Feed.QUOTES|incoming}#"));
        assertEquals(LakehouseFeature.READING_THE_PAST, part("|m::quotes()" + at));
        assertEquals(LakehouseFeature.READING_THE_PAST, part("{v: String[1]|#I{m::Feed.QUOTES}#->forVectorJSON($v)}"));
        assertNull(part("|#I{m::Feed.NOPE}#"));
    }

    @Test
    void theAccessorParsesAtEveryDoor() {
        for (GrammarLevel door : GrammarLevel.values()) {
            assertEquals(new IngestAccessor("a::b::Feed", "TRADES", null, null),
                    SpecParser.parse("#I{a::b::Feed.TRADES}#", door), door.name());
            assertEquals(new IngestAccessor("Feed", "TRADES", null, null),
                    SpecParser.parse("#I{Feed.TRADES}#", door), door.name());
            for (Qualifier q : Qualifier.values()) {
                assertEquals(new IngestAccessor("a::Feed", "TRADES", q, null),
                        SpecParser.parse("#I{a::Feed.TRADES|" + q.word() + "}#", door), door + " " + q);
            }
        }
    }

    /** A name that is no identifier is quoted, as the ingest declares it: a name JSON holds is written as text that
     *  reads back. */
    @Test
    void aNameThatIsNoIdentifierIsQuoted() {
        assertEquals("#I{m::'my feed'.'my caps'|metadata}#", PureComposer.valueSpecification(
                new IngestAccessor("m::my feed", "my caps", Qualifier.METADATA, null), PureComposer.Style.STANDARD));
        for (String name : List.of("my caps", "x.y", "a|b", "a(1)", "it's", "a}#b", "#{a", "a::b", "4x", "Größe",
                "A$B", "true story")) {
            IngestAccessor read = new IngestAccessor("m::my feed", name, Qualifier.METADATA, null);
            String text = PureComposer.valueSpecification(read, PureComposer.Style.STANDARD);
            for (GrammarLevel door : GrammarLevel.values()) {
                assertEquals(read, SpecParser.parse(text, door), text + " at " + door);
            }
        }
        assertEquals(plan("|#>{m::Risk.DESK.\"my caps\"}#"), plan("|#I{m::Risk.'my caps'}#"));
        ParseException e = assertThrows(ParseException.class,
                () -> SpecParser.parse("#I{a::Feed.'\\u12'}#", GrammarLevel.LEGEND_LITE));
        assertTrue(e.getMessage().contains("malformed quoted name"), e.getMessage());
    }

    /** legend-pure's legacy graph fetch rooted at a class named I holds a tree of properties, never a name with a '.':
     *  at the platform door it parses as it did, as the modern spelling. */
    @Test
    void theLegacyGraphFetchIsUnchangedAtThePlatformDoor() {
        assertEquals(SpecParser.parse("#{I{name, address{street}}}#", GrammarLevel.LEGEND_PLATFORM),
                SpecParser.parse("#I{name, address{street}}#", GrammarLevel.LEGEND_PLATFORM));
    }

    @Test
    void whatIsNoDatasetsReadIsRefusedByName() {
        for (GrammarLevel door : List.of(GrammarLevel.LEGEND_LITE, GrammarLevel.LEGEND_ENGINE)) {
            for (String island : List.of("#I{name}#", "#I{name, address{street}}#", "#I{a::Feed.}#", "#I{.TRADES}#",
                    "#I{a::Feed.G.TRADES}#", "#I{a::Feed.TRADES(1)}#")) {
                ParseException e = assertThrows(ParseException.class, () -> SpecParser.parse(island, door), island);
                assertTrue(e.getMessage().contains("#I{ingest.DATASET}#"), island + " at " + door + ": "
                        + e.getMessage());
            }
        }
        for (GrammarLevel door : GrammarLevel.values()) {
            for (String word : List.of("", "Metadata", "rows", "metadata|incoming")) {
                ParseException e = assertThrows(ParseException.class,
                        () -> SpecParser.parse("#I{a::Feed.TRADES|" + word + "}#", door), word);
                assertTrue(e.getMessage().contains("metadata, incoming, milestoned, incomingMilestoned"),
                        e.getMessage());
            }
        }
    }

    /** The read is its dataset's table read by {@code #>{ingest.DATASET}#}: every version it keeps, with the columns
     *  its write mode adds, in the same plan; a dataset group's in the schema the group names. */
    @Test
    void aDatasetsRowsAreItsTables() {
        assertEquals(List.of(List.of(1L, "a"), List.of(2L, "b")), run("|#I{m::Feed.TRADES}#->sort(~ID->ascending())"));
        assertEquals(List.of(List.of(1L, "a", "d1", 1L, 2L), List.of(2L, "b", "d2", 1L, 999999999L),
                List.of(3L, "c", "d3", 2L, 999999999L)), run("|#I{m::Feed.QUOTES}#->sort(~ID->ascending())"));
        assertEquals(plan("|#>{m::Feed.QUOTES}#"), plan("|#I{m::Feed.QUOTES}#"));
        assertEquals(plan("|#>{m::Feed.QUOTES}#->filter(r|$r.ID > 1)->select(~[NAME])"),
                plan("|#I{m::Feed.QUOTES}#->filter(r|$r.ID > 1)->select(~[NAME])"));
        assertEquals(List.of(List.of(7L, 70L)), run("|#I{m::Risk.CAPS}#->select(~[ID, CAP])"));
        assertEquals(plan("|#>{m::Risk.DESK.CAPS}#"), plan("|#I{m::Risk.CAPS}#"));
    }

    @Test
    void aClassIsMappedOntoADataset() {
        assertEquals(List.of(List.of(2L, "b"), List.of(3L, "c")),
                run("|m::Quote.all()->project(~[id: x|$x.id, name: x|$x.name])->sort(~id->ascending())"));
    }

    /** {@code latest()} is the filter it stands for, over a dataset's read and over any relation with the column. */
    @Test
    void latestKeepsTheRowsNoLaterBatchClosed() {
        assertEquals(List.of(List.of(2L), List.of(3L)),
                run("|#I{m::Feed.QUOTES}#->latest()->select(~[ID])->sort(~ID->ascending())"));
        assertEquals(List.of(List.of(1L, "b")), run("|#>{m::DB.KEPT}#->latest()->select(~[ID, NAME])"));
        assertEquals(List.of(List.of(2L)), run("|m::current()"));
        String filter = "->filter(r|$r.LAKE_OUT_ID == 999999999)";
        for (String latest : List.of("->latest()", "->" + LATEST + "()")) {
            assertEquals(plan("|#I{m::Feed.QUOTES}#" + filter), plan("|#I{m::Feed.QUOTES}#" + latest), latest);
            assertEquals(plan("|#>{m::DB.KEPT}#->filter(r|$r.ID > 1)" + filter + "->select(~[NAME])"),
                    plan("|#>{m::DB.KEPT}#->filter(r|$r.ID > 1)" + latest + "->select(~[NAME])"), latest);
        }
        assertEquals(plan("|filter(#>{m::DB.KEPT}#, r|$r.LAKE_OUT_ID == 999999999)"),
                plan("|latest(#>{m::DB.KEPT}#)"));
    }

    @Test
    void latestOverARelationThatKeepsNoVersionsIsRefusedByName() {
        String keeps = "latest() keeps the rows whose LAKE_OUT_ID is 999999999";
        refused("|#I{m::Feed.TRADES}#->latest()", keeps, "no column 'LAKE_OUT_ID'");
        refused("|#I{m::Feed.QUOTES}#->select(~[ID])->latest()", keeps);
        refused("|#>{m::DB.WORDED}#->latest()", keeps, "String", "Integer");
        refused("|m::quotes()->latest()", keeps, "Relation<meta::pure::metamodel::type::Any>", "are not known");
    }

    @Test
    void whatLiteDoesNotReadOfADatasetIsRefusedByName() {
        refused("|#I{m::Nope.TRADES}#", "#I{m::Nope.TRADES}#", "m::Nope", "does not declare");
        refused("|#I{m::DB.KEPT}#", "m::DB", "does not declare");
        refused("|#I{m::Feed.NOPE}#", "the ingest m::Feed has no dataset 'NOPE'", "TRADES", "QUOTES");
        // which batches a view has not read is its refresh's to say: a query has no such place in a dataset's batches
        String plain = "{ #I{m::Feed.QUOTES}#->latest() }";
        assertTrue(MODEL.contains(plain));
        for (Qualifier q : List.of(Qualifier.INCOMING, Qualifier.INCOMING_MILESTONED)) {
            refused("|#I{m::Feed.QUOTES|" + q.word() + "}#", "the rows of the batches of the table QUOTES of m::Feed that a"
                    + " materialized view has not read yet", "only a view's function reads them, as a refresh lands the"
                            + " view");
            // the same read, brought in by the function a class is mapped to
            String mapped = MODEL.replace(plain, "{ #I{m::Feed.QUOTES|" + q.word() + "}# }");
            RuntimeException e = assertThrows(RuntimeException.class, () -> run(mapped,
                    "|m::Quote.all()->project(~[id: x|$x.id, name: x|$x.name])"), q.word());
            assertTrue(String.valueOf(e.getMessage()).contains("the rows of the batches of the table QUOTES of m::Feed that"
                    + " a materialized view has not read yet (|incoming): only a view's function reads them, as a refresh"
                    + " lands the view"), e.getMessage());
        }
        // nor is a class mapped to such a read written to: the table a write names keeps the read's mark
        RuntimeException write = assertThrows(RuntimeException.class, () -> run(MODEL.replace(plain,
                "{ #I{m::Feed.QUOTES|incoming}# }"), "|#TDS\nk\n1\n#->meta::legend::lite::deleteInstances(m::Quote, ~k)"));
        assertTrue(String.valueOf(write.getMessage()).contains("the rows of the batches of the table QUOTES of m::Feed that"
                + " a materialized view has not read yet (|incoming): only a view's function reads them"),
                write.getMessage());
    }

    /** A dataset's milestoned rows are its rows: legend-studio types the two alike, and lite keeps one table a
     *  dataset. */
    @Test
    void aDatasetsMilestonedRowsAreItsRows() {
        for (String dataset : List.of("m::Feed.QUOTES", "m::Feed.TRADES", "m::Risk.CAPS")) {
            assertEquals(plan("|#I{" + dataset + "}#"), plan("|#I{" + dataset + "|milestoned}#"), dataset);
        }
        assertEquals(List.of(List.of(2L), List.of(3L)),
                run("|#I{m::Feed.QUOTES|milestoned}#->latest()->select(~[ID])->sort(~ID->ascending())"));
    }

    /** The record of a dataset's batches, and its rows as of a batch, are a history target's: on a runtime, of which
     *  lite cannot tell what it keeps, each is refused by name. */
    @Test
    void whatAHistoryTargetKeepsIsRefusedByNameOnARuntime() {
        refused("|#I{m::Feed.QUOTES|metadata}#", "the record of the batches of the table QUOTES of m::Feed",
                "runtime 'm::RT' is no deployment");
        refused("|#I{m::Risk.CAPS}#->forVectorJSON('{\"m__Risk\": {\"batchId\": 1}}')",
                "the table DESK.CAPS of m::Risk as it was at a batch", "runtime 'm::RT' is no deployment");
    }

    /** A read as of a batch reaches the datasets read where the relation is written, and no other: what could bring
     *  rows from elsewhere is refused by name. */
    @Test
    void aReadAsOfABatchReachesOnlyWhatItsRelationWrites() {
        String at = "->forVectorJSON('{\"m__Feed\": {\"batchId\": 1}}')";
        String reached = "where the read is written in its relation";
        refused("|m::quotes()" + at, reached, "what the function m::quotes reads is not reached");
        refused("|m::Quote.all()->project(~[id: x|$x.id])" + at, reached, "the class m::Quote");
        refused("|#>{m::DB.KEPT}#" + at, "the table KEPT of m::DB, which no ingest makes", "no batches");
        // held in a variable, each is made outside the relation: a function, a function handed in, a class's objects
        String outside = "was made outside it, and what it holds was not read as of the batch";
        refused("|m::quotes__Relation_1_->eval()" + at, reached);
        refused("{|let f = m::quotes__Relation_1_; $f->eval()" + at + ";}", reached, "$f " + outside);
        refused("|m::at({|#I{m::Feed.QUOTES}#->select(~ID)})", reached, "$f " + outside);
        refused("{|let q = m::Quote.all(); $q->project(~[id: x|$x.id])" + at + "->from(m::M, m::RT);}", reached,
                "$q " + outside);
        // through a store that includes the ingest, a dataset's table is the dataset's
        refused("|#>{m::DB.QUOTES}#" + at, "the table QUOTES of m::DB as it was at a batch", "runtime 'm::RT'");
    }

    private static String json(String value) {
        return "{\"_type\":\"lambda\",\"body\":[{\"_type\":\"classInstance\",\"type\":\"I\",\"value\":" + value
                + "}],\"parameters\":[]}";
    }

    /** legend-studio's JSON ({@code V1_IngestDefinitionAccessor}), read and written back byte for byte, and printed
     *  as legend-cube's IRPrinter writes it. */
    @Test
    void legendStudiosJsonReadsAndWritesBack() {
        String path = "\"path\":[\"demo::Feed\",\"TRADES\"]";
        List<Qualifier> all = new ArrayList<>(Arrays.asList(Qualifier.values()));
        all.add(null);
        for (Qualifier q : all) {
            String json = json("{" + (q == null ? "" : "\"accessorQualifier\":\"" + q.word() + "\",")
                    + "\"metadata\":" + (q == Qualifier.METADATA) + "," + path + "}");
            IngestAccessor read = new IngestAccessor("demo::Feed", "TRADES", q, null);
            assertEquals(read, ProtocolReader.lambda(json).body().get(0), json);
            assertEquals(json, ProtocolEmitter.emitLambda(ProtocolReader.lambda(json)));
            String text = "|#I{demo::Feed.TRADES" + (q == null ? "" : "|" + q.word()) + "}#";
            assertEquals(text, PureComposer.lambda(json, PureComposer.Style.STANDARD));
            // text to JSON and back, its spans kept
            String parsed = ProtocolEmitter.emitLambda(SpecParser.parseLambda(text));
            assertEquals(json, SourceInformation.stripAll(parsed));
            assertEquals(parsed, ProtocolEmitter.emitLambda(ProtocolReader.lambda(parsed)));
        }
        // the qualifier says what is read, and the flag only where there is none
        assertEquals(new IngestAccessor("demo::Feed", "TRADES", Qualifier.METADATA, null),
                ProtocolReader.lambda(json("{" + path + ",\"metadata\":true}")).body().get(0));
        assertEquals(new IngestAccessor("demo::Feed", "TRADES", Qualifier.INCOMING, null), ProtocolReader.lambda(
                json("{" + path + ",\"metadata\":true,\"accessorQualifier\":\"incoming\"}")).body().get(0));
        assertEquals(new IngestAccessor("demo::Feed", "TRADES", null, null),
                ProtocolReader.lambda(json("{" + path + "}")).body().get(0));
        for (String bad : List.of("{\"path\":[\"demo::Feed\"],\"metadata\":false}", "{\"metadata\":false}",
                "{\"path\":[\"demo::Feed\",\"G\",\"TRADES\"],\"metadata\":false}",
                "{" + path + ",\"metadata\":false,\"accessorQualifier\":\"rows\"}",
                "{" + path + ",\"metadata\":false,\"parameters\":[]}")) {
            assertInstanceOf(IllegalArgumentException.class,
                    assertThrows(RuntimeException.class, () -> ProtocolReader.lambda(json(bad))), bad);
        }
    }
}
