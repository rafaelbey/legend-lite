// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.compiler.element.type;

import java.util.AbstractList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.RandomAccess;

/**
 * A relation type's columns in their order, each also found by its name. A wide relation proves its names differ
 * through an index of them, and that index is the one its reads use: a set's constructor reads its row once a
 * property, and a scan of the row for each would cost the square of its width.
 */
final class Columns extends AbstractList<Type.Column> implements RandomAccess {

    /** Up to this many columns, a name is compared with each column's; more are indexed. */
    private static final int FEW = 16;

    private final Type.Column[] columns;
    /** The first {@link #indexed} columns by their names; null where none are. The others, few, are compared. */
    private final @com.legend.base.Nullable Map<String, Type.Column> byName;
    private final int indexed;
    private final @com.legend.base.Nullable String repeated;
    private final boolean namesVariable;

    private Columns(Type.Column[] columns, @com.legend.base.Nullable Map<String, Type.Column> byName, int indexed,
            @com.legend.base.Nullable String repeated, boolean namesVariable) {
        this.columns = columns;
        this.byName = byName;
        this.indexed = indexed;
        this.repeated = repeated;
        this.namesVariable = namesVariable;
    }

    static Columns of(List<Type.Column> columns) {
        if (columns instanceof Columns already) {
            return already;
        }
        int n = columns.size();
        Type.Column[] own = new Type.Column[n];
        boolean namesVariable = false;
        for (int i = 0; i < n; i++) {
            own[i] = Objects.requireNonNull(columns.get(i));
            namesVariable = namesVariable || own[i].type().namesVariable();
        }
        String repeated = null;
        if (n <= FEW) {
            for (int i = 1; i < n && repeated == null; i++) {
                String name = own[i].name();
                for (int j = 0; j < i; j++) {
                    if (own[j].name().equals(name)) {
                        repeated = name;
                        break;
                    }
                }
            }
            return new Columns(own, null, 0, repeated, namesVariable);
        }
        Map<String, Type.Column> byName = new HashMap<>(n * 4 / 3 + 1);
        for (Type.Column c : own) {
            if (byName.putIfAbsent(c.name(), c) != null && repeated == null) {
                repeated = c.name();
            }
        }
        return new Columns(own, byName, n, repeated, namesVariable);
    }

    /** These and {@code added} after them: what is known of these is kept, not found again. */
    Columns and(Type.Column added) {
        int n = columns.length;
        Type.Column[] own = Arrays.copyOf(columns, n + 1);
        own[n] = added;
        if (n + 1 - indexed > FEW) {
            return of(Arrays.asList(own));
        }
        return new Columns(own, byName, indexed,
                repeated != null ? repeated : named(added.name()) != null ? added.name() : null,
                namesVariable || added.type().namesVariable());
    }

    /** The name of the first column, in order, that an earlier column already has; null when every name differs. */
    @com.legend.base.Nullable String repeated() {
        return repeated;
    }

    /** Whether a column's type {@linkplain Type#namesVariable() names a variable}. */
    boolean namesVariable() {
        return namesVariable;
    }

    /** The column of exactly this name, or null. */
    Type.@com.legend.base.Nullable Column named(String name) {
        Type.Column found = byName == null ? null : byName.get(name);
        for (int i = indexed; found == null && i < columns.length; i++) {
            if (columns[i].name().equals(name)) {
                found = columns[i];
            }
        }
        return found;
    }

    @Override
    public Type.Column get(int index) {
        return columns[index];
    }

    @Override
    public int size() {
        return columns.length;
    }
}
