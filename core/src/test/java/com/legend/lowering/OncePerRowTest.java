// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.exec.Sessions;
import com.legend.executionplan.ExecutionPlan;
import com.legend.lowering.EvaluatedOn.Plain;
import com.legend.model.DatabaseDefinition;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testcases.SqlIslandCases;
import com.legend.testing.Lean;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.function.DoubleUnaryOperator;
import java.util.function.Supplier;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * {@link OncePerRow}: what a row's computation writes many times over is computed once for the row, on the rows that
 * computed it and on no other, and every answer is the formula's. Each query runs on every in-process database over the
 * island's EMP table, whose ages are 30, 40, 25, none, 35 and 30.
 */
class OncePerRowTest {

    /** {@code t::priced} reads its let five times, {@code t::curve} its argument; {@code log} and {@code sqrt} raise. */
    private static final String FUNCTIONS = """
            ###Pure
            function t::curve(d: Float[1]): Float[1]
            {
              ($d * $d * $d) + (0.5 * ($d * $d)) - (2.0 * $d);
            }
            function t::priced(s: Float[1]): Float[1]
            {
              let d = (log($s / 20.0) + ((0.05 + (0.5 * (0.2 * 0.2))) * 2.0)) / (0.2 * sqrt($s));
              ($d * $d * $d) + (0.5 * ($d * $d)) - (2.0 * $d);
            }
            function t::above(s: Float[1], from: Float[1]): Float[1]
            {
              if($s <= $from, |0.0, |t::priced($s - $from));
            }
            function t::ofDept(s: Float[1], dept: String[0..1]): Float[1]
            {
              let d = (log(abs($s - 35.0)) + ((0.05 + (0.5 * (0.2 * 0.2))) * 2.0)) / (0.2 * sqrt($s));
              if($dept == 'eng', |t::curve($d), |if($dept == 'ops', |($d * $d) - $d, |0.0));
            }
            """;

    private static final String AGED = "#>{store::HR.EMP}#->filter(r|$r.age->isNotEmpty())";
    private static final String AGE = "$r.age->toOne()->toFloat()";

    private static double curve(double d) {
        return d * d * d + 0.5 * (d * d) - 2.0 * d;
    }

    private static double ratio(double logged, double s) {
        return (Math.log(logged) + (0.05 + 0.5 * (0.2 * 0.2)) * 2.0) / (0.2 * Math.sqrt(s));
    }

    private static double priced(double s) {
        return curve(ratio(s / 20.0, s));
    }

    private record Lane(TestBackend backend, String model, ModelContext ctx, Sessions.Session session) {
        String sql(String query) {
            return Compiler.query(ctx, query).executionPlan(SqlIslandCases.RUNTIME).answerSql().statement();
        }

        List<List<Object>> rows(String query) {
            return Lean.run(model, query, SqlIslandCases.RUNTIME, session).rows();
        }
    }

    private static final List<Lane> LANES = new ArrayList<>();

    @BeforeAll
    static void open() {
        for (TestBackend backend : TestBackends.inProcess()) {
            String model = SqlIslandCases.model(backend.connectionBody()) + FUNCTIONS;
            LANES.add(new Lane(backend, model, Compiler.compileModel(model), seeded(backend, model)));
        }
    }

    @AfterAll
    static void close() {
        LANES.forEach(l -> l.session().close());
    }

    private static Sessions.Session seeded(TestBackend backend, String model) {
        DatabaseDefinition.TableDefinition emp = Compiler.parseModel(model).elements().stream()
                .filter(DatabaseDefinition.class::isInstance).map(DatabaseDefinition.class::cast)
                .flatMap(db -> db.tables().stream()).findFirst().orElseThrow();
        Sessions.Session session = backend.openSession();
        try (Fixture s = Fixture.on(session)) {
            s.execute(SqlIslandCases.table(backend));
            s.load(emp, List.of(Fixture.cells(1, "Ann", "Lee", "eng", 100.0, "10.50", 30, null),
                    Fixture.cells(2, "Bob", "Kim", "eng", 80.0, null, 40, null),
                    Fixture.cells(3, "Cid", "Ng", "ops", null, "5.25", 25, null),
                    Fixture.cells(4, "Dee", null, "ops", 60.0, "2.00", null, null),
                    Fixture.cells(5, "Eve", "Ito", null, 90.0, "1.00", 35, null),
                    Fixture.cells(6, "Fay", "Lee", "eng", 100.0, "0.00", 30, null)));
        }
        return session;
    }

