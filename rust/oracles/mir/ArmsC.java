// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.edge.PureText;
import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Stage C, part C2, helper dialect (mergeC/helpers/dialect/BRIEF.md): the arms main added or changed at f9d7c7c530
 * that no dumped call may reach -- inputs main's Java constructors make, written as MirJson, READ BACK, and answered by
 * a FRESH dialect of main's at f9d7c7c530 (the inputs helper's jar snapshot): config null the product's class,
 * {@code {"style":"upstream"}} main's {@code edge.PureText.dialect(type)}, {@code {"style":"harness"}} main's
 * {@code compat.HarnessText.dialect(type)} (its DuckDb and Postgres). Stage B's ArmsStyle.java adapted. Ops: the
 * query ops, {@code passed}, {@code raw} (input {@code {"statement", "writtenFor"}}) and {@code facts} (input
 * {@code {}}, the facts a style may move).
 *
 * <p>Run: {@code java -Xss64m -cp <snapshot cp> ArmsC.java <theme> <out> [input]}.
 */
public final class ArmsC {

    private ArmsC() {
    }

    static final Map<String, DatabaseType> TYPES = new LinkedHashMap<>();

    static {
        TYPES.put("DuckDb", DatabaseType.DuckDB);
        TYPES.put("H2", DatabaseType.H2);
        TYPES.put("Postgres", DatabaseType.Postgres);
        TYPES.put("SQLite", DatabaseType.SQLite);
        TYPES.put("Trino", DatabaseType.Trino);
        TYPES.put("Databricks", DatabaseType.Databricks);
        TYPES.put("ClickHouse", DatabaseType.ClickHouse);
        TYPES.put("BigQuery", DatabaseType.BigQuery);
        TYPES.put("Snowflake", DatabaseType.Snowflake);
        TYPES.put("MariaDb", DatabaseType.MariaDB);
        TYPES.put("MySql", DatabaseType.MySQL);
        TYPES.put("MongoDb", DatabaseType.MongoDB);
    }

    static final List<String> DIALECTS = List.copyOf(TYPES.keySet());
    static final List<String> HARNESSED = List.of("DuckDb", "Postgres");

    static final String UPSTREAM = "{\"style\":\"upstream\"}";
    static final String HARNESS = "{\"style\":\"harness\"}";
    static final List<String> CONFIGS = java.util.Arrays.asList(null, UPSTREAM);

    private static final List<String> LINES = new ArrayList<>();
    private static final List<String> CRASHES = new ArrayList<>();
    private static final Set<String> SEEN = new HashSet<>();
    private static final Map<String, Integer> PER = new LinkedHashMap<>();
    private static final Json.Config DEEP = new Json.Config(1 << 20);

    static final SqlType BIGINT = SqlType.Scalar.BIGINT;
    static final SqlType VARCHAR = SqlType.Scalar.VARCHAR;
    static final SqlType DOUBLE = SqlType.Scalar.DOUBLE;
    static final SqlType DATE = SqlType.Scalar.DATE;
    static final SqlType TIMESTAMP = SqlType.Scalar.TIMESTAMP;
    static final SqlType BOOLEAN = SqlType.Scalar.BOOLEAN;

    static final List<OutputCol> COLUMNS = List.of(oc("s", VARCHAR), oc("n", BIGINT), oc("d", DOUBLE), oc("dt", DATE),
            oc("ts", TIMESTAMP), oc("b", BOOLEAN), oc("m", new SqlType.Decimal(18, 4)),
            oc("ld", new SqlType.Array(DOUBLE)), oc("ls", new SqlType.Array(VARCHAR)), oc("j", SqlType.Scalar.JSON));

    static OutputCol oc(String name, SqlType type) {
        return new OutputCol(name, type, true, OutputCol.Origin.PHYSICAL);
    }

