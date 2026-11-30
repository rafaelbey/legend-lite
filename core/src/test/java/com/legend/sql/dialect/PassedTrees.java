// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.SqlQuery;

/** The cast-and-case census's reader of a dialect's tree after its passes (E-4, 2026-11-12; test code, in the
 *  dialects' package for their package-private {@code passed}). On the Rust port (the merge of main at
 *  {@code 8d6bc27c5}, 2026-11-30) every dialect is the Rust library's, whose passes run inside its render: the passed
 *  tree crosses the seam only through an op of its own, which stage B's replay of lite-dialect adds (main's
 *  {@code AnsiSqlRenderer.passed}); until then it is refused by name, never answered with the lowering's tree. */
public final class PassedTrees {

    private PassedTrees() {
    }

    /** {@code query} as {@code dialect} renders it, before its text is written. */
    public static SqlQuery passed(SqlDialect dialect, SqlQuery query) {
        throw new UnsupportedOperationException("the tree " + dialect.getClass().getSimpleName() + " renders after its"
                + " passes: the Rust library's, through a seam op stage B's replay adds (not yet)");
    }
}