    /** {@code query} writes a logarithm {@code logs} times on every in-process database and answers {@code expected}. */
    private static void check(int logs, List<List<Object>> expected, String query) {
        for (Lane lane : LANES) {
            String where = lane.backend().name() + ": " + query + "\n" + lane.sql(query);
            assertEquals(logs, count("(?i)\\bln\\s*\\(", lane.sql(query)), where);
            List<List<Object>> rows = lane.rows(query);
            assertEquals(expected.size(), rows.size(), where + "\n" + rows);
            for (int i = 0; i < rows.size(); i++) {
                for (int c = 0; c < expected.get(i).size(); c++) {
                    if (expected.get(i).get(c) instanceof Double d) {
                        assertEquals(d, ((Number) rows.get(i).get(c)).doubleValue(), 1e-9, where + "\n" + rows);
                    } else {
                        assertEquals(expected.get(i).get(c), rows.get(i).get(c), where + "\n" + rows);
                    }
                }
            }
        }
    }

    private static int count(String pattern, String text) {
        return (int) Pattern.compile(pattern).matcher(text).results().count();
    }

    /** The rows with an age, in the order of their IDs: each ID and {@code f} of its age. */
    private static List<List<Object>> byAge(DoubleUnaryOperator f) {
        return List.of(List.of(1L, f.applyAsDouble(30)), List.of(2L, f.applyAsDouble(40)), List.of(3L, f.applyAsDouble(25)),
                List.of(5L, f.applyAsDouble(35)), List.of(6L, f.applyAsDouble(30)));
    }

    @Test
    void aLetOrAnArgumentReadManyTimesIsComputedOnce() {
        String shown = ")->select(~[ID, v])->sort(~ID->ascending())";
        check(1, byAge(OncePerRowTest::priced), "|" + AGED + "->extend(~v: r|t::priced(" + AGE + ")" + shown);
        check(1, byAge(OncePerRowTest::priced), "|" + AGED + "->extend(~v: r|t::curve((log(" + AGE
                + " / 20.0) + ((0.05 + (0.5 * (0.2 * 0.2))) * 2.0)) / (0.2 * sqrt(" + AGE + ")))" + shown);
        check(1, byAge(OncePerRowTest::priced).subList(0, 2),
                "|" + AGED + "->extend(~v: r|t::priced(" + AGE + ")" + shown + "->limit(2)");
    }

    @Test
    void theOtherColumnsOfTheRowArePassedOn() {
        check(1, List.of(Arrays.asList(1L, "Ann", "Lee", "eng", 100.0, 10.5, 30L, null, priced(30)),
                Arrays.asList(2L, "Bob", "Kim", "eng", 80.0, null, 40L, null, priced(40)),
                Arrays.asList(3L, "Cid", "Ng", "ops", null, 5.25, 25L, null, priced(25)),
                Arrays.asList(5L, "Eve", "Ito", null, 90.0, 1.0, 35L, null, priced(35)),
                Arrays.asList(6L, "Fay", "Lee", "eng", 100.0, 0.0, 30L, null, priced(30))),
                "|" + AGED + "->extend(~v: r|t::priced(" + AGE + "))->sort(~ID->ascending())");
        // two sources with columns of one name
        check(1, byAge(age -> priced(age + age)), "|" + AGED + "->select(~[ID, age])->join(" + AGED + "->select(~[ID, age])"
                + "->rename(~ID, ~I2)->rename(~age, ~a2), JoinKind.INNER, {a,b|$a.ID == $b.I2})"
                + "->extend(~v: r|t::priced(($r.age->toOne() + $r.a2->toOne())->toFloat()))"
                + "->select(~[ID, v, I2])->sort(~ID->ascending())");
    }

    @Test
    void aSmallValueIsWrittenAtEachRead() {
        String q = "|" + AGED + "->extend(~v: r|let d = " + AGE + " * 2.0; $d * $d;)->select(~[ID, v])->sort(~ID->ascending())";
        check(0, byAge(age -> age * 2.0 * (age * 2.0)), q);
        for (Lane lane : LANES) {
            assertEquals(1, count("(?i)\\bselect\\b", lane.sql(q)), lane.sql(q));
        }
    }

    /** Row 4 has no age, and the value raises there: it is computed for the rows the test before it passes. */
    @Test
    void aConditionsValueIsComputedForTheRowsThatPassTheConditionsBeforeIt() {
        String filtered = "|" + AGED + "->filter(r|t::priced(" + AGE + ") > -0.79)";
        check(1, List.of(List.of(1L, 30L), List.of(3L, 25L), List.of(6L, 30L)),
                filtered + "->select(~[ID, age])->sort(~ID->ascending())");
        check(1, List.of(List.of(1L, priced(30)), List.of(3L, priced(25)), List.of(6L, priced(30))),
                filtered + "->extend(~v: r|t::priced(" + AGE + "))->select(~[ID, v])->sort(~ID->ascending())");
    }

