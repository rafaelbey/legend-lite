// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedMissingCell;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;

import java.util.AbstractMap;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.function.UnaryOperator;

/**
 * What a class's rows are read through: each property's value, by {@link #name} each column of the row itself, for
 * what the planner compares and no program names (a join's key), by {@link #none} a cell with no value in it, and by
 * {@link #held} what a line reads of a row's own record.
 */
final class RowReads extends AbstractMap<String, TypedSpec> {

    private static final String COLUMN = "$row:";

    private static final String NONE = "$none:";

    private static final String HELD = "$held:";

    /** Between two steps of a path: a column's quoted name may hold any other character. */
    private static final String STEP = "\u0000";

    /** After a step that {@code toOne()} holds to one value; not 1 or 2, which TeaVM cannot join to a text by {@code +}. */
    static final String ONE = "\u0003";

    /** A property that a line reads on its way through the record its object is: {@code one} where the line says that
     *  it is one value, by {@code toOne()}. */
    record Step(String property, boolean one) {}

    /** What a row whose object is a record has at the end of a path of it, given the row's columns by their names. Of no
     *  path it is a step to the object itself; null where the row has none. */
    interface Record {
        @com.legend.base.Nullable TypedSpec at(Function<String, TypedSpec> columns, List<Step> path);
    }

    private final Map<String, TypedSpec> lines;
    private final String rowVar;
    private final Type.RelationType row;
    private final String prefix;
    private final @com.legend.base.Nullable Record whole;
    private final UnaryOperator<TypedSpec> joined;

    /** {@code bindings}, read of the row {@code rowVar}, a record's where theirs is. */
    RowReads(Map<String, TypedSpec> bindings, String rowVar, Type.RelationType row, String prefix) {
        this(bindings, rowVar, row, prefix, bindings instanceof RowReads of ? of.whole : null);
    }

    RowReads(Map<String, TypedSpec> bindings, String rowVar, Type.RelationType row, String prefix,
            @com.legend.base.Nullable Record whole) {
        this(bindings, rowVar, row, prefix, whole, UnaryOperator.identity());
    }

    private RowReads(Map<String, TypedSpec> bindings, String rowVar, Type.RelationType row, String prefix,
            @com.legend.base.Nullable Record whole, UnaryOperator<TypedSpec> joined) {
        this.lines = Collections.unmodifiableMap(new LinkedHashMap<>(bindings));
        this.rowVar = rowVar;
        this.row = row;
        this.prefix = prefix;
        this.whole = whole;
        this.joined = joined;
    }

    /** The reads of {@code source}'s rows, each, by a column's name too, as {@code joined} has it. */
    static RowReads of(ClassSource source, UnaryOperator<TypedSpec> joined) {
        Map<String, TypedSpec> values = new LinkedHashMap<>();
        source.bindings().forEach((property, value) -> values.put(property, joined.apply(value)));
        return new RowReads(values, source.rowVar(), source.rowType(), source.composedPrefix(),
                source.bindings() instanceof RowReads of ? of.whole : null, joined);
    }

    @Override
    public Set<Entry<String, TypedSpec>> entrySet() {
        return lines.entrySet();
    }

    /** The name the column at {@code path}, of the row or of a table joined to it, is read by. */
    static String name(List<String> path) {
        return COLUMN + String.join(STEP, path);
    }

    /** The name of what is at the end of {@code path}, as the record that the object is has it: plain values in one
     *  list, not a row each, and one value only where the path says so. */
    static String held(List<Step> path) {
        return HELD + path.stream().map(s -> s.one() ? s.property() + ONE : s.property())
                .collect(java.util.stream.Collectors.joining(STEP));
    }

    /** The path {@code property} is such a name of, of no step where it is that of the object itself; null where it is
     *  none, as the name of some of what such a path leads to is. */
    static @com.legend.base.Nullable List<Step> heldAt(String property) {
        return !property.startsWith(HELD) || !SyntheticHeads.realHead(property).equals(property) ? null
                : property.equals(HELD) ? List.of()
                : Arrays.stream(property.substring(HELD.length()).split(STEP))
                .map(s -> s.endsWith(ONE) ? new Step(s.substring(0, s.length() - ONE.length()), true) : new Step(s, false))
                .toList();
    }

    /** The name a cell of {@code type} with no value in it is read by, of any row. */
    static String none(Type type) {
        return NONE + (type instanceof Type.PrecisionDecimal ? Type.Primitive.DECIMAL : type).typeName();
    }

    /** Whether {@code n} reads a cell by such a name. */
    static boolean isNone(TypedSpec n) {
        return n instanceof TypedPropertyAccess read && read.property().startsWith(NONE);
    }

    private static TypedSpec noneOf(String type) {
        return new TypedMissingCell(new ExprType(Arrays.stream(Type.Primitive.values()).map(Type.class::cast)
                .filter(p -> p.typeName().equals(type)).findFirst().orElse(new Type.EnumType(type)),
                Multiplicity.Bounded.ZERO_ONE));
    }

    private @com.legend.base.Nullable TypedSpec column(Object key) {
        if (key instanceof String k && k.startsWith(NONE)) {
            return noneOf(k.substring(NONE.length()));
        }
        if (whole != null && key instanceof String h && heldAt(h) instanceof List<Step> path) {
            return whole.at(c -> java.util.Objects.requireNonNull(column(name(List.of(c)))), path);
        }
        if (!(key instanceof String k) || !k.startsWith(COLUMN)) {
            return null;
        }
        TypedSpec read = new TypedVariable(rowVar, ExprType.one(row));
        Type.RelationType at = row;
        String[] path = k.substring(COLUMN.length()).split(STEP);
        for (int i = 0; i < path.length; i++) {
            String column = i == 0 ? prefix + path[i] : path[i];
            Type.Column c = at.columns().stream().filter(x -> x.name().equals(column)).findFirst().orElse(null);
            if (c == null) {
                return null;
            }
            read = new TypedPropertyAccess(read, column, new ExprType(c.type(), c.multiplicity()));
            at = Type.relationSchema(c.type()) instanceof Type.RelationType r ? r : at;
        }
        return joined.apply(read);
    }

    @Override
    public @com.legend.base.Nullable TypedSpec get(Object key) {
        TypedSpec c = column(key);
        return c != null ? c : lines.get(key);
    }

    @Override
    public boolean containsKey(Object key) {
        return lines.containsKey(key) || column(key) != null;
    }
}
