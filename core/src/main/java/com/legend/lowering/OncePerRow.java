// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.sql.Conditions;
import com.legend.sql.OuterReads;
import com.legend.sql.OutputCol;
import com.legend.sql.SourceLabels;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/**
 * A VALUE A SELECT WRITES MORE THAN ONCE FOR A ROW, COMPUTED ONCE (docs/designs/2026-12-21-compute-once-per-row.md).
 * A let, an argument and a library function's working value are written at each place that reads them, so a formula
 * grows with each reader, and again with each reader of that. Where a value's copies in one select cost more than the
 * fold's budget, it becomes a column of a select below, and each copy reads the column:
 * {@code SELECT f(v, v) FROM t} is {@code SELECT f(t1.__v0, t1.__v0) FROM (SELECT v AS __v0 FROM t) AS t1}.
 * {@link LetBinding} does this for a select with no FROM.
 *
 * <p>A value is computed on the rows that compute it now and on no other ({@link EvaluatedOn}), so no answer and no error
 * moves: where every row does, the column is the value; where a CASE decides, it is the value under the same tests and
 * NULL on the other rows ({@code CASE WHEN x > 0 THEN ln(x) END}); where the text does not tell which rows do, the copies
 * stay.
 */
final class OncePerRow extends SqlRewriter {

    /** The alias a read of a computed value carries until its level has one: no source's (they are t0..tN). */
    private static final String ONCE = "once per row";

    /** The aliases the steps of the statement's recursions read. A database limits where a step may read its recursion,
     *  so a step stays the select it is written as. */
    private final Set<String> steps;
    private final Supplier<String> alias;
    /** The number of the next value's column. */
    private final int[] next = {0};

    private OncePerRow(SqlQuery statement, Supplier<String> alias) {
        this.steps = stepAliases(statement);
        this.alias = alias;
    }

    /** {@code q}, a lowered statement with its unread columns pruned, each such value in it computed once; {@code q}
     *  itself where there is none. */
    static SqlQuery of(SqlQuery q, Supplier<String> alias) {
        if (withinBudget(q)) {
            return q;
        }
        SqlQuery once = new OncePerRow(q, alias).rewrite(q);
        // a star written out as its columns relabels them for its readers, and lists some that none reads
        return once == q ? q : SubselectPrune.prune(SourceLabels.of(once), true);
    }

    @Override
    protected SqlQuery select(SqlSelect s) {
        if (withinBudget(s) || !splits(s)) {
            return s;
        }
        List<Source> sources = sources(s.from());
        ExprPool pool = new ExprPool(aliases(sources));
        SqlSelect at = rowTerms(s, (e, everyRow) -> pool.one(e));
        Set<SqlExpr> costly = Collections.newSetFromMap(new IdentityHashMap<>());
        costly(terms(at), pool).forEach(c -> costly.add(c.value()));
        if (costly.isEmpty()) {
            return s;
        }
        // a value a condition writes is computed for the rows that pass the conditions before it; a value none writes,
        // for the rows that pass them all
        List<SqlExpr> conditions = at.where() == null ? List.of()
                : safeFirst(Conditions.conjunctsAsWritten(at.where()), costly, pool);
        int all = conditions.size();
        for (int i = 0; i <= all; i++) {
            if (i < all && !writes(conditions.get(i), costly)) {
                continue;
            }
            SqlSelect above = rowTerms(at.withWhere(allOf(conditions.subList(i, all))), (e, everyRow) -> pool.one(e));
            SqlSelect split = once(above, allOf(conditions.subList(0, i)), sources, pool);
            if (split != null) {
                return i == all ? split : select(split);
            }
        }
        return s;
    }

    /** {@code conditions}, those that write no costly value and cannot raise first. A database may test a filter's
     *  conditions in any order, and most test the cheapest first: a row it drops there must compute no value here. */
    private static List<SqlExpr> safeFirst(List<SqlExpr> conditions, Set<SqlExpr> costly, ExprPool pool) {
        Predicate<SqlExpr> safe = c -> !writes(c, costly) && pool.fact(c).movable() && !LetBinding.canRaise(c);
        return Stream.concat(conditions.stream().filter(safe), conditions.stream().filter(safe.negate())).toList();
    }

