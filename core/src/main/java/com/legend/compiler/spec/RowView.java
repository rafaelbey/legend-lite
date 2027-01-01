// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.protocol.spec.AppliedProperty;
import com.legend.protocol.spec.Variable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * What a variable of an expression a person wrote stands for, where that is a set's row.
 *
 * @param row     the row
 * @param whole   whether the variable itself is the row; if not, the row holds the properties of an instance and the
 *                variable alone is nothing
 * @param reads   what a property of the variable is read as, made anew where it is read; one with no entry is the
 *                row's own, under its name
 * @param through the same of what a property of the variable leads to, where a row beside this one holds that
 */
public record RowView(TypedSpec row, boolean whole, Map<String, Supplier<TypedSpec>> reads,
        Map<String, Map<String, Supplier<TypedSpec>>> through) {

    private static final String OWN = "'";

    public RowView {
        Objects.requireNonNull(row, "row");
        reads = Collections.unmodifiableMap(new LinkedHashMap<>(reads));
        through = Collections.unmodifiableMap(new LinkedHashMap<>(through));
    }

    /** {@code row}, every property of which is its own, under its name. */
    public static RowView of(TypedSpec row) {
        return of(row, Map.of());
    }

    /** {@code row}, but for the properties of {@code reads}. */
    public static RowView of(TypedSpec row, Map<String, Supplier<TypedSpec>> reads) {
        return new RowView(row, true, reads, Map.of());
    }

    /**
     * The name of a row that an expression a person wrote reads by another name. No binder of the expression takes it,
     * nor of a function written into it: Pure spells it in quotes alone, and a scope that holds the row refuses to bind
     * it again.
     */
    public static String own(String name) {
        return name + OWN;
    }

    /** Whether {@code name} is spelled as a row's {@link #own}. */
    static boolean isOwn(String name) {
        return name.endsWith(OWN);
    }

    /** What {@code read} is read as where it is of a variable that stands for a row ({@code views}, by name), or of what
     *  a property of one leads to; null for any other property. */
    static @Nullable Supplier<TypedSpec> of(AppliedProperty read, Function<String, @Nullable RowView> views) {
        if (read.receiver() instanceof Variable v) {
            RowView view = views.apply(v.name());
            return view == null ? null : view.reads().get(read.property());
        }
        if (read.receiver() instanceof AppliedProperty inner && inner.receiver() instanceof Variable v) {
            RowView view = views.apply(v.name());
            Map<String, Supplier<TypedSpec>> beside = view == null ? null : view.through().get(inner.property());
            return beside == null ? null : beside.get(read.property());
        }
        return null;
    }
}
