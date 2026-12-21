// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

import com.legend.executionplan.MirJson;
import com.legend.executionplan.SeamMirJson;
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
import com.legend.sql.SqlWith;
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
 * Stage B, part B2, wave 3, helper tagged (mergeB/helpers/tagged/BRIEF.md): the arms of a TAGGED value or list at the
 * dialect seam -- inputs main's Java constructors make at 8d6bc27c5 (a mixed selection, {@code SqlExpr.Tagged}; a mixed
 * list, {@code SqlExpr.TaggedList}; a cast to the tagged carrier), written in the SEAM'S FORM by the tagged helper's
 * MirJson ({@code MirJson.seamQuery}, compiled first on the class path: tools/mirjson.sh), READ BACK through
 * {@code MirJson.readSeamQuery} (a fixed point), and answered by a FRESH main dialect of each of the twelve product
 * classes, in the inputs helper's line format ({@code {"dialect","config","fresh","op","kind","mir","answer"}}; a
 * statement's answer {@code {"sql","binds","regions","sites"}}): dialectB's ArmsB.java adapted. The ops: the two
 * renders, the seam's {@code passed} (main's passes: FoldToListReduce, UnqualifyPivotArgs, SelectMerge, CSE carry a
 * tagged node; its answer a tree in the seam's form) and {@code sharedRelationsInPlace} (DuckDb's line, every
 * dialect's pass).
 *
 * <p>Run on mainB's jars (arms.sh): {@code java -Xss64m -cp <cp> TaggedArms.java <out>}.
 */
public final class TaggedArms {

    private TaggedArms() {
    }

    static final List<String> DIALECTS = List.of("DuckDb", "H2", "Postgres", "SQLite", "Trino", "Databricks",
            "ClickHouse", "BigQuery", "Snowflake", "MariaDb", "MySql", "MongoDb");

    private static final List<String> LINES = new ArrayList<>();
    private static final Set<String> SEEN = new HashSet<>();
    private static final Map<String, Integer> PER_OP = new LinkedHashMap<>();
    private static final Map<String, Integer> PER_ANSWER = new LinkedHashMap<>();
    private static int inputs;
    static int refusedByConstructor;
    private static final Json.Config DEEP = new Json.Config(1 << 20);

    static final SqlType BIGINT = SqlType.Scalar.BIGINT;
    static final SqlType VARCHAR = SqlType.Scalar.VARCHAR;
    static final SqlType DOUBLE = SqlType.Scalar.DOUBLE;
    static final SqlType DATE = SqlType.Scalar.DATE;
    static final SqlType TIMESTAMP = SqlType.Scalar.TIMESTAMP;
    static final SqlType BOOLEAN = SqlType.Scalar.BOOLEAN;
    static final SqlType DEC = new SqlType.Decimal(18, 4);

    static final List<OutputCol> COLUMNS = List.of(oc("s", VARCHAR), oc("n", BIGINT), oc("d", DOUBLE), oc("dt", DATE),
            oc("ts", TIMESTAMP), oc("b", BOOLEAN), oc("m", DEC));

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

    static SqlExpr i(long v) {
        return new SqlExpr.IntLit(v);
    }

    static SqlExpr dbl(double v) {
        return SqlExpr.FloatLit.of(v, SqlExpr.FloatLit.Kind.DOUBLE);
    }

    static SqlExpr str(String s) {
        return new SqlExpr.StringLit(s);
    }

    static SqlExpr arr(SqlExpr... xs) {
        return new SqlExpr.ArrayLit(List.of(xs));
    }

    static SqlExpr ints(long... vs) {
        List<SqlExpr> xs = new ArrayList<>();
        for (long v : vs) {
            xs.add(i(v));
        }
        return new SqlExpr.ArrayLit(xs);
    }

    static SqlExpr carrier(SqlExpr x, SqlType to) {
        return new SqlExpr.Cast(x, to, SqlExpr.Reason.CARRIER);
    }

