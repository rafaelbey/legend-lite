// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedSort;
import com.legend.compiler.spec.typed.TypedSortBy;
import com.legend.lowering.Resolvers.Resolution;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlUnion;

import java.util.ArrayList;
import java.util.List;

/**
 * ORDER BY lowering — the sort family, split out of {@link Lowerer}
 * whole (the {@code Pivots.lower(this, …)} collaborator pattern; the
 * shape guardrail's real-split rule): {@code sort(SortInfo)} resolves
 * column-name keys into the base select (isolating on an unfoldable
 * ref), {@code sortBy} lowers a per-row key LAMBDA expression, and the
 * bare single-column {@code sort()} is natural ascending order. A graph's
 * envelope states the order asked of its rows itself ({@link #apart}).
 */
public final class Sorts {

    private Sorts() {
    }

    static SqlSelect sort(Lowerer lw, TypedSort s) {
        SqlSelect src = lw.relation(s.source());
        SqlSelect base = Fold.sortFolds(src) ? src : lw.isolate(src);
        List<SqlSelect.SortKey> keys = new ArrayList<>(s.keys().size());
        for (TypedSort.TypedSortKey k : s.keys()) {
            SqlExpr e = Fold.resolveInto(base, k.column());
            if (e == null || !Fold.referencesColumn(e)) {
                base = lw.isolate(base);
                return sortOnto(base, s, src);
            }
            // engine TEXT spells the OUTPUT column (order by "name" asc);
            // execution renders e — sortBy stays physical in both
            keys.add(new SqlSelect.SortKey(e, k.ascending(), nullsOf(k, true),
                    k.column()));
        }
        keys.addAll(carried(src, base, keys));
        return base.withOrderBy(keys);
    }

    /** Whether {@link #isolateOrdered} carries the ORDER BY of {@code src}
     * onto the select over it (an ordered subselect orders nothing outside
     * it): every key read by a name {@code src} shows it under ({@link
     * #carriedName}); not an expression key nor a value {@code src} does not
     * show (IQ island, 2026-10-16, the landing's review). */
    static boolean keepsOrder(SqlSelect src) {
        for (SqlSelect.SortKey k : src.orderBy()) {
            if (carriedName(src, k) == null) {
                return false;
            }
        }
        return true;
    }

    /** {@code src} isolated, its ORDER BY carried onto the select over it
     * when {@link #keepsOrder} (every key, or none: a part of an order is
     * another order, the review's finding: carrying the keys it could,
     * a rename's frame re-sorted by its second key alone); else the
     * subselect's own order rides alone, as every isolation's did before
     * 2026-10-16. */
    static SqlSelect isolateOrdered(Lowerer lw, SqlSelect src) {
        SqlSelect base = lw.isolate(src);
        if (src.orderBy().isEmpty() || !keepsOrder(src)) {
            return base;
        }
        List<SqlSelect.SortKey> keys = new ArrayList<>();
        for (SqlSelect.SortKey k : src.orderBy()) {
            String name = java.util.Objects.requireNonNull(carriedName(src, k));
            SqlExpr.Column c = Fold.sourceColumn(base.from(), name);
            if (c == null) {
                // an isolation wall, named (the C5-J audit's nit, 2026-11-15: a sort's wall is a filter's)
                throw new Lowerer.IsolationWall("sort key '" + name + "' cannot be resolved after isolation");
            }
            keys.add(new SqlSelect.SortKey(c, k.ascending(), k.nullOrder(), k.outputName()));
        }
        return base.withOrderBy(keys);
    }

    /** Rows, and the order asked of them apart: keys read over {@code rows}, empty where none was asked. */
    record Apart(SqlSelect rows, List<SqlSelect.SortKey> order) {
    }

