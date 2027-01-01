// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.base.Nullable;
import com.legend.compiler.spec.typed.TypedSort;
import com.legend.compiler.spec.typed.TypedSortInfo;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlWith;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The order that a statement's rows come in, for who reads what a database keeps of it: a view and a function order
 * nothing outside them.
 *
 * @param shown  the order, by the statement's own columns; none where it has none, or where they do not say it whole
 * @param hidden what it is ordered by first that none of its columns carries as it is, in words; null where there is none
 * @param lost   whether that is a value of rows that it makes distinct, or groups, after they were ordered
 */
public record KeptOrder(List<TypedSort.TypedSortKey> shown, @Nullable String hidden, boolean lost) {

    private static final KeptOrder NONE = new KeptOrder(List.of(), null, false);

    /** The order of {@code text}; of one whose rows are {@code sorted} by its Pure, the order that they were cut or read on
     *  in within it. */
    public static KeptOrder of(SqlQuery text, boolean sorted) {
        Statement of = new Statement(new HashMap<>());
        SqlQuery rows = text;
        while (rows instanceof SqlWith with) {
            with.ctes().forEach(cte -> of.named().put(cte.name(), cte.query()));
            rows = with.body();
        }
        return rows instanceof SqlSelect select && (sorted || !select.orderBy().isEmpty()) ? of.order(select, select, false)
                : sorted ? notSaid() : NONE;
    }

    private static KeptOrder notSaid() {
        return new KeptOrder(List.of(), "a value that its statement does not say", false);
    }

    /** A value of {@code select}. */
    private record Place(SqlSelect select, SqlExpr value) {

        boolean same(Place other) {
            return select == other.select() && (value instanceof SqlExpr.Column a && other.value() instanceof SqlExpr.Column b
                    ? Objects.equals(a.table(), b.table()) && a.name().equals(b.name()) : value.equals(other.value()));
        }
    }

    /** A statement, with the queries at its head by their {@code named}. */
    private record Statement(Map<String, SqlQuery> named) {

        KeptOrder order(SqlSelect text, SqlSelect ordered, boolean lost) {
            if (oneRow(ordered)) {
                return NONE;   // one row is in every order
            }
            if (ordered.orderBy().isEmpty()) {
                return rows(first(ordered.from())) instanceof SqlSelect within
                        ? order(text, within, lost || ordered.distinct() || !ordered.groupBy().isEmpty()) : notSaid();
            }
            List<TypedSort.TypedSortKey> keys = new ArrayList<>();
            for (SqlSelect.SortKey k : ordered.orderBy()) {
                Place at = carried(new Place(ordered, k.expr()));
                String name = lost ? null : text.outputs().stream().map(OutputCol::name).filter(shown -> shown(text, shown)
                        instanceof SqlExpr its && at.same(carried(new Place(text, its)))).findFirst().orElse(null);
                if (name == null) {
                    return new KeptOrder(List.of(), said(ordered, k), lost);
                }
                keys.add(new TypedSort.TypedSortKey(name, k.ascending(), k.nullOrder() == null ? null
                        : k.nullOrder() == SqlSelect.SortKey.NullOrder.NULLS_FIRST ? TypedSortInfo.NullOrder.FIRST
                                : TypedSortInfo.NullOrder.LAST));
            }
            return new KeptOrder(keys, null, false);
        }

        private boolean oneRow(SqlSelect select) {
            return select.limit() != null && select.limit() <= 1 || rows(select.from()) instanceof SqlSelect within && oneRow(within);
        }

        /** The rows that {@code source} names or holds; null for a table's, and for a join's. */
        private @Nullable SqlQuery rows(SqlSource source) {
            return switch (source) {
                case SqlSource.Subselect sub -> sub.inner();
                case SqlSource.Cte cte -> named.get(cte.name());
                default -> null;
            };
        }

        private static SqlSource first(SqlSource from) {
            return from instanceof SqlSource.Join join ? first(join.left()) : from;
        }

        private static @Nullable SqlSource source(SqlSource from, @Nullable String alias) {
            return from instanceof SqlSource.Join join ? source(join.left(), alias) instanceof SqlSource left ? left
                    : source(join.right(), alias) : Objects.equals(from.alias(), alias) ? from : null;
        }

        /** What {@code select} shows as {@code name}. */
        private static @Nullable SqlExpr shown(SqlSelect select, String name) {
            boolean star = select.projections().isEmpty();
            for (SqlSelect.Projection p : select.projections()) {
                if (name.equals(p.outputName())) {
                    return p.expr();
                }
                star |= p.expr() instanceof SqlExpr.Star;
            }
            return star ? Fold.sourceColumn(select.from(), name) : null;
        }

        /** What a column is within the select that it is read from; null for a table's column, and for any other value. */
        private @Nullable Place within(Place its) {
            return its.value() instanceof SqlExpr.Column c && source(its.select().from(), c.table()) instanceof SqlSource from
                    && rows(from) instanceof SqlSelect inner && shown(inner, c.name()) instanceof SqlExpr value
                    ? new Place(inner, value) : null;
        }

        /** {@code its}, as the innermost select has it that each select from there on carries it from as it is. */
        private Place carried(Place its) {
            Place within = within(its);
            return within == null ? its : carried(within);
        }

        /** The name of {@code k}, a key of {@code select}: its column's, or what it is made of. */
        private String said(SqlSelect select, SqlSelect.SortKey k) {
            if (k.outputName() != null) {
                return k.outputName();
            }
            if (!(k.expr() instanceof SqlExpr.Column c)) {
                Set<String> of = new LinkedHashSet<>();
                columns(k.expr(), of);
                return "a value made of " + String.join(" and ", of);
            }
            Place within = within(new Place(select, c));
            return within == null ? c.name() : within.select().orderBy().stream().filter(j -> j.expr().equals(within.value()))
                    .findFirst().map(j -> said(within.select(), j)).orElse(c.name());
        }

        private static void columns(SqlExpr value, Set<String> of) {
            if (value instanceof SqlExpr.Column c) {
                of.add(c.name());
            }
            value.children().forEach(child -> columns(child, of));
        }
    }
}
