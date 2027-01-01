// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.sql.AliasPrefix;
import com.legend.sql.Conditions;
import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A QUESTION EACH ROW ASKS OF OTHER ROWS, how many there are or the greatest of their values, READ FROM A JOIN. It is
 * lowered as a subquery that reads the row. Where its rows are those with the row's own keys, the answers are worked out
 * once for every key and joined, and the questions asked of the same rows are one join:
 *
 * <pre>
 *   SELECT (SELECT SUM(p.age) FROM person AS p WHERE p.firm = f.id), (SELECT MAX(p.age) FROM person AS p
 *     WHERE p.firm = f.id) FROM firm AS f
 *
 *   SELECT q.agg_0, q.agg_1 FROM firm AS f LEFT JOIN (SELECT p.firm, SUM(p.age) AS agg_0, MAX(p.age) AS agg_1
 *     FROM person AS p GROUP BY p.firm) AS q ON q.firm = f.id
 * </pre>
 *
 * Asked ten questions of one list, DuckDB reads the list ten times for the first and once for the second. A question
 * whose rows are found otherwise stays the subquery it is.
 */
final class QuestionJoins extends SqlRewriter {

    /** The aliases of the rows a mapping ties to the row around them. */
    private final Set<String> tied;
    private final Supplier<String> alias;

    private QuestionJoins(Set<String> tied, Supplier<String> alias) {
        this.tied = tied;
        this.alias = alias;
    }

    /** Whether {@code q} asks a question: of rows a mapping ties to the row around it ({@code tied}, by alias). */
    static boolean asks(SqlQuery q, Set<String> tied) {
        return q instanceof SqlSelect s && !Collections.disjoint(OuterReads.aliases(s.from()), tied);
    }

    static SqlQuery of(SqlQuery q, Set<String> tied, Supplier<String> alias) {
        return tied.isEmpty() ? q : new QuestionJoins(tied, alias).rewrite(q);
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        return s.from() instanceof SqlSource.Dual ? s : new Asker(s).joined();
    }

    /** A select whose terms ask questions. */
    private final class Asker {

        private final SqlSelect s;
        private final Set<String> sources;
        private final Map<Rows, Joined> joins = new LinkedHashMap<>();

        /** Each group's key as it is written, by the same key read from the joins. */
        private final Map<SqlExpr, SqlExpr> keys = new HashMap<>();

        Asker(SqlSelect s) {
            this.s = s;
            this.sources = OuterReads.aliases(s.from());
        }

        SqlSelect joined() {
            boolean groups = !s.groupBy().isEmpty() || Fold.aggregatesWithoutKeys(s);
            SqlExpr where = s.where() == null ? null : read(s.where(), true);
            List<SqlExpr> groupBy = s.groupBy().stream().map(k -> read(k, true)).toList();
            for (int i = 0; i < groupBy.size(); i++) {
                keys.put(s.groupBy().get(i), groupBy.get(i));
            }
            List<SqlSelect.Projection> projections = s.projections().stream().map(p ->
                    new SqlSelect.Projection(read(p.expr(), !groups), p.alias(), p.out())).toList();
            SqlExpr having = s.having() == null ? null : read(s.having(), !groups);
            SqlExpr qualify = s.qualify() == null ? null : read(s.qualify(), !groups);
            List<SqlSelect.SortKey> orderBy = s.orderBy().stream().map(k -> new SqlSelect.SortKey(
                    read(k.expr(), !groups), k.ascending(), k.nullOrder(), k.outputName())).toList();
            if (joins.isEmpty()) {
                return s;
            }
            SqlSource from = s.from();
            for (Joined j : joins.values()) {
                from = new SqlSource.Join(from, j.source(), SqlSource.Join.Kind.LEFT, j.on());
            }
            return new SqlSelect(starred(projections), s.distinct(), from, where, groupBy, having, qualify, orderBy,
                    s.limit(), s.offset(), s.outputs());
        }

        /** The columns of the select's own sources, beside which come the joins'. */
        private List<SqlSelect.Projection> starred(List<SqlSelect.Projection> projections) {
            List<SqlSelect.Projection> out = new ArrayList<>();
            for (SqlSelect.Projection p : projections.isEmpty()
                    ? List.of(new SqlSelect.Projection(new SqlExpr.Star(null), null, null)) : projections) {
                if (p.expr() instanceof SqlExpr.Star star && star.table() == null) {
                    inOrder(s.from()).forEach(a -> out.add(new SqlSelect.Projection(new SqlExpr.Star(a), null, null)));
                } else {
                    out.add(p);
                }
            }
            return out;
        }

