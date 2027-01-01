// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

/**
 * A statement whose levels each list the columns that are read of them: a star written out, and a column nobody reads
 * left out, even one that could raise, which the database would not have computed. A level keeps every column where
 * they decide its rows (a DISTINCT, an aggregate of all its rows), and in a union, whose columns go by position.
 */
final class LevelsListed {

    /** The name the database gives a store's column that is written bare. */
    private final UnaryOperator<String> bareLabel;

    /** What is read of each common table expression in scope. */
    private final Map<String, Set<String>> ctes;

    /** The sources read by a star that may give other columns than they say. */
    private final List<SqlSource> unsaid;

    private LevelsListed(UnaryOperator<String> bareLabel, Map<String, Set<String>> ctes, List<SqlSource> unsaid) {
        this.bareLabel = bareLabel;
        this.ctes = ctes;
        this.unsaid = unsaid;
    }

    /** {@code q}, its levels listed; null where a star in it is over a source that may give other columns than it says
     *  (raw SQL, a column per key). */
    static @Nullable SqlQuery of(SqlQuery q, UnaryOperator<String> bareLabel) {
        LevelsListed in = new LevelsListed(bareLabel, Map.of(), new ArrayList<>());
        SqlQuery listed = in.query(q, Set.of(LevelReads.EVERY));
        return in.unsaid.isEmpty() ? listed : null;
    }

    /** The columns of {@code level}, a listed statement's, that are {@code read}, from a level over it; null where it
     *  may have others than it says. */
    static @Nullable SqlSelect over(SqlSource.Subselect level, Set<String> read, UnaryOperator<String> bareLabel) {
        SqlSelect all = SqlSelect.starOf(level);
        LevelsListed in = new LevelsListed(bareLabel, Map.of(), new ArrayList<>());
        List<SqlSelect.Projection> ps = in.starless(all);
        return in.unsaid.isEmpty() ? all.withProjections(read(all, ps, read)) : null;
    }

    private SqlQuery query(SqlQuery q, Set<String> read) {
        return switch (q) {
            case SqlSelect s -> select(s, read);
            case SqlUnion u -> new SqlUnion(u.branches().stream().map(b -> query(b, Set.of(LevelReads.EVERY))).toList(),
                    u.all(), u.outputs());
            case SqlWith w -> with(w, read);
        };
    }

    /** What reads a common table expression comes after it, so the body is first and the last expression next. */
    private SqlQuery with(SqlWith w, Set<String> read) {
        Map<String, Set<String>> scope = new HashMap<>(ctes);
        w.ctes().forEach(c -> scope.put(c.name(),
                new HashSet<>(w.recursive() ? Set.of(LevelReads.EVERY) : Set.of())));
        LevelsListed in = new LevelsListed(bareLabel, scope, unsaid);
        SqlQuery body = in.query(w.body(), read);
        List<SqlWith.Cte> listed = new ArrayList<>();
        for (SqlWith.Cte c : w.ctes().reversed()) {
            listed.addFirst(new SqlWith.Cte(c.name(),
                    in.query(c.query(), scope.getOrDefault(c.name(), Set.of())), c.materialized()));
        }
        return w.with(listed, body);
    }

    private SqlSelect select(SqlSelect s, Set<String> read) {
        List<SqlSelect.Projection> ps = starless(s);
        if (!unsaid.isEmpty()) {
            return s;
        }
        SqlSelect listed = s.withProjections(read(s, ps, read));
        LevelReads reads = LevelReads.of(listed);
        reads.ctes().forEach(name -> read(name, Set.of(LevelReads.EVERY)));
        return listed.withFrom(source(listed.from(), reads));
    }

    private SqlSource source(SqlSource src, LevelReads reads) {
        if (src instanceof SqlSource.Join j) {
            return new SqlSource.Join(source(j.left(), reads),
                    LevelReads.lateral(j) ? j.right() : source(j.right(), reads), j.kind(), j.on());
        }
        if (src instanceof SqlSource.Cte c) {
            read(c.name(), reads.of(c.alias()));
        }
        return src instanceof SqlSource.Subselect sub && ExplosionMarkers.marker(sub) == null
                ? new SqlSource.Subselect(query(sub.inner(), reads.of(sub.alias())), sub.alias(), sub.frameName())
                : src;
    }

    private void read(String cte, Set<String> columns) {
        ctes.getOrDefault(cte, new HashSet<>()).addAll(columns);
    }

