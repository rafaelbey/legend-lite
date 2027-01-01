// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.AliasPrefix;
import com.legend.sql.Conditions;
import com.legend.sql.Draws;
import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * A VALUE LOOKED UP BY KEY FOR A ROW AROUND IT, read off the subquery that asks for it, {@code (SELECT value FROM rows
 * WHERE kept AND inside = around)}.
 *
 * @param rows  what it looks in
 * @param kept  the conditions on those rows alone
 * @param asks  its conditions that read the row around, in the order they are written: keys, at least one, find its row
 * @param value worked out from the row found, and from the row around it
 */
record Lookup(SqlSource rows, List<SqlExpr> kept, List<Asks> asks, SqlExpr value) {

    /** A condition that reads the row around. */
    sealed interface Asks {
        SqlExpr around();
    }

    /** {@code inside}, of a row looked in, equals {@code around}, of the row around. */
    record Key(SqlExpr inside, SqlFn equality, SqlExpr around) implements Asks {
    }

    /** {@code around}, a condition on the row around alone. */
    record OfTheRow(SqlExpr around) implements Asks {
    }

    /** A select's conditions apart: on its own rows, and with the row around. */
    private record Where(List<SqlExpr> kept, List<Asks> asks) {
        List<Key> keys() {
            return keysOf(asks);
        }
    }

    private static List<Key> keysOf(List<Asks> asks) {
        return asks.stream().filter(Key.class::isInstance).map(Key.class::cast).toList();
    }

    List<Key> keys() {
        return keysOf(asks);
    }

    /** {@code s}'s conditions; null where one compares its rows with the row around other than by a key. */
    private static @Nullable Where where(SqlSelect s) {
        Set<String> inside = OuterReads.aliases(s.from());
        Where at = new Where(new ArrayList<>(), new ArrayList<>());
        for (SqlExpr c : s.where() == null ? List.<SqlExpr>of() : Conditions.conjunctsAsWritten(s.where())) {
            Set<String> read = OuterReads.of(c);
            if (inside.containsAll(read)) {
                at.kept.add(c);
            } else if (Collections.disjoint(inside, read)) {
                at.asks.add(new OfTheRow(c));
            } else if (key(c, inside) instanceof Key key) {
                at.asks.add(key);
            } else {
                return null;
            }
        }
        return at;
    }

    /** {@code q} for a row of {@code around}, by alias; null where it looks nothing up there by key, or what it looks up is
     *  no value of one row. */
    static @Nullable Lookup of(SqlSelect q, Set<String> around) {
        if (q.projections().size() != 1 || Draws.in(new SqlExpr.ScalarSubquery(q))) {
            return null;
        }
        SqlSelect s = opened(q);
        if (!rowByRow(s)) {
            return null;
        }
        Where where = where(s);
        SqlExpr value = s.projections().getFirst().expr();
        Set<String> inside = OuterReads.aliases(s.from());
        if (where == null || where.keys().isEmpty() || !OuterReads.of(s.from()).isEmpty() || unnamed(value, inside)) {
            return null;
        }
        Set<String> read = new HashSet<>(OuterReads.of(value));
        read.removeAll(inside);
        boolean ofItsRow = read.isEmpty() && SqlExpr.raisesNothing(value);
        where.asks.forEach(a -> read.addAll(OuterReads.of(a.around())));
        if (!around.containsAll(read) || s.distinct() && !ofItsRow) {
            return null;
        }
        Lookup l = new Lookup(s.from(), where.kept, where.asks, value);
        return s.distinct() ? l.ofDistinctRows(Stars.sources(s.from()).getFirst().alias() + "__d") : l;
    }

    /** The lookup over its keys and values without their repeats, a level named {@code alias}. */
    private @Nullable Lookup ofDistinctRows(String alias) {
        if (!(value.type() instanceof TypeFact.Typed t)) {
            return null;
        }
        List<SqlSelect.Projection> columns = new ArrayList<>();
        List<Asks> at = ofRows(k -> column(columns, k.inside, (TypeFact.Typed) k.inside.type(), alias));
        SqlExpr one = column(columns, value, t, alias);
        SqlSelect level = SqlSelect.starOf(rows).withWhere(all(kept)).withProjections(columns).withDistinct();
        return new Lookup(new SqlSource.Subselect(level, alias, null), List.of(), at, one);
    }

    /** What it asks, each key's side of the rows as {@code inside} gives it. */
    private List<Asks> ofRows(Function<Key, SqlExpr> inside) {
        return asks.stream().map(a -> a instanceof Key k ? new Key(inside.apply(k), k.equality, k.around) : a).toList();
    }

    private static SqlExpr column(List<SqlSelect.Projection> columns, SqlExpr e, TypeFact.Typed t, String alias) {
        OutputCol out = new OutputCol("c" + columns.size(), t.type(), t.nullable());
        columns.add(new SqlSelect.Projection(e, out.name(), out));
        return SqlExpr.Column.of(alias, out);
    }

