// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.executionplan.MirJson;
import com.legend.executionplan.SeamMirJson;
import com.legend.json.Json;
import com.legend.sql.SqlDdl;
import com.legend.sql.dialect.CatalogModel;
import com.legend.sql.dialect.CatalogType;
import com.legend.sql.dialect.Lexicon;
import com.legend.sql.dialect.RustDialects;
import com.legend.sql.dialect.SqlDialect;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * {@link RustDialects} over the Rust library (META-INF/services names it): a dialect is a {@link RustDialect}, DuckDB's
 * tables come from the seam's {@code duckdb.tables}, and a dialect's stored reads and table names from
 * {@code readsStored} and {@code tableName} (rust/lite-dialect/SEAM.md).
 */
public final class RustDialectProvider implements RustDialects {

    @Override
    public SqlDialect dialect(String name) {
        return new RustDialect(name);
    }

    @Override
    public SqlDialect dialect(String name, java.util.function.Supplier<Map<String, Object>> spec) {
        return new RustDialect(name, spec);
    }

    private static String spec(String name) {
        Map<String, Object> s = new LinkedHashMap<>();
        s.put("dialect", name);
        s.put("server", null);
        // (engineScanOrder: no field of a spec since main's B9 deleted legend-engine's scan order, 2026-12-02)
        return Json.toCompact(s);
    }

    private static Json.Obj tables(String name) {
        String answer;
        try {
            answer = Lite.shared().dialect(spec(name), "duckdb.tables", "{}");
        } catch (LiteRefusal refusal) {
            throw RustDialect.rethrown(refusal.kind(), String.valueOf(refusal.getMessage()));
        }
        return (Json.Obj) Json.parse(answer);
    }

    @Override
    public Lexicon lexicon(String name) {
        Json.Obj l = tables(name).getObj("lexicon");
        Set<String> words = new LinkedHashSet<>();
        for (Json.Node w : l.getArr("reservedWords").items()) {
            words.add(((Json.Str) w).value());
        }
        return new Lexicon(l.getString("quoteChar").charAt(0), words);
    }

    @Override
    public Map<String, CatalogType> catalogTypes(String name) {
        Map<String, CatalogType> out = new LinkedHashMap<>();
        for (Map.Entry<String, Json.Node> e : tables(name).getObj("catalogTypes").fields().entrySet()) {
            Json.Obj t = (Json.Obj) e.getValue();
            out.put(e.getKey(), new CatalogType(CatalogType.Read.valueOf(t.getString("read")),
                    t.getStringOr("declared", null), t.getStringOr("conversion", null), t.getStringOr("reason", null)));
        }
        return Collections.unmodifiableMap(out);
    }

