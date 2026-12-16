// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.result;

import com.legend.executionplan.ExecutionPlan;

import java.io.IOException;
import java.util.List;

/**
 * Rows into batches (docs/RESULT_BOUNDARY_PROGRAM_2026_10_26.md R8): the session's typed rows, one at a time, gathered
 * into batches of up to {@code capacity} rows and handed to a sink when a batch is full and at the end. Memory is
 * bounded by one batch; a source of one row at a time with a capacity of one is a tick per row. The columns go to the
 * sink first ({@link #start}); {@link #end} hands the last batch, if any, and ends the result.
 */
public final class Batcher {

    /** The rows a batch holds when the caller says nothing: the size at which a columnar writer amortizes its framing,
     *  small enough that a slow row driver's first rows are not held long. */
    public static final int DEFAULT_CAPACITY = 1024;

    private final List<ExecutionPlan.Column> columns;
    private final ResultSink sink;
    private final int capacity;
    private Batch.Builder builder;
    private boolean started;
    private boolean ended;
    /** The units told the sink ({@link #start(List)}), null at a column of none. */
    private List<Batch.@com.legend.base.Nullable Unit> units = List.of();

    public Batcher(List<ExecutionPlan.Column> columns, ResultSink sink, int capacity) {
        this.columns = List.copyOf(columns);
        this.sink = sink;
        this.capacity = capacity;
        this.builder = Batch.builder(this.columns, capacity);
    }

    /** The columns, to the sink, before any row: a host's batches ({@link Batch#hostUnits}). */
    public void start() throws IOException {
        start(Batch.hostUnits(columns));
    }

    /** The columns, to the sink, before any batch, with each timestamp column's unit as its session answers it. */
    public void start(List<Batch.@com.legend.base.Nullable Unit> units) throws IOException {
        if (started) {
            throw new IllegalStateException("a result is started once");
        }
        started = true;
        this.units = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(units));
        sink.columns(columns, units);
    }

    /** One row, its cells in column order. */
    public void row(List<?> cells) throws IOException {
        if (!started || ended) {
            throw new IllegalStateException(started ? "a row after the result's end" : "a row before the columns");
        }
        builder.add(cells);
        if (builder.full()) {
            sink.batch(builder.build());
            builder = Batch.builder(columns, capacity);
        }
    }

    /** A batch a session filled itself (phase 5.1's spike: a JDBC session writes each cell into its column), handed
     *  on as it is; refused between rows added one at a time, whose order it would break. */
    public void batch(Batch batch) throws IOException {
        if (!started || ended) {
            throw new IllegalStateException(started ? "a batch after the result's end" : "a batch before the columns");
        }
        if (builder.size() > 0) {
            throw new IllegalStateException("a filled batch after " + builder.size() + " rows added one at a time");
        }
        if (!batch.units().equals(units)) {
            throw new IllegalArgumentException("a batch in units " + batch.units() + " for a result told " + units);
        }
        if (!batch.columns().equals(columns)) {
            throw new IllegalArgumentException("a batch of columns " + batch.columns().stream()
                    .map(ExecutionPlan.Column::name).toList() + " for a result of " + columns.stream()
                    .map(ExecutionPlan.Column::name).toList());
        }
        sink.batch(batch);
    }

    /** The last rows, if any, then the end. */
    public void end() throws IOException {
        if (!started || ended) {
            throw new IllegalStateException(started ? "a result is ended once" : "an end before the columns");
        }
        ended = true;
        if (builder.size() > 0) {
            sink.batch(builder.build());
        }
        sink.end();
    }
}
