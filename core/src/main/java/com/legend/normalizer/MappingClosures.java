// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.ModelBuilder;
import com.legend.model.ClassMapping;
import com.legend.model.EnumerationMapping;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingInclude;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * THE INCLUDE-ORDER FACTS of every mapping of a graph (T4.1 step 4),
 * computed ONCE per mapping over the mappings as written and memoized on
 * the knowledge kernel ({@code model.knowledge().derived}): a pure
 * function of the index, asked from anywhere Phase E holds the index.
 *
 * <p>Each accessor keeps the rule of the include walker it replaced,
 * recursion shape included — the walkers differed from one another
 * (visible sets: a LATER include overrides an earlier one; operation sets
 * per class: the FIRST include found wins; roots: includes first, then
 * the mapping's own), and those differences are the current semantics.
 * The mapping's OWN part is supplied by the caller (the pre-passed
 * mapping synthesis consumes), the included part comes from here.
 */
final class MappingClosures {

    private final ModelBuilder model;
    private final Map<String, Closure> closures = new HashMap<>();
    private final Map<String, Written> mappings = new HashMap<>();

    /** An include naming a mapping the model has not: the model's error, in legend-engine's words
     *  ({@code PureModel.getMapping}). */
    private static com.legend.error.ModelException missingMapping(String path) {
        return new com.legend.error.ModelException(com.legend.error.LegendCompileException.Phase.MAPPING,
                com.legend.error.CompileKind.MISSING, java.util.List.of("mapping", path));
    }

    private MappingClosures(ModelBuilder model) {
        this.model = model;
    }

    static MappingClosures of(ModelBuilder model) {
        return model.knowledge().derived(MappingClosures.class, MappingClosures::new);
    }

    /** A mapping a path names, with what it includes; {@code mapping} is empty where the model has none of the name. */
    private static final class Written {
        private final String path;
        private final Optional<LegacyMappingDefinition> mapping;
        private final List<Included> includes;

        private Written(String path, Optional<LegacyMappingDefinition> mapping) {
            this.path = path;
            this.mapping = mapping;
            this.includes = new ArrayList<>(mapping.map(of -> of.includes().size()).orElse(0));
        }

        /** The mapping, or the error of an include naming one the model has not. */
        private LegacyMappingDefinition found() {
            return mapping.orElseThrow(() -> missingMapping(path));
        }
    }

    /** An include as written, and the mapping it names. {@code ofEnumerations}: the mapping its enumeration mappings
     *  are read from, a bare path naming one of the including mapping's own package first. */
    private record Included(MappingInclude written, Written mapping, Written ofEnumerations) {
    }

    /** The mapping {@code path} names, its includes found with it, each once however many mappings include it. */
    private Written written(String path) {
        Written known = mappings.get(path);
        if (known != null) {
            return known;
        }
        Optional<LegacyMappingDefinition> mapping = model.findLegacyMapping(path);
        Written read = new Written(path, mapping);
        mappings.put(path, read);       // before its includes are found: one may lead back to it
        if (mapping.isPresent()) {
            String name = mapping.get().qualifiedName();
            int pkg = name.lastIndexOf("::");
            for (MappingInclude inc : mapping.get().includes()) {
                Written included = written(inc.mappingPath());
                Written near = pkg < 0 || inc.mappingPath().contains("::") ? included
                        : written(name.substring(0, pkg) + "::" + inc.mappingPath());
                read.includes.add(new Included(inc, included, near.mapping.isPresent() ? near : included));
            }
        }
        return read;
    }

    /** The included part of {@code mappingFqn}'s closure (its own part is
     * the caller's mapping). */
    Closure closure(String mappingFqn) {
        Closure c = closures.get(mappingFqn);
        if (c == null) {
            c = new Closure(written(mappingFqn));
            closures.put(mappingFqn, c);
        }
        return c;
    }

    /** The included part of one mapping's closure, each fact computed on
     * first ask by the walk it replaced. */
    static final class Closure {
        private final Written of;
        private @com.legend.base.Nullable List<LegacyMappingDefinition> mappings;
        private @com.legend.base.Nullable LinkedHashMap<String, ClassMapping> sets;
        private @com.legend.base.Nullable Map<String, ClassMapping.Union> unions;
        private @com.legend.base.Nullable Map<String, ClassMapping.Inheritance> inheritances;
        private @com.legend.base.Nullable LinkedHashMap<String, ClassMapping> roots;
        private @com.legend.base.Nullable List<EnumerationMapping> enums;
        /** The mapping each of {@link #sets()} is defined by, by the set's id. */
        private final Map<String, LegacyMappingDefinition> defining = new HashMap<>();
        /** The sets of {@link #mappings()}, each as its mapping writes it, by the class each is of. */
        private final Map<String, List<ClassMapping>> setsWritten = new HashMap<>();
        /** {@link #sets()} by the class each is of. */
        private final Map<String, List<ClassMapping>> setsByClass = new HashMap<>();

