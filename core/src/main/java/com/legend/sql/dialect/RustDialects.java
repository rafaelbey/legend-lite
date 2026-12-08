// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.SqlDdl;
import com.legend.sql.SqlQuery;

import java.util.Map;
import java.util.ServiceLoader;

/**
 * The dialects the Rust library answers (docs/rust-port/PHASE1.md), as this package sees them: a dialect by its Java
 * name, and DuckDB's own tables. The SQL layer depends on nothing outside itself (ArchitectureTest, invariant 6a), so
 * the implementation -- {@code com.legend.ffi}'s, over the C library -- is found through the SPI seam,
 * {@link ServiceLoader}: whatever runs core carries //core:rust_dialect on its runtime classpath.
 */
public interface RustDialects {

    /** The dialect the Rust library answers for {@code name} (Java's simple class name: {@code DuckDb}, {@code H2}). */
    SqlDialect dialect(String name);

    /** The dialect the Rust library answers for {@code name} with its spec's further fields {@code spec}'s, asked at
     *  each call (rust/lite-dialect/SEAM.md §2): H2's settings, its connection's data (main's {@code new
     *  H2(List<Setting>)}, L6; the merge of main at 2a35b99442, 2026-12-08). (Until then also the style the
     *  compatibility edge's dialects spelled in, main's {@code edge.PureText}, the owner's ruling 48: deleted with them,
     *  ruling 54.) */
    SqlDialect dialect(String name, java.util.function.Supplier<Map<String, Object>> spec);

    /** The dialect's quote character and reserved words. */
    Lexicon lexicon(String name);

    /** The canonical catalog types the dialect declares, and how, in the library's order. */
    Map<String, CatalogType> catalogTypes(String name);

    /** The canonical catalog types the dialect refuses, each with its reason. */
    Map<String, String> catalogRefused(String name);

    /** Whether the dialect reads a column stored as {@code type} through its stored read ({@link StoredReads}). */
    boolean readsStored(String name, SqlDdl.ColumnType type);

    /** A table's name as the dialect writes a query's read of it. */
    String tableName(String name, String table, com.legend.sql.NameQuoting quoting);

    // (scanOrderFirings, the statements the library's StableScanOrder changed: gone 2026-12-02 with the pass, main's B9,
    // b014747715, S446 -- its edge reader, StableScanOrder, went with it; the owner's ruling 52)

    /** {@code query} with each relation it reads more than once (the lowering's {@code WITH __let<n>},
     *  {@link com.legend.sql.SqlWith#SHARED_PREFIX}) written back where each read stands, a derived table whose aliases
     *  are prefixed: the library's {@code SharedRelationsInPlace} (main's, 2026-11-04; its Java went to the library in
     *  stage A, 2026-11-23), every dialect's. The database judge composes a side into a verdict statement of its own,
     *  where a WITH cannot sit (testplan's BodyDriver). */
    com.legend.sql.SqlQuery sharedRelationsInPlace(com.legend.sql.SqlQuery query);

    /** {@code query} as {@code dialect} renders it after its passes, before its labels and its text (main's
     *  {@code AnsiSqlRenderer.passed}, which the cast-and-case census reads through {@code PassedTrees}; stage B's
     *  replay, 2026-11-30): the Rust library's dialect of the shim's name (its class's simple name), or the Rust
     *  dialect itself. */
    com.legend.sql.SqlQuery passed(SqlDialect dialect, com.legend.sql.SqlQuery query);

    /** The provider, found once. */
    static RustDialects provider() {
        return Found.PROVIDER;
    }

    /** The provider's holder: loaded on first use. */
    final class Found {
        private Found() {
        }

        static final RustDialects PROVIDER = ServiceLoader.load(RustDialects.class).findFirst()
                .orElseThrow(() -> new IllegalStateException("no Rust dialect provider: //core:rust_dialect is not on"
                        + " the runtime classpath (its META-INF/services names com.legend.ffi.RustDialectProvider)"));
    }
}
