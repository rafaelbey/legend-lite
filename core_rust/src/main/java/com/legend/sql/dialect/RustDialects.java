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

    // ---- what main's callers and same-package tests ask of the layer's classes beyond SqlDialect's own methods, each
    // answered by the Rust library (stage S, 2026-12-23: the SQL gate, the coordinator's calls 1 and 2)

    /** Main's static {@code AnsiSqlRenderer.quotedIdentifier(name, quote)}: whether {@code name} is already one
     *  delimited identifier in {@code quote} (the seam's {@code quotedIdentifier}). */
    boolean quotedIdentifier(String name, char quote);

    /** Main's static {@code AnsiSqlRenderer.inASessionsZone(e)} of e1ec68ff6f: whether {@code e} is an instant, which
     *  each session reads in its own time zone (the seam's {@code inASessionsZone}). */
    boolean inASessionsZone(com.legend.sql.SqlExpr e);

    /** Main's protected {@code Snowflake.columnName(c)}: a column's name as Snowflake's query reads it (the seam's
     *  {@code snowflake.columnName}). */
    String snowflakeColumnName(com.legend.sql.SqlExpr.Column c);

    /** Main's statics {@code Snowflake.plainDate(iso)} ({@code dateTime} false) and {@code plainDateTime(iso)} of
     *  e1ec68ff6f: whether the text is one Snowflake writes with its format in a statement that goes alone (the
     *  seam's {@code snowflake.plainDate}, {@code snowflake.plainDateTime}). */
    boolean snowflakePlain(boolean dateTime, String iso);

    /** Main's {@code Postgres.OPERANDS_IN_A_QUERY} / {@code SQLite.OPERANDS_IN_A_QUERY}: the operations the dialect
     *  {@code name} writes as queries of their own (the seam's {@code operandsInAQuery}). */
    java.util.Set<com.legend.sql.SqlFn> operandsInAQuery(String name);

    /** Main's static {@code DdlSpelling.engineText(type)} (the seam's {@code ddlSpelling.engineText}). */
    String engineText(SqlDdl.ColumnType type);

    /** The message of main's static {@code DdlSpelling.unspelled(kind)} (the seam's {@code ddlSpelling.unspelled}). */
    String unspelledMessage(SqlDdl.ColumnType.Kind kind);

    /** Main's static {@code H2.settings(required)} (the seam's {@code h2.settings}). */
    SqlDialect.DatabaseSettings h2Settings(java.util.List<SqlDialect.Setting> required);

    /** Main's {@code H2.FREED_BY_THE_ENGINE} (the seam's {@code h2.freedByTheEngine}). */
    java.util.Set<String> h2FreedByTheEngine();

    /** Main's protected {@code DuckDb.joinCondition(kind, on)} (the seam's {@code duckdb.joinCondition}): {@code on}
     *  itself, the same object, where the library keeps it. */
    com.legend.sql.SqlExpr duckDbJoinCondition(com.legend.sql.SqlSource.Join.Kind kind, com.legend.sql.SqlExpr on);

    /** The provider, found once. */
    // ---- CatalogModel's statics (stage S step S4, 2026-12-29: the coordinator's call 4), each one op of the seam,
    // asked of the library's dialect {@code dialect} (a shadow's delegate). The shadow sends here only a dialect that
    // {@link #librarys} (or a shadow's delegate); any other SqlDialect it answers itself, as main's class does (the
    // coordinator's S4 call 2, 2026-12-30), so the provider's refusal by name of another one is a guard, not a path

    /** Whether {@code dialect} is the library's own dialect object (what {@link #dialect(String)} makes): the
     *  question {@code CatalogModel}'s shadow asks of a dialect that is not a shadow, this package naming no class
     *  of the provider's. */
    boolean librarys(SqlDialect dialect);

    CatalogModel.Database catalogDatabase(SqlDialect dialect, String path, @com.legend.base.Nullable String schema,
            String table, java.util.List<CatalogModel.Column> columns, boolean convertible);

    CatalogModel.Several catalogSeveral(SqlDialect dialect, String path, java.util.List<CatalogModel.Table> tables);

    java.util.List<CatalogModel.Conversion> catalogCopyConversions(SqlDialect dialect,
            java.util.List<CatalogModel.Column> columns);

    String catalogIdent(SqlDialect dialect, String name);

    String catalogSqlIdent(String name);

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
