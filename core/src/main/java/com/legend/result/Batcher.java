// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.result;

import com.legend.executionplan.ExecutionPlan;

import java.io.IOException;
import java.util.List;

/**
 * A result's one hand to its sink (docs/RESULT_BOUNDARY_PROGRAM_2026_10_26.md R8; the serving path's phase 5,
 * 2026-12-15): the columns first; then each batch as its reader filled it ({@link #batch}); then the end
 * ({@link #end}), exactly in that order. The columns go once the result's reader has answered -- its first batch, or
 * its end -- so a statement the database refuses has written nothing to the sink, and the first batch has said the
 * unit each timestamp column is held in (ruling D20); a caller that wants them sooner says so ({@link #start}).
 * Memory is bounded by the reader's one batch. There is no row a time here: a reader fills a {@link Batch.Builder}
 * and hands its batches on.
 */
public final class Batcher {

    /** The rows a batch holds when the caller says nothing: the size at which a columnar writer amortizes its framing,
     *  small enough that a slow row driver's first rows are not held long. */
    public static final int DEFAULT_CAPACITY = 1024;

    private final List<ExecutionPlan.Column> columns;
    private final ResultSink sink;
    private boolean started;
    private boolean ended;

    public Batcher(List<ExecutionPlan.Column> columns, ResultSink sink) {
        this.columns = List.copyOf(columns);
        this.sink = sink;
    }

    /** The columns, to the sink, now: before the result's reader has answered a row, so before any batch says how
     *  its columns are held -- as carriers, a nanosecond each ({@link Batch#carried}). */
    public void start() throws IOException {
        start(Batch.carried(columns.size()));
    }

    private void start(List<Batch.Unit> units) throws IOException {
        if (started) {
            throw new IllegalStateException("a result is started once");
        }
        started = true;
        sink.columns(columns, units);
    }

    /** The result's next rows, as their reader filled them, after the columns. The first batch says how the columns
     *  are held ({@link Batch#units}), which goes to the sink with the columns; a batch of no row is handed to nobody
     *  (a reader whose statement answers no row hands one, to say that). */
    public void batch(Batch batch) throws IOException {
        if (ended) {
            throw new IllegalStateException("a batch after the result's end");
        }
        if (!started) {
            start(batch.units());
        }
        if (batch.size() > 0) {
            sink.batch(batch);
        }
    }

    /** The end, after the columns. */
    public void end() throws IOException {
        if (ended) {
            throw new IllegalStateException("a result is ended once");
        }
        if (!started) {
            start();
        }
        ended = true;
        sink.end();
    }
}
