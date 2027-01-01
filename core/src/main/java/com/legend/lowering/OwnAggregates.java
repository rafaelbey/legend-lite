package com.legend.lowering;

import com.legend.error.NotImplementedException;
import com.legend.sql.Conditions;
import com.legend.sql.OuterReads;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.sql.TypeFact;
import com.legend.sql.ValuesFirst;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Keeps an aggregate its select's own. A database gives an aggregate to the innermost query one of whose columns its
 *  argument reads, itself or through a query inside it: one that reads the rows around its select and none of the
 *  select's own is worked out over the rows around, one value for all of them. Where the select's own condition says
 *  a column it reads of the rows around equals one of the select's own, the select's own is written in its place.
 *  Only whole numbers of one type are tied so: equal text may be two spellings, where a database compares it without
 *  case. Where none does, the select's aggregates read their values as columns of a select of its rows, which each
 *  row gives first. Around grouped rows it may be the group's own aggregate, read where a lookup needs it, and is left
 *  as it is there; but no group's aggregate stands where the grouped select reads its rows one at a time (its
 *  condition, a key it groups by, the values of an aggregate), and one found there is the select's own like any
 *  other. */
final class OwnAggregates extends SqlRewriter {

    /** A column by the source it is read of and its name. */
    private record Read(String table, String name) {}

    /** A select being walked, and the selects in it that stand where it reads its rows one at a time. */
    private record Walked(SqlSelect select, Set<SqlSelect> ofEachRow) {}

    /** The selects around the one walked and that one, the nearest first. */
    private final Deque<Walked> around = new ArrayDeque<>();
    /** What a select was written as, so that the same select is written the same wherever it stands: a key a select
     *  groups by is written again among its columns. */
    private final Map<SqlSelect, SqlSelect> written = new HashMap<>();
    private final Supplier<String> alias;

    private OwnAggregates(Supplier<String> alias) {
        this.alias = alias;
    }

    static SqlQuery checked(SqlQuery q, Supplier<String> alias) {
        return new OwnAggregates(alias).rewrite(q);
    }

    @Override
    protected SqlSelect enter(SqlSelect s) {
        Set<SqlSelect> ofEachRow = Collections.newSetFromMap(new IdentityHashMap<>());
        if (!s.groupBy().isEmpty()) {
            if (s.where() != null) {
                queries(s.where(), ofEachRow);
            }
            s.groupBy().forEach(k -> queries(k, ofEachRow));
            Set<SqlExpr> keys = new HashSet<>(s.groupBy());
            s.projections().forEach(p -> ofEachRow(p.expr(), keys, ofEachRow));
            if (s.having() != null) {
                ofEachRow(s.having(), keys, ofEachRow);
            }
            s.orderBy().forEach(k -> ofEachRow(k.expr(), keys, ofEachRow));
        }
        around.push(new Walked(s, ofEachRow));
        return s;
    }

    /** Adds to {@code to} the selects of {@code e}, a term of a grouped select, that stand in a key it groups by or
     *  among the values of an aggregate. */
    private static void ofEachRow(SqlExpr e, Set<SqlExpr> keys, Set<SqlSelect> to) {
        if (keys.contains(e) || ValuesFirst.aggregate(e)) {
            queries(e, to);
            return;
        }
        e.children().forEach(c -> ofEachRow(c, keys, to));
    }

    /** Adds to {@code to} the selects of the queries {@code e} holds, none of a query inside one of them. */
    private static void queries(SqlExpr e, Set<SqlSelect> to) {
        switch (e) {
            case SqlExpr.ScalarSubquery q -> selects(q.subquery(), to);
            case SqlExpr.Exists q -> selects(q.subquery(), to);
            case SqlExpr.InSubquery q -> selects(q.subquery(), to);
            case SqlExpr.Quantified q -> selects(q.subquery(), to);
            default -> { }
        }
        e.children().forEach(c -> queries(c, to));
    }

    private static void selects(SqlQuery q, Set<SqlSelect> to) {
        switch (q) {
            case SqlSelect s -> to.add(s);
            case SqlUnion u -> u.branches().forEach(b -> selects(b, to));
            case SqlWith w -> selects(w.body(), to);
        }
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        SqlSelect entered = around.pop().select();
        Set<String> own = OuterReads.aliases(s.from());
        boolean[] untied = {false};
        List<SqlSelect.Projection> projections = new ArrayList<>();
        boolean same = true;
        for (SqlSelect.Projection p : s.projections()) {
            SqlExpr e = own(p.expr(), s, entered, own, untied);
            same &= e == p.expr();
            projections.add(e == p.expr() ? p : new SqlSelect.Projection(e, p.alias(), p.out()));
        }
        SqlExpr having = s.having() == null ? null : own(s.having(), s, entered, own, untied);
        same &= having == s.having();
        List<SqlSelect.SortKey> orderBy = new ArrayList<>();
        for (SqlSelect.SortKey k : s.orderBy()) {
            SqlExpr e = own(k.expr(), s, entered, own, untied);
            same &= e == k.expr();
            orderBy.add(e == k.expr() ? k : new SqlSelect.SortKey(e, k.ascending(), k.nullOrder(), k.outputName()));
        }
        SqlSelect tied = same ? s : new SqlSelect(projections, s.distinct(), s.from(), s.where(), s.groupBy(), having,
                s.qualify(), orderBy, s.limit(), s.offset(), s.outputs());
        return untied[0] ? written.computeIfAbsent(tied, t -> valuesFirst(t, own)) : tied;
    }

