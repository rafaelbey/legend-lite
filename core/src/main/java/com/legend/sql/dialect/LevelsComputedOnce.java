// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.Conditions;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * LEVELS COMPUTED ONCE, for a database that, as it compiles, writes a subquery's columns into every place that reads
 * them, level after level (Snowflake). It writes none through an UNPIVOT, so a level is kept apart by a constant beside
 * its columns, the constant alone unpivoted: each row once, every other column as it is. Two kinds of level are:
 * <ul>
 *   <li>what an inner join reads its key from, where the key is worked out from several tables: with the key written
 *       into the join, the database multiplies the tables. What the join reads there becomes one level, its keys
 *       columns;</li>
 *   <li>in a statement its levels add {@link #STATEMENT} nodes to that way, each that adds {@link #LEVEL}. But a
 *       filter the database derives from a join stops at a level kept apart, and the whole table is read: a level such
 *       a filter passes on its way to a table is left.</li>
 * </ul>
 * A level whose rows are in an order is left too, an UNPIVOT need not keep it. So is one a lateral subquery reads, and
 * one inside a lateral or an expression's subquery: Snowflake fails on them. And so is a statement with a star over
 * columns that are not known.
 */
final class LevelsComputedOnce extends SqlRewriter {

    /** The nodes its levels add to a statement from which they are computed once: a smaller one compiles no faster. */
    private static final int STATEMENT = 300;

    /** The nodes a level adds from which it is computed once, as the lowering's fold bounds its own (Fold.Budget). */
    private static final int LEVEL = 100;

    private static final String BESIDE = "__d";

    /** The name the database gives a store's column that is written bare. */
    private final UnaryOperator<String> bareLabel;

    LevelsComputedOnce(UnaryOperator<String> bareLabel) {
        this.bareLabel = bareLabel;
    }

    @Override
    public SqlQuery rewriteRoot(SqlQuery q) {
        SqlQuery listed = LevelsListed.of(q, bareLabel);
        if (listed == null) {
            return q;
        }
        Walk keys = new Walk(null);
        SqlQuery out = keys.query(listed).query();
        if (keys.added.values().stream().mapToLong(nodes -> nodes).sum() < STATEMENT) {
            return keys.kept.isEmpty() ? q : out;
        }
        Walk large = new Walk(keys.filtered);
        out = large.query(out).query();
        return keys.kept.isEmpty() && large.kept.isEmpty() ? q : out;
    }

    /** A query as it is written, and its columns. */
    private record Level(SqlQuery query, LevelColumns columns) {
    }

    /** A join's key: an equality of its condition, a value of its left side and one of its right. */
    private record Key(SqlExpr left, SqlExpr right) {
    }

    /** A walk of a statement, from its innermost levels out: the first keeps joins' keys apart and measures; the
     *  second, given the levels a join's filter passes, keeps the large ones apart. */
    private final class Walk {

        /** The levels to leave; null in the first walk. */
        private final @Nullable Set<String> left;

        /** The levels a join's filter passes on its way to a table. */
        private final Set<String> filtered = new HashSet<>();

        /** The nodes each level adds by being written into its readers. */
        private final Map<String, Long> added = new HashMap<>();

        /** The levels kept apart. */
        private final List<String> kept = new ArrayList<>();

        /** The common table expressions in scope. */
        private final Map<String, LevelColumns> ctes = new HashMap<>();

        /** The recursive ones being defined: Snowflake lets a step read its own name in no subquery. */
        private final Set<String> steps = new HashSet<>();

        /** Those whose rows are in an order. */
        private final Set<String> sorted = new HashSet<>();

        Walk(@Nullable Set<String> left) {
            this.left = left;
        }

        Level query(SqlQuery q) {
            return switch (q) {
                case SqlSelect s -> select(s);
                case SqlUnion u -> {
                    List<Level> branches = u.branches().stream().map(this::query).toList();
                    yield new Level(new SqlUnion(branches.stream().map(Level::query).toList(), u.all(), u.outputs()),
                            LevelColumns.of(u, branches.stream().map(Level::columns).toList()));
                }
                case SqlWith w -> with(w);
            };
        }

        private Level select(SqlSelect s) {
            Map<String, LevelColumns> from = new HashMap<>();
            SqlSelect at = s.withFrom(source(s.from(), LevelReads.of(s), from));
            if (left == null) {
                for (SqlSelect n = keyApart(at, at.from(), from); n != null; n = keyApart(at, at.from(), from)) {
                    at = n;
                }
                measure(at, from);
            }
            return new Level(at, LevelColumns.of(at, from));
        }

        /** {@code src}, its levels walked, and its columns, into {@code from} by alias. */
        private SqlSource source(SqlSource src, LevelReads reads, Map<String, LevelColumns> from) {
            switch (src) {
                case SqlSource.Join j -> {
                    SqlSource left = source(j.left(), reads, from);
                    boolean entered = !LevelReads.lateral(j) || ExplosionMarkers.marker(j.right()) != null;
                    if (!entered) {
                        from.put(j.right().alias(), LevelColumns.own(false));
                    }
                    return new SqlSource.Join(left, entered ? source(j.right(), reads, from) : j.right(), j.kind(),
                            j.on());
                }
                case SqlSource.Subselect sub -> {
                    if (ExplosionMarkers.marker(sub) instanceof SqlSelect marker) {
                        from.put(sub.alias(), LevelColumns.exploded(marker, from));
                        return sub;
                    }
                    Level level = query(sub.inner());
                    SqlSource.Subselect at = new SqlSource.Subselect(level.query(), sub.alias(), sub.frameName());
                    SqlSource held = this.left != null && !this.left.contains(sub.alias())
                            && level.columns().added(reads.times().getOrDefault(sub.alias(), Map.of())) >= LEVEL
                            ? apart(at, reads) : null;
                    from.put(sub.alias(), held == null ? level.columns().through(sub.alias())
                            : LevelColumns.own(false));
                    return held == null ? at : held;
                }
                case SqlSource.Unpivot up -> {
                    from.put(up.alias(), LevelColumns.own(false));
                    return new SqlSource.Unpivot(query(up.rows()).query(), up.column(), up.value(), up.name(),
                            up.alias());
                }
                case SqlSource.Cte c -> from.put(c.alias(), ctes.getOrDefault(c.name(), LevelColumns.own(false)));
                case SqlSource.Table t -> from.put(t.alias(), LevelColumns.own(true));
                case SqlSource.Held h -> from.put(h.alias(), LevelColumns.own(true));
                case SqlSource.Deployed d -> from.put(d.alias(), LevelColumns.own(true));
                case SqlSource.RawSql r -> from.put(r.alias(), LevelColumns.own(true));
                case SqlSource.Dual d -> {
                }
                default -> from.put(src.alias(), LevelColumns.own(false));
            }
            return src;
        }

        /** A common table expression read once is written into its reader as a subquery is; one read more is not. */
        private Level with(SqlWith w) {
            Map<String, Integer> read = cteReads(w);
            Map<String, LevelColumns> outer = new HashMap<>(ctes);
            List<SqlWith.Cte> written = new ArrayList<>();
            for (SqlWith.Cte c : w.ctes()) {
                if (w.recursive()) {
                    steps.add(c.name());
                }
                Level level = query(c.query());
                steps.remove(c.name());
                if (ordered(level.query())) {
                    sorted.add(c.name());
                }
                written.add(new SqlWith.Cte(c.name(), level.query(), c.materialized()));
                ctes.put(c.name(), read.getOrDefault(c.name(), 0) > 1 ? LevelColumns.own(false) : level.columns());
            }
            Level body = query(w.body());
            ctes.clear();
            ctes.putAll(outer);
            return new Level(w.with(written, body.query()), body.columns());
        }

        // ── a join's keys ──

        /** {@code s} with a side of a join one level kept apart, for the first of {@code src}'s inner joins, innermost
         *  first, whose every key is worked out from several sources; null where none is, or its level must be left. A
         *  key with a subquery in it is not moved: the subquery may read the join's other side. */
        private @Nullable SqlSelect keyApart(SqlSelect s, SqlSource src, Map<String, LevelColumns> from) {
            if (!(src instanceof SqlSource.Join j)) {
                return null;
            }
            SqlSelect inner = keyApart(s, j.left(), from);
            if (inner == null) {
                inner = keyApart(s, j.right(), from);
            }
            List<Key> on = keys(j).stream().filter(k -> !OuterJoinResidualsAsMatches.hasSubquery(k.left())
                    && !OuterJoinResidualsAsMatches.hasSubquery(k.right())).toList();
            if (inner != null || j.kind() != SqlSource.Join.Kind.INNER
                    || on.stream().anyMatch(k -> !several(k.left(), from) && !several(k.right(), from))) {
                return inner;
            }
            SqlSelect left = keyApart(s, j, j.left(), on.stream().map(Key::left).toList(), from);
            return left != null ? left : keyApart(s, j, j.right(), on.stream().map(Key::right).toList(), from);
        }

        private static boolean several(SqlExpr key, Map<String, LevelColumns> from) {
            return LevelColumns.column(key, from).several();
        }

        private @Nullable SqlSelect keyApart(SqlSelect s, SqlSource.Join j, SqlSource side, List<SqlExpr> of,
                Map<String, LevelColumns> from) {
            List<SqlExpr> keys = of.stream().filter(k -> several(k, from)).toList();
            if (keys.isEmpty()) {
                return null;
            }
            Set<String> read = new HashSet<>();
            keys.forEach(k -> tables(k, read));
            for (SqlSource leaf : Stars.sources(side)) {
                if (read.equals(Set.of(leaf.alias())) && leaf instanceof SqlSource.Subselect level
                        && ExplosionMarkers.marker(level) == null
                        && apart(level, LevelReads.of(s)) instanceof SqlSource held) {
                    from.put(level.alias(), LevelColumns.own(false));
                    return replaced(s, level, held);
                }
            }
            return under(s, j, side, keys, from);
        }

        /** {@code s} over one level kept apart that is {@code side} of {@code j}, its columns {@code keys}, which
         *  {@code j}'s condition reads, and what else {@code s} reads of it. Null where it must be left: its rows are
         *  in an order, a lateral subquery or a subquery's star reads it, it reads a recursion's own name, or a query
         *  beside it has a source of the same name. */
        private @Nullable SqlSelect under(SqlSelect s, SqlSource.Join j, SqlSource side, List<SqlExpr> keys,
                Map<String, LevelColumns> from) {
            String alias = "__j" + kept.size();
            SqlSource place = new SqlSource.Cte(alias, alias, List.of());
            Set<String> taken = new HashSet<>(Set.of(LevelReads.key(BESIDE)));
            Map<SqlExpr, SqlSelect.Projection> columns = new LinkedHashMap<>();
            keys.forEach(k -> columns.computeIfAbsent(k, e -> named(e, "__k", taken)));
            SqlExpr on = new Reread(e -> columns.get(e) instanceof SqlSelect.Projection k ? read(alias, k) : e)
                    .of(Objects.requireNonNull(j.on()));
            SqlSelect above = replaced(s, j, new SqlSource.Join(side == j.left() ? place : j.left(),
                    side == j.left() ? j.right() : place, j.kind(), on));
            LevelReads reads = LevelReads.of(above);
            Set<String> beside = new HashSet<>();
            eachSource(above, src -> {
                if (!(src instanceof SqlSource.Join) && !(src instanceof SqlSource.Dual)) {
                    beside.add(src.alias());
                }
            });
            Set<String> inside = new HashSet<>();
            for (SqlSource leaf : Stars.sources(side)) {
                if (reads.of(leaf.alias()).contains(LevelReads.EVERY) || reads.laterals().contains(leaf.alias())
                        || leaf instanceof SqlSource.Cte c && steps.contains(c.name())
                        || beside.contains(leaf.alias()) || ordered(leaf)) {
                    return null;
                }
                inside.add(leaf.alias());
            }
            SqlQuery moved = new Reread(e -> e instanceof SqlExpr.Column c && inside.contains(c.table())
                    ? read(alias, columns.computeIfAbsent(c, x -> named(x, c.name(), taken))) : e).rewrite(above);
            SqlSelect level = SqlSelect.starOf(side).withProjections(List.copyOf(columns.values()));
            measure(level, from);
            from.put(alias, LevelColumns.own(false));
            return replaced(moved, place, unpivoted(level, alias));
        }

        /** {@code e} as a column named {@code name}, with a number after it where that is taken. */
        private static SqlSelect.Projection named(SqlExpr e, String name, Set<String> taken) {
            String own = name;
            for (int i = 1; !taken.add(LevelReads.key(own)); i++) {
                own = name + "__" + i;
            }
            return new SqlSelect.Projection(e, own, e.type() instanceof TypeFact.Typed t
                    ? new OutputCol(own, t.type(), t.nullable()) : null);
        }

        private static SqlExpr read(String alias, SqlSelect.Projection p) {
            return p.out() != null ? SqlExpr.Column.of(alias, p.out())
                    : SqlExpr.Column.derived(alias, Objects.requireNonNull(p.outputName()));
        }

        private static SqlSelect replaced(SqlQuery q, SqlSource source, SqlSource by) {
            return (SqlSelect) new SqlRewriter() {
                @Override
                protected SqlSource source(SqlSource src) {
                    return src == source ? by : src;
                }
            }.rewrite(q);
        }

        // ── what levels add, and what filters pass ──

        /** Counts what {@code s}'s levels add, and notes those that a join's filter passes: one on the side a join
         *  drops rows of. */
        private void measure(SqlSelect s, Map<String, LevelColumns> from) {
            LevelReads reads = LevelReads.of(s);
            for (SqlSource leaf : Stars.sources(s.from())) {
                if (leaf instanceof SqlSource.Subselect sub && from.get(sub.alias()) instanceof LevelColumns columns) {
                    added.merge(sub.alias(), columns.added(reads.times().getOrDefault(sub.alias(), Map.of())),
                            Long::sum);
                }
            }
            filters(s.from(), from);
            for (SqlExpr c : Conditions.conjuncts(s.where())) {
                if (c instanceof SqlExpr.InSubquery in) {
                    filter(in.value(), from);
                } else if (c instanceof SqlExpr.Exists exists) {
                    new Reread(e -> {
                        if (e instanceof SqlExpr.Column read && from.containsKey(read.table())) {
                            filter(read, from);
                        }
                        return e;
                    }).rewrite(exists.subquery());
                } else if (equality(c) instanceof SqlExpr.Call eq && joins(eq.args().get(0), eq.args().get(1))) {
                    eq.args().forEach(key -> filter(key, from));
                }
            }
        }

        private void filters(SqlSource src, Map<String, LevelColumns> from) {
            if (!(src instanceof SqlSource.Join j)) {
                return;
            }
            filters(j.left(), from);
            filters(j.right(), from);
            for (Key k : keys(j)) {
                switch (j.kind()) {
                    case INNER -> {
                        filter(k.left(), from);
                        filter(k.right(), from);
                    }
                    case LEFT, ASOF_LEFT -> filter(k.right(), from);
                    case RIGHT -> filter(k.left(), from);
                    default -> {
                    }
                }
            }
        }

        private void filter(SqlExpr key, Map<String, LevelColumns> from) {
            LevelColumns.Column c = LevelColumns.column(key, from);
            if (!c.several() && c.filtered() != null) {
                filtered.addAll(c.filtered());
            }
        }

        // ── keeping one apart ──

        /** {@code level} kept apart; null where it must be left. A column nobody reads is not in it: it was never
         *  computed, and could raise. */
        private @Nullable SqlSource apart(SqlSource.Subselect level, LevelReads reads) {
            if (reads.laterals().contains(level.alias()) || ordered(level)) {
                return null;
            }
            Set<String> read = reads.of(level.alias());
            SqlSelect rows = level.inner() instanceof SqlSelect s && !s.projections().isEmpty() && (s.distinct()
                    || s.projections().stream().allMatch(p -> p.outputName() instanceof String n
                            && read.contains(LevelReads.key(n))))
                    ? s : LevelsListed.over(level, read, bareLabel);
            return rows == null ? null : unpivoted(rows, level.alias());
        }

        private boolean ordered(SqlSource src) {
            return src instanceof SqlSource.Subselect level && ordered(level.inner())
                    || src instanceof SqlSource.Cte c && sorted.contains(c.name());
        }

        /** Whether {@code q}'s rows are in an order: its own, or one it reads them in. */
        private boolean ordered(SqlQuery q) {
            return switch (q) {
                case SqlSelect s -> !s.orderBy().isEmpty() || !s.distinct() && s.groupBy().isEmpty()
                        && Stars.sources(s.from()).stream().anyMatch(this::ordered);
                case SqlUnion u -> false;
                case SqlWith w -> ordered(w.body());
            };
        }

        private SqlSource unpivoted(SqlSelect level, String alias) {
            kept.add(alias);
            SqlSelect.Projection one = LevelsListed.one(BESIDE);
            List<SqlSelect.Projection> ps = new ArrayList<>(List.of(one));
            ps.addAll(level.projections());
            return new SqlSource.Unpivot(level.withProjections(ps), Objects.requireNonNull(one.out()), "__o", "__c",
                    alias);
        }
    }

    /** Each expression as {@code read} gives it, from the innermost out. */
    private static final class Reread extends SqlRewriter {
        private final UnaryOperator<SqlExpr> read;

        Reread(UnaryOperator<SqlExpr> read) {
            this.read = read;
        }

        SqlExpr of(SqlExpr e) {
            return rewriteExpr(e);
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            return read.apply(e);
        }
    }

    private static List<Key> keys(SqlSource.Join j) {
        Set<String> left = new HashSet<>();
        Stars.sources(j.left()).forEach(l -> left.add(l.alias()));
        List<Key> out = new ArrayList<>();
        for (SqlExpr c : Conditions.conjuncts(j.on())) {
            if (equality(c) instanceof SqlExpr.Call eq && joins(eq.args().get(0), eq.args().get(1))) {
                SqlExpr a = eq.args().get(0);
                SqlExpr b = eq.args().get(1);
                Set<String> ofA = tables(a, new HashSet<>());
                Set<String> ofB = tables(b, new HashSet<>());
                if (left.containsAll(ofA) && Collections.disjoint(left, ofB)) {
                    out.add(new Key(a, b));
                } else if (left.containsAll(ofB) && Collections.disjoint(left, ofA)) {
                    out.add(new Key(b, a));
                }
            }
        }
        return out;
    }

    private static SqlExpr.@Nullable Call equality(SqlExpr e) {
        return e instanceof SqlExpr.Call c && (c.fn() == SqlFn.EQUAL || c.fn() == SqlFn.NULL_SAFE_EQUAL) ? c : null;
    }

    /** Whether {@code a} and {@code b} each read a source, and none both. */
    private static boolean joins(SqlExpr a, SqlExpr b) {
        Set<String> left = tables(a, new HashSet<>());
        Set<String> right = tables(b, new HashSet<>());
        return !left.isEmpty() && !right.isEmpty() && Collections.disjoint(left, right);
    }

    private static Set<String> tables(SqlExpr e, Set<String> into) {
        if (e instanceof SqlExpr.Column c) {
            into.add(c.table() == null ? "" : c.table());
        }
        e.children().forEach(c -> tables(c, into));
        return into;
    }

    private static Map<String, Integer> cteReads(SqlQuery q) {
        Map<String, Integer> reads = new HashMap<>();
        eachSource(q, s -> {
            if (s instanceof SqlSource.Cte c) {
                reads.merge(c.name(), 1, Integer::sum);
            }
        });
        return reads;
    }

    /** Every source in {@code q}, its subqueries' too. */
    private static void eachSource(SqlQuery q, Consumer<SqlSource> to) {
        new SqlRewriter() {
            @Override
            protected SqlSource source(SqlSource s) {
                to.accept(s);
                return s;
            }
        }.rewrite(q);
    }
}
