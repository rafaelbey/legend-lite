// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import com.legend.base.Nullable;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * WHICH ROWS AROUND IT A QUERY READS: columns of sources it does not hold itself. An alias is in reach where SQL has it:
 * in the select that names it and in what that select's expressions read, never in a derived table beside it, unless a
 * lateral join puts it there.
 */
public final class OuterReads {

    /** What stands for a column that names no source, as a lambda's parameter does not. */
    public static final String UNNAMED = "";

    private OuterReads() {
    }

    public static boolean in(SqlQuery q) {
        return of(q).stream().anyMatch(alias -> !alias.equals(UNNAMED));
    }

    /** The sources around {@code q} that it reads, by alias. */
    public static Set<String> of(SqlQuery q) {
        Set<String> read = new LinkedHashSet<>();
        query(q, Set.of(), read);
        return read;
    }

    /** The sources {@code s}, a select's FROM, reads around it. */
    public static Set<String> of(SqlSource s) {
        Set<String> read = new LinkedHashSet<>();
        source(s, Set.of(), read);
        return read;
    }

    /** The sources {@code e} reads: those of the select it is a term of, and those around it. */
    public static Set<String> of(SqlExpr e) {
        Set<String> read = new LinkedHashSet<>();
        expr(e, Set.of(), read);
        return read;
    }

    /** {@code own}: the sources and the lambdas' parameters in reach of {@code q} that are not around it. */
    private static void query(SqlQuery q, Set<String> own, Set<String> read) {
        switch (q) {
            case SqlUnion u -> u.branches().forEach(b -> query(b, own, read));
            case SqlWith w -> {
                w.ctes().forEach(c -> query(c.query(), own, read));
                query(w.body(), own, read);
            }
            case SqlSelect s -> {
                Set<String> here = with(own, aliases(s.from()));
                source(s.from(), own, read);
                s.projections().forEach(p -> expr(p.expr(), here, read));
                if (s.where() != null) {
                    expr(s.where(), here, read);
                }
                all(s.groupBy(), here, read);
                if (s.having() != null) {
                    expr(s.having(), here, read);
                }
                if (s.qualify() != null) {
                    expr(s.qualify(), here, read);
                }
                s.orderBy().forEach(k -> expr(k.expr(), here, read));
            }
        }
    }

    private static void source(SqlSource s, Set<String> own, Set<String> read) {
        switch (s) {
            case SqlSource.Dual d -> {
            }
            case SqlSource.Table t -> {
            }
            case SqlSource.Cte c -> {
            }
            case SqlSource.Held h -> {
            }
            case SqlSource.Deployed d -> d.arguments().forEach(a -> expr(a.value(), own, read));
            case SqlSource.SourceUrl u -> {
            }
            case SqlSource.RawSql r -> {
            }
            case SqlSource.Catalog c -> {
            }
            case SqlSource.Subselect sub -> query(sub.inner(), own, read);
            case SqlSource.Unpivot u -> query(u.rows(), own, read);
            case SqlSource.GridReport g -> query(g.grid(), own, read);
            case SqlSource.ListElements l -> expr(l.list(), own, read);
            case SqlSource.Values v -> v.rows().forEach(row -> all(row, own, read));
            case SqlSource.Pivot p -> {
                // a pivot's terms name its source's columns alone
                Set<String> here = with(with(own, aliases(p.source())),
                        p.source().outputs().stream().map(OutputCol::name).toList());
                source(p.source(), own, read);
                all(p.on(), here, read);
                all(p.in(), here, read);
                all(p.named(), here, read);
                p.usings().forEach(u -> expr(u.agg(), here, read));
            }
            case SqlSource.Join j -> {
                boolean lateral = j.kind() == SqlSource.Join.Kind.CROSS_LATERAL
                        || j.kind() == SqlSource.Join.Kind.LEFT_LATERAL;
                source(j.left(), own, read);
                source(j.right(), lateral ? with(own, aliases(j.left())) : own, read);
                if (j.on() != null) {
                    expr(j.on(), with(own, aliases(j)), read);
                }
            }
        }
    }

    private static void expr(SqlExpr e, Set<String> own, Set<String> read) {
        switch (e) {
            case SqlExpr.Column c -> {
                if (!own.contains(c.table() == null ? c.name() : c.table())) {
                    read.add(c.table() == null ? UNNAMED : c.table());
                }
            }
            case SqlExpr.Star s -> star(s.table(), own, read);
            case SqlExpr.StarExcept s -> star(s.table(), own, read);
            case SqlExpr.Lambda l -> expr(l.body(), with(own, l.params()), read);
            case SqlExpr.ScalarSubquery q -> query(q.subquery(), own, read);
            case SqlExpr.Exists q -> query(q.subquery(), own, read);
            case SqlExpr.InSubquery q -> {
                expr(q.value(), own, read);
                query(q.subquery(), own, read);
            }
            case SqlExpr.Quantified q -> {
                expr(q.value(), own, read);
                query(q.subquery(), own, read);
            }
            case SqlExpr.WindowCall w -> {
                all(w.fn().args(), own, read);
                all(w.children(), own, read);
            }
            default -> all(e.children(), own, read);
        }
    }

    private static void star(@Nullable String table, Set<String> own, Set<String> read) {
        if (table != null && !own.contains(table)) {
            read.add(table);
        }
    }

    private static void all(List<SqlExpr> es, Set<String> own, Set<String> read) {
        es.forEach(e -> expr(e, own, read));
    }

    /** The aliases a select over {@code s} reads it by. */
    public static Set<String> aliases(SqlSource s) {
        return switch (s) {
            case SqlSource.Dual d -> Set.of();
            case SqlSource.Join j -> with(aliases(j.left()), aliases(j.right()));
            default -> Set.of(s.alias());
        };
    }

    private static Set<String> with(Set<String> own, Collection<String> more) {
        Set<String> both = new HashSet<>(own);
        both.addAll(more);
        return both;
    }
}