    /** The aliases the terms of a select over {@code sources} read, the values' own included. */
    private static Set<String> aliases(List<Source> sources) {
        Set<String> out = new HashSet<>();
        out.add(ONCE);
        sources.forEach(s -> out.add(s.alias()));
        return out;
    }

    private static @Nullable SqlExpr allOf(List<SqlExpr> conditions) {
        return conditions.isEmpty() ? null : Conditions.allOf(conditions.toArray(new SqlExpr[0]));
    }

    private static boolean writes(SqlExpr e, Set<SqlExpr> values) {
        return values.contains(e) || e.children().stream().anyMatch(c -> writes(c, values));
    }

    /** A value computed once: the column that holds it, the expression the column computes (the value, or a CASE around
     *  it), and what its copies cost beyond that. */
    private record Bound(String column, SqlExpr value, SqlExpr computed, long saving) {
    }

    /** {@code above} over a select of its FROM's rows that pass {@code below}, which computes what the row terms of
     *  {@code above} repeat, the costliest first. Null where nothing is worth it. */
    private @Nullable SqlSelect once(SqlSelect above, @Nullable SqlExpr below, List<Source> sources, ExprPool pool) {
        SqlSelect at = above;
        List<Bound> bound = new ArrayList<>();
        for (Bound b = costliest(at, bound, pool); b != null; b = costliest(at, bound, pool)) {
            SqlExpr value = b.value();
            SqlExpr read = pool.one(read(ONCE, b.column(), value));
            Map<SqlExpr, SqlExpr> done = new IdentityHashMap<>();
            at = rowTerms(at, (e, everyRow) -> pool.reading(e, value, read, done));
            bound.replaceAll(o -> new Bound(o.column(), o.value(), pool.reading(o.computed(), value, read, done),
                    o.saving()));
            bound.add(b);
        }
        return bound.isEmpty() ? null : split(at, below, bound, sources);
    }

    // ── what a row evaluates ──

    /** What a pass does at one expression a select evaluates for a row; {@code everyRow} where no clause of the select
     *  keeps a row of its FROM from it. */
    @FunctionalInterface
    private interface RowTerm {
        SqlExpr at(SqlExpr e, boolean everyRow);
    }

    private record Term(SqlExpr e, boolean everyRow) {
    }

    private static List<Term> terms(SqlSelect s) {
        List<Term> out = new ArrayList<>();
        rowTerms(s, (e, everyRow) -> {
            out.add(new Term(e, everyRow));
            return e;
        });
        return out;
    }

    /** {@code s} with {@code f} at each expression it evaluates for a row. A select that aggregates evaluates for a row
     *  its WHERE, its keys and its aggregates' arguments; the rest it evaluates for a group. A LIMIT keeps no row from
     *  a projection: the fold computes what follows a truncation in a select above it ({@link Fold#extendFolds}). */
    private static SqlSelect rowTerms(SqlSelect s, RowTerm f) {
        boolean kept = s.where() == null;
        boolean shown = kept && s.qualify() == null;
        boolean groups = aggregates(s);
        UnaryOperator<SqlExpr> ofGroup = e -> perGroup(e, s.groupBy(), x -> f.at(x, kept));
        List<SqlSelect.Projection> ps = mapList(s.projections(), p -> {
            if (p.expr() instanceof SqlExpr.Star || p.expr() instanceof SqlExpr.StarExcept) {
                return p;
            }
            SqlExpr e = groups ? ofGroup.apply(p.expr()) : f.at(p.expr(), shown);
            return e == p.expr() ? p : named(p, e);
        });
        SqlExpr where = s.where() == null ? null : f.at(s.where(), true);
        List<SqlExpr> keys = mapList(s.groupBy(), k -> f.at(k, kept));
        SqlExpr having = s.having() == null ? null : ofGroup.apply(s.having());
        SqlExpr qualify = s.qualify() == null ? null : groups ? ofGroup.apply(s.qualify()) : f.at(s.qualify(), kept);
        List<SqlSelect.SortKey> order = mapList(s.orderBy(), k -> {
            SqlExpr e = groups ? ofGroup.apply(k.expr()) : f.at(k.expr(), shown);
            return e == k.expr() ? k : new SqlSelect.SortKey(e, k.ascending(), k.nullOrder(), k.outputName());
        });
        return ps == s.projections() && where == s.where() && keys == s.groupBy() && having == s.having()
                && qualify == s.qualify() && order == s.orderBy() ? s
                : new SqlSelect(ps, s.distinct(), s.from(), where, keys, having, qualify, order, s.limit(), s.offset(),
                        s.outputs());
    }

