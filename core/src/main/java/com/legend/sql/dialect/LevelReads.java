// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.base.Nullable;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * What a select's own terms read of its sources, and how often: its clauses, its joins' conditions, its laterals and
 * its expressions' subqueries, not the levels its FROM reads. {@code times}: by the source's alias ({@code ""} where a
 * read names none), then by the column's {@linkplain #key name}, {@link #EVERY} for a subquery's star.
 * {@code laterals}: the sources a lateral subquery reads. {@code ctes}: the common table expressions those subqueries
 * read.
 */
record LevelReads(Map<String, Map<String, Integer>> times, Set<String> laterals, Set<String> ctes) {

    static final String EVERY = "*";

    static LevelReads of(SqlSelect s) {
        LevelReads reads = new LevelReads(new HashMap<>(), new HashSet<>(), new HashSet<>());
        new Reader(reads, false).terms(s);
        return reads;
    }

    /** A column's name whatever its case: a level may label a store's name as the database folds it. */
    static String key(String name) {
        return name.toUpperCase(Locale.ROOT);
    }

    /** Whether {@code j}'s right side reads the rows of its left. */
    static boolean lateral(SqlSource.Join j) {
        return j.kind() == SqlSource.Join.Kind.CROSS_LATERAL || j.kind() == SqlSource.Join.Kind.LEFT_LATERAL;
    }

    /** The columns of {@code alias} that are read: a read that names no source may be its. */
    Set<String> of(String alias) {
        Set<String> read = new HashSet<>(times.getOrDefault(alias, Map.of()).keySet());
        read.addAll(times.getOrDefault("", Map.of()).keySet());
        return read;
    }

    private static final class Reader extends SqlRewriter {
        private final LevelReads reads;

        /** Whether what this reads is a lateral subquery. */
        private final boolean lateral;

        Reader(LevelReads reads, boolean lateral) {
            this.reads = reads;
            this.lateral = lateral;
        }

        void terms(SqlSelect s) {
            s.projections().forEach(p -> rewriteExpr(p.expr()));
            term(s.where());
            s.groupBy().forEach(this::rewriteExpr);
            term(s.having());
            term(s.qualify());
            s.orderBy().forEach(k -> rewriteExpr(k.expr()));
            from(s.from());
        }

        private void term(@Nullable SqlExpr e) {
            if (e != null) {
                rewriteExpr(e);
            }
        }

        private void from(SqlSource src) {
            if (src instanceof SqlSource.Join j) {
                from(j.left());
                term(j.on());
                if (lateral(j)) {
                    new Reader(reads, j.right() instanceof SqlSource.Subselect
                            && ExplosionMarkers.marker(j.right()) == null).rewriteSource(j.right());
                } else {
                    from(j.right());
                }
            } else if (!(src instanceof SqlSource.Cte)
                    && (!(src instanceof SqlSource.Subselect) || ExplosionMarkers.marker(src) != null)) {
                rewriteSource(src);
            }
        }

        private void read(String alias, String key) {
            reads.times().computeIfAbsent(alias, a -> new HashMap<>()).merge(key, 1, Integer::sum);
            if (lateral) {
                reads.laterals().add(alias);
            }
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            switch (e) {
                case SqlExpr.Column c -> read(c.table() == null ? "" : c.table(), key(c.name()));
                case SqlExpr.Star star when star.table() != null -> read(star.table(), EVERY);
                case SqlExpr.StarExcept star when star.table() != null -> read(star.table(), EVERY);
                default -> {
                }
            }
            return e;
        }

        @Override
        protected SqlSource source(SqlSource s) {
            if (s instanceof SqlSource.Cte c) {
                reads.ctes().add(c.name());
            }
            return s;
        }
    }
}
