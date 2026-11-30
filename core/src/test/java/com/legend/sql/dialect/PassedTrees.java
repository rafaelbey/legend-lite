// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.SqlQuery;

/** The cast-and-case census's reader of a dialect's tree after its passes (E-4, 2026-11-12; test code, in the
 *  dialects' package for their package-private {@code passed}). On the Rust port (the merge of main at
 *  {@code 8d6bc27c5}, 2026-11-30) every dialect is the Rust library's, whose passes run inside its render: the passed
 *  tree crosses the seam through its own op, {@code passed} (main's {@code AnsiSqlRenderer.passed}; stage B's replay of
 *  lite-dialect, 2026-11-30). */
public final class PassedTrees {

    private PassedTrees() {
    }

    /** {@code query} as {@code dialect} renders it, before its text is written. */
    public static SqlQuery passed(SqlDialect dialect, SqlQuery query) {
        return RustDialects.provider().passed(dialect, query);
    }
}