    /** The rows a subquery reads, grouped by the keys it asks for: {@code rows}, to be joined where {@code on}, its {@code
     *  value} for the group and, where that is any one row's, the {@code count} of them. */
    record Groups(SqlSource rows, SqlExpr on, SqlExpr value, @Nullable SqlExpr count) {
    }

    /** {@code q}, one value of the rows that meet a key of the row around, for every key, as {@code alias}: an aggregate of
     *  them, or {@code any} one's. Null where it asks for no key, or reads the row around in another way. */
    static @Nullable Groups groups(SqlSelect q, boolean any, String alias) {
        Set<String> inside = OuterReads.aliases(q.from());
        Where where = where(q);
        SqlSelect.Projection value = q.projections().getFirst();
        if (where == null || where.keys().isEmpty() || !OuterReads.of(q.from()).isEmpty() || !q.groupBy().isEmpty()
                || q.having() != null || q.qualify() != null || q.limit() != null || q.offset() != null || q.distinct()
                || !q.orderBy().isEmpty() || q.projections().size() != 1 || unnamed(value.expr(), inside)
                || !inside.containsAll(OuterReads.of(value.expr())) || any && !rowByRow(q)) {
            return null;
        }
        List<SqlSelect.Projection> columns = new ArrayList<>();
        List<SqlExpr> on = new ArrayList<>();
        where.asks.forEach(a -> on.add(a instanceof Key k ? SqlExpr.Call.of(k.equality, grouped(columns, k.inside,
                (TypeFact.Typed) k.inside.type(), alias), k.around) : a.around()));
        SqlExpr one = grouped(columns, any ? new SqlAgg.Reducer(SqlAgg.Fn.ANY_VALUE, List.of(value.expr()), false, List.of())
                : value.expr(), value.expr().type() instanceof TypeFact.Typed t ? t : new TypeFact.Typed(SqlType.Scalar.JSON),
                alias);
        SqlExpr count = !any ? null : grouped(columns, new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(), false, List.of()),
                new TypeFact.Typed(SqlType.Scalar.BIGINT), alias);
        SqlSelect groups = SqlSelect.starOf(q.from()).withWhere(all(where.kept)).withGroupBy(where.keys().stream().map(
                Key::inside).toList()).withProjections(columns);
        return new Groups(new SqlSource.Subselect(groups, alias, null), Objects.requireNonNull(all(on)), one, count);
    }

    private static SqlExpr grouped(List<SqlSelect.Projection> columns, SqlExpr e, TypeFact.Typed t, String alias) {
        OutputCol out = new OutputCol("c" + columns.size(), t.type(), true);
        columns.add(new SqlSelect.Projection(e, out.name(), out));
        return SqlExpr.Column.of(alias, out);
    }

    // ── two of the same rows ──

    /** The place of each of the rows' sources, by its name: two lookups of the same rows have the same places. */
    Map<String, String> places() {
        Map<String, String> places = new LinkedHashMap<>();
        new SqlRewriter() {
            @Override
            protected SqlSource source(SqlSource s) {
                if (!(s instanceof SqlSource.Join) && !(s instanceof SqlSource.Dual)) {
                    places.putIfAbsent(s.alias(), "#" + places.size());
                }
                return s;
            }
        }.rewrite(withValue(new SqlExpr.NullLit()).asSelect());
        return places;
    }

    /** The lookup, each of its rows' sources by the name {@code names} gives it. */
    Lookup renamed(Map<String, String> names) {
        SqlSelect at = (SqlSelect) AliasPrefix.renamed(asSelect(), a -> names.getOrDefault(a, a));
        Iterator<SqlExpr> inside = at.groupBy().iterator();
        return new Lookup(at.from(), at.where() == null ? List.of() : Conditions.conjunctsAsWritten(at.where()),
                ofRows(k -> inside.next()), at.projections().getFirst().expr());
    }

    Lookup withValue(SqlExpr of) {
        return new Lookup(rows, kept, asks, of);
    }

    /** The lookup, one condition less. */
    Lookup without(Asks one) {
        return new Lookup(rows, kept, asks.stream().filter(a -> a != one).toList(), value);
    }

    /** The value over the rows by their keys. */
    SqlSelect asSelect() {
        return SqlSelect.starOf(rows).withWhere(all(kept)).withGroupBy(keys().stream().map(Key::inside).toList())
                .withProjections(List.of(new SqlSelect.Projection(value, null, null)));
    }

    /** {@code c} as a key, where it compares values of one type, or whole numbers. Of two types, two values of the rows may
     *  equal one of the row around, which would come back once for each. */
    private static @Nullable Key key(SqlExpr c, Set<String> inside) {
        if (!(Conditions.ungrouped(c) instanceof SqlExpr.Call eq)
                || eq.fn() != SqlFn.EQUAL && eq.fn() != SqlFn.NULL_SAFE_EQUAL) {
            return null;
        }
        SqlExpr a = eq.args().get(0);
        SqlExpr b = eq.args().get(1);
        Set<String> ofA = OuterReads.of(a);
        Set<String> ofB = OuterReads.of(b);
        boolean first = inside.containsAll(ofA) && Collections.disjoint(inside, ofB);
        if (!first && !(inside.containsAll(ofB) && Collections.disjoint(inside, ofA))
                || OuterJoinResidualsAsMatches.hasSubquery(first ? a : b) || !ofOneType(a, b)) {
            return null;
        }
        return first ? new Key(a, eq.fn(), b) : new Key(b, eq.fn(), a);
    }

    private static boolean ofOneType(SqlExpr a, SqlExpr b) {
        return a.type() instanceof TypeFact.Typed x && b.type() instanceof TypeFact.Typed y
                && (x.type().equals(y.type()) && plain(x.type()) || whole(x.type()) && whole(y.type()));
    }

    private static boolean plain(SqlType t) {
        return t instanceof SqlType.Decimal || t instanceof SqlType.Scalar && t != SqlType.Scalar.JSON;
    }

    private static boolean whole(SqlType t) {
        return t == SqlType.Scalar.INTEGER || t == SqlType.Scalar.BIGINT || t == SqlType.Scalar.HUGEINT;
    }

    /** Whether {@code s} answers a row for each of its rows, apart from what a DISTINCT drops. */
    private static boolean rowByRow(SqlSelect s) {
        return s.groupBy().isEmpty() && s.having() == null && s.qualify() == null && s.limit() == null
                && s.offset() == null && s.projections().stream().noneMatch(p -> SelectMerge.levelled(p.expr()));
    }

    // ── the levels below ──

    /** {@code q} without the levels below it that only work out columns, and the keys compared in one it must keep
     *  compared in its own terms. */
    private static SqlSelect opened(SqlSelect q) {
        SqlSelect s = overItsLevel(q);
        if (!(first(s.from()) instanceof SqlSource.Subselect level) || !(level.inner() instanceof SqlSelect in)
                || !rowByRow(s) || s.projections().isEmpty()) {
            return s;
        }
        SqlSelect below = opened(in);
        if (!rowByRow(below)) {
            return s;
        }
        SqlSelect open = below.distinct() || s.from() != level ? null : withoutLevel(s, level.alias(), below);
        return open != null ? open : keysLifted(s, level, below);
    }

    /** {@code q} over a level of its own, where what it keeps of its groups or of its windows' rows reads the row
     *  around. */
    private static SqlSelect overItsLevel(SqlSelect q) {
        SqlExpr kept = q.having() != null ? q.having() : q.qualify();
        return kept != null && !OuterReads.aliases(q.from()).containsAll(OuterReads.of(kept))
                && OverItsLevel.of(q, Stars.sources(q.from()).getFirst().alias() + "__g") instanceof SqlSelect over ? over : q;
    }

    /** The first source of {@code from}, where a condition on it may stand above the joins; null where one of them fills
     *  its rows up. */
    private static @Nullable SqlSource first(SqlSource from) {
        if (!(from instanceof SqlSource.Join j)) {
            return from;
        }
        return switch (j.kind()) {
            case LEFT, INNER, CROSS -> first(j.left());
            default -> null;
        };
    }

    private static SqlSource withFirst(SqlSource from, SqlSource first) {
        return from instanceof SqlSource.Join j ? new SqlSource.Join(withFirst(j.left(), first), j.right(), j.kind(), j.on())
                : first;
    }

    /** {@code q} over what {@code below}, its level {@code alias}, is over; null where that would work a column out twice, or
     *  one that may fail before a condition that keeps it from failing. */
    private static @Nullable SqlSelect withoutLevel(SqlSelect q, String alias, SqlSelect below) {
        Map<String, SqlExpr> columns = columns(below);
        Map<String, Integer> times = new HashMap<>();
        boolean[] open = {true};
        SqlRewriter written = new SqlRewriter() {
            @Override
            protected SqlExpr expr(SqlExpr e) {
                if (!(e instanceof SqlExpr.Column c) || !alias.equals(c.table())) {
                    open[0] &= !(e instanceof SqlExpr.Star s && (s.table() == null || s.table().equals(alias)))
                            && !(e instanceof SqlExpr.StarExcept x && (x.table() == null || x.table().equals(alias)));
                    return e;
                }
                SqlExpr of = columns.get(c.name());
                open[0] &= of != null && (times.merge(c.name(), 1, Integer::sum) == 1 || of instanceof SqlExpr.Column
                        || constant(of));
                return of == null ? e : of;
            }
        };
        // (each by its name: a bare column has none but its own, which goes when what it stands for is written there)
        SqlSelect named = q.withProjections(q.projections().stream().map(p -> new SqlSelect.Projection(p.expr(),
                p.outputName(), p.out())).toList());
        SqlSelect at = (SqlSelect) written.rewrite(named.withFrom(new SqlSource.Dual()).withOrderBy(List.of()));
        Set<String> filtered = new HashSet<>();
        if (q.where() != null) {
            reads(q.where(), alias, filtered);
        }
        if (!open[0] || !filtered.stream().map(columns::get).allMatch(e -> e != null && SqlExpr.raisesNothing(e))) {
            return null;
        }
        List<SqlExpr> where = new ArrayList<>();
        if (below.where() != null) {
            where.add(below.where());
        }
        if (at.where() != null) {
            where.add(at.where());
        }
        return at.withFrom(below.from()).withWhere(all(where));
    }

    /** {@code q} with the keys that {@code below}, its level, compares with the row around compared by {@code q}, each a
     *  column of the level: for one value of a key a DISTINCT keeps the same rows. {@code q} itself where it reads the row
     *  around in another way, or does not. */
    private static SqlSelect keysLifted(SqlSelect q, SqlSource.Subselect level, SqlSelect below) {
        Where where = where(below);
        Set<String> inside = OuterReads.aliases(below.from());
        if (where == null || where.keys().isEmpty()
                || !below.projections().stream().allMatch(p -> inside.containsAll(OuterReads.of(p.expr())))) {
            return q;
        }
        List<SqlSelect.Projection> columns = new ArrayList<>(below.projections().isEmpty()
                ? List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null)) : below.projections());
        List<SqlExpr> above = new ArrayList<>();
        for (Asks a : where.asks) {
            if (a instanceof Key k) {
                TypeFact.Typed t = (TypeFact.Typed) k.inside.type();
                OutputCol column = new OutputCol("__k" + columns.size(), t.type(), t.nullable());
                columns.add(new SqlSelect.Projection(k.inside, column.name(), column));
                above.add(SqlExpr.Call.of(k.equality, SqlExpr.Column.of(level.alias(), column), k.around));
            } else {
                above.add(a.around());
            }
        }
        if (q.where() != null) {
            above.add(q.where());
        }
        return q.withFrom(withFirst(q.from(), new SqlSource.Subselect(below.withProjections(columns)
                .withWhere(all(where.kept)).withOrderBy(List.of()), level.alias(), level.frameName()))).withWhere(all(above));
    }

    /** What each column of {@code s} is worked out as, by name: none for a name two of them have. */
    private static Map<String, SqlExpr> columns(SqlSelect s) {
        Map<String, SqlExpr> columns = new HashMap<>();
        Set<String> twice = new HashSet<>();
        for (SqlSelect.Projection p : Stars.spelled(s)) {
            if (p.outputName() instanceof String name && columns.put(name, p.expr()) != null) {
                twice.add(name);
            }
        }
        twice.forEach(columns::remove);
        return columns;
    }

    /** Whether {@code e} is one value whatever the row. */
    private static boolean constant(SqlExpr e) {
        return OuterReads.of(e).isEmpty() && !OuterJoinResidualsAsMatches.hasSubquery(e);
    }

    private static void reads(SqlExpr e, String alias, Set<String> into) {
        new SqlRewriter() {
            @Override
            protected SqlExpr expr(SqlExpr x) {
                if (x instanceof SqlExpr.Column c && alias.equals(c.table())) {
                    into.add(c.name());
                }
                return x;
            }
        }.rewrite(SqlSelect.starOf(new SqlSource.Dual()).withWhere(e));
    }

    /** Whether {@code e} reads a row of {@code inside} other than by its columns, or gives the name of one to another. */
    private static boolean unnamed(SqlExpr e, Set<String> inside) {
        boolean[] found = {false};
        new SqlRewriter() {
            @Override
            protected SqlExpr expr(SqlExpr x) {
                found[0] |= switch (x) {
                    case SqlExpr.Star s -> s.table() == null || inside.contains(s.table());
                    case SqlExpr.StarExcept s -> s.table() == null || inside.contains(s.table());
                    case SqlExpr.RowOrder r -> true;
                    default -> false;
                };
                return x;
            }

            @Override
            protected SqlSource source(SqlSource s) {
                found[0] |= !Collections.disjoint(inside, OuterReads.aliases(s));
                return s;
            }
        }.rewrite(SqlSelect.starOf(new SqlSource.Dual()).withWhere(e));
        return found[0];
    }

    /** The conjunction of {@code parts}, or none. */
    static @Nullable SqlExpr all(List<SqlExpr> parts) {
        return parts.isEmpty() ? null : Conditions.allOf(parts.toArray(SqlExpr[]::new));
    }
}
