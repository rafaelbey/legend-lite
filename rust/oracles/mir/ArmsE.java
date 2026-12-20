// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;
import java.io.IOException;
import java.math.BigDecimal;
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
 * Stage E, part E2, helper dialect (mergeE/helpers/dialect/BRIEF.md): inputs main's Java constructors make for the arms
 * main added or changed at 5947f98e7b, written as MirJson (main's plus the port's seam fit: the inputs helper's MAINE
 * JARS SNAPSHOT), READ BACK (the text written again must equal it), and answered by a FRESH dialect of main's at
 * 5947f98e7b: config null the product's class (made without arguments); {@code {"settings":[[name, value], ...]}} main's
 * {@code new H2(List<Setting>)}. Stage D's ArmsD.java adapted. Ops: {@code query.render}, {@code query.renderStatement},
 * {@code passed}, {@code ddl.render}.
 *
 * <p>Run: {@code java -Xss64m -cp <snapshot cp> ArmsE.java <theme> <out>}.
 */
public final class ArmsE {

    private ArmsE() {
    }

    static final List<String> DIALECTS = List.of("DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks",
            "ClickHouse", "BigQuery", "Snowflake", "MariaDb", "MySql", "MongoDb");

    /** legend-engine's H2 settings (COMMON's re-key of the upstream H2). */
    static final String ENGINE_H2 = "{\"settings\":[[\"MODE\",\"LEGACY\"],[\"DEFAULT_NULL_ORDERING\",\"HIGH\"]]}";

    private static final List<String> LINES = new ArrayList<>();
    private static final List<String> CRASHES = new ArrayList<>();
    private static final Set<String> SEEN = new HashSet<>();
    private static final Map<String, Integer> PER = new LinkedHashMap<>();
    private static final Json.Config DEEP = new Json.Config(1 << 20);

