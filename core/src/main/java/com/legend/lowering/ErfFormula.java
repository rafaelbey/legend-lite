// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.Draws;
import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.List;
import java.util.function.Supplier;

/**
 * THE ERROR FUNCTION WRITTEN OUT, for a database that has none ({@code SqlDialect.hasErf}): a formula of functions every
 * database has. The lowering writes it, not the dialect, so that what it reads more than once is computed once as any
 * other value is ({@link Fold}, {@link OncePerRow}, {@link LetBinding}).
 *
 * <p>Up to 0.84375 it is {@code x + x * P(x^2) / Q(x^2)}, Sun's (fdlibm, {@code s_erf.c}). Up to 6 it is
 * {@code 1 - exp(-x^2) * P(|x|) / Q(|x|)}, W. J. Cody's ({@code CALERF}; Mathematics of Computation 23, 1969), which he
 * gives up to 4 and which holds a double's precision to 6. Past that erf is 1 in a double. It is within 1.4 units in the
 * last place everywhere ({@code docs/records/pricing-2026-12-20/erf/}). Each branch is evaluated only where its own test
 * holds, as every check the lowering writes relies on: Sun's Q is zero at 7.74.
 *
 * <p>Derived in part from Sun Microsystems {@code fdlibm} ({@code s_erf.c}):
 * Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved.
 * Developed at SunSoft, a Sun Microsystems, Inc. business.
 * Permission to use, copy, modify, and distribute this software is freely granted,
 * provided that this notice is preserved.
 */
final class ErfFormula {

    private static final List<Double> SUN_P = List.of(-2.37630166566501626084e-05, -5.77027029648944159157e-03,
            -2.84817495755985104766e-02, -3.25042107247001499370e-01, 1.28379167095512558561e-01);
    private static final List<Double> SUN_Q = List.of(-3.96022827877536812320e-06, 1.32494738004321644526e-04,
            5.08130628187576562776e-03, 6.50222499887672944485e-02, 3.97917223959155352819e-01, 1.0);
    private static final List<Double> CODY_P = List.of(2.15311535474403846e-08, 5.64188496988670089e-01,
            8.88314979438837594e+00, 6.61191906371416295e+01, 2.98635138197400131e+02, 8.81952221241769090e+02,
            1.71204761263407058e+03, 2.05107837782607147e+03, 1.23033935479799725e+03);
    private static final List<Double> CODY_Q = List.of(1.0, 1.57449261107098347e+01, 1.17693950891312499e+02,
            5.37181101862009858e+02, 1.62138957456669019e+03, 3.29079923573345963e+03, 4.36261909014324716e+03,
            3.43936767414372164e+03, 1.23033935480374942e+03);

    private ErfFormula() {
    }

    /** erf of {@code argument}: NULL of NULL, NaN of NaN, 1 and -1 of the infinities. */
    static SqlExpr of(SqlExpr argument, Supplier<String> alias) {
        if (Draws.in(argument)) {
            throw new com.legend.error.NotImplementedException("erf of a value drawn at random: this database has no erf,"
                    + " and the formula in its place reads the value more than once; draw it in a step before,"
                    + " extend(~u: x|random())->extend(~e: x|erf($x.u))");
        }
        SqlSelect row = select(new SqlExpr.Cast(argument, SqlType.Scalar.DOUBLE, SqlExpr.Reason.OPERATOR),
                new SqlSource.Dual());
        if (!readsAQuery(argument) || !ExprPool.ofNoRow(argument) || OuterReads.in(row)) {
            return formula(argument);
        }
        // no rule moves a value that reads a query, so the formula reads it from a row of its own
        SqlSource.Subselect of = new SqlSource.Subselect(row, alias.get(), null);
        return new SqlExpr.ScalarSubquery(select(formula(SqlExpr.Column.of(of.alias(), of.outputs().getFirst())), of));
    }

    private static SqlSelect select(SqlExpr value, SqlSource from) {
        OutputCol column = new OutputCol("x", SqlType.Scalar.DOUBLE, true);
        return new SqlSelect(List.of(new SqlSelect.Projection(value, column.name(), column)), false, from, null, List.of(),
                null, null, List.of(), null, null, List.of());
    }

    private static boolean readsAQuery(SqlExpr e) {
        return e instanceof SqlExpr.ScalarSubquery || e instanceof SqlExpr.Exists || e instanceof SqlExpr.InSubquery
                || e instanceof SqlExpr.Quantified || e.children().stream().anyMatch(ErfFormula::readsAQuery);
    }

    private static SqlExpr formula(SqlExpr argument) {
        SqlExpr asDouble = new SqlExpr.Cast(argument, SqlType.Scalar.DOUBLE, SqlExpr.Reason.OPERATOR);
        SqlExpr x = argument.type() instanceof TypeFact.Typed t && t.type() == SqlType.Scalar.DOUBLE ? argument : asDouble;
        SqlExpr size = call(SqlFn.ABS, x);
        // a Float may be stored in single precision, and its product with itself would be one too
        SqlExpr square = call(SqlFn.TIMES, asDouble, x);
        SqlExpr near = call(SqlFn.PLUS, x, call(SqlFn.TIMES, x, fraction(SUN_P, SUN_Q, square)));
        SqlExpr rest = call(SqlFn.TIMES, call(SqlFn.EXP, call(SqlFn.NEGATE, square)), fraction(CODY_P, CODY_Q, size));
        SqlExpr sign = new SqlExpr.Case(List.of(when(SqlFn.LESS, x, 0.0, number(-1.0))), number(1.0),
                SqlExpr.Reason.OPERATOR);
        SqlExpr far = call(SqlFn.TIMES, sign, call(SqlFn.MINUS, number(1.0), rest));
        // the last two tests are false of a NaN on every database, whether it orders one above the numbers or not
        return new SqlExpr.Case(List.of(
                when(SqlFn.LESS_EQUAL, size, 0.84375, near),
                when(SqlFn.LESS, size, 6.0, far),
                when(SqlFn.LESS_EQUAL, x, -6.0, number(-1.0)),
                when(SqlFn.LESS_EQUAL, call(SqlFn.NEGATE, x), -6.0, number(1.0))), x, SqlExpr.Reason.OPERATOR);
    }

    private static SqlExpr.Case.When when(SqlFn test, SqlExpr value, double bound, SqlExpr then) {
        return new SqlExpr.Case.When(call(test, value, number(bound)), then);
    }

    private static SqlExpr fraction(List<Double> above, List<Double> below, SqlExpr at) {
        return call(SqlFn.DIVIDE, polynomial(above, at), polynomial(below, at));
    }

    /** The polynomial of {@code coefficients}, the highest power's first, at {@code at}. */
    private static SqlExpr polynomial(List<Double> coefficients, SqlExpr at) {
        SqlExpr sum = number(coefficients.getFirst());
        for (double next : coefficients.subList(1, coefficients.size())) {
            sum = call(SqlFn.PLUS, call(SqlFn.TIMES, sum, at), number(next));
        }
        return sum;
    }

    /** A double, whatever the target's own Float literal is. */
    private static SqlExpr number(double v) {
        return SqlExpr.FloatLit.of(v, SqlExpr.FloatLit.Kind.DOUBLE);
    }

    private static SqlExpr call(SqlFn fn, SqlExpr... args) {
        return SqlExpr.Call.of(fn, args);
    }
}
