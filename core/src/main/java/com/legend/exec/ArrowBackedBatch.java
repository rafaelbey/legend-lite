// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.ExecutionPlan;
import com.legend.result.ArrowWriter;
import com.legend.result.Batch;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

/**
 * AN ARROW-BACKED BATCH (spike S2 of docs/ARROW_DATA_PATH_PLAN_2026_12_06.md, decision 1 PROPOSED, 2026-12-08; the
 * ruling of 2026-10-26, docs/RESULT_BOUNDARY_PROGRAM_2026_10_26.md §2 and §8 item 4: "an Arrow-backed batch implements
 * the same accessor and no writer changes ... never in the compiler or the native image"): a source's Arrow buffers held
 * as they are, behind {@link Batch}'s one accessor ({@link Batch.Representation}). It is exec's, never the result
 * library's: the result library compiles into the WebAssembly planner and the native compiler, and exec into neither.
 * The writers read it as any batch ({@link Batch#get}, {@link Batch#isNull}); the Arrow writer frames its buffers as
 * they are ({@link Batch#arrowColumns}). A cell is read from the buffer as the carrier the session would have handed
 * ({@code Long}, {@code Double}, {@code Boolean}, {@code String}): carriage, nothing computed.
 *
 * <p>The spike's kinds only: int64, float64, bool and utf8, each with its validity buffer (empty: no null), one array
 * per column, its offset zero. Any other kind, a kind other than the one the column's slot is written as
 * ({@link ArrowWriter#kind}), a node or buffer count that is not the kind's, or a buffer shorter than its rows is
 * refused by name where the batch is made.
 */
public final class ArrowBackedBatch implements Batch.Representation {

    /** The kinds this spike holds. */
    private static final Set<ArrowWriter.Kind> HELD = Set.of(ArrowWriter.Kind.INT64, ArrowWriter.Kind.FLOAT64,
            ArrowWriter.Kind.BOOLS, ArrowWriter.Kind.TEXT);

    private final List<Batch.ArrowColumn> columns;
    /** Each column's buffers, little-endian views from their position: validity, then the kind's own. */
    private final ByteBuffer[][] buffers;
    private final ArrowWriter.Kind[] kinds;

    private ArrowBackedBatch(List<Batch.ArrowColumn> columns, ByteBuffer[][] buffers, ArrowWriter.Kind[] kinds) {
        this.columns = columns;
        this.buffers = buffers;
        this.kinds = kinds;
    }

    /** A batch of {@code rows} rows of {@code plan}'s columns, each held as the Arrow buffers {@code held} gives in
     *  column order; refused by name where the buffers are not what the column is written as. */
    public static Batch of(List<ExecutionPlan.Column> plan, int rows, List<Batch.ArrowColumn> held) {
        if (held.size() != plan.size()) {
            throw new IllegalArgumentException("Arrow buffers for " + held.size() + " columns; the plan has "
                    + plan.size() + " " + plan.stream().map(ExecutionPlan.Column::name).toList());
        }
        ByteBuffer[][] buffers = new ByteBuffer[held.size()][];
        ArrowWriter.Kind[] kinds = new ArrowWriter.Kind[held.size()];
        for (int i = 0; i < held.size(); i++) {
            ExecutionPlan.Column c = plan.get(i);
            Batch.ArrowColumn a = held.get(i);
            ArrowWriter.Kind kind = a.kind();
            if (!HELD.contains(kind)) {
                throw refused(c, "is held as " + kind + " buffers, which an Arrow-backed batch does not hold yet"
                        + " (int64, float64, bool and utf8 only)");
            }
            if (kind != ArrowWriter.kind(c)) {
                throw refused(c, "is held as " + kind + " buffers; its slot is written as " + ArrowWriter.kind(c));
            }
            if (a.nodes().size() != 1) {
                throw refused(c, "has " + a.nodes().size() + " array nodes; a flat column has one");
            }
            Batch.ArrowColumn.Node node = a.nodes().get(0);
            if (node.length() != rows) {
                throw refused(c, "holds " + node.length() + " values in a batch of " + rows + " rows");
            }
            int expected = kind == ArrowWriter.Kind.TEXT ? 3 : 2;
            if (a.buffers().size() != expected) {
                throw refused(c, "has " + a.buffers().size() + " buffers; " + kind + " has " + expected);
            }
            ByteBuffer[] views = new ByteBuffer[expected];
            for (int b = 0; b < expected; b++) {
                views[b] = a.buffers().get(b).slice().order(ByteOrder.LITTLE_ENDIAN);
            }
            int bitmap = (rows + 7) >>> 3;
            if (views[0].remaining() == 0 ? node.nullCount() != 0 : views[0].remaining() < bitmap) {
                throw refused(c, "has a validity buffer of " + views[0].remaining() + " bytes for " + rows + " rows and "
                        + node.nullCount() + " nulls");
            }
            int width = switch (kind) {
                case INT64, FLOAT64 -> 8 * rows;
                case BOOLS -> bitmap;
                default -> 4 * (rows + 1);
            };
            if (views[1].remaining() < width) {
                throw refused(c, "has a " + views[1].remaining() + "-byte values buffer for " + rows + " rows");
            }
            if (kind == ArrowWriter.Kind.TEXT && views[2].remaining() < views[1].getInt(4 * rows)) {
                throw refused(c, "has " + views[2].remaining() + " bytes of text; its offsets end at "
                        + views[1].getInt(4 * rows));
            }
            buffers[i] = views;
            kinds[i] = kind;
        }
        return Batch.of(plan, rows, new ArrowBackedBatch(List.copyOf(held), buffers, kinds));
    }

    @Override
    public boolean isNull(int row, int column) {
        ByteBuffer validity = buffers[column][0];
        return validity.remaining() != 0 && !bit(validity, row);
    }

    @Override
    public @com.legend.base.Nullable Object get(int row, int column) {
        if (isNull(row, column)) {
            return null;
        }
        ByteBuffer values = buffers[column][1];
        return switch (kinds[column]) {
            case INT64 -> (Object) values.getLong(8 * row);
            case FLOAT64 -> (Object) values.getDouble(8 * row);
            case BOOLS -> (Object) bit(values, row);
            case TEXT -> text(values, buffers[column][2], row);
            default -> throw new IllegalStateException("an Arrow-backed batch holds no " + kinds[column] + " column");
        };
    }

    @Override
    public int tag(int row, int column, ExecutionPlan.Column c) {
        throw new IllegalStateException("column '" + c.name() + "' (" + c.type() + ", slot " + c.slot()
                + ") carries no tag: an Arrow-backed batch holds no tagged column");
    }

    @Override
    public List<Batch.ArrowColumn> arrowColumns() {
        return columns;
    }

    /** Bit {@code i} of a bitmap, least significant bit first. */
    private static boolean bit(ByteBuffer bits, int i) {
        return (bits.get(i >>> 3) & (1 << (i & 7))) != 0;
    }

    /** Row {@code row}'s text: the UTF-8 bytes between its two offsets. */
    private static String text(ByteBuffer offsets, ByteBuffer data, int row) {
        int from = offsets.getInt(4 * row);
        byte[] bytes = new byte[offsets.getInt(4 * (row + 1)) - from];
        data.get(from, bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    private static IllegalArgumentException refused(ExecutionPlan.Column c, String why) {
        return new IllegalArgumentException("column '" + c.name() + "' (" + c.type() + ", slot " + c.slot() + ") " + why);
    }

    @Override
    public String toString() {
        return "ArrowBackedBatch" + java.util.Arrays.toString(kinds);
    }
}
