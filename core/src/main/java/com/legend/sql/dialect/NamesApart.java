// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.DialectCapability;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * TWO COLUMNS THAT THE DATABASE WOULD TAKE FOR ONE, TOLD APART. DuckDB takes no notice of a name's case, quoted or not: of a
 * subselect that holds {@code qty} and {@code QTY} it gives a read of the second the values of the first. So inside a statement
 * the second has another name, where it is made and wherever it is read; what the statement answers is labelled as before.
 *
 * <pre>
 *   SELECT t1.ID, t1."QTY" FROM (SELECT t0.ID, t0.A AS qty, t0.B AS "QTY" FROM T AS t0 LIMIT 5) AS t1
 *
 *   SELECT t1.ID AS "ID", t1."QTY_2" AS "QTY" FROM (SELECT t0.ID, t0.A AS qty, t0.B AS "QTY_2" FROM T AS t0 LIMIT 5) AS t1
 * </pre>
 *
 * After a dialect's own passes, which put what a statement answers in a select of its own, and may give two sources one alias:
 * a read is of the source that has it in the innermost select around the read.
 */
final class NamesApart extends SqlRewriter {

    /** The sources in reach, the innermost select's first: by its alias, what those of a source's columns that have another
     *  name now are called, by the name each had. */
    private final Deque<Map<String, Map<String, String>>> reach = new ArrayDeque<>();
    /** The same of the common table expressions in reach, the last one first. */
    private final Deque<Map.Entry<String, Map<String, String>>> shared = new ArrayDeque<>();
    /** The common table expressions that are read where they are made. */
    private final Set<String> recursions = new HashSet<>();

    /** Of a select over columns that have another name now each column says its own, a star written out. */
    @Override
    protected SqlSelect enter(SqlSelect s) {
        Map<String, Map<String, String>> here = new HashMap<>();
        boolean own = false;
        for (SqlSource f : Stars.sources(s.from())) {
            if (!(f instanceof SqlSource.Dual)) {
                Map<String, String> names = names(f);
                here.put(f.alias(), names);
                own |= !names.isEmpty();
            }
        }
        reach.push(here);
        return own ? AnsiSqlRenderer.labeledSelect(s) : s;
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        reach.pop();
        return s;
    }

    @Override
    protected SqlExpr expr(SqlExpr e) {
        if (e instanceof SqlExpr.Column c && c.table() != null) {
            for (Map<String, Map<String, String>> sources : reach) {
                if (sources.get(c.table()) instanceof Map<String, String> names) {
                    return names.get(c.name()) instanceof String now ? SqlExpr.Column.derived(c.table(), now).readAs(c.type()) : e;
                }
            }
        }
        return e;
    }

    private Map<String, String> names(SqlSource s) {
        return switch (s) {
            case SqlSource.Subselect sub -> apart(labels(sub.inner()));
            case SqlSource.Values v -> apart(v.columns());
            case SqlSource.Cte c -> {
                for (Map.Entry<String, Map<String, String>> known : shared) {
                    if (known.getKey().equals(c.name())) {
                        yield known.getValue();
                    }
                }
                recursions.add(c.name());
                yield Map.of();
            }
            // the database names what it makes: a column for each of the values and aggregates that a query reads by name
            case SqlSource.Pivot p -> {
                refuse("a pivot of columns whose names", apart(p.source().outputs().stream().map(OutputCol::name).toList()));
                if (!p.values().isEmpty()) {
                    refuse("a pivot on values that", apart(p.values().stream().filter(SqlExpr.StringLit.class::isInstance)
                            .map(v -> ((SqlExpr.StringLit) v).value()).toList()));
                    refuse("a pivot of aggregates whose names", apart(p.usings().stream().map(SqlSource.Pivot.Using::alias).toList()));
                }
                yield Map.of();
            }
            default -> Map.of();
        };
    }

