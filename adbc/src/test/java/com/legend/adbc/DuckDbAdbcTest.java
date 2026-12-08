// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.adbc;

import com.legend.exec.DuckDbAdbcDriver;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The binding is real (spike S3 of docs/ARROW_DATA_PATH_PLAN_2026_12_06.md, 2026-12-08): DuckDB's JDBC jar's own
 * native library (the pinned {@code @duckdb_jdbc}, 1.5.6.0) exports {@code duckdb_adbc_init}; called for ADBC 1.1.0 it
 * answers OK and fills its driver table -- through the binding, and through exec's glue. Measured, and pinned so a
 * bump that changes it is seen: the table sets no {@code release}, and leaves slot 28,
 * {@code StatementSetSubstraitPlan}, unset.
 */
class DuckDbAdbcTest {

    private static Path library() {
        return Runfile.property("adbc.duckdb.library");
    }

    @Test
    void duckDbsAdbcDriverInitializesThroughTheBinding() {
        DuckDbAdbc.Init init = DuckDbAdbc.init(library());
        System.out.println("[adbc] " + init);
        assertEquals(DuckDbAdbc.STATUS_OK, init.status(), init.toString());
        assertTrue(init.entryPoints() >= 26, "ADBC 1.0.0's 26 entry points at least: " + init);
        assertEquals(DuckDbAdbc.NO_RELEASE, init.releaseStatus(),
                "DuckDB 1.5.6.0's driver table sets no release (measured 2026-12-08): " + init);
    }

    @Test
    void execsGlueReachesItThroughPlainMethods() {
        int set = DuckDbAdbcDriver.entryPoints(library());
        System.out.println("[adbc] the glue: " + set + " entry points");
        assertTrue(set >= 26, "entry points: " + set);
    }
}
