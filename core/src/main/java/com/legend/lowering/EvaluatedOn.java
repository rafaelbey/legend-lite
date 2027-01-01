// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * THE ROWS AN EXPRESSION EVALUATES A VALUE ON, as its text tells them: none, every one, those the tests of its CASEs
 * pick, or rows the text does not tell. A CASE alone promises which part it evaluates: whether a later part of an AND is
 * evaluated is the database's choice, one that writes a function as a branch skips an argument
 * ({@link SqlFn#MAY_SKIP_AN_ARGUMENT}), and a lambda runs once per element.
 */
sealed interface EvaluatedOn {

    enum Plain implements EvaluatedOn { NONE, EVERY, UNTOLD }

    /** Where {@code test} holds, the rows {@code then} tells of; elsewhere those {@code rest} does. */
    record Picked(SqlExpr test, EvaluatedOn then, EvaluatedOn rest, SqlExpr.Reason reason) implements EvaluatedOn {
    }

    /** Of the rows that evaluate {@code e}, those that evaluate {@code v} in it. Equal expressions are one object
     *  ({@link ExprPool}), and {@code done} keeps the answer of each. {@code again} says of a CASE's test whether it can
     *  be written a second time, to pick the same rows: one that draws afresh would pick others. */
    static EvaluatedOn of(SqlExpr e, SqlExpr v, Predicate<SqlExpr> again, Map<SqlExpr, EvaluatedOn> done) {
        if (e == v) {
            return Plain.EVERY;
        }
        EvaluatedOn known = done.get(e);
        if (known != null) {
            return known;
        }
        EvaluatedOn rows = Plain.NONE;
        if (e instanceof SqlExpr.Case c) {
            // from the last WHEN up: `rows` tells of those that reach the one below
            rows = c.otherwise() == null ? rows : of(c.otherwise(), v, again, done);
            for (int i = c.whens().size() - 1; i >= 0; i--) {
                SqlExpr.Case.When w = c.whens().get(i);
                EvaluatedOn then = of(w.then(), v, again, done);
                rows = either(of(w.condition(), v, again, done), then.equals(rows) || again.test(w.condition())
                        ? picked(w.condition(), then, rows, c.reason()) : Plain.UNTOLD);
            }
        } else {
            List<SqlExpr> parts = e.children();
            int always = LetBinding.strict(e) ? parts.size() : evaluatesItsFirst(e) ? 1 : 0;
            for (int i = 0; i < parts.size(); i++) {
                EvaluatedOn part = of(parts.get(i), v, again, done);
                rows = either(rows, i < always || part == Plain.NONE ? part : Plain.UNTOLD);
            }
        }
        done.put(e, rows);
        return rows;
    }

    /** Whether {@code e}, which some database may write so as to skip a part, evaluates its first on every row: the first
     *  part of an AND, an OR or a default, in Pure's order (H2 tests the cheaper part of an AND first), the value a
     *  rounding tests, the value a check reads. */
    private static boolean evaluatesItsFirst(SqlExpr e) {
        return e instanceof SqlExpr.CheckedOne || e instanceof SqlExpr.Call c
                && (c.fn() == SqlFn.AND || c.fn() == SqlFn.OR || c.fn() == SqlFn.COALESCE || c.fn() == SqlFn.ROUND);
    }

    private static EvaluatedOn picked(SqlExpr test, EvaluatedOn then, EvaluatedOn rest, SqlExpr.Reason reason) {
        return then == Plain.UNTOLD || rest == Plain.UNTOLD ? Plain.UNTOLD
                : then.equals(rest) ? rest : new Picked(test, then, rest, reason);
    }

    /** The rows that evaluate a value in one place, {@code a}, or in another, {@code b}. */
    static EvaluatedOn either(EvaluatedOn a, EvaluatedOn b) {
        if (a == Plain.EVERY || b == Plain.EVERY) {
            return Plain.EVERY;
        }
        if (a == Plain.UNTOLD || b == Plain.UNTOLD) {
            return Plain.UNTOLD;
        }
        if (!(a instanceof Picked p)) {
            return b;
        }
        if (!(b instanceof Picked q)) {
            return a;
        }
        if (p.test() == q.test()) {
            return picked(p.test(), either(p.then(), q.then()), either(p.rest(), q.rest()), p.reason());
        }
        // tests that each pick every row they hold for are the arms of one CASE, none inside another
        return p.then() == Plain.EVERY ? picked(p.test(), Plain.EVERY, either(p.rest(), q), p.reason())
                : picked(p.condition(), Plain.EVERY, q, p.reason());
    }

    /** The expression that is {@code v} on these rows and NULL on the others, {@code v} written once in it; null where
     *  the text does not tell the rows. */
    default @Nullable SqlExpr column(SqlExpr v) {
        if (!(this instanceof Picked p)) {
            return this == Plain.EVERY ? v : null;
        }
        return arms() == 1 ? on(v, new SqlExpr.NullLit())
                : new SqlExpr.Case(List.of(new SqlExpr.Case.When(condition(), v)), null, p.reason());
    }

    /** True on these rows, false on the others. */
    default SqlExpr condition() {
        return on(new SqlExpr.BoolLit(true), new SqlExpr.BoolLit(false));
    }

    /** How many arms of the CASE that picks these rows evaluate the value. */
    private int arms() {
        return this instanceof Picked p ? p.then().arms() + p.rest().arms() : this == Plain.EVERY ? 1 : 0;
    }

    /** {@code yes} on these rows, {@code no} on the others. */
    private SqlExpr on(SqlExpr yes, SqlExpr no) {
        if (!(this instanceof Picked first)) {
            return this == Plain.EVERY ? yes : no;
        }
        List<SqlExpr.Case.When> whens = new ArrayList<>();
        EvaluatedOn rest = first;
        while (rest instanceof Picked p) {
            whens.add(new SqlExpr.Case.When(p.test(), p.then().on(yes, no)));
            rest = p.rest();
        }
        SqlExpr otherwise = rest.on(yes, no);
        return new SqlExpr.Case(whens, otherwise instanceof SqlExpr.NullLit ? null : otherwise, first.reason());
    }
}
