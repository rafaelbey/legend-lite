// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.result;

import com.legend.executionplan.ExecutionPlan;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link ArrowWriterTest}'s round-trip gate over the batches the product's DuckDB session reads (the serving path's
 * phase 7, 2026-12-15): a list, a struct, a map and a Variant column DuckDB's read lays out whole, written from those
 * buffers and read back by pyarrow as the values their JSON rows spell.
 */
@Tag("arrow")
class ArrowWriterDuckDbTest {

    /** The batches the product's DuckDB session reads for {@code sql}, up to {@code capacity} rows each. */
    private static List<Batch> readFromDuckDb(String sql, List<ExecutionPlan.Column> columns, int capacity)
            throws Exception {
        com.legend.model.ConnectionDefinition.DatabaseType type =
                com.legend.model.ConnectionDefinition.DatabaseType.DuckDB;
        List<Batch> out = new ArrayList<>();
        try (com.legend.exec.Sessions.Session session = com.legend.testbackend.TestBackends.of(type).openSession();
                var run = com.legend.base.RunScope.enter()) {
            com.legend.exec.Statements st = session.statements();
            st.check(new ExecutionPlan.Target(new ExecutionPlan.Database.Platform(
                    com.legend.planner.ConnectionPlans.type(type), null), List.of(), List.of(), null,
                    com.legend.testbackend.TestBackends.settings(type), null));
            st.batches(com.legend.testbackend.Unplanned.sql(sql), List.of(), List.of(), columns, capacity, out::add);
        }
        return out;
    }

    private static final String STRUCTURES = "SELECT"
            + " CASE WHEN i % 5 = 1 THEN NULL WHEN i % 5 = 2 THEN [] ELSE [i, NULL, i + 1] END::BIGINT[] AS l,"
            + " CASE WHEN i % 7 = 3 THEN NULL ELSE ['name-' || i, NULL, ''] END AS ls,"
            + " [(i / 4)::DECIMAL(10,2), NULL] AS ld,"
            + " [TIMESTAMP '2024-01-02 10:30:00.123456' + to_days(i::INTEGER), NULL] AS lt,"
            + " [i / 4, NULL] AS lf, [i % 2 = 0, NULL] AS lb, [DATE '2024-01-02' + i::INTEGER, NULL] AS lday,"
            + " CASE WHEN i % 4 = 1 THEN NULL WHEN i % 4 = 2 THEN {'x': NULL, 'y': NULL} ELSE {'x': i, 'y': 'y-' || i}"
            + " END AS st,"
            + " CASE WHEN i % 6 = 5 THEN NULL ELSE [{'x': i, 'y': 'y-' || i}, NULL] END AS lst,"
            + " CASE WHEN i % 4 = 1 THEN NULL WHEN i % 4 = 2 THEN MAP {} ELSE MAP {'a': i, 'b': NULL} END"
            + "::MAP(VARCHAR, BIGINT) AS m,"
            + " CASE WHEN i % 9 = 4 THEN NULL ELSE json_object('a', i, 'b', ['name-' || i, NULL])::VARCHAR END AS j,"
            + " CASE WHEN i % 3 = 0 THEN NULL WHEN i % 3 = 1 THEN '{\"a\": ' || i || '}' ELSE '[1,2]' END AS j2"
            + " FROM range(43) t(i)";

    private static List<ExecutionPlan.Column> structures() {
        return List.of(
                ArrowWriterTest.col("l", "Integer", "ARRAY<BIGINT>", null),
                ArrowWriterTest.col("ls", "String", "ARRAY<VARCHAR>", null),
                ArrowWriterTest.col("ld", "Decimal", "ARRAY<DECIMAL(10,2)>", null),
                ArrowWriterTest.col("lt", "DateTime", "ARRAY<TIMESTAMP>", ExecutionPlan.Precision.INSTANT),
                ArrowWriterTest.col("lf", "Float", "ARRAY<DOUBLE>", null),
                ArrowWriterTest.col("lb", "Boolean", "ARRAY<BOOLEAN>", null),
                ArrowWriterTest.col("lday", "StrictDate", "ARRAY<DATE>", ExecutionPlan.Precision.DAY),
                ArrowWriterTest.col("st", "Any", "STRUCT<x BIGINT, y VARCHAR>", null),
                ArrowWriterTest.col("lst", "Any", "ARRAY<STRUCT<x BIGINT, y VARCHAR>>", null),
                ArrowWriterTest.col("m", "Any", "MAP<VARCHAR,BIGINT>", null),
                ArrowWriterTest.col("j", RowDecode.VARIANT, "JSON", null),
                ArrowWriterTest.col("j2", RowDecode.VARIANT, "JSON", null));
    }

