// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.DialectCapability;

import java.util.ArrayList;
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
 * <p>WHICH DIALECT (the coordinator's S4 call 2, 2026-12-30; the owner's ruling that a dialect may stay Java under
 * the swap -- Deephaven's, at the resync with main): the library holds the layer's own twelve, so a call with one of
 * them -- a shadow whose {@code catalogType} and {@code bareNameReaches} are a shadow's, or the library's dialect a
 * shadow answers with ({@link RustDialects#librarys}) -- goes to Rust. ANY OTHER {@link SqlDialect} -- another
 * implementation, or a subclass of a shadow (or of the shadows' base) that declares either method itself -- is
 * answered AS MAIN'S CLASS ANSWERS IT: main's own logic, carried below as Java for that path only ({@code asMains*}),
 * which asks the object it is given. It mirrors main's {@code core/src/main/java/com/legend/sql/dialect/
 * CatalogModel.java} at the pin (see MIRROR below for its blob id and the lines): the weekly merge
 * re-reads those lines when that file moves, and {@code SqlShadowMembersTest} runs main's class itself beside this
 * path at every build. A null dialect, and on the layer's own path a null argument, is refused here, before the
 * seam, as a {@link NullPointerException} (main's class throws one where it first reads the argument: after its own
 * earlier refusals, and never for a null {@code path}, which it writes as {@code null}); on the other path the
 * arguments go to main's logic as they came, so its refusals are main's in class, message and order.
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
     *  the name): the library's {@code copy_conversions}; of a dialect that is not the layer's own, main's logic. */
    public static List<Conversion> copyConversions(List<Column> columns, SqlDialect dialect) {
        SqlDialect rust = rust(dialect);
        if (rust == null) {
            return asMainsCopyConversions(columns, dialect);
        }
        return RustDialects.provider().catalogCopyConversions(rust, List.copyOf(columns));
    }

    /** {@code ###Relational Database <path> ( [Schema s (] Table t ( col TYPE, ... ) [)] )} of one table (main's
     *  member of the name): the library's {@code database}; of a dialect that is not the layer's own, main's logic. */
    public static Database database(String path, @com.legend.base.Nullable String schema, String table,
            List<Column> columns, SqlDialect dialect, boolean convertible) {
        SqlDialect rust = rust(dialect);
        if (rust == null) {
            List<String> lines = new ArrayList<>();
            Database p = asMainsPart(path, schema, table, columns, dialect, convertible, lines);
            List<String> schemas = new ArrayList<>();
            schemas.add(schema);
            return new Database(asMainsText(path, List.of(p), schemas, List.of(lines), dialect), p.accessor(),
                    p.conversions(), p.excluded());
        }
        Objects.requireNonNull(table, "table");
        return RustDialects.provider().catalogDatabase(rust, String.valueOf(path), schema, table,
                List.copyOf(columns), convertible);
    }

    /** A Database of several tables of one database (main's member of the name): the library's
     *  {@code database_several}; of a dialect that is not the layer's own, main's logic. */
    public static Several database(String path, List<Table> tables, SqlDialect dialect) {
        SqlDialect rust = rust(dialect);
        if (rust == null) {
            return asMainsSeveral(path, tables, dialect);
        }
        return RustDialects.provider().catalogSeveral(rust, String.valueOf(path), List.copyOf(tables));
    }

    /** A catalog name as a Pure Database identifier (main's package-private member of the name, which
     *  {@code CatalogModelTest} asks): the library's {@code ident}; of a dialect that is not the layer's own, main's
     *  logic. */
    static String ident(String name, SqlDialect dialect) {
        SqlDialect rust = rust(dialect);
        if (rust == null) {
            return asMainsIdent(name, dialect);
        }
        return RustDialects.provider().catalogIdent(rust, Objects.requireNonNull(name, "name"));
    }

    /** A name as a SQL identifier, always quoted (main's package-private member of the name): the library's
     *  {@code sql_ident} (no dialect is asked: the library's on every path that enters here). */
    static String sqlIdent(String name) {
        return RustDialects.provider().catalogSqlIdent(Objects.requireNonNull(name, "name"));
    }

    /** The library's dialect behind {@code dialect} -- a shadow's own, or the dialect itself when it is the
     *  library's -- or NULL when {@code dialect} is not one of the layer's own: another implementation of
     *  {@link SqlDialect}, or a subclass of a shadow (or of the shadows' base) whose {@code catalogType} or
     *  {@code bareNameReaches} is declared outside the layer's jar. main's class asks THAT object, and so does the
     *  path a null sends the call down ({@code asMains*}); the library can only ask its own dialect. */
    private static @com.legend.base.Nullable SqlDialect rust(SqlDialect dialect) {
        Objects.requireNonNull(dialect, "dialect");
        if (dialect instanceof AnsiSqlRenderer shadow) {
            return THE_LAYERS_OWN.computeIfAbsent(dialect.getClass(), CatalogModel::layersOwn) ? shadow.delegate()
                    : null;
        }
        return RustDialects.provider().librarys(dialect) ? dialect : null;
    }

    /** Whether a class's {@code catalogType} and {@code bareNameReaches} are a shadow's (declared by a class of the
     *  jar this class is in), read once a class (no nested class of this one holds it: main's has a
     *  {@code CatalogModel$1} and a {@code CatalogModel$Part} of its own, which the reach tables name as main's --
     *  hence, below, no switch over the enum and no record of a part either). */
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

    // ---- MIRROR: main's logic, for a dialect that is not the layer's own (never run for one of the twelve). Each
    // method is main's of the name after `asMains`, statement for statement, from main's CatalogModel.java at the pin
    // (git blob ffdd00f88d1280d6c4369ee73d3c816f9e01a578): copyConversions = its lines 74-92; Part.block = 103-106;
    // database (one table) = 124-128; database (several) = 136-155; text = 158-176; part = 178-225; accessorName =
    // 232-238; ident = 244-249; sqlIdent = 253-255. Two spellings differ, neither an answer: main's private record
    // Part is here a Database whose `text` holds the table's declared name, with the part's schema and lines carried
    // beside it (an overlay class named CatalogModel$Part would stand for main's in the reach tables; a null among
    // `schemas` is the default schema); and main's switch over CatalogType.Read (its CatalogModel$1) is here the same
    // four cases as comparisons. WHEN MAIN'S FILE MOVES AT A MERGE: re-read those lines and carry the change here
    // (SqlShadowMembersTest's catalogModelAnswersADialectThatIsNotTheLayersOwn_asMainsClassDoes runs main's class
    // itself beside this path, so a change of main's answers is red there first).

    private static List<Conversion> asMainsCopyConversions(List<Column> columns, SqlDialect dialect) {
        List<Conversion> conversions = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Column c : columns) {
            if (!seen.add(c.name().toLowerCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("a copy's columns name '" + c.name() + "' twice");
            }
            CatalogType t;
            try {
                t = dialect.catalogType(c);
            } catch (DialectCapability e) {
                throw new DialectCapability("column '" + c.name() + "': " + e.getMessage());
            }
            if (t.read() != CatalogType.Read.LEFT_OUT && t.conversion() != null) {
                conversions.add(new Conversion(c.name(), t.conversion().replace("%s", asMainsSqlIdent(c.name()))));
            }
        }
        return List.copyOf(conversions);
    }

    /** main's {@code Part.block}: the table's declaration, each line given its indent as it is built. */
    private static String asMainsBlock(String table, List<String> lines, String indent) {
        return "Table " + table + "\n" + indent + "(\n" + indent + "    "
                + String.join(",\n" + indent + "    ", lines) + "\n" + indent + ")";
    }

    private static Several asMainsSeveral(String path, List<Table> tables, SqlDialect dialect) {
        if (tables.isEmpty()) {
            throw new IllegalArgumentException("a Database of several tables has one table at least");
        }
        List<Database> parts = new ArrayList<>();
        List<String> schemas = new ArrayList<>();
        List<List<String>> lines = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Table t : tables) {
            if (!seen.add((t.schema() == null ? "" : t.schema() + ".") + t.name())) {
                throw new IllegalArgumentException("the table '" + (t.schema() == null ? "" : t.schema() + ".")
                        + t.name() + "' is given twice");
            }
            List<String> its = new ArrayList<>();
            parts.add(asMainsPart(path, t.schema(), t.name(), t.columns(), dialect, t.convertible(), its));
            schemas.add(t.schema());
            lines.add(its);
        }
        String text = asMainsText(path, parts, schemas, lines, dialect);
        List<Database> each = new ArrayList<>();
        for (Database p : parts) {
            each.add(new Database(text, p.accessor(), p.conversions(), p.excluded()));
        }
        return new Several(text, List.copyOf(each));
    }

    /** main's {@code text}; {@code parts.get(i).text()} is part i's declared table name, {@code schemas.get(i)} its
     *  schema and {@code lines.get(i)} its columns' declarations (main's {@code Part}). */
    private static String asMainsText(String path, List<Database> parts, List<String> schemas,
            List<List<String>> lines, SqlDialect dialect) {
        List<String> blocks = new ArrayList<>();
        for (int i = 0; i < parts.size(); i++) {
            if (schemas.get(i) == null) {
                blocks.add("    " + asMainsBlock(parts.get(i).text(), lines.get(i), "    "));
            }
        }
        java.util.Map<String, List<String>> bySchema = new java.util.LinkedHashMap<>();
        for (int i = 0; i < parts.size(); i++) {
            String schema = schemas.get(i);
            if (schema != null) {
                bySchema.computeIfAbsent(schema, s -> new ArrayList<>())
                        .add(asMainsBlock(parts.get(i).text(), lines.get(i), "        "));
            }
        }
        for (java.util.Map.Entry<String, List<String>> s : bySchema.entrySet()) {
            blocks.add("    Schema " + asMainsIdent(s.getKey(), dialect) + "\n    (\n        "
                    + String.join("\n        ", s.getValue()) + "\n    )");
        }
        return "###Relational\nDatabase " + path + "\n(\n" + String.join("\n", blocks) + "\n)\n";
    }

    /** main's {@code part}: the answer's {@code text} is the table's declared name (main's {@code Part.table}), its
     *  columns' declarations are added to {@code lines} (main's {@code Part.lines}). */
    private static Database asMainsPart(String path, @com.legend.base.Nullable String schema, String table,
            List<Column> columns, SqlDialect dialect, boolean convertible, List<String> lines) {
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("the table '" + table + "' has no columns");
        }
        asMainsAccessorName("schema", schema);
        asMainsAccessorName("table", table);
        List<Conversion> conversions = new ArrayList<>();
        List<String> excluded = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (Column c : columns) {
            if (!seen.add(c.name().toLowerCase(java.util.Locale.ROOT))) {
                throw new IllegalArgumentException("the table '" + table + "' has two columns named '"
                        + c.name() + "'");
            }
            CatalogType t;
            try {
                t = dialect.catalogType(c);
            } catch (DialectCapability e) {
                throw new DialectCapability("column '" + c.name() + "': " + e.getMessage());
            }
            // main's switch over t.read(): AS_STORED, COPY_CONVERTED -> true; CONVERTED -> convertible; LEFT_OUT ->
            // false (the four are the enum; CatalogType's constructor refuses a null read)
            CatalogType.Read how = t.read();
            boolean read = how == CatalogType.Read.AS_STORED || how == CatalogType.Read.COPY_CONVERTED
                    || (how == CatalogType.Read.CONVERTED && convertible);
            if (!read) {
                excluded.add(c.name());
                continue;
            }
            lines.add(asMainsIdent(c.name(), dialect) + " " + t.declared() + (c.notNull() ? " NOT NULL" : ""));
            if (t.conversion() != null) {
                conversions.add(new Conversion(c.name(), t.conversion().replace("%s", asMainsSqlIdent(c.name()))));
            }
        }
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("no column of '" + table
                    + "' can be read from its source: " + String.join(", ", excluded));
        }
        String accessor = "#>{" + path + "." + (schema == null ? "" : asMainsIdent(schema, dialect) + ".")
                + asMainsIdent(table, dialect) + "}#";
        return new Database(asMainsIdent(table, dialect), accessor, List.copyOf(conversions), List.copyOf(excluded));
    }

    private static void asMainsAccessorName(String what, @com.legend.base.Nullable String name) {
        if (name != null && name.chars().anyMatch(ch -> ".(){}|;=\n".indexOf(ch) >= 0)) {
            throw new IllegalArgumentException("the " + what + " name '" + name
                    + "' cannot be read through #>{db." + what + "}#: a '.', '(', ')', '{', '}', '|', ';',"
                    + " '=' or line break cannot be carried there");
        }
    }

    private static String asMainsIdent(String name, SqlDialect dialect) {
        if (name.matches("[A-Za-z_][A-Za-z0-9_]*") && dialect.bareNameReaches(name)) {
            return name;
        }
        return "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String asMainsSqlIdent(String name) {
        return "\"" + name.replace("\"", "\"\"") + "\"";
    }
}