    public static void main(String[] args) throws IOException {
        switch (args[0]) {
            case "codec" -> codec();
            case "listel" -> listel();
            case "t4" -> t4();
            case "t5" -> t5();
            case "t6" -> t6();
            case "t7" -> t7();
            default -> throw new IllegalArgumentException(args[0]);
        }
        Files.writeString(Path.of(args[1]), String.join("", LINES), StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[1] + ".crash"), String.join("", CRASHES), StandardCharsets.UTF_8);
        System.out.println(args[0] + ": " + LINES.size() + " lines " + PER + "; JDK crashes " + CRASHES.size());
    }

    // ---- small builders

    static TypeFact typed(SqlType t, boolean nullable) {
        return new TypeFact.Typed(t, nullable);
    }

    static OutputCol oc(String name, SqlType t, boolean nullable) {
        return new OutputCol(name, t, nullable);
    }

    static SqlSelect select(List<SqlSelect.Projection> ps, SqlSource from, SqlExpr where, List<SqlSelect.SortKey> order,
            List<OutputCol> outs) {
        return new SqlSelect(ps, false, from, where, List.of(), null, null, order, null, null, outs);
    }

    static SqlSelect.Projection as(SqlExpr e, String alias, OutputCol out) {
        return new SqlSelect.Projection(e, alias, out);
    }

    static final SqlType BIGINT = SqlType.Scalar.BIGINT;
    static final SqlType VARCHAR = SqlType.Scalar.VARCHAR;
    static final SqlType DOUBLE = SqlType.Scalar.DOUBLE;

    /** The ordinal SideOrdinal writes: {@code __ord}, a BIGINT never NULL. */
    static final OutputCol ORD_OUT = oc("__ord", BIGINT, false);

    // ---- codec: SqlSource.ListElements (#179, d90f3edeab), SqlFn.NULLIF (#250), RaiseKind.LOG_OUT_OF_DOMAIN (#268),
    // each in the shapes main's lowering writes (SideOrdinal's star frame over a list literal's places, NullGuards'
    // divisor, Scalars' log guard) and around them, on every dialect

    record Listed(SqlExpr list, SqlType element) {
    }

    static List<Listed> lists() {
        List<Listed> out = new ArrayList<>();
        SqlType arrBig = new SqlType.Array(BIGINT);
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(2),
                new SqlExpr.IntLit(3))), BIGINT));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(7))), BIGINT));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(2))),
                SqlType.Scalar.INTEGER));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.StringLit("a"), new SqlExpr.StringLit("b'c"),
                new SqlExpr.StringLit("D"))), VARCHAR));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.FloatLit(1.5), new SqlExpr.FloatLit(2.0))), DOUBLE));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.DecimalLit(new BigDecimal("1.0000000000000000001")),
                new SqlExpr.DecimalLit(new BigDecimal("2.50")))), new SqlType.Decimal(20, 19)));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(2))),
                SqlType.Scalar.HUGEINT));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.BoolLit(true), new SqlExpr.BoolLit(false))),
                SqlType.Scalar.BOOLEAN));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(new SqlExpr.DateLit("2024-01-02"),
                new SqlExpr.DateLit("1999-12-31"))), SqlType.Scalar.DATE));
        SqlType pair = new SqlType.Struct(List.of(new SqlType.Struct.Field("first", BIGINT),
                new SqlType.Struct.Field("second", VARCHAR)));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(
                new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("first", new SqlExpr.IntLit(1)),
                        new SqlExpr.StructLit.Field("second", new SqlExpr.StringLit("a")))),
                new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("first", new SqlExpr.IntLit(2)),
                        new SqlExpr.StructLit.Field("second", new SqlExpr.StringLit("b")))))), pair));
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(
                new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(2))),
                new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(3))))), arrBig));
        // the empty literal and lists that are no literal (both of literalRowsSource's refusals)
        out.add(new Listed(new SqlExpr.ArrayLit(List.of(), typed(arrBig, false)), BIGINT));
        out.add(new Listed(SqlExpr.Call.of(SqlFn.LIST_DISTINCT, new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(2),
                new SqlExpr.IntLit(1), new SqlExpr.IntLit(2)))), BIGINT));
        out.add(new Listed(new SqlExpr.CompactList(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1),
                new SqlExpr.NullLit(), new SqlExpr.IntLit(3)))), BIGINT));
        return out;
    }

    static void codec() {
        for (Listed l : lists()) {
            for (String alias : List.of("__lv", "L v")) {
                for (OutputCol ord : List.of(ORD_OUT, oc("pos", BIGINT, false))) {
                    OutputCol out = oc("x", l.element(), true);
                    SqlSource.ListElements le = new SqlSource.ListElements(l.list(), alias, out, ord);
                    // SideOrdinal's star frame, then its compacted form's filter
                    q(select(List.of(), le, null, List.of(), List.of(out, ord)));
                    q(select(List.of(), le, new SqlExpr.Call(SqlFn.IS_NOT_NULL, List.of(SqlExpr.Column.of(alias, out))),
                            List.of(), List.of(out, ord)));
                    // a reader of the places, ordered by them, and the frame read from a subselect
                    SqlExpr e = SqlExpr.Column.of(alias, out);
                    SqlExpr o = SqlExpr.Column.of(alias, ord);
                    SqlSelect read = select(List.of(as(e, "x", out), as(o, ord.name(), ord)), le, null,
                            List.of(SqlSelect.SortKey.asc(o)), List.of(out, ord));
                    q(read);
                    SqlSelect frame = select(List.of(), le, null, List.of(), List.of(out, ord));
                    SqlExpr se = SqlExpr.Column.of("s", out);
                    SqlExpr so = SqlExpr.Column.of("s", ord);
                    q(select(List.of(as(se, "x", out), as(so, ord.name(), ord)), new SqlSource.Subselect(frame, "s",
                            null), null, List.of(SqlSelect.SortKey.asc(so)), List.of(out, ord)));
                }
            }
        }
        // NULLIF: NullGuards' divisor, and a call of its own
        SqlSource.Values v = new SqlSource.Values(List.of(
                List.of(new SqlExpr.IntLit(6), new SqlExpr.IntLit(3), new SqlExpr.FloatLit(2.5)),
                List.of(new SqlExpr.IntLit(5), new SqlExpr.IntLit(0), new SqlExpr.FloatLit(-1.0))),
                List.of("a", "b", "f"), "t", List.of(oc("a", BIGINT, false), oc("b", BIGINT, false),
                        oc("f", DOUBLE, false)));
        SqlExpr a = SqlExpr.Column.of("t", v.outputs(), "a");
        SqlExpr b = SqlExpr.Column.of("t", v.outputs(), "b");
        SqlExpr f = SqlExpr.Column.of("t", v.outputs(), "f");
        for (SqlExpr zero : List.of(new SqlExpr.IntLit(0), new SqlExpr.FloatLit(0.0))) {
            SqlExpr nullif = SqlExpr.Call.of(SqlFn.NULLIF, b, zero);
            q(select(List.of(as(SqlExpr.Call.of(SqlFn.DIVIDE, a, nullif), "q", oc("q", DOUBLE, true))), v, null,
                    List.of(), List.of(oc("q", DOUBLE, true))));
            q(select(List.of(as(nullif, "n", oc("n", BIGINT, true))), v, null, List.of(), List.of(oc("n", BIGINT, true))));
            q(select(List.of(as(a, "a", oc("a", BIGINT, false))), v, SqlExpr.Call.of(SqlFn.IS_NULL, nullif), List.of(),
                    List.of(oc("a", BIGINT, false))));
        }
        q(select(List.of(as(SqlExpr.Call.of(SqlFn.NULLIF, new SqlExpr.StringLit("x"), new SqlExpr.StringLit("y")), "n",
                oc("n", VARCHAR, true))), new SqlSource.Dual(), null, List.of(), List.of(oc("n", VARCHAR, true))));
        // LOG_OUT_OF_DOMAIN: Scalars' log guard (a value at or below 0 raises), over a column and a literal
        for (SqlExpr x : List.of(f, a, new SqlExpr.FloatLit(-2.0))) {
            SqlExpr guard = new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.LESS_EQUAL,
                    new SqlExpr.Cast(x, DOUBLE, SqlExpr.Reason.OPERATOR), new SqlExpr.IntLit(0)),
                    SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.LOG_OUT_OF_DOMAIN, List.of())))),
                    SqlExpr.Call.of(SqlFn.LN, x), SqlExpr.Reason.RAISE);
            q(select(List.of(as(guard, "l", oc("l", DOUBLE, true))), v, null, List.of(), List.of(oc("l", DOUBLE, true))));
        }
    }

    // ---- listel: a list's places (#179) where the passes read a source: in a join (the zip's numbered sides, a bare
    // operand), an EXISTS, a lateral, a CTE, a union, a window, a group, a DISTINCT and a limit

    static SqlSelect frame(SqlSource.ListElements le) {
        return select(List.of(), le, null, List.of(), le.outputs());
    }

    static void listel() {
        List<Listed> all = lists();
        List<Listed> picked = List.of(all.get(0), all.get(3), all.get(5), all.get(6), all.get(9), all.get(12),
                all.get(13));
        SqlSource.Values v = new SqlSource.Values(List.of(
                List.of(new SqlExpr.IntLit(1), new SqlExpr.StringLit("p")),
                List.of(new SqlExpr.IntLit(3), new SqlExpr.StringLit("q"))),
                List.of("a", "s"), "t", List.of(oc("a", BIGINT, false), oc("s", VARCHAR, false)));
        SqlExpr ta = SqlExpr.Column.of("t", v.outputs(), "a");
        OutputCol taOut = oc("a", BIGINT, false);
        for (Listed l : picked) {
            OutputCol out = oc("x", l.element(), true);
            SqlSource.ListElements le = new SqlSource.ListElements(l.list(), "__lv", out, ORD_OUT);
            SqlExpr lx = SqlExpr.Column.of("__lv", out);
            SqlExpr lo = SqlExpr.Column.of("__lv", ORD_OUT);
            // the zip: two numbered sides joined on their places
            Listed other = all.get(3);
            OutputCol yOut = oc("x", other.element(), true);
            SqlSource.ListElements le2 = new SqlSource.ListElements(other.list(), "__lv", yOut, ORD_OUT);
            SqlSource.Join zip = new SqlSource.Join(new SqlSource.Subselect(frame(le), "a", null),
                    new SqlSource.Subselect(frame(le2), "b", null), SqlSource.Join.Kind.INNER,
                    SqlExpr.Call.of(SqlFn.EQUAL, SqlExpr.Column.of("a", ORD_OUT), SqlExpr.Column.of("b", ORD_OUT)));
            OutputCol yo = oc("y", other.element(), true);
            q(select(List.of(as(SqlExpr.Column.of("a", out), "x", out), as(SqlExpr.Column.of("b", yOut), "y", yo)), zip,
                    null, List.of(SqlSelect.SortKey.asc(SqlExpr.Column.of("a", ORD_OUT))), List.of(out, yo)));
            for (SqlSource.Join.Kind kind : List.of(SqlSource.Join.Kind.INNER, SqlSource.Join.Kind.LEFT)) {
                // a bare operand of a join, on either side
                SqlSource.Join j = new SqlSource.Join(v, le, kind, SqlExpr.Call.of(SqlFn.EQUAL, lo, ta));
                q(select(List.of(as(ta, "a", taOut), as(lx, "x", out)), j, null, List.of(SqlSelect.SortKey.asc(ta)),
                        List.of(taOut, out)));
                SqlSource.Join k = new SqlSource.Join(le, v, kind, SqlExpr.Call.of(SqlFn.EQUAL, lo, ta));
                q(select(List.of(as(lx, "x", out), as(ta, "a", oc("a", BIGINT, true))), k, null,
                        List.of(SqlSelect.SortKey.asc(lo)), List.of(out, oc("a", BIGINT, true))));
            }
            // an EXISTS over the places, correlated, and an IN
            SqlSelect inner = select(List.of(as(new SqlExpr.IntLit(1), "one", oc("one", BIGINT, false))), le,
                    SqlExpr.Call.of(SqlFn.EQUAL, lo, ta), List.of(), List.of(oc("one", BIGINT, false)));
            q(select(List.of(as(ta, "a", taOut)), v, new SqlExpr.Exists(inner), List.of(), List.of(taOut)));
            q(select(List.of(as(ta, "a", taOut)), v, SqlExpr.Call.of(SqlFn.NOT, new SqlExpr.Exists(inner)), List.of(),
                    List.of(taOut)));
            SqlSelect ords = select(List.of(as(lo, "__ord", ORD_OUT)), le, null, List.of(), List.of(ORD_OUT));
            q(select(List.of(as(ta, "a", taOut)), v, new SqlExpr.InSubquery(ta, ords), List.of(), List.of(taOut)));
            // a lateral: the places read for each row, correlated, and LEFT ... ON TRUE
            SqlSelect corr = select(List.of(), le, SqlExpr.Call.of(SqlFn.LESS_EQUAL, lo, ta), List.of(), le.outputs());
            SqlSource.Join cross = new SqlSource.Join(v, new SqlSource.Subselect(corr, "s", null),
                    SqlSource.Join.Kind.CROSS_LATERAL, null);
            q(select(List.of(as(ta, "a", taOut), as(SqlExpr.Column.of("s", out), "x", out)), cross, null, List.of(),
                    List.of(taOut, out)));
            SqlSource.Join left = new SqlSource.Join(v, new SqlSource.Subselect(corr, "s", null),
                    SqlSource.Join.Kind.LEFT_LATERAL, new SqlExpr.BoolLit(true));
            q(select(List.of(as(ta, "a", taOut), as(SqlExpr.Column.of("s", out), "x", out)), left, null, List.of(),
                    List.of(taOut, out)));
            // a CTE read twice, and a recursive WITH's anchor
            SqlSource.Cte c1 = new SqlSource.Cte("c", "c1", le.outputs());
            SqlSource.Cte c2 = new SqlSource.Cte("c", "c2", le.outputs());
            SqlSource.Join cj = new SqlSource.Join(c1, c2, SqlSource.Join.Kind.INNER, SqlExpr.Call.of(SqlFn.EQUAL,
                    SqlExpr.Column.of("c1", ORD_OUT), SqlExpr.Column.of("c2", ORD_OUT)));
            q(new SqlWith(List.of(new SqlWith.Cte("c", frame(le), false)), select(List.of(
                    as(SqlExpr.Column.of("c1", out), "x", out), as(SqlExpr.Column.of("c2", ORD_OUT), "__ord", ORD_OUT)),
                    cj, null, List.of(), List.of(out, ORD_OUT)), false));
            // a union of two frames, a window over the places, a group, a DISTINCT and a limit
            q(new SqlUnion(List.of(frame(le), frame(le)), true, le.outputs()));
            OutputCol rn = oc("rn", BIGINT, false);
            q(select(List.of(as(lx, "x", out), as(new SqlExpr.WindowCall(new SqlAgg.RankingFn(SqlAgg.Fn.ROW_NUMBER,
                    List.of()), List.of(), List.of(SqlSelect.SortKey.desc(lo)), null), "rn", rn)), le, null, List.of(),
                    List.of(out, rn)));
            OutputCol n = oc("n", BIGINT, false);
            q(new SqlSelect(List.of(as(lx, "x", out), as(SqlAgg.Reducer.of(SqlAgg.Fn.COUNT, lo), "n", n)), false, le, null, List.of(lx), null, null, List.of(), null, null,
                    List.of(out, n)));
            q(new SqlSelect(List.of(as(lx, "x", out)), true, le, null, List.of(), null, null, List.of(), null, null,
                    List.of(out)));
            q(new SqlSelect(List.of(), false, le, null, List.of(), null, null, List.of(SqlSelect.SortKey.asc(lo)), 2L,
                    1L, le.outputs()));
        }
    }

    // ---- t4: #197 HUGEINT's 39 digits (casts, literals, columns), #187's BigQuery NULLs below the root (a union's
    // branch, a CTE's body, a derived table, each type) and #247's recursion (ClickHouse's depth, BigQuery's refusal)

    static void t4() {
        SqlType huge = SqlType.Scalar.HUGEINT;
        SqlSource.Values v = new SqlSource.Values(List.of(
                List.of(new SqlExpr.IntLit(1), new SqlExpr.StringLit("12")),
                List.of(new SqlExpr.IntLit(2), new SqlExpr.StringLit("-3"))),
                List.of("a", "s"), "t", List.of(oc("a", BIGINT, false), oc("s", VARCHAR, false)));
        SqlExpr ta = SqlExpr.Column.of("t", v.outputs(), "a");
        SqlExpr ts = SqlExpr.Column.of("t", v.outputs(), "s");
        OutputCol h = oc("h", huge, true);
        // HUGEINT: a cast of a column and of text, literals past a BIGINT (2^127 - 1, a 20-digit one), a HUGEINT
        // column read
        for (SqlExpr x : List.of(ta, ts, new SqlExpr.DecimalLit(new BigDecimal("170141183460469231731687303715884105727")),
                new SqlExpr.DecimalLit(new BigDecimal("12345678901234567890")))) {
            q(select(List.of(as(new SqlExpr.Cast(x, huge, SqlExpr.Reason.OPERATOR), "h", h)), v, null, List.of(),
                    List.of(h)));
        }
        for (String lit : List.of("170141183460469231731687303715884105727", "-170141183460469231731687303715884105728",
                "99999999999999999999")) {
            SqlExpr d = new SqlExpr.DecimalLit(new BigDecimal(lit));
            q(select(List.of(as(d, "h", oc("h", huge, false))), new SqlSource.Dual(), null, List.of(),
                    List.of(oc("h", huge, false))));
            q(select(List.of(as(ta, "a", oc("a", BIGINT, false))), v, SqlExpr.Call.of(SqlFn.LESS, ta, d), List.of(),
                    List.of(oc("a", BIGINT, false))));
        }
        SqlSource.Table ht = new SqlSource.Table("H", "t0", List.of(oc("X", huge, true)), false,
                java.util.Map.of(), NameQuoting.BARE);
        q(select(List.of(as(SqlExpr.Column.of("t0", ht.outputs(), "X"), "x", oc("x", huge, true))), ht, null, List.of(),
                List.of(oc("x", huge, true))));
        // a list of HUGEINTs read through a CAST of its elements (MariaDB's JSON_TABLE column) and its places
        SqlSource.ListElements le = new SqlSource.ListElements(new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(1),
                new SqlExpr.IntLit(2))), "__lv", oc("x", huge, true), ORD_OUT);
        q(select(List.of(as(new SqlExpr.Cast(SqlExpr.Column.of("__lv", le.element()), huge, SqlExpr.Reason.OPERATOR),
                "x", oc("x", huge, true))), le, null, List.of(), List.of(oc("x", huge, true))));
        // NULLs by their shape below the root, each type: a union's branch (its own label another), a CTE's body, a
        // derived table
        List<SqlType> types = List.of(VARCHAR, SqlType.Scalar.DATE, SqlType.Scalar.BOOLEAN, SqlType.Scalar.TIMESTAMP,
                BIGINT, DOUBLE, new SqlType.Decimal(12, 2), huge, SqlType.Scalar.JSON, SqlType.Scalar.INTEGER);
        for (SqlType ty : types) {
            OutputCol out = oc("h", ty, true);
            for (SqlExpr nul : List.of((SqlExpr) SqlExpr.Call.of(SqlFn.COALESCE, new SqlExpr.NullLit(),
                    new SqlExpr.NullLit()), new SqlExpr.NullLit())) {
                SqlSelect one = select(List.of(as(nul, "h", out)), new SqlSource.Dual(), null, List.of(), List.of(out));
                SqlSelect other = select(List.of(as(new SqlExpr.Cast(new SqlExpr.NullLit(), ty, SqlExpr.Reason.DIALECT),
                        "h", out)), new SqlSource.Dual(), null, List.of(), List.of(out));
                SqlSelect relabeled = select(List.of(as(nul, "k", oc("k", ty, true))), new SqlSource.Dual(), null,
                        List.of(), List.of(oc("k", ty, true)));
                for (SqlUnion u : List.of(new SqlUnion(List.of(other, one), true, List.of(out)),
                        new SqlUnion(List.of(other, relabeled), true, List.of(out)))) {
                    q(select(List.of(as(SqlExpr.Column.of("u", out), "h", out)), new SqlSource.Subselect(u, "u", null),
                            null, List.of(), List.of(out)));
                    q(u);
                }
                q(new SqlWith(List.of(new SqlWith.Cte("__bs0", one, false)), select(List.of(as(SqlExpr.Column.of(
                        "__bs0", out), "h", out)), new SqlSource.Cte("__bs0", "__bs0", List.of(out)), null, List.of(),
                        List.of(out)), false));
                q(select(List.of(as(SqlExpr.Column.of("d", out), "h", out)), new SqlSource.Subselect(one, "d", null),
                        null, List.of(), List.of(out)));
                q(one);
            }
        }
        // a recursion: at the statement's top, inside a derived table, inside a CTE's body and under a union
        OutputCol n = oc("n", BIGINT, false);
        SqlSelect anchor = select(List.of(as(new SqlExpr.IntLit(1), "n", n)), new SqlSource.Dual(), null, List.of(),
                List.of(n));
        SqlSource.Cte r = new SqlSource.Cte("r", "r", List.of(n));
        SqlExpr rn = SqlExpr.Column.of("r", n);
        SqlSelect step = select(List.of(as(SqlExpr.Call.of(SqlFn.PLUS, rn, new SqlExpr.IntLit(1)), "n", n)), r,
                SqlExpr.Call.of(SqlFn.LESS, rn, new SqlExpr.IntLit(5)), List.of(), List.of(n));
        SqlWith rec = new SqlWith(List.of(new SqlWith.Cte("r", new SqlUnion(List.of(anchor, step), true, List.of(n)),
                false)), select(List.of(as(rn, "n", n)), r, null, List.of(), List.of(n)), true);
        q(rec);
        q(select(List.of(as(SqlExpr.Column.of("s", n), "n", n)), new SqlSource.Subselect(rec, "s", null), null,
                List.of(), List.of(n)));
        q(new SqlWith(List.of(new SqlWith.Cte("c", select(List.of(as(SqlExpr.Column.of("s", n), "n", n)),
                new SqlSource.Subselect(rec, "s", null), null, List.of(), List.of(n)), false)), select(List.of(as(
                SqlExpr.Column.of("c", n), "n", n)), new SqlSource.Cte("c", "c", List.of(n)), null, List.of(), List.of(n)),
                false));
        q(new SqlUnion(List.of(select(List.of(as(SqlExpr.Column.of("s", n), "n", n)), new SqlSource.Subselect(rec, "s",
                null), null, List.of(), List.of(n)), anchor), true, List.of(n)));
        q(select(List.of(as(ta, "a", oc("a", BIGINT, false))), v, new SqlExpr.Exists(select(List.of(as(rn, "n", n)),
                new SqlSource.Subselect(rec, "r", null), SqlExpr.Call.of(SqlFn.EQUAL, rn, ta), List.of(), List.of(n))),
                List.of(), List.of(oc("a", BIGINT, false))));
    }

    // ---- t5: #212 H2's time_bucket (every unit, quantities literal, below 1 and computed, a TIMESTAMP and a DATE) and
    // maxBy/minBy (ARG_MAX/ARG_MIN grouped, over windows, of every shape), on every dialect

    static void t5() {
        SqlSource.Table tt = new SqlSource.Table("trades", "t0", List.of(oc("sym", VARCHAR, false),
                oc("ts", SqlType.Scalar.TIMESTAMP, false), oc("d", SqlType.Scalar.DATE, true), oc("px", DOUBLE, true),
                oc("seq", BIGINT, true), oc("q", BIGINT, false), oc("ok", SqlType.Scalar.BOOLEAN, true)), false,
                java.util.Map.of(), NameQuoting.BARE);
        java.util.function.Function<String, SqlExpr> c = name -> SqlExpr.Column.of("t0", tt.outputs(), name);
        OutputCol b = oc("b", SqlType.Scalar.TIMESTAMP, true);
        for (com.legend.sql.DatePart unit : com.legend.sql.DatePart.values()) {
            for (SqlExpr n : List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(5), new SqlExpr.IntLit(0),
                    new SqlExpr.IntLit(-2), c.apply("q"))) {
                for (String at : List.of("ts", "d")) {
                    SqlExpr bucket = SqlExpr.Call.of(SqlFn.TIME_BUCKET, new SqlExpr.DatePartLit(unit), n, c.apply(at));
                    q(select(List.of(as(bucket, "b", b)), tt, null, List.of(), List.of(b)));
                }
            }
        }
        // a bucket grouped on, ordered by
        SqlExpr bucket = SqlExpr.Call.of(SqlFn.TIME_BUCKET, new SqlExpr.DatePartLit(com.legend.sql.DatePart.MINUTE),
                new SqlExpr.IntLit(5), c.apply("ts"));
        OutputCol cnt = oc("n", BIGINT, false);
        q(new SqlSelect(List.of(as(bucket, "b", b), as(SqlAgg.Reducer.of(SqlAgg.Fn.COUNT), "n", cnt)), false, tt, null,
                List.of(bucket), null, null, List.of(SqlSelect.SortKey.asc(bucket)), null, null, List.of(b, cnt)));
        // maxBy / minBy
        OutputCol sym = oc("sym", VARCHAR, false);
        for (SqlAgg.Fn fn : List.of(SqlAgg.Fn.ARG_MAX, SqlAgg.Fn.ARG_MIN)) {
            List<List<SqlExpr>> argss = List.of(List.of(c.apply("px"), c.apply("seq")), List.of(c.apply("sym"),
                    c.apply("ts")), List.of(SqlExpr.Call.of(SqlFn.OR, SqlExpr.Call.of(SqlFn.AND, c.apply("ok"),
                    SqlExpr.Call.of(SqlFn.EQUAL, c.apply("q"), new SqlExpr.IntLit(1))), SqlExpr.Call.of(SqlFn.EQUAL,
                    c.apply("seq"), new SqlExpr.IntLit(1))), SqlExpr.Call.of(SqlFn.PLUS, c.apply("seq"), c.apply("q"))),
                    List.of(SqlExpr.Call.of(SqlFn.GREATER, c.apply("px"), new SqlExpr.FloatLit(50.0)), c.apply("seq")));
            for (List<SqlExpr> args : argss) {
                SqlAgg.Reducer r = new SqlAgg.Reducer(fn, args, false, List.of());
                OutputCol o = oc("o", typeOfArg(args.get(0)), true);
                q(new SqlSelect(List.of(as(c.apply("sym"), "sym", sym), as(r, "o", o)), false, tt, null,
                        List.of(c.apply("sym")), null, null, List.of(), null, null, List.of(sym, o)));
                q(new SqlSelect(List.of(as(r, "o", o)), false, tt, null, List.of(), null, null, List.of(), null, null,
                        List.of(o)));
                // over windows: the whole, a partition, an order with a frame
                for (SqlExpr.WindowCall win : List.of(new SqlExpr.WindowCall(r, List.of(), List.of(), null),
                        new SqlExpr.WindowCall(r, List.of(c.apply("sym")), List.of(), null),
                        new SqlExpr.WindowCall(r, List.of(c.apply("sym")), List.of(SqlSelect.SortKey.asc(c.apply("ts"))),
                                new SqlExpr.WindowCall.Frame(SqlExpr.WindowCall.Frame.Kind.ROWS,
                                        new SqlExpr.WindowCall.Frame.Bound.UnboundedPreceding(),
                                        new SqlExpr.WindowCall.Frame.Bound.CurrentRow())))) {
                    q(select(List.of(as(c.apply("sym"), "sym", sym), as(win, "w", o)), tt, null, List.of(),
                            List.of(sym, o)));
                }
            }
            // the shapes H2 refuses: DISTINCT, ordered, one argument, three
            List<SqlAgg.Reducer> odd = List.of(new SqlAgg.Reducer(fn, List.of(c.apply("px"), c.apply("seq")), true,
                    List.of()), new SqlAgg.Reducer(fn, List.of(c.apply("px"), c.apply("seq")), false,
                    List.of(SqlSelect.SortKey.asc(c.apply("ts")))), new SqlAgg.Reducer(fn, List.of(c.apply("px")), false,
                    List.of()), new SqlAgg.Reducer(fn, List.of(c.apply("px"), c.apply("seq"), c.apply("q")), false,
                    List.of()));
            for (SqlAgg.Reducer r : odd) {
                OutputCol o = oc("o", DOUBLE, true);
                q(new SqlSelect(List.of(as(r, "o", o)), false, tt, null, List.of(), null, null, List.of(), null, null,
                        List.of(o)));
                q(select(List.of(as(new SqlExpr.WindowCall(r, List.of(), List.of(), null), "w", o)), tt, null,
                        List.of(), List.of(o)));
            }
        }
    }

    static SqlType typeOfArg(SqlExpr e) {
        return e.type() instanceof TypeFact.Typed t ? t.type() : DOUBLE;
    }

    // ---- t6: #249 RootNumericTypes reads one level down: a root read of a subselect's label that passes a table's own
    // column on unchanged is held as declared; every other shape cast as before

    static OutputCol phys(String name, SqlType t, OutputCol.Origin o) {
        return new OutputCol(name, t, true, o);
    }

    static void t6() {
        SqlType d102 = new SqlType.Decimal(10, 2);
        SqlType d124 = new SqlType.Decimal(12, 4);
        SqlType d3818 = new SqlType.Decimal(38, 18);
        SqlType huge = SqlType.Scalar.HUGEINT;
        List<OutputCol> cols = List.of(phys("amt", d102, OutputCol.Origin.PHYSICAL),
                phys("big", huge, OutputCol.Origin.PHYSICAL), phys("qamt", d124, OutputCol.Origin.PHYSICAL_QUOTED),
                phys("dval", d102, OutputCol.Origin.DERIVED), phys("pk", d102, OutputCol.Origin.PER_KEY),
                phys("wide", d3818, OutputCol.Origin.PHYSICAL), phys("n", BIGINT, OutputCol.Origin.PHYSICAL));
        SqlSource.Table tt = new SqlSource.Table("acct", "t0", cols, false, java.util.Map.of(), NameQuoting.BARE);
        java.util.function.Function<String, SqlExpr> c = name -> SqlExpr.Column.of("t0", cols, name);
        // the inner select's projections, each with its label and type: passes on, renamed, computed, cast, a name made
        record P(String label, SqlExpr e, SqlType t) {}
        List<P> inner = List.of(new P("amt", c.apply("amt"), d102), new P("x", c.apply("amt"), d102),
                new P("big", c.apply("big"), huge), new P("qamt", c.apply("qamt"), d124),
                new P("dval", c.apply("dval"), d102), new P("pk", c.apply("pk"), d102),
                new P("wide", c.apply("wide"), d3818),
                new P("s2", SqlExpr.Call.of(SqlFn.PLUS, c.apply("amt"), c.apply("amt")), new SqlType.Decimal(11, 2)),
                new P("cst", new SqlExpr.Cast(c.apply("n"), d102, SqlExpr.Reason.USER), d102),
                new P("hs", SqlExpr.Call.of(SqlFn.PLUS, c.apply("big"), c.apply("n")), huge));
        List<SqlSelect.Projection> ips = new ArrayList<>();
        List<OutputCol> iouts = new ArrayList<>();
        for (P p : inner) {
            OutputCol o = oc(p.label(), p.t(), true);
            ips.add(as(p.e(), p.label(), o));
            iouts.add(o);
        }
        // an unaliased read of the column (its output name the column's), and a repeated label, each order
        OutputCol ua = oc("amt", d102, true);
        SqlSelect unaliased = select(List.of(new SqlSelect.Projection(c.apply("amt"), null, ua)), tt, null, List.of(),
                List.of(ua));
        OutputCol r1 = oc("r", d102, true);
        SqlSelect repFirstComputed = select(List.of(as(SqlExpr.Call.of(SqlFn.PLUS, c.apply("amt"), c.apply("amt")),
                "r", r1), as(c.apply("amt"), "r", r1)), tt, null, List.of(), List.of(r1, r1));
        SqlSelect repFirstStored = select(List.of(as(c.apply("amt"), "r", r1), as(SqlExpr.Call.of(SqlFn.PLUS,
                c.apply("amt"), c.apply("amt")), "r", r1)), tt, null, List.of(), List.of(r1, r1));
        SqlSelect full = select(ips, tt, null, List.of(), iouts);
        // the root reads: each label as itself, as another name, under the label's type and a wider one
        java.util.function.BiConsumer<SqlSource, List<OutputCol>> roots = (from, outs) -> {
            for (OutputCol o : outs) {
                String a = from instanceof SqlSource.Subselect s ? s.alias() : from instanceof SqlSource.Join ? "s"
                        : "t0";
                SqlExpr read = SqlExpr.Column.of(a, o);
                OutputCol same = oc(o.name(), o.type(), true);
                OutputCol other = oc("v", o.type(), true);
                OutputCol wider = oc(o.name(), new SqlType.Decimal(20, 4), true);
                q(select(List.of(as(read, o.name(), same)), from, null, List.of(), List.of(same)));
                q(select(List.of(as(read, "v", other)), from, null, List.of(), List.of(other)));
                q(select(List.of(as(read, o.name(), wider)), from, null, List.of(), List.of(wider)));
                // a DISTINCT select ordered by the read
                q(new SqlSelect(List.of(as(read, o.name(), same)), true, from, null, List.of(), null, null,
                        List.of(SqlSelect.SortKey.asc(read)), null, null, List.of(same)));
                // a read with no table named
                SqlExpr bare = new SqlExpr.Column(null, o.name(), new TypeFact.Typed(o.type(), true), o.origin());
                q(select(List.of(as(bare, o.name(), same)), from, null, List.of(), List.of(same)));
            }
        };
        roots.accept(new SqlSource.Subselect(full, "s", null), iouts);
        roots.accept(new SqlSource.Subselect(unaliased, "s", null), List.of(ua));
        roots.accept(new SqlSource.Subselect(repFirstComputed, "s", null), List.of(r1));
        roots.accept(new SqlSource.Subselect(repFirstStored, "s", null), List.of(r1));
        // a join: the subselect on either side of a table; two subselects, one alias each, and both named s (the last)
        SqlExpr on = SqlExpr.Call.of(SqlFn.EQUAL, new SqlExpr.IntLit(1), new SqlExpr.IntLit(1));
        SqlSource.Table t1 = new SqlSource.Table("acct", "t1", cols, false, java.util.Map.of(), NameQuoting.BARE);
        roots.accept(new SqlSource.Join(new SqlSource.Subselect(full, "s", null), t1, SqlSource.Join.Kind.INNER, on),
                iouts);
        roots.accept(new SqlSource.Join(t1, new SqlSource.Subselect(full, "s", null), SqlSource.Join.Kind.LEFT, on),
                iouts);
        roots.accept(new SqlSource.Join(new SqlSource.Subselect(repFirstComputed, "s", null),
                new SqlSource.Subselect(repFirstStored, "s", null), SqlSource.Join.Kind.INNER, on), List.of(r1));
        roots.accept(new SqlSource.Join(new SqlSource.Subselect(repFirstStored, "s", null),
                new SqlSource.Subselect(repFirstComputed, "s", null), SqlSource.Join.Kind.INNER, on), List.of(r1));
        // not looked through: a union under the alias, a CTE, a subselect two levels down
        roots.accept(new SqlSource.Subselect(new SqlUnion(List.of(full, full), true, iouts), "s", null), iouts);
        SqlSource.Cte cte = new SqlSource.Cte("s", "s", iouts);
        for (OutputCol o : iouts) {
            OutputCol same = oc(o.name(), o.type(), true);
            q(new SqlWith(List.of(new SqlWith.Cte("s", full, false)), select(List.of(as(SqlExpr.Column.of("s", o),
                    o.name(), same)), cte, null, List.of(), List.of(same))));
        }
        List<SqlSelect.Projection> mps = new ArrayList<>();
        for (OutputCol o : iouts) {
            mps.add(as(SqlExpr.Column.of("s", o), o.name(), o));
        }
        SqlSelect middle = select(mps, new SqlSource.Subselect(full, "s", null), null, List.of(), iouts);
        roots.accept(new SqlSource.Subselect(middle, "m", null), iouts);
        // the root a union of such reads, and a WITH's body
        for (OutputCol o : iouts) {
            OutputCol same = oc(o.name(), o.type(), true);
            SqlSelect one = select(List.of(as(SqlExpr.Column.of("s", o), o.name(), same)),
                    new SqlSource.Subselect(full, "s", null), null, List.of(), List.of(same));
            q(new SqlUnion(List.of(one, one), true, List.of(same)));
            q(new SqlWith(List.of(new SqlWith.Cte("w", full, false)), one));
        }
    }

    // ---- t7: #289 SelectLayers reads through a WHERE that only checks, and lays out a top whose QUALIFY holds a
    // check: main's SelectLayersTest shapes (untyped, as main's test builds them, and typed), and their edges

    static boolean t7typed;

    static SqlExpr lc(String table, String name) {
        OutputCol.Origin o = "t0".equals(table) ? OutputCol.Origin.PHYSICAL : OutputCol.Origin.DERIVED;
        if (!t7typed) {
            return new SqlExpr.Column(table, name, com.legend.sql.SqlTyping.UNKNOWN, o);
        }
        SqlType t = switch (name) {
            case "SYMBOL" -> VARCHAR;
            case "DAY" -> SqlType.Scalar.DATE;
            case "FLAG", "w" -> SqlType.Scalar.BOOLEAN;
            case "n" -> BIGINT;
            default -> DOUBLE;
        };
        return SqlExpr.Column.of(table, name, t, true, o);
    }

    static SqlSelect.Projection las(SqlExpr e, String name) {
        return new SqlSelect.Projection(e, name, null);
    }

    static SqlExpr lover(String table, SqlAgg fn) {
        return new SqlExpr.WindowCall(fn, List.of(lc(table, "SYMBOL")),
                List.of(new SqlSelect.SortKey(lc(table, "DAY"), true, null, null)), null);
    }

    static SqlAgg lavg(SqlExpr x) {
        return new SqlAgg.Reducer(SqlAgg.Fn.AVG, List.of(x), false, List.of());
    }

    static SqlSelect llevel(SqlSource from, SqlSelect.Projection... ps) {
        return SqlSelect.starOf(from).withProjections(List.of(ps));
    }

    static SqlSource lbelow(SqlSelect s, String alias) {
        return new SqlSource.Subselect(s, alias, null);
    }

    static SqlExpr raise() {
        return SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.DIVIDE_BY_ZERO, List.of()));
    }

    static SqlExpr lcheck(SqlExpr cond, SqlExpr then, SqlExpr otherwise) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(cond, then)), otherwise, SqlExpr.Reason.RAISE);
    }

    static SqlExpr lcheck(String table, SqlExpr otherwise) {
        return lcheck(SqlExpr.Call.of(SqlFn.GREATER, lc(table, "n"), new SqlExpr.IntLit(100)), raise(), otherwise);
    }

    static final SqlSource.Table LPRICES = new SqlSource.Table("PRICES", "t0", List.of(), false, java.util.Map.of(),
            NameQuoting.BARE);

    /** main's checkedWords: three levels, a running count and mean; the mean's double under WHERE where; the mean. */
    static SqlSelect checkedWords(SqlExpr where, SqlExpr topWhere) {
        SqlSelect l1 = llevel(LPRICES, las(lc("t0", "SYMBOL"), "SYMBOL"), las(lc("t0", "DAY"), "DAY"),
                las(lc("t0", "CLOSE"), "CLOSE"), las(lover("t0", new SqlAgg.Reducer(SqlAgg.Fn.COUNT,
                        List.of(lc("t0", "CLOSE")), false, List.of())), "n"), las(lover("t0", lavg(lc("t0", "CLOSE"))),
                        "a"));
        SqlSelect l2 = llevel(lbelow(l1, "t1"), las(lc("t1", "SYMBOL"), "SYMBOL"), las(lc("t1", "DAY"), "DAY"),
                las(lc("t1", "CLOSE"), "CLOSE"), las(lc("t1", "n"), "n"), las(SqlExpr.Call.of(SqlFn.TIMES,
                        lc("t1", "a"), new SqlExpr.IntLit(2)), "b")).withWhere(where);
        return llevel(lbelow(l2, "t2"), las(lc("t2", "SYMBOL"), "SYMBOL"), las(lc("t2", "DAY"), "DAY"),
                las(lc("t2", "b"), "b"), las(lover("t2", lavg(lc("t2", "CLOSE"))), "c")).withWhere(topWhere);
    }

    /** main's two levels under a top: SYMBOL, DAY, CLOSE, FLAG, a whole-partition BOOL_AND w, the mean's double b. */
    static SqlSource lchain() {
        SqlExpr flagAll = new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.BOOL_AND, List.of(lc("t0", "FLAG")),
                false, List.of()), List.of(lc("t0", "SYMBOL")), List.of(), null);
        SqlSelect l1 = llevel(LPRICES, las(lc("t0", "SYMBOL"), "SYMBOL"), las(lc("t0", "DAY"), "DAY"),
                las(lc("t0", "CLOSE"), "CLOSE"), las(lc("t0", "FLAG"), "FLAG"), las(flagAll, "w"),
                las(lover("t0", lavg(lc("t0", "CLOSE"))), "a"));
        SqlSelect l2 = llevel(lbelow(l1, "t1"), las(lc("t1", "SYMBOL"), "SYMBOL"), las(lc("t1", "DAY"), "DAY"),
                las(lc("t1", "CLOSE"), "CLOSE"), las(lc("t1", "FLAG"), "FLAG"), las(lc("t1", "w"), "w"),
                las(SqlExpr.Call.of(SqlFn.TIMES, lc("t1", "a"), new SqlExpr.IntLit(2)), "b"));
        return lbelow(l2, "t2");
    }

    static void t7() {
        for (boolean typed : List.of(false, true)) {
            t7typed = typed;
            // a WHERE that checks, read through; one that can drop a row, the chain's end
            List<SqlExpr> elses = List.of(new SqlExpr.BoolLit(true), new SqlExpr.BoolLit(false), new SqlExpr.NullLit(),
                    new SqlExpr.Group(new SqlExpr.BoolLit(true)), raise(), new SqlExpr.Group(raise()));
            for (SqlExpr otherwise : elses) {
                q(checkedWords(lcheck("t1", otherwise), null));
            }
            q(checkedWords(lcheck(SqlExpr.Call.of(SqlFn.GREATER, lc("t1", "n"), new SqlExpr.IntLit(100)),
                    new SqlExpr.Group(raise()), new SqlExpr.BoolLit(true)), null));
            q(checkedWords(new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.GREATER, lc("t1", "n"),
                    new SqlExpr.IntLit(100)), raise())), null, SqlExpr.Reason.RAISE), null));
            SqlExpr ok = lcheck("t1", new SqlExpr.BoolLit(true));
            SqlExpr other = lcheck(SqlExpr.Call.of(SqlFn.LESS, lc("t1", "a"), new SqlExpr.IntLit(0)), raise(),
                    new SqlExpr.BoolLit(true));
            q(checkedWords(SqlExpr.Call.of(SqlFn.AND, ok, ok), null));
            q(checkedWords(SqlExpr.Call.of(SqlFn.AND, ok, other), null));
            q(checkedWords(new SqlExpr.Group(SqlExpr.Call.of(SqlFn.AND, ok, other)), null));
            q(checkedWords(SqlExpr.Call.of(SqlFn.AND, ok, SqlExpr.Call.of(SqlFn.GREATER, lc("t1", "CLOSE"),
                    new SqlExpr.IntLit(10))), null));
            // the top's own WHERE a check; the same check at two levels
            SqlExpr topCheck = lcheck(SqlExpr.Call.of(SqlFn.GREATER, lc("t2", "b"), new SqlExpr.IntLit(1000)), raise(),
                    new SqlExpr.BoolLit(true));
            q(checkedWords(null, topCheck));
            q(checkedWords(ok, topCheck));
            q(checkedWords(ok, lcheck(SqlExpr.Call.of(SqlFn.GREATER, lc("t2", "b"), new SqlExpr.IntLit(1000)), raise(),
                    new SqlExpr.BoolLit(false))));
            // a top QUALIFY: the check alone, with its ORDER BY, beside the answer's own filters
            SqlExpr count = new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(lc("t2", "CLOSE")),
                    false, List.of()), List.of(lc("t2", "SYMBOL"), lc("t2", "DAY")), List.of(), null);
            SqlExpr checked = lcheck(SqlExpr.Call.of(SqlFn.GREATER, count, new SqlExpr.IntLit(100)), raise(),
                    new SqlExpr.BoolLit(true));
            SqlExpr kept = SqlExpr.Call.of(SqlFn.GREATER, lc("t2", "b"), new SqlExpr.IntLit(30));
            SqlExpr windowedFilter = SqlExpr.Call.of(SqlFn.GREATER, count, new SqlExpr.IntLit(1));
            List<SqlExpr> qualifies = List.of(checked, SqlExpr.Call.of(SqlFn.AND, checked, kept),
                    SqlExpr.Call.of(SqlFn.AND, kept, checked), SqlExpr.Call.of(SqlFn.AND, checked, lc("t2", "FLAG")),
                    SqlExpr.Call.of(SqlFn.AND, checked, lc("t2", "w")), SqlExpr.Call.of(SqlFn.AND, checked,
                            windowedFilter), kept, new SqlExpr.Group(SqlExpr.Call.of(SqlFn.AND, checked, kept)),
                    SqlExpr.Call.of(SqlFn.AND, checked, SqlExpr.Call.of(SqlFn.AND, kept, lc("t2", "FLAG"))),
                    SqlExpr.Call.of(SqlFn.AND, checked, checked));
            List<List<SqlSelect.SortKey>> orders = List.of(List.of(), List.of(SqlSelect.SortKey.asc(lc("t2", "DAY"))),
                    List.of(SqlSelect.SortKey.asc(lc("t2", "DAY")), new SqlSelect.SortKey(lc("t2", "b"), false,
                            SqlSelect.SortKey.NullOrder.NULLS_FIRST, null)),
                    List.of(SqlSelect.SortKey.asc(lc("t2", "CLOSE"))));
            for (SqlExpr qualify : qualifies) {
                for (List<SqlSelect.SortKey> order : orders) {
                    q(llevel(lchain(), las(lc("t2", "SYMBOL"), "SYMBOL"), las(lc("t2", "DAY"), "DAY"),
                            las(lc("t2", "b"), "b")).withQualify(qualify).withOrderBy(order));
                }
            }
            SqlSelect plain = llevel(lchain(), las(lc("t2", "SYMBOL"), "SYMBOL"), las(lc("t2", "DAY"), "DAY"),
                    las(lc("t2", "b"), "b"));
            // the shapes that do not lay out so: DISTINCT, a LIMIT, a WHERE beside it, a key that is no column
            q(plain.withQualify(checked).withDistinct());
            q(plain.withQualify(checked).withLimit(5L));
            q(plain.withQualify(checked).withWhere(kept));
            q(plain.withQualify(checked).withOrderBy(List.of(SqlSelect.SortKey.asc(SqlExpr.Call.of(SqlFn.PLUS,
                    lc("t2", "b"), new SqlExpr.IntLit(1))))));
            // a top over a chain with no window of its own but the check's; a one-level top
            SqlSelect rows = llevel(LPRICES, las(lc("t0", "SYMBOL"), "SYMBOL"), las(lc("t0", "DAY"), "DAY"),
                    las(lc("t0", "CLOSE"), "CLOSE"));
            SqlExpr count1 = new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(lc("t1", "CLOSE")),
                    false, List.of()), List.of(lc("t1", "SYMBOL")), List.of(), null);
            q(llevel(lbelow(rows, "t1"), las(lc("t1", "SYMBOL"), "SYMBOL"), las(lc("t1", "DAY"), "DAY"))
                    .withQualify(lcheck(SqlExpr.Call.of(SqlFn.GREATER, count1, new SqlExpr.IntLit(100)), raise(),
                            new SqlExpr.BoolLit(true))));
            SqlExpr count0 = new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(lc("t0", "CLOSE")),
                    false, List.of()), List.of(lc("t0", "SYMBOL")), List.of(), null);
            q(llevel(LPRICES, las(lc("t0", "SYMBOL"), "SYMBOL"), las(lover("t0", lavg(lc("t0", "CLOSE"))), "a"))
                    .withQualify(lcheck(SqlExpr.Call.of(SqlFn.GREATER, count0, new SqlExpr.IntLit(100)), raise(),
                            new SqlExpr.BoolLit(true))));
            // the checked top under a subselect and inside a union (every select a top)
            SqlSelect top = plain.withQualify(SqlExpr.Call.of(SqlFn.AND, checked, kept));
            OutputCol so = oc("SYMBOL", VARCHAR, true);
            q(select(List.of(as(SqlExpr.Column.of("z", so), "SYMBOL", so)), new SqlSource.Subselect(top, "z", null),
                    null, List.of(), List.of(so)));
        }
        t7typed = false;
    }

    static void q(SqlQuery q) {
        for (String op : List.of("query.render", "query.renderStatement", "passed")) {
            add(op, q, null, DIALECTS);
        }
    }

    // ---- the lines

    static SqlDialect fresh(String name, String config) {
        if (config != null) {
            if (!name.equals("H2")) {
                throw new IllegalStateException("a settings config on " + name);
            }
            Json.Obj o = (Json.Obj) Json.parse(config, DEEP);
            List<SqlDialect.Setting> settings = new ArrayList<>();
            for (Json.Node n : o.getArr("settings").items()) {
                List<Json.Node> pair = ((Json.Arr) n).items();
                settings.add(new SqlDialect.Setting(((Json.Str) pair.get(0)).value(), ((Json.Str) pair.get(1)).value()));
            }
            return new com.legend.sql.dialect.H2(settings);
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
            String line = "{\"dialect\":" + quote(name) + ",\"config\":" + config + ",\"fresh\":true,\"op\":"
                    + quote(op) + ",\"kind\":" + quote(kind) + ",\"mir\":" + mir + ",\"answer\":" + out + "}\n";
            if (out.startsWith("{\"throws\":\"java.lang.ClassCastException\"")
                    || out.startsWith("{\"throws\":\"java.lang.NullPointerException\"")
                    || out.startsWith("{\"throws\":\"java.lang.IndexOutOfBoundsException\"")
                    || out.startsWith("{\"throws\":\"java.lang.ArrayIndexOutOfBoundsException\"")
                    || out.startsWith("{\"throws\":\"java.lang.StringIndexOutOfBoundsException\"")) {
                CRASHES.add(line);
                continue;
            }
            LINES.add(line);
            PER.merge(name + (config == null ? "" : "*"), 1, Integer::sum);
        }
    }

    static String mirOf(Object input) {
        Object tree = switch (input) {
            case SqlQuery q -> MirJson.query(q);
            case SqlDdl d -> MirJson.ddl(d);
            case com.legend.sql.SqlDml d -> MirJson.dml(d);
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
        Object back = input instanceof SqlDdl ? MirJson.readDdl(o)
                : input instanceof com.legend.sql.SqlDml ? MirJson.readDml(o) : MirJson.readQuery(o);
        if (!mirOf(back).equals(mir)) {
            throw new IllegalStateException("MirJson does not write the read-back tree as it read it");
        }
        if (input instanceof SqlDdl && !back.equals(input)) {
            throw new IllegalStateException("MirJson reads back another DDL: " + back + " for " + input);
        }
        return back;
    }

    static String answerOf(SqlDialect d, String op, Object input) {
        return switch (op) {
            case "query.render" -> quote(d.render((SqlQuery) input));
            case "query.renderStatement" -> statement(d.renderStatement((SqlQuery) input));
            case "passed" -> quote(Json.toCompact(MirJson.query(com.legend.sql.dialect.PassedTrees.passed(d,
                    (SqlQuery) input))));
            case "ddl.render" -> quote(d.render((SqlDdl) input));
            case "dml.render" -> quote(d.render((com.legend.sql.SqlDml) input));
            case "facts" -> quote(factsText(d));
            default -> throw new IllegalStateException(op);
        };
    }

    /** The facts a config may move, as one text Rust's differential writes alike (ArmsC's). */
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
