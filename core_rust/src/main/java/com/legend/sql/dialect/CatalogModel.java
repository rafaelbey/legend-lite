// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import java.util.List;
import java.util.Objects;

/**
 * THE SQL LAYER'S SHADOW OF main's {@code CatalogModel} (stage S step S4, 2026-12-29: the SQL generation gate, the
 * coordinator's call 4). main's {@code planner.Boundary} builds a Pure Database from a database's catalog rows with
 * {@link #database}; main's class asks the dialect per column ({@code catalogType}, {@code bareNameReaches}) and
 * puts each conversion's SQL fragment together (the dialect's template over the column's name, quoted), so with the
 * layer swapped and no shadow of this class main's Java wrote dialect-dependent text on the swapped path (measured:
 * the same catalog rows give DuckDb's and Postgres's different Databases; rust/oracles/mir/MANIFEST.tsv, ops-catalog).
 * Every member main's class has is here: the five records as main declares them (carriers: {@code Column} is what
 * {@link SqlDialect#catalogType} takes), and the statics, each answered by the Rust library (rust/lite-dialect
 * src/catalog_model.rs; the seam's {@code catalogModel.database}, {@code .several}, {@code .copyConversions},
 * {@code .ident}, {@code .sqlIdent}).
 *
 * <p>The dialect is one of the layer's own (a shadow, or the library's dialect a shadow answers with): the library
 * holds the dialects, so another implementation of {@link SqlDialect} is refused by name. A null argument is refused
 * here, before the seam, as a {@link NullPointerException} (main's class throws one where it first reads the
 * argument: after its own earlier refusals, and never for a null {@code path}, which it writes as {@code null}).
 */
public final class CatalogModel {

    private CatalogModel() {
    }

    /**
     * One catalog column, as the database's catalog describes it.
     *
     * @param dataType    the column's own type name, as the catalog writes it ({@code DECIMAL(18,3)},
     *                    {@code JSON}, a user type's name): for an ALIAS and for messages, never parsed
     * @param logicalType its canonical type ({@code duckdb_types().logical_type}), or null when the
     *                    catalog names none
     * @param precision   a DECIMAL's precision, as a number; null for any other type
     * @param scale       a DECIMAL's scale, as a number; null for any other type
     * @param notNull     the catalog says the column holds no NULL: it is declared {@code NOT NULL}, so the
     *                    compiler types it {@code [1]} (as legend-engine does a NOT NULL column)
     */
    public record Column(String name, String dataType, @com.legend.base.Nullable String logicalType,
            @com.legend.base.Nullable Integer precision, @com.legend.base.Nullable Integer scale, boolean notNull) {
    }

    /** A column's conversion at the source: SQL over the column, e.g. {@code to_json("items")}. */
    public record Conversion(String column, String sql) {
    }

    /**
     * The Database element's text; the relation accessor that reads the table
     * ({@code #>{db.schema.table}#}); the conversions a COPY of the table applies so it holds
     * the declared types (an upload's rewrite at ingest, a Snap into the tab; the database the copy is
     * made in writes its select list, {@link SqlDialect#copySelectList}); and the columns
     * left out, because their source cannot convert them or no Database type holds them.
     */
    public record Database(String text, String accessor, List<Conversion> conversions, List<String> excluded) {
    }

    /** One table of a Database of several: its schema (null: the default one), its name, its catalog rows, and whether
     *  its source can convert (as {@link #database(String, String, String, List, SqlDialect, boolean)} reads them). */
    public record Table(@com.legend.base.Nullable String schema, String name, List<Column> columns, boolean convertible) {
    }

    /** A Database of several tables: its text, and each table as {@link Database} says one (its accessor, conversions
     *  and columns left out; its {@code text} the whole Database's), in the order given. */
    public record Several(String text, List<Database> tables) {
    }

    /** The conversions a COPY of a table of {@code columns} applies in {@code dialect}'s database (main's member of
     *  the name): the library's {@code copy_conversions}. */
    public static List<Conversion> copyConversions(List<Column> columns, SqlDialect dialect) {
        return RustDialects.provider().catalogCopyConversions(rust(dialect), List.copyOf(columns));
    }

    /** {@code ###Relational Database <path> ( [Schema s (] Table t ( col TYPE, ... ) [)] )} of one table (main's
     *  member of the name): the library's {@code database}. */
    public static Database database(String path, @com.legend.base.Nullable String schema, String table,
            List<Column> columns, SqlDialect dialect, boolean convertible) {
        Objects.requireNonNull(table, "table");
        return RustDialects.provider().catalogDatabase(rust(dialect), String.valueOf(path), schema, table,
                List.copyOf(columns), convertible);
    }

    /** A Database of several tables of one database (main's member of the name): the library's
     *  {@code database_several}. */
    public static Several database(String path, List<Table> tables, SqlDialect dialect) {
        return RustDialects.provider().catalogSeveral(rust(dialect), String.valueOf(path), List.copyOf(tables));
    }

    /** A catalog name as a Pure Database identifier (main's package-private member of the name, which
     *  {@code CatalogModelTest} asks): the library's {@code ident}. */
    static String ident(String name, SqlDialect dialect) {
        return RustDialects.provider().catalogIdent(rust(dialect), Objects.requireNonNull(name, "name"));
    }

    /** A name as a SQL identifier, always quoted (main's package-private member of the name): the library's
     *  {@code sql_ident}. */
    static String sqlIdent(String name) {
        return RustDialects.provider().catalogSqlIdent(Objects.requireNonNull(name, "name"));
    }

    /** The library's dialect behind {@code dialect}: a shadow's own, or the dialect itself (the provider refuses one
     *  that is not the library's). A subclass of a shadow that answers {@code catalogType} or {@code bareNameReaches}
     *  itself is refused by name: main's class would ask THAT object, and the library can only ask its own dialect. */
    private static SqlDialect rust(SqlDialect dialect) {
        Objects.requireNonNull(dialect, "dialect");
        if (dialect instanceof AnsiSqlRenderer shadow) {
            if (!THE_LAYERS_OWN.computeIfAbsent(dialect.getClass(), CatalogModel::layersOwn)) {
                throw new IllegalStateException("CatalogModel's Database writer is the Rust library's, asked of the"
                        + " library's dialects: " + dialect.getClass().getName() + " answers catalogType or"
                        + " bareNameReaches itself");
            }
            return shadow.delegate();
        }
        return dialect;
    }

    /** Whether a class's {@code catalogType} and {@code bareNameReaches} are a shadow's (declared by a class of the
     *  jar this class is in), read once a class (no nested class of this one holds it: main's has a
     *  {@code CatalogModel$1} of its own, which the reach tables name not loaded). */
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Boolean> THE_LAYERS_OWN =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean layersOwn(Class<?> type) {
        try {
            return ours(type.getMethod("catalogType", Column.class).getDeclaringClass())
                    && ours(type.getMethod("bareNameReaches", String.class).getDeclaringClass());
        } catch (NoSuchMethodException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean ours(Class<?> declaring) {
        java.security.CodeSource mine = CatalogModel.class.getProtectionDomain().getCodeSource();
        java.security.CodeSource its = declaring.getProtectionDomain().getCodeSource();
        return mine != null && its != null && Objects.equals(mine.getLocation(), its.getLocation());
    }
}
