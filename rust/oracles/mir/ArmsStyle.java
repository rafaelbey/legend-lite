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
 * Stage B, part B2, wave 3, helper style (mergeB/helpers/style/BRIEF.md): the arms of the edge's upstream style that no
 * dumped call reaches -- inputs main's Java constructors make at 8d6bc27c5, written as MirJson, READ BACK, and answered
 * by a FRESH dialect of main's {@code edge.PureText.dialect(type)} (config {@code {"style":"upstream"}}) and, where the
 * product's answer pins the hook's product default, by a fresh product dialect (config null), in the inputs helper's
 * line format. dialectA's ArmsA.java adapted. Two ops of the differential's own: {@code raw} (input
 * {@code {"statement", "writtenFor"}}, answer the text) and {@code facts} (input {@code {}}, answer the canonical text
 * of the facts a style may move: {@link #factsText}).
 *
 * <p>Run on mainB's jars (arms.sh): {@code java -Xss64m -cp <cp> ArmsStyle.java <theme> <out> [inputs]}.
 *
 * <p>FITTED 2026-12-07 (stage C, the merge of main at f9d7c7c530, part C3) to main at f9d7c7c530, whose jars it now
 * runs on (the stage C jar snapshot, the head's MirJson first): the scan theme asks no scan order (main's B9,
 * b014747715, deleted StableScanOrder and the edge DuckDB's read of {@code legend.exec.engineScanOrder}; register
 * S446): its lines are the product's and the edge's DuckDB; the raw theme also answers each edge DuckDB and Postgres
 * line's input on main's {@code compat.HarnessText} of that name (config {@code {"style":"harness"}}: main's PureText
 * translates legend-engine's H2 text no more, the tests' harness does, ce78537498), those lines written after the
 * others, and a raw line's kind is "Args" -- so the raw and scan themes write, byte for byte, the stage C re-freeze of
 * stageb-style-raw-arms.jsonl and stageb-style-scan-arms.jsonl (ReAnswer.java's lines, then its harness lines). The
 * facts and texts themes are unchanged (their lines main's answers at f9d7c7c530, as the re-freeze's).
 */
public final class ArmsStyle {

    private ArmsStyle() {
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

    static final String UPSTREAM = "{\"style\":\"upstream\"}";
    static final String HARNESS = "{\"style\":\"harness\"}";

    private static final List<String> LINES = new ArrayList<>();
    /** the harness's lines (the raw theme's), written after the others */
    private static final List<String> HARNESS_LINES = new ArrayList<>();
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
            oc("ld", new SqlType.Array(DOUBLE)), oc("ls", new SqlType.Array(VARCHAR)));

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

    /** {@code x} projected as {@code v} over the table: as a statement, as text and after the passes, on every edge
     *  dialect. */
    static void e(Maker m) {
        SqlExpr x;
        try {
            x = m.make();
        } catch (RuntimeException ex) {
            refusedByConstructor++;
            return;
        }
        SqlSelect q = select(t(), List.of(p(x, "v")), null);
        for (String op : List.of("query.renderStatement", "query.render", "passed")) {
            add(op, q, UPSTREAM, DIALECTS);
        }
    }

    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "raw" -> raw(Path.of(args[2]));
            case "facts" -> facts();
            case "texts" -> texts();
            case "scan" -> scan();
            default -> throw new IllegalArgumentException(args[0]);
        }
        Files.writeString(Path.of(args[1]), String.join("", LINES) + String.join("", HARNESS_LINES),
                StandardCharsets.UTF_8);
        System.out.println(args[0] + ": " + (LINES.size() + HARNESS_LINES.size()) + " lines " + PER
                + "; refused by a constructor " + refusedByConstructor);
    }

    // ---- raw: legend-engine's H2 text, translated by the harness's DuckDB and Postgres (main's HarnessText; until
    // 2026-12-07 the edge's, RawSqlBoundary.translated); the edge and the product run it as written

    static void raw(Path statements) throws IOException {
        Json.Arr all = (Json.Arr) Json.parse(Files.readString(statements), DEEP);
        Set<String> texts = new java.util.LinkedHashSet<>();
        for (Json.Node n : all.items()) {
            texts.add(((Json.Str) ((Json.Arr) n).items().get(1)).value());
        }
        // a few of the boundary's own arms beside the corpus's text
        texts.addAll(List.of("Create Table f(x FLOAT, order INT, b BIT, c CLOB)",
                "create table s.T(\"ID\" INT, val DOUBLE, t TINYINT, primary key(ID))",
                "insert into T (id, name, \"Quoted\") values (1, 'a', 2)",
                "select count(*), count( * ) from T", "select count(*) from T where x = 1",
                "SELECT H2VERSION()", "Drop schema S if exists cascade", "create schema S",
                "create schema if not exists S", "update T set ts = CURRENT_TIMESTAMP()",
                "CREATE TABLE T(ÉTÉ INT, Name VARCHAR(20))", "insert into T (ÉTÉ) values (1)", ""));
        for (String s : texts) {
            for (String w : new String[] {"H2", null, "DuckDB", "Postgres"}) {
                Map<String, Object> in = new LinkedHashMap<>();
                in.put("statement", s);
                in.put("writtenFor", w);
                add("raw", in, UPSTREAM, w != null && w.equals("H2") ? DIALECTS
                        : List.of("DuckDb", "Postgres", "H2"));
                add("raw", in, HARNESS, List.of("DuckDb", "Postgres"));
                add("raw", in, null, List.of("DuckDb", "Postgres"));
            }
        }
    }

    // ---- facts: what a style may move (H2's settings)

    static void facts() {
        add("facts", new LinkedHashMap<String, Object>(), UPSTREAM, DIALECTS);
        add("facts", new LinkedHashMap<String, Object>(), null, DIALECTS);
    }

    /** The facts a style may move, as one text Rust's differential writes alike: the database settings, the session
     *  setups. */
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

    // ---- texts: the print forms, the float literal processors, the TDSNull joins, SQLite's arithmetic, MongoDB's dates

    static void texts() {
        // a Float's text: a column, literals of each magnitude and kind, the non-finite ones
        e(() -> call(SqlFn.FLOAT_TO_TEXT, c("d")));
        for (double v : new double[] {1.5, 1.3421e-8, 1.0e-7, 0.001, 1.0e7, 1.2345e20, -2.5e-4, 0.0, -0.0, 123456.789,
                Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN, Double.MAX_VALUE, Double.MIN_VALUE}) {
            e(() -> call(SqlFn.FLOAT_TO_TEXT, dbl(v)));
            e(() -> call(SqlFn.FLOAT_TO_TEXT, dec(v)));
            e(() -> call(SqlFn.CONCAT, str("x="), call(SqlFn.FLOAT_TO_TEXT, dbl(v))));
        }
        e(() -> call(SqlFn.FLOAT_TO_TEXT, call(SqlFn.PLUS, c("d"), dbl(1.5))));
        e(() -> call(SqlFn.FLOAT_TO_TEXT, call(SqlFn.FLOAT_TO_TEXT, c("d"))));
        // inside a lambda: each element's text
        e(() -> new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG, call(SqlFn.LIST_TRANSFORM, c("ld"),
                new SqlExpr.Lambda(List.of("x"), call(SqlFn.FLOAT_TO_TEXT,
                        SqlExpr.Column.derived(null, "x")))), List.of(str(","))));
        // a DateTime's text: legend-pure's print form
        e(() -> call(SqlFn.DATETIME_TO_TEXT, c("ts")));
        e(() -> call(SqlFn.CONCAT, call(SqlFn.DATETIME_TO_TEXT, c("ts")), str("!")));
        e(() -> call(SqlFn.DATETIME_TO_TEXT, c("dt")));
        // a joined element's text: a list's elements, a row's cells (with a separator, none, an empty one), alone
        e(() -> new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG, call(SqlFn.LIST_TRANSFORM, c("ls"),
                new SqlExpr.Lambda(List.of("x"), call(SqlFn.CELL_TEXT, SqlExpr.Column.derived(null, "x")))),
                List.of(str(","))));
        for (SqlExpr sep : List.of(str(","), str(""), str(" | "))) {
            e(() -> call(SqlFn.COALESCE, new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG,
                    new SqlExpr.ArrayLit(List.of(call(SqlFn.CELL_TEXT, c("s")), call(SqlFn.CELL_TEXT, c("n")),
                            call(SqlFn.CELL_TEXT, c("d")))), List.of(sep)), str("")));
            e(() -> call(SqlFn.COALESCE, new SqlExpr.ReduceCollection(SqlAgg.Fn.STRING_AGG,
                    new SqlExpr.ArrayLit(List.of(call(SqlFn.CELL_TEXT, c("s")))), List.of(sep)), str("")));
        }
        e(() -> call(SqlFn.CELL_TEXT, c("s")));
        e(() -> call(SqlFn.CELL_TEXT, call(SqlFn.FLOAT_TO_TEXT, c("d"))));
        e(() -> call(SqlFn.CONCAT, call(SqlFn.CELL_TEXT, c("n")), str("|"), call(SqlFn.CELL_TEXT, c("s"))));
        // a Decimal's arithmetic: SQLite's REAL arithmetic on the edge (the product refuses it by name)
        for (SqlFn f : List.of(SqlFn.PLUS, SqlFn.MINUS, SqlFn.TIMES, SqlFn.DIVIDE)) {
            e(() -> call(f, c("m"), c("m")));
            e(() -> call(f, c("m"), i(2)));
            e(() -> call(f, c("d"), c("m")));
        }
        // MongoDB's date-time texts: a timestamp's text, a format's argument, a JSON object's member
        e(() -> new SqlExpr.Cast(c("ts"), VARCHAR, SqlExpr.Reason.USER));
        e(() -> new SqlExpr.Cast(c("dt"), VARCHAR, SqlExpr.Reason.USER));
        e(() -> call(SqlFn.FORMAT, str("at %s"), c("ts")));
        e(() -> new SqlExpr.Cast(new SqlExpr.JsonObject(List.of(str("k"), c("ts"), str("j"), c("dt"))), VARCHAR,
                SqlExpr.Reason.USER));
        e(() -> new SqlExpr.Cast(new SqlExpr.JsonArray(List.of(c("ts"), c("dt"))), VARCHAR, SqlExpr.Reason.USER));
        e(() -> new SqlExpr.Cast(new SqlExpr.JsonObject(List.of(str("k"), new SqlExpr.JsonObject(List.of(str("in"),
                c("ts"))))), VARCHAR, SqlExpr.Reason.USER));
        e(() -> call(SqlFn.CELL_TEXT, c("ts")));
    }

    // ---- scan: legend-engine's scan order, the edge's DuckDB's alone (the product's never: main's W6); since main's B9
    // (2026-12-07 here) no dialect's: the product's and the edge's DuckDB order nothing they were not asked to

    static void scan() {
        SqlSource joined = new SqlSource.Join(t(), u(), SqlSource.Join.Kind.INNER,
                call(SqlFn.EQUAL, c("n"), SqlExpr.Column.of("t1", COLUMNS, "n")));
        SqlSelect q = new SqlSelect(List.of(p(c("s"), "s")), false, joined, null, List.of(), null, null, List.of(), 2L,
                null, List.of());
        SqlSelect one = new SqlSelect(List.of(p(c("s"), "s")), false, t(), null, List.of(), null, null, List.of(), 3L,
                null, List.of());
        for (SqlSelect s : List.of(q, one)) {
            for (String op : List.of("query.render", "query.renderStatement")) {
                add(op, s, null, List.of("DuckDb"));
                add(op, s, UPSTREAM, List.of("DuckDb"));
            }
        }
    }

    // ---- the lines

    static SqlDialect fresh(String name, String config) {
        if (HARNESS.equals(config)) {
            // main deleted compat.HarnessText (#153, 85546560c6), and the owner's ruling 54 deletes the Rust library's
            // harness style with it: its lines re-key to the product at stage D's re-freeze (the merge of main at
            // 2a35b99442, 2026-12-07), so a harness line is refused by name, never answered in another style
            throw new IllegalStateException("the harness style left with main's HarnessText (ruling 54): " + name);
        }
        if (config != null) {
            return PureText.dialect(TYPES.get(name));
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
        // a raw line's kind: the re-freeze's label of a side op's arguments (ReAnswer.java's kindOf)
        String kind = input instanceof Map<?, ?> ? ("raw".equals(op) ? "Args" : op) : input.getClass().getSimpleName();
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
            if (out.startsWith("{\"throws\":\"java.lang.ClassCastException\"")) {
                System.out.println("  defect (no line): " + name + " " + op + ": " + out);
                continue;
            }
            (HARNESS.equals(config) ? HARNESS_LINES : LINES).add("{\"dialect\":" + quote(name) + ",\"config\":" + config
                    + ",\"fresh\":true,\"op\":" + quote(op) + ",\"kind\":" + quote(kind) + ",\"mir\":" + mir
                    + ",\"answer\":" + out + "}\n");
            PER.merge(name + (config == null ? "" : HARNESS.equals(config) ? "+" : "*"), 1, Integer::sum);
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