    static SqlExpr param(String name) {
        return SqlExpr.Column.derived(null, name);
    }

    static SqlExpr.Lambda lambda(SqlExpr body, String... params) {
        return new SqlExpr.Lambda(List.of(params), body);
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
        Object make();
    }

    /** The query {@code m} makes, or null where main's constructors refuse it (counted). */
    static SqlQuery made(Maker m) {
        try {
            return (SqlQuery) m.make();
        } catch (RuntimeException ex) {
            refusedByConstructor++;
            System.out.println("  refused by a constructor: " + ex);
            return null;
        }
    }

    // ---- the tagged values

    static SqlExpr.Tagged.Candidate cand(String kind, SqlType slot, SqlExpr value) {
        return new SqlExpr.Tagged.Candidate(kind, slot, value);
    }

    /** A mixed greatest as the lowering writes it (the corpus's testGreatestLeast): the candidates' comparables an
     *  array, the winner its LIST_MAX, the tag its position -- the LIST_MAX subtree shared by tag and comparable. */
    static SqlExpr greatest() {
        SqlExpr cmp = arr(carrier(i(3), DOUBLE), carrier(i(1), DOUBLE), c("d"));
        SqlExpr max = call(SqlFn.LIST_MAX, arr(c("d"), carrier(i(1), DOUBLE), carrier(i(3), DOUBLE)));
        return new SqlExpr.Tagged(call(SqlFn.LIST_POSITION, cmp, max), max, List.of(
                cand("Integer", BIGINT, i(3)), cand("Integer", BIGINT, i(1)), cand("Float", DOUBLE, c("d"))));
    }

    static List<SqlExpr> taggedValues() {
        List<SqlExpr> out = new ArrayList<>();
        out.add(greatest());
        // two kinds over the table's columns
        out.add(new SqlExpr.Tagged(c("n"), c("d"), List.of(cand("Integer", BIGINT, c("n")),
                cand("Float", DOUBLE, c("d")))));
        // one kind in two slots, and a (kind, slot) twice: the slots are the distinct pairs
        out.add(new SqlExpr.Tagged(i(2), dbl(2.5), List.of(cand("Integer", BIGINT, i(1)),
                cand("Integer", BIGINT, i(2)), cand("Integer", DEC, c("m")), cand("Float", DOUBLE, dbl(2.5)))));
        // dates: a StrictDate and a DateTime, compared as instants
        out.add(new SqlExpr.Tagged(i(1), carrier(c("dt"), TIMESTAMP), List.of(cand("StrictDate", DATE, c("dt")),
                cand("DateTime", TIMESTAMP, c("ts")))));
        // never null: literal candidates alone
        out.add(new SqlExpr.Tagged(i(1), dbl(1.0), List.of(cand("Integer", BIGINT, i(1)),
                cand("String", VARCHAR, str("a")))));
        return out;
    }

    static SqlExpr.TaggedList.Channel chan(String kind, SqlType slot, SqlExpr values) {
        return new SqlExpr.TaggedList.Channel(kind, slot, values);
    }

    /** The cells relation a list over its rows reads: one row per element. */
    static SqlExpr cells() {
        List<OutputCol> outs = List.of(new OutputCol(SqlExpr.TaggedList.ROW_POSITION, BIGINT, false),
                new OutputCol(SqlExpr.TaggedList.ROW_TAG, BIGINT, false),
                new OutputCol(SqlExpr.TaggedList.ROW_COMPARABLE, DOUBLE, true),
                new OutputCol(SqlExpr.TaggedList.ROW_CHANNEL(0), BIGINT, true),
                new OutputCol(SqlExpr.TaggedList.ROW_CHANNEL(1), VARCHAR, true));
        SqlSelect rows = new SqlSelect(List.of(new SqlSelect.Projection(c("n"), SqlExpr.TaggedList.ROW_POSITION, null),
                new SqlSelect.Projection(i(1), SqlExpr.TaggedList.ROW_TAG, null),
                new SqlSelect.Projection(c("d"), SqlExpr.TaggedList.ROW_COMPARABLE, null),
                new SqlSelect.Projection(c("n"), SqlExpr.TaggedList.ROW_CHANNEL(0), null),
                new SqlSelect.Projection(c("s"), SqlExpr.TaggedList.ROW_CHANNEL(1), null)), false, t(), null,
                List.of(), null, null, List.of(), null, null, outs);
        return new SqlExpr.ScalarSubquery(rows);
    }

