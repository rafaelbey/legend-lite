// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.sql.Conditions;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * THE CHECK THAT A JOINED ROW IS THERE, WRITTEN ONLY WHERE IT SAYS SOMETHING. A function of an object a LEFT JOIN may
 * not find stands under a check of a column that join compares, which holds a value in every row it finds:
 * {@code CASE WHEN p.firm IS NOT NULL THEN concat(p.first, ' ', p.last) ELSE NULL END}.
 * <ol>
 *   <li>A value that is NULL wherever that row's columns are needs no check: {@code p.age > 30}.</li>
 *   <li>A COUNT of a value that is never NULL counts the checked column: {@code COUNT(p.firm)}.</li>
 *   <li>A WHERE that keeps the rows with such a value checks the row, and apart from it the value where it may still
 *       be NULL; the value read in that select is then known to be there. A number cast to a Float is there where the
 *       number is.</li>
 * </ol>
 */
final class PresenceChecks extends SqlRewriter {

    /** The columns the joins compare, by the source they are of. */
    private final Map<String, Set<String>> compared;

    private PresenceChecks(Map<String, Set<String>> compared) {
        this.compared = compared;
    }

    static SqlQuery lean(SqlQuery q) {
        Map<String, Set<String>> compared = new HashMap<>();
        Set<String> named = new HashSet<>();
        Set<String> twice = new HashSet<>();
        new SqlRewriter() {
            @Override
            protected SqlSource source(SqlSource s) {
                if (s instanceof SqlSource.Join j) {
                    if (j.kind() == SqlSource.Join.Kind.LEFT && j.on() != null) {
                        compares(j.on(), j.right().alias(), compared);
                    }
                } else if (!(s instanceof SqlSource.Dual) && !named.add(s.alias())) {
                    twice.add(s.alias());
                }
                return s;
            }
        }.rewrite(q);
        compared.keySet().removeAll(twice);
        return compared.isEmpty() ? q : new PresenceChecks(compared).rewrite(q);
    }

    private static void compares(SqlExpr on, String alias, Map<String, Set<String>> compared) {
        for (SqlExpr c : Conditions.conjuncts(on)) {
            if (c instanceof SqlExpr.Call eq && EqSame.isEquality(eq)) {
                eq.args().stream().filter(a -> a instanceof SqlExpr.Column v && alias.equals(v.table()))
                        .forEach(a -> compared.computeIfAbsent(alias, k -> new HashSet<>())
                                .add(((SqlExpr.Column) a).name()));
            }
        }
    }

    @Override
    protected SqlExpr expr(SqlExpr e) {
        if (e instanceof SqlAgg.Reducer r && r.fn() == SqlAgg.Fn.COUNT && !r.distinct() && r.args().size() == 1
                && checked(r.args().get(0)) instanceof SqlExpr.Case c && SideOrdinal.literal(c.whens().get(0).then())) {
            return new SqlAgg.Reducer(r.fn(), List.of(of(c)), false, r.orderBy());
        }
        if (e instanceof SqlExpr.Call test && test.fn() == SqlFn.IS_NOT_NULL
                && test.args().get(0) instanceof SqlExpr.Cast c && NotNullColumns.floatOf(c) instanceof SqlExpr number) {
            return SqlExpr.Call.of(SqlFn.IS_NOT_NULL, number);
        }
        return checked(e) instanceof SqlExpr.Case c && nullWithout(c.whens().get(0).then(), of(c).table())
                ? c.whens().get(0).then() : e;
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        if (s.where() == null) {
            return s;
        }
        List<SqlExpr> kept = new ArrayList<>();
        Set<SqlExpr> known = new HashSet<>();
        boolean apart = false;
        for (SqlExpr c : Conditions.conjunctsAsWritten(s.where())) {
            if (c instanceof SqlExpr.Call test && test.fn() == SqlFn.IS_NOT_NULL
                    && checked(test.args().get(0)) instanceof SqlExpr.Case value
                    && SqlExpr.raisesNothing(value.whens().get(0).then())) {
                SqlExpr there = value.whens().get(0).condition();
                if (known.add(there)) {
                    kept.add(there);
                }
                if (!(value.whens().get(0).then().type() instanceof TypeFact.Typed t) || t.nullable()) {
                    kept.add(SqlExpr.Call.of(SqlFn.IS_NOT_NULL, value.whens().get(0).then()));
                }
                apart = true;
            } else {
                kept.add(c);
            }
        }
        if (!apart) {
            return s;
        }
        SqlSelect there = s.withWhere(Conditions.allOf(kept.toArray(SqlExpr[]::new)));
        return s.projections().isEmpty() ? there : there.withProjections(s.projections().stream()
                .map(p -> checked(p.expr()) instanceof SqlExpr.Case c && known.contains(c.whens().get(0).condition())
                        ? new SqlSelect.Projection(c.whens().get(0).then(), p.alias(), p.out()) : p).toList());
    }

    /** {@code e}, a value under a check that a joined row is there; null for any other. */
    private SqlExpr.@Nullable Case checked(SqlExpr e) {
        return e instanceof SqlExpr.Case c && c.whens().size() == 1
                && (c.otherwise() == null || c.otherwise() instanceof SqlExpr.NullLit)
                && c.whens().get(0).condition() instanceof SqlExpr.Call test && test.fn() == SqlFn.IS_NOT_NULL
                && test.args().get(0) instanceof SqlExpr.Column v && v.table() != null
                && compared.getOrDefault(v.table(), Set.of()).contains(v.name()) ? c : null;
    }

    /** The column {@code checked} checks. */
    private static SqlExpr.Column of(SqlExpr.Case checked) {
        return (SqlExpr.Column) ((SqlExpr.Call) checked.whens().get(0).condition()).args().get(0);
    }

    /** Whether {@code e} is NULL, and raises nothing, where every column of {@code source} is. */
    private static boolean nullWithout(SqlExpr e, @Nullable String source) {
        return switch (e) {
            case SqlExpr.Column c -> c.table() != null && c.table().equals(source);
            case SqlExpr.Group g -> nullWithout(g.inner(), source);
            case SqlExpr.Cast c -> SqlExpr.raisesNothing(c) && nullWithout(c.value(), source);
            case SqlExpr.Call c when strict(c) -> SqlExpr.raisesNothing(c)
                    && c.args().stream().anyMatch(a -> nullWithout(a, source));
            case SqlExpr.Case c -> (c.otherwise() == null || c.otherwise() instanceof SqlExpr.NullLit
                    || nullWithout(c.otherwise(), source)) && c.whens().stream().allMatch(w ->
                            neverTrueWithout(w.condition(), source) || nullWithout(w.then(), source)
                                    && SqlExpr.raisesNothing(w.condition()));
            default -> false;
        };
    }

    /** Whether {@code c} is NULL where any operand is. */
    private static boolean strict(SqlExpr.Call c) {
        return NullGuards.STRICT.contains(c.fn()) || KnownConditions.ORDER.contains(c.fn()) || c.fn() == SqlFn.NOT
                || EqSame.isEquality(c);
    }

    private static boolean neverTrueWithout(SqlExpr condition, @Nullable String source) {
        return nullWithout(condition, source) || condition instanceof SqlExpr.Call there
                && there.fn() == SqlFn.IS_NOT_NULL && nullWithout(there.args().get(0), source);
    }
}
