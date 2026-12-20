// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.json.Json;
import com.legend.lowering.SideOrdinal;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlWith;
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
 * STAGE E, part E2 (the inputs helper, port-scratch/mergeE/helpers/inputs/BRIEF.md, task 3; 2026-12-16): THE NEW MIR'S
 * ARMS that no frozen MIR input holds (the survey: 652,090 lines, none with NULLIF or listElements) -- inputs main's Java
 * at 5947f98e7b makes, written as MirJson (the MAINE JARS SNAPSHOT's: the merged head cf6b8993d8's MirJson.java), READ
 * BACK (the text written again must equal it), and answered by a FRESH dialect of main's on the read-back tree: config
 * null the product's class (made without arguments); H2 also with legend-engine's settings ({@code new H2(List<Setting>)},
 * COMMON's settings config). Ops {@code query.render}, {@code query.renderStatement} (its {@code sites} hold a raise's
 * site), {@code passed}. The shapes:
 * <ul>
 *   <li>LIST ELEMENTS (SqlSource.ListElements, #179's C3): main's lowering writes it in ONE place,
 *       {@code lowering.SideOrdinal.unnestedList} (reached by {@code SideOrdinal.defined}/{@code withOrdinal}: the
 *       test runner's verdict, canon-wrap and host-side batches, the lowering's side equalities) -- a star-frame
 *       select over {@code ListElements(<typed non-empty list literal>, "__lv", <the unnest's output>, __ord)}, filtered
 *       {@code __lv.<element> IS NOT NULL} where a compacted list holds an element that is no literal; renamed by
 *       {@code AliasPrefix} (a frame body's); rebuilt by LetBinding/SqlPostProcessors/SqlRewriter (same node). Each such
 *       list is MADE BY main's {@code SideOrdinal.defined} over {@code SELECT UNNEST(<list>)} (the lowering's own code),
 *       then read: whole (star), its element alone, element and ordinal ordered by it, filtered on the element, under a
 *       subselect, under a CTE, two joined on their places (zip), correlated under a lateral join (a list of a row's
 *       columns). Shapes main's lowering does NOT write (it returns no ListElements for them) are built with the
 *       record's constructor to measure each dialect's refusal words: the empty literal, a NULL list, a list-typed
 *       column, an ordinal not named __ord, mixed-scale decimals where the lowering declines.</li>
 *   <li>NULLIF (SqlFn.NULLIF, #250's NullGuards): {@code a / NULLIF(d, 0)} (Integer, Float, Decimal zeros), the guarded
 *       program {@code CASE WHEN d = 0 THEN NULL ELSE a / NULLIF(d, 0) END}, NULLIF alone, in a WHERE, over a table.</li>
 *   <li>LOG_OUT_OF_DOMAIN (RaiseKind, #268's Scalars rule for log): {@code CASE WHEN CAST(x AS DOUBLE) <= 0 THEN
 *       ERROR(<LOG_OUT_OF_DOMAIN>[, 'line:col']) ELSE LN(x) END} (Reason RAISE; Scalars.guarded and PureSql.raise's two
 *       forms), over an Integer and a Float column, a negative literal, and in a WHERE.</li>
 * </ul>
 * Answers naming a JDK crash class (ClassCast, NullPointer, IndexOutOfBounds) go to OUT.crash, not OUT (ArmsD's rule).
 * OUT.notes: per shape, which dialect refuses it and with which words. Run from its own directory:
 * {@code $JDK -Xss64m -Xmx4g -cp <snapshot cp> ArmsInputsE.java OUT}. (Committed 2026-12-20, part E3, as
 * ArmsInputsE.java: the inputs helper's arms/ArmsE.java, its class renamed beside the dialect helper's ArmsE.java.)
 */
public final class ArmsInputsE {

    private ArmsInputsE() {
    }

    static final List<String> DIALECTS = List.of("DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks",
            "ClickHouse", "BigQuery", "Snowflake", "MariaDb", "MySql", "MongoDb");

    /** legend-engine's H2 settings (main's edge.PureText.ENGINE_CONNECTION_DATA): COMMON's settings config. */
    static final String ENGINE_H2 = "{\"settings\":[[\"MODE\",\"LEGACY\"],[\"DEFAULT_NULL_ORDERING\",\"HIGH\"]]}";

    private static final List<String> LINES = new ArrayList<>();
    private static final List<String> CRASHES = new ArrayList<>();
    private static final List<String> NOTES = new ArrayList<>();
    private static final Set<String> SEEN = new HashSet<>();
    private static final Map<String, Integer> PER = new LinkedHashMap<>();
    private static final Map<String, Integer> THEMES = new LinkedHashMap<>();
    private static final Json.Config DEEP = new Json.Config(1 << 20);
    private static String theme = "?";
    private static String shape = "?";

    public static void main(String[] args) throws IOException {
        String engine = settingsText(com.legend.database.Databases.settings(
                com.legend.edge.PureText.ENGINE_CONNECTION_DATA.sessionSettings()));
        if (!engine.equals(ENGINE_H2)) {
            throw new IllegalStateException("main's engine settings read " + engine + ", not COMMON's " + ENGINE_H2);
        }
        listElements();
        nullif();
        log();
        listElementsHugeint();
        Files.writeString(Path.of(args[0]), String.join("", LINES), StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[0] + ".crash"), String.join("", CRASHES), StandardCharsets.UTF_8);
        Files.writeString(Path.of(args[0] + ".notes"), String.join("", NOTES), StandardCharsets.UTF_8);
        System.out.println(LINES.size() + " lines " + PER + "; by theme " + THEMES + "; JDK crashes " + CRASHES.size());
    }

    // ---- helpers

    static final OutputCol ORD = new OutputCol(SideOrdinal.ORD, SqlType.Scalar.BIGINT, false);

    static TypeFact typed(SqlType t, boolean nullable) {
        return new TypeFact.Typed(t, nullable);
    }

    static SqlSelect select(List<SqlSelect.Projection> ps, SqlSource from, SqlExpr where, List<SqlSelect.SortKey> order,
            List<OutputCol> outs) {
        return new SqlSelect(ps, false, from, where, List.of(), null, null, order, null, null, outs);
    }

    static SqlSelect.Projection proj(SqlExpr e, OutputCol out) {
        return new SqlSelect.Projection(e, out.name(), out);
    }

    /** SELECT UNNEST(list) AS <out> (FROM-less): the select main's lowering hands SideOrdinal. */
    static SqlSelect unnest(SqlExpr list, OutputCol out) {
        return select(List.of(proj(SqlExpr.Call.of(SqlFn.UNNEST, list), out)), new SqlSource.Dual(), null, List.of(),
                List.of(out));
    }

    /** main's lowering's own ListElements select for {@code list} (SideOrdinal.defined), or null where it writes none. */
    static SqlSelect lowered(SqlExpr list, OutputCol out) {
        SqlQuery d = SideOrdinal.defined(unnest(list, out));
        return d instanceof SqlSelect s && s.from() instanceof SqlSource.ListElements ? s : null;
    }

    /** A hand-built star frame over a ListElements (a shape the lowering does not write). */
    static SqlSelect starOver(SqlSource.ListElements le) {
        return new SqlSelect(List.of(), false, le, null, List.of(), null, null, List.of(), null, null, le.outputs());
    }

    /** The readers of one ListElements select {@code base} (its source le, its filter kept). */
    static void readers(String name, SqlSelect base, SqlExpr filterValue) {
        SqlSource.ListElements le = (SqlSource.ListElements) base.from();
        OutputCol el = le.element();
        SqlExpr e = SqlExpr.Column.of(le.alias(), el);
        SqlExpr o = SqlExpr.Column.of(le.alias(), le.ordinal());
        shape = name + " / star frame (the lowering's select)";
        q(base);
        shape = name + " / element alone";
        q(select(List.of(proj(e, el)), le, base.where(), List.of(), List.of(el)));
        shape = name + " / element and ordinal, ordered by it";
        q(select(List.of(proj(e, el), proj(o, ORD)), le, base.where(), List.of(SqlSelect.SortKey.asc(o)),
                List.of(el, ORD)));
        if (filterValue != null) {
            shape = name + " / filtered on the element";
            SqlExpr f = SqlExpr.Call.of(SqlFn.NOT_EQUAL, e, filterValue);
            q(select(List.of(proj(e, el), proj(o, ORD)), le, base.where() == null ? f
                    : SqlExpr.Call.of(SqlFn.AND, base.where(), f), List.of(SqlSelect.SortKey.asc(o)), List.of(el, ORD)));
        }
        shape = name + " / under a subselect";
        SqlSource sub = new SqlSource.Subselect(base, "s", null);
        q(select(List.of(proj(SqlExpr.Column.of("s", el), el), proj(SqlExpr.Column.of("s", ORD), ORD)), sub, null,
                List.of(SqlSelect.SortKey.asc(SqlExpr.Column.of("s", ORD))), List.of(el, ORD)));
        shape = name + " / under a CTE";
        SqlSource cte = new SqlSource.Cte("side", "side", base.outputs());
        q(new SqlWith(List.of(new SqlWith.Cte("side", base)), select(List.of(proj(SqlExpr.Column.of("side", el), el),
                proj(SqlExpr.Column.of("side", ORD), ORD)), cte, null,
                List.of(SqlSelect.SortKey.asc(SqlExpr.Column.of("side", ORD))), List.of(el, ORD))));
        shape = name + " / renamed by AliasPrefix (a frame body's)";
        q(com.legend.sql.AliasPrefix.apply("f__", base));
    }

    static void q(SqlQuery query) {
        for (String op : List.of("query.render", "query.renderStatement", "passed")) {
            add(op, query, null, DIALECTS);
            add(op, query, ENGINE_H2, List.of("H2"));
        }
    }

    // ---- listElements

    static void listElements() {
        theme = "listElements";
        OutputCol xi = new OutputCol("x", SqlType.Scalar.BIGINT, false);
        OutputCol xs = new OutputCol("x", SqlType.Scalar.VARCHAR, false);
        OutputCol xsn = new OutputCol("x", SqlType.Scalar.VARCHAR, true);
        OutputCol xd = new OutputCol("x", SqlType.Scalar.DOUBLE, false);
        OutputCol xb = new OutputCol("x", SqlType.Scalar.BOOLEAN, false);
        OutputCol xdt = new OutputCol("x", SqlType.Scalar.DATE, false);
        OutputCol xts = new OutputCol("x", SqlType.Scalar.TIMESTAMP, false);
        SqlExpr ints = new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(3), new SqlExpr.IntLit(1), new SqlExpr.IntLit(2)));
        SqlExpr strs = new SqlExpr.ArrayLit(List.of(new SqlExpr.StringLit("b"), new SqlExpr.StringLit("a"),
                new SqlExpr.StringLit("c")));
        SqlExpr one = new SqlExpr.ArrayLit(List.of(new SqlExpr.IntLit(7)));
        SqlExpr dbls = new SqlExpr.ArrayLit(List.of(new SqlExpr.FloatLit(1.5, typed(SqlType.Scalar.DOUBLE, false)),
                new SqlExpr.FloatLit(0.25, typed(SqlType.Scalar.DOUBLE, false))));
        SqlExpr bools = new SqlExpr.ArrayLit(List.of(new SqlExpr.BoolLit(true, null), new SqlExpr.BoolLit(false, null)));
        SqlExpr dates = new SqlExpr.ArrayLit(List.of(new SqlExpr.DateLit("2024-01-02", null),
                new SqlExpr.DateLit("2023-12-31", null)));
        SqlExpr stamps = new SqlExpr.ArrayLit(List.of(new SqlExpr.TimestampLit("2024-01-02T03:04:05", null),
                new SqlExpr.TimestampLit("2023-12-31T23:59:59.123", null)));
        SqlExpr decs = new SqlExpr.ArrayLit(List.of(new SqlExpr.DecimalLit(new BigDecimal("1.50"), null),
                new SqlExpr.DecimalLit(new BigDecimal("2.25"), null)));
        SqlExpr mixedDecs = new SqlExpr.ArrayLit(List.of(new SqlExpr.DecimalLit(new BigDecimal("1.0"), null),
                new SqlExpr.DecimalLit(new BigDecimal("1.000"), null), new SqlExpr.DecimalLit(new BigDecimal("1.0000000000000000001"), null)));
        // PCT's zip: a list of Pair structs
        SqlExpr pairs = new SqlExpr.ArrayLit(List.of(
                new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("first", new SqlExpr.IntLit(1)),
                        new SqlExpr.StructLit.Field("second", new SqlExpr.StringLit("a")))),
                new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("first", new SqlExpr.IntLit(2)),
                        new SqlExpr.StructLit.Field("second", new SqlExpr.StringLit("b"))))));
        OutputCol xp = new OutputCol("x", ((SqlType.Array) ((TypeFact.Typed) pairs.type()).type()).element(), false);
        // compacted: an element that is no literal (a typed NULL) -> the IS NOT NULL filter; all literals -> none
        SqlExpr compactedNull = new SqlExpr.CompactList(new SqlExpr.ArrayLit(List.of(new SqlExpr.StringLit("b"),
                new SqlExpr.NullLit(typed(SqlType.Scalar.VARCHAR, true)), new SqlExpr.StringLit("a"))));
        SqlExpr compactedLits = new SqlExpr.CompactList(ints);
        Object[][] lists = {
                {"a list of Integer literals [3, 1, 2]", ints, xi, new SqlExpr.IntLit(1)},
                {"a list of String literals ['b', 'a', 'c']", strs, xs, new SqlExpr.StringLit("a")},
                {"a list of one literal [7]", one, xi, null},
                {"a list of Float literals [1.5, 0.25]", dbls, xd, null},
                {"a list of Boolean literals [true, false]", bools, xb, null},
                {"a list of Date literals", dates, xdt, null},
                {"a list of DateTime literals", stamps, xts, null},
                {"a list of Decimal literals [1.50, 2.25]", decs, null, null},
                {"a list of mixed-scale Decimal literals [1.0, 1.000, 1.0000000000000000001]", mixedDecs, null, null},
                {"a list of Pair structs (PCT's zip)", pairs, xp, null},
                {"a compacted list holding a NULL ['b', NULL, 'a'] (filtered IS NOT NULL)", compactedNull, xsn, new SqlExpr.StringLit("a")},
                {"a compacted list of literals [3, 1, 2] (no filter)", compactedLits, xi, null},
        };
        Map<String, SqlSelect> made = new LinkedHashMap<>();
        for (Object[] l : lists) {
            SqlExpr list = (SqlExpr) l[1];
            OutputCol out = l[2] != null ? (OutputCol) l[2]
                    : new OutputCol("x", ((SqlType.Array) ((TypeFact.Typed) list.type()).type()).element(), false);
            SqlSelect base = lowered(list, out);
            if (base == null) {
                note("listElements", (String) l[0], "main's lowering (SideOrdinal.defined) writes NO listElements for it"
                        + " (list type " + list.type() + "): built with the record's constructor");
                base = starOver(new SqlSource.ListElements(list instanceof SqlExpr.CompactList c ? c.list() : list,
                        "__lv", out, ORD));
            }
            made.put((String) l[0], base);
            readers((String) l[0], base, (SqlExpr) l[3]);
        }
        // two lists joined on their places (zip): as subselects, and as the join's own sides (one renamed)
        SqlSelect a = made.get("a list of Integer literals [3, 1, 2]");
        SqlSelect b = made.get("a list of String literals ['b', 'a', 'c']");
        OutputCol first = new OutputCol("first", SqlType.Scalar.BIGINT, false);
        OutputCol second = new OutputCol("second", SqlType.Scalar.VARCHAR, false);
        SqlExpr ax = SqlExpr.Column.of("a", xi);
        SqlExpr bx = SqlExpr.Column.of("b", xs);
        SqlExpr ao = SqlExpr.Column.of("a", ORD);
        SqlExpr bo = SqlExpr.Column.of("b", ORD);
        shape = "two lists zipped: subselects joined on their places";
        q(select(List.of(proj(ax, first), proj(bx, second)), new SqlSource.Join(new SqlSource.Subselect(a, "a", null),
                new SqlSource.Subselect(b, "b", null), SqlSource.Join.Kind.INNER, SqlExpr.Call.of(SqlFn.EQUAL, ao, bo)),
                null, List.of(SqlSelect.SortKey.asc(ao)), List.of(first, second)));
        shape = "two lists zipped: the ListElements sources joined on their places (one renamed)";
        SqlSource.ListElements la = (SqlSource.ListElements) a.from();
        SqlSource.ListElements lb = new SqlSource.ListElements(((SqlSource.ListElements) b.from()).list(), "__lw", xs, ORD);
        SqlExpr lao = SqlExpr.Column.of("__lv", ORD);
        SqlExpr lbo = SqlExpr.Column.of("__lw", ORD);
        q(select(List.of(proj(SqlExpr.Column.of("__lv", xi), first), proj(SqlExpr.Column.of("__lw", xs), second)),
                new SqlSource.Join(la, lb, SqlSource.Join.Kind.INNER, SqlExpr.Call.of(SqlFn.EQUAL, lao, lbo)), null,
                List.of(SqlSelect.SortKey.asc(lao)), List.of(first, second)));
        shape = "a list LEFT JOINed to a table of literals on its place";
        OutputCol id = new OutputCol("id", SqlType.Scalar.BIGINT, false);
        SqlSource.Values t = new SqlSource.Values(List.of(List.of(new SqlExpr.IntLit(1)), List.of(new SqlExpr.IntLit(2))),
                List.of("id"), "t", List.of(id));
        SqlExpr tid = SqlExpr.Column.of("t", id);
        q(select(List.of(proj(tid, id), proj(ax, first)), new SqlSource.Join(t, new SqlSource.Subselect(a, "a", null),
                SqlSource.Join.Kind.LEFT, SqlExpr.Call.of(SqlFn.EQUAL, tid, ao)), null, List.of(SqlSelect.SortKey.asc(tid)),
                List.of(id, first)));
        // a list of a row's columns, correlated under a lateral join (the lowering's list of non-literal elements)
        OutputCol ca = new OutputCol("a", SqlType.Scalar.BIGINT, true);
        OutputCol cb = new OutputCol("b", SqlType.Scalar.BIGINT, true);
        SqlSource.Values tv = new SqlSource.Values(List.of(List.of(new SqlExpr.IntLit(1), new SqlExpr.IntLit(2)),
                List.of(new SqlExpr.IntLit(3), new SqlExpr.IntLit(4))), List.of("a", "b"), "t", List.of(ca, cb));
        OutputCol xn = new OutputCol("x", SqlType.Scalar.BIGINT, true);
        for (boolean compacted : List.of(false, true)) {
            SqlExpr cols = new SqlExpr.ArrayLit(List.of(SqlExpr.Column.of("t", ca), SqlExpr.Column.of("t", cb)));
            SqlExpr list = compacted ? new SqlExpr.CompactList(cols) : cols;
            String name = compacted ? "a compacted list of a row's columns [t.a, t.b] (filtered IS NOT NULL)"
                    : "a list of a row's columns [t.a, t.b]";
            SqlSelect inner = lowered(list, xn);
            if (inner == null) {
                note("listElements", name, "main's lowering writes NO listElements for it: built with the record's constructor");
                inner = starOver(new SqlSource.ListElements(cols, "__lv", xn, ORD));
            }
            for (SqlSource.Join.Kind k : List.of(SqlSource.Join.Kind.CROSS_LATERAL, SqlSource.Join.Kind.LEFT_LATERAL)) {
                shape = name + ", correlated under a " + k + " join";
                SqlExpr on = k == SqlSource.Join.Kind.LEFT_LATERAL ? new SqlExpr.BoolLit(true, null) : null;
                q(select(List.of(proj(SqlExpr.Column.of("t", ca), ca), proj(SqlExpr.Column.of("e", xn), xn),
                        proj(SqlExpr.Column.of("e", ORD), ORD)), new SqlSource.Join(tv, new SqlSource.Subselect(inner, "e",
                        null), k, on), null, List.of(SqlSelect.SortKey.asc(SqlExpr.Column.of("t", ca)),
                        SqlSelect.SortKey.asc(SqlExpr.Column.of("e", ORD))), List.of(ca, xn, ORD)));
            }
        }
        // shapes the lowering never writes: each dialect's refusal words
        SqlType arr = new SqlType.Array(SqlType.Scalar.BIGINT);
        note("listElements", "the empty list literal", "lowering: " + (lowered(new SqlExpr.ArrayLit(List.of(), typed(arr, false)), xi) == null ? "no listElements" : "LISTELEMENTS"));
        shape = "the empty list literal (the lowering writes none)";
        q(starOver(new SqlSource.ListElements(new SqlExpr.ArrayLit(List.of(), typed(arr, false)), "__lv", xi, ORD)));
        shape = "a NULL list (the lowering writes none)";
        q(starOver(new SqlSource.ListElements(new SqlExpr.NullLit(typed(arr, true)), "__lv", xi, ORD)));
        // (BigQuery's "a NULL list of unknown element type" refusal is not reachable: a NullLit's type is always bottom,
        // SqlExpr.NullLit's compact constructor, so a NULL list is the bottom-typed one and BigQuery writes it VARCHAR's)
        shape = "a list-typed column of a row, correlated (the lowering writes none)";
        OutputCol cl = new OutputCol("xs", arr, true);
        SqlSource.Values tl = new SqlSource.Values(List.of(List.of(ints)), List.of("xs"), "t", List.of(cl));
        SqlSelect overCol = starOver(new SqlSource.ListElements(SqlExpr.Column.of("t", cl), "__lv", xn, ORD));
        q(select(List.of(proj(SqlExpr.Column.of("e", xn), xn), proj(SqlExpr.Column.of("e", ORD), ORD)),
                new SqlSource.Join(tl, new SqlSource.Subselect(overCol, "e", null), SqlSource.Join.Kind.CROSS_LATERAL, null),
                null, List.of(SqlSelect.SortKey.asc(SqlExpr.Column.of("e", ORD))), List.of(xn, ORD)));
        shape = "a list whose ordinal is not named __ord (the lowering writes none)";
        q(starOver(new SqlSource.ListElements(ints, "__lv", xi, new OutputCol("ord", SqlType.Scalar.BIGINT, false))));
    }

    /** A list of HUGEINT literals (a scale-0 DecimalLit of 64 to 127 bits is typed HUGEINT, SqlTyping.decimalLitType):
     *  MariaDb and MySql write it by the literal's rows (their listElementsSource's Decimal-or-HUGEINT branch), H2 by
     *  its rows too; 2^63 and 2^127 - 1 (Pure's Integer bound, #197). Appended after the other themes, so the lines
     *  written before it keep their places. */
    static void listElementsHugeint() {
        theme = "listElements";
        SqlExpr huge = new SqlExpr.ArrayLit(List.of(new SqlExpr.DecimalLit(new BigDecimal("9223372036854775808")),
                new SqlExpr.DecimalLit(new BigDecimal("170141183460469231731687303715884105727")),
                new SqlExpr.DecimalLit(new BigDecimal("-9223372036854775809"))));
        SqlType el = ((SqlType.Array) ((TypeFact.Typed) huge.type()).type()).element();
        if (el != SqlType.Scalar.HUGEINT) {
            throw new IllegalStateException("the HUGEINT list's element type is " + el);
        }
        OutputCol xh = new OutputCol("x", el, false);
        String name = "a list of HUGEINT literals [2^63, 2^127 - 1, -2^63 - 1]";
        SqlSelect base = lowered(huge, xh);
        if (base == null) {
            note("listElements", name, "main's lowering (SideOrdinal.defined) writes NO listElements for it: built with"
                    + " the record's constructor");
            base = starOver(new SqlSource.ListElements(huge, "__lv", xh, ORD));
        }
        readers(name, base, new SqlExpr.DecimalLit(new BigDecimal("9223372036854775808")));
    }

    // ---- NULLIF

    static void nullif() {
        theme = "NULLIF";
        OutputCol a = new OutputCol("a", SqlType.Scalar.BIGINT, false);
        OutputCol d = new OutputCol("d", SqlType.Scalar.BIGINT, true);
        OutputCol fa = new OutputCol("fa", SqlType.Scalar.DOUBLE, false);
        OutputCol fd = new OutputCol("fd", SqlType.Scalar.DOUBLE, true);
        SqlType dec = new SqlType.Decimal(10, 2);
        OutputCol da = new OutputCol("da", dec, false);
        OutputCol dd = new OutputCol("dd", dec, true);
        SqlSource.Values t = new SqlSource.Values(List.of(
                List.of(new SqlExpr.IntLit(6), new SqlExpr.IntLit(0), new SqlExpr.FloatLit(6.5, typed(SqlType.Scalar.DOUBLE, false)),
                        new SqlExpr.FloatLit(0.0, typed(SqlType.Scalar.DOUBLE, false)), new SqlExpr.DecimalLit(new BigDecimal("6.50"), null),
                        new SqlExpr.DecimalLit(new BigDecimal("0.00"), null)),
                List.of(new SqlExpr.IntLit(6), new SqlExpr.IntLit(3), new SqlExpr.FloatLit(6.5, typed(SqlType.Scalar.DOUBLE, false)),
                        new SqlExpr.FloatLit(2.0, typed(SqlType.Scalar.DOUBLE, false)), new SqlExpr.DecimalLit(new BigDecimal("6.50"), null),
                        new SqlExpr.DecimalLit(new BigDecimal("2.00"), null))),
                List.of("a", "d", "fa", "fd", "da", "dd"), "t", List.of(a, d, fa, fd, da, dd));
        SqlExpr ca = SqlExpr.Column.of("t", a);
        SqlExpr cd = SqlExpr.Column.of("t", d);
        SqlExpr zero = new SqlExpr.IntLit(0);
        OutputCol r = new OutputCol("r", SqlType.Scalar.DOUBLE, true);
        SqlExpr nd = SqlExpr.Call.of(SqlFn.NULLIF, cd, zero);
        SqlExpr div = SqlExpr.Call.of(SqlFn.DIVIDE, ca, nd);
        shape = "a / NULLIF(d, 0), Integer";
        q(select(List.of(proj(div, r)), t, null, List.of(), List.of(r)));
        shape = "a / NULLIF(d, 0.0), Float";
        q(select(List.of(proj(SqlExpr.Call.of(SqlFn.DIVIDE, SqlExpr.Column.of("t", fa), SqlExpr.Call.of(SqlFn.NULLIF,
                SqlExpr.Column.of("t", fd), new SqlExpr.FloatLit(0.0, typed(SqlType.Scalar.DOUBLE, false)))), r)), t, null,
                List.of(), List.of(r)));
        shape = "a / NULLIF(d, 0.00), Decimal";
        OutputCol rd = new OutputCol("r", SqlType.Scalar.DOUBLE, true);
        q(select(List.of(proj(SqlExpr.Call.of(SqlFn.DIVIDE, SqlExpr.Column.of("t", da), SqlExpr.Call.of(SqlFn.NULLIF,
                SqlExpr.Column.of("t", dd), new SqlExpr.DecimalLit(new BigDecimal("0"), null))), rd)), t, null, List.of(),
                List.of(rd)));
        shape = "CAST(a AS DOUBLE) / NULLIF(CAST(d AS DOUBLE), 0) (the division's operator casts)";
        q(select(List.of(proj(SqlExpr.Call.of(SqlFn.DIVIDE, new SqlExpr.Cast(ca, SqlType.Scalar.DOUBLE, SqlExpr.Reason.OPERATOR),
                SqlExpr.Call.of(SqlFn.NULLIF, new SqlExpr.Cast(cd, SqlType.Scalar.DOUBLE, SqlExpr.Reason.OPERATOR), zero)), r)),
                t, null, List.of(), List.of(r)));
        shape = "the guarded program: CASE WHEN d = 0 THEN NULL ELSE a / NULLIF(d, 0) END";
        SqlExpr guarded = new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.EQUAL, cd, zero),
                new SqlExpr.NullLit(typed(SqlType.Scalar.DOUBLE, true)))), div, SqlExpr.Reason.USER);
        q(select(List.of(proj(guarded, r)), t, null, List.of(), List.of(r)));
        shape = "NULLIF(d, 0) alone";
        OutputCol rn = new OutputCol("r", SqlType.Scalar.BIGINT, true);
        q(select(List.of(proj(nd, rn)), t, null, List.of(), List.of(rn)));
        shape = "a / NULLIF(d, 0) > 1 in a WHERE";
        q(select(List.of(proj(ca, a)), t, SqlExpr.Call.of(SqlFn.GREATER, div, new SqlExpr.IntLit(1)), List.of(),
                List.of(a)));
        shape = "a / NULLIF(d, 0) over a table's stored columns";
        OutputCol pa = new OutputCol("A", SqlType.Scalar.BIGINT, false, OutputCol.Origin.PHYSICAL);
        OutputCol pd = new OutputCol("D", SqlType.Scalar.BIGINT, true, OutputCol.Origin.PHYSICAL);
        SqlSource table = new SqlSource.Table("T", "t0", List.of(pa, pd), false, Map.of(), com.legend.sql.NameQuoting.BARE);
        q(select(List.of(proj(SqlExpr.Call.of(SqlFn.DIVIDE, SqlExpr.Column.of("t0", pa), SqlExpr.Call.of(SqlFn.NULLIF,
                SqlExpr.Column.of("t0", pd), zero)), r)), table, null, List.of(), List.of(r)));
    }

    // ---- LOG_OUT_OF_DOMAIN

    static SqlExpr logGuard(SqlExpr x, String pos) {
        SqlExpr.RaiseText msg = new SqlExpr.RaiseText(com.legend.sql.RaiseKind.LOG_OUT_OF_DOMAIN, List.of());
        SqlExpr raise = pos == null ? SqlExpr.Call.of(SqlFn.ERROR, msg)
                : SqlExpr.Call.of(SqlFn.ERROR, msg, new SqlExpr.StringLit(pos));
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.LESS_EQUAL,
                new SqlExpr.Cast(x, SqlType.Scalar.DOUBLE, SqlExpr.Reason.OPERATOR), new SqlExpr.IntLit(0)), raise)),
                SqlExpr.Call.of(SqlFn.LN, x), SqlExpr.Reason.RAISE);
    }

    static void log() {
        theme = "LOG_OUT_OF_DOMAIN";
        OutputCol a = new OutputCol("a", SqlType.Scalar.BIGINT, false);
        OutputCol f = new OutputCol("f", SqlType.Scalar.DOUBLE, false);
        SqlSource.Values t = new SqlSource.Values(List.of(List.of(new SqlExpr.IntLit(6),
                new SqlExpr.FloatLit(0.5, typed(SqlType.Scalar.DOUBLE, false)))), List.of("a", "f"), "t", List.of(a, f));
        OutputCol l = new OutputCol("l", SqlType.Scalar.DOUBLE, false);
        shape = "log(Integer column), raised (Scalars.guarded)";
        q(select(List.of(proj(logGuard(SqlExpr.Column.of("t", a), null), l)), t, null, List.of(), List.of(l)));
        shape = "log(Float column), raised with the call's position (PureSql.raise)";
        q(select(List.of(proj(logGuard(SqlExpr.Column.of("t", f), "3:5"), l)), t, null, List.of(), List.of(l)));
        shape = "log(-2), a literal at or below 0, raised";
        q(select(List.of(proj(logGuard(new SqlExpr.IntLit(-2), null), l)), new SqlSource.Dual(), null, List.of(),
                List.of(l)));
        shape = "log(Integer column) > 1 in a WHERE, raised";
        q(select(List.of(proj(SqlExpr.Column.of("t", a), a)), t, SqlExpr.Call.of(SqlFn.GREATER,
                logGuard(SqlExpr.Column.of("t", a), null), new SqlExpr.IntLit(1)), List.of(), List.of(a)));
    }

    // ---- the lines (ArmsD's)

    static void note(String th, String sh, String what) {
        NOTES.add(th + "\t" + sh + "\t-\t" + what + "\n");
    }

    static String settingsText(List<SqlDialect.Setting> settings) {
        StringBuilder b = new StringBuilder("{\"settings\":[");
        for (int i = 0; i < settings.size(); i++) {
            b.append(i > 0 ? "," : "").append('[').append(quote(settings.get(i).name())).append(',')
                    .append(quote(settings.get(i).value())).append(']');
        }
        return b.append("]}").toString();
    }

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

    static void add(String op, SqlQuery input, String config, List<String> dialects) {
        String mir;
        SqlQuery back;
        try {
            mir = Json.toCompact(MirJson.query(input));
            back = MirJson.readQuery((Json.Obj) Json.parse(mir, DEEP));
            if (!Json.toCompact(MirJson.query(back)).equals(mir)) {
                throw new IllegalStateException("MirJson does not write the read-back tree as it read it");
            }
        } catch (RuntimeException e) {
            System.out.println("  refused by MirJson: " + theme + " / " + shape + " " + op + " " + e);
            note(theme, shape, "MirJson REFUSES it: " + e);
            return;
        }
        String kind = back.getClass().getSimpleName();
        for (String name : dialects) {
            if (!SEEN.add(name + '\u0000' + config + '\u0000' + op + '\u0000' + mir)) {
                continue;
            }
            String out;
            try {
                out = "{\"ok\":" + answerOf(fresh(name, config), op, back) + "}";
            } catch (RuntimeException e) {
                out = "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":"
                        + quote(String.valueOf(e.getMessage())) + "}";
                if (op.equals("query.render")) {
                    NOTES.add(theme + "\t" + shape + "\t" + name + (config == null ? "" : " " + config) + "\t"
                            + e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage()).replace("\n", " ") + "\n");
                }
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
            THEMES.merge(theme + " " + op, 1, Integer::sum);
        }
    }

    static String answerOf(SqlDialect d, String op, SqlQuery input) {
        return switch (op) {
            case "query.render" -> quote(d.render(input));
            case "query.renderStatement" -> statement(d.renderStatement(input));
            case "passed" -> quote(Json.toCompact(MirJson.query(com.legend.sql.dialect.PassedTrees.passed(d, input))));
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
