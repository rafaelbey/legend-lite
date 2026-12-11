// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.result;

import com.legend.executionplan.ExecutionPlan;
import com.legend.json.Json;

import java.io.IOException;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

/**
 * THE STREAMED-JSON SPIKE'S SHADOW (scratch only, never lands: docs/records/json-stream-spike-2026-12-11/README.md, R1
 * (c)): every writer {@link Output#writerFor} makes is shadowed by today's typed-rows build (a verbatim copy of
 * {@code server.LiteV1Planning.Answered}, which the result package may not call) and the streaming
 * {@link TypedRowsWriter}, both fed the same columns and batches, their texts compared at the end. A difference is
 * counted and printed, never thrown. The counts are printed when the JVM exits.
 */
public final class SpikeShadow implements ResultSink {

    /** Off for the allocation row (R3). */
    public static volatile boolean on = true;

    private static final int MAX_ROWS = 50_000;
    private static final java.util.concurrent.atomic.AtomicLong COMPARED = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong MISMATCHED = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong SKIPPED = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong REFUSED_ALIKE = new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong ROWS = new java.util.concurrent.atomic.AtomicLong();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> System.err.println("[json-spike] compared="
                + COMPARED.get() + " mismatched=" + MISMATCHED.get() + " skipped=" + SKIPPED.get()
                + " refusedAlike=" + REFUSED_ALIKE.get() + " rows=" + ROWS.get())));
    }

    private final ResultSink inner;
    private final Answered old;
    private final StringWriter streamedText = new StringWriter();
    private final TypedRowsWriter streamed;
    private @com.legend.base.Nullable String oldFailure;
    private @com.legend.base.Nullable String newFailure;
    private long rows;
    private boolean skipped;

    private SpikeShadow(ResultSink inner, ExecutionPlan.TdsResult.Shape shape, java.util.UUID execution) {
        this.inner = inner;
        this.old = new Answered();
        this.old.answers(Answer.unstated(shape, execution));
        this.streamed = new TypedRowsWriter(streamedText, shape);
    }

    static ResultSink wrap(ResultSink inner, Answer answer) {
        return on ? new SpikeShadow(inner, answer.shape(), answer.execution()) : inner;
    }

    @Override
    public void answers(Answer answer) {
        inner.answers(answer);
    }

    @Override
    public void columns(List<ExecutionPlan.Column> columns) throws IOException {
        try {
            old.columns(columns);
        } catch (RuntimeException e) {
            oldFailure = oldFailure != null ? oldFailure : e.getClass().getName() + ": " + e.getMessage();
        }
        try {
            streamed.columns(columns);
        } catch (RuntimeException e) {
            newFailure = newFailure != null ? newFailure : e.getClass().getName() + ": " + e.getMessage();
        }
        inner.columns(columns);
    }

    @Override
    public void batch(Batch batch) throws IOException {
        rows += batch.size();
        if (rows > MAX_ROWS) {
            skipped = true;
        }
        if (!skipped && oldFailure == null) {
            try {
                old.batch(batch);
            } catch (RuntimeException e) {
                oldFailure = e.getClass().getName() + ": " + e.getMessage();
            }
        }
        if (!skipped && newFailure == null) {
            try {
                streamed.batch(batch);
            } catch (RuntimeException e) {
                newFailure = e.getClass().getName() + ": " + e.getMessage();
            }
        }
        inner.batch(batch);
    }

    @Override
    public void end() throws IOException {
        inner.end();
        if (skipped) {
            SKIPPED.incrementAndGet();
            return;
        }
        String a;
        String b;
        if (oldFailure == null) {
            try {
                old.end();
                a = old.json();
            } catch (RuntimeException e) {
                a = "THREW " + e.getClass().getName() + ": " + e.getMessage();
            }
        } else {
            a = "THREW " + oldFailure;
        }
        if (newFailure == null) {
            try {
                streamed.end();
                b = streamedText.toString();
            } catch (RuntimeException e) {
                b = "THREW " + e.getClass().getName() + ": " + e.getMessage();
            }
        } else {
            b = "THREW " + newFailure;
        }
        COMPARED.incrementAndGet();
        ROWS.addAndGet(rows);
        if (a.startsWith("THREW ") && a.equals(b)) {
            REFUSED_ALIKE.incrementAndGet();
        }
        if (!a.equals(b)) {
            long n = MISMATCHED.incrementAndGet();
            if (n <= 20) {
                int at = 0;
                while (at < a.length() && at < b.length() && a.charAt(at) == b.charAt(at)) {
                    at++;
                }
                int from = Math.max(0, at - 120);
                System.err.println("[json-spike] MISMATCH #" + n + " at char " + at + "\n  today:    "
                        + a.substring(from, Math.min(a.length(), at + 200)) + "\n  streamed: "
                        + b.substring(from, Math.min(b.length(), at + 200)));
            }
        }
    }

    /** A verbatim copy of {@code server.LiteV1Planning.Answered} at 5f086190b7 (the reference). */
    public static final class Answered implements ResultSink {
        private final Map<String, Object> answer = new java.util.LinkedHashMap<>();
        private final List<ExecutionPlan.Column> columns = new java.util.ArrayList<>();
        private final List<List<Json.Node>> rows = new java.util.ArrayList<>();

        @Override
        public void answers(Answer told) {
            answer.put("shape", told.shape().name());
        }

        @Override
        public void columns(List<ExecutionPlan.Column> answered) {
            columns.addAll(answered);
            answer.put("columns", answered.stream().map(c -> {
                Map<String, Object> column = new java.util.LinkedHashMap<>();
                column.put("name", c.name());
                column.put("type", c.type());
                return column;
            }).toList());
        }

        @Override
        public void batch(Batch batch) {
            for (int r = 0; r < batch.size(); r++) {
                List<Json.Node> row = new java.util.ArrayList<>(columns.size());
                for (int i = 0; i < columns.size(); i++) {
                    Object cell = batch.get(r, i);
                    ExecutionPlan.Column c = columns.get(i);
                    row.add(cell instanceof java.math.BigDecimal d && !c.type().equals("Float")
                            ? Json.str(d.toPlainString()) : CellText.pureJson(cell, c));
                }
                rows.add(row);
            }
        }

        @Override
        public void end() {
            answer.put("rows", rows);
        }

        public String json() {
            for (String told : List.of("shape", "columns", "rows")) {
                if (!answer.containsKey(told)) {
                    throw new IllegalStateException("the run ended without telling its answer's " + told);
                }
            }
            return Json.toCompact(answer);
        }
    }
}
