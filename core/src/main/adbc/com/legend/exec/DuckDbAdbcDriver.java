// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.adbc.DuckDbAdbc;

import java.nio.file.Path;

/**
 * EXEC'S GLUE TO THE ADBC BINDING (spike S3 of docs/ARROW_DATA_PATH_PLAN_2026_12_06.md, 2026-12-08; decision 3
 * PROPOSED): DuckDB's, named for it (core's DatabaseOwners: the source set owns the database each class is named
 * for); in exec's package, in MongoDB's shape (a source set of its own, {@code core/src/main/adbc}, its own
 * library, {@code //core:adbc_glue}, on the judged jars as {@code //core:mongodb_connector} is), calling the binding
 * ({@code //adbc}, outside the judged jars) through plain methods: a path in, a record of JDK values out. No
 * {@code java.lang.foreign} type and no {@code MethodHandle} in a signature or a call here: the downcalls stay the
 * binding's (its class file names {@code java.lang.invoke} only through javac's string-concatenation bootstrap, as
 * every judged class that joins strings does).
 *
 * <p>Measure only: the one call the spike makes real (DuckDB's ADBC driver initialized; released only where its table
 * sets a release, which DuckDB 1.5.6.0's does not). P2's
 * {@code AdbcStatements} would stand here.
 */
public final class DuckDbAdbcDriver {

    private DuckDbAdbcDriver() {
    }

    /** DuckDB's ADBC driver, from its native library: initialized, then released where its table sets a release;
     *  refused by name unless the initialization answered OK and set entry points, and a release it set answered
     *  OK. Answers how many entry points it set. */
    public static int entryPoints(Path library) {
        DuckDbAdbc.Init init = DuckDbAdbc.init(library);
        boolean released = init.releaseStatus() == DuckDbAdbc.NO_RELEASE
                || init.releaseStatus() == DuckDbAdbc.STATUS_OK;
        if (init.status() != DuckDbAdbc.STATUS_OK || init.entryPoints() == 0 || !released) {
            throw new IllegalStateException("DuckDB's ADBC driver at " + library + " did not initialize: " + init);
        }
        return init.entryPoints();
    }
}