    /** Whether {@code s} is one row, its aggregates' over all it reads. */
    static boolean oneRow(SqlSelect s) {
        return s.groupBy().isEmpty() && (s.having() != null
                || s.projections().stream().anyMatch(p -> SqlAgg.aggregatesSelect(p.expr())));
    }

    /** Those of {@code s}'s columns {@code ps} that are {@code read}; one constant where none is. */
    private static List<SqlSelect.Projection> read(SqlSelect s, List<SqlSelect.Projection> ps, Set<String> read) {
        if (read.contains(LevelReads.EVERY) || s.distinct() || oneRow(s)) {
            return ps;
        }
        Set<String> own = LevelReads.of(s).of("");   // a sort's output name
        List<SqlSelect.Projection> out = new ArrayList<>(ps);
        out.removeIf(p -> !perKey(p.out()) && p.outputName() instanceof String name
                && !read.contains(LevelReads.key(name)) && !own.contains(LevelReads.key(name)));
        return out.isEmpty() ? List.of(one("__one")) : out;
    }

    /** Whether {@code c} stands for a column per key, each named as the statement runs. */
    private static boolean perKey(@Nullable OutputCol c) {
        return c != null && c.origin() == OutputCol.Origin.PER_KEY;
    }

    static SqlSelect.Projection one(String name) {
        return new SqlSelect.Projection(new SqlExpr.IntLit(1), name, new OutputCol(name, SqlType.Scalar.BIGINT, false));
    }

    /** {@code s}'s columns, each star's under the names it gives them. */
    private List<SqlSelect.Projection> starless(SqlSelect s) {
        List<SqlSelect.Projection> out = new ArrayList<>();
        if (s.projections().isEmpty()) {
            star(s.from(), null, false, out);
        }
        for (SqlSelect.Projection p : s.projections()) {
            switch (p.expr()) {
                case SqlExpr.Star star -> star(s.from(), star.table(), false, out);
                case SqlExpr.StarExcept except -> unsaid.add(s.from());
                default -> out.add(p);
            }
        }
        return out;
    }

    /** Adds the columns a star over {@code table} (null: over all of {@code from}) stands for. */
    private void star(SqlSource from, @Nullable String table, boolean padded, List<SqlSelect.Projection> into) {
        if (from instanceof SqlSource.Join j) {
            star(j.left(), table, padded || j.kind().padsLeft(), into);
            star(j.right(), table, padded || j.kind().padsRight(), into);
            return;
        }
        if (table != null && !table.equals(from.alias())) {
            return;
        }
        if (ExplosionMarkers.marker(from) instanceof SqlSelect m) {
            m.projections().forEach(p -> into.add(new SqlSelect.Projection(
                    ExplosionMarkers.explodedRead(from.alias(), p, p.out() == null ? null : p.out().type()),
                    ExplosionMarkers.markerColumn(p), p.out())));
            return;
        }
        if (!says(from)) {
            unsaid.add(from);
        }
        for (OutputCol c : from.outputs()) {
            String label = c.origin() == OutputCol.Origin.PHYSICAL ? bareLabel.apply(c.name()) : c.name();
            boolean nullable = padded || c.nullable();
            into.add(new SqlSelect.Projection(
                    SqlExpr.Column.of(from.alias(), c.name(), c.type(), nullable, c.origin()), label,
                    new OutputCol(label, c.type(), nullable)));
        }
    }

    /** Whether {@code from}'s outputs are its columns, every one: a pass may write a level's column with no output
     *  (StarExceptToColumns). */
    private static boolean says(SqlSource from) {
        return !from.outputs().isEmpty() && from.outputs().stream().noneMatch(LevelsListed::perKey) && switch (from) {
            case SqlSource.Table t -> true;
            case SqlSource.Cte c -> true;
            case SqlSource.Held h -> true;
            case SqlSource.Deployed d -> true;
            case SqlSource.Values v -> true;
            case SqlSource.Subselect level -> says(level.inner());
            default -> false;
        };
    }

    private static boolean says(SqlQuery q) {
        return switch (q) {
            case SqlSelect s -> s.projections().stream().allMatch(p -> p.out() != null
                    || p.expr() instanceof SqlExpr.Star star && Stars.sources(s.from()).stream().allMatch(l ->
                            star.table() != null && !star.table().equals(l.alias()) || says(l)));
            case SqlUnion u -> true;
            case SqlWith w -> says(w.body());
        };
    }
}
