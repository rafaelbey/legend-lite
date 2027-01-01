// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.values.PureDateLiteral;
import com.legend.values.PureTimeLiteral;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.sql.Connection;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The typed seam's decode ({@link JdbcDecodeCases}) on DuckDB's driver. */
class JdbcDecodeDuckDbTest {

    private static final com.legend.model.ConnectionDefinition.DatabaseType DUCKDB =
            com.legend.model.ConnectionDefinition.DatabaseType.DuckDB;

    @Test
    void theSlotDecidesTheCarrier_onDuckDb() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:")) {
            List<Object> r = JdbcDecodeCases.row(c, DUCKDB, "SELECT 7::BIGINT AS i, 'seven' AS s, 1.5::DOUBLE AS f, 2.50::DECIMAL(10,2) AS d,"
                    + " DATE '2024-01-02' AS day, TIMESTAMP '2024-01-02 10:30:00.123' AS ts, TIME '10:30:00' AS t,"
                    + " true AS b, NULL::INTEGER AS n, [1, 2]::BIGINT[] AS l, {'name': 'a', 'age': 1} AS st,"
                    + " '{\"k\": 1}'::JSON AS j, 170141183460469231731687303715884105727::HUGEINT AS h",
                    List.of(JdbcDecodeCases.col("i", "Integer", "BIGINT"), JdbcDecodeCases.col("s", "String", "VARCHAR"), JdbcDecodeCases.col("f", "Float", "DOUBLE"),
                            JdbcDecodeCases.col("d", "Decimal", "DECIMAL(10,2)"), JdbcDecodeCases.col("day", "StrictDate", "DATE"),
                            JdbcDecodeCases.col("ts", "DateTime", "TIMESTAMP"), JdbcDecodeCases.col("t", "Time", "TIME"), JdbcDecodeCases.col("b", "Boolean", "BOOLEAN"),
                            JdbcDecodeCases.opt("n", "Integer", "INTEGER"), JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>"),
                            JdbcDecodeCases.col("st", "t::P", "STRUCT<name VARCHAR, age INTEGER>"),
                            JdbcDecodeCases.col("j", "meta::pure::metamodel::variant::Variant", "JSON"),
                            JdbcDecodeCases.col("h", "Integer", "HUGEINT")));
            assertEquals(7L, r.get(0));
            assertEquals("seven", r.get(1));
            assertEquals(1.5d, r.get(2));
            assertEquals(new BigDecimal("2.50"), r.get(3));
            assertEquals(PureDateLiteral.parse("2024-01-02"), r.get(4));
            // a timestamp as the engine reads one: nine digits (PureDateLiteral.fromDatabaseTimestamp)
            assertEquals(PureDateLiteral.parse("2024-01-02T10:30:00.123000000"), r.get(5));
            assertEquals(PureTimeLiteral.parse("10:30:00"), r.get(6));
            assertEquals(true, r.get(7));
            assertNull(r.get(8));
            assertEquals(List.of(1L, 2L), r.get(9));
            assertEquals(Map.of("name", "a", "age", 1L), r.get(10));
            assertEquals("{\"k\":1}", r.get(11));
            assertEquals(new BigInteger("170141183460469231731687303715884105727"), r.get(12));
        }
    }

    /** A statement's read decides each column once (JdbcDecode.Reader, the payoff measurement, 2026-11-01): a
     *  timestamp column read as java.time from its first non-null cell on answers every row as the per-cell read does
     *  -- its nulls, the precision each value holds, a value before the first one seen -- and so does a column whose
     *  first rows are null. */
    @Test
    void aStatementsReadAnswersEveryRowAsTheCellReadDoes() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:")) {
            String values = "SELECT ts, t FROM (VALUES (1, NULL, NULL), (2, TIMESTAMP '2024-01-02 10:30:00.123456',"
                    + " NULL), (3, NULL, TIME '10:30:00'), (4, TIMESTAMP '1999-12-31 23:59:59', TIME '23:59:59.5'),"
                    + " (5, TIMESTAMP '0044-03-15 12:00:00', NULL)) v(k, ts, t)";
            List<ExecutionPlan.Column> columns = List.of(JdbcDecodeCases.opt("ts", "DateTime", "TIMESTAMP"),
                    JdbcDecodeCases.opt("t", "Time", "TIME"));
            List<List<Object>> rows = JdbcDecodeCases.rows(c, DUCKDB, values + " ORDER BY k", columns);
            // each row read alone: its column's first cell, so the per-cell read
            List<List<Object>> cellByCell = new ArrayList<>();
            for (int k = 1; k <= 5; k++) {
                cellByCell.add(JdbcDecodeCases.row(c, DUCKDB, values + " WHERE k = " + k, columns));
            }
            assertEquals(cellByCell, rows);
            assertNull(rows.get(0).get(0));
            assertEquals(PureDateLiteral.parse("2024-01-02T10:30:00.123456000"), rows.get(1).get(0));
            assertNull(rows.get(2).get(0));
            assertEquals(PureDateLiteral.parse("1999-12-31T23:59:59.000000000"), rows.get(3).get(0));
            assertEquals(PureDateLiteral.parse("0044-03-15T12:00:00.000000000"), rows.get(4).get(0));
            assertEquals(PureTimeLiteral.parse("10:30:00"), rows.get(2).get(1));
        }
    }

    /** A text the database holds under a numeric slot is the column's own text unless the Pure type is numeric (the
     *  engine's test store declares an INT over a VARCHAR column; step 6's finding), and a Float the store holds as
     *  an integer is the integer the database holds. */
    @Test
    void aTextUnderANumericSlotIsTheTextUnlessThePureTypeIsNumeric() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:")) {
            assertEquals("7", JdbcDecodeCases.row(c, DUCKDB, "SELECT '7' AS id", List.of(JdbcDecodeCases.col("id", "String", "INTEGER"))).get(0));
            assertEquals(7L, JdbcDecodeCases.row(c, DUCKDB, "SELECT '7' AS id", List.of(JdbcDecodeCases.col("id", "Integer", "INTEGER"))).get(0));
            assertEquals(1000000L, JdbcDecodeCases.row(c, DUCKDB, "SELECT 1000000::INTEGER AS q", List.of(JdbcDecodeCases.col("q", "Float", "INTEGER"))).get(0));
            // a number under a text slot keeps its digits
            assertEquals("2.50", JdbcDecodeCases.row(c, DUCKDB, "SELECT 2.50::DECIMAL(10,2) AS d", List.of(JdbcDecodeCases.col("d", "String", "VARCHAR"))).get(0));
        }
    }

    /** No slot (a late-bound grid's column): the Pure type decides, and a class or Any takes the driver's own kind. */
    @Test
    void withoutASlotThePureTypeDecides() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:")) {
            List<Object> r = JdbcDecodeCases.row(c, DUCKDB, "SELECT 7 AS i, 1.5 AS f, 'x' AS s, DATE '2024-01-02' AS d, 3 AS any",
                    List.of(JdbcDecodeCases.col("i", "Integer", null), JdbcDecodeCases.col("f", "Float", null), JdbcDecodeCases.col("s", "String", null),
                            JdbcDecodeCases.col("d", "Date", null), JdbcDecodeCases.col("any", "meta::pure::metamodel::type::Any", null)));
            assertEquals(7L, r.get(0));
            assertEquals(1.5d, r.get(1));
            assertEquals("x", r.get(2));
            assertEquals(PureDateLiteral.parse("2024-01-02"), r.get(3));
            assertEquals(7L, r.get(4) instanceof Long ? 7L : r.get(4));
            assertEquals(3L, r.get(4));
        }
    }

    /** A cell no rule reads is refused by name, never guessed; a statement answering other columns than the plan's
     *  is refused before a row is read. */
    @Test
    void whatNoRuleReadsIsRefusedByName() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:")) {
            String refused = assertThrows(IllegalStateException.class,
                    () -> JdbcDecodeCases.row(c, DUCKDB, "SELECT 'x' AS b", List.of(JdbcDecodeCases.col("b", "Boolean", "BOOLEAN")))).getMessage();
            assertTrue(refused.startsWith("column 'b' is declared Boolean in slot BOOLEAN, and the driver's value, a"
                    + " java.lang.String x, is not of that kind"), refused);
            String columns = assertThrows(IllegalStateException.class,
                    () -> JdbcDecodeCases.row(c, DUCKDB, "SELECT 1 AS a, 2 AS b", List.of(JdbcDecodeCases.col("a", "Integer", "INTEGER")))).getMessage();
            assertEquals("the statement answers 2 columns, and the plan declares 1 [a]: a typed-rows statement"
                    + " answers the plan's columns in their order", columns);
        }
    }

    private static final String VARIANT = "meta::pure::metamodel::variant::Variant";

    /** One statement and the plan's columns it answers. */
    private record Case(String sql, List<ExecutionPlan.Column> columns) {
        static Case of(String sql, ExecutionPlan.Column... columns) {
            return new Case(sql, List.of(columns));
        }
    }

    /** A statement answering {@code texts} one a row, in their order, as column {@code j}; a null is a SQL NULL. */
    private static String texts(List<String> texts) {
        StringBuilder sql = new StringBuilder("SELECT j FROM (VALUES ");
        for (int k = 0; k < texts.size(); k++) {
            String t = texts.get(k);
            sql.append(k == 0 ? "" : ", ").append('(').append(k).append(", ")
                    .append(t == null ? "NULL" : "'" + t.replace("'", "''") + "'").append(')');
        }
        return sql.append(") v(k, j) ORDER BY k").toString();
    }

    /** Lists, structs and maps of every kind a batch holds in buffers, and of kinds a cell carries: null structures,
     *  empty ones, null items, structures inside structures. */
    private static List<Case> structures() {
        List<Case> cases = new ArrayList<>();
        // {the element's Pure type, its slot, DuckDB's type, an element of row i}
        String[][] kinds = {
                {"Integer", "BIGINT", "BIGINT", "i"}, {"Integer", "INTEGER", "INTEGER", "i"},
                {"Float", "DOUBLE", "DOUBLE", "i / 4"}, {"Boolean", "BOOLEAN", "BOOLEAN", "i % 2 = 0"},
                {"String", "VARCHAR", "VARCHAR", "'name-' || i"},
                {"Decimal", "DECIMAL(10,2)", "DECIMAL(10,2)", "i / 4"},
                // a decimal at another scale than its slot declares: each element its exact carrier
                {"Decimal", "DECIMAL(10,2)", "DECIMAL(10,3)", "i / 8"},
                {"DateTime", "TIMESTAMP", "TIMESTAMP", "TIMESTAMP '2024-01-02 10:30:00.123456' + to_days(i::INTEGER)"},
                {"DateTime", "TIMESTAMP", "TIMESTAMP_NS", "TIMESTAMP '2024-01-02 10:30:00.123456' + to_days(i::INTEGER)"},
                {"DateTime", "TIMESTAMP", "TIMESTAMP_S", "TIMESTAMP '1969-12-31 23:59:59' + to_days(i::INTEGER)"},
                // kinds a cell carries: a list read whole holds their carriers
                {"StrictDate", "DATE", "DATE", "DATE '2024-01-02' + i::INTEGER"},
                {"Integer", "HUGEINT", "HUGEINT", "170141183460469231731687303715884105727 - i"},
                {"Integer", "UBIGINT", "UBIGINT", "18446744073709551615 - i"}};
        for (String[] k : kinds) {
            String item = "(" + k[3] + ")::" + k[2];
            cases.add(Case.of("SELECT CASE WHEN i % 5 = 1 THEN NULL WHEN i % 5 = 2 THEN [] ELSE [" + item + ", NULL, "
                    + item + "] END::" + k[2] + "[] AS l FROM range(11) t(i) ORDER BY i",
                    JdbcDecodeCases.many("l", k[0], "ARRAY<" + k[1] + ">")));
        }
        // rows of a filter, each list as its chunk holds it; a list every row shares; more rows than a chunk holds;
        // a list longer than a chunk
        cases.add(Case.of("SELECT l FROM (SELECT [i, i + 1, i + 2] AS l, i FROM range(7000) t(i)) WHERE i % 3 = 0",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>")));
        cases.add(Case.of("SELECT [1, 2, 3]::BIGINT[] AS l FROM range(11)",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>")));
        cases.add(Case.of("SELECT ['a' || i, 'b'] AS l FROM range(5000) t(i)",
                JdbcDecodeCases.many("l", "String", "ARRAY<VARCHAR>")));
        cases.add(Case.of("SELECT range(i * 2500) AS l FROM range(4) t(i)",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>")));
        cases.add(Case.of("SELECT list_reverse([i, i + 1]) AS l, [i] AS m FROM range(11) t(i) ORDER BY i DESC",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>"),
                JdbcDecodeCases.many("m", "Integer", "ARRAY<BIGINT>")));
        // a struct: a null one, null fields, a field that is a list
        cases.add(Case.of("SELECT CASE WHEN i % 4 = 1 THEN NULL WHEN i % 4 = 2 THEN {'name': NULL, 'age': NULL}"
                + " ELSE {'name': 'name-' || i, 'age': i} END AS s FROM range(11) t(i) ORDER BY i",
                JdbcDecodeCases.opt("s", "t::P", "STRUCT<name VARCHAR, age BIGINT>")));
        cases.add(Case.of("SELECT {'name': 'name-' || i, 'age': i} AS s FROM range(11) t(i)",
                JdbcDecodeCases.col("s", "t::P", "STRUCT<name VARCHAR, age BIGINT>")));
        cases.add(Case.of("SELECT {'name': 'name-' || i, 'tags': CASE WHEN i % 3 = 0 THEN NULL ELSE [i, NULL] END,"
                + " 'at': TIMESTAMP '2024-01-02 10:30:00.5', 'd': 2.50::DECIMAL(10,2), 'f': i / 4, 'ok': i % 2 = 0}"
                + " AS s FROM range(11) t(i)",
                JdbcDecodeCases.col("s", "t::P", "STRUCT<name VARCHAR, tags ARRAY<BIGINT>, at TIMESTAMP,"
                        + " d DECIMAL(10,2), f DOUBLE, ok BOOLEAN>")));
        // a list of structs: a null struct among them, and none
        cases.add(Case.of("SELECT CASE WHEN i % 4 = 1 THEN NULL ELSE [{'name': 'a' || i, 'age': i}, NULL,"
                + " {'name': NULL, 'age': NULL}] END AS l FROM range(11) t(i) ORDER BY i",
                JdbcDecodeCases.many("l", "t::P", "ARRAY<STRUCT<name VARCHAR, age BIGINT>>")));
        cases.add(Case.of("SELECT [{'name': 'a' || i, 'age': i}, {'name': 'b', 'age': NULL}] AS l"
                + " FROM range(11) t(i)",
                JdbcDecodeCases.many("l", "t::P", "ARRAY<STRUCT<name VARCHAR, age BIGINT>>")));
        // a map: a null one, an empty one, a null value, keys of another kind
        cases.add(Case.of("SELECT CASE WHEN i % 4 = 1 THEN NULL WHEN i % 4 = 2 THEN MAP {} ELSE MAP {'a': i, 'b': NULL,"
                + " 'k' || i: i + 1} END::MAP(VARCHAR, BIGINT) AS m FROM range(11) t(i) ORDER BY i",
                JdbcDecodeCases.opt("m", "meta::pure::metamodel::type::Any", "MAP<VARCHAR, BIGINT>")));
        cases.add(Case.of("SELECT MAP {i: 'v' || i, i + 100: NULL} AS m FROM range(11) t(i)",
                JdbcDecodeCases.col("m", "meta::pure::metamodel::type::Any", "MAP<BIGINT, VARCHAR>")));
        cases.add(Case.of("SELECT MAP {'k': [i, i + 1], 'e': []} AS m FROM range(11) t(i)",
                JdbcDecodeCases.col("m", "meta::pure::metamodel::type::Any", "MAP<VARCHAR, ARRAY<BIGINT>>")));
        // beside columns of other kinds, and no rows at all
        cases.add(Case.of("SELECT i AS k, [i] AS l, 'x' || i AS s, {'name': 'n', 'age': i} AS st, MAP {'a': i} AS m"
                + " FROM range(11) t(i)",
                JdbcDecodeCases.col("k", "Integer", "BIGINT"), JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>"),
                JdbcDecodeCases.col("s", "String", "VARCHAR"),
                JdbcDecodeCases.col("st", "t::P", "STRUCT<name VARCHAR, age BIGINT>"),
                JdbcDecodeCases.col("m", "meta::pure::metamodel::type::Any", "MAP<VARCHAR, BIGINT>")));
        cases.add(Case.of("SELECT [i] AS l, {'name': 'n', 'age': i} AS st, MAP {'a': i} AS m FROM range(11) t(i)"
                + " WHERE i < 0",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>"),
                JdbcDecodeCases.col("st", "t::P", "STRUCT<name VARCHAR, age BIGINT>"),
                JdbcDecodeCases.col("m", "meta::pure::metamodel::type::Any", "MAP<VARCHAR, BIGINT>")));
        // a list one row holds and a join gives to every row
        cases.add(Case.of("SELECT a.l AS l, a.m AS m FROM (SELECT [1, 2, 3]::BIGINT[] AS l, MAP {'a': 1} AS m) a,"
                + " range(11) t(i)",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>"),
                JdbcDecodeCases.opt("m", "meta::pure::metamodel::type::Any", "MAP<VARCHAR, BIGINT>")));
        // structures no layout holds, each cell its carrier: a list of a fixed length, and the lists it holds
        cases.add(Case.of("SELECT [i, i + 1]::BIGINT[2] AS l FROM range(11) t(i)",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>")));
        cases.add(Case.of("SELECT [[i, NULL], []]::BIGINT[][2] AS l FROM range(11) t(i)",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<ARRAY<BIGINT>>")));
        // a list of lists, each held whole
        cases.add(Case.of("SELECT CASE WHEN i % 4 = 1 THEN NULL ELSE [[i, NULL], [], NULL, [i + 1]] END::BIGINT[][] AS l"
                + " FROM range(11) t(i) ORDER BY i",
                JdbcDecodeCases.many("l", "Integer", "ARRAY<ARRAY<BIGINT>>")));
        return cases;
    }

    /** JSON texts lite's writer would write back as they stand. */
    private static final List<String> WRITTEN_AS_THEY_STAND = java.util.Arrays.asList(
            "{\"a\":1}", "[1,2,3]", "\"text\"", null, "{\"a\":{\"b\":[1,{\"c\":null}]},\"d\":\"x\"}", "{}", "[]", "\"\"",
            "1", "-12", "1.5", "true", "false", "null", "\"\\n\\t\\\"\\\\\"", "{\"k\":\"caf\u00e9 \ud83d\ude00\"}",
            "[{\"a\":1,\"b\":\"name-1\"},{\"a\":2,\"b\":null}]", "0.1", "-1.25", "[[],[[]],{}]",
            // a text that spells what DuckDB writes for a double that is no number: a text all the same
            "\"NaN\"", "{\"Infinity\":\"-Infinity\"}", "[\"x NaN y\",\"\"]",
            // a number with a fraction or an exponent: the writer keeps its token, whatever it spells
            "1.50", "1E5", "1.0", "1e5", "1e-7", "0.1234567890123456789", "1.0E10", "[1e999999999]");

    /** JSON texts it would write another way (spaces, other escapes, {@code -0}, a name twice, what DuckDB writes
     *  for a double that is no number), and whole numbers of eighteen digits or more, which it writes as they stand
     *  and the check does not read. */
    private static final List<String> WRITTEN_ANOTHER_WAY = java.util.Arrays.asList(
            "{\"a\": 1}", "[1, 2]", " 1", "\"a\\/b\"", "\"\\u00e9\"", "\"\\u0001\"", "-0",
            "12345678901234567890", "123456789012345678", "{\"a\":1,\"a\":2}",
            "[NaN,Infinity,-Infinity]", "100000000000000000000000", "{\"a\":1}\n", "1e0000000005");

    /** A Variant's cells: every text written as it stands, some of them another way, and the two among each other
     *  (a batch whose cells are all written as they stand is read whole; any other, cell by cell). */
    private static List<Case> variants() {
        List<String> mixed = new ArrayList<>(WRITTEN_AS_THEY_STAND);
        mixed.addAll(WRITTEN_ANOTHER_WAY);
        mixed.addAll(WRITTEN_AS_THEY_STAND);
        List<Case> cases = new ArrayList<>();
        for (List<String> texts : List.of(WRITTEN_AS_THEY_STAND, WRITTEN_ANOTHER_WAY, mixed)) {
            // under a JSON slot the cell is the text lite's writer writes; under none, the text the database holds
            cases.add(Case.of(texts(texts), JdbcDecodeCases.opt("j", VARIANT, "JSON")));
            cases.add(Case.of(texts(texts), JdbcDecodeCases.opt("j", VARIANT, null)));
        }
        cases.add(Case.of("SELECT json_object('a', i, 'b', 'name-' || i) AS j FROM range(5000) t(i)",
                JdbcDecodeCases.col("j", VARIANT, "JSON")));
        cases.add(Case.of("SELECT to_json({'a': i, 'b': [i, NULL], 'c': i / 4})::VARCHAR AS j FROM range(11) t(i)",
                JdbcDecodeCases.col("j", VARIANT, "JSON")));
        return cases;
    }

    /** A value's many elements, one a row under their own slot (a property's values, a class's instances as the
     *  product plans them: a struct a row, its identity fields beside its properties): the kinds a batch holds in
     *  buffers, nulls among them, and more rows than a chunk holds. */
    private static List<Case> valuesOfMany() {
        List<String> mixed = new ArrayList<>(WRITTEN_AS_THEY_STAND);
        mixed.addAll(WRITTEN_ANOTHER_WAY);
        List<Case> cases = new ArrayList<>();
        cases.add(Case.of("SELECT CASE WHEN i % 5 = 1 THEN NULL ELSE i END AS v,"
                + " CASE WHEN i % 4 = 1 THEN NULL ELSE 'name-' || i END AS s, i / 4 AS f, i % 2 = 0 AS b,"
                + " (i / 4)::DECIMAL(10,2) AS d, (i / 8)::DECIMAL(10,3) AS d3,"
                + " TIMESTAMP '2024-01-02 10:30:00.123456' + to_days(i::INTEGER) AS t,"
                + " DATE '2024-01-02' + i::INTEGER AS day FROM range(11) t(i) ORDER BY i",
                JdbcDecodeCases.many("v", "Integer", "BIGINT"), JdbcDecodeCases.many("s", "String", "VARCHAR"),
                JdbcDecodeCases.many("f", "Float", "DOUBLE"), JdbcDecodeCases.many("b", "Boolean", "BOOLEAN"),
                JdbcDecodeCases.many("d", "Decimal", "DECIMAL(10,2)"),
                JdbcDecodeCases.many("d3", "Decimal", "DECIMAL(10,2)"),
                JdbcDecodeCases.many("t", "DateTime", "TIMESTAMP"), JdbcDecodeCases.many("day", "StrictDate", "DATE")));
        cases.add(Case.of("SELECT CASE WHEN i % 4 = 1 THEN NULL ELSE {'name': 'name-' || i, 'age': i,"
                + " 'tags': CASE WHEN i % 3 = 0 THEN NULL ELSE ['t' || i, NULL] END, 'boss': CASE WHEN i % 2 = 0 THEN NULL"
                + " ELSE {'name': 'b', '__id': 'o2', '__type': 't::P'} END, '__id': 'o1#' || i, '__type': 't::P'} END"
                + " AS value FROM range(11) t(i) ORDER BY i",
                JdbcDecodeCases.many("value", "t::P", "STRUCT<name VARCHAR, age BIGINT, tags ARRAY<VARCHAR>,"
                        + " boss STRUCT<name VARCHAR, __id VARCHAR, __type VARCHAR>, __id VARCHAR, __type VARCHAR>")));
        cases.add(Case.of("SELECT {'name': 'name-' || i, 'age': i, '__id': 'o1#' || i, '__type': 't::P'} AS value"
                + " FROM range(5000) t(i)",
                JdbcDecodeCases.many("value", "t::P", "STRUCT<name VARCHAR, age BIGINT, __id VARCHAR, __type VARCHAR>")));
        cases.add(Case.of("SELECT CASE WHEN i % 4 = 1 THEN NULL ELSE MAP {'a': i, 'b': NULL} END::MAP(VARCHAR, BIGINT)"
                + " AS value FROM range(11) t(i) ORDER BY i",
                JdbcDecodeCases.many("value", "meta::pure::metamodel::type::Any", "MAP<VARCHAR, BIGINT>")));
        cases.add(Case.of("SELECT json_object('a', i, 'b', 'name-' || i) AS value FROM range(11) t(i)",
                JdbcDecodeCases.many("value", VARIANT, "JSON")));
        cases.add(Case.of(texts(mixed), JdbcDecodeCases.many("j", VARIANT, "JSON")));
        cases.add(Case.of(texts(mixed), JdbcDecodeCases.many("j", VARIANT, null)));
        cases.add(Case.of("SELECT i AS value FROM range(5000) t(i)", JdbcDecodeCases.many("value", "Integer", "BIGINT")));
        cases.add(Case.of("SELECT 'name-' || i AS value FROM range(5000) t(i) WHERE i % 3 = 0",
                JdbcDecodeCases.many("value", "String", "VARCHAR")));
        return cases;
    }

    /** A list, a struct, a map and a Variant are read whole from DuckDB's vectors where the batch holds their kind
     *  in buffers (the serving path's phase 7, 2026-12-15), and every cell is the cell the driver's read answers:
     *  the same statement read through DuckDB's JDBC driver, which decodes each cell alone, and through the
     *  product's session, in batches of three rows (a chunk's rows from the middle of it) and in batches a whole
     *  chunk fits. */
    @Test
    void aStructureReadWholeAnswersEveryCellAsTheDriversReadDoes() throws Exception {
        List<Case> cases = structures();
        cases.addAll(variants());
        cases.addAll(valuesOfMany());
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:");
                Sessions.Session s = com.legend.testbackend.TestBackends.of(DUCKDB).openSession()) {
            for (Case k : cases) {
                List<List<Object>> driver = JdbcDecodeCases.rows(c, DUCKDB, k.sql(), k.columns());
                assertEquals(driver, JdbcDecodeCases.rows(s, DUCKDB, k.sql(), k.columns()), k.sql());
                assertEquals(driver, JdbcDecodeCases.rows(s, DUCKDB, k.sql(), k.columns(), 4096), k.sql());
            }
        }
    }

    private static final String[] WORDS = {"NaN", "Infinity", "-Infinity", "a", "name-1", " ", "caf\u00e9", "\\n",
            "\\\"", "\\\\", "x y", "", "\ud83d\ude00", "\\u0001", "/", "e", "-"};

    /** A JSON document as a database's writer might write one, no space in it. */
    private static void document(java.util.Random r, int depth, StringBuilder out) {
        switch (r.nextInt(depth > 3 ? 6 : 8)) {
            case 0 -> out.append(r.nextBoolean());
            case 1 -> out.append("null");
            case 2 -> out.append(r.nextInt(2000) - 1000);
            case 3 -> out.append(r.nextInt(100)).append('.').append(r.nextInt(100))
                    .append(r.nextInt(4) == 0 ? "e" + r.nextInt(5) : "");
            case 4, 5 -> string(r, out);
            case 6 -> {
                out.append('[');
                for (int i = r.nextInt(4); i > 0; i--) {
                    document(r, depth + 1, out);
                    out.append(i > 1 ? "," : "");
                }
                out.append(']');
            }
            default -> {
                out.append('{');
                for (int i = r.nextInt(4); i > 0; i--) {
                    out.append('"').append((char) ('a' + i)).append(WORDS[r.nextInt(WORDS.length)]).append("\":");
                    document(r, depth + 1, out);
                    out.append(i > 1 ? "," : "");
                }
                out.append('}');
            }
        }
    }

    private static void string(java.util.Random r, StringBuilder out) {
        out.append('"');
        for (int i = r.nextInt(4); i > 0; i--) {
            out.append(WORDS[r.nextInt(WORDS.length)]);
        }
        out.append('"');
    }

    /** The read of a Variant column whole rests on one fact: a text {@code Json.CompactCheck} calls compact is the
     *  text the cell read answers for it -- the document DuckDB's cell is read as ({@link NonFiniteJson#parse}: a
     *  bare NaN or Infinity is a number there), written by lite's writer. Over generated documents and each damaged
     *  a byte at a time (a space, a quote, a bare token, half a character), every one called compact is that text,
     *  byte for byte; and most documents a database writes are called compact, or the whole read gains nothing. */
    @Test
    void aVariantTextCalledCompactIsTheTextTheCellReadAnswers() {
        com.legend.json.Json.CompactCheck check = new com.legend.json.Json.CompactCheck();
        java.util.Random r = new java.util.Random(20261215);
        byte[] alphabet = "NaIfy-0e.,:[]{} \\\"ntu1\u00e9".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        int written = 0;
        int compact = 0;
        int damagedAndCompact = 0;
        for (int k = 0; k < 3000; k++) {
            StringBuilder out = new StringBuilder();
            document(r, 0, out);
            byte[] bytes = out.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
            written++;
            for (int m = 0; m <= 12; m++) {
                byte[] text = bytes;
                if (m > 0 && bytes.length > 0) {
                    // one byte put in, taken out or changed
                    int at = r.nextInt(bytes.length);
                    byte b = alphabet[r.nextInt(alphabet.length)];
                    int kind = r.nextInt(3);
                    text = new byte[bytes.length + (kind == 0 ? 1 : kind == 1 ? -1 : 0)];
                    System.arraycopy(bytes, 0, text, 0, at);
                    if (kind != 1) {
                        text[at] = b;
                    }
                    System.arraycopy(bytes, at + (kind == 0 ? 0 : 1), text, at + (kind == 1 ? 0 : 1),
                            bytes.length - at - (kind == 0 ? 0 : 1));
                }
                if (!check.compact(text, 0, text.length)) {
                    continue;
                }
                String held = new String(text, java.nio.charset.StandardCharsets.UTF_8);
                assertEquals(held, com.legend.json.Json.toCompact(NonFiniteJson.parse(held)), held);
                org.junit.jupiter.api.Assertions.assertArrayEquals(text,
                        held.getBytes(java.nio.charset.StandardCharsets.UTF_8), held);
                compact += m == 0 ? 1 : 0;
                damagedAndCompact += m == 0 ? 0 : 1;
            }
        }
        assertTrue(compact > written * 9 / 10, compact + " of " + written + " written documents are called compact");
        assertTrue(damagedAndCompact > 500, damagedAndCompact + " damaged documents are called compact");
    }

    /** A Variant's text that is no JSON is refused by the product's read as the driver's read refuses it. */
    @Test
    void aVariantThatIsNoJsonIsRefusedAsTheDriversReadRefusesIt() throws Exception {
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:");
                Sessions.Session s = com.legend.testbackend.TestBackends.of(DUCKDB).openSession()) {
            for (String text : List.of("{\"a\":", "[1,]", "{\"a\":1}{", "\"a\tb\"", "01", "tru",
                    // a number in JSON's grammar whose exponent the reader's exact decimal refuses (the audit of
                    // phase 7, 2026-12-15, M1: these were called compact and answered, a batch of them whole)
                    "1e99999999999", "[1e99999999999]", "{\"a\":1e2147483649}", "1e-2147483648", "1.5e-2147483647",
                    "0e99999999999")) {
                String sql = texts(List.of("{\"a\":1}", text));
                List<ExecutionPlan.Column> columns = List.of(JdbcDecodeCases.opt("j", VARIANT, "JSON"));
                Exception driver = assertThrows(Exception.class, () -> JdbcDecodeCases.rows(c, DUCKDB, sql, columns),
                        text);
                Exception product = assertThrows(Exception.class, () -> JdbcDecodeCases.rows(s, DUCKDB, sql, columns),
                        text);
                assertEquals(driver.getClass(), product.getClass(), text);
                assertEquals(driver.getMessage(), product.getMessage(), text);
            }
        }
    }

    /** A kind of column DuckDB answers: its SQL, and the Pure type and the slot a plan would declare it under. */
    private record Kind(String sql, String type, String slot) {
    }

    private static final String ANY = "meta::pure::metamodel::type::Any";

    /** Every kind of column DuckDB 2.0.1 answers (its C library's type ids, each at least once), with the values
     *  at each kind's ends: a bare NULL is DuckDB 2's all-NULL column ("NULL", type id 36; 1.5 answered an INTEGER),
     *  and a zoned timestamp in nanoseconds its type id 42. */
    private static final List<Kind> KINDS = List.of(
            new Kind("true", "Boolean", "BOOLEAN"), new Kind("NULL", "Integer", "INTEGER"),
            // each kind's least value in parentheses: DuckDB 2 reads -128::TINYINT as -(128::TINYINT), which overflows
            new Kind("(-128)::TINYINT", "Integer", "TINYINT"), new Kind("(-32768)::SMALLINT", "Integer", "SMALLINT"),
            new Kind("(-2147483648)::INTEGER", "Integer", "INTEGER"),
            new Kind("(-9223372036854775808)::BIGINT", "Integer", "BIGINT"),
            new Kind("255::UTINYINT", "Integer", "SMALLINT"), new Kind("65535::USMALLINT", "Integer", "INTEGER"),
            new Kind("4294967295::UINTEGER", "Integer", "BIGINT"),
            new Kind("18446744073709551615::UBIGINT", "Integer", "UBIGINT"),
            new Kind("170141183460469231731687303715884105727::HUGEINT", "Integer", "HUGEINT"),
            new Kind("(-170141183460469231731687303715884105727)::HUGEINT", "Integer", "HUGEINT"),
            new Kind("340282366920938463463374607431768211455::UHUGEINT", "Integer", "UHUGEINT"),
            new Kind("0::BIGNUM", "Integer", "HUGEINT"), new Kind("255::BIGNUM", "Integer", "HUGEINT"),
            new Kind("(-256)::BIGNUM", "Integer", "HUGEINT"),
            new Kind("123456789012345678901234567890123456789012345678901234567890::BIGNUM", "Integer", "HUGEINT"),
            new Kind("(-123456789012345678901234567890123456789012345678901234567890)::BIGNUM", "Integer", "HUGEINT"),
            new Kind("1.5::FLOAT", "Float", "FLOAT"), new Kind("-0.1::DOUBLE", "Float", "DOUBLE"),
            new Kind("'NaN'::DOUBLE", "Float", "DOUBLE"), new Kind("'-Infinity'::DOUBLE", "Float", "DOUBLE"),
            new Kind("-12.5::DECIMAL(4,1)", "Decimal", "DECIMAL(4,1)"),
            new Kind("-12.500::DECIMAL(9,3)", "Decimal", "DECIMAL(9,3)"),
            new Kind("-12.500::DECIMAL(18,3)", "Decimal", "DECIMAL(18,3)"),
            new Kind("-12.5000000000::DECIMAL(38,10)", "Decimal", "DECIMAL(38,10)"),
            new Kind("'café'", "String", "VARCHAR"), new Kind("''", "String", "VARCHAR"),
            new Kind("'ab'::BLOB", "String", "VARCHAR"), new Kind("'\\xAA\\x00'::BLOB", "String", "VARCHAR"),
            new Kind("DATE '2024-01-02'", "StrictDate", "DATE"), new Kind("DATE '0044-03-15'", "StrictDate", "DATE"),
            new Kind("TIME '10:30:00.123456'", "Time", "TIME"),
            new Kind("TIME_NS '10:30:00.123456789'", "Time", "TIME"),
            new Kind("TIMETZ '10:30:00+02'", "Time", "TIME"),
            new Kind("TIMESTAMP '2024-01-02 10:30:00.123456'", "DateTime", "TIMESTAMP"),
            new Kind("TIMESTAMP '1969-12-31 23:59:59.999999'", "DateTime", "TIMESTAMP"),
            new Kind("TIMESTAMP_S '2024-01-02 10:30:00'", "DateTime", "TIMESTAMP"),
            new Kind("TIMESTAMP_MS '1969-12-31 23:59:59.999'", "DateTime", "TIMESTAMP"),
            new Kind("TIMESTAMP_NS '2024-01-02 10:30:00.123456789'", "DateTime", "TIMESTAMP"),
            new Kind("TIMESTAMP_NS '1969-12-31 23:59:59.999999999'", "DateTime", "TIMESTAMP"),
            new Kind("TIMESTAMPTZ '2024-01-02 10:30:00+02'", "DateTime", "TIMESTAMP"),
            new Kind("TIMESTAMPTZ_NS '2024-01-02 10:30:00.123456789+02'", ANY, null),
            new Kind("INTERVAL '1' DAY", "String", "VARCHAR"),
            new Kind("'6ba7b810-9dad-11d1-80b4-00c04fd430c8'::UUID", "String", "VARCHAR"),
            new Kind("'b'::ENUM('a','b')", "String", "VARCHAR"), new Kind("'101'::BIT", "String", "VARCHAR"),
            new Kind("'{\"k\": 1}'::JSON", "meta::pure::metamodel::variant::Variant", "JSON"),
            // a stored Variant in a UNION column, as the product's statement answers it: the dialect ends a whole
            // stored Variant in to_json (its Variant egress), so the read meets JSON, never DuckDB's UNION itself
            new Kind("to_json(union_value(n := 1))", "meta::pure::metamodel::variant::Variant", "JSON"),
            new Kind("to_json(union_value(s := 'a'))", "meta::pure::metamodel::variant::Variant", "JSON"),
            new Kind("[1, NULL, 3]::BIGINT[]", "Integer", "ARRAY<BIGINT>"),
            new Kind("[1, 2]::BIGINT[2]", "Integer", "ARRAY<BIGINT>"),
            new Kind("[['a'], []]::VARCHAR[][]", "String", "ARRAY<ARRAY<VARCHAR>>"),
            new Kind("{'a': 1, 'b': [DATE '2024-01-02']}", "t::P", "STRUCT<a INTEGER, b ARRAY<DATE>>"),
            new Kind("MAP {'a': 1, 'b': NULL}", ANY, "MAP<VARCHAR, INTEGER>"),
            new Kind("union_value(n := 1)", ANY, null), new Kind("1::VARIANT", ANY, null),
            new Kind("'POINT(0 0)'::GEOMETRY", ANY, null));

    /** The ways a plan declares a column over a kind: as the kind's own Pure type and slot, as text, with no slot
     *  under Any (a raw grid's column) and under Integer, and as a Float. */
    private static List<ExecutionPlan.Column> declared(Kind k, int way) {
        return List.of(switch (way) {
            case 0 -> k.slot() != null && k.slot().startsWith("ARRAY") ? JdbcDecodeCases.many("v", k.type(), k.slot())
                    : JdbcDecodeCases.opt("v", k.type(), k.slot());
            case 1 -> JdbcDecodeCases.opt("v", "String", "VARCHAR");
            case 2 -> JdbcDecodeCases.opt("v", ANY, null);
            case 3 -> JdbcDecodeCases.opt("v", "Integer", null);
            default -> JdbcDecodeCases.opt("v", "Float", "DOUBLE");
        });
    }

    private static final String[] WAYS = {"as itself", "as text", "as Any", "as Integer", "as Float"};

    private interface Read {
        List<List<Object>> rows() throws Exception;
    }

    /** What a read answered: each cell's Java class and value, or the refusal's kind and words. A refusal of a cell
     *  for its kind names the Java class that carried it, which is each read's own: its words end before that. */
    private static String answered(Read read) {
        try {
            StringBuilder out = new StringBuilder();
            for (List<Object> row : read.rows()) {
                for (Object cell : row) {
                    out.append(cell == null ? "null" : cell.getClass().getSimpleName() + " " + cell).append("; ");
                }
            }
            return out.toString();
        } catch (Exception e) {
            String words = String.valueOf(e.getMessage());
            int carrier = words.indexOf(", and the driver's value, a ");
            return "REFUSED " + e.getClass().getSimpleName() + ": " + (carrier < 0 ? words : words.substring(0, carrier));
        }
    }

    private static final String NOT_READ = "REFUSED NotImplementedException: DuckDB's %s cell is not read: cast it in"
            + " the SQL to a type the plan reads";

    /**
     * WHERE THE PRODUCT'S READ DOES NOT ANSWER WHAT DUCKDB'S JDBC DRIVER'S READ ANSWERED, each by name: the column
     * and the way it is declared, and what the product's read answers there. Every one is a refusal by name of what
     * that driver answered in a form of its own: its text of a list, a struct or a map under a text slot; a UNION's
     * member and a VARIANT's value read as the column; a GEOMETRY, and DuckDB 2's zoned timestamp in nanoseconds
     * (TIMESTAMPTZ_NS), as its text (and, where that driver refused one for its kind, the refusal in other words). A
     * row here the two reads agree on fails the test, as does a difference that is no row.
     */
    private static final Map<String, String> DIFFERENCES = Map.ofEntries(
            Map.entry("[1, NULL, 3]::BIGINT[] as text", "REFUSED NotImplementedException: DuckDB's BIGINT[] cell is"
                    + " not read as text: a text slot reads a scalar"),
            Map.entry("[1, 2]::BIGINT[2] as text", "REFUSED NotImplementedException: DuckDB's BIGINT[2] cell is not"
                    + " read as text: a text slot reads a scalar"),
            Map.entry("[['a'], []]::VARCHAR[][] as text", "REFUSED NotImplementedException: DuckDB's VARCHAR[][] cell"
                    + " is not read as text: a text slot reads a scalar"),
            Map.entry("{'a': 1, 'b': [DATE '2024-01-02']} as text", "REFUSED NotImplementedException: DuckDB's"
                    + " STRUCT(a INTEGER, b DATE[]) cell is not read as text: a text slot reads a scalar"),
            Map.entry("MAP {'a': 1, 'b': NULL} as text", "REFUSED NotImplementedException: DuckDB's MAP(VARCHAR,"
                    + " INTEGER) cell is not read as text: a text slot reads a scalar"),
            Map.entry("union_value(n := 1) as itself", "REFUSED NotImplementedException: a raw grid's column 'v' of"
                    + " the database's type UNION: no Pure type is named for it (WireTypes)"),
            Map.entry("union_value(n := 1) as Any", "REFUSED NotImplementedException: a raw grid's column 'v' of the"
                    + " database's type UNION: no Pure type is named for it (WireTypes)"),
            Map.entry("union_value(n := 1) as text", "REFUSED NotImplementedException: DuckDB's UNION cell is not"
                    + " read as text: a text slot reads a scalar"),
            Map.entry("union_value(n := 1) as Integer", "REFUSED NotImplementedException: DuckDB's UNION cell is not"
                    + " read: cast it in the SQL to a type the plan reads"),
            Map.entry("union_value(n := 1) as Float", "REFUSED NotImplementedException: DuckDB's UNION cell is not"
                    + " read: cast it in the SQL to a type the plan reads"),
            Map.entry("1::VARIANT as text", NOT_READ.formatted("VARIANT")),
            Map.entry("1::VARIANT as Integer", NOT_READ.formatted("VARIANT")),
            Map.entry("1::VARIANT as Float", NOT_READ.formatted("VARIANT")),
            Map.entry("'POINT(0 0)'::GEOMETRY as text", NOT_READ.formatted("GEOMETRY")),
            Map.entry("'POINT(0 0)'::GEOMETRY as Integer", NOT_READ.formatted("GEOMETRY")),
            Map.entry("'POINT(0 0)'::GEOMETRY as Float", NOT_READ.formatted("GEOMETRY")),
            Map.entry("TIMESTAMPTZ_NS '2024-01-02 10:30:00.123456789+02' as text",
                    NOT_READ.formatted("TIMESTAMPTZ_NS")),
            Map.entry("TIMESTAMPTZ_NS '2024-01-02 10:30:00.123456789+02' as Integer",
                    NOT_READ.formatted("TIMESTAMPTZ_NS")),
            Map.entry("TIMESTAMPTZ_NS '2024-01-02 10:30:00.123456789+02' as Float",
                    NOT_READ.formatted("TIMESTAMPTZ_NS")));

    /**
     * THE PRODUCT'S READ ANSWERS WHAT DUCKDB'S JDBC DRIVER'S READ ANSWERED (the serving path's phase 6, 2026-12-15:
     * DuckDB's sessions are its C library's, read by {@code DuckDbDecode}; the audit of PR #316, M5, asked for this
     * test). Every kind of column DuckDB answers ({@link #KINDS}), declared each way a plan declares one
     * ({@link #declared}), is read through DuckDB's JDBC driver ({@code JdbcDecode}) and through the product's
     * session: the same cell of the same Java class, or the same refusal in the same words, but where
     * {@link #DIFFERENCES} names what the product's read answers instead.
     */
    @Test
    void theSessionsReadAnswersEveryCellAsTheDriversReadDoes() throws Exception {
        java.util.Set<String> differing = new java.util.TreeSet<>();
        List<String> unnamed = new ArrayList<>();
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:");
                Sessions.Session s = com.legend.testbackend.TestBackends.of(DUCKDB).openSession()) {
            for (Kind k : KINDS) {
                String sql = "SELECT " + k.sql() + " AS v";
                for (int way = 0; way < WAYS.length; way++) {
                    List<ExecutionPlan.Column> columns = declared(k, way);
                    String driver = answered(() -> JdbcDecodeCases.rows(c, DUCKDB, sql, columns));
                    String session = answered(() -> JdbcDecodeCases.rows(s, DUCKDB, sql, columns));
                    String row = k.sql() + " " + WAYS[way];
                    String named = DIFFERENCES.get(row);
                    if (named == null) {
                        // every one is read before any fails, so a failure shows them all
                        if (!driver.equals(session)) {
                            unnamed.add(row + ": the driver's read answers <" + driver + ">, the session's <" + session
                                    + ">");
                        }
                    } else {
                        assertEquals(named, session, row);
                        assertTrue(!driver.equals(session), row + " is named a difference, and the two reads agree: "
                                + driver);
                        differing.add(row);
                    }
                }
            }
        }
        assertEquals(List.of(), unnamed, "the two reads differ where no row of DIFFERENCES names it");
        assertEquals(new java.util.TreeSet<>(DIFFERENCES.keySet()), differing, "every named difference was read");
    }

    /** Many rows of every plain kind, their nulls among them, in batches of three rows (a read that crosses each of
     *  DuckDB's chunks in the middle): the product's read answers each row as the driver's read does. And a blob
     *  under a text slot is DuckDB's own text of it, for every byte there is. */
    @Test
    void theSessionsReadAnswersManyRowsAsTheDriversReadDoes() throws Exception {
        String many = "SELECT CASE WHEN i % 5 = 0 THEN NULL ELSE i END AS a, (i * 1.5)::DOUBLE AS f,"
                + " CASE WHEN i % 7 = 0 THEN NULL ELSE 'n' || i END AS s, i % 2 = 0 AS b,"
                + " DATE '2024-01-01' + (i % 400)::INTEGER AS d, TIMESTAMP '1969-12-31 00:00:00' + INTERVAL (i) SECOND AS ts,"
                + " (i / 7)::DECIMAL(18,3) AS n, (i * 1000000007)::HUGEINT AS h, [i, NULL]::BIGINT[] AS l"
                + " FROM range(5000) t(i) ORDER BY i";
        List<ExecutionPlan.Column> columns = List.of(JdbcDecodeCases.opt("a", "Integer", "BIGINT"),
                JdbcDecodeCases.col("f", "Float", "DOUBLE"), JdbcDecodeCases.opt("s", "String", "VARCHAR"),
                JdbcDecodeCases.col("b", "Boolean", "BOOLEAN"), JdbcDecodeCases.col("d", "StrictDate", "DATE"),
                JdbcDecodeCases.col("ts", "DateTime", "TIMESTAMP"), JdbcDecodeCases.col("n", "Decimal", "DECIMAL(18,3)"),
                JdbcDecodeCases.col("h", "Integer", "HUGEINT"), JdbcDecodeCases.many("l", "Integer", "ARRAY<BIGINT>"));
        String bytes = "SELECT unhex(lpad(hex(i), 2, '0')) AS v FROM range(256) t(i) ORDER BY i";
        List<ExecutionPlan.Column> text = List.of(JdbcDecodeCases.col("v", "String", "VARCHAR"));
        try (Connection c = DriverManager.getConnection("jdbc:duckdb:");
                Sessions.Session s = com.legend.testbackend.TestBackends.of(DUCKDB).openSession()) {
            List<List<Object>> driver = JdbcDecodeCases.rows(c, DUCKDB, many, columns);
            assertEquals(5000, driver.size());
            assertEquals(driver, JdbcDecodeCases.rows(s, DUCKDB, many, columns));
            List<List<Object>> blobs = JdbcDecodeCases.rows(c, DUCKDB, bytes, text);
            assertEquals(256, blobs.size());
            assertEquals("\\x00", blobs.get(0).get(0));
            assertEquals("a", blobs.get('a').get(0));
            assertEquals(blobs, JdbcDecodeCases.rows(s, DUCKDB, bytes, text));
        }
    }
}
