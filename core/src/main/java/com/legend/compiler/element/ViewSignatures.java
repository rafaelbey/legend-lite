// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.element;
import com.legend.compiler.StoreLookups;

import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.model.DatabaseDefinition;
import com.legend.model.RelationalDataType;
import com.legend.model.RelationalOperation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * THE signature of a store VIEW as a relation &mdash; the declared return type
 * of its lifted function (E.5), read off STORE FACTS the way the engine
 * types view columns ({@code inferRelationalType} over {@code columnMappings}):
 * <ul>
 *   <li>a plain column carries its table column's Pure type and its
 *       NOT NULL / PRIMARY KEY multiplicity (the table lookup is the index's,
 *       include closure); a plain column of an inner VIEW carries that
 *       view's signature column (view-on-view);</li>
 *   <li>an aggregate column carries its reducer's Pure result over the
 *       argument's store type ({@code count} Integer[1]; {@code sum} and
 *       {@code average} [1]; {@code max} / {@code min} [0..1]; Integer, Float
 *       and the dates keep their type, every other number is Number &mdash;
 *       Pure declares no Decimal overload for these reducers);</li>
 *   <li>any other expression carries the engine's inferred relational type
 *       at [0..1], or Any when the engine's own rule has none (a case over
 *       an INT and a VARCHAR branch);</li>
 *   <li>a column the view declares PRIMARY KEY is [1] whatever its source.</li>
 * </ul>
 * Beside it, what the store keeps in each column ({@link Signature#stored}).
 * The compiler checks the lifted body against this signature when it
 * compiles the function: a disagreement is a bug in one of the two, loud,
 * never a silent widening. Measured 2026-09-22 on 52 views / 153 columns.
 */
public final class ViewSignatures {

    private ViewSignatures() {
    }

    /** {@code type}: the relation the view is. {@code stored}: for each of its columns, the store type of the table's
     *  column it reads, through views of views, else the engine's inferred relational type of its expression; null
     *  where the engine's rule has none. A reducer's Pure result says less: {@code max} of a DECIMAL is a Number. */
    public record Signature(Type.RelationType type, List<@com.legend.base.Nullable RelationalDataType> stored) {
    }

    /** One column of the two. */
    private record Column(Type.Column type, @com.legend.base.Nullable RelationalDataType stored) {
    }

    public static Signature of(StoreLookups store, String dbFqn,
            DatabaseDefinition.ViewDefinition view) {
        return of(store, dbFqn, view, Collections.newSetFromMap(new IdentityHashMap<>()));
    }

    private static Signature of(StoreLookups store, String dbFqn,
            DatabaseDefinition.ViewDefinition view,
            Set<DatabaseDefinition.ViewDefinition> expanding) {
        if (!expanding.add(view)) {
            throw ViewColumnPath.readsItself(view, dbFqn);
        }
        try {
            DatabaseDefinition db = store.findDatabase(dbFqn).orElse(null);
            List<Type.Column> columns = new ArrayList<>(view.columnMappings().size());
            List<@com.legend.base.Nullable RelationalDataType> stored = new ArrayList<>(columns.size());
            for (DatabaseDefinition.ViewDefinition.ViewColumnMapping cm : view.columnMappings()) {
                Column column = column(store, dbFqn, db, cm, expanding);
                Type.Column c = column.type();
                columns.add(cm.primaryKey() && !c.multiplicity().equals(Multiplicity.Bounded.ONE)
                        ? new Type.Column(c.name(), c.type(), Multiplicity.Bounded.ONE) : c);
                stored.add(column.stored());
            }
            return new Signature(new Type.RelationType(columns), stored);
        } finally {
            expanding.remove(view);
        }
    }

    private static Column column(StoreLookups store, String dbFqn,
            @com.legend.base.Nullable DatabaseDefinition db,
            DatabaseDefinition.ViewDefinition.ViewColumnMapping cm,
            Set<DatabaseDefinition.ViewDefinition> expanding) {
        RelationalOperation expr = cm.expression();
        if (expr instanceof RelationalOperation.ColumnRef cr) {
            String srcDb = cr.databaseName() != null ? cr.databaseName() : dbFqn;
            var td = store.findTableDefinition(srcDb, cr.table());
            if (td.isPresent()) {
                for (var col : td.get().columns()) {
                    if (col.name().equals(cr.column())) {
                        return new Column(new Type.Column(cm.name(), pureType(col.dataType()),
                                col.notNull() || col.primaryKey()
                                        ? Multiplicity.Bounded.ONE : Multiplicity.Bounded.ZERO_ONE), col.dataType());
                    }
                }
            }
            var inner = store.findView(srcDb, cr.table());
            if (inner.isPresent()) {
                Signature of = of(store, srcDb, inner.get(), expanding);
                for (int i = 0; i < of.stored().size(); i++) {
                    Type.Column ic = of.type().columns().get(i);
                    if (ic.name().equals(cr.column())) {
                        return new Column(new Type.Column(cm.name(), ic.type(), ic.multiplicity()),
                                of.stored().get(i));
                    }
                }
            }
            return new Column(any(cm.name()), null);
        }
        RelationalDataType stored = RelationalTypeInference.infer(expr, db, store);
        if (expr instanceof RelationalOperation.FunctionCall fc && fc.args().size() == 1) {
            String fn = fc.name().toLowerCase(Locale.ROOT);
            switch (fn) {
                case "count" -> {
                    return new Column(new Type.Column(cm.name(), Type.Primitive.INTEGER, Multiplicity.Bounded.ONE),
                            stored);
                }
                case "average" -> {
                    return new Column(new Type.Column(cm.name(), Type.Primitive.FLOAT, Multiplicity.Bounded.ONE),
                            stored);
                }
                case "sum", "max", "min" -> {
                    // Pure's reducer overloads: Integer and Float keep their type;
                    // every other number (Decimal, Number) is Number; max / min
                    // over a date keep the date type, over anything else the
                    // generic collection reducer keeps the element type
                    Type arg = inferred(RelationalTypeInference.infer(fc.args().get(0), db, store));
                    boolean numeric = arg instanceof Type.PrecisionDecimal
                            || arg instanceof Type.Primitive p && p.family() == Type.Primitive.Family.NUMERIC;
                    Type out = arg == Type.Primitive.INTEGER || arg == Type.Primitive.FLOAT || !numeric
                            ? arg : Type.Primitive.NUMBER;
                    return new Column(new Type.Column(cm.name(), out, fn.equals("sum")
                            ? Multiplicity.Bounded.ONE : Multiplicity.Bounded.ZERO_ONE), stored);
                }
                default -> { }
            }
        }
        return new Column(new Type.Column(cm.name(), inferred(stored), Multiplicity.Bounded.ZERO_ONE), stored);
    }

    /** The engine's inferred relational type as a Pure type; Any when the
     *  engine's rule has none or the kind has no scalar Pure type. */
    private static Type inferred(@com.legend.base.Nullable RelationalDataType dt) {
        return dt == null ? new Type.ClassType(PlatformTypes.ANY) : pureType(dt);
    }

    private static Type pureType(RelationalDataType dt) {
        return StoreCompiler.columnType(dt);
    }

    private static Type.Column any(String name) {
        return new Type.Column(name, new Type.ClassType(PlatformTypes.ANY),
                Multiplicity.Bounded.ZERO_ONE);
    }
}
