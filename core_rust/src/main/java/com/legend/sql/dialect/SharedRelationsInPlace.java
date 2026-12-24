// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlWith;

/**
 * THE SQL LAYER'S SHADOW OF main's {@code SharedRelationsInPlace} (stage S, 2026-12-23: the SQL generation gate, the
 * coordinator's call 1). The database judge composes a side into a verdict statement of its own
 * ({@code testplan.BodyDriver}: {@code SharedRelationsInPlace.all().rewriteRoot(plan)}), so with the layer swapped and
 * no shadow of this class, main's Java pass rewrote the plan on the swapped path. Here {@link #rewriteRoot} is the Rust
 * library's pass (the seam's {@code sharedRelationsInPlace}; rust/lite-dialect src/shared_relations.rs), the whole
 * statement in one call.
 *
 * <p>It extends main's {@link SqlRewriter}, as main's class does (a caller holds it as one). The base's {@code rewrite}
 * is final and walks in Java, asking {@link #with} at each WITH: main's class numbers its copies across the WITHs of
 * one walk, which a call per WITH cannot, so that road is refused by name where it would differ (a statement holding
 * no WITH is returned as it came, as main's returns it). Measured 2026-12-23: main's only callers are
 * {@code BodyDriver} (a fresh {@link #all} per statement, {@code rewriteRoot}) and main's own {@code MongoDb.passes}
 * (the renderer's pass loop calls {@code rewriteRoot}; shadowed).
 */
public final class SharedRelationsInPlace extends SqlRewriter {

    private SharedRelationsInPlace() {
    }

    /** Every shared relation written in place (main's factory of the name). */
    public static SharedRelationsInPlace all() {
        return new SharedRelationsInPlace();
    }

    /** {@code q} with each relation it reads more than once written back where each read stands: the library's. A
     *  statement the library returns as it came is {@code q} itself, the same object, as main's walk returns it. */
    @Override
    public SqlQuery rewriteRoot(SqlQuery q) {
        SqlQuery out = RustDialects.provider().sharedRelationsInPlace(q);
        return out.equals(q) ? q : out;
    }

    /** The walk's hook at a WITH, which only {@code rewrite} reaches: refused, never answered by Java. */
    @Override
    protected SqlQuery with(SqlWith w) {
        throw new IllegalStateException("SharedRelationsInPlace is the Rust library's pass, asked a whole statement at"
                + " a time (rewriteRoot): the walk's rewrite(q) over a statement holding a WITH is not answered here");
    }
}
