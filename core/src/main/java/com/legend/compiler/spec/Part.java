// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedSpec;

/**
 * A part of a call as its typing rule takes it: typed by whoever holds the call, from the Pure it is written as or
 * from a set's node. A rule over parts is one rule for both.
 */
final class Part {

    private Part() {
    }

    /** A part that is a function written in place, typed against the function type {@code against} with what
     *  {@code b} has solved. */
    interface Function {
        TypedSpec typed(Type against, Bindings b);
    }

    /** One column of a column specification: its name, the function that maps a row to its value and, of an
     *  aggregate, the function that reduces the values. */
    record Column(String name, @Nullable Function first, @Nullable Function second) {
    }

    /** An argument of a call that is typed after the call's overload is chosen: a function written in place, a
     *  list of them, a window, or columns that carry functions. */
    sealed interface Slot {
    }

    /** A function written in place: how many parameters it has, whether it types with no function type to type
     *  it against, its typing alone and its typing against a function type. */
    record Lambda(int parameters, boolean selfTypable, java.util.function.Supplier<TypedSpec> alone,
            Function against) implements Slot {
    }

    /** A list of functions written in place, and its typing alone as a list. */
    record Lambdas(java.util.List<Lambda> each, java.util.function.Supplier<TypedSpec> alone) implements Slot {
    }

    /** A window, typed against the window type its place expects. */
    record Window(java.util.function.Function<Type, TypedSpec> expecting) implements Slot {
    }

    /** One column, or a list of them ({@code array}); {@code plain}: a list of no column typed as a value. */
    record Columns(java.util.List<Column> columns, boolean array, java.util.function.Supplier<TypedSpec> plain)
            implements Slot {

        /** Whether a column reduces the values it maps: an aggregate's. */
        boolean reduces() {
            for (Column column : columns) {
                if (column.second() != null) {
                    return true;
                }
            }
            return false;
        }
    }
}