    /** {@code e}, a term of {@code s}, which was {@code entered} before its parts were walked, with each aggregate
     *  in it the select's own; {@code untied} is set where no tie makes one so. */
    private SqlExpr own(SqlExpr e, SqlSelect s, SqlSelect entered, Set<String> own, boolean[] untied) {
        if (ValuesFirst.ofOtherRows(e)) {
            return e;
        }
        if (ValuesFirst.aggregate(e)) {
            Set<String> reads = OuterReads.of(e);
            if (reads.isEmpty() || reads.contains(OuterReads.UNNAMED) || readsItsOwn(e, own)) {
                return e;
            }
            Set<String> around = new HashSet<>(reads);
            around.removeAll(own);
            if (ofAGroup(around, entered)) {
                return e;
            }
            Tied tied = new Tied(ties(s, own));
            SqlExpr of = tied.in(e);
            if (of == e || !tied.hiding.isEmpty()) {
                untied[0] = true;
                return e;
            }
            untied[0] |= !readsItsOwn(of, own);
            return of;
        }
        return e.mapChildren(c -> own(c, s, entered, own, untied));
    }

    /** Whether every database takes the aggregate {@code e} for one of the select whose sources are {@code own}.
     *  Databases differ on what of its arguments tells: some count a column read inside a query in them, some only
     *  the columns the arguments name themselves. So it names one of {@code own} itself, or names no column itself
     *  and a query in it reads one. */
    private static boolean readsItsOwn(SqlExpr e, Set<String> own) {
        Set<String> named = new HashSet<>();
        named(e, named);
        return named.isEmpty() ? !Collections.disjoint(OuterReads.of(e), own) : !Collections.disjoint(named, own);
    }

    /** The sources whose columns {@code e} names outside the queries in it, which are no children of it, into
     *  {@code out}. */
    private static void named(SqlExpr e, Set<String> out) {
        if (e instanceof SqlExpr.Column c && c.table() != null) {
            out.add(c.table());
        }
        e.children().forEach(c -> named(c, out));
    }

    /** {@code s}, its aggregates reading their values as columns of a select of its rows: each row gives its values
     *  first, whatever they read, and an aggregate of those columns is the select's own. */
    private SqlSelect valuesFirst(SqlSelect s, Set<String> own) {
        SqlSelect first = ValuesFirst.of(s, own, alias.get());
        if (first == null) {
            throw new NotImplementedException("a question about the values of a list that read the row the list is"
                    + " of and nothing of the list's own is not supported yet");
        }
        return first;
    }

    /** The columns of the rows around {@code s} that its own condition says are equal to one of its {@code own}, each
     *  with that one. */
    private static Map<Read, SqlExpr.Column> ties(SqlSelect s, Set<String> own) {
        Map<Read, SqlExpr.Column> ties = new LinkedHashMap<>();
        for (SqlExpr part : Conditions.conjuncts(s.where())) {
            if (part instanceof SqlExpr.Call c && EqSame.isEquality(c)
                    && Conditions.ungrouped(c.args().get(0)) instanceof SqlExpr.Column a
                    && Conditions.ungrouped(c.args().get(1)) instanceof SqlExpr.Column b
                    && a.table() != null && b.table() != null && own.contains(a.table()) != own.contains(b.table())
                    && sameWholeNumbers(a, b)) {
                SqlExpr.Column outer = own.contains(a.table()) ? b : a;
                ties.putIfAbsent(new Read(java.util.Objects.requireNonNull(outer.table()), outer.name()),
                        outer == a ? b : a);
            }
        }
        return ties;
    }

    private static boolean sameWholeNumbers(SqlExpr.Column a, SqlExpr.Column b) {
        return a.type() instanceof TypeFact.Typed x && b.type() instanceof TypeFact.Typed y
                && x.type().equals(y.type()) && (x.type() == SqlType.Scalar.INTEGER
                        || x.type() == SqlType.Scalar.BIGINT || x.type() == SqlType.Scalar.HUGEINT);
    }

    /** Writes each tied column of the rows around as the select's own column it equals, at any depth. */
    private static final class Tied extends SqlRewriter {

        private final Map<Read, SqlExpr.Column> ties;
        private final Set<String> names = new HashSet<>();
        /** The selects inside that name a source as one of the tied columns' is named. */
        private final List<SqlSelect> hiding = new ArrayList<>();

        Tied(Map<Read, SqlExpr.Column> ties) {
            this.ties = ties;
            ties.forEach((outer, own) -> {
                names.add(outer.table());
                if (own.table() != null) {
                    names.add(own.table());
                }
            });
        }

        SqlExpr in(SqlExpr e) {
            return ties.isEmpty() ? e : rewriteExpr(e);
        }

        @Override
        protected SqlSelect enter(SqlSelect s) {
            if (!Collections.disjoint(names, OuterReads.aliases(s.from()))) {
                hiding.add(s);
            }
            return s;
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            return e instanceof SqlExpr.Column c && c.table() != null
                    && ties.get(new Read(c.table(), c.name())) instanceof SqlExpr.Column own ? own : e;
        }
    }

    /** Whether the nearest select around {@code entered} that gives one of {@code reads} is grouped, and
     *  {@code entered} stands where that select reads its groups: there the aggregate may be a group's own. */
    private boolean ofAGroup(Set<String> reads, SqlSelect entered) {
        SqlSelect inside = entered;
        for (Walked a : around) {
            if (!Collections.disjoint(reads, OuterReads.aliases(a.select().from()))) {
                return !a.select().groupBy().isEmpty() && !a.ofEachRow().contains(inside);
            }
            inside = a.select();
        }
        return false;
    }
}
