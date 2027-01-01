// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.base.Nullable;
import com.legend.builtin.Pure;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCollection;
import com.legend.compiler.spec.typed.TypedIf;
import com.legend.compiler.spec.typed.TypedMap;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedNewInstanceCast;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedVariable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What holds the objects of a source class that a line leads to. Which of its properties they have is told by the lines
 * of the rows that hold them, or of the set mapped in Pure that makes them, which need not be those of the class's root
 * set: a property leads to the set its own line names, and to an object that is a part of its owner's row, which has no
 * set.
 */
sealed interface SourceRows {

    /** Whether one of the objects may have a value for {@code property}: not where none of their rows has a line for
     *  it. */
    boolean give(String property);

    /** What holds the objects that {@code property} of these leads to. */
    SourceRows behind(String property, ClassSources sources, AssociationJoins joins);

    /** Whether the rows a step reaches have what the objects do for {@code property}: not where only their owners' rows
     *  hold it. */
    default boolean reach(String property) {
        return true;
    }

    /** Not told: whether an object has a property is found where it is read, which refuses one its row has no line
     *  for. */
    static final SourceRows NOT_TOLD = new NotTold();

    record NotTold() implements SourceRows {
        @Override public boolean give(String property) {
            return true;
        }

        @Override public SourceRows behind(String property, ClassSources sources, AssociationJoins joins) {
            return this;
        }
    }

    /** The rows of one source. */
    record One(ClassSource rows) implements SourceRows {
        @Override public boolean give(String property) {
            return rows.bindings().containsKey(property);
        }

        @Override public SourceRows behind(String property, ClassSources sources, AssociationJoins joins) {
            // a document in a column is rows of its own, which have the lists that the row's own line leaves out
            String document = RowReads.held(List.of(new RowReads.Step(property, false)));
            if (rows.bindings().containsKey(document)) {
                return of(sources.sourceAt(rows, List.of(document)));
            }
            TypedSpec line = rows.bindings().get(property);
            TypedNewInstance held = Substitution.embeddedPartialOf(line);
            if (line == null || held == null) {
                return of(line == null ? joins.targetOf(rows, property) : sources.sourceAt(rows, List.of(property)));
            }
            SourceRows part = new One(rows.withLines(held.classFqn(), held.properties()));
            TypedNativeCall otherwise = Substitution.otherwiseOf(line);
            return otherwise == null ? part : new InPart(part, of(sources.sourceAt(rows.withLines(rows.classFqn(),
                    Map.of(property, otherwise.args().get(1))), List.of(property))));
        }

        private static SourceRows of(@Nullable ClassSource rows) {
            return rows == null ? NOT_TOLD : new One(rows);
        }
    }

    /** The objects that {@code set}, mapped in Pure and read in {@code context}, makes of those {@code from} holds. */
    record Made(ClassSources.PureSet set, SourceRows from, StoreResolver.Context context) implements SourceRows {
        @Override public boolean give(String property) {
            return set.ctor().properties().containsKey(property);
        }

        @Override public SourceRows behind(String property, ClassSources sources, AssociationJoins joins) {
            TypedSpec line = set.ctor().properties().get(property);
            if (line == null) {
                return NOT_TOLD;
            }
            Map<String, SourceRows> vars = Map.of(set.srcVar(), from);
            if (!(Pipelines.unwrapToOne(line) instanceof TypedNewInstanceCast cast)) {
                return of(line, vars, sources, joins);
            }
            SourceRows given = of(cast.source(), vars, sources, joins);
            ClassSources.PureSet to = cast.source() instanceof TypedNewInstance ? null
                    : sources.givenTo(cast, set.mappingFqn(), given, context);
            return to == null ? NOT_TOLD : new Made(to, given, context);
        }
    }

    /** What holds the objects that {@code n}, of a line, comes to from those that {@code vars} stand for. */
    static SourceRows of(TypedSpec n, Map<String, SourceRows> vars, ClassSources sources, AssociationJoins joins) {
        if (n instanceof TypedVariable v) {
            return vars.getOrDefault(v.name(), NOT_TOLD);
        }
        if (n instanceof TypedMap m) {
            Map<String, SourceRows> all = new HashMap<>(vars);
            all.put(m.mapper().parameters().get(0), of(m.source(), vars, sources, joins));
            return m.mapper().body().size() == 1 ? of(m.mapper().body().get(0), all, sources, joins) : NOT_TOLD;
        }
        List<TypedSpec> lists = n instanceof TypedIf i ? SourceQueries.branches(i)
                : n instanceof TypedCollection c ? c.elements()
                : n instanceof TypedNativeCall c && Pure.AT_COLLECTION_CONCATENATE.contains(c.callee().id()) ? c.args()
                : null;
        if (lists != null) {
            return new Together(lists.stream().map(l -> of(l, vars, sources, joins)).toList());
        }
        TypedSpec from = Questions.stepFrom(n);
        if (from == null) {
            return NOT_TOLD;
        }
        if (Questions.isRead(n)) {
            return of(from, vars, sources, joins).behind(Questions.propertyOf(n), sources, joins);
        }
        // the lines of a class do not say what its rows have of a subclass
        return Type.asClassType(from.info().type()) instanceof Type.ClassType read
                && Type.asClassType(n.info().type()) instanceof Type.ClassType to
                && sources.ctx().isSubtype(read.fqn(), to.fqn()) ? of(from, vars, sources, joins) : NOT_TOLD;
    }

    /** Objects each held in {@code part} by its owner's row, and for what that has no line for by a row of its own. */
    record InPart(SourceRows part, SourceRows own) implements SourceRows {
        @Override public boolean give(String property) {
            return part.give(property) || own.give(property);
        }

        @Override public SourceRows behind(String property, ClassSources sources, AssociationJoins joins) {
            return (part.give(property) ? part : own).behind(property, sources, joins);
        }

        @Override public boolean reach(String property) {
            return own.give(property) || !part.give(property);
        }
    }

    /** The objects of {@code lists} put together. */
    record Together(List<SourceRows> lists) implements SourceRows {
        @Override public boolean give(String property) {
            return lists.stream().anyMatch(l -> l.give(property));
        }

        @Override public SourceRows behind(String property, ClassSources sources, AssociationJoins joins) {
            return new Together(lists.stream().map(l -> l.behind(property, sources, joins)).toList());
        }

        @Override public boolean reach(String property) {
            return lists.stream().allMatch(l -> l.reach(property));
        }
    }
}
