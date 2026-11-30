// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlExpr;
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
     *  each call (rust/lite-dialect/SEAM.md §2): the style it spells in and what that style reads -- the compatibility
     *  edge's ({@code edge.PureText.dialect}: main's edge dialects, the owner's ruling 48), whose fields only it
     *  names. */
    SqlDialect dialect(String name, java.util.function.Supplier<Map<String, Object>> spec);

    /** The engine-text dialect the Rust library answers for {@code name} ({@code EngineStyleH2}, ...), made as Java's
     *  {@code new EngineStyleH2(quoteIdentifiers, timeZone)} is. */
    EngineText engineText(String name, boolean quoteIdentifiers, @Nullable String timeZone);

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

    /** The statements the library's {@link StableScanOrder} has changed in this process, every dialect's. */
    long scanOrderFirings();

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

    /**
     * An engine-text dialect as the Rust library answers it (rust/lite-dialect/SEAM.md §3b): a {@link SqlDialect} and
     * the engine text's own entry points. Not {@link EngineTextDialect}, which the engine-text shims implement over
     * it: that interface belongs to the paths that print the engine's text (ArchitectureTest), and the library's
     * provider is not one. {@link #renderedAlias} takes the query whose alias plan it reads -- the library holds no
     * state between calls -- which the shim remembers from its last render.
     */
    interface EngineText extends SqlDialect {

        /** The query as {@link #render} writes it, with the aliases it carries. */
        String renderAsAliased(SqlQuery query);

        /** The select list of the query's first select as {@link #render} writes it; null for a {@code with}. */
        @Nullable String selectList(SqlQuery query);

        /** A collection-valued plan parameter spliced as the engine's plan text writes it. */
        String collectionSplice(SqlExpr.PlanParam param);

        /** {@code alias}'s rename in the engine's alias plan of {@code rendered} (as {@link #render} planned it), or
         *  the alias itself when there is no such query or it plans no rename of it. */
        String renderedAlias(String alias, @Nullable SqlQuery rendered);

        /** The query that reads the in-collection temp table back. */
        String inTempTableSelect(String tempTable);
    }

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