    static SqlSource t() {
        return new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE);
    }

    static SqlSource u() {
        return new SqlSource.Table("u", "t1", COLUMNS, false, Map.of(), NameQuoting.BARE);
    }

    static SqlExpr c(String name) {
        return SqlExpr.Column.of("t0", COLUMNS, name);
    }

    static SqlExpr call(SqlFn fn, SqlExpr... args) {
        return SqlExpr.Call.of(fn, args);
    }

    static SqlExpr str(String s) {
        return new SqlExpr.StringLit(s);
    }

    static SqlExpr i(long v) {
        return new SqlExpr.IntLit(v);
    }

    static SqlExpr dbl(double v) {
        return SqlExpr.FloatLit.of(v, SqlExpr.FloatLit.Kind.DOUBLE);
    }

    static SqlExpr dec(double v) {
        return new SqlExpr.FloatLit(v);
    }

    static SqlExpr cast(SqlExpr v, SqlType t, SqlExpr.Reason r) {
        return new SqlExpr.Cast(v, t, r);
    }

    static SqlSelect.Projection p(SqlExpr e, String alias) {
        return e.type() instanceof TypeFact.Typed t
                ? new SqlSelect.Projection(e, alias, new OutputCol(alias, t.type(), true))
                : new SqlSelect.Projection(e, alias, null);
    }

    static SqlSelect select(SqlSource from, List<SqlSelect.Projection> ps, SqlExpr where) {
        return new SqlSelect(ps, false, from, where, List.of(), null, null, List.of(), null, null, List.of());
    }

    interface Maker {
        SqlExpr make();
    }

    static int refusedByConstructor;

    /** {@code x} projected as {@code v} over the table: as a statement, as text and after the passes, on every
     *  dialect of each config in {@code configs}. */
    static void e(List<String> configs, Maker m) {
        SqlExpr x;
        try {
            x = m.make();
        } catch (RuntimeException ex) {
            refusedByConstructor++;
            return;
        }
        SqlSelect q = select(t(), List.of(p(x, "v")), null);
        for (String config : configs) {
            for (String op : List.of("query.renderStatement", "query.render", "passed")) {
                add(op, q, config, DIALECTS);
            }
        }
    }

    /** {@code x} as a filter of the table (a condition). */
    static void where(List<String> configs, Maker m) {
        SqlExpr x;
        try {
            x = m.make();
        } catch (RuntimeException ex) {
            refusedByConstructor++;
            return;
        }
        SqlSelect q = select(t(), List.of(p(c("s"), "s")), x);
        for (String config : configs) {
            for (String op : List.of("query.renderStatement", "passed")) {
                add(op, q, config, DIALECTS);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "dbtext" -> dbtext();
            case "regexp" -> regexp();
            case "regexp2" -> regexp2();
            case "rawsrc" -> rawsrc();
            case "trim" -> trim();
            case "texts" -> texts();
            case "ff9" -> ff9();
            case "raw" -> raw(Path.of(args[2]));
            case "facts" -> facts();
            case "scan" -> scan();
            case "decimal" -> decimal();
            default -> throw new IllegalArgumentException(args[0]);
        }
        Files.writeString(Path.of(args[1]), String.join("", LINES), StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[1] + ".crash"), String.join("", CRASHES), StandardCharsets.UTF_8);
        System.out.println(args[0] + ": " + LINES.size() + " lines " + PER + "; JDK crashes " + CRASHES.size()
                + "; refused by a constructor " + refusedByConstructor);
    }

    // ---- dbtext: Reason.DATABASE_TEXT, the plain cast (AnsiSqlRenderer.databaseText), MongoDB's refusal

    static void dbtext() {
        SqlExpr.Reason r = SqlExpr.Reason.DATABASE_TEXT;
        for (String col : List.of("s", "n", "d", "dt", "ts", "b", "m", "ld", "j")) {
            e(CONFIGS, () -> cast(c(col), VARCHAR, r));
        }
        e(CONFIGS, () -> cast(dbl(1.5), VARCHAR, r));
        e(CONFIGS, () -> cast(dbl(1.3421e-8), VARCHAR, r));
        e(CONFIGS, () -> cast(dec(2.25), VARCHAR, r));
        e(CONFIGS, () -> cast(i(42), VARCHAR, r));
        e(CONFIGS, () -> cast(new SqlExpr.NullLit(), VARCHAR, r));
        e(CONFIGS, () -> cast(new SqlExpr.TimestampLit("2014-01-01T10:20:30.123456789"), VARCHAR, r));
        e(CONFIGS, () -> cast(new SqlExpr.DateLit("2014-01-01"), VARCHAR, r));
        e(CONFIGS, () -> cast(new SqlExpr.BoolLit(true), VARCHAR, r));
        e(CONFIGS, () -> cast(str("x"), VARCHAR, r));
        e(CONFIGS, () -> cast(call(SqlFn.PLUS, c("d"), dbl(1.0)), VARCHAR, r));
        e(CONFIGS, () -> call(SqlFn.CONCAT, str("x="), cast(c("d"), VARCHAR, r)));
        e(CONFIGS, () -> call(SqlFn.COALESCE, cast(c("ts"), VARCHAR, r), str("TDSNull")));
        e(CONFIGS, () -> cast(cast(c("d"), VARCHAR, r), VARCHAR, SqlExpr.Reason.USER));
        // a target other than text: Java's IllegalStateException
        e(CONFIGS, () -> cast(c("s"), BIGINT, r));
        e(CONFIGS, () -> cast(c("n"), DOUBLE, r));
        e(CONFIGS, () -> cast(c("s"), new SqlType.Decimal(10, 2), r));
        e(CONFIGS, () -> cast(c("s"), DATE, r));
        // in a lambda and an aggregate
        e(CONFIGS, () -> new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG, call(SqlFn.LIST_TRANSFORM, c("ld"),
                new SqlExpr.Lambda(List.of("x"), cast(SqlExpr.Column.derived(null, "x"), VARCHAR, r))),
                List.of(str(","))));
        where(CONFIGS, () -> call(SqlFn.EQUAL, cast(c("d"), VARCHAR, r), str("1.5")));
        // a Case of the reason too (MirJson reads it; no dialect arm reads a Case's reason for it)
        e(CONFIGS, () -> new SqlExpr.Case(List.of(new SqlExpr.Case.When(c("b"), str("a"))), str("b"), r));
    }

    // ---- regexp: H2's regexpReplace (ec5b7bc13d, 2268ca7387, 820b1d8b7d, c9a3a1a4b4) and every dialect's options

    static void regexp() {
        List<String> patterns = List.of("b", "a(b)c", "\\d+", "\\\\", "x\\1", "(a)\\2", "[\\s\\S]", "\\", "a|b", "");
        List<String> replacements = List.of("X", "$1", "$0", "$7", "$8", "$9", "$12", "$", "x$", "${n}", "\\$1",
                "\\", "a\\", "1abc", "9", "٣x", "$٣", "\\٣", "a$1b$2", "");
        List<String> options = java.util.Arrays.asList(null, "", "g", "i", "c", "gi", "ig", "ic", "ci", "gic", "x",
                "gx", "m");
        for (String pat : patterns) {
            for (String rep : replacements) {
                for (String opt : options) {
                    e(CONFIGS, () -> opt == null ? call(SqlFn.REGEXP_REPLACE, c("s"), str(pat), str(rep))
                            : call(SqlFn.REGEXP_REPLACE, c("s"), str(pat), str(rep), str(opt)));
                }
            }
        }
        // no literal: the pattern, the replacement, the options
        for (String opt : java.util.Arrays.asList(null, "", "g", "i")) {
            e(CONFIGS, () -> opt == null ? call(SqlFn.REGEXP_REPLACE, c("s"), c("s"), str("x"))
                    : call(SqlFn.REGEXP_REPLACE, c("s"), c("s"), str("x"), str(opt)));
            e(CONFIGS, () -> opt == null ? call(SqlFn.REGEXP_REPLACE, c("s"), str("a"), c("s"))
                    : call(SqlFn.REGEXP_REPLACE, c("s"), str("a"), c("s"), str(opt)));
        }
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), str("a"), str("b"), c("s")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, str("aXbXc"), str("X"), str("Y")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, str("aXbXc"), str("X"), str("Y"), str("g")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, call(SqlFn.LOWER, c("s")), str("a'b"), str("it's")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), str("a"), str("b"), new SqlExpr.NullLit()));
    }

    // ---- regexp2: REGEXP_REPLACE short of its arguments (Java's a.get(1) read before a.get(2), short-circuit)

    static void regexp2() {
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), c("s")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), str("a")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), new SqlExpr.NullLit(), str("x")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), str("a"), new SqlExpr.NullLit()));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), c("s"), str("x"), str("g")));
        e(CONFIGS, () -> call(SqlFn.REGEXP_REPLACE, c("s"), str("a"), str("b"), str("g"), str("i")));
    }

    // ---- trim: TRIM_AS_GIVEN's one-argument TRIM, Pure's six-character set, sqlTrim's space (5d8fec4ca6, 7c094393fa,
    // 12ebf22e70), the one-sided forms

    static void trim() {
        List<String> sets = List.of("\t\n\u000B\f\r ", " ", "0", ".", "\\", "'", "ab", "%_", "]", "^", "-", "x-z",
                "[:space:]", " ", "  ");
        for (SqlFn f : List.of(SqlFn.TRIM, SqlFn.LTRIM, SqlFn.RTRIM)) {
            e(CONFIGS, () -> call(f, c("s")));
            e(CONFIGS, () -> call(f, str(" \ta\n ")));
            for (String set : sets) {
                e(CONFIGS, () -> call(f, c("s"), str(set)));
                e(CONFIGS, () -> call(f, str("\t a  "), str(set)));
            }
            e(CONFIGS, () -> call(f, c("s"), c("s")));
            e(CONFIGS, () -> call(f, call(SqlFn.CONCAT, c("s"), str("x")), str("\t\n\u000B\f\r ")));
            where(CONFIGS, () -> call(SqlFn.EQUAL, call(f, c("s"), str("\t\n\u000B\f\r ")), str("a")));
        }
    }

    // ---- texts: the upstream style's deleted print forms (main's PureText keeps none of them) beside the product's;
    // DuckDB's NaN (2486d71a0e); MongoDB's date format (the product's on both)

    static void texts() {
        e(CONFIGS, () -> call(SqlFn.FLOAT_TO_TEXT, c("d")));
        for (double v : new double[] {1.5, 1.3421e-8, 1.0e-7, 0.001, 1.0e7, 1.2345e20, -2.5e-4, 0.0, -0.0, 123456.789,
                Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN, Double.MAX_VALUE, Double.MIN_VALUE}) {
            e(CONFIGS, () -> call(SqlFn.FLOAT_TO_TEXT, dbl(v)));
            e(CONFIGS, () -> call(SqlFn.FLOAT_TO_TEXT, dec(v)));
            e(CONFIGS, () -> call(SqlFn.CONCAT, str("x="), call(SqlFn.FLOAT_TO_TEXT, dbl(v))));
        }
        e(CONFIGS, () -> call(SqlFn.FLOAT_TO_TEXT, call(SqlFn.DIVIDE, dbl(0.0), dbl(0.0))));
        e(CONFIGS, () -> call(SqlFn.FLOAT_TO_TEXT, call(SqlFn.DIVIDE, c("d"), c("d"))));
        e(CONFIGS, () -> call(SqlFn.FLOAT_TO_TEXT, call(SqlFn.PLUS, c("d"), dbl(1.5))));
        e(CONFIGS, () -> call(SqlFn.FLOAT_TO_TEXT, call(SqlFn.FLOAT_TO_TEXT, c("d"))));
        e(CONFIGS, () -> call(SqlFn.FLOAT_FULL_TEXT, c("d")));
        e(CONFIGS, () -> new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG, call(SqlFn.LIST_TRANSFORM, c("ld"),
                new SqlExpr.Lambda(List.of("x"), call(SqlFn.FLOAT_TO_TEXT,
                        SqlExpr.Column.derived(null, "x")))), List.of(str(","))));
        e(CONFIGS, () -> call(SqlFn.DATETIME_TO_TEXT, c("ts")));
        e(CONFIGS, () -> call(SqlFn.CONCAT, call(SqlFn.DATETIME_TO_TEXT, c("ts")), str("!")));
        e(CONFIGS, () -> call(SqlFn.DATETIME_TO_TEXT, c("dt")));
        e(CONFIGS, () -> call(SqlFn.DATETIME_TO_TEXT, new SqlExpr.TimestampLit("2014-01-01T10:20:30.25")));
        e(CONFIGS, () -> new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG, call(SqlFn.LIST_TRANSFORM, c("ls"),
                new SqlExpr.Lambda(List.of("x"), call(SqlFn.CELL_TEXT, SqlExpr.Column.derived(null, "x")))),
                List.of(str(","))));
        for (SqlExpr sep : List.of(str(","), str(""), str(" | "))) {
            e(CONFIGS, () -> call(SqlFn.COALESCE, new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG,
                    new SqlExpr.ArrayLit(List.of(call(SqlFn.CELL_TEXT, c("s")), call(SqlFn.CELL_TEXT, c("n")),
                            call(SqlFn.CELL_TEXT, c("d")))), List.of(sep)), str("")));
        }
        e(CONFIGS, () -> call(SqlFn.CELL_TEXT, c("s")));
        e(CONFIGS, () -> call(SqlFn.CELL_TEXT, call(SqlFn.FLOAT_TO_TEXT, c("d"))));
        e(CONFIGS, () -> call(SqlFn.COALESCE, call(SqlFn.CELL_TEXT, c("s")), str("TDSNull")));
        // MongoDB's date-time texts: a timestamp's text, a format's argument, a JSON object's member
        e(CONFIGS, () -> cast(c("ts"), VARCHAR, SqlExpr.Reason.USER));
        e(CONFIGS, () -> cast(c("dt"), VARCHAR, SqlExpr.Reason.USER));
        e(CONFIGS, () -> call(SqlFn.FORMAT, str("at %s"), c("ts")));
        e(CONFIGS, () -> cast(new SqlExpr.JsonObject(List.of(str("k"), c("ts"), str("j"), c("dt"))), VARCHAR,
                SqlExpr.Reason.USER));
        e(CONFIGS, () -> call(SqlFn.CELL_TEXT, c("ts")));
    }

    // ---- ff9: Snowflake's date-time text to nine digits (11ef3e4f59), every dialect's cast of a date-time to text

    static void ff9() {
        for (SqlExpr.Reason r : SqlExpr.Reason.values()) {
            if (r == SqlExpr.Reason.JUDGE || r == SqlExpr.Reason.JUDGE_NANOS || r == SqlExpr.Reason.SLOT) {
                continue;
            }
            e(CONFIGS, () -> cast(c("ts"), VARCHAR, r));
            e(CONFIGS, () -> cast(new SqlExpr.TimestampLit("2014-01-01T10:20:30.123456789"), VARCHAR, r));
            e(CONFIGS, () -> cast(new SqlExpr.TimestampLit("2014-01-01T10:20:30"), VARCHAR, r));
            e(CONFIGS, () -> cast(call(SqlFn.NOW), VARCHAR, r));
        }
    }

    // ---- decimal: SQLite's decimal arithmetic, REAL on the edge (the product refuses it by name)

    static void decimal() {
        for (SqlFn f : List.of(SqlFn.PLUS, SqlFn.MINUS, SqlFn.TIMES, SqlFn.DIVIDE)) {
            e(CONFIGS, () -> call(f, c("m"), c("m")));
            e(CONFIGS, () -> call(f, c("m"), i(2)));
            e(CONFIGS, () -> call(f, c("d"), c("m")));
            e(CONFIGS, () -> call(f, c("m"), new SqlExpr.DecimalLit(new java.math.BigDecimal("1.50"))));
        }
        e(CONFIGS, () -> call(SqlFn.NEGATE, c("m")));
        e(CONFIGS, () -> call(SqlFn.ABS, c("m")));
    }

    // ---- scan: the upstream DuckDB orders nothing it was not asked to (B9: StableScanOrder deleted)

    static void scan() {
        SqlSource joined = new SqlSource.Join(t(), u(), SqlSource.Join.Kind.INNER,
                call(SqlFn.EQUAL, c("n"), SqlExpr.Column.of("t1", COLUMNS, "n")));
        SqlSelect q = new SqlSelect(List.of(p(c("s"), "s")), false, joined, null, List.of(), null, null, List.of(), 2L,
                null, List.of());
        SqlSelect one = new SqlSelect(List.of(p(c("s"), "s")), false, t(), null, List.of(), null, null, List.of(), 3L,
                null, List.of());
        for (SqlSelect s : List.of(q, one)) {
            for (String op : List.of("query.render", "query.renderStatement")) {
                add(op, s, UPSTREAM, DIALECTS);
                add(op, s, null, DIALECTS);
                add(op, s, HARNESS, HARNESSED);
            }
        }
    }

    // ---- raw: legend-engine's H2 text, translated by the harness's DuckDB and Postgres (main's HarnessText, ce78537498);
    // the product and the edge run it as written

    static void raw(Path statements) throws IOException {
        Json.Arr all = (Json.Arr) Json.parse(Files.readString(statements), DEEP);
        Set<String> texts = new java.util.LinkedHashSet<>();
        for (Json.Node n : all.items()) {
            texts.add(((Json.Str) ((Json.Arr) n).items().get(1)).value());
        }
        texts.addAll(List.of("Create Table f(x FLOAT, order INT, b BIT, c CLOB)",
                "create table s.T(\"ID\" INT, val DOUBLE, t TINYINT, primary key(ID))",
                "insert into T (id, name, \"Quoted\") values (1, 'a', 2)",
                "select count(*), count( * ) from T", "select count(*) from T where x = 1",
                "SELECT H2VERSION()", "Drop schema S if exists cascade", "create schema S",
                "create schema if not exists S", "update T set ts = CURRENT_TIMESTAMP()",
                "CREATE TABLE T(ÉTÉ INT, Name VARCHAR(20))", "insert into T (ÉTÉ) values (1)", "",
                "create table T(d DOUBLE PRECISION, e double, t tinyint, u TINYINT)"));
        for (String s : texts) {
            for (String w : new String[] {"H2", null, "DuckDB", "Postgres"}) {
                Map<String, Object> in = new LinkedHashMap<>();
                in.put("statement", s);
                in.put("writtenFor", w);
                add("raw", in, HARNESS, HARNESSED);
                add("raw", in, UPSTREAM, "H2".equals(w) ? DIALECTS : HARNESSED);
                add("raw", in, null, HARNESSED);
            }
        }
    }

    // ---- rawsrc: a query over a raw SQL source, its text sent through raw inside the walk (AnsiSqlRenderer's
    // SqlSource.RawSql arm), in the product's, the edge's and the harness's DuckDB and Postgres

    static void rawsrc() {
        List<OutputCol> outs = List.of(oc("ID", BIGINT), oc("order", VARCHAR));
        List<String> texts = List.of("select ID, order from T", "Create Table f(x FLOAT, order INT)",
                "select CURRENT_TIMESTAMP() as ts, H2VERSION() as v", "insert into T (id, name) values (1, 'a')",
                "select count(*) from T");
        for (String text : texts) {
            for (String w : new String[] {"H2", "DuckDB", "Postgres"}) {
                SqlSource src = new SqlSource.RawSql(text, "r0", outs, w);
                SqlSelect q = select(src, List.of(p(SqlExpr.Column.of("r0", outs, "ID"), "id")), null);
                for (String op : List.of("query.render", "query.renderStatement", "passed")) {
                    add(op, q, HARNESS, HARNESSED);
                    add(op, q, UPSTREAM, DIALECTS);
                    add(op, q, null, DIALECTS);
                }
            }
        }
    }

    // ---- facts: what a style may move (H2's settings: the edge's EngineDatabaseSettings)

    static void facts() {
        add("facts", new LinkedHashMap<String, Object>(), UPSTREAM, DIALECTS);
        add("facts", new LinkedHashMap<String, Object>(), null, DIALECTS);
        add("facts", new LinkedHashMap<String, Object>(), HARNESS, HARNESSED);
    }

    /** The facts a style may move, as one text Rust's differential writes alike (ArmsStyle's, the members renamed). */
    static String factsText(SqlDialect d) {
        StringBuilder b = new StringBuilder("databaseSettings=");
        SqlDialect.DatabaseSettings s = d.databaseSettings();
        if (s == null) {
            b.append("null");
        } else {
            b.append("{required=[");
            for (int k = 0; k < s.required().size(); k++) {
                b.append(k > 0 ? ", " : "").append(s.required().get(k).name()).append('=')
                        .append(s.required().get(k).value());
            }
            b.append("], readBack=").append(s.readBack()).append('}');
        }
        b.append("; sessionSetup=").append(d.sessionSetup());
        b.append("; testSessionSetup=").append(d.repeatableSessionSetup());
        return b.toString();
    }

    // ---- the lines

    static SqlDialect fresh(String name, String config) {
        if (UPSTREAM.equals(config)) {
            return PureText.dialect(TYPES.get(name));
        }
        if (HARNESS.equals(config)) {
            // main deleted compat.HarnessText (#153, 85546560c6), and the owner's ruling 54 deletes the Rust library's
            // harness style with it: its lines re-key to the product at stage D's re-freeze (the merge of main at
            // 2a35b99442, 2026-12-07), so a harness line is refused by name, never answered in another style
            throw new IllegalStateException("the harness style left with main's HarnessText (ruling 54): " + name);
        }
        try {
            return (SqlDialect) Class.forName("com.legend.sql.dialect." + name).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }

    static void add(String op, Object input, String config, List<String> dialects) {
        String mir;
        try {
            mir = mirOf(input);
            input = readBack(input, mir);
        } catch (RuntimeException e) {
            System.out.println("  refused by MirJson: " + op + " " + e);
            return;
        }
        String kind = input instanceof Map<?, ?> ? op : input.getClass().getSimpleName();
        for (String name : dialects) {
            if (!SEEN.add(name + '\u0000' + config + '\u0000' + op + '\u0000' + mir)) {
                continue;
            }
            String out;
            try {
                out = "{\"ok\":" + answerOf(fresh(name, config), op, input) + "}";
            } catch (RuntimeException e) {
                out = "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":"
                        + quote(String.valueOf(e.getMessage())) + "}";
            }
            if (out.startsWith("{\"throws\":\"java.lang.ClassCastException\"")
                    || out.startsWith("{\"throws\":\"java.lang.NullPointerException\"")
                    || out.startsWith("{\"throws\":\"java.lang.IndexOutOfBoundsException\"")
                    || out.startsWith("{\"throws\":\"java.lang.ArrayIndexOutOfBoundsException\"")
                    || out.startsWith("{\"throws\":\"java.lang.StringIndexOutOfBoundsException\"")) {
                CRASHES.add("{\"dialect\":" + quote(name) + ",\"config\":" + config + ",\"fresh\":true,\"op\":"
                        + quote(op) + ",\"kind\":" + quote(kind) + ",\"mir\":" + mir + ",\"answer\":" + out + "}\n");
                continue;
            }
            LINES.add("{\"dialect\":" + quote(name) + ",\"config\":" + config + ",\"fresh\":true,\"op\":" + quote(op)
                    + ",\"kind\":" + quote(kind) + ",\"mir\":" + mir + ",\"answer\":" + out + "}\n");
            PER.merge(name + (config == null ? "" : UPSTREAM.equals(config) ? "*" : "^"), 1, Integer::sum);
        }
    }

    static String mirOf(Object input) {
        Object tree = switch (input) {
            case SqlQuery q -> MirJson.query(q);
            case Map<?, ?> m -> m;
            default -> throw new IllegalStateException("no MirJson for " + input.getClass());
        };
        return Json.toCompact(tree);
    }

    static Object readBack(Object input, String mir) {
        if (input instanceof Map<?, ?>) {
            return input;
        }
        Json.Obj o = (Json.Obj) Json.parse(mir, DEEP);
        Object back = MirJson.readQuery(o);
        if (!mirOf(back).equals(mir)) {
            throw new IllegalStateException("MirJson does not write the read-back tree as it read it");
        }
        return back;
    }

    static String answerOf(SqlDialect d, String op, Object input) {
        return switch (op) {
            case "query.render" -> quote(d.render((SqlQuery) input));
            case "query.renderStatement" -> statement(d.renderStatement((SqlQuery) input));
            case "passed" -> quote(Json.toCompact(MirJson.query(com.legend.sql.dialect.PassedTrees.passed(d,
                    (SqlQuery) input))));
            case "raw" -> {
                Map<?, ?> m = (Map<?, ?>) input;
                yield quote(d.raw((String) m.get("statement"), (String) m.get("writtenFor")));
            }
            case "facts" -> quote(factsText(d));
            default -> throw new IllegalStateException(op);
        };
    }

    static String statement(RenderedStatement s) {
        return "{\"sql\":" + quote(s.sql()) + ",\"binds\":" + quote(String.valueOf(s.binds())) + ",\"regions\":"
                + quote(String.valueOf(s.regions())) + ",\"sites\":" + quote(String.valueOf(s.sites())) + "}";
    }

    /** The probes' own quoting ({@code MirDumpProbe.quote}). */
    static String quote(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (c < 0x20) {
                        b.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        b.append(c);
                    }
                }
            }
        }
        return b.append('"').toString();
    }
}
