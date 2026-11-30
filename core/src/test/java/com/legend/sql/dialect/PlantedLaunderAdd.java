// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted (the review of dd5deb781f, 2026-11-18, MUST-FIX 2): a dialect adding the function to a collection. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer)
public abstract class PlantedLaunderAdd implements SqlDialect {
    static final java.util.List<Object> LIST = new java.util.ArrayList<>();


    static void keep() {
        LIST.add(com.legend.sql.SqlFn.ABS);
    }
}
