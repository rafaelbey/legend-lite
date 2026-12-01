// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlTyping;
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
 * Stage B, part B2, helper dialectB (mergeB/helpers/dialectB/BRIEF.md): the arms of its themes -- inputs main's Java
 * constructors make at 8d6bc27c5, written as MirJson, READ BACK, and answered by a FRESH main dialect of each of the
 * twelve product classes, in the inputs helper's line format ({@code {"dialect","config","fresh","op","kind","mir",
 * "answer"}}, a statement's answer {@code {"sql","binds","regions","sites"}}: tools/ReAnswer8.java's). Stage A's
 * StageArms.java (mergeA/helpers/dialect3/arms) adapted to main at 8d6bc27c5. Every projection is aliased and every
 * FROM flat, so the answers hold the theme's arms and not the result labels or the select passes.
 *
 * <p>Run on mainB's jars (arms.sh): {@code java -Xss64m -cp <cp> ArmsB.java <theme> <out>}.
 */
public final class ArmsB {

    private ArmsB() {
    }

    static final List<String> DIALECTS = List.of("DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks",
            "ClickHouse", "BigQuery", "Snowflake", "MariaDb", "MySql", "MongoDb");

    private static final List<String> LINES = new ArrayList<>();
    private static final Set<String> SEEN = new HashSet<>();
    private static final Map<String, Integer> PER_DIALECT = new LinkedHashMap<>();
    private static int inputs;
    private static final Json.Config DEEP = new Json.Config(1 << 20);

    static final SqlType BIGINT = SqlType.Scalar.BIGINT;
    static final SqlType INTEGER = SqlType.Scalar.INTEGER;
    static final SqlType HUGEINT = SqlType.Scalar.HUGEINT;
    static final SqlType VARCHAR = SqlType.Scalar.VARCHAR;
    static final SqlType DOUBLE = SqlType.Scalar.DOUBLE;
    static final SqlType DATE = SqlType.Scalar.DATE;
    static final SqlType TIMESTAMP = SqlType.Scalar.TIMESTAMP;
    static final SqlType BOOLEAN = SqlType.Scalar.BOOLEAN;

    static final List<OutputCol> COLUMNS = List.of(oc("s", VARCHAR), oc("n", BIGINT), oc("d", DOUBLE), oc("dt", DATE),
            oc("ts", TIMESTAMP), oc("b", BOOLEAN), oc("m", new SqlType.Decimal(18, 4)));

    static OutputCol oc(String name, SqlType type) {
        return new OutputCol(name, type, true, OutputCol.Origin.PHYSICAL);
    }

    static SqlSource t() {
        return new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE);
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

    /** One expression projected as {@code v} over the table: as a statement and as text. */
    static void e(SqlExpr x) {
        add("query.renderStatement", select(t(), List.of(p(x, "v")), null));
        add("query.render", select(t(), List.of(p(x, "v")), null));
    }

    /** {@code n} under a condition: as a statement and as text. */
    static void where(SqlExpr condition) {
        add("query.renderStatement", select(t(), List.of(p(c("n"), "n")), condition));
        add("query.render", select(t(), List.of(p(c("n"), "n")), condition));
    }

    /** {@code x}, guarded: an input main's constructors refuse (a NaN DECIMAL literal) is skipped, counted. */
    interface Maker {
        SqlExpr make();
    }

    static int refusedByConstructor;

