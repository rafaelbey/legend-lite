// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted (the review of dd5deb781f, 2026-11-18, MUST-FIX 2): a dialect throwing the function to its caller. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer; 2026-12-01: rooted on PlantedDialectBase, the planted stand-in for
// the renderer's root that SqlFnSortedTest.renderer reads, as main's are rooted on AnsiSqlRenderer)
public abstract class PlantedLaunderThrow extends PlantedDialectBase {

    static void fail() {
        throw new Carrier(com.legend.sql.SqlFn.ABS);
    }

    static final class Carrier extends RuntimeException {
        final transient Object fn;

        Carrier(Object fn) {
            this.fn = fn;
        }
    }
}