    /**
     * {@code src} as the rows a graph's envelope is built over, the order asked of them apart. The envelope takes the
     * projections' place and states that order itself, its statement's or its array's: an ordered subselect orders
     * nothing outside it. Rows it cannot take the place of (a limit's, a distinct's, a group's, a window's) are
     * isolated, each key read by the name they show it under, else carried beside them.
     */
    static Apart apart(Lowerer lw, SqlSelect src) {
        SqlSelect unordered = src.withOrderBy(List.of());
        boolean folds = Fold.groupByFolds(unordered);
        List<SqlSelect.SortKey> order = new ArrayList<>(src.orderBy().size());
        if (folds || src.orderBy().isEmpty()) {
            for (SqlSelect.SortKey k : src.orderBy()) {
                order.add(new SqlSelect.SortKey(k.expr(), k.ascending(), k.nullOrder(), null));
            }
            return new Apart(folds ? unordered : lw.isolate(unordered), order);
        }
        List<String> names = new ArrayList<>(src.orderBy().size());
        List<SqlSelect.Projection> beside = new ArrayList<>();
        for (SqlSelect.SortKey k : src.orderBy()) {
            String shown = shownName(src, k);
            if (shown == null) {
                shown = "_ord" + beside.size();
                beside.add(hiddenKey(src, k, shown));
            }
            names.add(shown);
        }
        // the rows a limit keeps are its order's first: there the order stays inside too
        SqlSelect inside = src.limit() == null && src.offset() == null ? unordered : src;
        SqlSelect rows = lw.isolate(beside.isEmpty() ? inside : Fold.showing(inside, beside));
        for (int i = 0; i < names.size(); i++) {
            SqlSelect.SortKey k = src.orderBy().get(i);
            SqlExpr.Column c = Fold.sourceColumn(rows.from(), names.get(i));
            if (c == null) {
                throw new Lowerer.IsolationWall("sort key '" + names.get(i) + "' cannot be resolved after isolation");
            }
            order.add(new SqlSelect.SortKey(c, k.ascending(), k.nullOrder(), null));
        }
        return new Apart(rows, order);
    }

    /**
     * The rows of {@code members}, one column each, and the order asked of them: the first's in its own, then the next
     * one's. SQL's union leaves no order, so each row shows its member's number and, where a member is sorted, its own
     * there.
     */
    static Apart inTurn(Lowerer lw, List<Apart> members) {
        boolean sorted = members.stream().anyMatch(a -> !a.order().isEmpty());
        List<OutputCol> numbers = sorted ? List.of(Fold.numbered(Fold.BRANCH), Fold.numbered("u_row"))
                : List.of(Fold.numbered(Fold.BRANCH));
        List<SqlQuery> branches = new ArrayList<>();
        for (Apart a : members) {
            List<SqlSelect.Projection> place = new ArrayList<>();
            place.add(Fold.number(Fold.BRANCH, new SqlExpr.IntLit(branches.size())));
            if (sorted) {
                place.add(Fold.number("u_row", a.order().isEmpty() ? new SqlExpr.IntLit(0) : new SqlExpr.WindowCall(
                        new SqlAgg.RankingFn(SqlAgg.Fn.ROW_NUMBER, List.of()), List.of(), placingNulls(a.order()),
                        null)));
            }
            branches.add(Fold.showing(a.rows(), place));
        }
        OutputCol shown = members.get(0).rows().outputs().get(0);
        List<OutputCol> outputs = new ArrayList<>(List.of(shown));
        outputs.addAll(numbers);
        SqlSource.Subselect union = new SqlSource.Subselect(new SqlUnion(branches, true, outputs), lw.nextAlias(), null);
        return new Apart(SqlSelect.starOf(union).withProjections(List.of(new SqlSelect.Projection(
                SqlExpr.Column.of(union.alias(), shown), null, shown))), numbers.stream().map(n ->
                SqlSelect.SortKey.asc(SqlExpr.Column.of(union.alias(), n))).toList());
    }

    private static SqlSelect.Projection hiddenKey(SqlSelect src, SqlSelect.SortKey k, String name) {
        if (src.distinct()) {
            throw new IllegalStateException("distinct rows sorted by a value they do not show: " + k.expr());
        }
        if (!(k.expr().type() instanceof com.legend.sql.TypeFact.Typed typed)) {
            throw new com.legend.error.NotImplementedException("a graph fetch of rows sorted by a key of no known type,"
                    + " which they do not hold, is not supported yet");
        }
        return new SqlSelect.Projection(k.expr(), name, new com.legend.sql.OutputCol(name, typed.type(), true));
    }