    static List<SqlExpr> taggedLists() {
        List<SqlExpr> out = new ArrayList<>();
        // [1, 'a', 3]: two channels, NULL where the element is of the other kind
        SqlExpr.TaggedList lit = new SqlExpr.TaggedList(ints(1, 2, 3), ints(1, 2, 1), arr(dbl(1), dbl(0), dbl(3)),
                List.of(chan("Integer", BIGINT, arr(i(1), new SqlExpr.NullLit(), i(3))),
                        chan("String", VARCHAR, arr(new SqlExpr.NullLit(), str("a"), new SqlExpr.NullLit()))));
        out.add(lit);
        out.add(lit.withOrder(SqlExpr.TaggedList.Order.COMPARABLE_DESC));
        out.add(lit.withOrder(SqlExpr.TaggedList.Order.COMPARABLE_THEN_TYPE));
        // a sort's positions, reordered
        out.add(lit.withPositions(call(SqlFn.LIST_REVERSE, ints(1, 2, 3))));
        // over its rows
        out.add(new SqlExpr.TaggedList(ints(1, 2), ints(1, 2), arr(c("d"), c("d")),
                List.of(chan("Integer", BIGINT, arr(c("n"), new SqlExpr.NullLit())),
                        chan("String", VARCHAR, arr(new SqlExpr.NullLit(), c("s")))), cells()));
        // a number list: Integer, Float, Decimal
        out.add(new SqlExpr.TaggedList(ints(1, 2, 3), ints(1, 2, 3), arr(dbl(342), dbl(5.0), dbl(-2.0)),
                List.of(chan("Integer", BIGINT, arr(i(342), new SqlExpr.NullLit(), new SqlExpr.NullLit())),
                        chan("Float", DOUBLE, arr(new SqlExpr.NullLit(), dbl(5.0), new SqlExpr.NullLit())),
                        chan("Decimal", DEC, arr(new SqlExpr.NullLit(), new SqlExpr.NullLit(), c("m"))))));
        return out;
    }

    static SqlType.Tagged slots(String... kindsAndScalars) {
        List<SqlType.Tagged.Slot> out = new ArrayList<>();
        for (int k = 0; k < kindsAndScalars.length; k += 2) {
            out.add(new SqlType.Tagged.Slot(kindsAndScalars[k], SqlType.Scalar.valueOf(kindsAndScalars[k + 1])));
        }
        return new SqlType.Tagged(out);
    }

    // ---- the contexts a tagged node reaches a dialect in