    /** {@code e}, evaluated for a group, with {@code f} at what it evaluates for a row: a copy of a key, and an
     *  aggregate's arguments. */
    private static SqlExpr perGroup(SqlExpr e, List<SqlExpr> keys, UnaryOperator<SqlExpr> f) {
        if (keys.contains(e)) {
            return f.apply(e);
        }
        return e instanceof SqlAgg.Reducer || e instanceof SqlExpr.OrderedListAgg || e instanceof SqlExpr.JsonArrayAgg
                ? e.mapChildren(f) : e.mapChildren(c -> perGroup(c, keys, f));
    }

    private static boolean aggregates(SqlSelect s) {
        return !s.groupBy().isEmpty() || s.having() != null || anyTerm(s, SqlAgg::aggregatesSelect);
    }

    /** Whether {@code test} holds of a projection, the QUALIFY or a sort key of {@code s}. */
    private static boolean anyTerm(SqlSelect s, Predicate<SqlExpr> test) {
        return s.projections().stream().anyMatch(p -> test.test(p.expr()))
                || s.qualify() != null && test.test(s.qualify())
                || s.orderBy().stream().anyMatch(k -> test.test(k.expr()));
    }

    /** {@code p} over {@code e}, named as it was: a projection with no alias is named by the column it reads. */
    private static SqlSelect.Projection named(SqlSelect.Projection p, SqlExpr e) {
        String name = p.outputName() != null ? p.outputName() : p.out() != null ? p.out().name() : null;
        boolean saysIt = p.alias() != null || !(e instanceof SqlExpr.Column c) || c.name().equals(name);
        return new SqlSelect.Projection(e, saysIt ? p.alias() : name, p.out());
    }

    /** Whether each select of {@code q} is {@link #withinBudget(SqlSelect)}, as most statements' are. */
    private static boolean withinBudget(SqlQuery q) {
        boolean[] within = {true};
        new SqlRewriter() {
            @Override
            protected SqlQuery select(SqlSelect s) {
                within[0] = within[0] && withinBudget(s);
                return s;
            }
        }.rewrite(q);
        return within[0];
    }

    /** Whether the row terms of {@code s} are together too small for copies in them to cost more than the budget. */
    private static boolean withinBudget(SqlSelect s) {
        int[] left = {Fold.Budget.BLOAT};
        rowTerms(s, (e, everyRow) -> {
            spend(e, left);
            return e;
        });
        return left[0] >= 0;
    }

    private static void spend(SqlExpr e, int[] left) {
        left[0]--;
        for (SqlExpr c : e.children()) {
            if (left[0] < 0) {
                return;
            }
            spend(c, left);
        }
    }

    // ── which value ──

    /** A value whose copies cost more than the budget, and what they cost. */
    private record Costly(SqlExpr value, long saving) {
    }

    /** The values {@code terms} write that a column may hold and whose copies cost more than the budget, the costliest
     *  first. */
    private static List<Costly> costly(List<Term> terms, ExprPool pool) {
        Map<SqlExpr, Long> copies = pool.copies(terms.stream().map(Term::e).toList());
        List<Costly> out = new ArrayList<>();
        for (SqlExpr e : pool.partsFirst()) {
            long saving = (copies.getOrDefault(e, 0L) - 1) * (pool.fact(e).size() - 1);
            if (saving > Fold.Budget.BLOAT && pool.fact(e).movable() && plainColumn(e)) {
                out.add(new Costly(e, saving));
            }
        }
        out.sort(Comparator.comparingLong(Costly::saving).reversed());   // a tie keeps the order of the text
        return out;
    }