    @Override
    public Map<String, String> catalogRefused(String name) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Map.Entry<String, Json.Node> e : tables(name).getObj("catalogRefused").fields().entrySet()) {
            out.put(e.getKey(), ((Json.Str) e.getValue()).value());
        }
        return Collections.unmodifiableMap(out);
    }

    @Override
    public boolean readsStored(String name, SqlDdl.ColumnType type) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("type", MirJson.columnType(type));
        String answer;
        try {
            answer = Lite.shared().dialect(spec(name), "readsStored", Json.toCompact(args));
        } catch (LiteRefusal refusal) {
            throw RustDialect.rethrown(refusal.kind(), String.valueOf(refusal.getMessage()));
        }
        return Boolean.parseBoolean(answer);
    }

    @Override
    public String tableName(String name, String table, com.legend.sql.NameQuoting quoting) {
        Map<String, Object> q = new LinkedHashMap<>();
        q.put("schema", quoting.schema());
        q.put("table", quoting.table());
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("name", table);
        args.put("quoting", q);
        String answer;
        try {
            answer = Lite.shared().dialect(spec(name), "tableName", Json.toCompact(args));
        } catch (LiteRefusal refusal) {
            throw RustDialect.rethrown(refusal.kind(), String.valueOf(refusal.getMessage()));
        }
        return ((Json.Str) Json.parse(answer)).value();
    }

    /** The seam's {@code sharedRelationsInPlace} (every dialect's, asked of DuckDb's):
     *  the query read back as the library writes it, nested as deep as a plan's MirJson is read. */
    @Override
    public com.legend.sql.SqlQuery sharedRelationsInPlace(com.legend.sql.SqlQuery query) {
        // (a deep tree's hand-off is made again on a deep stack where its own recursion overflows: RustDialect.handed)
        return RustDialect.handed(() -> {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("query", SeamMirJson.query(query));
            return SeamMirJson.readQuery(
                    (Json.Obj) RustDialect.asked(spec("DuckDb"), "sharedRelationsInPlace", args));
        });
    }

    /** The seam's {@code passed}: the dialect's tree after its render passes. */
    @Override
    public com.legend.sql.SqlQuery passed(SqlDialect dialect, com.legend.sql.SqlQuery query) {
        return (dialect instanceof RustDialect r ? r : new RustDialect(dialect.getClass().getSimpleName()))
                .passed(query);
    }

    // ---- the layer's classes' other members (stage S, 2026-12-23), each one op of the seam

    /** One op asked of {@code dialect}, its answer parsed; a refusal rethrown as Java's class. */
    private static Json.Node asked(String dialect, String op, Map<String, Object> args) {
        // (inside a hand-off, with its type table: RustDialect.asked)
        return RustDialect.asked(spec(dialect), op, args);
    }

    // ---- CatalogModel's statics (stage S step S4, 2026-12-29), each one op of the seam asked of the dialect's own
    // spec (H2's settings with it)

    @Override
    public boolean librarys(SqlDialect dialect) {
        return dialect instanceof RustDialect;
    }

    /** The library's dialect a shadow of {@code CatalogModel} was handed; another {@link SqlDialect} is none (the
     *  shadow answers such a dialect itself, as main's class does, and never sends it here). */
    private static RustDialect library(SqlDialect dialect) {
        if (dialect instanceof RustDialect r) {
            return r;
        }
        throw new IllegalStateException("CatalogModel's Database writer is the Rust library's, asked of the library's"
                + " dialects: " + dialect.getClass().getName() + " is not one");
    }

    @Override
    public CatalogModel.Database catalogDatabase(SqlDialect dialect, String path,
            @com.legend.base.Nullable String schema, String table,
            java.util.List<CatalogModel.Column> columns, boolean convertible) {
        return library(dialect).catalogDatabase(path, schema, table, columns, convertible);
    }

    @Override
    public CatalogModel.Several catalogSeveral(SqlDialect dialect, String path,
            java.util.List<CatalogModel.Table> tables) {
        return library(dialect).catalogSeveral(path, tables);
    }

    @Override
    public java.util.List<CatalogModel.Conversion> catalogCopyConversions(SqlDialect dialect,
            java.util.List<CatalogModel.Column> columns) {
        return library(dialect).catalogCopyConversions(columns);
    }

    @Override
    public String catalogIdent(SqlDialect dialect, String name) {
        return library(dialect).catalogIdent(name);
    }

    @Override
    public String catalogSqlIdent(String name) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("name", name);
        return ((Json.Str) asked("DuckDb", "catalogModel.sqlIdent", args)).value();
    }

    @Override
    public boolean quotedIdentifier(String name, char quote) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("name", name);
        args.put("quote", String.valueOf(quote));
        return ((Json.Bool) asked("DuckDb", "quotedIdentifier", args)).value();
    }

    @Override
    public boolean inASessionsZone(com.legend.sql.SqlExpr e) {
        return RustDialect.handed(() -> {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("expr", SeamMirJson.expr(e));
            return ((Json.Bool) asked("DuckDb", "inASessionsZone", args)).value();
        });
    }

    @Override
    public String snowflakeColumnName(com.legend.sql.SqlExpr.Column c) {
        return RustDialect.handed(() -> {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("column", SeamMirJson.expr(c));
            return ((Json.Str) asked("Snowflake", "snowflake.columnName", args)).value();
        });
    }

    @Override
    public boolean snowflakePlain(boolean dateTime, String iso) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("iso", iso);
        return ((Json.Bool) asked("Snowflake", dateTime ? "snowflake.plainDateTime" : "snowflake.plainDate", args))
                .value();
    }

    @Override
    public Set<com.legend.sql.SqlFn> operandsInAQuery(String name) {
        java.util.EnumSet<com.legend.sql.SqlFn> out = java.util.EnumSet.noneOf(com.legend.sql.SqlFn.class);
        for (Json.Node f : ((Json.Arr) asked(name, "operandsInAQuery", Map.of())).items()) {
            out.add(com.legend.sql.SqlFn.valueOf(((Json.Str) f).value()));
        }
        return Collections.unmodifiableSet(out);
    }

    @Override
    public String engineText(SqlDdl.ColumnType type) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("type", MirJson.columnType(type));
        return ((Json.Str) asked("DuckDb", "ddlSpelling.engineText", args)).value();
    }

    @Override
    public String unspelledMessage(SqlDdl.ColumnType.Kind kind) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("kind", kind.name());
        return ((Json.Str) asked("DuckDb", "ddlSpelling.unspelled", args)).value();
    }

    @Override
    public SqlDialect.DatabaseSettings h2Settings(java.util.List<SqlDialect.Setting> required) {
        java.util.List<Object> settings = new java.util.ArrayList<>();
        for (SqlDialect.Setting s : required) {
            settings.add(java.util.List.of(s.name(), s.value()));
        }
        Map<String, Object> args = new LinkedHashMap<>();
        args.put("settings", settings);
        Json.Obj o = (Json.Obj) asked("H2", "h2.settings", args);
        java.util.List<SqlDialect.Setting> answered = new java.util.ArrayList<>();
        for (Json.Node n : o.getArr("required").items()) {
            Json.Obj r = (Json.Obj) n;
            answered.add(new SqlDialect.Setting(r.getString("name"), r.getString("value")));
        }
        return new SqlDialect.DatabaseSettings(answered, o.getString("readBack"));
    }

    @Override
    public Set<String> h2FreedByTheEngine() {
        Set<String> words = new LinkedHashSet<>();
        for (Json.Node w : ((Json.Arr) asked("H2", "h2.freedByTheEngine", Map.of())).items()) {
            words.add(((Json.Str) w).value());
        }
        return Collections.unmodifiableSet(words);
    }

    @Override
    public com.legend.sql.SqlExpr duckDbJoinCondition(com.legend.sql.SqlSource.Join.Kind kind,
            com.legend.sql.SqlExpr on) {
        return RustDialect.handed(() -> {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("kind", kind.name());
            args.put("on", SeamMirJson.expr(on));
            Json.Obj o = (Json.Obj) asked("DuckDb", "duckdb.joinCondition", args);
            // kept: Java's method returns its argument, the same object
            return o.getBool("kept") ? on : SeamMirJson.readExpr(o.getObj("on"));
        });
    }
}