    /** {@code keys} as an array's own: each places its nulls, which a statement's bare key leaves to the dialect. */
    static List<SqlSelect.SortKey> placingNulls(List<SqlSelect.SortKey> keys) {
        return keys.stream().map(k -> k.nullOrder() != null ? k : new SqlSelect.SortKey(k.expr(), k.ascending(),
                Fold.sortNulls(k.ascending()), k.outputName())).toList();
    }

    /** The name {@code src} shows {@code k}'s value under: the key's output
     * name when {@code src} shows it; else, for a plain column key, the name
     * of the projection of that very column (its alias, a fresh internal one
     * too), or the column's own through a star; null when there is none. */
    static @com.legend.base.Nullable String carriedName(SqlSelect src, SqlSelect.SortKey k) {
        if (k.outputName() != null && Fold.resolveInto(src, k.outputName()) != null) {
            return k.outputName();
        }
        if (!(k.expr() instanceof SqlExpr.Column col)) {
            return null;
        }
        for (SqlSelect.Projection p : src.projections()) {
            if (p.expr() instanceof SqlExpr.Column shown && p.outputName() != null
                    && java.util.Objects.equals(shown.table(), col.table()) && shown.name().equals(col.name())) {
                return p.outputName();
            }
        }
        return Fold.resolveInto(src, col.name()) instanceof SqlExpr.Column shown
                && java.util.Objects.equals(shown.table(), col.table()) && shown.name().equals(col.name())
                ? col.name() : null;
    }

    /** {@link #carriedName}, or the name of the projection that computes the very value {@code k} sorts by. */
    static @com.legend.base.Nullable String shownName(SqlSelect src, SqlSelect.SortKey k) {
        String carried = carriedName(src, k);
        if (carried != null) {
            return carried;
        }
        for (SqlSelect.Projection p : src.projections()) {
            if (p.outputName() != null && p.expr().equals(k.expr())) {
                return p.outputName();
            }
        }
        return null;
    }

    /** A sort over a SORTED source COMPOSES: the new keys first, the
     * source's keys after them as tie-breakers — Pure's sort is stable, so
     * {@code sort(name)->sort(address)} is the engine's
     * {@code ORDER BY address, name} (testDoubleSortAsc1Chain's golden SQL).
     * The source was isolated (an ordered subselect orders nothing outside
     * it), so a carried key is re-addressed by its OUTPUT name; a key with
     * no output name (a sortBy expression) cannot be carried. Nothing to
     * carry when the sort folded (the source had no ORDER BY). A carried
     * key already among the new keys is dropped (the new key decides). */
    private static List<SqlSelect.SortKey> carried(SqlSelect src, SqlSelect base,
            List<SqlSelect.SortKey> fresh) {
        List<SqlSelect.SortKey> out = new ArrayList<>();
        if (base == src) {
            return out;
        }
        for (SqlSelect.SortKey k : src.orderBy()) {
            String name = k.outputName();
            if (name == null) {
                continue;
            }
            boolean shadowed = false;
            for (SqlSelect.SortKey f : fresh) {
                if (name.equals(f.outputName())) {
                    shadowed = true;
                    break;
                }
            }
            if (shadowed) {
                continue;
            }
            SqlExpr.Column c = Fold.sourceColumn(base.from(), name);
            if (c != null) {
                out.add(new SqlSelect.SortKey(c, k.ascending(), k.nullOrder(), name));
            }
        }
        return out;
    }

