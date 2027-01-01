// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A KEY THAT TAKES A VALUE THE RUN HANDS OVER, WRITTEN ONCE, for a database whose driver hands a value over at each place
 * that the statement writes it: of two copies of an expression that takes one it says that they differ, so what a select
 * shows is not what it groups by, or sorts its distinct rows by, and the statement is refused. So a grouping reads such a
 * key, and whatever else it reads of its rows, from a select below:
 *
 * <pre>
 *   SELECT t.v + ? AS k, SUM(t.x) AS s FROM t GROUP BY t.v + ?
 *
 *   SELECT g.c0 AS k, SUM(g.c1) AS s FROM (SELECT t.v + ? AS c0, t.x AS c1 FROM t) AS g GROUP BY g.c0
 * </pre>
 *
 * Distinct rows are sorted by the name of what they show; from a select above them where another of their names differs from it
 * only in case, which a database may take for it.
 */
final class KeysWrittenOnce extends SqlRewriter {

    /** The levels put in so far: each has a name of its own. */
    private final int[] levels = {0};

    @Override
    protected SqlQuery select(SqlSelect s) {
        SqlSelect at = s.groupBy().stream().anyMatch(KeysWrittenOnce::takesAValue) ? overItsKeys(s) : s;
        if (!at.distinct() || at.orderBy().stream().noneMatch(k -> takesAValue(k.expr()))) {
            return at;
        }
        return NamesApart.apart(at.outputs().stream().map(OutputCol::name).toList()).isEmpty()
                ? at.withOrderBy(at.orderBy().stream().map(k -> byName(at, k)).toList()) : overItsRows(AnsiSqlRenderer.labeledSelect(at));
    }

    private SqlSelect overItsRows(SqlSelect s) {
        String alias = "__k" + levels[0]++;
        Map<SqlExpr, SqlSelect.Projection> columns = new LinkedHashMap<>();
        List<SqlSelect.Projection> shown = s.projections().stream().map(p -> new SqlSelect.Projection(column(alias, columns, p.expr()),
                p.outputName(), p.out())).toList();
        SqlSelect rows = s.withProjections(List.copyOf(columns.values())).withOrderBy(List.of()).withLimit(null).withOffset(null);
        return SqlSelect.starOf(new SqlSource.Subselect(rows, alias, null)).withProjections(shown).withOrderBy(s.orderBy().stream()
                .map(k -> new SqlSelect.SortKey(column(alias, columns, k.expr()), k.ascending(), k.nullOrder(), k.outputName())).toList())
                .withLimit(s.limit()).withOffset(s.offset());
    }

    private SqlSelect overItsKeys(SqlSelect s) {
        String alias = "__k" + levels[0]++;
        Set<String> rows = OuterReads.aliases(s.from());
        Map<SqlExpr, SqlSelect.Projection> columns = new LinkedHashMap<>();
        SqlQuery terms = s.withFrom(new SqlSource.Dual()).withWhere(null).withProjections(s.projections().stream()
                .map(p -> new SqlSelect.Projection(p.expr(), p.outputName(), p.out())).toList());
        // of two keys, one inside the other, the outer one first
        for (SqlExpr key : s.groupBy().stream().filter(KeysWrittenOnce::takesAValue)
                .sorted(Comparator.comparingInt((SqlExpr k) -> parts(k).size()).reversed()).toList()) {
            terms = new LookupsAsJoins.Each(e -> e.equals(key) ? column(alias, columns, e) : e).rewrite(terms);
        }
        terms = new LookupsAsJoins.Each(e -> e instanceof SqlExpr.Column c && c.table() != null && rows.contains(c.table())
                ? column(alias, columns, e) : e).rewrite(terms);
        SqlSelect level = SqlSelect.starOf(s.from()).withWhere(s.where()).withProjections(List.copyOf(columns.values()));
        return ((SqlSelect) terms).withFrom(new SqlSource.Subselect(level, alias, null));
    }

    /** {@code e} as the level {@code alias} shows it: a column is the same one whatever is known of its type. */
    private static SqlExpr column(String alias, Map<SqlExpr, SqlSelect.Projection> columns, SqlExpr e) {
        SqlExpr named = e instanceof SqlExpr.Column c ? SqlExpr.Column.derived(c.table(), c.name()) : e;
        SqlSelect.Projection p = columns.computeIfAbsent(named, x -> new SqlSelect.Projection(e, "c" + columns.size(),
                e.type() instanceof TypeFact.Typed t ? new OutputCol("c" + columns.size(), t.type(), t.nullable()) : null));
        return SqlExpr.Column.derived(alias, Objects.requireNonNull(p.outputName())).readAs(e.type());
    }

    /** {@code k} by the name of the column of {@code s} that shows it. */
    private static SqlSelect.SortKey byName(SqlSelect s, SqlSelect.SortKey k) {
        for (SqlSelect.Projection p : s.projections()) {
            if (takesAValue(k.expr()) && k.expr().equals(p.expr()) && p.outputName() instanceof String name) {
                return new SqlSelect.SortKey(SqlExpr.Column.derived(null, name).readAs(k.expr().type()), k.ascending(),
                        k.nullOrder(), k.outputName());
            }
        }
        return k;
    }

    private static boolean takesAValue(SqlExpr e) {
        return parts(e).stream().anyMatch(SqlExpr.PlanParam.class::isInstance);
    }

    /** {@code e} and every expression in it. */
    private static List<SqlExpr> parts(SqlExpr e) {
        List<SqlExpr> parts = new ArrayList<>();
        new LookupsAsJoins.Each(x -> {
            parts.add(x);
            return x;
        }).of(e);
        return parts;
    }
}