        /** {@code e}, each question in it read from a join; {@code ofRows}: it is worked out for each row, not for a
         *  group of them. */
        private SqlExpr read(SqlExpr e, boolean ofRows) {
            if (!ofRows && keys.get(e) instanceof SqlExpr key) {
                return key;
            }
            if (e instanceof SqlExpr.ScalarSubquery q) {
                return ofRows && q.subquery() instanceof SqlSelect asked && answered(asked) instanceof SqlExpr a ? a : e;
            }
            if (e instanceof SqlExpr.Lambda || e instanceof SqlExpr.StarExcept) {
                return e;
            }
            boolean below = ofRows || e instanceof SqlAgg.Reducer || e instanceof SqlExpr.OrderedListAgg
                    || e instanceof SqlExpr.JsonArrayAgg;
            return e.mapChildren(c -> read(c, below));
        }

        /** {@code asked}, where its rows are inner ones, each value they are found by read of them: what finds them is a
         *  condition on them then, and not one inside. */
        private SqlSelect withKeysOutside(SqlSelect asked) {
            if (!(asked.from() instanceof SqlSource.Subselect rows)) {
                return asked;
            }
            List<SqlExpr> found = new ArrayList<>();
            SqlQuery all;
            if (rows.inner() instanceof SqlUnion u && u.all()) {
                List<SqlQuery> branches = new ArrayList<>();
                List<List<Key>> keys = new ArrayList<>();
                for (SqlQuery branch : u.branches()) {
                    if (!(keyed(branch, keys) instanceof SqlSelect one)) {
                        return asked;
                    }
                    branches.add(one);
                }
                if (keys.stream().map(QuestionJoins::around).distinct().count() != 1) {
                    return asked;
                }
                all = SqlUnion.ofBranches(branches, true);
                found.addAll(conditions(rows.alias(), keys.getFirst()));
            } else {
                List<List<Key>> keys = new ArrayList<>();
                if (!(keyed(rows.inner(), keys) instanceof SqlSelect one)) {
                    return asked;
                }
                all = one;
                found.addAll(conditions(rows.alias(), keys.getFirst()));
            }
            if (asked.where() != null) {
                found.add(asked.where());
            }
            return asked.withFrom(new SqlSource.Subselect(all, rows.alias(), rows.frameName()))
                    .withWhere(Conditions.allOf(found.toArray(SqlExpr[]::new)));
        }

        /** {@code q} with the values its rows are found by among its columns, the keys added to {@code found}; null where it
         *  is not such a query. */
        private @Nullable SqlSelect keyed(SqlQuery q, List<List<Key>> found) {
            if (!(q instanceof SqlSelect s) || !asks(s, tied) || !OuterReads.of(s.from()).isEmpty()
                    || !s.groupBy().isEmpty() || s.having() != null || s.qualify() != null || !s.orderBy().isEmpty()
                    || s.limit() != null || s.offset() != null || s.projections().isEmpty()
                    || Fold.aggregatesWithoutKeys(s)) {
                return null;
            }
            Set<String> inside = OuterReads.aliases(s.from());
            Found by = found(s.where(), inside);
            if (by == null || by.keys().isEmpty()) {
                return null;
            }
            List<SqlSelect.Projection> columns = new ArrayList<>(s.projections());
            for (int i = 0; i < by.keys().size(); i++) {
                SqlExpr key = by.keys().get(i).inside();
                columns.add(new SqlSelect.Projection(key, KEY + i, new OutputCol(KEY + i,
                        ((TypeFact.Typed) key.type()).type(), true)));
            }
            found.add(by.keys());
            return s.withWhere(by.kept().isEmpty() ? null : Conditions.allOf(by.kept().toArray(SqlExpr[]::new)))
                    .withProjections(columns);
        }

        /** What {@code where} keeps the rows of {@code inside} by; null where it reads another row than by a key. */
        private @Nullable Found found(@Nullable SqlExpr where, Set<String> inside) {
            List<SqlExpr> kept = new ArrayList<>();
            List<Key> by = new ArrayList<>();
            for (SqlExpr c : where == null ? List.<SqlExpr>of() : Conditions.conjunctsAsWritten(where)) {
                if (inside.containsAll(OuterReads.of(c))) {
                    kept.add(c);
                } else if (key(c, inside) instanceof Key k) {
                    by.add(k);
                } else {
                    return null;
                }
            }
            return new Found(kept, by);
        }

