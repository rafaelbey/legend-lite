// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.TypeFact;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A JOIN READS A SHARED RELATION DIRECTLY: a side that only picks and renames the columns of a common table expression
 * ({@code (SELECT t1.a AS b FROM __let0 AS t1) AS t2}) is that expression, and what read the side's columns reads the
 * expression's own ({@code t2.b} is {@code t1.a}). A lowered statement's aliases are unique
 * ({@link com.legend.sql.SourceLabels}), so one map from the sides' columns holds for all of it, a correlated read's
 * included. A side that a {@code *} reads stays, and so does a lateral join's right side.
 */
final class SharedReads {

    private SharedReads() {
    }

    static SqlQuery direct(SqlQuery q) {
        Sides sides = new Sides();
        sides.rewrite(q);
        Map<String, Picked> direct = sides.direct();
        return direct.isEmpty() ? q : new Direct(direct).rewrite(q);
    }

    /** A side that only picks and renames: the common table expression {@code of}, and the column of it that each of the side's is. */
    private record Picked(SqlSource.Cte of, Map<String, SqlExpr.Column> columns) {
    }

    /** What {@code side} picks, through each level that only picks and renames; null where one does more. */
    private static @Nullable Picked picked(SqlSource side) {
        if (!(side instanceof SqlSource.Subselect sub) || sub.frameName() != null || !(sub.inner() instanceof SqlSelect in)
                || in.projections().isEmpty() || in.distinct() || in.where() != null || !in.groupBy().isEmpty() || in.having() != null
                || in.qualify() != null || !in.orderBy().isEmpty() || in.limit() != null || in.offset() != null) {
            return null;
        }
        Picked below = in.from() instanceof SqlSource.Cte ? null : picked(in.from());
        SqlSource.Cte of = in.from() instanceof SqlSource.Cte c ? c : below == null ? null : below.of();
        if (of == null) {
            return null;
        }
        Map<String, SqlExpr.Column> columns = new HashMap<>();
        for (SqlSelect.Projection p : in.projections()) {
            SqlExpr.Column own = p.expr() instanceof SqlExpr.Column c && in.from().alias().equals(c.table())
                    ? below == null ? c : below.columns().get(c.name()) : null;
            if (own == null || own.origin() == null) {
                return null;
            }
            columns.put(Objects.requireNonNull(p.outputName()), own);
        }
        return columns.size() == in.projections().size() ? new Picked(of, columns) : null;
    }

    /** The sides that only pick and rename, by alias, but one that is read by more than its columns' names. */
    private static final class Sides extends SqlRewriter {
        private final Map<String, Picked> sides = new HashMap<>();
        private final Set<String> whole = new HashSet<>();
        private final Set<String> unqualified = new HashSet<>();

        Map<String, Picked> direct() {
            sides.keySet().removeAll(whole);
            sides.values().removeIf(side -> side.columns().keySet().stream().anyMatch(unqualified::contains));
            return sides;
        }

        @Override
        protected SqlSource source(SqlSource s) {
            if (s instanceof SqlSource.Join j) {
                side(j.left());
                // SQL's LATERAL takes a query, and no name
                if (j.kind() != SqlSource.Join.Kind.CROSS_LATERAL && j.kind() != SqlSource.Join.Kind.LEFT_LATERAL) {
                    side(j.right());
                }
            }
            return s;
        }

        private void side(SqlSource side) {
            Picked picked = picked(side);
            if (picked != null) {
                sides.put(side.alias(), picked);
            }
        }

        @Override
        protected SqlQuery select(SqlSelect s) {
            if (s.projections().isEmpty() || s.projections().stream().anyMatch(p -> p.expr() instanceof SqlExpr.Star x && x.table() == null
                    || p.expr() instanceof SqlExpr.StarExcept y && y.table() == null)) {
                read(s.from());
            }
            return s;
        }

        private void read(SqlSource s) {
            if (s instanceof SqlSource.Join j) {
                read(j.left());
                read(j.right());
            } else {
                whole.add(s.alias());
            }
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            String table = switch (e) {
                case SqlExpr.Star s -> s.table();
                case SqlExpr.StarExcept s -> s.table();
                case SqlExpr.RowOrder r -> r.table();
                default -> null;
            };
            if (table != null) {
                whole.add(table);
            } else if (e instanceof SqlExpr.Column c && c.table() == null) {
                unqualified.add(c.name());
            }
            return e;
        }
    }

    private static final class Direct extends SqlRewriter {
        private final Map<String, Picked> sides;

        Direct(Map<String, Picked> sides) {
            this.sides = sides;
        }

        private SqlSource side(SqlSource s) {
            Picked picked = s instanceof SqlSource.Subselect sub ? sides.get(sub.alias()) : null;
            return picked == null ? s : picked.of();
        }

        @Override
        protected SqlSource source(SqlSource s) {
            if (!(s instanceof SqlSource.Join j)) {
                return s;
            }
            SqlSource left = side(j.left());
            SqlSource right = side(j.right());
            return left == j.left() && right == j.right() ? j : new SqlSource.Join(left, right, j.kind(), j.on());
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            if (!(e instanceof SqlExpr.Column c) || c.table() == null || !sides.containsKey(c.table())) {
                return e;
            }
            SqlExpr.Column own = Objects.requireNonNull(sides.get(c.table())).columns().get(c.name());
            if (own == null) {
                throw new IllegalStateException(c.table() + "." + c.name() + " is read of a join's side that has no such column");
            }
            // empty where its reader has it so: the side may be the one an outer join pads
            return c.type() instanceof TypeFact.Typed t
                    ? SqlExpr.Column.of(own.table(), own.name(), t.type(), t.nullable(), Objects.requireNonNull(own.origin())) : own.asNullable();
        }

        /** A column that gave its projection its name still does. */
        @Override
        protected SqlQuery select(SqlSelect s) {
            return s.projections().stream().noneMatch(Direct::isRenamed) ? s : s.withProjections(s.projections().stream()
                    .map(p -> isRenamed(p) ? new SqlSelect.Projection(p.expr(), Objects.requireNonNull(p.out()).name(), p.out()) : p).toList());
        }

        private static boolean isRenamed(SqlSelect.Projection p) {
            return p.alias() == null && p.expr() instanceof SqlExpr.Column c && p.out() != null && !p.out().name().equals(c.name());
        }
    }
}