    /** The value raises on the rows that do not take the branch. */
    @Test
    void aBranchsValueIsComputedForTheRowsThatTakeIt() {
        check(1, byAge(age -> age <= 30 ? 0.0 : priced(age - 30)),
                "|" + AGED + "->extend(~v: r|t::above(" + AGE + ", 30.0))->select(~[ID, v])->sort(~ID->ascending())");
    }

    /** Two branches read the value; it raises on row 5, which takes neither. */
    @Test
    void aValueTwoBranchesReadIsComputedForTheRowsThatTakeEither() {
        double ops = ratio(10, 25);
        check(1, List.of(List.of(1L, curve(ratio(5, 30))), List.of(2L, curve(ratio(5, 40))), List.of(3L, ops * ops - ops),
                List.of(5L, 0.0), List.of(6L, curve(ratio(5, 30)))),
                "|" + AGED + "->extend(~v: r|t::ofDept(" + AGE + ", $r.dept))->select(~[ID, v])->sort(~ID->ascending())");
    }

    @Test
    void anAggregatesArgumentIsComputedOnceForARow() {
        check(1, List.of(List.of("eng", 2 * priced(30) + priced(40), 3L), List.of("ops", priced(25), 1L)),
                "|" + AGED + "->filter(r|$r.dept->isNotEmpty())->groupBy(~[dept], ~[total: r|t::priced(" + AGE
                        + ") : y|$y->sum(), n: r|$r.ID : y|$y->count()])->sort(~dept->ascending())");
    }

    @Test
    void aRelationReadTwiceComputesItsValueOnce() {
        check(1, List.of(List.of(1L, priced(30), 1L, priced(30)), List.of(2L, priced(40), 2L, priced(40)),
                List.of(3L, priced(25), 3L, priced(25)), List.of(5L, priced(35), 5L, priced(35)),
                List.of(6L, priced(30), 6L, priced(30))),
                "|let t = " + AGED + "->extend(~v: r|t::priced(" + AGE + "))->select(~[ID, v]);"
                        + " $t->join($t->rename(~ID, ~I2)->rename(~v, ~v2), JoinKind.INNER, {a,b|$a.ID == $b.I2})"
                        + "->sort(~ID->ascending());");
    }

    /** The value beside each draw is computed once, and each draw is its own. */
    @Test
    void aDrawIsNeverShared() {
        String term = "(random() + ((log(" + AGE + " / 20.0) + ((0.05 + (0.5 * (0.2 * 0.2))) * 2.0)) / (0.2 * sqrt(" + AGE
                + "))) + (log(" + AGE + " / 20.0) * sqrt(" + AGE + ") * exp(0.0 - " + AGE + ")))";
        String q = "|" + AGED + "->extend(~v: r|" + String.join(" * ", List.of(term, term, term, term))
                + ")->select(~[ID, v])->sort(~ID->ascending())";
        for (Lane lane : LANES) {
            String sql = lane.sql(q);
            assertEquals(4, count("(?i)\\brand(om)?\\s*\\(", sql), lane.backend().name() + ": " + sql);
            assertTrue(count("(?i)\\bln\\s*\\(", sql) <= 2, lane.backend().name() + ": " + sql);
            assertEquals(5, lane.rows(q).size(), lane.backend().name());
        }
    }

    /** A branch a draw decides: the test cannot be written a second time, so the value's copies stay in the branch. */
    @Test
    void aBranchADrawDecidesKeepsItsCopies() {
        String q = "|" + AGED + "->extend(~v: r|if(random() > 0.5, |t::priced(" + AGE + "), |-7.0))->select(~[ID, v])"
                + "->sort(~ID->ascending())";
        for (Lane lane : LANES) {
            String sql = lane.sql(q);
            assertEquals(1, count("(?i)\\brand(om)?\\s*\\(", sql), lane.backend().name() + ": " + sql);
            for (List<Object> row : lane.rows(q)) {
                assertNotNull(row.get(1), lane.backend().name() + ": " + sql);
            }
        }
    }