    static void eTry(Maker m) {
        SqlExpr x;
        try {
            x = m.make();
        } catch (RuntimeException ex) {
            refusedByConstructor++;
            return;
        }
        e(x);
    }

    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "lateral" -> lateral();
            case "merge" -> merge();
            case "rows" -> rows();
            case "exists" -> exists();
            case "raw" -> raw();
            case "negation" -> negation();
            case "passed" -> passed();
            case "jsoncast" -> jsoncast();
            default -> throw new IllegalArgumentException("no theme " + args[0]);
        }
        Files.writeString(Path.of(args[1]), String.join("", LINES), StandardCharsets.UTF_8);
        System.out.println(args[0] + ": " + inputs + " inputs, " + LINES.size() + " lines " + PER_DIALECT + " (java "
                + Runtime.version() + ")");
    }

    // ---- theme 3: CorrelatedFiltersAsJoins (main's 0387cc567b, d558865202): main's test's trees, rendered

    static SqlSource.Table tab(String name, String alias, String... columns) {
        return new SqlSource.Table(name, alias, java.util.Arrays.stream(columns)
                .map(col -> new OutputCol(col, BIGINT, true)).toList(), false, Map.of(), NameQuoting.BARE);
    }

    static final SqlSource.Table L = tab("L", "l0", "k", "a");
    static final SqlSource.Table R = tab("R", "r0", "k", "b");

    static SqlExpr phys(String t, String n) {
        return SqlExpr.Column.physical(t, n);
    }

    static SqlExpr sameKey() {
        return call(SqlFn.EQUAL, phys("r0", "k"), phys("l0", "k"));
    }

    static SqlSelect lateralOver(SqlSelect inner, SqlSource.Join.Kind kind, SqlExpr on) {
        return SqlSelect.starOf(new SqlSource.Join(L, new SqlSource.Subselect(inner, "t1", null), kind, on));
    }

    static void both(SqlSelect q) {
        add("query.renderStatement", q);
        add("query.render", q);
    }

    static void lateral() {
        SqlSelect filtered = SqlSelect.starOf(R).withWhere(sameKey());
        SqlExpr local = call(SqlFn.EQUAL, phys("r0", "b"), i(1));
        List<SqlSelect> inners = new ArrayList<>(List.of(
                filtered,
                SqlSelect.starOf(R).withWhere(new SqlExpr.Call(SqlFn.AND, List.of(sameKey(), local))),
                SqlSelect.starOf(R).withWhere(new SqlExpr.Call(SqlFn.AND, List.of(local, sameKey(),
                        call(SqlFn.GREATER, phys("r0", "b"), phys("l0", "a"))))),
                SqlSelect.starOf(R).withProjections(List.of(new SqlSelect.Projection(phys("r0", "k"), "key", null)))
                        .withWhere(sameKey()),
                SqlSelect.starOf(R).withProjections(List.of(new SqlSelect.Projection(phys("r0", "k"), "k", null),
                        new SqlSelect.Projection(phys("r0", "b"), "b", null))).withWhere(sameKey()),
                filtered.withLimit(1L),
                filtered.withDistinct(),
                SqlSelect.starOf(R).withProjections(List.of(new SqlSelect.Projection(phys("r0", "b"), "b", null)))
                        .withWhere(sameKey()),
                SqlSelect.starOf(R).withProjections(List.of(new SqlSelect.Projection(phys("l0", "a"), "a", null)))
                        .withWhere(sameKey()),
                SqlSelect.starOf(R),
                SqlSelect.starOf(R).withWhere(new SqlExpr.Call(SqlFn.AND, List.of(sameKey(),
                        call(SqlFn.EQUAL, SqlExpr.Column.physical(null, "b"), i(1))))),
                SqlSelect.starOf(R).withWhere(new SqlExpr.Call(SqlFn.AND, List.of(sameKey(),
                        call(SqlFn.LESS, new SqlExpr.Call(SqlFn.RANDOM, List.of()), dbl(0.5))))),
                SqlSelect.starOf(R).withWhere(call(SqlFn.LESS, phys("r0", "k"), phys("l0", "k")))));
        for (SqlSelect inner : inners) {
            both(lateralOver(inner, SqlSource.Join.Kind.CROSS_LATERAL, null));
            both(lateralOver(inner, SqlSource.Join.Kind.LEFT_LATERAL, new SqlExpr.BoolLit(true)));
        }
        // a projection over the joined lateral, as the lowering writes one: the lateral's and the left's columns
        SqlSelect proj = lateralOver(filtered, SqlSource.Join.Kind.CROSS_LATERAL, null).withProjections(List.of(
                new SqlSelect.Projection(phys("l0", "a"), "a", null),
                new SqlSelect.Projection(SqlExpr.Column.derived("t1", "b"), "b", null)));
        both(proj);
    }

    // ---- theme 3: SelectMerge's queried rule (main's e201769df3): main's test's trees, rendered

    static final SqlSource.Table T = new SqlSource.Table("T", "t0", List.of(), false, Map.of(), NameQuoting.BARE);

    static SqlSelect readThroughAList(boolean windowed, SqlFn... ops) {
        SqlExpr grp = SqlExpr.Column.of("t0", "grp", BIGINT, true, OutputCol.Origin.PHYSICAL);
        SqlExpr name = SqlExpr.Column.of("t0", "name", VARCHAR, true, OutputCol.Origin.PHYSICAL);
        OutputCol w = new OutputCol("w", VARCHAR, true);
        SqlExpr window = windowed ? new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.STRING_AGG,
                List.of(name, new SqlExpr.StringLit(":")), false, List.of()), List.of(grp), List.of(), null) : name;
        SqlSelect below = new SqlSelect(List.of(new SqlSelect.Projection(grp, "grp", null),
                new SqlSelect.Projection(window, "w", w)), false, T, null, List.of(), null, null, List.of(), null,
                null, List.of(new OutputCol("grp", BIGINT, true), w));
        SqlExpr read = SqlExpr.Column.of("t1", w);
        SqlExpr x = SqlExpr.Call.of(SqlFn.SPLIT, read, new SqlExpr.StringLit(":"));
        for (SqlFn op : ops) {
            x = SqlExpr.Call.of(op, x);
        }
        SqlExpr joined = SqlExpr.Call.of(SqlFn.LENGTH, x);
        return SqlSelect.starOf(new SqlSource.Subselect(below, "t1", null)).withProjections(List.of(
                new SqlSelect.Projection(SqlExpr.Column.of("t1", "grp", BIGINT, true, OutputCol.Origin.DERIVED),
                        "grp", null),
                new SqlSelect.Projection(joined, "n", null)));
    }

    static void merge() {
        for (boolean windowed : List.of(true, false)) {
            both(readThroughAList(windowed, SqlFn.LIST_SORT, SqlFn.LIST_REVERSE));
            both(readThroughAList(windowed, SqlFn.LIST_DISTINCT));
            both(readThroughAList(windowed));
        }
        // a window read in place (no list operation): merges everywhere
        SqlExpr grp = SqlExpr.Column.of("t0", "grp", BIGINT, true, OutputCol.Origin.PHYSICAL);
        OutputCol cnt = new OutputCol("c", BIGINT, true);
        SqlSelect below = new SqlSelect(List.of(new SqlSelect.Projection(grp, "grp", null),
                new SqlSelect.Projection(new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(grp),
                        false, List.of()), List.of(grp), List.of(), null), "c", cnt)), false, T, null, List.of(), null,
                null, List.of(), null, null, List.of(new OutputCol("grp", BIGINT, true), cnt));
        both(SqlSelect.starOf(new SqlSource.Subselect(below, "t1", null)).withProjections(List.of(
                new SqlSelect.Projection(SqlExpr.Column.of("t1", cnt), "c", null),
                new SqlSelect.Projection(SqlExpr.Call.of(SqlFn.PLUS, SqlExpr.Column.of("t1", cnt), i(1)), "c1",
                        null))));
    }

    // ---- theme 3: ClickHouse's UncorrelatableExistsAsJoins over sql.ExistsJoins (main's J19, d249130094)

    static SqlSelect sel(List<SqlSelect.Projection> ps, SqlSource from, SqlExpr where) {
        return new SqlSelect(ps, false, from, where, List.of(), null, null, List.of(), null, null, List.of());
    }

    static void exists() {
        SqlSource.Table o = tab("O", "o0", "id", "name");
        SqlSource.Table in = tab("I", "i0", "id", "oid", "x");
        SqlSource.Table in2 = tab("J", "j0", "id", "oid");
        SqlSource.Table k = tab("K", "k0", "id");
        SqlExpr inSub = new SqlExpr.InSubquery(phys("i0", "id"), sel(List.of(new SqlSelect.Projection(phys("k0", "id"),
                null, null)), k, call(SqlFn.IS_NOT_NULL, phys("k0", "id"))));
        SqlExpr corr = call(SqlFn.EQUAL, phys("i0", "oid"), phys("o0", "id"));
        List<SqlExpr> wheres = List.of(
                new SqlExpr.Call(SqlFn.AND, List.of(corr, call(SqlFn.IS_NOT_NULL, phys("i0", "x")), inSub)),
                new SqlExpr.Call(SqlFn.AND, List.of(new SqlExpr.Group(corr), inSub)),
                new SqlExpr.Call(SqlFn.AND, List.of(call(SqlFn.EQUAL, phys("o0", "name"), phys("i0", "x")), corr,
                        inSub)),
                corr,
                new SqlExpr.Group(corr));
        List<SqlSelect.Projection> ones = List.of(new SqlSelect.Projection(i(1), null, null));
        List<SqlSelect.Projection> outs = List.of(new SqlSelect.Projection(phys("o0", "id"), "id", null),
                new SqlSelect.Projection(phys("o0", "name"), "name", null));
        for (SqlExpr w : wheres) {
            SqlExpr ex = new SqlExpr.Exists(sel(ones, in, w));
            both(sel(outs, o, ex));
            both(sel(outs, o, call(SqlFn.NOT, ex)));
            both(sel(outs, o, new SqlExpr.Call(SqlFn.AND, List.of(call(SqlFn.IS_NOT_NULL, phys("o0", "name")), ex))));
            both(SqlSelect.starOf(o).withWhere(ex));
        }
        // two inner tables carrying one name: the keys disambiguated
        SqlSource join = new SqlSource.Join(in, in2, SqlSource.Join.Kind.INNER,
                call(SqlFn.EQUAL, phys("i0", "id"), phys("j0", "id")));
        SqlExpr two = new SqlExpr.Exists(sel(ones, join, new SqlExpr.Call(SqlFn.AND, List.of(
                call(SqlFn.EQUAL, phys("i0", "oid"), phys("o0", "id")),
                call(SqlFn.EQUAL, phys("o0", "name"), phys("j0", "oid")), inSub))));
        both(sel(outs, o, two));
    }

    // ---- theme 4: a raw statement as written (main's 21102e98f5): the product runs it as written on every database

    static void raw() {
        for (String text : List.of("select 1", "select 3 as V", "CREATE TABLE T (A TINYINT)",
                "insert into T (A) values (1)")) {
            for (String writtenFor : List.of("H2", "DuckDb", "Postgres")) {
                SqlSelect q = new SqlSelect(List.of(), false, new SqlSource.RawSql(text, "_p", List.of(), writtenFor),
                        null, List.of(), null, null, List.of(), 0L, null, List.of());
                add("query.render", q);
            }
        }
    }

    // ---- theme 4: a negation never writes `--` (main's 90cc680618, NegationLeadingMinusTest)

    static void negation() {
        List<SqlExpr> xs = new ArrayList<>(List.of(i(-2), i(2), dbl(-2.5), dbl(2.5), dbl(-0.0), dec(-1.25), dec(1.25),
                new SqlExpr.DecimalLit(new java.math.BigDecimal("-3.50")), new SqlExpr.DecimalLit(new java.math.BigDecimal("3.50")),
                call(SqlFn.NEGATE, i(5)), call(SqlFn.NEGATE, c("n")), c("n"), c("d"),
                new SqlExpr.Cast(dbl(-2.5), DOUBLE, SqlExpr.Reason.USER), new SqlExpr.Cast(dec(-2.5), DOUBLE,
                        SqlExpr.Reason.DIALECT), new SqlExpr.Cast(c("n"), DOUBLE, SqlExpr.Reason.USER)));
        for (SqlExpr x : xs) {
            e(call(SqlFn.NEGATE, x));
            // (a Decimal's arithmetic is SQLite's refusal, D2a: another theme's, dialectA's -- not this theme's arm)
            if (!(x instanceof SqlExpr.DecimalLit)) {
                e(call(SqlFn.PLUS, i(1), call(SqlFn.NEGATE, x)));
            }
        }
    }

    // ---- theme 5: the seam's `passed` (main's AnsiSqlRenderer.passed through PassedTrees, the census's reader)

    static void passed() {
        // the trees of this helper's other themes, each asked for its passed tree (the passes main changed among them)
        List<SqlQuery> qs = new ArrayList<>();
        SqlSelect filtered = SqlSelect.starOf(R).withWhere(sameKey());
        qs.add(lateralOver(filtered, SqlSource.Join.Kind.CROSS_LATERAL, null));
        qs.add(lateralOver(filtered, SqlSource.Join.Kind.LEFT_LATERAL, new SqlExpr.BoolLit(true)));
        qs.add(readThroughAList(true, SqlFn.LIST_SORT, SqlFn.LIST_REVERSE));
        qs.add(readThroughAList(false, SqlFn.LIST_SORT));
        qs.add(select(t(), List.of(p(call(SqlFn.PLUS, c("n"), i(1)), "v"), p(c("s"), "s")),
                call(SqlFn.GREATER, c("n"), i(2))));
        qs.add(select(t(), List.of(p(call(SqlFn.NEGATE, i(-2)), "v")), null));
        qs.add(select(t(), List.of(p(new SqlExpr.Membership(c("n"), new SqlExpr.ArrayLit(List.of(i(1), i(2))),
                new SqlExpr.ScalarSubquery(new SqlSelect(List.of(new SqlSelect.Projection(i(1), "value",
                        new OutputCol("value", BIGINT, false))), false, new SqlSource.Dual(), null, List.of(), null, null,
                        List.of(), null, null, List.of(new OutputCol("value", BIGINT, false))))), "v")), null));
        for (SqlQuery q : qs) {
            add("passed", q);
        }
    }

    // ---- theme 4: a value typed JSON read as a scalar (H2's audit of 2026-11-22)

    static void jsoncast() {
        List<OutputCol> cols = List.of(oc("j", SqlType.Scalar.JSON), oc("n", BIGINT));
        SqlSource tj = new SqlSource.Table("tj", "t0", cols, false, Map.of(), NameQuoting.BARE);
        SqlExpr j = SqlExpr.Column.of("t0", cols, "j");
        for (SqlType to : List.of(BIGINT, DOUBLE, BOOLEAN, VARCHAR, DATE, new SqlType.Decimal(10, 2))) {
            for (SqlExpr.Reason r : List.of(SqlExpr.Reason.USER, SqlExpr.Reason.CONFORM)) {
                SqlExpr x = new SqlExpr.Cast(j, to, r);
                add("query.render", select(tj, List.of(p(x, "v")), null));
            }
        }
        SqlExpr cmp = call(SqlFn.EQUAL, new SqlExpr.Cast(j, BIGINT, SqlExpr.Reason.USER), i(3));
        add("query.render", select(tj, List.of(p(SqlExpr.Column.of("t0", cols, "n"), "n")), cmp));
    }

    // ---- theme 3: a membership over its collection's rows (main's step 6B slice 6, CarrierStrategies)

    static void rows() {
        SqlSelect side = new SqlSelect(List.of(new SqlSelect.Projection(i(1), "value",
                new OutputCol("value", BIGINT, false))), false, new SqlSource.Dual(), null, List.of(), null, null,
                List.of(), null, null, List.of(new OutputCol("value", BIGINT, false)));
        SqlSelect two = new SqlSelect(List.of(new SqlSelect.Projection(c("n"), "value",
                new OutputCol("value", BIGINT, true))), false, t(), call(SqlFn.GREATER, c("n"), i(2)), List.of(), null,
                null, List.of(), null, null, List.of(new OutputCol("value", BIGINT, true)));
        for (SqlSelect rows : List.of(side, two)) {
            SqlExpr collection = new SqlExpr.ArrayLit(List.of(i(1), i(2)));
            SqlExpr m = new SqlExpr.Membership(c("n"), collection, new SqlExpr.ScalarSubquery(rows));
            e(m);
            where(m);
            e(new SqlExpr.Membership(i(3), collection, new SqlExpr.ScalarSubquery(rows)));
        }
    }

    // ---- the answering

    static void add(String op, Object input) {
        add(op, input, DIALECTS);
    }

    static void add(String op, Object input, List<String> dialects) {
        inputs++;
        String mir;
        try {
            mir = mirOf(input);
            input = readBack(input, mir);
        } catch (RuntimeException e) {
            System.out.println("  refused by MirJson: " + op + " " + e);
            return;
        }
        String kind = input.getClass().getSimpleName();
        for (String name : dialects) {
            if (!SEEN.add(name + '\u0000' + op + '\u0000' + mir)) {
                continue;
            }
            String out;
            try {
                out = "{\"ok\":" + answerOf(fresh(name), op, input) + "}";
            } catch (RuntimeException e) {
                out = "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":" + quote(String.valueOf(e.getMessage()))
                        + "}";
            }
            if (out.startsWith("{\"throws\":\"java.lang.ClassCastException\"")) {
                // Java's own defect, whose message names the JVM's class loader: no line (DialectArms.java's rule)
                System.out.println("  defect (no line): " + name + " " + op + ": " + out);
                continue;
            }
            LINES.add("{\"dialect\":" + quote(name) + ",\"config\":null,\"fresh\":true,\"op\":" + quote(op) + ",\"kind\":"
                    + quote(kind) + ",\"mir\":" + mir + ",\"answer\":" + out + "}\n");
            PER_DIALECT.merge(name, 1, Integer::sum);
        }
    }

    static SqlDialect fresh(String name) {
        try {
            return (SqlDialect) Class.forName("com.legend.sql.dialect." + name).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }

    static String mirOf(Object input) {
        Object tree = switch (input) {
            case SqlQuery q -> MirJson.query(q);
            default -> throw new IllegalStateException("no MirJson for " + input.getClass());
        };
        return Json.toCompact(tree);
    }

    static Object readBack(Object input, String mir) {
        Json.Obj o = (Json.Obj) Json.parse(mir, DEEP);
        Object back = switch (input) {
            case SqlQuery q -> MirJson.readQuery(o);
            default -> throw new IllegalStateException("no MirJson for " + input.getClass());
        };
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
