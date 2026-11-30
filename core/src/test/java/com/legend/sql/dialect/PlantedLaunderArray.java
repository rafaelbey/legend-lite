// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted (the review of dd5deb781f, 2026-11-18, MUST-FIX 2): a dialect storing the function into an array another
 *  class can read. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer)
public abstract class PlantedLaunderArray implements SqlDialect {
    static final Object[] KEPT = new Object[1];


    static void keep() {
        KEPT[0] = com.legend.sql.SqlFn.ABS;
    }
}