        private Closure(Written of) {
            this.of = of;
        }

        /** The included mappings, depth-first in include order, each once
         * (the mapping itself excluded). */
        List<LegacyMappingDefinition> mappings() {
            List<LegacyMappingDefinition> known = mappings;
            if (known == null) {
                List<LegacyMappingDefinition> out = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                seen.add(of.path);
                for (Included inc : of.includes) {
                    walkMappings(inc.mapping(), out, seen);
                }
                known = List.copyOf(out);
                mappings = known;
                for (LegacyMappingDefinition m : known) {
                    for (ClassMapping cm : m.classMappings()) {
                        setsWritten.computeIfAbsent(cm.className(), k -> new ArrayList<>()).add(cm);
                    }
                }
            }
            return known;
        }

        private static void walkMappings(Written md, List<LegacyMappingDefinition> out, Set<String> seen) {
            if (md.mapping.isEmpty() || !seen.add(md.path)) {
                return;
            }
            out.add(md.found());
            for (Included inc : md.includes) {
                walkMappings(inc.mapping(), out, seen);
            }
        }

        /** {@code classFqn}'s sets across {@link #mappings()}, each as its mapping writes it, in that order then
         *  declaration order. */
        List<ClassMapping> setsWritten(@com.legend.base.Nullable String classFqn) {
            mappings();
            return setsWritten.getOrDefault(classFqn, List.of());
        }

        /** Set ids visible through the includes, transitively: a nearer
         * mapping's set overrides a deeper one, a LATER include overrides
         * an earlier one; an include's store substitutions apply to
         * everything pulled through it (grandparents included). */
        Map<String, ClassMapping> sets() {
            LinkedHashMap<String, ClassMapping> out = sets;
            if (out == null) {
                out = new LinkedHashMap<>();
                walkSets(of.includes, out, new HashSet<>());
                for (ClassMapping set : out.values()) {
                    setsByClass.computeIfAbsent(set.className(), k -> new ArrayList<>(1)).add(set);
                }
                sets = out;
            }
            return out;
        }

        /** The sets of {@link #sets()} that are of {@code classFqn}. */
        List<ClassMapping> sets(String classFqn) {
            sets();
            return setsByClass.getOrDefault(classFqn, List.of());
        }

        private void walkSets(List<Included> incs, Map<String, ClassMapping> bySetId, Set<String> seen) {
            for (Included inc : incs) {
                if (!seen.add(inc.mapping().path)) {
                    continue;
                }
                LegacyMappingDefinition included = inc.mapping().found();
                Map<String, ClassMapping> local = new LinkedHashMap<>();
                walkSets(inc.mapping().includes, local, seen);
                for (ClassMapping cm : included.classMappings()) {
                    String id = ResolvedMapping.idOf(cm);
                    local.put(id, cm);
                    defining.put(id, included);
                }
                if (!inc.written().substitutions().isEmpty()) {
                    local.replaceAll((k, v) -> StoreSubstitutionRewrite.apply(v, inc.written().substitutions()));
                }
                bySetId.putAll(local);
            }
        }

        /** The included mapping that defines the set {@link #sets()} holds of the id {@code setId}. */
        LegacyMappingDefinition defining(String setId) {
            sets();
            return java.util.Objects.requireNonNull(defining.get(setId), "a set the includes show");
        }

        /** The Union operation set for {@code classFqn} through the
         * includes in the engine's order (an include's includes first, then
         * its own sets; the LATER include after the earlier), the LAST found
         * — {@code rootClassMappingByClass}'s {@code last()} (R1). */
        ClassMapping.@com.legend.base.Nullable Union union(@com.legend.base.Nullable String classFqn) {
            Map<String, ClassMapping.Union> out = unions;
            if (out == null) {
                out = new LinkedHashMap<>();
                Map<String, ClassMapping.Inheritance> outI = new LinkedHashMap<>();
                for (Included inc : of.includes) {
                    walkOps(inc.mapping(), out, outI);
                }
                unions = out;
                inheritances = outI;
            }
            return classFqn == null ? null : out.get(classFqn);
        }

        /** The Inheritance operation set for {@code classFqn}, the same
         * last-wins rule. */
        ClassMapping.@com.legend.base.Nullable Inheritance inheritance(String classFqn) {
            union("");   // builds both
            return java.util.Objects.requireNonNull(inheritances).get(classFqn);
        }

        private static void walkOps(Written md, Map<String, ClassMapping.Union> out,
                Map<String, ClassMapping.Inheritance> outI) {
            for (Included inc : md.includes) {
                walkOps(inc.mapping(), out, outI);
            }
            if (md.mapping.isEmpty()) {
                return;
            }
            for (ClassMapping cm : md.found().classMappings()) {
                if (cm instanceof ClassMapping.Union u) {
                    out.put(u.className(), u);
                } else if (cm instanceof ClassMapping.Inheritance ih) {
                    outI.put(ih.className(), ih);
                }
            }
        }