    private static void refuse(String what, Map<String, String> names) {
        if (!names.isEmpty()) {
            throw new DialectCapability(what + " differ only in case (" + String.join(", ", names.keySet())
                    + ") reached a database that takes them for one");
        }
    }

    @Override
    protected SqlSource source(SqlSource s) {
        Map<String, String> names = s instanceof SqlSource.Join || s instanceof SqlSource.Dual ? Map.of()
                : reach.getFirst().getOrDefault(s.alias(), Map.of());
        return names.isEmpty() ? s : switch (s) {
            case SqlSource.Subselect sub -> new SqlSource.Subselect(named(sub.inner(), names), sub.alias(), sub.frameName());
            case SqlSource.Values v -> new SqlSource.Values(v.rows(), v.columns().stream().map(c -> names.getOrDefault(c, c)).toList(),
                    v.alias(), named(v.outputs(), names), v.payload());
            case SqlSource.Cte c -> new SqlSource.Cte(c.name(), c.alias(), named(c.outputs(), names));
            default -> throw new IllegalStateException("other names for the columns of " + s);
        };
    }

    @Override
    protected SqlWith.Cte cte(SqlWith.Cte c) {
        Map<String, String> names = apart(labels(c.query()));
        if (recursions.contains(c.name())) {
            refuse("a recursion of columns whose names", names);
        }
        shared.push(Map.entry(c.name(), names));
        return names.isEmpty() ? c : new SqlWith.Cte(c.name(), named(c.query(), names), c.materialized());
    }

    @Override
    protected SqlQuery with(SqlWith w) {
        w.ctes().forEach(c -> shared.pop());
        return w;
    }

    /** What {@code q}'s columns are called: one that a pass has written out of a star declares nothing itself. */
    private static List<String> labels(SqlQuery q) {
        return q instanceof SqlSelect s && s.projections().stream().anyMatch(p -> p.out() == null && p.expr() instanceof SqlExpr.Column)
                ? AnsiSqlRenderer.labeledSelect(s).projections().stream().map(SqlSelect.Projection::outputName).filter(Objects::nonNull)
                        .toList() : q.outputs().stream().map(OutputCol::name).toList();
    }

    /** Another name for each of {@code columns} that differs from one before it only in case, by the name it has. */
    static Map<String, String> apart(List<String> columns) {
        Map<String, String> taken = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        Set<String> others = new LinkedHashSet<>();
        for (String c : columns) {
            // two columns of one and the same name are the statement's own, and no read tells them apart
            if (!c.equals(taken.computeIfAbsent(c, first -> first))) {
                others.add(c);
            }
        }
        Map<String, String> names = new HashMap<>();
        for (String c : others) {
            int n = 2;
            while (taken.putIfAbsent(c + "_" + n, c) != null) {
                n++;
            }
            names.put(c, c + "_" + n);
        }
        return names;
    }

    /** {@code q}, its columns by their other {@code names}. */
    private static SqlQuery named(SqlQuery q, Map<String, String> names) {
        return switch (q) {
            case SqlSelect s -> {
                SqlSelect labeled = AnsiSqlRenderer.labeledSelect(s);
                yield labeled.withProjections(labeled.projections().stream().map(p -> p.alias() != null
                        && names.get(p.alias()) instanceof String now ? new SqlSelect.Projection(p.expr(), now, p.out() == null ? null
                                : named(p.out(), now)) : p).toList());
            }
            case SqlUnion u -> new SqlUnion(u.branches().stream().map(b -> named(b, names)).toList(), u.all(), named(u.outputs(),
                    names));
            case SqlWith w -> w.with(w.ctes(), named(w.body(), names));
        };
    }

    private static List<OutputCol> named(List<OutputCol> columns, Map<String, String> names) {
        return columns.stream().map(c -> names.get(c.name()) instanceof String now ? named(c, now) : c).toList();
    }

    private static OutputCol named(OutputCol c, String name) {
        return new OutputCol(name, c.type(), c.nullable());
    }
}