    /** The key's null placement: EXPLICIT (emptyFirst/emptyLast, the NullOrder
     *  argument) wins; else, where {@code stamp}, Pure's placement (a relation
     *  sort's key: null largest, {@link Fold#sortNulls}); else bare (an
     *  aggregate's own ordering, the renderer's placement). */
    static SqlSelect.SortKey.@com.legend.base.Nullable NullOrder nullsOf(TypedSort.TypedSortKey k,
            boolean stamp) {
        if (k.nullOrder() != null) {
            return k.nullOrder() == com.legend.compiler.spec.typed.TypedSortInfo.NullOrder.FIRST
                    ? SqlSelect.SortKey.NullOrder.NULLS_FIRST : SqlSelect.SortKey.NullOrder.NULLS_LAST;
        }
        return stamp ? Fold.sortNulls(k.ascending()) : null;
    }

    /**
     * {@code sortBy(rel, key-lambda)} — ORDER BY over the lowered key
     * EXPRESSION (TypedSort is column-name-keyed; sortBy's key is a
     * per-row lambda). Over a sorted source it composes as {@link #sort}
     * does, Pure's sort being stable: the source's keys follow as
     * tie-breakers, in the one select while no row is cut from it. A
     * DISTINCT is sorted by a value it shows alone (SQL's own rule, which
     * DuckDB does not hold it to): by another, over its rows isolated.
     */
    static SqlSelect sortBy(Lowerer lw, TypedSortBy sb) {
        SqlSelect src = lw.relation(sb.source());
        SqlSelect base = src.limit() == null && src.offset() == null ? src : isolateOrdered(lw, src);
        // One isolate retry on an unfoldable key ref (a computed projection
        // column): behind the subselect it is a plain output column.
        if (Resolution.attempt(() -> lw.scalar(LambdaBinding.last(sb.key()),
                (v, name) -> lw.resolveOrThrow(base, name)))
                instanceof Resolution.Resolved r
                && (!base.distinct() || shownName(base, new SqlSelect.SortKey(r.expr(), true, null, null)) != null)) {
            return sortedBy(base, r.expr(), sb.ascending());
        }
        SqlSelect iso = isolateOrdered(lw, base);
        return sortedBy(iso, lw.scalar(LambdaBinding.last(sb.key()),
                (v, name) -> lw.resolveOrThrow(iso, name)), sb.ascending());
    }

    /** {@code base} by {@code key}, then by the keys it had. */
    private static SqlSelect sortedBy(SqlSelect base, SqlExpr key, boolean ascending) {
        List<SqlSelect.SortKey> keys = new ArrayList<>();
        // TDS/collection sortBy = the engine-drop-in surface: NO null
        // placement (backend default), per the corpus expected values
        keys.add(new SqlSelect.SortKey(key, ascending, null, null));
        for (SqlSelect.SortKey k : base.orderBy()) {
            if (keys.stream().noneMatch(had -> had.expr().equals(k.expr()))) {
                keys.add(k);
            }
        }
        return base.withOrderBy(keys);
    }

    private static SqlSelect sortOnto(SqlSelect base, TypedSort s, SqlSelect src) {
        List<SqlSelect.SortKey> keys = new ArrayList<>(s.keys().size());
        for (TypedSort.TypedSortKey k : s.keys()) {
            SqlExpr.Column e = Fold.sourceColumn(base.from(), k.column());
            if (e == null) {
                // an isolation wall, named (the C5-J audit's nit, 2026-11-15)
                throw new Lowerer.IsolationWall("sort key '" + k.column()
                        + "' cannot be resolved after isolation");
            }
            keys.add(new SqlSelect.SortKey(e, k.ascending(), nullsOf(k, true), null));
        }
        keys.addAll(carried(src, base, keys));
        return base.withOrderBy(keys);
    }

    /** Natural ascending order on the stream's one column. The stream
     * may be a wrapped table or the bare rows view (schemaView). */
    static SqlSelect naturalSort(Lowerer lw, TypedNativeCall nc) {
        Type.RelationType srt = java.util.Objects.requireNonNull(
                Type.schemaView(nc.args().get(0).info().type()),
                "naturalSort needs a relation-ish stream");
        return lw.relation(nc.args().get(0)).withOrderBy(List.of(
                SqlSelect.SortKey.asc(SqlExpr.Column.derived(null,
                        srt.columns().get(0).name()))));
    }
}