    /** The costliest value of {@code at}'s row terms and of {@code bound}'s columns that can be computed once, or null
     *  where none can. */
    private @Nullable Bound costliest(SqlSelect at, List<Bound> bound, ExprPool pool) {
        List<Term> terms = terms(at);
        bound.forEach(b -> terms.add(new Term(b.computed(), true)));
        for (Costly c : costly(terms, pool)) {
            SqlExpr value = c.value();
            Map<SqlExpr, EvaluatedOn> done = new IdentityHashMap<>();
            EvaluatedOn rows = EvaluatedOn.Plain.NONE;
            for (Term t : terms) {
                EvaluatedOn here = EvaluatedOn.of(t.e(), value, test -> pool.fact(test).movable(), done);
                rows = EvaluatedOn.either(rows, t.everyRow() || here == EvaluatedOn.Plain.NONE
                        ? here : EvaluatedOn.Plain.UNTOLD);
            }
            SqlExpr column = rows.column(value);
            if (column == null || needs(rows.condition(), value, bound,
                    Collections.newSetFromMap(new IdentityHashMap<>()))) {
                continue;
            }
            SqlExpr computed = pool.one(column);
            long conditions = pool.fact(computed).size() - pool.fact(value).size();
            if (c.saving() - conditions > Fold.Budget.BLOAT) {
                return new Bound("__v" + next[0]++, value, computed, c.saving() - conditions);
            }
        }
        return null;
    }

    /** Whether {@code e} evaluates {@code v}, itself or through the columns it reads: a condition that does cannot pick
     *  the rows {@code v} is computed on. */
    private static boolean needs(SqlExpr e, SqlExpr v, List<Bound> bound, Set<SqlExpr> seen) {
        if (e == v) {
            return true;
        }
        return seen.add(e) && (e.children().stream().anyMatch(c -> needs(c, v, bound, seen))
                || e instanceof SqlExpr.Column c && ONCE.equals(c.table()) && bound.stream()
                        .anyMatch(b -> b.column().equals(c.name()) && needs(b.computed(), v, bound, seen)));
    }

    /** Whether {@code e} is a value a plain column holds as it is: a scalar, no list, struct, JSON or tagged value,
     *  whose form the expression around it reads, and no condition of several parts. */
    private static boolean plainColumn(SqlExpr e) {
        return !(e instanceof SqlExpr.Group) && !severalTests(e) && e.type() instanceof TypeFact.Typed t
                && switch (t.type()) {
            case SqlType.Decimal d -> true;
            case SqlType.Scalar s -> switch (s) {
                case BOOLEAN, INTEGER, BIGINT, HUGEINT, DOUBLE, VARCHAR, DATE, TIMESTAMP, TIMESTAMPTZ, TIME -> true;
                case JSON, TEMPORAL_TEXT, DECIMAL_TEXT -> false;
            };
            default -> false;
        };
    }

    /** Whether {@code e} is an AND or an OR, or a negation of one. DuckDB and SQLite stop at the part that decides it
     *  where it is a test, and compute every part where it is a column. */
    private static boolean severalTests(SqlExpr e) {
        return e instanceof SqlExpr.Group g ? severalTests(g.inner())
                : e instanceof SqlExpr.Call c && (c.fn() == SqlFn.AND || c.fn() == SqlFn.OR
                        || c.fn() == SqlFn.NOT && severalTests(c.args().getFirst()));
    }

    // ── the select below ──

    /** A column a FROM gives, with the alias it is read under. */
    private record Source(String alias, OutputCol column) {
    }

