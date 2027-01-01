// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.sql.Conditions;
import com.legend.sql.OuterReads;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * THE TABLES A QUESTION READS, JOINED IN ITS OWN FROM. Each step of a question leads to rows: a table's, or, where the
 * question reads further objects of theirs, those of tables joined. Rows that are only tables joined need no query:
 *
 * <pre>
 *   FROM firm AS f JOIN (SELECT p.firm, a.town AS address_town FROM person AS p LEFT JOIN address AS a ON a.id = p.home)
 *     AS e ON e.firm = f.id
 *
 *   FROM firm AS f JOIN person AS p ON p.firm = f.id LEFT JOIN address AS a ON a.id = p.home
 * </pre>
 */
final class JoinedTables extends SqlRewriter {

    /** Among the sources read whole, all of them: a star that names none. No source is named so. */
    private static final String EVERY_SOURCE = "";

    /** The aliases of the rows a mapping ties to the row around them: a question's. */
    private final Set<String> tied;

    private JoinedTables(Set<String> tied) {
        this.tied = tied;
    }

    /** {@code q}, its questions' tables joined; to {@code tied} are added those put in for rows that are. */
    static SqlQuery of(SqlQuery q, Set<String> tied) {
        return tied.isEmpty() ? q : new JoinedTables(tied).rewrite(q);
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        return Collections.disjoint(OuterReads.aliases(s.from()), tied) ? s : new Tables(tied, s).joined();
    }

    /** One select, and what each column of the rows that became tables in it is. */
    private static final class Tables {

        private final Set<String> tied;
        private final SqlSelect select;
        private final Names names = new Names();
        private final Map<String, Map<String, SqlExpr.Column>> columns = new HashMap<>();
        private final List<SqlExpr> kept = new ArrayList<>();

        private Tables(Set<String> tied, SqlSelect select) {
            this.tied = tied;
            this.select = select;
        }

        SqlSelect joined() {
            if (!(select.from() instanceof SqlSource.Join) || select.projections().isEmpty()
                    || !innerOrLeft(select.from())) {
                return select;
            }
            names.rewrite(select);
            if (names.whole.contains(EVERY_SOURCE)) {
                return select;
            }
            SqlSource from = tables(select.from());
            if (columns.isEmpty()) {
                return from == select.from() ? select : select.withFrom(from);
            }
            if (select.where() != null) {
                kept.add(0, select.where());
            }
            return (SqlSelect) new SqlRewriter() {
                @Override
                protected SqlExpr expr(SqlExpr e) {
                    return e instanceof SqlExpr.Column c && c.table() != null && columns.containsKey(c.table()) ? own(c) : e;
                }
            }.rewrite(select.withFrom(from).withWhere(kept.isEmpty() ? null
                    : Conditions.allOf(kept.toArray(SqlExpr[]::new))));
        }

        /** The column of a table that {@code read}, of rows that became tables, is: missing where those are. */
        private SqlExpr.Column own(SqlExpr.Column read) {
            return Objects.requireNonNull(Objects.requireNonNull(columns.get(read.table())).get(read.name()), read.name())
                    .readAs(read.type());
        }

        /** {@code from}, the rows on the right of its joins that are only tables joined put in as those tables. */
        private SqlSource tables(SqlSource from) {
            if (!(from instanceof SqlSource.Join j)) {
                return from;
            }
            SqlSource left = tables(j.left());
            if (!(j.right() instanceof SqlSource.Subselect sub) || !(sub.inner() instanceof SqlSelect written)) {
                return left == j.left() ? j : new SqlSource.Join(left, j.right(), j.kind(), j.on());
            }
            SqlSelect rows = new Tables(tied, written).joined();
            if (sub.frameName() == null && onlyJoined(rows, j.kind())
                    && columnsOf(rows) instanceof Map<String, SqlExpr.Column> own && names.byColumn(sub.alias(), own.keySet())
                    && names.once(sub.alias()) && OuterReads.aliases(rows.from()).stream().allMatch(names::once)
                    && foundByTheFirst(j.on(), sub.alias(), own, rows.from())) {
                columns.put(sub.alias(), own);
                if (rows.where() != null) {
                    kept.add(rows.where());
                }
                if (tied.contains(sub.alias())) {
                    tied.addAll(OuterReads.aliases(rows.from()));
                }
                return beside(left, j, rows.from());
            }
            return left == j.left() && rows == written ? j : new SqlSource.Join(left, rows == written ? sub
                    : new SqlSource.Subselect(rows, sub.alias(), sub.frameName()), j.kind(), j.on());
        }

        /** {@code tables} joined to {@code left}: the first as {@code j} joins them all, each other as it was. */
        private static SqlSource beside(SqlSource left, SqlSource.Join j, SqlSource tables) {
            return tables instanceof SqlSource.Join t
                    ? new SqlSource.Join(beside(left, j, t.left()), t.right(), t.kind(), t.on())
                    : new SqlSource.Join(left, tables, j.kind(), j.on());
        }
    }

