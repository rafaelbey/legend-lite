// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.ModelBuilder;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.ClassMapping;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingDefinition;
import com.legend.model.PackageableElement;
import com.legend.model.ParsedModel;
import com.legend.model.PropertyMapping;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Phase E's PRE-PASS over every legacy mapping, run to completion for ALL
 * mappings before any synthesis (T4.1 step 2): the M2M cycle check, the sets' own declared-key text, {@code extends} flattening,
 * implicit same-extent inheritance, import-scope store-ref qualification
 * and the implicit Operation sets for routed targets &mdash; ONE construction
 * per mapping (B3.3): every step rewrites the {@link ResolvedMapping} under
 * construction and asks its closure questions of that record. Whether a
 * class is mapped FOR a mapping is the ledger's closure-local answer
 * ({@link MappingLedger#isMapped}); no graph-wide fact exists, so a
 * mapping's synthesis never depends on which mappings normalized before it.
 */
final class MappingPrePass {

    private MappingPrePass() {}

    /** Pre-pass every legacy mapping of {@code parsed}, element order, then
     * build every mapping's RESOLVED record over the graph-wide facts. A
     * mapping whose pre-pass fails is walled under a tolerant build (and
     * absent from the result) or thrown under a strict one &mdash; exactly
     * the driver's own per-mapping discipline. */
    static Map<String, ResolvedMapping> run(ParsedModel parsed, ModelBuilder model,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink, LiftedViews views,
            SynthesizedNames names) {
        Map<String, ResolvedMapping> pre = new LinkedHashMap<>();
        Map<String, MappingValidation.Findings> validated = new HashMap<>();
        for (PackageableElement el : parsed.elements()) {
            if (!(el instanceof LegacyMappingDefinition md)) {
                continue;
            }
            try {
                pre.put(md.qualifiedName(), MappingNormalizer.withElement(
                        md.qualifiedName(), () -> {
                            ResolvedMapping r = prePass(md, model, views, names);
                            // what each set's class declares of its lines, which the inheritance sets that lines
                            // to a subclass's set imply are read off
                            MappingValidation.Names lines = MappingValidation.names(r, model);
                            r = r.withDeclared(lines.declared());
                            r = r.withMapping(ImplicitInheritance.implicitOpsForRoutedTargets(r, model));
                            // VALIDATION before synthesis (step 5): the
                            // translator records every invalid set; THE
                            // DRIVER'S policy (B4) — a strict build rejects
                            // the first, a module build poisons them (by set
                            // id: the record survives the construction steps
                            // that rebuild the sets)
                            MappingValidation.Findings found = MappingValidation.run(r, lines.refused(), model);
                            if (wallSink == null && found.first() != null) {
                                throw found.first();
                            }
                            validated.put(md.qualifiedName(), found);
                            return r;
                        }));
            } catch (ModelException e) {
                wall(md.qualifiedName(), e, wallSink);
            }
        }
        // the record's reference and structure checks (the normalizer on demand, step 1), once EVERY mapping is
        // pre-passed: they read the closure's mapped classes from the complete pre-passed map, as the expansion's
        // ledger does, and come after every mapping's own pre-pass error, as the expansion's errors did. A strict
        // build rejects the first in the record's order; a module build poisons a set by id, an association
        // mapping by position.
        Map<String, ResolvedMapping> out = new LinkedHashMap<>();
        for (Map.Entry<String, ResolvedMapping> entry : pre.entrySet()) {
            String name = entry.getKey();
            ResolvedMapping r = entry.getValue();
            try {
                out.put(name, MappingNormalizer.withElement(name, () -> {
                    MappingValidation.Findings found = MappingValidation.record(r, model, pre,
                            java.util.Objects.requireNonNull(validated.get(name)));
                    if (wallSink == null && found.first() != null) {
                        throw found.first();
                    }
                    Map<String, String> reasons = new LinkedHashMap<>();
                    found.sets().forEach((setId, e) -> reasons.put(setId, String.valueOf(e.getMessage())));
                    Map<Integer, String> associationReasons = new LinkedHashMap<>();
                    found.associations().forEach((i, e) ->
                            associationReasons.put(i, String.valueOf(e.getMessage())));
                    return r.withInvalid(reasons, associationReasons,
                            java.util.Objects.requireNonNull(found.expansionMapping()), found.resolved(),
                            found.resolvedAssociations(), found.frames(),
                            java.util.Objects.requireNonNull(found.associationLines()));
                }));
            } catch (ModelException e) {
                wall(name, e, wallSink);
            }
        }
        return out;
    }

    /** The error that keeps {@code mapping} out of the build: walled under a tolerant build, thrown under a strict
     *  one. An error of another element (a class the mapping maps) walls the mapping too: it is absent for it. */
    private static void wall(String mapping, ModelException e,
            java.util.@com.legend.base.Nullable Map<String, String> wallSink) {
        if (wallSink == null || e.element() == null) {
            throw e;
        }
        String reason = String.valueOf(e.getMessage()).split("\n")[0];
        wallSink.putIfAbsent(e.element(), reason);
        wallSink.putIfAbsent(mapping, reason);
    }

    private static ResolvedMapping prePass(LegacyMappingDefinition surface, ModelBuilder model,
            LiftedViews views, SynthesizedNames names) {
        detectM2MCycles(surface);
        // the sets' OWN key text, captured BEFORE the extends pre-pass
        // merges the parent's in (metamodel facts, ClassBinding.declared)
        Map<String, MappingDefinition.ClassBinding.DeclaredKeys> declaredKeys = new HashMap<>();
        for (ClassMapping cm0 : surface.classMappings()) {
            if (cm0 instanceof ClassMapping.Relational r0) {
                declaredKeys.put(SetKeyFacts.setKey(r0), SetKeyFacts.declaredKeysOf(r0));
            }
        }
        // Pre-pass: flatten `extends [parentSetId]` by merging inherited
        // property mappings into each child mapping (child overrides on
        // property-name conflict; multi-level resolves recursively). See
        // docs/MAPPING_LEGACY_TO_FUNCTION.md §5.2.3.
        // ONE construction (B3.3): every step rewrites the record under
        // construction and asks its closure questions of that record
        ResolvedMapping r = new ResolvedMapping(surface, surface, declaredKeys, Map.of(),
                MappingClosures.of(model).closure(surface.qualifiedName()), views,
                names.of(surface.qualifiedName()), AssociationSynthesis.associations(surface, model));
        r.includedSets();       // an include of no mapping is refused here, before any rule of a set
        r = r.withMapping(resolveExtends(r, model));
        r = r.withMapping(ImplicitInheritance.apply(r, model));
        // Pre-pass: IMPORT-SCOPE store-ref qualification (see
        // StoreSubstitutionRewrite.qualifyStoreRefs).
        return r.withMapping(StoreSubstitutionRewrite.qualifyStoreRefs(r.raw(), model));
    }


    // ====================================================================
    // Pre-pass: extends flattening
    // ====================================================================

    /**
     * Flatten {@code extends [parentSetId]} by merging inherited property
     * mappings into each Relational child (child overrides on property
     * identity; multi-level resolves recursively). A Pure (M2M) child
     * must declare its own (the function form requires explicitness).
     */
    private static LegacyMappingDefinition resolveExtends(ResolvedMapping r,
                                                          ModelBuilder model) {
        LegacyMappingDefinition md = r.raw();
        boolean any = md.classMappings().stream().anyMatch(cm -> cm.extendsSetId() != null);
        if (!any) return md;
        // set-ids resolve within this mapping AND its includes (transitive,
        // own definitions win) — extends [set] across an include is the
        // union::extend corpus family's normal shape
        List<ClassMapping> rewritten = new ArrayList<>(md.classMappings().size());
        for (ClassMapping cm : md.classMappings()) {
            if (cm.extendsSetId() == null) {
                rewritten.add(cm);
            } else if (cm instanceof ClassMapping.Relational rcm) {
                rewritten.add(flattenExtends(rcm, r, new LinkedHashSet<>(), model));
            } else {
                // Pure (M2M) extends is not covered by §5.2.3; reject loudly
                // rather than silently ignore the inheritance (AGENTS.md: no
                // fallbacks).
                throw new UnsupportedMappingException(
                        "Class mapping for '" + cm.className() + "' uses extends ["
                      + cm.extendsSetId() + "] on " + kindOf(cm) + " class mapping; "
                      + "only Relational extends is supported. Mapping="
                      + md.qualifiedName());
            }
        }
        return md.withClassMappings(rewritten);
    }

    /** {@code set} of an included mapping whole: with what it takes from the set it extends, which an including mapping
     *  that copies it up reads nowhere else. */
    static ClassMapping withInherited(ClassMapping set, ResolvedMapping view, ModelBuilder model) {
        return set instanceof ClassMapping.Relational relational && relational.extendsSetId() != null
                ? flattenExtends(relational, view, new LinkedHashSet<>(), model) : set;
    }

    /**
     * Recursively flatten one Relational child's {@code extends} chain into a
     * single binding carrying the merged property mappings (child overrides
     * parent on property-name conflict).
     */
    private static ClassMapping.Relational flattenExtends(ClassMapping.Relational child,
                                                         ResolvedMapping md,
                                                         Set<String> chain,
                                                         ModelBuilder model) {
        String parentSetId = child.extendsSetId();
        if (!chain.add(parentSetId)) {
            throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                    "Circular 'extends' chain in mapping '" + md.qualifiedName()
                  + "': " + String.join(" -> ", chain) + " -> " + parentSetId);
        }
        ClassMapping parent = md.set(parentSetId);
        if (parent == null) {
            throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                    "Class mapping for '" + child.className() + "' extends ["
                  + parentSetId + "] but no class mapping with set id '" + parentSetId
                  + "' exists in mapping=" + md.qualifiedName());
        }
        if (!(parent instanceof ClassMapping.Relational parentRcm)) {
            throw new UnsupportedMappingException(
                    "Class mapping for '" + child.className() + "' extends ["
                  + parentSetId + "] which is not a Relational mapping; only "
                  + "Relational extends is supported. Mapping=" + md.qualifiedName());
        }
        ClassMapping.Relational flatParent = parentRcm.extendsSetId() != null
                ? flattenExtends(parentRcm, md, chain, model)
                : parentRcm;
        // prop[setId] routes do NOT inherit: the parent's set ids name the
        // PARENT mapping's sets — a child that re-unions its own members
        // (Person[mySet1] extends [set1]) can't resolve them, and the
        // name-keyed merge already collapsed multi-route PMs to one, whose
        // parent route would mis-read as a PARTIAL union route (wrong rows).
        // The child's own routes are authoritative; inherited multi-route
        // properties keep the merged single PM (equivalent-join shape).
        // Table-level attributes INHERIT-IF-ABSENT, child REPLACES (never
        // ANDs) — real legend-pure resolveFilter/resolveGroupBy/
        // resolveDistinct (platform_store_relational functions.pure:143-167)
        // and the pk priority ladder (:190-214). Hardcoding the child's
        // silently DROPPED a parent ~filter for filter-less children —
        // wrong ROWS, not an error (audit 17 bucket analysis).
        return new ClassMapping.Relational(
                child.className(), child.setId(), child.extendsSetId(), child.root(),
                child.mainTable() != null ? child.mainTable() : flatParent.mainTable(),
                child.filter() != null ? child.filter() : flatParent.filter(),
                child.distinct() || flatParent.distinct(),
                !child.groupBy().isEmpty() ? child.groupBy()
                        : flatParent.groupBy(),
                !child.primaryKey().isEmpty()
                        ? child.primaryKey() : flatParent.primaryKey(),
                withOwn(flatParent.propertyMappings(), child.propertyMappings(), child.className(), model),
                child.propertyTargetSets(), child.aggregation());
    }

    /**
     * The lines of a set that extends another: those it inherits, in their order, then its own. A route, which is a
     * property and the set its line names (employees[set1], employees[set2]), has one place, its first line's. The
     * set's own lines of a property stand for every line inherited for it, whatever set those go to: legend-pure
     * inherits only the lines of a property the set has none of (allPropertyMappings). The last line of a route
     * stands, but of a data type's property each: they reach the set's function as the two lines of a set that
     * extends none do, and a query that reads the property is refused.
     */
    private static List<PropertyMapping> withOwn(List<PropertyMapping> inherited, List<PropertyMapping> own,
            String owner, ModelBuilder model) {
        Set<String> itsOwn = new HashSet<>(own.size() * 2);
        for (PropertyMapping line : own) {
            itsOwn.add(line.propertyName());
        }
        int all = inherited.size() + own.size();
        PropertyMapping[] first = new PropertyMapping[all];     // by its place, a route's first line
        PropertyMapping[] standing = new PropertyMapping[all];  // by its place, the line that stands for a route
        int[] next = new int[all];                              // the place of the property's next route, 0 for none
        Map<String, Integer> places = new HashMap<>(all * 2);   // the place of a property's first route
        Map<Integer, List<PropertyMapping>> beside = new HashMap<>();   // by its place, a data type's further lines
        for (int i = 0; i < all; i++) {
            boolean isInherited = i < inherited.size();
            PropertyMapping line = isInherited ? inherited.get(i) : own.get(i - inherited.size());
            Integer known = places.putIfAbsent(line.propertyName(), i);
            int place = known == null ? i : known;
            while (first[place] != null && !java.util.Objects.equals(targetOf(first[place]), targetOf(line))) {
                if (next[place] == 0) {
                    next[place] = i;
                }
                place = next[place];
            }
            if (first[place] == null) {
                first[place] = line;
            }
            if (isInherited && itsOwn.contains(line.propertyName())) {
                continue;
            }
            List<PropertyMapping> further = beside.isEmpty() ? null : beside.get(place);
            if (standing[place] != null && !(line instanceof PropertyMapping.LocalProperty)
                    && MappingReferences.dataTypeProperty(owner, line.propertyName(), model)) {
                beside.computeIfAbsent(place, k -> new ArrayList<>()).add(line);
            } else if (further != null) {
                further.set(further.size() - 1, line);
            } else {
                standing[place] = line;
            }
        }
        List<PropertyMapping> lines = new ArrayList<>(all);
        for (int place = 0; place < all; place++) {
            if (standing[place] != null) {
                lines.add(standing[place]);
                List<PropertyMapping> further = beside.isEmpty() ? null : beside.get(place);
                if (further != null) {
                    lines.addAll(further);
                }
            }
        }
        return lines;
    }

    /** The set a line names, null where it names none. */
    private static @com.legend.base.Nullable String targetOf(PropertyMapping line) {
        return line instanceof PropertyMapping.Join join ? join.targetSetId() : null;
    }

    // ====================================================================
    // M2M cycle detection  —  rejects A.~src=B, B.~src=A (or longer) cycles
    // ====================================================================

    private static void detectM2MCycles(LegacyMappingDefinition md) {
        // Index PureClassMappings by target class FQN for fast walk.
        Map<String, ClassMapping.Pure> pureByTarget = new HashMap<>();
        for (ClassMapping cm : md.classMappings()) {
            if (cm instanceof ClassMapping.Pure pcm) {
                pureByTarget.put(pcm.className(), pcm);
            }
        }
        for (ClassMapping.Pure root : pureByTarget.values()) {
            Set<String> visiting = new LinkedHashSet<>();
            walkM2MChain(root, pureByTarget, visiting, md);
        }
    }

    private static void walkM2MChain(ClassMapping.Pure pcm,
                                    Map<String, ClassMapping.Pure> pureByTarget,
                                    Set<String> visiting, LegacyMappingDefinition md) {
        if (!visiting.add(pcm.className())) {
            throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                    "Circular M2M ~src chain detected in mapping '"
                  + md.qualifiedName() + "': " + String.join(" -> ", visiting)
                  + " -> " + pcm.className());
        }
        ClassMapping.Pure next = pureByTarget.get(pcm.sourceClass());
        // SELF-SOURCED Pure mapping (~src X on X): the engine's identity/
        // pass-through idiom (XStore linkage, objectReference shared
        // mappings) — the source is the RAW upstream instance, never a
        // recursive route through the same set; a self-edge is a LEAF,
        // not a cycle (the corpus compiles these; only multi-set loops
        // are genuine ~src cycles)
        if (next != null && next != pcm) {
            walkM2MChain(next, pureByTarget, visiting, md);
        }
        visiting.remove(pcm.className());
    }

    /** A class mapping's kind, as its grammar names it (for a message). */
    private static String kindOf(ClassMapping cm) {
        return switch (cm) {
            case ClassMapping.Relational r -> "a Relational";
            case ClassMapping.Pure p -> "a Pure (M2M)";
            case ClassMapping.Union u -> "an Operation (union)";
            case ClassMapping.Inheritance i -> "an Operation (inheritance)";
            case ClassMapping.RelationFunction f -> "a Relation";
        };
    }
}