    /** What {@code from} gives, in the order a star lists it, each column nullable where a join pads it. */
    private static List<Source> sources(SqlSource from) {
        List<String> aliases = new ArrayList<>();
        aliasOfEach(from, aliases);
        List<Source> out = new ArrayList<>(aliases.size());
        for (int i = 0; i < aliases.size(); i++) {
            out.add(new Source(aliases.get(i), from.outputs().get(i)));
        }
        return out;
    }

    private static void aliasOfEach(SqlSource from, List<String> into) {
        if (from instanceof SqlSource.Join j) {
            aliasOfEach(j.left(), into);
            aliasOfEach(j.right(), into);
        } else {
            from.outputs().forEach(o -> into.add(from.alias()));
        }
    }

    /** Whether the rows {@code s} reads can be a select of their own, their columns passed on by name. */
    private boolean splits(SqlSelect s) {
        return splits(s.from()) && !Fold.unnestInProjections(s)
                && !(aggregates(s) && anyTerm(s, OncePerRow::windows));   // a window there reads the groups
    }

    private static boolean windows(SqlExpr e) {
        return e instanceof SqlExpr.WindowCall || e.children().stream().anyMatch(OncePerRow::windows);
    }

    private boolean splits(SqlSource from) {
        return switch (from) {
            case SqlSource.Join j -> splits(j.left()) && splits(j.right());
            case SqlSource.Table t -> passes(t);
            case SqlSource.Subselect q -> passes(q);
            case SqlSource.Cte c -> passes(c);
            case SqlSource.Held h -> passes(h);
            case SqlSource.Deployed d -> passes(d);
            case SqlSource.Values v -> passes(v);
            case SqlSource.RawSql r -> passes(r);
            case SqlSource.Dual d -> false;   // LetBinding's
            // read in its own select's shape: a payload's records, a list's places, a grid's or a pivot's columns
            case SqlSource.SourceUrl u -> false;
            case SqlSource.ListElements l -> false;
            case SqlSource.GridReport g -> false;
            case SqlSource.Catalog c -> false;
            case SqlSource.Pivot p -> false;
            case SqlSource.Unpivot u -> false;   // a dialect's, written after this
        };
    }

    private boolean passes(SqlSource from) {
        return !from.outputs().isEmpty() && !steps.contains(from.alias())
                && from.outputs().stream().noneMatch(o -> o.origin() == OutputCol.Origin.PER_KEY);
    }

    private static Set<String> stepAliases(SqlQuery q) {
        Set<String> out = new HashSet<>();
        new SqlRewriter() {
            @Override
            protected SqlQuery with(SqlWith w) {
                for (SqlWith.Cte c : w.recursive() ? w.ctes() : List.<SqlWith.Cte>of()) {
                    for (SqlQuery branch : c.query() instanceof SqlUnion u ? u.branches() : List.of(c.query())) {
                        List<SqlSource> read = sourcesIn(branch);
                        if (read.stream().anyMatch(r -> r instanceof SqlSource.Cte x && x.name().equals(c.name()))) {
                            read.forEach(r -> out.add(r.alias()));
                        }
                    }
                }
                return w;
            }
        }.rewrite(q);
        return out;
    }

    /** Each aliased source {@code q} reads, at every depth. */
    private static List<SqlSource> sourcesIn(SqlQuery q) {
        List<SqlSource> out = new ArrayList<>();
        new SqlRewriter() {
            @Override
            protected SqlSource source(SqlSource s) {
                if (!(s instanceof SqlSource.Join) && !(s instanceof SqlSource.Dual)) {
                    out.add(s);
                }
                return s;
            }
        }.rewrite(q);
        return out;
    }