        /** The value {@code question} gives, of the join that holds its rows' answers; null where no key finds its rows. */
        private @Nullable SqlExpr answered(SqlSelect question) {
            SqlSelect asked = withKeysOutside(question);
            if (asked == question && !asks(asked, tied) || !OuterReads.of(asked.from()).isEmpty()
                    || asked.distinct() || !asked.groupBy().isEmpty() || asked.having() != null || asked.qualify() != null
                    || !asked.orderBy().isEmpty() || asked.limit() != null || asked.offset() != null
                    || asked.projections().size() != 1) {
                return null;
            }
            // two questions of the same rows are told by their sources' places: each has names of its own for them
            Map<String, String> places = new LinkedHashMap<>();
            SqlSelect q = (SqlSelect) AliasPrefix.renamed(asked, a -> sources.contains(a) ? a
                    : places.computeIfAbsent(a, x -> "?" + places.size()));
            Set<String> inside = OuterReads.aliases(q.from());
            SqlExpr value = q.projections().getFirst().expr();
            Found by = found(q.where(), inside);
            if (by == null || by.keys().isEmpty() || !ofAggregates(value, inside)) {
                return null;
            }
            return joins.computeIfAbsent(new Rows(q.from(), by.kept(), by.keys()), r -> new Joined(alias.get(), r, places))
                    .read(value);
        }

        /** {@code c} as a key. The two sides are of one type: of two, several values of the rows may equal one of the row's,
         *  which would come back once for each. */
        private @Nullable Key key(SqlExpr c, Set<String> inside) {
            if (!(Conditions.ungrouped(c) instanceof SqlExpr.Call eq) || !EqSame.isEqualityOrNullSafe(eq)) {
                return null;
            }
            SqlExpr a = eq.args().get(0);
            SqlExpr b = eq.args().get(1);
            SqlExpr of = inside.containsAll(OuterReads.of(a)) && sources.containsAll(OuterReads.of(b)) ? a
                    : inside.containsAll(OuterReads.of(b)) && sources.containsAll(OuterReads.of(a)) ? b : null;
            if (of == null || !ofOneType(a, b) || asks(a) || asks(b)) {
                return null;
            }
            return new Key(of, eq.fn(), of == a ? b : a);
        }
    }

    private static boolean ofOneType(SqlExpr a, SqlExpr b) {
        return a.type() instanceof TypeFact.Typed x && b.type() instanceof TypeFact.Typed y
                && (x.type().equals(y.type()) && x.type() != SqlType.Scalar.JSON || whole(x.type()) && whole(y.type()));
    }

    private static boolean whole(SqlType t) {
        return t == SqlType.Scalar.INTEGER || t == SqlType.Scalar.BIGINT || t == SqlType.Scalar.HUGEINT;
    }

    private static boolean asks(SqlExpr e) {
        return e instanceof SqlExpr.ScalarSubquery || e instanceof SqlExpr.Exists || e instanceof SqlExpr.InSubquery
                || e instanceof SqlExpr.Quantified || e.children().stream().anyMatch(QuestionJoins::asks);
    }

    /** Whether {@code e} is worked out from aggregates of the rows of {@code inside}, one at least, and from nothing else
     *  of theirs. With no aggregate a question has no answer where it finds no row, and a join's columns cannot say so. */
    private static boolean ofAggregates(SqlExpr e, Set<String> inside) {
        return onlyAggregates(e, inside) && anAggregate(e);
    }

    private static boolean anAggregate(SqlExpr e) {
        return e instanceof SqlAgg.Reducer || e.children().stream().anyMatch(QuestionJoins::anAggregate);
    }

    private static boolean onlyAggregates(SqlExpr e, Set<String> inside) {
        return switch (e) {
            case SqlAgg.Reducer r -> r.type() instanceof TypeFact.Typed && inside.containsAll(OuterReads.of(r));
            case SqlExpr.Column c -> false;
            case SqlExpr.Star s -> false;
            case SqlExpr.StarExcept s -> false;
            case SqlExpr.WindowCall w -> false;
            case SqlExpr.OrderedListAgg o -> false;
            case SqlExpr.JsonArrayAgg j -> false;
            case SqlExpr.ScalarSubquery q -> false;
            case SqlExpr.Exists q -> false;
            case SqlExpr.InSubquery q -> false;
            case SqlExpr.Quantified q -> false;
            case SqlExpr.Lambda l -> false;
            default -> e.children().stream().allMatch(c -> onlyAggregates(c, inside));
        };
    }