        /** The first class mapping id WRITTEN twice across this mapping's closure (an include's includes first,
         * then its own; then this mapping's own), or null: the engine's {@code collectAndValidateClassMappingIds},
         * which reads every class mapping a mapping writes ({@link LegacyMappingDefinition#writtenSets}), the ones
         * the model does not keep among them, so an id a relational set shares with a ServiceStore set is taken
         * twice. */
        @com.legend.base.Nullable String duplicateWrittenId() {
            return walkWrittenIds(of, new HashMap<>(), new HashSet<>());
        }

        private static @com.legend.base.Nullable String walkWrittenIds(Written md, Map<String, String> owner,
                Set<String> seen) {
            if (!seen.add(md.path)) {
                return null;
            }
            LegacyMappingDefinition mapping = md.found();
            for (Included inc : md.includes) {
                String dup = walkWrittenIds(inc.mapping(), owner, seen);
                if (dup != null) {
                    return dup;
                }
            }
            Set<String> own = new HashSet<>();
            for (LegacyMappingDefinition.WrittenSet set : mapping.writtenSets()) {
                String prev = owner.putIfAbsent(set.id(), md.path);
                if (prev != null && !prev.equals(md.path) || !own.add(set.id())) {
                    return set.id();
                }
            }
            return null;
        }

        /** The first enumeration mapping id taken twice across this mapping's closure (an include's includes
         * first, then its own; then this mapping's own), or null: the engine's
         * {@code collectAndValidateEnumerationMappingIds}, as {@link #duplicateWrittenId} is its class mappings' twin. An
         * enumeration mapping written with no id has its enumeration's path, underscored
         * ({@link com.legend.model.SetId#of(String, String)}). */
        @com.legend.base.Nullable String duplicateEnumerationId() {
            return walkEnumerationIds(of, new HashMap<>(), new HashSet<>());
        }

        private static @com.legend.base.Nullable String walkEnumerationIds(Written md, Map<String, String> owner,
                Set<String> seen) {
            if (!seen.add(md.path)) {
                return null;
            }
            LegacyMappingDefinition mapping = md.found();
            for (Included inc : md.includes) {
                String dup = walkEnumerationIds(inc.mapping(), owner, seen);
                if (dup != null) {
                    return dup;
                }
            }
            Set<String> own = new HashSet<>();
            for (EnumerationMapping em : mapping.enumerationMappings()) {
                String id = com.legend.model.SetId.of(em.mappingId(), em.enumName());
                String prev = owner.putIfAbsent(id, md.path);
                if (prev != null && !prev.equals(md.path) || !own.add(id)) {
                    return id;
                }
            }
            return null;
        }

        /** ROOT class mapping per class through the includes: deeper
         * includes first, a nearer mapping overrides; the root is the
         * {@code *} set or the class's sole set in that mapping. */
        Map<String, ClassMapping> roots() {
            LinkedHashMap<String, ClassMapping> out = roots;
            if (out == null) {
                out = new LinkedHashMap<>();
                Set<String> seen = new HashSet<>();
                for (Included inc : of.includes) {
                    walkRoots(inc.mapping(), out, seen);
                }
                roots = out;
            }
            return out;
        }

        private static void walkRoots(Written md, Map<String, ClassMapping> out, Set<String> seen) {
            if (!seen.add(md.path) || md.mapping.isEmpty()) {
                return;
            }
            for (Included inc : md.includes) {
                walkRoots(inc.mapping(), out, seen);
            }
            ownRoots(md.found(), out);
        }

        /** The mapping's own root sets: the {@code *} set, or the class's
         * SOLE set (engine rootClassMappingByClass; corpus mappings often
         * omit {@code *} on singletons). */
        static void ownRoots(LegacyMappingDefinition md, Map<String, ClassMapping> out) {
            Map<String, Integer> setsPerClass = new LinkedHashMap<>();
            for (ClassMapping cm : md.classMappings()) {
                setsPerClass.merge(cm.className(), 1, Integer::sum);
            }
            for (ClassMapping cm : md.classMappings()) {
                if (cm.root() || java.util.Objects.requireNonNull(setsPerClass.get(cm.className())) == 1) {
                    out.put(cm.className(), cm);
                }
            }
        }

        /** Enumeration mappings through the includes, transitively; a bare
         * include path resolves in the mapping's own package first. */
        List<EnumerationMapping> enumerationMappings() {
            List<EnumerationMapping> e = enums;
            if (e == null) {
                List<EnumerationMapping> out = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                seen.add(of.path);
                walkEnums(of, out, seen);
                e = List.copyOf(out);
                enums = e;
            }
            return e;
        }

        private static void walkEnums(Written md, List<EnumerationMapping> out, Set<String> seen) {
            for (Included inc : md.includes) {
                Written included = inc.ofEnumerations();
                if (seen.add(included.path)) {
                    out.addAll(included.found().enumerationMappings());
                    walkEnums(included, out, seen);
                }
            }
        }

    }
}