    /** {@code at}, whose terms read {@code bound}'s columns, over the selects that compute them for the rows that pass
     *  {@code below}, a value one level above the values it reads. Null where a column cannot be passed on by its name,
     *  or where passing the columns on costs what the values save. */
    private @Nullable SqlSelect split(SqlSelect at, @Nullable SqlExpr below, List<Bound> bound,
            List<Source> sources) {
        SqlSelect listed = listed(at, sources);
        if (listed == null) {
            return null;
        }
        List<List<Bound>> levels = levels(bound);
        List<String> aliases = levels.stream().map(l -> alias.get()).toList();
        Passed passed = new Passed(sources, bound);
        SqlSelect outer = new Above(passed, aliases.getLast()).terms(listed);
        List<List<SqlSelect.Projection>> computed = new ArrayList<>();
        for (int level = 0; level < levels.size(); level++) {
            List<SqlSelect.Projection> columns = new ArrayList<>();
            for (Bound b : levels.get(level)) {
                SqlExpr e = level == 0 ? b.computed() : new Above(passed, aliases.get(level - 1)).term(b.computed());
                TypeFact.Typed t = typed(b.computed());
                columns.add(new SqlSelect.Projection(e, b.column(), new OutputCol(b.column(), t.type(), t.nullable())));
            }
            computed.add(columns);
        }
        long saved = bound.stream().mapToLong(Bound::saving).sum();
        if (!passed.nameless.isEmpty() || saved <= Fold.Budget.BLOAT + passed.columns.size()) {
            return null;
        }
        List<SqlSelect.Projection> lowest = new ArrayList<>();
        passed.columns.forEach((s, out) -> lowest.add(
                new SqlSelect.Projection(SqlExpr.Column.of(s.alias(), s.column()), out.name(), out)));
        lowest.addAll(computed.getFirst());
        SqlSelect level = new SqlSelect(lowest, false, at.from(), below, List.of(), null, null, List.of(), null, null,
                List.of());
        // a derived table that reads a row around it: not every database lets one
        if (OuterReads.in(level)) {
            return null;
        }
        for (int i = 1; i < levels.size(); i++) {
            SqlSource under = new SqlSource.Subselect(level, aliases.get(i - 1), null);
            List<SqlSelect.Projection> columns = new ArrayList<>();
            under.outputs().forEach(c -> columns.add(passing(new Source(under.alias(), c))));
            columns.addAll(computed.get(i));
            level = new SqlSelect(columns, false, under, null, List.of(), null, null, List.of(), null, null, List.of());
        }
        return outer.withFrom(new SqlSource.Subselect(level, aliases.getLast(), null));
    }

    /** A read of {@code table}'s column {@code name}, which holds {@code value}. */
    private static SqlExpr.Column read(String table, String name, SqlExpr value) {
        TypeFact.Typed t = typed(value);
        return SqlExpr.Column.of(table, name, t.type(), t.nullable(), OutputCol.Origin.DERIVED);
    }

    private static TypeFact.Typed typed(SqlExpr e) {
        if (e.type() instanceof TypeFact.Typed t) {
            return t;
        }
        throw new IllegalStateException("a column with no type: " + e);
    }

    /** {@code s} with each star written as the columns it passes on; null where a star names them otherwise. */
    private static @Nullable SqlSelect listed(SqlSelect s, List<Source> sources) {
        List<SqlSelect.Projection> ps = new ArrayList<>();
        if (s.projections().isEmpty()) {
            if (s.outputs().size() != sources.size()) {
                return null;
            }
            for (int i = 0; i < sources.size(); i++) {
                OutputCol column = s.outputs().get(i);
                if (!column.name().equals(sources.get(i).column().name())) {
                    return null;
                }
                ps.add(passing(new Source(sources.get(i).alias(), column)));
            }
        }
        for (SqlSelect.Projection p : s.projections()) {
            if (p.expr() instanceof SqlExpr.Star star) {
                sources.stream().filter(c -> star.table() == null || star.table().equals(c.alias()))
                        .forEach(c -> ps.add(passing(c)));
            } else if (p.expr() instanceof SqlExpr.StarExcept) {
                return null;
            } else {
                ps.add(p);
            }
        }
        return s.withProjections(ps);
    }

    private static SqlSelect.Projection passing(Source c) {
        return new SqlSelect.Projection(SqlExpr.Column.of(c.alias(), c.column()), c.column().name(), c.column());
    }

