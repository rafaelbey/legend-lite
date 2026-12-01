// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted (review F of the guard line, 2026-11-18, SHOULD 1; one shape a class, the review of the guard line, G,
 *  SHOULD 1): a dialect storing the function's ordinal in a field -- the constant carried out as its number. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer; 2026-12-01: rooted on PlantedDialectBase, the planted stand-in for
// the renderer's root that SqlFnSortedTest.renderer reads, as main's are rooted on AnsiSqlRenderer)
public abstract class PlantedLaunderOrdinal extends PlantedDialectBase {
    static int ord;


    static void keepOrdinal() {
        ord = com.legend.sql.SqlFn.ABS.ordinal();
    }
}
