// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.sql.TypeFact;

import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** Which of a statement's columns hold times read from a column kept to the nanosecond, so that a view keeps them so too.
 *  A database that keeps some times finer than others keeps those in fewer years, and a time's type does not say which it
 *  is: {@link SqlType} has one. */
final class FinestTimes extends SqlRewriter {

    /** The columns that may hold such a time, in a list or a text too, by the table, the alias or the query they are of.
     *  Those a pivot makes, one for each value it meets, are there by the end they share ({@link #holds}). */
    private final Map<String, Set<String>> tables;
    private final Map<String, Set<String>> aliases = new HashMap<>();
    private final Map<SqlQuery, Set<String>> queries = new IdentityHashMap<>();

    private static final Set<SqlType> NO_TIME = Set.of(SqlType.Scalar.BOOLEAN, SqlType.Scalar.DATE, SqlType.Scalar.INTEGER, SqlType.Scalar.BIGINT,
            SqlType.Scalar.HUGEINT, SqlType.Scalar.DOUBLE);

    private FinestTimes(Map<String, Set<String>> tables) {
        this.tables = new HashMap<>(tables);
    }

    /** Those of {@code rows}, by the names it answers them under; {@code tables}: those of each table it reads. */
    static Set<String> of(SqlQuery rows, Map<String, Set<String>> tables) {
        FinestTimes walk = new FinestTimes(tables);
        Set<String> its = walk.those(walk.rewrite(rows));
        return rows.outputs().stream().filter(o -> o.type() == SqlType.Scalar.TIMESTAMP && holds(its, o.name())).map(
                OutputCol::name).collect(Collectors.toSet());
    }

    /** Whether {@code its} has the column {@code name}, by its name or by the end a pivot gave it. */
    private static boolean holds(Set<String> its, String name) {
        int end = name.lastIndexOf(SqlSource.Pivot.SEPARATOR);
        return its.contains(name) || end >= 0 && its.contains(name.substring(end));
    }

    /** Those of {@code table}. */
    static Set<String> of(SqlDdl.CreateTable table) {
        return table.columns().stream().filter(c -> WrittenTimes.kind(c) == SqlDdl.ColumnType.Kind.TIMESTAMP_NS).map(
                SqlDdl.Column::name).collect(Collectors.toSet());
    }

    private Set<String> those(SqlQuery q) {
        return queries.getOrDefault(q, Set.of());
    }

    @Override
    protected SqlWith.Cte cte(SqlWith.Cte c) {
        tables.put(c.name(), those(c.query()));
        return c;
    }

    @Override
    protected SqlSource source(SqlSource s) {
        Set<String> its = switch (s) {
            case SqlSource.Table t -> tables.getOrDefault(t.name(), Set.of());
            case SqlSource.Cte c -> tables.getOrDefault(c.name(), Set.of());
            case SqlSource.Subselect sub -> those(sub.inner());
            case SqlSource.Unpivot up -> those(up.rows());
            case SqlSource.Pivot p -> both(under(p.source()), p.usings().stream().filter(u -> gives(u.agg())).map(u ->
                    SqlSource.Pivot.SEPARATOR + u.alias()).collect(Collectors.toSet()));
            // its two sides have aliases of their own, and the rest read no column a load keeps
            case SqlSource.Join j -> Set.of();
            case SqlSource.Dual d -> Set.of();
            case SqlSource.Held h -> Set.of();
            case SqlSource.Deployed d -> Set.of();
            case SqlSource.SourceUrl u -> Set.of();
            case SqlSource.RawSql r -> Set.of();
            case SqlSource.GridReport g -> Set.of();
            case SqlSource.Catalog c -> Set.of();
            case SqlSource.ListElements le -> gives(le.list()) ? Set.of(le.element().name()) : Set.of();
            case SqlSource.Values v -> IntStream.range(0, v.columns().size()).filter(i -> v.rows().stream().anyMatch(row -> gives(
                    row.get(i)))).mapToObj(v.columns()::get).collect(Collectors.toSet());
        };
        if (!its.isEmpty()) {
            aliases.computeIfAbsent(s.alias(), a -> new HashSet<>()).addAll(its);
        }
        return s;
    }

    /** Those of every table in {@code from}. */
    private Set<String> under(SqlSource from) {
        return from instanceof SqlSource.Join j ? both(under(j.left()), under(j.right())) : from instanceof SqlSource.Dual
                ? Set.of() : aliases.getOrDefault(from.alias(), Set.of());
    }

    /** Those a star gives: of {@code table}, or of every table in {@code from} where it names none. */
    private Set<String> starred(@Nullable String table, SqlSource from) {
        return table == null ? under(from) : aliases.getOrDefault(table, Set.of());
    }

    private static Set<String> both(Set<String> a, Set<String> b) {
        Set<String> all = new HashSet<>(a);
        all.addAll(b);
        return all;
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        Set<String> its = new HashSet<>();
        if (s.projections().isEmpty()) {
            its.addAll(under(s.from()));
        }
        for (SqlSelect.Projection p : s.projections()) {
            if (p.expr() instanceof SqlExpr.Star all) {
                its.addAll(starred(all.table(), s.from()));
            } else if (p.expr() instanceof SqlExpr.StarExcept most) {
                its.addAll(starred(most.table(), s.from()));
            } else {
                String name = p.out() == null ? p.outputName() : p.out().name();
                if (name != null && gives(p.expr())) {
                    its.add(name);
                }
            }
        }
        queries.put(s, its);
        return s;
    }

    @Override
    protected SqlQuery union(SqlUnion u) {
        queries.put(u, u.branches().stream().flatMap(b -> IntStream.range(0, u.outputs().size()).filter(i -> holds(those(b),
                b.outputs().get(i).name())).mapToObj(i -> u.outputs().get(i).name())).collect(Collectors.toSet()));
        return u;
    }

    @Override
    protected SqlQuery with(SqlWith w) {
        queries.put(w, those(w.body()));
        return w;
    }

    /** Whether {@code e}'s value can be a time read from one of those columns. What only chooses the value gives none: a
     *  condition, a group, an order, what an aggregate ranks by; nor does a yes or no, a number, or a day. */
    private boolean gives(SqlExpr e) {
        if (e.type() instanceof TypeFact.Typed t && (NO_TIME.contains(t.type()) || t.type() instanceof SqlType.Decimal)) {
            return false;
        }
        return switch (e) {
            case SqlExpr.Column c -> c.table() != null && holds(aliases.getOrDefault(c.table(), Set.of()), c.name());
            case SqlExpr.Case c -> c.whens().stream().anyMatch(w -> gives(w.then())) || c.otherwise() != null && gives(c.otherwise());
            case SqlExpr.WindowCall w -> w.fn() instanceof SqlAgg.ValueFn v ? v.args().stream().anyMatch(this::gives)
                    : givesFirst(w.fn());
            case SqlAgg.Reducer a -> givesFirst(a);
            case SqlExpr.OrderedListAgg a -> gives(a.value());
            case SqlExpr.JsonArrayAgg a -> gives(a.value());
            case SqlExpr.ReduceCollection a -> gives(a.collection());
            // walked again here, where the tables around it that it may read are known
            case SqlExpr.ScalarSubquery q -> !those(rewrite(q.subquery())).isEmpty();
            default -> e.children().stream().anyMatch(this::gives);
        };
    }

    /** Whether what {@code fn} takes first, the value of every one that has a value, is such a time. */
    private boolean givesFirst(SqlAgg fn) {
        return !fn.args().isEmpty() && gives(fn.args().getFirst());
    }
}