    /** The value raises for the ages up to 30, which the condition after it drops: a database free to test that one first
     *  does, and answers. */
    @Test
    void aConditionThatCannotRaiseIsTestedFirst() {
        String big = "t::priced(" + AGE + " - 30.0) > -1000.0";
        List<List<Object>> expected = List.of(List.of(2L), List.of(5L));
        check(1, expected, "|" + AGED + "->filter(r|(" + big + ") && ($r.age > 30))->select(~[ID])->sort(~ID->ascending())");
        check(1, expected, "|" + AGED + "->filter(r|" + big + ")->filter(r|$r.age > 30)->select(~[ID])"
                + "->sort(~ID->ascending())");
    }

    /** Some databases stop at the part that decides a condition and yet compute every part of a column: the second part
     *  here raises on the rows that fail the first. */
    @Test
    void aConditionsAndIsNeverAColumn() {
        String ifs = java.util.stream.IntStream.rangeClosed(1, 12).mapToObj(i -> "if($live, |" + i + ".0, |0.0)")
                .collect(java.util.stream.Collectors.joining(" + "));
        check(12, List.of(List.of(1L, 0.0), List.of(2L, 0.0), List.of(3L, 0.0), List.of(4L, 0.0), List.of(5L, 78.0),
                List.of(6L, 78.0)),
                "|#>{store::HR.EMP}#->extend(~v: r|let live = ($r.ID > 3) && (log($r.ID->toOne()->toFloat() - 3.0) > 0.5); "
                        + ifs + ";)->select(~[ID, v])->sort(~ID->ascending())");
    }

    /** On the platform's database: not every other takes a query's rows into a table. */
    @Test
    void aWritesRowsAreComputedOnce() {
        Lane lane = LANES.stream().filter(l -> l.backend().type() == TestBackends.platform().type()).findFirst().orElseThrow();
        String q = "|" + AGED + "->project(~[ID: r|$r.ID->toOne() + 10, salary: r|t::priced(" + AGE + ")])"
                + "->write(#>{store::HR.EMP}#)";
        ExecutionPlan plan = Compiler.query(lane.ctx(), q).executionPlan(SqlIslandCases.RUNTIME);
        String insert = assertInstanceOf(ExecutionPlan.Sequence.class, plan.root()).steps().stream()
                .filter(ExecutionPlan.Update.class::isInstance).map(u -> ((ExecutionPlan.Update) u).sql().statement())
                .findFirst().orElseThrow();
        assertEquals(1, count("(?i)\\bln\\s*\\(", insert), insert);
        try (Sessions.Session session = seeded(lane.backend(), lane.model())) {
            Lean.run(lane.model(), q, SqlIslandCases.RUNTIME, session);
            List<List<Object>> written = Lean.run(lane.model(), "|#>{store::HR.EMP}#->filter(r|$r.ID > 10)"
                    + "->select(~[ID, salary])->sort(~ID->ascending())", SqlIslandCases.RUNTIME, session).rows();
            assertEquals(5, written.size(), insert);
            assertEquals(priced(40), ((Number) written.get(1).get(1)).doubleValue(), 1e-9, insert);
        }
    }

    // ── on the SQL tree ──

    private static final SqlSource.Table T = new SqlSource.Table("T", "t0",
            List.of(new OutputCol("x", SqlType.Scalar.DOUBLE, false), new OutputCol("b", SqlType.Scalar.BOOLEAN, false)),
            false, java.util.Map.of(), com.legend.sql.NameQuoting.BARE);
    private static final SqlExpr X = SqlExpr.Column.of("t0", T.outputs().get(0));
    private static final SqlExpr B = SqlExpr.Column.of("t0", T.outputs().get(1));
    private static final SqlExpr ZERO = new SqlExpr.FloatLit(0.0);

    private static SqlExpr call(SqlFn fn, SqlExpr... args) {
        return SqlExpr.Call.of(fn, args);
    }

    /** {@code CASE WHEN b1 THEN v1 … ELSE otherwise END}. */
    private static SqlExpr.Case when(SqlExpr otherwise, SqlExpr... testsAndValues) {
        List<SqlExpr.Case.When> whens = new ArrayList<>();
        for (int i = 0; i < testsAndValues.length; i += 2) {
            whens.add(new SqlExpr.Case.When(testsAndValues[i], testsAndValues[i + 1]));
        }
        return new SqlExpr.Case(whens, otherwise, SqlExpr.Reason.OPERATOR);
    }

    private static EvaluatedOn rows(SqlExpr e, SqlExpr v) {
        return EvaluatedOn.of(e, v, test -> true, new IdentityHashMap<>());
    }