    /** {@code bound} by level, the lowest first: each value above every value its column reads. */
    private static List<List<Bound>> levels(List<Bound> bound) {
        List<List<Bound>> levels = new ArrayList<>();
        Set<String> below = new HashSet<>();
        while (below.size() < bound.size()) {
            List<Bound> level = bound.stream()
                    .filter(b -> !below.contains(b.column()) && below.containsAll(valuesRead(b.computed()))).toList();
            if (level.isEmpty()) {
                throw new IllegalStateException("values computed once read one another: " + bound);
            }
            level.forEach(b -> below.add(b.column()));
            levels.add(level);
        }
        return levels;
    }

    private static Set<String> valuesRead(SqlExpr e) {
        Set<String> out = new HashSet<>();
        if (e instanceof SqlExpr.Column c && ONCE.equals(c.table())) {
            out.add(c.name());
        }
        e.children().forEach(c -> out.addAll(valuesRead(c)));
        return out;
    }

    /** The columns of the FROM that what stands above the select below reads, each passed on by a name of its own. */
    private static final class Passed {
        private final Map<String, Map<String, Source>> sources = new HashMap<>();
        private final Set<String> taken = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        /** Each column passed on, with its name and type there. */
        private final Map<Source, OutputCol> columns = new LinkedHashMap<>();
        /** What is read that no name passes on: the rows' own order, a star, a column its source does not declare. */
        private final List<SqlExpr> nameless = new ArrayList<>();

        Passed(List<Source> from, List<Bound> bound) {
            from.forEach(s -> sources.computeIfAbsent(s.alias(), a -> new HashMap<>())
                    .putIfAbsent(s.column().name(), s));
            bound.forEach(b -> taken.add(b.column()));
        }

        private OutputCol named(Source s) {
            String name = s.column().name();
            for (int i = 0; !taken.add(name); i++) {
                name = "__c" + i;   // two sources' columns of one name
            }
            return new OutputCol(name, s.column().type(), s.column().nullable());
        }
    }

    /** What stands above the select {@code to}: its reads of the FROM's columns and of the values are reads of it. */
    private static final class Above extends SqlRewriter {
        private final Passed passed;
        private final String to;

        Above(Passed passed, String to) {
            this.passed = passed;
            this.to = to;
        }

        SqlExpr term(SqlExpr e) {
            return rewriteExpr(e);
        }

        /** {@code s}'s terms, its FROM left to the caller. */
        SqlSelect terms(SqlSelect s) {
            SqlSelect own = s.withFrom(new SqlSource.Dual());
            if (!(rewrite(own) instanceof SqlSelect moved)) {
                throw new IllegalStateException("a select's terms are a select");
            }
            List<SqlSelect.Projection> ps = new ArrayList<>();
            for (int i = 0; i < own.projections().size(); i++) {
                ps.add(named(own.projections().get(i), moved.projections().get(i).expr()));
            }
            return moved.withProjections(ps);
        }

        @Override
        protected SqlExpr expr(SqlExpr e) {
            return switch (e) {
                case SqlExpr.Column c when ONCE.equals(c.table()) -> read(to, c.name(), c);
                case SqlExpr.Column c when passed.sources.get(c.table()) instanceof Map<String, Source> from -> {
                    Source s = from.get(c.name());
                    if (s == null) {
                        yield nameless(c);
                    }
                    OutputCol at = passed.columns.computeIfAbsent(s, passed::named);
                    yield c.type() instanceof TypeFact.Typed ? read(to, at.name(), c) : SqlExpr.Column.of(to, at);
                }
                // a lambda's parameter and a sort's output name are DERIVED
                case SqlExpr.Column c when c.table() == null && c.origin() != OutputCol.Origin.DERIVED -> nameless(c);
                case SqlExpr.RowOrder r when r.table() == null || passed.sources.containsKey(r.table()) -> nameless(r);
                case SqlExpr.Star s when s.table() != null && passed.sources.containsKey(s.table()) -> nameless(s);
                default -> e;
            };
        }

        private SqlExpr nameless(SqlExpr e) {
            passed.nameless.add(e);
            return e;
        }
    }
}
