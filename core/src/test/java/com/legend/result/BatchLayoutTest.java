// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.result;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.executionplan.ExecutionPlan;
import com.legend.values.PureDateLiteral;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ReadOnlyBufferException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * PHASE 5.1'S SPIKE, PROOFS 1 TO 3 (docs/records/serving-path-5-1-batch-spike-2026-12-14/PROOF.md): the batch's scalar
 * columns in Arrow's layout, each byte checked against Arrow's layout written by hand; zeros under a null slot; every
 * cell read back as the carrier it went in as; the whole column's read read-only; the columns that stay an object a
 * cell; and a cell past its column's form held beside it, read back exactly and refused by the Arrow writer as before.
 */
class BatchLayoutTest {

    private static ExecutionPlan.Column col(String name, String type, String slot) {
        boolean many = slot.startsWith("ARRAY<");
        return new ExecutionPlan.Column(name, type, new ExecutionPlan.Multiplicity(0, many ? null : 1), slot, null,
                null);
    }

    private static Batch batch(List<ExecutionPlan.Column> columns, List<Batch.Unit> units, List<List<Object>> rows) {
        Batch.Builder b = Batch.builder(columns, units, rows.size());
        for (List<Object> r : rows) {
            b.add(r);
        }
        return b.build();
    }

    private static List<Object> row(Object... cells) {
        return new ArrayList<>(Arrays.asList(cells));
    }

    private static byte[] bytes(ByteBuffer b) {
        byte[] out = new byte[b.remaining()];
        b.duplicate().get(out);
        return out;
    }

    private static byte[] longs(long... values) {
        ByteBuffer b = ByteBuffer.allocate(8 * values.length).order(ByteOrder.LITTLE_ENDIAN);
        for (long v : values) {
            b.putLong(v);
        }
        return b.array();
    }

    private static PureDateLiteral instant(String iso) {
        return PureDateLiteral.fromDatabaseTimestamp(LocalDateTime.parse(iso));
    }

    @Test
    void eachScalarKindIsArrowsLayoutAndReadsBackItsCarrier() {
        List<ExecutionPlan.Column> columns = List.of(
                col("id", "Integer", "BIGINT"),
                col("bucket", "Integer", "INTEGER"),
                col("f", "Float", "DOUBLE"),
                col("flag", "Boolean", "BOOLEAN"),
                col("amount", "Decimal", "DECIMAL(18,2)"),
                col("big", "Integer", "HUGEINT"),
                col("day", "StrictDate", "DATE"),
                col("ts", "DateTime", "TIMESTAMP"),
                col("name", "String", "VARCHAR"));
        List<Batch.Unit> units = Arrays.asList(null, null, null, null, null, null, null, Batch.Unit.MICRO, null);
        BigInteger past64 = BigInteger.ONE.shiftLeft(70).negate();
        List<List<Object>> rows = List.of(
                row(1L, 5L, 1.5, true, new BigDecimal("12.30"), 7L, PureDateLiteral.fromLocalDate(LocalDate.of(1970, 1, 2)),
                        instant("2024-01-01T10:30:00.000001"), "a"),
                row(2L, null, null, null, null, null, null, null, null),
                row(3L, 7L, -2.0, false, new BigDecimal("-0.01"), past64,
                        PureDateLiteral.fromLocalDate(LocalDate.of(1969, 12, 31)), instant("1969-12-31T23:59:59"),
                        "héllo"));
        Batch b = batch(columns, units, rows);

        assertEquals(List.of(Batch.Layout.INT64, Batch.Layout.INT64, Batch.Layout.FLOAT64, Batch.Layout.BOOL,
                Batch.Layout.DECIMAL128, Batch.Layout.DECIMAL128, Batch.Layout.DATE32, Batch.Layout.TIMESTAMP,
                Batch.Layout.UTF8), List.of(b.layout(0), b.layout(1), b.layout(2), b.layout(3), b.layout(4),
                b.layout(5), b.layout(6), b.layout(7), b.layout(8)));

        // every cell read back exactly (a BigDecimal's scale too: equals compares it)
        for (int r = 0; r < rows.size(); r++) {
            assertEquals(rows.get(r), b.row(r), "row " + r);
        }

        // int64: no bitmap where nothing is null; 8 bytes a value
        assertEquals(0, b.validity(0).remaining());
        assertArrayEquals(longs(1, 2, 3), bytes(b.values(0)));
        // a null slot: its bit clear, its bytes zero
        assertArrayEquals(new byte[] {0b101}, bytes(b.validity(1)));
        assertArrayEquals(longs(5, 0, 7), bytes(b.values(1)));
        assertEquals(1, b.nullCount(1));
        // float64
        ByteBuffer f = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN).putDouble(1.5).putDouble(0).putDouble(-2.0);
        assertArrayEquals(f.array(), bytes(b.values(2)));
        // bool: a bit a value, the null's bit and value clear
        assertArrayEquals(new byte[] {0b101}, bytes(b.validity(3)));
        assertArrayEquals(new byte[] {0b001}, bytes(b.values(3)));
        // decimal128(18, 2): the unscaled digits at the column's scale, two's complement, little-endian
        byte[] dec = new byte[48];
        dec[0] = (byte) 1230;
        dec[1] = (byte) (1230 >> 8);
        Arrays.fill(dec, 32, 48, (byte) -1);
        dec[32] = (byte) -1;   // -1 unscaled
        assertArrayEquals(dec, bytes(b.values(4)));
        assertArrayEquals(new int[] {18, 2}, b.decimal(4));
        // HUGEINT as decimal128(38, 0): a long and a BigInteger past 63 bits, read back as the carriers they were
        assertEquals(7L, b.get(0, 5));
        assertEquals(past64, b.get(2, 5));
        assertArrayEquals(new int[] {38, 0}, b.decimal(5));
        // date32: days since the epoch
        ByteBuffer days = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(1).putInt(0).putInt(-1);
        assertArrayEquals(days.array(), bytes(b.values(6)));
        // timestamp in the column's unit
        assertEquals(Batch.Unit.MICRO, b.unit(7));
        long micros = LocalDateTime.parse("2024-01-01T10:30:00").toEpochSecond(ZoneOffset.UTC) * 1_000_000L + 1;
        assertArrayEquals(longs(micros, 0, -1_000_000L), bytes(b.values(7)));
        // utf8: n + 1 offsets, the bytes end to end (é is two bytes), a null spanning nothing
        ByteBuffer offsets = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(1).putInt(1)
                .putInt(7);
        assertArrayEquals(offsets.array(), bytes(b.offsets(8)));
        assertArrayEquals("ahéllo".getBytes(java.nio.charset.StandardCharsets.UTF_8), bytes(b.values(8)));

