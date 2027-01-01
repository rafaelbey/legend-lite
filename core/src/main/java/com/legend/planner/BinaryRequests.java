// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.deephaven.DeephavenRequests;
import com.legend.executionplan.ExecutionPlan;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;

import java.util.Base64;
import java.util.List;

/**
 * A STATEMENT AS A DATABASE THAT READS A BINARY PROTOCOL IS SENT IT
 * (docs/designs/2026-12-17-deephaven-statement-request.md, signed 2026-12-17, amended 2026-12-18): where a dialect
 * writes table operations ({@code SqlDialect.writesTableOperations}: Deephaven's), the planner attaches to the
 * rendered statement its request ({@link ExecutionPlan.Request}), the wire's own bytes and places
 * ({@link DeephavenRequests}) copied into the plan's record. For every other dialect it is null: its statement is its
 * text. What a session sends around its statements (letting a table go, reading its rows) is its driver's own, in no
 * plan (the design's amendment). The plan's record checks the pairing by the database's type
 * ({@code DatabaseType.sentRequests}).
 */
final class BinaryRequests {

    private BinaryRequests() {
    }

    /** {@code rendered}'s request in {@code dialect}; null where the database is sent the text. */
    static ExecutionPlan.@Nullable Request statement(SqlDialect dialect, RenderedStatement rendered) {
        if (!dialect.writesTableOperations()) {
            return null;
        }
        // a batch of table operations binds no parameter (the dialect refuses a plan's by name, DH5)
        if (!rendered.binds().isEmpty() || !rendered.regions().isEmpty()) {
            throw new IllegalStateException("a batch of table operations binds no parameter and holds no region");
        }
        DeephavenRequests.Statement written = DeephavenRequests.of(rendered.sql());
        List<ExecutionPlan.Request.Export> exports = written.exports().stream()
                .map(e -> new ExecutionPlan.Request.Export(e.at(), e.op(), e.declared() == null ? null
                        : new ExecutionPlan.Request.Declared(e.declared().table(), e.declared().columns().stream()
                                .map(c -> new ExecutionPlan.Request.DeclaredColumn(c.name(), c.column(), c.type(),
                                        c.declared())).toList())))
                .toList();
        List<ExecutionPlan.Request.Read> reads = written.reads().stream()
                .map(r -> new ExecutionPlan.Request.Read(r.at(), r.identity())).toList();
        return new ExecutionPlan.Request(base64(written.bytes()), exports, written.operations(), written.identity(),
                reads);
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
