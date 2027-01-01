// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.compiler.element;

import com.legend.model.MappingDefinition;
import com.legend.model.MappingDefinition.ClassBinding;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A MAPPING WITH THE MAPPINGS IT INCLUDES, and their class bindings keyed by class: worked out the first time a
 * model is asked for a mapping's and kept with the model ({@link ModelContext#derived}), which does not change. A
 * mapping's own bindings are keyed where it is built ({@code MappingDefinition.ClassBindings}); these are the same
 * keys over its includes, so a lookup walks no include.
 *
 * <p>The order is {@link MappingDefinition#withIncludes}'s, the one walk: the mapping first, then its includes depth
 * first, each once. It is an enumeration, never the rule that picks a class's set
 * ({@code ClassSources.findBinding}).
 */
public final class MappingIncludes {

    private final Map<String, Closed> byMapping = new ConcurrentHashMap<>();

    private MappingIncludes() {
    }

    private record Closed(MappingDefinition root, List<MappingDefinition> mappings, List<ClassBinding> bindings,
            Map<String, List<ClassBinding>> byClass) {
    }

    /** Every class binding of {@code mapping} and its includes, each mapping's in its declaration order. */
    public static List<ClassBinding> bindings(ModelContext ctx, MappingDefinition mapping) {
        return closed(ctx, mapping).bindings();
    }

    /** {@code classFqn}'s bindings in {@code mapping} and its includes; empty when none. */
    public static List<ClassBinding> ofClass(ModelContext ctx, MappingDefinition mapping, String classFqn) {
        List<ClassBinding> hit = closed(ctx, mapping).byClass().get(classFqn);
        return hit == null ? List.of() : hit;
    }

    /** The bindings of any class in {@code classes}: each mapping's in its declaration order. */
    public static List<ClassBinding> ofClasses(ModelContext ctx, MappingDefinition mapping,
            Collection<String> classes) {
        if (classes.isEmpty()) {
            return List.of();
        }
        List<ClassBinding> out = new ArrayList<>();
        for (MappingDefinition m : closed(ctx, mapping).mappings()) {
            out.addAll(m.bindings().ofClasses(classes));
        }
        return out;
    }

    private static Closed closed(ModelContext ctx, MappingDefinition mapping) {
        Map<String, Closed> kept = ctx.derived(MappingIncludes.class, c -> new MappingIncludes()).byMapping;
        Closed hit = kept.get(mapping.qualifiedName());
        if (hit != null && hit.root() == mapping) {
            return hit;
        }
        List<MappingDefinition> mappings = List.copyOf(mapping.withIncludes(ctx::findMapping));
        List<ClassBinding> bindings = new ArrayList<>();
        Map<String, List<ClassBinding>> byClass = new HashMap<>();
        for (MappingDefinition m : mappings) {
            for (ClassBinding cb : m.classBindings()) {
                bindings.add(cb);
                byClass.computeIfAbsent(cb.classFqn(), k -> new ArrayList<>()).add(cb);
            }
        }
        byClass.replaceAll((k, v) -> List.copyOf(v));
        Closed closed = new Closed(mapping, mappings, List.copyOf(bindings), byClass);
        kept.put(mapping.qualifiedName(), closed);
        return closed;
    }
}
