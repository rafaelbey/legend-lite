// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted (the review of 091b9bde36, 2026-11-18, MUST-FIX 3): a dialect building a node of the function (its own
 *  decomposition), returning text. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer; 2026-12-01: rooted on PlantedDialectBase, the planted stand-in for
// the renderer's root that SqlFnSortedTest.renderer reads, as main's are rooted on AnsiSqlRenderer)
public abstract class PlantedLaunderBuild extends PlantedDialectBase {

    static String build() {
        return String.valueOf(com.legend.sql.SqlExpr.Call.of(com.legend.sql.SqlFn.ABS,
                new com.legend.sql.SqlExpr.IntLit(1)));
    }
}
