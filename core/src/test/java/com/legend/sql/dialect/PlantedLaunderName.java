// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted (one shape a class, the review of the guard line, G, SHOULD 1, 2026-11-18): a dialect storing the
 *  function's name in a field -- the constant carried out as the text that names it. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer)
public abstract class PlantedLaunderName implements SqlDialect {
    static String name;


    static void keepName() {
        name = com.legend.sql.SqlFn.ABS.name();
    }
}