    @Test
    void theTextTellsWhichRowsEvaluateAValue() {
        SqlExpr v = call(SqlFn.SQRT, X);
        SqlExpr positive = call(SqlFn.GREATER, X, ZERO);
        assertEquals(Plain.NONE, rows(positive, v));
        assertEquals(Plain.EVERY, rows(call(SqlFn.PLUS, v, X), v));
        assertEquals(Plain.EVERY, rows(when(ZERO, call(SqlFn.GREATER, v, ZERO), X), v), "a CASE's first test");
        assertEquals(when(null, B, v), rows(when(ZERO, B, v), v).column(v));
        assertEquals(when(v, B, new SqlExpr.NullLit()), rows(when(v, B, ZERO), v).column(v));
        assertEquals(when(null, when(new SqlExpr.BoolLit(true), B, new SqlExpr.BoolLit(true), positive,
                new SqlExpr.BoolLit(false)), v), rows(when(v, B, v, positive, ZERO), v).column(v), "in two arms");
        SqlExpr negative = call(SqlFn.LESS, X, ZERO);
        SqlExpr yes = new SqlExpr.BoolLit(true);
        assertEquals(when(null, when(new SqlExpr.BoolLit(false), B, yes, positive, yes, negative, yes), v),
                rows(call(SqlFn.PLUS, call(SqlFn.PLUS, when(ZERO, B, v), when(ZERO, positive, v)),
                        when(ZERO, negative, v)), v).column(v), "in three places, each under its own test");
        // the database orders an AND's parts, and may skip a default
        assertEquals(Plain.EVERY, rows(call(SqlFn.AND, call(SqlFn.GREATER, v, ZERO), B), v));
        assertNull(rows(call(SqlFn.AND, B, call(SqlFn.GREATER, v, ZERO)), v).column(v));
        assertNull(rows(call(SqlFn.COALESCE, X, v), v).column(v));
        assertNull(rows(new SqlExpr.Lambda(List.of("e"), v), v).column(v), "once an element");
    }

    /** A step of a recursion keeps its one select: a database limits where a step may read its recursion. */
    @Test
    void aRecursionsStepStaysOneSelect() {
        SqlSource.Cte reads = new SqlSource.Cte("r", "t1", T.outputs());
        SqlExpr x = SqlExpr.Column.of("t1", T.outputs().get(0));
        SqlExpr v = x;
        for (int i = 0; i < 40; i++) {
            v = call(SqlFn.PLUS, v, x);
        }
        SqlSelect step = SqlSelect.starOf(reads).withProjections(List.of(
                new SqlSelect.Projection(call(SqlFn.TIMES, v, call(SqlFn.TIMES, v, call(SqlFn.TIMES, v, v))), "x",
                        T.outputs().get(0)),
                new SqlSelect.Projection(SqlExpr.Column.of("t1", T.outputs().get(1)), "b", T.outputs().get(1))));
        SqlQuery recursion = new SqlWith(List.of(new SqlWith.Cte("r",
                new SqlUnion(List.of(SqlSelect.starOf(T), step), true, T.outputs()))),
                SqlSelect.starOf(new SqlSource.Cte("r", "t2", T.outputs())), true);
        Supplier<String> alias = () -> "t9";
        assertSame(recursion, OncePerRow.of(recursion, alias));
        assertNotSame(step, OncePerRow.of(step, alias), "the same select outside a recursion");
    }

    /** What {@link ErfFormula} reads from a row of its own: a query's value, never a row's or a group's beside it. */
    @Test
    void aQuerysValueIsOfNoRowAndAGroupsCountIsNot() {
        OutputCol x = new OutputCol("x", SqlType.Scalar.DOUBLE, true);
        SqlExpr query = new SqlExpr.ScalarSubquery(new SqlSelect(
                List.of(new SqlSelect.Projection(new SqlExpr.FloatLit(0.5), "x", x)), false, new SqlSource.Dual(), null,
                List.of(), null, null, List.of(), null, null, List.of()));
        SqlExpr count = new com.legend.sql.SqlAgg.Reducer(com.legend.sql.SqlAgg.Fn.COUNT, List.of(), false, List.of());
        assertTrue(ExprPool.ofNoRow(SqlExpr.Call.of(SqlFn.TIMES, query, new SqlExpr.FloatLit(2.0))));
        assertFalse(ExprPool.ofNoRow(SqlExpr.Call.of(SqlFn.TIMES, query, count)));
        assertFalse(ExprPool.ofNoRow(SqlExpr.Call.of(SqlFn.TIMES, query, SqlExpr.Column.of("t", x))));
    }
}
