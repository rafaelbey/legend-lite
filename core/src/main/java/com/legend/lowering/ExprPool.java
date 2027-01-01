// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * THE EXPRESSIONS OF ONE SELECT, EQUAL ONES ONE OBJECT, each with what its text costs and whether the select below could
 * compute it. An expression's hash is built from its parts', so reading them all costs the length of the text, not its
 * square; a list in the order they were first read is what a caller walks, so what it picks does not depend on a hash.
 */
final class ExprPool {

    /** {@code size} is the expression's nodes as text, parentheses not counted; {@code moves} whether each part of it
     *  may be computed in the select below, the parameters of lambdas around it, {@code free}, aside. */
    record Fact(int hash, long size, boolean moves, Set<String> free) {
        /** Whether the select below can compute it. */
        boolean movable() {
            return moves && free.isEmpty();
        }
    }

    /** An expression whose parts are the pool's own, so that comparing two of one hash compares one level. */
    private record Key(SqlExpr e, int hash) {
        @Override
        public boolean equals(Object o) {
            return o instanceof Key k && hash == k.hash && e.equals(k.e);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** The aliases whose columns the select below reads. */
    private final Set<String> aliases;
    /** Whether a query may be part of what the select below computes. */
    private final boolean queries;
    private final Map<Key, SqlExpr> pool = new HashMap<>();
    private final Map<SqlExpr, SqlExpr> ones = new IdentityHashMap<>();
    private final Map<SqlExpr, Fact> facts = new IdentityHashMap<>();
    private final List<SqlExpr> partsFirst = new ArrayList<>();

    ExprPool(Set<String> aliases) {
        this(aliases, false);
    }

    private ExprPool(Set<String> aliases, boolean queries) {
        this.aliases = aliases;
        this.queries = queries;
    }

    /** Whether {@code e} is one value whatever row or group it stands in, what the queries in it read aside. */
    static boolean ofNoRow(SqlExpr e) {
        ExprPool pool = new ExprPool(Set.of(), true);
        return pool.fact(pool.one(e)).movable();
    }

    /** The one object equal to {@code e}. */
    SqlExpr one(SqlExpr e) {
        SqlExpr known = ones.get(e);
        if (known == null) {
            SqlExpr own = e.mapChildren(this::one);
            Fact fact = read(own);
            known = pool.putIfAbsent(new Key(own, fact.hash()), own);
            if (known == null) {
                known = own;
                facts.put(own, fact);
                partsFirst.add(own);
                ones.put(own, own);
            }
            ones.put(e, known);
        }
        return known;
    }

    /** What {@code e}, one of the pool's, is known to be. */
    Fact fact(SqlExpr e) {
        return Objects.requireNonNull(facts.get(e), "an expression the pool does not hold");
    }

    /** Every expression of the pool, each after its parts. */
    List<SqlExpr> partsFirst() {
        return partsFirst;
    }

    /** How many times the text of {@code terms} writes each expression. */
    Map<SqlExpr, Long> copies(List<SqlExpr> terms) {
        Map<SqlExpr, Long> copies = new IdentityHashMap<>();
        terms.forEach(t -> copies.merge(t, 1L, Long::sum));
        for (int i = partsFirst.size() - 1; i >= 0; i--) {
            Long times = copies.get(partsFirst.get(i));
            if (times != null) {
                partsFirst.get(i).children().forEach(c -> copies.merge(c, times, Long::sum));
            }
        }
        return copies;
    }

    /** {@code e} with each copy of {@code value} written as {@code read}. */
    SqlExpr reading(SqlExpr e, SqlExpr value, SqlExpr read, Map<SqlExpr, SqlExpr> done) {
        if (e == value) {
            return read;
        }
        SqlExpr known = done.get(e);
        if (known == null) {
            SqlExpr own = e.mapChildren(c -> reading(c, value, read, done));
            known = own instanceof SqlExpr.Group g && g.inner() == read ? read : one(own);
            done.put(e, known);
        }
        return known;
    }

    private Fact read(SqlExpr e) {
        List<SqlExpr> parts = e.children();
        int hash = 31 * e.getClass().getName().hashCode() + switch (e) {
            case SqlExpr.Call c -> c.fn().ordinal();
            case SqlExpr.Cast c -> c.target().hashCode();
            // a subquery's hash is its whole text's, and no subquery is computed below: each its own object
            case SqlExpr.Exists q -> partsFirst.size();
            case SqlExpr.ScalarSubquery q -> partsFirst.size();
            case SqlExpr.InSubquery q -> partsFirst.size();
            case SqlExpr.Quantified q -> partsFirst.size();
            default -> parts.isEmpty() ? e.hashCode() : 0;
        };
        long size = e instanceof SqlExpr.Group ? 0 : 1;
        boolean moves = moves(e);
        Set<String> free = e instanceof SqlExpr.Column c && c.table() == null ? Set.of(c.name()) : Set.of();
        for (SqlExpr part : parts) {
            Fact f = fact(part);
            hash = 31 * hash + f.hash();
            size += f.size();
            moves &= f.moves();
            if (!free.containsAll(f.free())) {
                free = new HashSet<>(free);
                free.addAll(f.free());
            }
        }
        if (e instanceof SqlExpr.Lambda l && !free.isEmpty()) {
            free = new HashSet<>(free);
            l.params().forEach(free::remove);
        }
        return new Fact(hash, size, moves, free);
    }

    /** Whether the select below could compute {@code e} itself, its parts aside: it reads what that select reads, is one
     *  value for the row wherever it is written, and is no aggregate or window, nor a query but where one may be. */
    private boolean moves(SqlExpr e) {
        return switch (e) {
            case SqlExpr.Column c -> c.table() == null || aliases.contains(c.table());
            case SqlExpr.Call c -> !SqlExpr.expandsRows(c) && !c.fn().drawsAfresh();
            case SqlExpr.StringLit x -> true;
            case SqlExpr.IntLit x -> true;
            case SqlExpr.FloatLit x -> true;
            case SqlExpr.DecimalLit x -> true;
            case SqlExpr.BoolLit x -> true;
            case SqlExpr.NullLit x -> true;
            case SqlExpr.DateLit x -> true;
            case SqlExpr.TimestampLit x -> true;
            case SqlExpr.TimeLit x -> true;
            case SqlExpr.FormatLit x -> true;
            case SqlExpr.DatePartLit x -> true;
            case SqlExpr.JsonKindLit x -> true;
            case SqlExpr.TypeNameLit x -> true;
            case SqlExpr.PlanParam x -> true;
            case SqlExpr.Case x -> true;
            case SqlExpr.Cast x -> true;
            case SqlExpr.Group x -> true;
            case SqlExpr.CheckedOne x -> true;
            case SqlExpr.RaiseText x -> true;
            case SqlExpr.CompactList x -> true;
            case SqlExpr.ArrayLit x -> true;
            case SqlExpr.StructLit x -> true;
            case SqlExpr.StructGet x -> true;
            case SqlExpr.JsonObject x -> true;
            case SqlExpr.JsonArray x -> true;
            case SqlExpr.Lambda x -> true;
            case SqlExpr.FoldCall x -> true;
            case SqlExpr.ReduceCollection x -> true;
            case SqlExpr.Membership x -> true;
            case SqlExpr.Tagged x -> false;
            case SqlExpr.TaggedList x -> false;
            case SqlExpr.CheckedDefects x -> false;
            case SqlExpr.CheckedChildValue x -> false;
            case SqlExpr.Exists x -> queries;
            case SqlExpr.ScalarSubquery x -> queries;
            case SqlExpr.InSubquery x -> queries;
            case SqlExpr.Quantified x -> queries;
            case SqlExpr.WindowCall x -> false;
            case SqlExpr.OrderedListAgg x -> false;
            case SqlExpr.JsonArrayAgg x -> false;
            case SqlAgg.Reducer x -> false;
            case SqlExpr.Star x -> false;
            case SqlExpr.StarExcept x -> false;
            case SqlExpr.RowOrder x -> false;
            case SqlExpr.StoredRead x -> false;
            case SqlExpr.KeyCell x -> false;
        };
    }
}