    /** {@code x} in every place a value reaches: a projection, a condition, a lambda's body inside a list call, a CASE
     *  under a compacted list, a subselect, an array and a struct, a sort key, a window's partition, a group. */
    static List<Maker> placesOf(SqlExpr x, boolean list) {
        List<Maker> out = new ArrayList<>();
        out.add(() -> select(t(), List.of(p(x, "v")), null));
        out.add(() -> select(t(), List.of(p(c("n"), "n"), p(x, "v"), p(c("s"), "s")), null));
        out.add(() -> select(t(), List.of(p(c("n"), "n")), list
                ? call(SqlFn.GREATER, call(SqlFn.LIST_LENGTH, x), i(1))
                : call(SqlFn.EQUAL, x, i(1))));
        out.add(() -> select(t(), List.of(p(call(SqlFn.LIST_FILTER, ints(1, 2, 3), lambda(list
                ? call(SqlFn.GREATER, call(SqlFn.LIST_LENGTH, x), param("e"))
                : call(SqlFn.EQUAL, x, param("e")), "e")), "v")), null));
        out.add(() -> select(t(), List.of(p(call(SqlFn.LIST_LENGTH, new SqlExpr.CompactList(call(SqlFn.LIST_TRANSFORM,
                ints(1, 2), lambda(new SqlExpr.Case(List.of(new SqlExpr.Case.When(call(SqlFn.EQUAL, param("e"), i(1)),
                        list ? call(SqlFn.LIST_LENGTH, x) : x)), list ? i(0) : null, SqlExpr.Reason.USER), "e")))),
                "v")), null));
        out.add(() -> {
            SqlSelect inner = select(t(), List.of(p(c("n"), "n"), p(x, "v")), null);
            OutputCol v = new OutputCol("v", ((TypeFact.Typed) x.type()).type(), true);
            return select(new SqlSource.Subselect(inner, "t1", null), List.of(
                    p(SqlExpr.Column.of("t1", "n", BIGINT, true, OutputCol.Origin.DERIVED), "n"),
                    p(SqlExpr.Column.of("t1", v), "v")), null);
        });
        out.add(() -> select(t(), List.of(p(arr(x, x), "v")), null));
        out.add(() -> select(t(), List.of(p(new SqlExpr.StructLit(List.of(new SqlExpr.StructLit.Field("a", x, null),
                new SqlExpr.StructLit.Field("b", c("n"), null))), "v")), null));
        out.add(() -> new SqlSelect(List.of(p(c("n"), "n")), false, t(), null, List.of(), null, null,
                List.of(new SqlSelect.SortKey(x, true, null, null)), null, null, List.of()));
        out.add(() -> select(t(), List.of(p(new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(c("n")),
                false, List.of()), List.of(x), List.of(), null), "v")), null));
        out.add(() -> new SqlSelect(List.of(p(x, "v")), false, t(), null, List.of(x), null, null, List.of(), null, null,
                List.of()));
        // the first refusal of the statement: another refusing node before it, and after it
        SqlExpr other = new SqlExpr.CheckedChildValue(c("s"), false);
        out.add(() -> select(t(), List.of(p(other, "a"), p(x, "v")), null));
        out.add(() -> select(t(), List.of(p(x, "v"), p(other, "a")), null));
        return out;
    }

    /** A tagged value's consumers a rule could write: comparisons, arithmetic, a null test, a cast, a text. */
    static List<SqlExpr> valueUses(SqlExpr x) {
        List<SqlExpr> out = new ArrayList<>();
        List<Maker> ms = List.of(() -> call(SqlFn.LESS, x, i(2)), () -> call(SqlFn.PLUS, x, i(1)),
                () -> call(SqlFn.IS_NULL, x), () -> call(SqlFn.COALESCE, x, i(0)),
                () -> new SqlExpr.Cast(x, VARCHAR, SqlExpr.Reason.USER), () -> call(SqlFn.GREATEST, x, i(1)),
                () -> call(SqlFn.CONCAT, str("a"), new SqlExpr.Cast(x, VARCHAR, SqlExpr.Reason.USER)),
                () -> new SqlExpr.Membership(x, ints(1, 2), null), () -> call(SqlFn.NEGATE, x));
        for (Maker m : ms) {
            try {
                out.add((SqlExpr) m.make());
            } catch (RuntimeException ex) {
                refusedByConstructor++;
                System.out.println("  refused by a constructor: " + ex);
            }
        }
        return out;
    }

    /** A tagged list's consumers: its size, an element, a sort, a dedup, a reverse, a filter, a map, a search. */
    static List<SqlExpr> listUses(SqlExpr x) {
        List<SqlExpr> out = new ArrayList<>();
        List<Maker> ms = List.of(() -> call(SqlFn.LIST_LENGTH, x), () -> call(SqlFn.LIST_AT, x, i(1)),
                () -> call(SqlFn.LIST_SORT, x), () -> call(SqlFn.LIST_DISTINCT, x), () -> call(SqlFn.LIST_REVERSE, x),
                () -> call(SqlFn.LIST_FILTER, x, lambda(call(SqlFn.IS_NOT_NULL, param("e")), "e")),
                () -> call(SqlFn.LIST_TRANSFORM, x, lambda(param("e"), "e")),
                () -> new SqlExpr.Membership(c("n"), x, null), () -> new SqlExpr.CheckedOne(x),
                () -> new SqlExpr.CompactList(x), () -> new SqlExpr.ReduceCollection(SqlAgg.Fn.COUNT, x, List.of()));
        for (Maker m : ms) {
            try {
                out.add((SqlExpr) m.make());
            } catch (RuntimeException ex) {
                refusedByConstructor++;
                System.out.println("  refused by a constructor: " + ex);
            }
        }
        return out;
    }

    /** A fold whose body holds a tagged value over the element (DuckDB's FoldToListReduce unwraps the element's
     *  references under it), as a list accumulator and as a scalar one. */
    static List<Maker> folds() {
        List<Maker> out = new ArrayList<>();
        for (boolean accIsList : List.of(true, false)) {
            out.add(() -> {
                SqlExpr tg = new SqlExpr.Tagged(param("e"), carrier(param("e"), DOUBLE), List.of(
                        cand("Integer", BIGINT, param("e")), cand("Float", DOUBLE, carrier(param("e"), DOUBLE))));
                SqlExpr body = accIsList ? call(SqlFn.LIST_CONCAT, param("a"), arr(tg)) : call(SqlFn.PLUS, param("a"),
                        tg);
                SqlExpr fold = new SqlExpr.FoldCall(ints(1, 2, 3), lambda(body, "e", "a"),
                        accIsList ? new SqlExpr.ArrayLit(List.of()) : i(0), accIsList, true);
                return select(t(), List.of(p(fold, "v")), null);
            });
            out.add(() -> {
                SqlExpr.TaggedList tl = new SqlExpr.TaggedList(ints(1, 2), ints(1, 2), arr(param("e"), dbl(1)),
                        List.of(chan("Integer", BIGINT, arr(param("e"), new SqlExpr.NullLit())),
                                chan("String", VARCHAR, arr(new SqlExpr.NullLit(), str("a")))));
                SqlExpr body = accIsList ? call(SqlFn.LIST_CONCAT, param("a"), arr(call(SqlFn.LIST_LENGTH, tl)))
                        : call(SqlFn.PLUS, param("a"), call(SqlFn.LIST_LENGTH, tl));
                SqlExpr fold = new SqlExpr.FoldCall(ints(1, 2, 3), lambda(body, "e", "a"),
                        accIsList ? new SqlExpr.ArrayLit(List.of()) : i(0), accIsList, true);
                return select(t(), List.of(p(fold, "v")), null);
            });
        }
        return out;
    }

    /** A pivot whose ON key and USING aggregate hold a tagged value (DuckDB's UnqualifyPivotArgs rebuilds them). */
    static List<Maker> pivots(SqlExpr x) {
        List<Maker> out = new ArrayList<>();
        List<OutputCol> outs = List.of(new OutputCol("n", BIGINT, true), new OutputCol("a__|__v", BIGINT, true));
        out.add(() -> SqlSelect.starOf(new SqlSource.Pivot(t(), List.of(x), List.of(str("a")), List.of(),
                List.of(new SqlSource.Pivot.Using(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(c("n")), false,
                        List.of()), "v", BIGINT)), "p0", outs)));
        out.add(() -> SqlSelect.starOf(new SqlSource.Pivot(t(), List.of(c("s")), List.of(str("a")), List.of(),
                List.of(new SqlSource.Pivot.Using(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(x), false,
                        List.of()), "v", BIGINT)), "p0", outs)));
        return out;
    }

    /** A shared relation ({@code __let}) holding the tagged node, read once and twice, beside a kept CTE. */
    static List<Maker> shared(SqlExpr x) {
        List<Maker> out = new ArrayList<>();
        out.add(() -> {
            SqlSelect let = select(t(), List.of(p(c("n"), "n"), p(x, "v")), null);
            OutputCol v = new OutputCol("v", ((TypeFact.Typed) x.type()).type(), true);
            List<OutputCol> lets = List.of(new OutputCol("n", BIGINT, true), v);
            SqlSource read = new SqlSource.Cte("__let0", "l0", lets);
            return new SqlWith(List.of(new SqlWith.Cte("__let0", let, false)),
                    select(read, List.of(p(SqlExpr.Column.of("l0", v), "v")), null));
        });
        out.add(() -> {
            SqlSelect let = select(t(), List.of(p(c("n"), "n"), p(x, "v")), null);
            OutputCol v = new OutputCol("v", ((TypeFact.Typed) x.type()).type(), true);
            List<OutputCol> lets = List.of(new OutputCol("n", BIGINT, true), v);
            SqlSource join = new SqlSource.Join(new SqlSource.Cte("__let0", "l0", lets),
                    new SqlSource.Cte("__let0", "l1", lets), SqlSource.Join.Kind.INNER, call(SqlFn.EQUAL,
                    SqlExpr.Column.of("l0", "n", BIGINT, true, OutputCol.Origin.DERIVED),
                    SqlExpr.Column.of("l1", "n", BIGINT, true, OutputCol.Origin.DERIVED)));
            SqlSelect kept = select(t(), List.of(p(c("s"), "s")), null);
            return new SqlWith(List.of(new SqlWith.Cte("__let0", let, false), new SqlWith.Cte("k0", kept, false)),
                    select(join, List.of(p(SqlExpr.Column.of("l0", v), "v"), p(SqlExpr.Column.of("l1", v), "w")),
                            null));
        });
        return out;
    }

    /** A cast to the tagged carrier: the identity, under a negation too (the leading minus). */
    static List<Maker> casts() {
        List<Maker> out = new ArrayList<>();
        SqlType.Tagged ints = slots("Integer", "BIGINT", "Float", "DOUBLE");
        List<SqlExpr> values = List.of(c("n"), i(-2), i(2), dbl(-2.5), c("d"), call(SqlFn.NEGATE, c("n")));
        for (SqlExpr v : values) {
            for (SqlExpr.Reason r : List.of(SqlExpr.Reason.CARRIER, SqlExpr.Reason.USER)) {
                out.add(() -> select(t(), List.of(p(new SqlExpr.Cast(v, ints, r), "v")), null));
                out.add(() -> select(t(), List.of(p(call(SqlFn.NEGATE, new SqlExpr.Cast(v, ints, r)), "v")), null));
                out.add(() -> select(t(), List.of(p(c("n"), "n")), call(SqlFn.EQUAL, new SqlExpr.Cast(v, ints, r),
                        i(1))));
            }
        }
        out.add(() -> select(t(), List.of(p(call(SqlFn.PLUS, i(1), call(SqlFn.NEGATE, new SqlExpr.Cast(i(-3), ints,
                SqlExpr.Reason.CARRIER))), "v")), null));
        return out;
    }

    // ---- the run

    /** A raise's text over the element in a fold's body, and over a pivot's qualified column (main's FoldToListReduce
     *  and UnqualifyPivotArgs rebuild a RaiseText's operands: `r.withChildren(...)`, main's at 8d6bc27c5). */
    static void raise(String out) throws IOException {
        List<Maker> trees = new ArrayList<>();
        for (boolean accIsList : List.of(true, false)) {
            trees.add(() -> {
                SqlExpr raise = call(SqlFn.ERROR, new SqlExpr.RaiseText(com.legend.sql.RaiseKind.INDEX_OUT_OF_BOUNDS,
                        List.of(param("e"), i(3))));
                SqlExpr guarded = new SqlExpr.Case(List.of(new SqlExpr.Case.When(call(SqlFn.GREATER, param("e"), i(2)),
                        new SqlExpr.Cast(raise, BIGINT, SqlExpr.Reason.RAISE))), param("e"), SqlExpr.Reason.RAISE);
                SqlExpr body = accIsList ? call(SqlFn.LIST_CONCAT, param("a"), arr(guarded))
                        : call(SqlFn.PLUS, param("a"), guarded);
                SqlExpr fold = new SqlExpr.FoldCall(ints(1, 2, 3), lambda(body, "e", "a"),
                        accIsList ? new SqlExpr.ArrayLit(List.of()) : i(0), accIsList, true);
                return select(t(), List.of(p(fold, "v")), null);
            });
        }
        List<OutputCol> outs = List.of(new OutputCol("n", BIGINT, true), new OutputCol("a__|__v", BIGINT, true));
        SqlExpr raised = new SqlExpr.Case(List.of(new SqlExpr.Case.When(call(SqlFn.IS_NULL, c("s")),
                new SqlExpr.Cast(call(SqlFn.ERROR, new SqlExpr.RaiseText(com.legend.sql.RaiseKind.INDEX_OUT_OF_BOUNDS,
                        List.of(c("n"), i(3)))), VARCHAR, SqlExpr.Reason.RAISE))), c("s"), SqlExpr.Reason.RAISE);
        trees.add(() -> SqlSelect.starOf(new SqlSource.Pivot(t(), List.of(raised), List.of(str("a")), List.of(),
                List.of(new SqlSource.Pivot.Using(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(c("n")), false,
                        List.of()), "v", BIGINT)), "p0", outs)));
        trees.add(() -> SqlSelect.starOf(new SqlSource.Pivot(t(), List.of(c("s")), List.of(str("a")), List.of(),
                List.of(new SqlSource.Pivot.Using(new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(raised), false,
                        List.of()), "v", BIGINT)), "p0", outs)));
        for (Maker m : trees) {
            SqlQuery q = made(m);
            if (q != null) {
                add("passed", q, DIALECTS);
                add("query.render", q, DIALECTS);
                add("query.renderStatement", q, DIALECTS);
            }
        }
        Files.writeString(Path.of(out), String.join("", LINES), StandardCharsets.UTF_8);
        System.out.println("raise: " + inputs + " inputs, " + LINES.size() + " lines, by op " + PER_OP + ", answers "
                + PER_ANSWER + "; refused by a constructor " + refusedByConstructor);
    }

    public static void main(String[] args) throws IOException {
        if (args.length > 1 && args[1].equals("raise")) {
            raise(args[0]);
            return;
        }
        upstream = args.length > 1 && args[1].equals("upstream");
        List<Maker> renders = new ArrayList<>();
        List<Maker> trees = new ArrayList<>();
        for (SqlExpr x : taggedValues()) {
            renders.addAll(placesOf(x, false));
            for (SqlExpr u : valueUses(x)) {
                renders.add(() -> select(t(), List.of(p(u, "v")), null));
            }
            trees.addAll(placesOf(x, false));
            trees.addAll(pivots(x));
            trees.addAll(shared(x));
        }
        for (SqlExpr x : taggedLists()) {
            renders.addAll(placesOf(x, true));
            for (SqlExpr u : listUses(x)) {
                renders.add(() -> select(t(), List.of(p(u, "v")), null));
            }
            trees.addAll(placesOf(x, true));
            trees.addAll(pivots(x));
            trees.addAll(shared(x));
        }
        renders.addAll(folds());
        trees.addAll(folds());
        renders.addAll(casts());
        trees.addAll(casts().subList(0, 6));
        for (Maker m : renders) {
            SqlQuery q = made(m);
            if (q != null) {
                add("query.render", q, DIALECTS);
                add("query.renderStatement", q, DIALECTS);
            }
        }
        for (Maker m : trees) {
            SqlQuery q = made(m);
            if (q != null) {
                add("passed", q, DIALECTS);
                if (!upstream) {
                    add("sharedRelationsInPlace", q, List.of("DuckDb"));
                }
                // a pivot and a shared relation rendered too
                add("query.render", q, DIALECTS);
                add("query.renderStatement", q, DIALECTS);
            }
        }
        Files.writeString(Path.of(args[0]), String.join("", LINES), StandardCharsets.UTF_8);
        System.out.println("tagged: " + inputs + " inputs, " + LINES.size() + " lines, by op " + PER_OP
                + ", answers " + PER_ANSWER + "; refused by a constructor " + refusedByConstructor + " (java "
                + Runtime.version() + ")");
    }

    static void add(String op, SqlQuery input, List<String> dialects) {
        inputs++;
        String mir;
        SqlQuery back;
        try {
            mir = Json.toCompact(SeamMirJson.query(input));
            back = SeamMirJson.readQuery((Json.Obj) Json.parse(mir, DEEP));
            if (!Json.toCompact(SeamMirJson.query(back)).equals(mir)) {
                throw new IllegalStateException("MirJson does not write the read-back tree as it read it");
            }
        } catch (RuntimeException e) {
            System.out.println("  refused by MirJson: " + op + " " + e);
            return;
        }
        String kind = back.getClass().getSimpleName();
        for (String name : dialects) {
            if (!SEEN.add(name + '\u0000' + op + '\u0000' + mir)) {
                continue;
            }
            String out;
            try {
                out = "{\"ok\":" + answerOf(fresh(name), op, back) + "}";
            } catch (RuntimeException e) {
                out = "{\"throws\":" + quote(e.getClass().getName()) + ",\"message\":" + quote(String.valueOf(
                        e.getMessage())) + "}";
            }
            if (out.startsWith("{\"throws\":\"java.lang.ClassCastException\"")) {
                // Java's own defect, whose message names the JVM's class loader: no line (DialectArms.java's rule)
                System.out.println("  defect (no line): " + name + " " + op + ": " + out);
                continue;
            }
            LINES.add("{\"dialect\":" + quote(name) + ",\"config\":" + (upstream ? "{\"style\":\"upstream\"}" : "null")
                    + ",\"fresh\":true,\"op\":" + quote(op)
                    + ",\"kind\":" + quote(kind) + ",\"mir\":" + mir + ",\"answer\":" + out + "}\n");
            PER_OP.merge(op, 1, Integer::sum);
            String a = out.startsWith("{\"ok\"") ? "ok" : out.substring(11, out.indexOf('"', 11));
            if (out.contains("tagged value reached") || out.contains("tagged list reached")) {
                a += " (tagged words)";
            }
            PER_ANSWER.merge(a, 1, Integer::sum);
        }
    }

    /** The upstream style's run (`<out> upstream`): main's edge.PureText dialects, config {"style":"upstream"}. */
    static boolean upstream;

    static SqlDialect fresh(String name) {
        try {
            return (SqlDialect) Class.forName(upstream ? "com.legend.edge.PureText$" + name
                    : "com.legend.sql.dialect." + name).getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(name, e);
        }
    }

    static String answerOf(SqlDialect d, String op, SqlQuery input) {
        return switch (op) {
            case "query.render" -> quote(d.render(input));
            case "query.renderStatement" -> statement(d.renderStatement(input));
            case "passed" -> quote(Json.toCompact(SeamMirJson.query(com.legend.sql.dialect.PassedTrees.passed(d,
                    input))));
            case "sharedRelationsInPlace" -> quote(Json.toCompact(SeamMirJson.query(
                    com.legend.sql.dialect.SharedRelationsInPlace.all().rewriteRoot(input))));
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
        for (char ch : s.toCharArray()) {
            switch (ch) {
                case '"' -> b.append("\\\"");
                case '\\' -> b.append("\\\\");
                case '\n' -> b.append("\\n");
                case '\r' -> b.append("\\r");
                case '\t' -> b.append("\\t");
                default -> {
                    if (ch < 0x20) {
                        b.append(String.format(java.util.Locale.ROOT, "\\u%04x", (int) ch));
                    } else {
                        b.append(ch);
                    }
                }
            }
        }
        return b.append('"').toString();
    }
}