    /** What DuckDB's read lays out whole (the serving path's phase 7, 2026-12-15: a list's ends and its elements a
     *  column of their own, a struct's fields a column each, a map's keys and values, a Variant's text as DuckDB
     *  holds it) is written from those buffers, and pyarrow reads the values the JSON rows spell: lists of every
     *  kind a batch holds in buffers and of one a cell carries, null structures, empty ones, null items, in batches
     *  whose rows are and are not a multiple of eight. The same rows as carriers, cell by cell, read back the same. */
    @Test
    void aStructureReadWholeFromDuckDbCarriesTheSameValuesAsItsJsonRows() throws Exception {
        List<ExecutionPlan.Column> columns = structures();
        for (int capacity : new int[] {16, 4096}) {
            List<Batch> whole = readFromDuckDb(STRUCTURES, columns, capacity);
            assertEquals(capacity == 16 ? 3 : 1, whole.size());
            Batch first = whole.get(0);
            // held whole, not as a carrier a cell: the writer's road is the buffers' own
            for (int c = 0; c < 7; c++) {
                assertTrue(first.vector(c) instanceof Batch.Lists, columns.get(c).name());
            }
            assertTrue(first.vector(7) instanceof Batch.Structs);
            assertTrue(first.vector(8) instanceof Batch.Lists lists && lists.elements instanceof Batch.Structs);
            assertTrue(first.vector(9) instanceof Batch.Maps);
            assertTrue(first.vector(10) instanceof Batch.Utf8);
            // a Variant column with a cell lite's writer would write another way: each cell its carrier
            assertTrue(first.vector(11) instanceof Batch.Cells);
            ArrowWriterTest.matches(columns, first.units(), whole);
            List<Batch> carried = new ArrayList<>();
            for (Batch b : whole) {
                List<List<Object>> rows = new ArrayList<>();
                for (int r = 0; r < b.size(); r++) {
                    rows.add(new ArrayList<>(b.row(r)));
                }
                carried.add(ArrowWriterTest.batch(columns, rows));
            }
            ArrowWriterTest.matches(columns, carried);
        }
    }

    private static ExecutionPlan.Column many(String name, String type, String slot, ExecutionPlan.Precision p) {
        return new ExecutionPlan.Column(name, type, new ExecutionPlan.Multiplicity(0, null), slot, null, p);
    }

    private static final String MANY = "SELECT CASE WHEN i % 5 = 1 THEN NULL ELSE i END AS v,"
            + " CASE WHEN i % 4 = 1 THEN NULL ELSE 'name-' || i END AS s, i / 4 AS f, i % 2 = 0 AS b,"
            + " (i / 4)::DECIMAL(10,2) AS d, TIMESTAMP '2024-01-02 10:30:00.123456' + to_days(i::INTEGER) AS t,"
            + " CASE WHEN i % 4 = 1 THEN NULL ELSE {'x': i, 'y': 'y-' || i} END AS st,"
            + " json_object('a', i, 'b', 'name-' || i)::VARCHAR AS j FROM range(43) t(i)";

    /** A value's many elements, one a row under their own slot (a property's values, a class's instances as
     *  structs), are read whole as a relation's column is: the slot and DuckDB's type decide how a cell is read,
     *  never the column's multiplicity (2026-12-15: until then each was a carrier a cell). pyarrow reads the values
     *  the JSON rows spell, from the buffers and from the same rows as carriers. */
    @Test
    void aValuesManyElementsReadWholeFromDuckDbCarryTheSameValuesAsTheirJsonRows() throws Exception {
        List<ExecutionPlan.Column> columns = List.of(many("v", "Integer", "BIGINT", null),
                many("s", "String", "VARCHAR", null), many("f", "Float", "DOUBLE", null),
                many("b", "Boolean", "BOOLEAN", null), many("d", "Decimal", "DECIMAL(10,2)", null),
                many("t", "DateTime", "TIMESTAMP", ExecutionPlan.Precision.INSTANT),
                many("st", "Any", "STRUCT<x BIGINT, y VARCHAR>", null), many("j", RowDecode.VARIANT, "JSON", null));
        for (int capacity : new int[] {16, 4096}) {
            List<Batch> whole = readFromDuckDb(MANY, columns, capacity);
            Batch first = whole.get(0);
            assertTrue(first.vector(0) instanceof Batch.Longs);
            assertTrue(first.vector(1) instanceof Batch.Utf8);
            assertTrue(first.vector(2) instanceof Batch.Doubles);
            assertTrue(first.vector(3) instanceof Batch.Booleans);
            assertTrue(first.vector(4) instanceof Batch.Decimals);
            assertTrue(first.vector(5) instanceof Batch.Timestamps);
            assertTrue(first.vector(6) instanceof Batch.Structs);
            assertTrue(first.vector(7) instanceof Batch.Utf8);
            ArrowWriterTest.matches(columns, first.units(), whole);
            List<Batch> carried = new ArrayList<>();
            for (Batch b : whole) {
                List<List<Object>> rows = new ArrayList<>();
                for (int r = 0; r < b.size(); r++) {
                    rows.add(new ArrayList<>(b.row(r)));
                }
                carried.add(ArrowWriterTest.batch(columns, rows));
            }
            ArrowWriterTest.matches(columns, carried);
        }
    }

    /** An answer of no rows names the same columns as one of some: the batch DuckDB's read hands for it holds each
     *  structure whole, its parts not laid out, and is written as a stream pyarrow reads no rows from. */
    @Test
    void aStructureReadWholeFromDuckDbWithNoRowsIsAStreamOfItsColumns() throws Exception {
        List<ExecutionPlan.Column> columns = structures();
        List<Batch> none = readFromDuckDb(STRUCTURES + " WHERE i < 0", columns, 16);
        assertEquals(1, none.size());
        assertEquals(0, none.get(0).size());
        ArrowWriterTest.matches(columns, none.get(0).units(), none);
    }
}
