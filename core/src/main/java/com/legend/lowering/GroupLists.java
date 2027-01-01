// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.compiler.spec.typed.TypedAggCol;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import com.legend.compiler.spec.typed.VarUse;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An aggregate whose reduce reads its group as a list ({@code y|$y->last()}, {@code y|$y->filter(v|$v > 2)->sum()}): no
 * aggregate of the database computes it. The group's select, or the window's, lists the values under the aggregate's
 * own name, and a select over that one computes the reduce on the list. Written in one select, a database that reads a
 * list by a query of its own (SQLite's json_each, Postgres's unnest) would list that query's one row; where the database
 * reads a list in place the two selects merge ({@code sql.dialect.SelectMerge}).
 */
final class GroupLists {

    private GroupLists() {
    }

    /** Whether {@code a}'s reduce reads its group as a list: in any way the database's own aggregates do not
     *  ({@link #reduces} over the group's own values, {@link #holdsAValue}). */
    static boolean listed(TypedAggCol a) {
        return listed(a, LambdaBinding.last(a.reduce()));
    }

    private static boolean listed(TypedAggCol a, TypedSpec e) {
        if (!reads(a, e)) {
            return false;
        }
        return switch (e) {
            // an ema folds a window's own values and no list: its own check says what else it is given
            case TypedNativeCall c when reduces(a, c) -> Aggregates.reducerOrNull(c.callee()) != SqlAgg.Fn.EMA
                    && (!groupsOwnValues(a, c.args().get(0)) || c.args().stream().skip(1).anyMatch(x -> reads(a, x)));
            case TypedNativeCall c when holdsAValue(a, c) -> false;
            case TypedNativeCall c -> c.args().stream().anyMatch(x -> listed(a, x));
            case TypedCollection c -> c.elements().stream().anyMatch(x -> listed(a, x));
            case TypedCast c -> listed(a, c.source());
            case TypedIf i -> listed(a, i.condition()) || listed(a, PureSql.thunkBody(i.thenBranch()))
                    || i.elseBranch().map(PureSql::thunkBody).filter(x -> listed(a, x)).isPresent();
            default -> true;
        };
    }

    /** Whether {@code call} reduces the group's values: a reducer whose values, its first argument, read the reduce's
     *  own collection. One over anything else is a scalar (a query parameter's list; a {@code plus} written between
     *  values, {@code $y->sum() + 1}, whose operands are a list in place and no group). An ema is its window's fold
     *  wherever it is written: any other value in its values' place is refused by name
     *  ({@code Lowerer.requireEmaArguments}). */
    static boolean reduces(TypedAggCol a, TypedNativeCall call) {
        SqlAgg.Fn fn = Aggregates.reducerOrNull(call.callee());
        if (fn == null || call.args().isEmpty()) {
            return false;
        }
        return fn == SqlAgg.Fn.EMA || reads(a, call.args().get(0))
                && !(call.args().get(0) instanceof TypedCollection run
                        && run.elements().stream().anyMatch(e -> !(e instanceof TypedVariable)));
    }

    /** Whether {@code call} asks if the group holds a value, {@code $y->isEmpty()} or {@code $y->isNotEmpty()}: the
     *  database counts them. */
    static boolean holdsAValue(TypedAggCol a, TypedNativeCall call) {
        return call.args().size() == 1 && isTheGroup(a, call.args().get(0))
                && (Lowerer.isFamily(call, com.legend.builtin.Pure.AT_COLLECTION_IS_EMPTY)
                        || Lowerer.isFamily(call, com.legend.builtin.Pure.AT_COLLECTION_IS_NOT_EMPTY));
    }

    /** Whether {@code e} reads {@code a}'s group: one of its reduce's parameters. */
    static boolean reads(TypedAggCol a, TypedSpec e) {
        return a.reduce().parameters().stream().anyMatch(p -> VarUse.reads(e, p));
    }

    /** Whether {@code e} is {@code a}'s group itself. */
    static boolean isTheGroup(TypedAggCol a, TypedSpec e) {
        return e instanceof TypedVariable v && a.reduce().parameters().contains(v.name());
    }

    /** Whether a reducer's argument is the group's own values, which the database's aggregate reads: all of them, each
     *  once ({@link #distinctValues}), or cast. */
    private static boolean groupsOwnValues(TypedAggCol a, TypedSpec argument) {
        return isTheGroup(a, argument) || distinctValues(a, argument)
                || argument instanceof TypedCast c && isTheGroup(a, c.source());
    }

    /** {@code $y->distinct()} over {@code a}'s group. */
    static boolean distinctValues(TypedAggCol a, TypedSpec argument) {
        return argument instanceof TypedNativeCall c
                && c.callee().qualifiedName().equals("meta::pure::functions::collection::distinct")
                && c.args().size() == 1 && isTheGroup(a, c.args().get(0));
    }

    /** The column that lists {@code a}'s values, each {@code value}'s type. */
    static OutputCol column(TypedAggCol a, TypedSpec value) {
        return new OutputCol(a.name(), new SqlType.Array(PureSql.type(value.info().type())), true);
    }

    /** {@code grouped} with each reduce over a list computed, one select up; {@code contract} its columns then. */
    static SqlSelect reduced(Lowerer lw, SqlSelect grouped, List<TypedAggCol> aggs, List<OutputCol> contract) {
        Map<String, TypedAggCol> lists = new HashMap<>();
        for (TypedAggCol a : aggs) {
            if (listed(a)) {
                lists.put(a.name(), a);
            }
        }
        if (lists.isEmpty()) {
            return grouped;
        }
        SqlSelect over = lw.isolate(grouped);
        List<SqlSelect.Projection> ps = new ArrayList<>(contract.size());
        for (OutputCol c : contract) {
            SqlExpr read = lw.resolveOrThrow(over, c.name());
            TypedAggCol a = lists.get(c.name());
            ps.add(a == null ? new SqlSelect.Projection(read, null, c)
                    : new SqlSelect.Projection(lw.scalar(LambdaBinding.last(a.reduce()),
                            (v, name) -> name == null && a.reduce().parameters().contains(v)
                                    ? new SqlExpr.CompactList(read) : lw.noScope().resolve(v, name)), c.name(), c));
        }
        return over.withProjections(ps);
    }
}
