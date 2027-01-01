// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.dialect.SqlDialect;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.StorelessRuntime;
import com.legend.testbackend.TestBackends;
import com.legend.testcases.PlanCases;
import org.junit.jupiter.api.Test;

import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A {@code data:} SOURCE ON EVERY SERVER DATABASE THIS SESSION RUNS (the user, 2026-11-11: "we need to make json work
 * everywhere"; the JSON pass, the same day: "move everything off temp table"): the payload read by the statement
 * itself, as its dialect delivers it ({@link SqlDialect#deliver}) -- one bound parameter the database splits on MariaDB
 * ({@code JSON_TABLE}), MySQL ({@code JSON_TABLE}'s ordinals and {@code JSON_EXTRACT}), Trino ({@code UNNEST} of
 * {@code json_parse}) and ClickHouse ({@code JSONExtractArrayRaw}), the statement's own documents on MongoDB
 * ({@code $documents}) -- no load and no session table anywhere; and on each SQL server the payload's elements read
 * back exactly, a frame's records with their places, an empty array no row
 * ({@code integration.JsonPayloadFormsTest#assertReadsBack}).
 */
class DataSourceServersTest {

    private static final String PAYLOAD = "data:application/json,[{\"ID\":2,\"NAME\":\"b\"},{\"ID\":1,\"NAME\":\"a\"}]";
    private static final String QUERY = "|sourceUrl('" + PAYLOAD + "')->extend(~[ID: r|cast(get($r.data, 'ID'),"
            + " @meta::pure::metamodel::type::Integer), NAME: r|cast(get($r.data, 'NAME'),"
            + " @meta::pure::metamodel::type::String)])->select(~[ID, NAME])->sort(~ID->ascending())->from("
            + StorelessRuntime.RUNTIME + ")";
    private static final String ROWS = "[{\"ID\":1,\"NAME\":\"a\"},{\"ID\":2,\"NAME\":\"b\"}]";

    @Test
    void mariaDbBindsThePayload() throws Exception {
        assertReads(DatabaseType.MariaDB);
    }

    @Test
    void mySqlBindsThePayload() throws Exception {
        assertReads(DatabaseType.MySQL);
    }

    @Test
    void trinoBindsThePayload() throws Exception {
        assertReads(DatabaseType.Trino);
    }

    @Test
    void clickHouseBindsThePayload() throws Exception {
        assertReads(DatabaseType.ClickHouse);
    }

    @Test
    void mongoDbReadsItsOwnDocuments() throws Exception {
        assertReads(DatabaseType.MongoDB);
    }

    /** An EMPTY payload on each server (the orchestrator's ruling, 2026-11-11: JSON everywhere, the empty payload too):
     *  the relation's columns and no row, on the server. */
    @Test
    void anEmptyPayloadReadsNoRowOnEachServer() throws Exception {
        for (DatabaseType type : java.util.List.of(DatabaseType.MariaDB, DatabaseType.MySQL, DatabaseType.Trino,
                DatabaseType.ClickHouse, DatabaseType.MongoDB)) {
            // an element source's payload is one JSON array (an empty text is refused by name, as on every database)
            assertEquals("[]", rows(type, QUERY.replace(PAYLOAD, "data:application/json,[]")), type.name());
        }
    }

    /** A value that a query is handed, in what it groups by or sorts its distinct rows by, on each server: a driver hands
     *  one over at each place that a statement writes it (KeysWrittenOnce). */
    @Test
    void aHandedValueInAKeyIsAnsweredOnEachServer() throws Exception {
        String keyed = "{n: Integer[1]|#TDS{v, s\n1, a\n2, b\n2, c}#->extend(~k: r|$r.v + $n)";
        for (DatabaseType type : List.of(DatabaseType.MariaDB, DatabaseType.MySQL, DatabaseType.Trino,
                DatabaseType.ClickHouse, DatabaseType.MongoDB)) {
            assertEquals("[{\"k\":11,\"t\":1},{\"k\":12,\"t\":4}]", rows(type, keyed + "->groupBy(~[k], ~[t: r|$r.v :"
                    + " y|$y->sum()])->filter(r|$r.k > $n)->sort(~k->ascending())}", Map.of("n", 10L)), type.name());
            assertEquals("[{\"k\":12},{\"k\":11}]", rows(type, keyed + "->select(~k)->distinct()->sort(~k->descending())}",
                    Map.of("n", 10L)), type.name());
            assertEquals("[{\"k\":5.0},{\"k\":2.5}]", rows(type, "{f: Float[1]|#TDS{v\n1\n2\n2}#->extend(~k: r|$r.v * $f)"
                    + "->select(~k)->distinct()->sort(~k->descending())}", Map.of("f", 2.5d)), type.name());
        }
    }

    /** The payload's elements read back exactly on each SQL server: a quote, a backslash, a line break, nested and
     *  typed values, a string and a null element; a frame's records with their places; an empty array no row. */
    @Test
    void aPayloadReadsBackOnEachSqlServer() throws Exception {
        for (DatabaseType type : java.util.List.of(DatabaseType.MariaDB, DatabaseType.MySQL, DatabaseType.Trino,
                DatabaseType.ClickHouse)) {
            try (Sessions.Session c = TestBackends.of(type).openSession()) {
                com.legend.integration.JsonPayloadFormsTest.assertReadsBack(type, c);
            }
        }
    }

    /** A Pure Integer up to 2^127 - 1 (39 digits) reads back exactly on MariaDB, MySQL, H2 and Postgres, alone and in a
     *  list (2026-12-10, the heavy-failures program's follow-up to C3, PR #197): MySQL wrote a HUGEINT literal as
     *  {@code CAST(v AS DECIMAL(38,0))}, MariaDB read a computed list's HUGEINT through a DECIMAL(38,0) column, and
     *  Postgres cast a root HUGEINT column to NUMERIC(38) (RootNumericTypes), each clipping or refusing a 39-digit
     *  value (measured). H2 passed before as after, kept as the in-process witness. MySQL's computed list is not
     *  asserted: its ordered array is GROUP_CONCAT text read back as JSON, which makes a double of any integer past
     *  2^64 and of any decimal (measured on 8.4.11), a separate defect recorded in
     *  docs/records/heavy-failures-2026-12-10/C3-root-cause.md. */
    @Test
    void aThirtyNineDigitIntegerIsExactOnMariaDbMySqlH2AndPostgres() throws Exception {
        String max = "170141183460469231731687303715884105727";
        for (DatabaseType type : java.util.List.of(DatabaseType.MariaDB, DatabaseType.MySQL, DatabaseType.H2,
                DatabaseType.Postgres)) {
            assertEquals("[{\"value\":" + max + "}]", rows(type, "|" + max), type + ": the value alone");
            assertEquals("[{\"value\":-" + max + "}]", rows(type, "|-" + max), type + ": its negative");
            assertEquals("[{\"value\":1},{\"value\":" + max + "}]", rows(type, "|[1, " + max + "]"),
                    type + ": in a list");
        }
        for (DatabaseType type : java.util.List.of(DatabaseType.MariaDB, DatabaseType.Postgres)) {
            assertEquals("[{\"value\":1},{\"value\":" + max + "}]",
                    rows(type, "|[1, " + max + "]->map(x | $x + 0)"), type + ": in a computed list");
        }
    }

    /** erf on each server, by its own function (Trino, ClickHouse) or the lowering's formula (MariaDB, MySQL, MongoDB): a
     *  value in each of the formula's pieces and one past them, each argument computed. */
    @Test
    void erfHasItsValuesOnEachServer() throws Exception {
        double[] expected = {0.27632639016823696, -0.623240882188418, 0.9985372834133188, -0.9999999999984626, 1.0};
        for (DatabaseType type : java.util.List.of(DatabaseType.MariaDB, DatabaseType.MySQL, DatabaseType.Trino,
                DatabaseType.ClickHouse, DatabaseType.MongoDB)) {
            String rows = rows(type, "|#TDS{id, x\n1, 0.5\n2, -1.25\n3, 4.5\n4, -10.0\n5, 1.0e200}#"
                    + "->extend(~e: r|erf($r.x * 0.5))->select(~[id, e])->sort(~id->ascending())");
            List<Double> values = java.util.regex.Pattern.compile("\"e\":([^,}]+)").matcher(rows).results()
                    .map(m -> Double.valueOf(m.group(1))).toList();
            assertEquals(expected.length, values.size(), type + ": " + rows);
            for (int i = 0; i < expected.length; i++) {
                assertEquals(expected[i], values.get(i), 1e-15, type + ": " + rows);
            }
            // of a value that reads a query: erf(0.6)
            String one = rows(type, "|erf(#TDS{k\n1\n2\n3}#->map(q|$q.k * 0.1)->sum())");
            assertEquals(0.6038560908479259, Double.parseDouble(one.replaceAll("[^0-9.eE-]", "").replaceAll("^e+", "")), 1e-15,
                    type + ": " + one);
        }
    }

    /** A column drawn at random holds one value for a row, however often it is read, and each row draws its own. */
    @Test
    void aDrawnColumnIsDrawnOnceOnEachServer() throws Exception {
        for (DatabaseType type : java.util.List.of(DatabaseType.MariaDB, DatabaseType.MySQL, DatabaseType.Trino,
                DatabaseType.ClickHouse, DatabaseType.MongoDB)) {
            String drawn = "#TDS{id\n1\n2\n3}#->extend(~u: r|random())";
            for (String step : List.of(drawn, drawn + "->concatenate(#TDS{id, u\n4, 0.5}#)->filter(r|$r.id < 4)",
                    "#TDS{id\n1\n2\n3}#->extend(~u: r|" + drawn + "->map(q|$q.u)->max()->toOne())")) {
                assertEquals("[{\"id\":1,\"d\":0.0},{\"id\":2,\"d\":0.0},{\"id\":3,\"d\":0.0}]", rows(type, "|" + step
                        + "->extend(~d: r|$r.u - $r.u)->select(~[id, d])->sort(~id->ascending())"), type + ": " + step);
            }
            assertEquals("[{\"value\":3}]", rows(type, "|#TDS{id\n1\n2\n3}#->extend(~u: r|random())->select(~u)->distinct()"
                    + "->size()"), type.toString());
        }
    }

    /** A date a JSON source writes with an offset is read in UTC on each SQL server, one whose offset Pure does not read
     *  is refused, and so is a digit of a second the server's cast would cut: Trino's keeps nine. */
    @Test
    void aJsonSourcesDateIsReadInUtcOnEachSqlServer() throws Exception {
        for (DatabaseType type : java.util.List.of(DatabaseType.MariaDB, DatabaseType.MySQL, DatabaseType.Trino,
                DatabaseType.ClickHouse, DatabaseType.Postgres)) {
            for (Map.Entry<String, String> date : Map.of("2020-01-02T03:04:05+0100", "2020-01-02T02:04:05",
                    "2020-01-01T22:04:05-0530", "2020-01-02T03:34:05", "2020-01-02T03:04:05Z", "2020-01-02T03:04:05",
                    "2020-01-02T03:04:05.120-0045", "2020-01-02T03:49:05.12").entrySet()) {
                String read = jsonDate(type, date.getKey());
                assertTrue(read.contains(date.getValue()), type + ": " + date.getKey() + " is " + read);
                assertEquals(jsonDate(type, date.getValue()), read, type + ": " + date.getKey());
            }
            var offset = org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class,
                    () -> jsonDate(type, "2020-01-02T03:04:05+01:00"));
            assertEquals(com.legend.error.ErrorKind.TEXT_NOT_DATE, offset.kind(), type + ": " + offset.getMessage());
            String nine = "2020-01-02T03:04:05.123456789";
            if (type == DatabaseType.Trino) {
                assertTrue(jsonDate(type, nine).contains(nine), jsonDate(type, nine));
            } else {
                var digits = org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class,
                        () -> jsonDate(type, nine));
                assertEquals(com.legend.error.ErrorKind.TEXT_FRACTION_NOT_KEPT, digits.kind(), type + ": "
                        + digits.getMessage());
            }
        }
    }

    /** The answer over a JSON connection's document whose one date is {@code text}, on {@code type}. */
    private static String jsonDate(DatabaseType type, String text) throws Exception {
        var backend = TestBackends.of(type);
        ExecutionPlan plan = Compiler.query(Compiler.compileModel("""
                ###Pure
                Class m::S { t: DateTime[0..1]; }
                Class m::P { t: DateTime[0..1]; }
                ###Mapping
                Mapping m::M ( *m::P: Pure { ~src m::S t: $src.t } )
                ###Relational
                Database m::DB ( )
                ###Connection
                RelationalDatabaseConnection m::C { store: m::DB; type: DuckDB; specification: DuckDB { }; auth: Test; }
                JsonModelConnection m::J { class: m::S; url: 'data:application/json,[{"t":"TEXT"}]'; }
                ###Runtime
                Runtime m::RT { mappings: [ m::M ]; connections: [ m::DB: [ c: m::C ], ModelStore: [ j: m::J ] ]; }
                """.replace("type: DuckDB; specification: DuckDB { }; auth: Test;", backend.connectionBody())
                .replace("TEXT", text)), "|m::P.all()->project(~[t: p|$p.t])")
                .executionPlan("m::RT");
        StringWriter out = new StringWriter();
        try (Sessions.Session c = backend.openSession()) {
            PlanRunner.stream(plan, Map.of(), PlanSessions.of(c), PlanCases.Written.JSON.writer(out, plan.answerShape()),
                    java.util.UUID.randomUUID());
        }
        return out.toString();
    }

    /** A payload past Trino's statement limit ({@code query.max-length}, the server's setting, 1,000,000 characters
     *  by default; the B checkpoint's correctness audit, C5, 2026-11-11: no longer refused at planning) is refused by
     *  Trino itself, told under the payload's planned label (LOW 4): its digest's head and its size. */
    @Test
    void trinosOwnStatementLimitRefusesAPayloadNamingIt() throws Exception {
        String element = "{\"t\":\"" + "x".repeat(1000) + "\"}";
        String array = "[" + String.join(",", java.util.Collections.nCopies(1000, element)) + "]";
        String digest = com.legend.cache.Hash.ofUtf8(array).hex();
        var refused = org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class, () -> rows(
                DatabaseType.Trino, "|sourceUrl('data:application/json," + array + "')->from("
                        + StorelessRuntime.RUNTIME + ")"));
        assertTrue(refused.getMessage().startsWith("the statement reading the data: payload " + digest.substring(0, 16)
                + " (" + array.length() + " characters) was refused: "), refused.getMessage().substring(0,
                        Math.min(400, refused.getMessage().length())));
    }

    /**
     * A COLUMN IS NAMED EXACTLY AS WRITTEN ON CLICKHOUSE (the user's ruling of 2026-11-13: every dialect's identifier
     * escaped as its own lexer reads a delimited identifier). ClickHouse reads a backslash escape inside a quoted
     * identifier, and until then only the quote was doubled: an extended column named {@code a\" , version() AS v --}
     * ran {@code version()} as a column of its own, a name ending in a backslash left its identifier open, and a declared
     * name holding one named another column. Each now runs on the pinned ClickHouse and answers one column named
     * exactly as written, and no other.
     */
    @Test
    void clickHouseNamesEachColumnExactlyAsWritten() throws Exception {
        var backend = TestBackends.of(DatabaseType.ClickHouse);
        try (Sessions.Session c = backend.openSession(); Fixture s = Fixture.on(c)) {
            // the test's own table, its two columns declared with a backslash (ClickHouse's own spelling of them)
            s.execute("DROP TABLE IF EXISTS IDENTS");
            s.execute("CREATE TABLE IDENTS (ID Int64, \"a\\\\b\" Int64, \"e\\\\\" Int64) ENGINE = Memory");
            s.execute("INSERT INTO IDENTS VALUES (1, 2, 3)");
        }
        String model = """
                ###Relational
                Database s::DB ( Table IDENTS ( ID INTEGER PRIMARY KEY, "a\\\\b" INTEGER, "e\\\\" INTEGER ) )
                ###Connection
                RelationalDatabaseConnection s::Conn { store: s::DB; %s }
                ###Runtime
                Runtime s::RT { mappings: [ ]; connections: [ s::DB: [ c1: s::Conn ] ]; }
                """.formatted(backend.connectionBody());
        String breakout = "a\\\" , version() AS v --";
        Map<String, List<String>> asked = new java.util.LinkedHashMap<>();
        // a declared name holding a backslash, and one ending in one
        asked.put("|#>{s::DB.IDENTS}#", List.of("ID", "a\\b", "e\\"));
        // an extended column's name, the breakout's payload
        asked.put("|#>{s::DB.IDENTS}#->select(~[ID])->extend(~['a\\\\\" , version() AS v --':r|1])",
                List.of("ID", breakout));
        // a renamed column's, ending in a backslash
        asked.put("|#>{s::DB.IDENTS}#->select(~[ID])->rename(~ID, ~'z\\\\')", List.of("z\\"));
        for (Map.Entry<String, List<String>> a : asked.entrySet()) {
            ExecutionPlan plan = Compiler.query(Compiler.compileModel(model), a.getKey()).executionPlan("s::RT");
            StringWriter out = new StringWriter();
            try (Sessions.Session c = backend.openSession()) {
                PlanRunner.stream(plan, Map.of(), PlanSessions.of(c),
                        PlanCases.Written.JSON.writer(out, plan.answerShape()), java.util.UUID.randomUUID());
            }
            var rows = ((com.legend.json.Json.Arr) com.legend.json.Json.parse(out.toString())).items();
            assertEquals(1, rows.size(), a.getKey() + ": " + out);
            assertEquals(a.getValue(), List.copyOf(((com.legend.json.Json.Obj) rows.get(0)).fields().keySet()),
                    a.getKey() + ": its columns, each named exactly as written, and no other: " + out);
        }
    }

    /**
     * A MARIADB ANSWER IS READ AS A CURSOR (the serving path's step 4, PR #275: {@code MariaDbConnector.fetchRows},
     * 1,000 rows a fetch, set where {@code JdbcStatements} reads; its audit asked for this test, since no other reads
     * past a first fetch there). The first rows reach the sink before the database has computed the rest, and a raise met
     * past the first fetch still arrives typed, its kind read back by the plan's declared read of
     * {@code @legend_raise}. Were the answer fetched whole, no row would reach the sink: the failure would come at the
     * statement's execution.
     */
    @Test
    void aMariaDbAnswerIsReadAsACursor_aLateRaiseArrivingTypedAfterItsFirstRows() throws Exception {
        var backend = TestBackends.of(DatabaseType.MariaDB);
        try (Sessions.Session c = backend.openSession(); Fixture s = Fixture.on(c)) {
            // 10,000 generated rows, which no model's data says; row 5,000's divisor zero: lite's guarded division
            // raises there, past the first fetch's 1,000 rows
            s.execute("CREATE OR REPLACE TABLE LATE (ID BIGINT NOT NULL PRIMARY KEY, D BIGINT NOT NULL)"
                    + " SELECT seq AS ID, CASE WHEN seq = 5000 THEN 0 ELSE 1 END AS D FROM seq_1_to_10000");
        }
        String model = """
                ###Relational
                Database s::DB ( Table LATE ( ID BIGINT PRIMARY KEY, D BIGINT NOT NULL ) )
                ###Connection
                RelationalDatabaseConnection s::Conn { store: s::DB; %s }
                ###Runtime
                Runtime s::RT { mappings: [ ]; connections: [ s::DB: [ c1: s::Conn ] ]; }
                """.formatted(backend.connectionBody());
        ExecutionPlan plan = Compiler.query(Compiler.compileModel(model),
                "|#>{s::DB.LATE}#->extend(~r: x|$x.ID / $x.D)->select(~r)").executionPlan("s::RT");
        int[] reached = {0};
        com.legend.result.ResultSink counting = new com.legend.result.ResultSink() {
            @Override
            public void columns(List<ExecutionPlan.Column> columns, List<com.legend.result.Batch.Unit> units) {
            }

            @Override
            public void batch(com.legend.result.Batch batch) {
                reached[0] += batch.size();
            }

            @Override
            public void end() {
            }
        };
        com.legend.error.DataError raised;
        try (Sessions.Session c = backend.openSession()) {
            raised = org.junit.jupiter.api.Assertions.assertThrows(com.legend.error.DataError.class, () ->
                    PlanRunner.stream(plan, Map.of(), PlanSessions.of(c), counting, java.util.UUID.randomUUID()));
        }
        assertEquals(com.legend.error.ErrorKind.DIVIDE_BY_ZERO, raised.kind(), raised.getMessage());
        assertTrue(reached[0] >= 1_000 && reached[0] < 5_000,
                "the rows before the raise reached the sink, read a fetch at a time: " + reached[0]);
    }

    /**
     * A POSTGRESQL ANSWER IS READ AS A CURSOR, IN A TRANSACTION OF ITS OWN (the serving path's step 4, D10, ruled
     * 2026-12-13: {@code PostgresConnector.fetchRows}, 1,000 rows a fetch, and {@code fetchesInTransaction}, since
     * pgjdbc uses a fetch size only with autocommit off). The first rows reach the sink before the database has
     * computed the rest, and a division by zero met past the first fetch still arrives typed; the read's transaction
     * is rolled back and the session handed back in autocommit, usable. A whole read is committed, the session in
     * autocommit after it. Were the answer fetched whole, no row would reach the sink before the failure.
     */
    @Test
    void aPostgresAnswerIsReadAsACursorInItsOwnTransaction_aLateRaiseArrivingTypedAfterItsFirstRows()
            throws Exception {
        var backend = TestBackends.of(DatabaseType.Postgres);
        String model = """
                ###Relational
                Database s::DB ( Table LATE ( ID BIGINT PRIMARY KEY, D BIGINT NOT NULL ) )
                ###Connection
                RelationalDatabaseConnection s::Conn { store: s::DB; %s }
                ###Runtime
                Runtime s::RT { mappings: [ ]; connections: [ s::DB: [ c1: s::Conn ] ]; }
                """.formatted(backend.connectionBody());
        var compiled = Compiler.compileModel(model);
        ExecutionPlan late = Compiler.query(compiled, "|#>{s::DB.LATE}#->extend(~r: x|$x.ID / $x.D)->select(~r)")
                .executionPlan("s::RT");
        ExecutionPlan whole = Compiler.query(compiled, "|#>{s::DB.LATE}#->select(~ID)").executionPlan("s::RT");
        int[] reached = {0};
        com.legend.result.ResultSink counting = new com.legend.result.ResultSink() {
            @Override
            public void columns(List<ExecutionPlan.Column> columns, List<com.legend.result.Batch.Unit> units) {
            }

            @Override
            public void batch(com.legend.result.Batch batch) {
                reached[0] += batch.size();
            }

            @Override
            public void end() {
            }
        };
        try (Sessions.Session c = backend.openSession()) {
            // 10,000 generated rows, which no model's data says, the session's own (gone with it); row 5,000's
            // divisor zero: the division raises there, past the first fetch's 1,000 rows (unquoted, as lite's SQL
            // names it)
            Fixture.on(c).execute("CREATE TEMPORARY TABLE LATE AS SELECT CAST(g AS BIGINT) AS ID, CAST(CASE WHEN g = 5000"
                    + " THEN 0 ELSE 1 END AS BIGINT) AS D FROM generate_series(1, 10000) AS g");
            com.legend.error.DataError raised = org.junit.jupiter.api.Assertions.assertThrows(
                    com.legend.error.DataError.class, () -> PlanRunner.stream(late, Map.of(),
                            PlanSessions.of(c), counting, java.util.UUID.randomUUID()));
            assertEquals(com.legend.error.ErrorKind.DIVIDE_BY_ZERO, raised.kind(), raised.getMessage());
            assertTrue(reached[0] >= 1_000 && reached[0] < 5_000,
                    "the rows before the raise reached the sink, read a fetch at a time: " + reached[0]);
            assertFalse(com.legend.testbackend.TestSessions.transactionOpen(c),
                    "the read's own transaction ended, the session handed back in autocommit");

            reached[0] = 0;
            PlanRunner.stream(whole, Map.of(), PlanSessions.of(c), counting, java.util.UUID.randomUUID());
            assertEquals(10_000, reached[0], "a whole read after the failed one, on the same session");
            assertFalse(com.legend.testbackend.TestSessions.transactionOpen(c),
                    "the whole read's transaction committed, the session in autocommit");
        }
    }

    /** {@code type}'s plan of {@code query}, run: no load, its JSON rows. */
    private static String rows(DatabaseType type, String query) throws Exception {
        return rows(type, query, Map.of());
    }

    private static String rows(DatabaseType type, String query, Map<String, ?> values) throws Exception {
        var backend = TestBackends.of(type);
        ExecutionPlan plan = Compiler.query(Compiler.compileModel(backend.withStorelessRuntime("")), query)
                .executionPlan(StorelessRuntime.RUNTIME);
        StringWriter out = new StringWriter();
        if (type == DatabaseType.MongoDB) {
            PlanRunner.stream(plan, values, PlanSessions.shared(), PlanCases.Written.JSON.writer(out,
                    plan.answerShape()), java.util.UUID.randomUUID());
        } else {
            try (Sessions.Session c = backend.openSession()) {
                PlanRunner.stream(plan, values, PlanSessions.of(c),
                        PlanCases.Written.JSON.writer(out, plan.answerShape()), java.util.UUID.randomUUID());
            }
        }
        return out.toString();
    }

    /** {@code type}'s plan of the query: no load and no session table, the payload its statement's own -- one bound
     *  parameter, or MongoDB's documents -- answering the payload's rows, in order. */
    private static void assertReads(DatabaseType type) throws Exception {
        var backend = TestBackends.of(type);
        ExecutionPlan plan = Compiler.query(Compiler.compileModel(backend.withStorelessRuntime("")), QUERY)
                .executionPlan(StorelessRuntime.RUNTIME);
        String json = com.legend.executionplan.PlanJson.write(plan);
        assertTrue(!json.contains("legend_data_") && plan.answerSql().target().loads().isEmpty(),
                type + ": no session table, no load: " + json);
        boolean bound = backend.dialect().deliver(SqlDialect.DataPayload.alone(new com.legend.sql.SqlSource.SourceUrl(
                "data:application/json,[1]", "t0", List.of(new com.legend.sql.OutputCol("data",
                        com.legend.sql.SqlType.Scalar.JSON, true, com.legend.sql.OutputCol.Origin.DERIVED)),
                com.legend.sql.SqlSource.SourceUrl.Form.ELEMENTS), List.of("1")))
                instanceof com.legend.sql.SqlSource.SourceUrl;
        assertEquals(type != DatabaseType.MongoDB, bound, type + "'s delivery, as its dialect answers");
        assertEquals(bound, plan.answerSql().slots().stream().anyMatch(sl -> sl.binding()
                instanceof ExecutionPlan.Binding.Payload), type + ": the payload is a bound slot: " + json);
        assertEquals(ROWS, rows(type, QUERY), type + ": the payload's rows, sorted");
    }
}
