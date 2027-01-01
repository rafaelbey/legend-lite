// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.testing.Runfile;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** DuckDB's extensions for Iceberg tables, where a test program's DuckDB looks for them. */
public final class DuckDbExtensions {

    static {
        // DuckDB looks for its extensions in the home of whoever runs it, which is a test's own folder
        try {
            Path duckDb = Files.createDirectories(Path.of(System.getenv("TEST_TMPDIR"), ".duckdb"));
            Files.createSymbolicLink(duckDb.resolve("extensions"), Runfile.property("duckdb.extensions.root"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private DuckDbExtensions() {
    }

    /** Puts them there, once a program. */
    public static void given() {
        // the class's loading does it
    }
}