    /** Which column of its tables each column of {@code rows} is; null where one is none. */
    private static @Nullable Map<String, SqlExpr.Column> columnsOf(SqlSelect rows) {
        Map<String, SqlExpr.Column> out = new HashMap<>();
        for (SqlSelect.Projection p : rows.projections()) {
            Map<String, SqlExpr.Column> more = switch (p.expr()) {
                case SqlExpr.Column c when c.table() != null -> Map.of(p.alias() == null ? c.name() : p.alias(), c);
                case SqlExpr.Star st when st.table() != null -> all(rows.from(), st.table(), List.of());
                case SqlExpr.StarExcept st when st.table() != null -> all(rows.from(), st.table(), st.except());
                default -> null;
            };
            if (more == null || !Collections.disjoint(out.keySet(), more.keySet())) {
                return null;
            }
            out.putAll(more);
        }
        return out;
    }

    /** The columns of the source {@code alias} in {@code from}, {@code except} some. */
    private static Map<String, SqlExpr.Column> all(SqlSource from, String alias, List<String> except) {
        if (from instanceof SqlSource.Join j) {
            return all(OuterReads.aliases(j.left()).contains(alias) ? j.left() : j.right(), alias, except);
        }
        Map<String, SqlExpr.Column> out = new HashMap<>();
        from.outputs().stream().filter(c -> !except.contains(c.name())).forEach(c -> out.put(c.name(),
                SqlExpr.Column.of(alias, c)));
        return out;
    }

    /** Whether {@code rows}, joined by {@code kind}, are tables joined and nothing more. Under an outer join each of the
     *  tables must be found by a value of one before it, so that none is there where the first is not. */
    private static boolean onlyJoined(SqlSelect rows, SqlSource.Join.Kind kind) {
        return !rows.projections().isEmpty() && !rows.distinct() && rows.groupBy().isEmpty() && rows.having() == null
                && rows.qualify() == null && rows.orderBy().isEmpty() && rows.limit() == null && rows.offset() == null
                && (kind == SqlSource.Join.Kind.INNER ? innerOrLeft(rows.from())
                        : rows.where() == null && foundByValues(rows.from()));
    }

    private static boolean innerOrLeft(SqlSource from) {
        return !(from instanceof SqlSource.Join j) || innerOrLeft(j.left()) && !(j.right() instanceof SqlSource.Join)
                && (j.kind() == SqlSource.Join.Kind.INNER || j.kind() == SqlSource.Join.Kind.LEFT);
    }

    private static boolean foundByValues(SqlSource from) {
        if (!(from instanceof SqlSource.Join j)) {
            return true;
        }
        Set<String> before = OuterReads.aliases(j.left());
        return j.kind() == SqlSource.Join.Kind.LEFT && !(j.right() instanceof SqlSource.Join) && foundByValues(j.left())
                && Conditions.conjuncts(j.on()).stream().anyMatch(c -> c instanceof SqlExpr.Call eq
                        && EqSame.isEquality(eq) && eq.args().stream().anyMatch(a -> a instanceof SqlExpr.Column v
                                && v.table() != null && before.contains(v.table())));
    }

    /** Whether what joins the rows {@code alias} reads, of theirs, columns of the first of their {@code tables} alone. */
    private static boolean foundByTheFirst(@Nullable SqlExpr on, String alias, Map<String, SqlExpr.Column> own,
            SqlSource tables) {
        SqlSource first = tables;
        while (first instanceof SqlSource.Join j) {
            first = j.left();
        }
        String of = first.alias();
        Set<String> theirs = Names.read(on, alias);
        return !theirs.isEmpty() && theirs.stream().allMatch(n -> own.get(n) instanceof SqlExpr.Column c
                && of.equals(c.table()));
    }

    /** The names some SQL gives its sources, and how it reads each. */
    private static final class Names extends SqlRewriter {

        private final Map<String, Integer> given = new HashMap<>();
        private final Map<String, Set<String>> columns = new HashMap<>();
        private final Set<String> bare = new HashSet<>();
        private final Set<String> whole = new HashSet<>();

        /** The columns of the source {@code alias} that {@code e} reads. */
        static Set<String> read(@Nullable SqlExpr e, String alias) {
            Names names = new Names();
            if (e != null) {
                names.rewriteExpr(e);
            }
            return names.columns.getOrDefault(alias, Set.of());
        }

        /** Whether one source alone is named {@code alias}. */
        boolean once(String alias) {
            return given.getOrDefault(alias, 0) == 1;
        }

        /** Whether the source {@code alias} is read column by column, each some of {@code named}, by its name and
         *  theirs. */
        boolean byColumn(String alias, Set<String> named) {
            return !whole.contains(alias) && Collections.disjoint(bare, named)
                    && named.containsAll(columns.getOrDefault(alias, Set.of()));
        }

        @Override
        protected SqlSource source(SqlSource s) {
            if (!(s instanceof SqlSource.Join) && !(s instanceof SqlSource.Dual)) {
                given.merge(s.alias(), 1, Integer::sum);
            }
            return s;
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            switch (e) {
                case SqlExpr.Column c when c.table() != null ->
                        columns.computeIfAbsent(c.table(), t -> new HashSet<>()).add(c.name());
                case SqlExpr.Column c -> bare.add(c.name());
                case SqlExpr.Star s -> whole.add(s.table() == null ? EVERY_SOURCE : s.table());
                case SqlExpr.StarExcept s -> whole.add(s.table() == null ? EVERY_SOURCE : s.table());
                case SqlExpr.RowOrder o -> whole.add(o.table() == null ? EVERY_SOURCE : o.table());
                default -> { }
            }
            return e;
        }
    }
}
