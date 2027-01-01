// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.AliasPrefix;
import com.legend.sql.Conditions;
import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * VALUES LOOKED UP BY KEY, read from a join. Snowflake and Databricks answer a subquery that reads the row around it only
 * where an aggregate makes it one row ("Unsupported subquery type cannot be evaluated"; "Correlated scalar subqueries must
 * be aggregated to return at most one row"). So a select joins the rows it looks values up in, grouped by the key, once for
 * all the values it reads of them:
 *
 * <pre>
 *   SELECT (SELECT r.rate FROM rates AS r WHERE r.ccy = t.ccy) FROM trades AS t
 *
 *   SELECT CASE WHEN l.n &gt; 1 AND l.k = t.ccy THEN error ELSE l.rate END FROM trades AS t
 *     LEFT JOIN (SELECT r.ccy AS k, COUNT(*) AS n, ANY_VALUE(r.rate) AS rate FROM rates AS r GROUP BY r.ccy) AS l
 *     ON l.k = t.ccy
 * </pre>
 *
 * The join never fails for what it finds: it has keys that no row asks for. What may fail is worked out for the row that
 * asks, and that a key has several rows is an error there. The row's key beside the count holds it there: without it
 * Snowflake may work the value out before it has the row, and raise for a key no row has. A condition on the rows looked in
 * is asked of them all.
 *
 * <p>Where a key is looked up itself, the rows that meet the conditions before it are counted in a join of their own: that
 * the key has several rows is an error only where there is a row to compare it with.
 *
 * <p>A lookup that is no {@link Lookup} is left as it is, and refused as before.
 */
final class LookupsAsJoins extends SqlRewriter {

    /** The names of the levels made for the statement so far. */
    private final List<String> made = new ArrayList<>();

    @Override
    protected SqlQuery select(SqlSelect s) {
        SqlSelect overGroups = overItsGroups(s);
        return overGroups != null ? overGroups : new Terms(s).of(s);
    }

    private String named(String kind) {
        made.add(kind + made.size());
        return made.getLast();
    }

    /** A select's terms, the values they look up read from joins. */
    private final class Terms extends SqlRewriter {

        /** The select's own sources, by alias. */
        private final Set<String> sources;

        /** What a lookup may read around it: the sources, and the values looked up for it. */
        private final Set<String> around;

        private final Map<Lookup, Joined> joins = new LinkedHashMap<>();

        /** Each value looked up, by the column of {@link #FOUND} that stands for it until every join is made. */
        private final Map<SqlExpr, Found> found = new HashMap<>();

        Terms(SqlSelect s) {
            sources = OuterReads.aliases(s.from());
            around = new HashSet<>(sources);
            around.add(FOUND);
        }

        /** {@code s} itself where it looks nothing up. */
        SqlSelect of(SqlSelect s) {
            SqlSelect at = terms(s, OverItsLevel.groups(s) ? this::ofItsRows : this::rewriteExpr, this::rewriteExpr);
            if (joins.isEmpty()) {
                return s;
            }
            SqlSource from = s.from();
            for (Joined j : joins.values()) {
                from = new SqlSource.Join(from, j.source(), SqlSource.Join.Kind.LEFT, j.on.isEmpty() ? TRUE : all(conditions(j)));
            }
            return terms(starred(at), this::checked, this::checked).withFrom(from);
        }

        /** {@code e}, a term of a select's groups: what it looks up for the rows they group is in its aggregates. */
        private SqlExpr ofItsRows(SqlExpr e) {
            return OverItsLevel.aggregate(e) ? rewriteExpr(e) : e.mapChildren(this::ofItsRows);
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            if (!(e instanceof SqlExpr.ScalarSubquery one) || !(one.type() instanceof TypeFact.Typed t)
                    || !(one.subquery() instanceof SqlSelect q) || !(Lookup.of(q, around) instanceof Lookup l)) {
                return e;
            }
            Map<String, String> places = l.places();
            Lookup at = l.renamed(places);
            Joined j = join(at.withValue(new SqlExpr.NullLit()), places);
            SqlExpr stands = SqlExpr.Column.of(FOUND, new OutputCol("" + found.size(), t.type(), true));
            found.put(stands, new Found(j, j.read(at.value())));
            return stands;
        }

        /** The join of {@code rows}; before it, where a condition is looked up itself, the one of the rows without the last
         *  such condition. */
        private Joined join(Lookup rows, Map<String, String> places) {
            Joined j = joins.get(rows);
            if (j == null) {
                Lookup.Asks last = rows.asks().stream().filter(a -> looksUp(a.around())).reduce((a, b) -> b).orElse(null);
                Joined before = last == null ? null : join(rows.without(last), places);
                j = new Joined(named("__l"), rows, places, before, last);
                joins.put(rows, j);
            }
            return j;
        }

        private boolean looksUp(SqlExpr e) {
            return OuterReads.of(e).contains(FOUND);
        }

        /** {@code e}, each value in it as the row that asks reads it: an error where its key has several rows. */
        private SqlExpr checked(SqlExpr e) {
            return written(e, f -> {
                Set<SqlExpr.Case.When> errors = new LinkedHashSet<>();
                errors(f.join, List.of(), errors);
                return ofOneRow(f, checked(tied(f)), errors);
            });
        }

        /** The errors of the values {@code e} reads, for a row that {@code asks}. One in a branch of a CASE is asked for by
         *  the rows that take it. */
        private void errors(SqlExpr e, List<SqlExpr> asks, Set<SqlExpr.Case.When> to) {
            switch (e) {
                case SqlExpr.Case c -> {
                    List<SqlExpr> at = asks;
                    List<SqlExpr.Case.When> before = new ArrayList<>();
                    for (SqlExpr.Case.When w : c.whens()) {
                        errors(w.condition(), at, to);
                        SqlExpr condition = unchecked(w.condition());
                        errors(w.then(), both(at, List.of(condition)), to);
                        if (!ofSeveralRows(w.then())) {
                            before.add(new SqlExpr.Case.When(condition, new SqlExpr.BoolLit(false)));
                            at = both(asks, List.of(new SqlExpr.Case(List.copyOf(before), TRUE, SqlExpr.Reason.RAISE)));
                        }
                    }
                    if (c.otherwise() != null) {
                        errors(c.otherwise(), at, to);
                    }
                }
                case SqlExpr.Call c when ofSeveralRows(c) -> to.add(new SqlExpr.Case.When(all(asks), c));
                case SqlExpr.Call c -> c.args().forEach(a -> errors(a, asks, to));
                case SqlExpr.Cast c -> errors(c.value(), asks, to);
                case SqlExpr.Group g -> errors(g.inner(), asks, to);
                default -> written(e, f -> {
                    errors(f.join, asks, to);
                    errors(tied(f), both(asks, List.of(oneRow(f.join))), to);
                    return f.value;
                });
            }
        }

        /** The error of a key with several rows in {@code j}, after those of what its key is looked up by. */
        private void errors(Joined j, List<SqlExpr> asks, Set<SqlExpr.Case.When> to) {
            List<SqlExpr> here = both(asks, ofTheRowAlone(j));
            errorsBefore(j, here, to);
            to.add(new SqlExpr.Case.When(all(both(both(List.of(SqlExpr.Call.of(SqlFn.GREATER, j.count, ONE)), held(j)), here)),
                    SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.SIZE_NOT_MULTIPLICITY,
                            List.of(new SqlExpr.StringLit("[1]"), j.count)))));
        }

        /** The errors of what {@code j}'s row is found by, each asked for where a row meets the conditions before it. */
        private void errorsBefore(Joined j, List<SqlExpr> asks, Set<SqlExpr.Case.When> to) {
            if (j.before != null && j.last != null) {
                errorsBefore(j.before, asks, to);
                errors(j.last.around(), both(asks, List.of(SqlExpr.Call.of(SqlFn.GREATER, j.before.count, new SqlExpr.IntLit(0)))), to);
            }
        }

        /** What holds {@code j}'s row to the row that asks, true of any it is joined to: its conditions; and where they read
         *  joins alone, that each of those has no row or meets its own. */
        private List<SqlExpr> held(Joined j) {
            List<SqlExpr> own = conditions(j);
            if (own.stream().anyMatch(c -> !Collections.disjoint(sources, OuterReads.of(c)))) {
                return own;
            }
            List<SqlExpr> read = new ArrayList<>();
            j.on.forEach(c -> written(c, f -> {
                read.add(SqlExpr.Call.of(SqlFn.OR, SqlExpr.Call.of(SqlFn.IS_NULL, f.join.count), all(held(f.join))));
                return f.value;
            }));
            return both(own, read);
        }

        /** The conditions of {@code j} on the row alone: where one fails it looks nothing up, its keys neither. */
        private List<SqlExpr> ofTheRowAlone(Joined j) {
            return j.rows.asks().stream().filter(a -> a instanceof Lookup.OfTheRow && !looksUp(a.around()))
                    .map(Lookup.Asks::around).toList();
        }

        private List<SqlExpr> conditions(Joined j) {
            return j.on.stream().map(this::unchecked).toList();
        }

        /** {@code e}, a part of a join's condition: a value in it never fails, and one of several rows is any of them, for the
         *  row that asks has its error by then. */
        private SqlExpr unchecked(SqlExpr e) {
            return written(e, f -> {
                SqlExpr value = unchecked(errorsAs(f.value, w -> null));
                return f.join.holds(value) ? value : ofOneRow(f, value, Set.of());
            });
        }

        /** {@code f}'s value, the errors of the lookups inside its row held to the row that asks as its own is. */
        private SqlExpr tied(Found f) {
            return errorsAs(f.value, w -> new SqlExpr.Case.When(all(both(List.of(w.condition()), held(f.join))), w.then()));
        }

        /** {@code value}, {@code f}'s, after its {@code errors}: where the key has no row, a column of the join is empty by
         *  itself. */
        private static SqlExpr ofOneRow(Found f, SqlExpr value, Set<SqlExpr.Case.When> errors) {
            List<SqlExpr.Case.When> whens = new ArrayList<>(errors);
            if (f.join.holds(value)) {
                return new SqlExpr.Case(whens, value, SqlExpr.Reason.RAISE);
            }
            whens.add(new SqlExpr.Case.When(oneRow(f.join), value));
            return new SqlExpr.Case(whens, null, SqlExpr.Reason.RAISE);
        }

        private static SqlExpr oneRow(Joined j) {
            return SqlExpr.Call.of(SqlFn.LESS_EQUAL, j.count, ONE);
        }

        private SqlExpr written(SqlExpr e, Function<Found, SqlExpr> as) {
            return new Each(x -> found.get(x) instanceof Found f ? as.apply(f) : x).of(e);
        }
    }

    /** {@code e}, each error of a lookup in it as {@code as} gives it, or without it. */
    private static SqlExpr errorsAs(SqlExpr e, Function<SqlExpr.Case.When, SqlExpr.Case.@Nullable When> as) {
        return new Each(x -> {
            if (!(x instanceof SqlExpr.Case c) || c.whens().stream().noneMatch(w -> ofSeveralRows(w.then()))) {
                return x;
            }
            List<SqlExpr.Case.When> whens = c.whens().stream().map(w -> ofSeveralRows(w.then()) ? as.apply(w) : w)
                    .filter(Objects::nonNull).toList();
            return !whens.isEmpty() ? new SqlExpr.Case(whens, c.otherwise(), c.reason())
                    : c.otherwise() != null ? c.otherwise() : new SqlExpr.NullLit();
        }).of(e);
    }

    private static boolean ofSeveralRows(SqlExpr e) {
        return e instanceof SqlExpr.Call c && c.fn() == SqlFn.ERROR && c.args().getFirst() instanceof SqlExpr.RaiseText t
                && t.kind() == RaiseKind.SIZE_NOT_MULTIPLICITY;
    }

    /** A value looked up: what it is of the columns of {@code join}. */
    private record Found(Joined join, SqlExpr value) {
    }

    private static final SqlExpr ONE = new SqlExpr.IntLit(1);

    private static final SqlExpr TRUE = new SqlExpr.BoolLit(true);

    /** The alias of the values looked up, no source's. */
    private static final String FOUND = "?";

    /** The rows some lookups look in, grouped by their keys: a count of them, and any one's columns. */
    private static final class Joined {

        final String alias;
        final SqlExpr count;
        final List<SqlExpr> on = new ArrayList<>();

        private final Lookup rows;

        /** The rows that meet the conditions but {@code last}, the last one looked up itself; null where none is. */
        final @Nullable Joined before;
        final Lookup.@Nullable Asks last;

        /** The first lookup's names for the rows' sources, by their places. */
        private final Map<String, String> names = new HashMap<>();
        private final Map<SqlExpr, SqlExpr> read = new HashMap<>();
        private final List<SqlSelect.Projection> columns = new ArrayList<>();
        private final Set<String> taken = new HashSet<>();

        Joined(String alias, Lookup rows, Map<String, String> places, @Nullable Joined before, Lookup.@Nullable Asks last) {
            this.alias = alias;
            this.rows = rows;
            this.before = before;
            this.last = last;
            places.forEach((name, place) -> names.put(place, name));
            for (Lookup.Asks a : rows.asks()) {
                if (a instanceof Lookup.Key k) {
                    read.putIfAbsent(k.inside(), column("k", k.inside(), k.inside().type()));
                    on.add(SqlExpr.Call.of(k.equality(), read.get(k.inside()), k.around()));
                } else {
                    on.add(a.around());
                }
            }
            count = column("n", aggregate(SqlAgg.Fn.COUNT, List.of()), new TypeFact.Typed(SqlType.Scalar.BIGINT));
        }

        /** {@code value}, of a lookup of these rows, by the join's columns. */
        SqlExpr read(SqlExpr value) {
            Set<String> inside = OuterReads.aliases(rows.rows());
            return new Each(e -> e instanceof SqlExpr.Column c && c.table() != null && inside.contains(c.table())
                    ? read.computeIfAbsent(c, x -> column(c.name(), aggregate(SqlAgg.Fn.ANY_VALUE, List.of(c)), c.type()))
                    : e).of(value);
        }

        private SqlExpr column(String name, SqlExpr e, TypeFact type) {
            String own = name;
            for (int i = 1; !taken.add(LevelReads.key(own)); i++) {
                own = name + i;
            }
            OutputCol out = type instanceof TypeFact.Typed t ? new OutputCol(own, t.type(), true) : null;
            columns.add(new SqlSelect.Projection(e, own, out));
            return out == null ? SqlExpr.Column.derived(alias, own) : SqlExpr.Column.of(alias, out);
        }

        private static SqlExpr aggregate(SqlAgg.Fn fn, List<SqlExpr> of) {
            return new SqlAgg.Reducer(fn, of, false, List.of());
        }

        /** Whether {@code value} is a column of the join. */
        boolean holds(SqlExpr value) {
            return value instanceof SqlExpr.Column c && alias.equals(c.table());
        }

        SqlSource source() {
            return new SqlSource.Subselect(AliasPrefix.renamed(rows.asSelect().withProjections(columns),
                    place -> names.getOrDefault(place, place)), alias, null);
        }
    }

    // ── a select that groups ──

    /** {@code s} as a select over its groups, what a term of theirs looks up joined to them, not to the rows they group.
     *  Null where none looks anything up. */
    private @Nullable SqlSelect overItsGroups(SqlSelect s) {
        List<SqlExpr> above = new ArrayList<>(s.projections().stream().map(SqlSelect.Projection::expr).toList());
        if (s.having() != null) {
            above.add(s.having());
        }
        s.orderBy().forEach(k -> above.add(k.expr()));
        if (!OverItsLevel.groups(s) || above.stream().noneMatch(LookupsAsJoins::asksAbove)
                || !(OverItsLevel.of(s, named("__g")) instanceof SqlSelect at)
                || !(at.from() instanceof SqlSource.Subselect level) || !(level.inner() instanceof SqlSelect groups)) {
            return null;
        }
        SqlSelect below = new Terms(groups).of(groups);
        SqlSelect over = at.withFrom(new SqlSource.Subselect(below, level.alias(), null));
        SqlSelect read = new Terms(over).of(over);
        return read != over || below != groups ? read : null;
    }

    /** Whether {@code e}, a term of a select's groups, has a subquery outside its aggregates. */
    private static boolean asksAbove(SqlExpr e) {
        return !OverItsLevel.aggregate(e) && (e instanceof SqlExpr.ScalarSubquery || e.children().stream().anyMatch(LookupsAsJoins::asksAbove));
    }

    // ── a select's terms ──

    /** {@code s}, its terms each as {@code of} gives them, and what its rows are kept and grouped by as {@code ofRows} does. */
    static SqlSelect terms(SqlSelect s, UnaryOperator<SqlExpr> of, UnaryOperator<SqlExpr> ofRows) {
        return new SqlSelect(
                s.projections().stream().map(p -> new SqlSelect.Projection(of.apply(p.expr()), p.alias(), p.out())).toList(),
                s.distinct(), s.from(), s.where() == null ? null : ofRows.apply(s.where()),
                s.groupBy().stream().map(ofRows).toList(), s.having() == null ? null : of.apply(s.having()),
                s.qualify() == null ? null : of.apply(s.qualify()),
                s.orderBy().stream().map(k -> new SqlSelect.SortKey(of.apply(k.expr()), k.ascending(), k.nullOrder(),
                        k.outputName())).toList(), s.limit(), s.offset(), s.outputs());
    }

    /** {@code s}, a star over all its sources one over each: beside them come the joins, whose columns are not its. */
    private static SqlSelect starred(SqlSelect s) {
        List<SqlSource> sources = Stars.sources(s.from());
        List<SqlSelect.Projection> ps = new ArrayList<>();
        for (SqlSelect.Projection p : s.projections().isEmpty()
                ? List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null)) : s.projections()) {
            if (p.expr() instanceof SqlExpr.Star star && star.table() == null) {
                sources.forEach(src -> ps.add(new SqlSelect.Projection(new SqlExpr.Star(src.alias()), null, null)));
            } else if (p.expr() instanceof SqlExpr.StarExcept star && star.table() == null) {
                ps.addAll(Stars.columns(sources, null, star.except(), e -> e));
            } else {
                ps.add(p);
            }
        }
        return s.withProjections(ps);
    }

    private static SqlExpr all(List<SqlExpr> parts) {
        return Conditions.allOf(parts.toArray(SqlExpr[]::new));
    }

    /** {@code a} and then {@code b}, each once. */
    private static List<SqlExpr> both(List<SqlExpr> a, List<SqlExpr> b) {
        Set<SqlExpr> all = new LinkedHashSet<>(a);
        all.addAll(b);
        return List.copyOf(all);
    }

    /** Each expression as {@code as} gives it, from the innermost out. */
    static final class Each extends SqlRewriter {
        private final UnaryOperator<SqlExpr> as;

        Each(UnaryOperator<SqlExpr> as) {
            this.as = as;
        }

        SqlExpr of(SqlExpr e) {
            return rewriteExpr(e);
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            return as.apply(e);
        }
    }
}