    private static List<String> inOrder(SqlSource s) {
        if (s instanceof SqlSource.Join j) {
            List<String> both = new ArrayList<>(inOrder(j.left()));
            both.addAll(inOrder(j.right()));
            return both;
        }
        return List.of(s.alias());
    }

    /** What each key compares with, and how: the same for every list of rows that are found alike. */
    private static List<Object> around(List<Key> keys) {
        return keys.stream().<Object>map(k -> List.of(k.equality(), k.around())).toList();
    }

    /** That each row of {@code rows} is found by {@code keys}, read of it. */
    private static List<SqlExpr> conditions(String rows, List<Key> keys) {
        List<SqlExpr> out = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) {
            Key k = keys.get(i);
            out.add(SqlExpr.Call.of(k.equality(), SqlExpr.Column.of(rows, new OutputCol(KEY + i,
                    ((TypeFact.Typed) k.inside().type()).type(), true)), k.around()));
        }
        return out;
    }

    /** What the keys of inner rows are called among their columns. */
    private static final String KEY = "k_";

    /** The conditions some rows are kept by, and the keys they are found by. */
    private record Found(List<SqlExpr> kept, List<Key> keys) {
    }

    /** {@code inside}, of a row asked about, equals {@code around}, of the row that asks. */
    private record Key(SqlExpr inside, SqlFn equality, SqlExpr around) {
    }

    /** The rows some questions are asked of: {@code kept} of {@code from}, found by {@code keys}. */
    private record Rows(SqlSource from, List<SqlExpr> kept, List<Key> keys) {
    }

    /** The answers to the questions asked of some rows, a row for each key. */
    private static final class Joined {

        private final String alias;
        private final Rows rows;
        private final Map<String, String> names = new HashMap<>();
        private final List<SqlSelect.Projection> columns = new ArrayList<>();
        private final Set<String> taken = new HashSet<>();
        private final Map<SqlExpr, SqlExpr> reads = new HashMap<>();

        private Joined(String alias, Rows rows, Map<String, String> places) {
            this.alias = alias;
            this.rows = rows;
            places.forEach((name, place) -> names.put(place, name));
            rows.keys().forEach(this::key);
        }

        private SqlExpr key(Key k) {
            return column(k.inside() instanceof SqlExpr.Column c ? c.name() : "k", k.inside());
        }

        SqlExpr on() {
            return Conditions.allOf(rows.keys().stream().map(k -> SqlExpr.Call.of(k.equality(), key(k), k.around()))
                    .toArray(SqlExpr[]::new));
        }

        /** {@code value} by the join's columns: over no rows a count is none, any other aggregate nothing. */
        SqlExpr read(SqlExpr value) {
            if (value instanceof SqlAgg.Reducer r) {
                SqlExpr read = column("agg", r);
                return r.fn() == SqlAgg.Fn.COUNT ? SqlExpr.Call.of(SqlFn.COALESCE, read, new SqlExpr.IntLit(0)) : read;
            }
            return value.mapChildren(this::read);
        }

        private SqlExpr column(String name, SqlExpr e) {
            SqlExpr read = reads.get(e);
            if (read == null) {
                String own = name;
                for (int i = 1; !taken.add(own); i++) {
                    own = name + "_" + i;
                }
                OutputCol out = new OutputCol(own, ((TypeFact.Typed) e.type()).type(), true);
                columns.add(new SqlSelect.Projection(e, e instanceof SqlExpr.Column c && c.name().equals(own) ? null : own,
                        out));
                read = SqlExpr.Column.of(alias, out);
                reads.put(e, read);
            }
            return read;
        }

        SqlSource source() {
            SqlSelect grouped = SqlSelect.starOf(rows.from())
                    .withWhere(rows.kept().isEmpty() ? null : Conditions.allOf(rows.kept().toArray(SqlExpr[]::new)))
                    .withGroupBy(rows.keys().stream().map(Key::inside).toList()).withProjections(columns);
            return new SqlSource.Subselect(AliasPrefix.renamed(grouped, place -> names.getOrDefault(place, place)),
                    alias, null);
        }
    }
}