        // the whole column's read is read-only
        assertThrows(ReadOnlyBufferException.class, () -> b.values(0).putLong(0, 9));
        assertThrows(ReadOnlyBufferException.class, () -> b.validity(1).put(0, (byte) 0));
        assertThrows(ReadOnlyBufferException.class, () -> b.offsets(8).putInt(0, 9));
        for (int c = 0; c < b.width(); c++) {
            assertFalse(b.held(c), "column " + c + " holds nothing beside it");
        }
    }

    @Test
    void theColumnsThatStayAnObjectACell() {
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("xs", "Integer", "ARRAY<BIGINT>")));
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("s", "meta::X", "STRUCT<A BIGINT>")));
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("m", "Map", "MAP<VARCHAR, BIGINT>")));
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("d", "Decimal", "DECIMAL")));
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("d", "Decimal", "DECIMAL_TEXT")));
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("w", "Date", "TEMPORAL_TEXT")));
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("t", "StrictTime", "TIME")));
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(col("j", "meta::X", "JSON")));
        // a variant's cell is the JSON text the database built: a text
        assertEquals(Batch.Layout.UTF8, Batch.layoutOf(col("v", RowDecode.VARIANT, "JSON")));
        assertEquals(Batch.Layout.TAGGED, Batch.layoutOf(col("u", "Any", "TAGGED<Integer:BIGINT,String:VARCHAR>")));
        // a type this writer has no Arrow type for is held an object a cell, not refused at the batch
        assertEquals(Batch.Layout.OBJECT, Batch.layoutOf(new ExecutionPlan.Column("n", "Number",
                new ExecutionPlan.Multiplicity(1, 1), null, null, null)));
        // a text under a numeric slot is the column's own text
        assertEquals(Batch.Layout.UTF8, Batch.layoutOf(col("s", "String", "INTEGER")));
    }

    @Test
    void aCellPastItsColumnsFormIsHeldBesideItAndReadBackExactly() {
        List<ExecutionPlan.Column> columns = List.of(
                col("id", "Integer", "BIGINT"),
                col("amount", "Decimal", "DECIMAL(18,2)"),
                col("ns", "DateTime", "TIMESTAMP"),
                col("us", "DateTime", "TIMESTAMP"),
                col("name", "String", "VARCHAR"));
        List<Batch.Unit> units = Arrays.asList(null, null, Batch.Unit.NANO, Batch.Unit.MICRO, null);
        BigInteger past63 = BigInteger.ONE.shiftLeft(63);
        BigDecimal fewerPlaces = new BigDecimal("1.5");
        PureDateLiteral lastDay = instant("9999-12-31T00:00:00");
        PureDateLiteral nanosecond = instant("2024-01-01T00:00:00.000000001");
        String unpaired = "a\uD800b";
        Batch b = batch(columns, units, List.of(
                row(past63, fewerPlaces, lastDay, nanosecond, unpaired),
                row(1L, new BigDecimal("2.00"), instant("2024-01-01T00:00:00"), lastDay, "ok")));

        assertEquals(past63, b.get(0, 0));
        assertEquals(fewerPlaces, b.get(0, 1));
        assertEquals(1, ((BigDecimal) b.get(0, 1)).scale(), "a cell at another scale keeps its own");
        assertEquals(lastDay, b.get(0, 2), "past a nanosecond's range: held");
        assertEquals(nanosecond, b.get(0, 3), "finer than a microsecond: held");
        assertEquals(unpaired, b.get(0, 4), "no UTF-8 holds an unpaired surrogate: held");
        assertEquals(lastDay, b.get(1, 3), "9999-12-31 fits a microsecond column");
        for (int c = 0; c < b.width(); c++) {
            assertTrue(b.held(c), "column " + c + " holds a cell beside it");
        }
        // a held cell's bytes in the column are zero
        assertArrayEquals(longs(0, 1), bytes(b.values(0)));

        // the Arrow writer refuses them as it did before the batch held them (an int64 holds no BigInteger)
        ArrowWriter w = new ArrowWriter(new ByteArrayOutputStream(), Map.of());
        IllegalStateException refused = assertThrows(IllegalStateException.class, () -> {
            w.columns(List.of(columns.get(0)));
            Batch.Builder one = Batch.builder(List.of(columns.get(0)), 1);
            one.add(List.of(past63));
            w.batch(one.build());
        });
        assertTrue(refused.getMessage().contains("is not what an int64 holds"), refused.getMessage());
    }

    @Test
    void theFillACellAtATimeWritesTheSameBytesAndRefusesAMisuse() {
        List<ExecutionPlan.Column> columns = List.of(col("id", "Integer", "BIGINT"), col("f", "Float", "DOUBLE"),
                col("flag", "Boolean", "BOOLEAN"), col("day", "StrictDate", "DATE"), col("ts", "DateTime", "TIMESTAMP"),
                col("name", "String", "VARCHAR"));
        List<Batch.Unit> units = Arrays.asList(null, null, null, null, Batch.Unit.MICRO, null);
        Batch.Builder fill = Batch.builder(columns, units, 2);
        fill.setLong(0, 1L);
        fill.setDouble(1, 1.5);
        fill.setBoolean(2, true);
        fill.setDay(3, LocalDate.of(1970, 1, 2));
        fill.setTimestamp(4, LocalDateTime.parse("2024-01-01T10:30:00.000001"));
        fill.set(5, "a");
        fill.endRow();
        for (int i = 0; i < columns.size(); i++) {
            fill.setNull(i);
        }
        fill.endRow();
        Batch filled = fill.build();
        Batch added = batch(columns, units, List.of(
                row(1L, 1.5, true, PureDateLiteral.fromLocalDate(LocalDate.of(1970, 1, 2)),
                        instant("2024-01-01T10:30:00.000001"), "a"),
                row(null, null, null, null, null, null)));
        for (int c = 0; c < columns.size(); c++) {
            assertArrayEquals(bytes(added.values(c)), bytes(filled.values(c)), "column " + c);
            assertArrayEquals(bytes(added.validity(c)), bytes(filled.validity(c)), "column " + c);
        }
        assertEquals(added.row(0), filled.row(0));
        // a nanosecond under a microsecond column is held as the database's timestamp, never cut
        Batch.Builder fine = Batch.builder(List.of(columns.get(4)), List.of(Batch.Unit.MICRO), 1);
        fine.setTimestamp(0, LocalDateTime.parse("2024-01-01T10:30:00.000000001"));
        fine.endRow();
        Batch held = fine.build();
        assertTrue(held.held(0));
        assertEquals(instant("2024-01-01T10:30:00.000000001"), held.get(0, 0));

        Batch.Builder misuse = Batch.builder(columns, units, 2);
        assertThrows(IllegalStateException.class, () -> misuse.setDouble(0, 1.0), "a long column takes no double");
        misuse.setLong(0, 1L);
        assertThrows(IllegalStateException.class, () -> misuse.setLong(0, 2L), "a column is set once a row");
        assertThrows(IllegalStateException.class, misuse::endRow, "a row ends with every column set");
    }

    @Test
    void aTimestampColumnTakesItsUnitAndNothingElseDoes() {
        ExecutionPlan.Column ts = col("ts", "DateTime", "TIMESTAMP");
        ExecutionPlan.Column id = col("id", "Integer", "BIGINT");
        assertThrows(NullPointerException.class, () -> Batch.builder(List.of(ts), Arrays.asList((Batch.Unit) null), 1));
        assertThrows(IllegalArgumentException.class, () -> Batch.builder(List.of(id), List.of(Batch.Unit.MICRO), 1));
        Batch.Builder host = Batch.builder(List.of(ts, id), 1);
        host.add(List.of(instant("2024-01-01T00:00:00.123456789"), 1L));
        Batch b = host.build();
        assertEquals(Batch.Unit.NANO, b.unit(0), "a host's carriers hold nine digits: nanoseconds");
        assertFalse(b.held(0));
        assertEquals(Batch.Unit.NANO, Batch.builder(b.columns(), b.units(), 1).build().unit(0),
                "a builder of a batch's units keeps them");
        assertThrows(IllegalStateException.class, () -> b.unit(1));
    }
}
