// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted (EdgeSeparationTest.eachGuardBites): a dialect -- a subclass of AnsiSqlRenderer, at the dialects' home --
 *  whose arm compares a function and writes text, carrying nothing out: a renderer's read, not named. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer; 2026-12-01: rooted on PlantedDialectBase, the planted stand-in for
// the renderer's root that SqlFnSortedTest.renderer reads, as main's are rooted on AnsiSqlRenderer)
public abstract class PlantedSqlRendererArm extends PlantedDialectBase {

    static String arm(com.legend.sql.SqlFn fn) {
        return fn == com.legend.sql.SqlFn.ABS ? "ABS" : "?";
    }
}
