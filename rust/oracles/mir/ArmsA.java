// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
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
 * Stage B, part B2, helper dialectA (mergeB/helpers/dialectA/BRIEF.md): the arms of its themes -- inputs main's Java
 * constructors make at 8d6bc27c5, written as MirJson, READ BACK, and answered by a FRESH main dialect of each of the
 * twelve product classes, in the inputs helper's line format ({@code {"dialect","config","fresh","op","kind","mir",
 * "answer"}}, a statement's answer {@code {"sql","binds","regions","sites"}}: tools/ReAnswer8.java's). Stage A's
 * StageArms.java (mergeA/helpers/dialect3/arms) adapted to main at 8d6bc27c5. Every projection is aliased and every
 * FROM flat, so the answers hold the theme's arms and not the result labels or the select passes.
 *
 * <p>Run on mainB's jars (arms.sh): {@code java -Xss64m -cp <cp> ArmsA.java <theme> <out>}.
 */
public final class ArmsA {

    private ArmsA() {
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
            case "doubles" -> doubles();
            case "texts" -> texts();
            case "fns" -> fns();
            default -> throw new IllegalArgumentException("no theme " + args[0]);
        }
        Files.writeString(Path.of(args[1]), String.join("", LINES), StandardCharsets.UTF_8);
        System.out.println(args[0] + ": " + inputs + " inputs, " + LINES.size() + " lines " + PER_DIALECT
                + " (refused by a constructor: " + refusedByConstructor + "; java " + Runtime.version() + ")");
    }

    // ---- theme 1: S20's doubles -- a Float literal of the DOUBLE fact written as the database's double, one of any
    // other fact as the DECIMAL of its digits; a double written once (divided, cast, rounded to a whole number)

    static void doubles() {
        double[] finite = {0.0, -0.0, 1.5, -2.5, 0.1, 0.3, 2.0, 17.0, 19.75, 1e15, 1e-7, 1e-17, 1e38, -1e20, 1.0e7,
            123456789.123, 9.007199254740992e15, 0.09531017980432493, 1.3421e-8, 10000.0, 1.7976931348623157e308,
            4.9e-324};
        for (double v : finite) {
            for (boolean asDouble : new boolean[] {true, false}) {
                SqlExpr f = asDouble ? dbl(v) : dec(v);
                e(f);
                e(call(SqlFn.NEGATE, f));
                e(new SqlExpr.Cast(f, DOUBLE, SqlExpr.Reason.USER));
                e(new SqlExpr.Cast(f, DOUBLE, SqlExpr.Reason.DIALECT));
                e(new SqlExpr.Cast(f, VARCHAR, SqlExpr.Reason.USER));
                e(call(SqlFn.NEGATE, new SqlExpr.Cast(f, DOUBLE, SqlExpr.Reason.DIALECT)));
                e(call(SqlFn.DIVIDE, f, c("d")));
                e(call(SqlFn.DIVIDE, c("n"), f));
                e(call(SqlFn.DIVIDE, f, f));
                e(call(SqlFn.PLUS, c("d"), f));
                e(call(SqlFn.TIMES, c("d"), f));
                e(call(SqlFn.MINUS, f, i(1)));
                where(call(SqlFn.EQUAL, f, f));
                where(call(SqlFn.LESS, c("d"), f));
                e(new SqlExpr.ArrayLit(List.of(f, asDouble ? dbl(2.5) : dec(2.5))));
                e(call(SqlFn.ROUND, f));
                e(call(SqlFn.ABS, f));
                e(call(SqlFn.GREATEST, c("d"), f));
            }
        }
        // the edge's sum: (0.1 + 0.2) == 0.3 in both kinds (EqualityWorldsConformanceTest's World 2)
        where(call(SqlFn.EQUAL, call(SqlFn.PLUS, dbl(0.1), dbl(0.2)), dbl(0.3)));
        where(call(SqlFn.EQUAL, call(SqlFn.PLUS, dec(0.1), dec(0.2)), dec(0.3)));
        e(call(SqlFn.EQUAL, call(SqlFn.PLUS, dbl(0.1), dbl(0.2)), dbl(0.3)));
        // not finite: only a DOUBLE fact holds one (the DECIMAL of the digits refuses NaN and the infinities)
        for (double v : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            SqlExpr f = dbl(v);
            e(f);
            e(call(SqlFn.NEGATE, f));
            e(new SqlExpr.Cast(f, DOUBLE, SqlExpr.Reason.DIALECT));
            e(call(SqlFn.DIVIDE, f, c("d")));
            e(call(SqlFn.DIVIDE, c("n"), f));
            eTry(() -> dec(v));
        }
        // a whole number already: a rounding to no places, a floor, a ceiling, cast to an integer as it is
        for (SqlExpr x : new SqlExpr[] {dbl(2.5), dec(2.5), c("d"), c("m")}) {
            List<SqlExpr> wholes = List.of(call(SqlFn.ROUND, x), call(SqlFn.ROUND, x, i(0)), call(SqlFn.ROUND, x, i(1)),
                    call(SqlFn.ROUND_HALF_UP, x), call(SqlFn.ROUND_HALF_UP, x, i(0)), call(SqlFn.FLOOR, x),
                    call(SqlFn.CEILING, x), call(SqlFn.FLOOR_RAW, x), call(SqlFn.ABS, x), x);
            for (SqlExpr w : wholes) {
                for (SqlType target : new SqlType[] {INTEGER, BIGINT, HUGEINT}) {
                    e(new SqlExpr.Cast(w, target, SqlExpr.Reason.USER));
                    e(new SqlExpr.Cast(w, target, SqlExpr.Reason.DIALECT));
                }
            }
        }
    }

    // ---- theme 2: the Float and date-time texts -- FLOAT_SHORTEST_TEXT (FloatShortestText's expansion or a dialect's
    // own), FLOAT_TO_TEXT (six decimals trimmed), FLOAT_FULL_TEXT, DATETIME_TO_TEXT and DATETIME_CANON_TEXT (the base
    // renderer's first passes), CELL_TEXT (CellTexts: a join's elements, a row's cells, a lone cell), DECIMAL_TO_TEXT

    static final List<OutputCol> STRUCT_COLS = List.of(new OutputCol("r", new SqlType.Struct(List.of(
            new SqlType.Struct.Field("at", TIMESTAMP), new SqlType.Struct.Field("x", DOUBLE))), true,
            OutputCol.Origin.PHYSICAL));

    static void texts() {
        List<SqlExpr> floats = new ArrayList<>(List.of(c("d"), c("n"), c("m"), call(SqlFn.PLUS, c("d"), c("d")),
                new SqlExpr.Cast(c("n"), DOUBLE, SqlExpr.Reason.USER), new SqlExpr.Cast(c("n"), DOUBLE,
                        SqlExpr.Reason.DIALECT), new SqlExpr.Cast(c("d"), VARCHAR, SqlExpr.Reason.CARRIER),
                call(SqlFn.CONCAT, new SqlExpr.Cast(c("d"), VARCHAR, SqlExpr.Reason.CARRIER), str("|"))));
        for (double v : new double[] {1.5, 2.0, -0.0, 0.1, 1e15, 1e-7, 1e32, 1e60, 1e300, 123456.789}) {
            floats.add(dbl(v));
            floats.add(dec(v));
        }
        for (double v : new double[] {Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY}) {
            floats.add(dbl(v));
        }
        for (SqlExpr x : floats) {
            e(call(SqlFn.FLOAT_SHORTEST_TEXT, x));
            e(call(SqlFn.FLOAT_TO_TEXT, x));
            e(call(SqlFn.FLOAT_FULL_TEXT, x));
        }
        // a Float's text read twice in one statement (an equal call bound once where the dialect binds it)
        add("query.renderStatement", select(t(), List.of(p(call(SqlFn.FLOAT_SHORTEST_TEXT, c("d")), "a"),
                p(call(SqlFn.CONCAT, call(SqlFn.FLOAT_SHORTEST_TEXT, c("d")), str("!")), "b")), null));
        add("query.renderStatement", select(t(), List.of(p(call(SqlFn.FLOAT_TO_TEXT, c("d")), "a"),
                p(call(SqlFn.FLOAT_TO_TEXT, call(SqlFn.TIMES, c("d"), dbl(2.0))), "b")), null));
        where(call(SqlFn.EQUAL, call(SqlFn.FLOAT_TO_TEXT, c("d")), str("1.5")));
        // the date-times' texts
        List<SqlExpr> times = List.of(c("ts"), new SqlExpr.TimestampLit("2024-01-02T03:04:05.123456789"),
                new SqlExpr.TimestampLit("2024-01-02T03:04:05"), new SqlExpr.TimestampLit("2024-01-02T03:04:05.5"),
                new SqlExpr.Cast(c("dt"), TIMESTAMP, SqlExpr.Reason.DIALECT),
                new SqlExpr.StructGet(SqlExpr.Column.of("t0", STRUCT_COLS, "r"), "at"));
        for (SqlExpr x : times) {
            e(call(SqlFn.DATETIME_TO_TEXT, x));
            e(call(SqlFn.DATETIME_TO_TEXT, x, str("2024-01-02T03:04:05")));
            e(call(SqlFn.DATETIME_CANON_TEXT, x));
            e(call(SqlFn.CONCAT, str("at "), call(SqlFn.DATETIME_CANON_TEXT, x)));
        }
        where(call(SqlFn.EQUAL, call(SqlFn.DATETIME_CANON_TEXT, c("ts")), str("2024-01-02T03:04:05Z")));
        // the cells' texts: a list's elements joined, a row's cells joined (with and without the lowering's COALESCE),
        // a lone cell, a cell no join reads
        SqlExpr list = new SqlExpr.ArrayLit(List.of(str("a"), str("b")));
        SqlExpr joinedList = new SqlExpr.ReduceCollection(com.legend.sql.SqlAgg.Fn.STRING_AGG,
                call(SqlFn.LIST_TRANSFORM, list, new SqlExpr.Lambda(List.of("x"), call(SqlFn.CELL_TEXT,
                        SqlExpr.Column.of(null, "x", VARCHAR, true, OutputCol.Origin.DERIVED)))), List.of(str(",")));
        e(joinedList);
        e(call(SqlFn.COALESCE, joinedList, str("")));
        for (List<SqlExpr> cells : List.of(List.of(c("s")), List.of(c("s"), c("s")),
                List.of(c("s"), call(SqlFn.FLOAT_SHORTEST_TEXT, c("d")), call(SqlFn.DATETIME_TO_TEXT, c("ts"))))) {
            List<SqlExpr> texts = new ArrayList<>();
            for (SqlExpr cell : cells) {
                texts.add(call(SqlFn.CELL_TEXT, cell));
            }
            SqlExpr row = new SqlExpr.ReduceCollection(com.legend.sql.SqlAgg.Fn.STRING_AGG, new SqlExpr.ArrayLit(texts),
                    List.of(str(", ")));
            e(row);
            e(call(SqlFn.COALESCE, row, str("")));
            e(call(SqlFn.CONCAT, str("["), call(SqlFn.COALESCE, row, str("")), str("]")));
        }
        // CONCAT_WS itself (CellTexts' join of a row's cells; ConcatWsRenderTest's shapes)
        e(new SqlExpr.Call(SqlFn.CONCAT_WS, List.of(str(", "), c("s"), str("x"))));
        e(new SqlExpr.Call(SqlFn.CONCAT_WS, List.of(str("|"), c("s"), c("s"), new SqlExpr.NullLit(), str("z"))));
        e(new SqlExpr.Call(SqlFn.CONCAT_WS, List.of(c("s"), str("a"), str("b"))));
        e(call(SqlFn.CELL_TEXT, c("s")));
        e(call(SqlFn.CONCAT, call(SqlFn.CELL_TEXT, c("s")), str("|")));
        // a decimal's text
        for (SqlExpr x : List.of(c("m"), new SqlExpr.DecimalLit(new java.math.BigDecimal("1.50")),
                new SqlExpr.DecimalLit(new java.math.BigDecimal("-0.001")), call(SqlFn.PLUS, c("m"), c("m")),
                new SqlExpr.Cast(c("n"), new SqlType.Decimal(10, 2), SqlExpr.Reason.USER))) {
            e(call(SqlFn.DECIMAL_TO_TEXT, x));
        }
    }

    // ---- theme 3: main's new functions in every dialect's call, and the function arms main changed

    static final List<OutputCol> LIST_COLS = List.of(oc("xs", new SqlType.Array(BIGINT)), oc("ys", new SqlType.Array(BIGINT)),
            oc("ds", new SqlType.Array(new SqlType.Decimal(10, 2))), oc("ss", new SqlType.Array(VARCHAR)));

    static SqlSource lt() {
        return new SqlSource.Table("l", "l0", LIST_COLS, false, Map.of(), NameQuoting.BARE);
    }

    static SqlExpr lc(String name) {
        return SqlExpr.Column.of("l0", LIST_COLS, name);
    }

    /** A side's rows ({@code __o}, {@code __rn}) as a select over the table. */
    static SqlQuery sideRows(String alias, boolean named) {
        List<OutputCol> outs = List.of(new OutputCol("__o", BIGINT, true), new OutputCol("__rn", BIGINT, false));
        SqlSource from = new SqlSource.Table("t", alias, COLUMNS, false, Map.of(), NameQuoting.BARE);
        SqlExpr n = SqlExpr.Column.of(alias, COLUMNS, "n");
        return new SqlSelect(List.of(new SqlSelect.Projection(n, "__o", outs.get(0)),
                new SqlSelect.Projection(n, "__rn", outs.get(1))), false, from,
                named ? null : call(SqlFn.IS_NOT_NULL, n), List.of(), null, null, List.of(), null, null, outs);
    }

    static void fns() {
        // CAST_INT, CAST_FLOAT: the database's own cast of a text
        for (SqlExpr x : List.of(c("s"), str("42"), str(" 1.5 "), call(SqlFn.CONCAT, c("s"), str("0")))) {
            e(call(SqlFn.CAST_INT, x));
            e(call(SqlFn.CAST_FLOAT, x));
        }
        // the parse guards: legend-pure's parseInteger (PARSE_INT) and parseFloat (a user's cast of a text to a Float)
        for (SqlExpr x : List.of(c("s"), str("42"), str(" 1 "), str("1.5f"), str("abc"), call(SqlFn.TRIM, c("s")))) {
            e(call(SqlFn.PARSE_INT, x));
            e(new SqlExpr.Cast(x, DOUBLE, SqlExpr.Reason.USER));
            e(call(SqlFn.PLUS, call(SqlFn.PARSE_INT, x), new SqlExpr.Cast(x, DOUBLE, SqlExpr.Reason.USER)));
        }
        e(new SqlExpr.Cast(new SqlExpr.Cast(c("n"), VARCHAR, SqlExpr.Reason.USER), DOUBLE, SqlExpr.Reason.USER));
        // ACOS and ASIN, guarded or within the domain by the statement's own guard
        for (SqlExpr x : List.of(c("d"), dbl(0.5), dbl(2.0), dec(0.5), c("n"), call(SqlFn.PLUS, c("d"), dbl(1.0)))) {
            e(call(SqlFn.ACOS, x));
            e(call(SqlFn.ASIN, x));
            e(call(SqlFn.ACOS_IN_DOMAIN, x));
            e(call(SqlFn.ASIN_IN_DOMAIN, x));
        }
        // IS_NUMERIC: the one numeric rule, the dialect's full match
        for (SqlExpr x : List.of(c("s"), str("12"), str("1e5"), call(SqlFn.TRIM, c("s")))) {
            e(call(SqlFn.IS_NUMERIC, x));
            where(call(SqlFn.IS_NUMERIC, x));
            where(call(SqlFn.NOT, call(SqlFn.IS_NUMERIC, x)));
        }
        // SUBSTRING_AS_GIVEN: the database's own SUBSTRING over the arguments as given
        e(call(SqlFn.SUBSTRING_AS_GIVEN, c("s"), i(2)));
        e(call(SqlFn.SUBSTRING_AS_GIVEN, c("s"), i(2), i(3)));
        e(call(SqlFn.SUBSTRING_AS_GIVEN, c("s"), c("n"), c("n")));
        e(call(SqlFn.SUBSTRING_AS_GIVEN, c("s"), i(0), i(-1)));
        // ROUND_RAW, DECIMAL_RAW: the database's own ROUND, its bare DECIMAL
        for (SqlExpr x : List.of(c("d"), c("m"), dbl(2.5), dec(2.5), c("n"))) {
            e(call(SqlFn.ROUND_RAW, x));
            e(call(SqlFn.ROUND_RAW, x, i(1)));
            e(call(SqlFn.DECIMAL_RAW, x));
            for (SqlType target : new SqlType[] {INTEGER, BIGINT}) {
                e(new SqlExpr.Cast(call(SqlFn.ROUND_RAW, x), target, SqlExpr.Reason.USER));
                e(new SqlExpr.Cast(call(SqlFn.ROUND_RAW, x, i(0)), target, SqlExpr.Reason.USER));
            }
        }
        e(call(SqlFn.DECIMAL_RAW, c("s")));
        // SAME_IN_ORDER, SAME_IN_ANY_ORDER: two values, two lists, and two values with the sides' rows
        for (SqlFn f : new SqlFn[] {SqlFn.SAME_IN_ORDER, SqlFn.SAME_IN_ANY_ORDER}) {
            add("query.renderStatement", select(lt(), List.of(p(call(f, lc("xs"), lc("ys")), "v")), null));
            add("query.render", select(lt(), List.of(p(call(f, lc("xs"), lc("ys")), "v")), null));
            add("query.renderStatement", select(lt(), List.of(p(call(f, lc("ss"), lc("ss")), "v")), null));
            e(call(f, c("n"), c("n")));
            e(call(f, c("n"), c("n"), c("n")));
            for (boolean named : new boolean[] {true, false}) {
                SqlExpr rows = new SqlExpr.Call(f, List.of(c("n"), c("n"),
                        new SqlExpr.ScalarSubquery(sideRows("e", named)), new SqlExpr.ScalarSubquery(sideRows("a", named))));
                e(rows);
                where(rows);
            }
            e(new SqlExpr.Call(f, List.of(c("n"), c("n"), c("n"), c("n"))));
        }
        // IN binds tighter than a comparison
        where(call(SqlFn.IN, call(SqlFn.LESS, c("d"), dbl(1.5)), new SqlExpr.BoolLit(true)));
        e(call(SqlFn.IN, call(SqlFn.GREATER_EQUAL, c("n"), i(1)), new SqlExpr.BoolLit(true), new SqlExpr.BoolLit(false)));
        e(call(SqlFn.IN, call(SqlFn.PLUS, c("n"), i(1)), i(2), i(3)));
        // a Decimal's arithmetic (SQLite refuses it), the lowering's Float literal not a Decimal
        for (SqlFn f : new SqlFn[] {SqlFn.PLUS, SqlFn.MINUS, SqlFn.TIMES, SqlFn.DIVIDE, SqlFn.MOD, SqlFn.REM}) {
            e(call(f, c("m"), c("m")));
            e(call(f, c("m"), new SqlExpr.DecimalLit(new java.math.BigDecimal("1.5"))));
            e(call(f, c("d"), dec(1.5)));
            e(call(f, new SqlExpr.Cast(c("n"), new SqlType.Decimal(10, 2), SqlExpr.Reason.USER), i(2)));
        }
        // two lists of exact numbers at two scales (JSON-carried lists refuse them)
        add("query.renderStatement", select(lt(), List.of(p(call(SqlFn.EQUAL, lc("ds"), lc("xs")), "v")), null));
        add("query.renderStatement", select(lt(), List.of(p(call(SqlFn.EQUAL, lc("xs"), lc("ys")), "v")), null));
        add("query.renderStatement", select(lt(), List.of(p(call(SqlFn.NOT_EQUAL, lc("ds"), lc("ds")), "v")), null));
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
