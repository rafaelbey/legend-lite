// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.builtin.Pure;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.SynthFqn;
import com.legend.error.UnsupportedMappingException;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;
import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.AssociationPropertyMapping;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.FunctionDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingDefinition;
import com.legend.model.PropertyMapping;
import com.legend.model.RelationalOperation;
import com.legend.model.SynthHat;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
/**
 * Association-mapping realization: multi-hop end injection (Option A), per-pair entry gathering, predicate-function synthesis (doc 5.6.1). Split from MappingNormalizer (the Doors split).
 */
final class AssociationSynthesis {

    private AssociationSynthesis() {}

    /**
     * Option A ({@code docs/MAPPING_LEGACY_TO_FUNCTION.md} §5.6.1b): a multi-hop
     * association end is realized as a class-typed Join PM on the end's
     * owning class, flowing through the same join-chain machinery as a
     * class-typed property mapping ({@link #emitJoinChain}). This pre-pass
     * appends those Join PMs to the relevant {@link ClassMapping.Relational}
     * before class-mapping synthesis. Single-hop ends are left to the
     * standalone {@code legacyAssocPredicate} path (§5.6.1).
     */
    static LegacyMappingDefinition injectMultiHopAssociationPMs(ResolvedMapping view,
                                                                 ModelBuilder model) {
        LegacyMappingDefinition md = view.raw();
        // INCLUDE-CLOSURE: the association entries, the owning class
        // mappings and the target unions may live in DIFFERENT mapping
        // definitions (multipleChainedJoins V4: top mapping = unions only,
        // includes carry the class sets and the pair entries). Navigation
        // behavior depends on the REQUESTING mapping's context, so the
        // top-level normalization injects — hoisting an included owner
        // set into this definition when needed (the hoisted copy shadows
        // the included one for this mapping's synthesis).
        List<AssociationLines.Line> lines = view.associationLines().all();
        if (lines.isEmpty()) return md;
        // className -> unqualified injections; className -> setId -> per-set
        // injections (pair entries bind to their SOURCE set only)
        Map<String, List<PropertyMapping>> byClass = new LinkedHashMap<>();
        Map<String, Map<String, List<PropertyMapping>>> bySet = new LinkedHashMap<>();
        // the lines of one property from one set go together, whichever mapping of the closure writes them
        Set<String> routedGroups = new HashSet<>();
        for (AssociationLines.Line line : lines) {
            if (line.ofItsSet() && line.join() != null) {
                routedGroups.add(line.source() + "\u0000" + line.property());
            }
        }
        for (AssociationLines.Line line : lines) {
            PropertyMapping.Join join = line.join();
            if (join == null) continue;
            boolean routed = !routedGroups.isEmpty()
                    && routedGroups.contains(line.source() + "\u0000" + line.property());
            if (join.joins().size() < 2 && !routed) {
                continue;   // single-hop -> predicate path
            }
            if (line.owner() == null) continue;
            // a per-pair entry on a UNION-mapped owner lands on its
            // SOURCE SET's own record too (legacy routes as composition,
            // §11 A2): the member's function carries the navigation and
            // the stack composes it from the arms
            String tgtSet = targetId(line.written());
            PropertyMapping.Join stamped = routed && tgtSet != null
                    && join.targetSetId() == null
                    ? new PropertyMapping.Join(join.propertyName(),
                            join.database(), join.joins(), tgtSet)
                    : join;
            String set = routed ? line.source() : line.written().sourceSetId();
            if (set != null) {
                bySet.computeIfAbsent(line.owner(), k -> new LinkedHashMap<>())
                        .computeIfAbsent(set,
                                k -> new ArrayList<>()).add(stamped);
            } else {
                byClass.computeIfAbsent(line.owner(), k -> new ArrayList<>())
                        .add(stamped);
            }
        }
        if (byClass.isEmpty() && bySet.isEmpty()) return md;
        List<ClassMapping> rewritten = new ArrayList<>(md.classMappings().size());
        Set<String> ownClasses = new HashSet<>();
        Set<String> ownSetIds = new HashSet<>();
        for (ClassMapping cm : md.classMappings()) {
            if (cm instanceof ClassMapping.Relational) {
                ownClasses.add(cm.className());
            }
            ownSetIds.add(ResolvedMapping.idOf(cm));
            ClassMapping.Relational injectedCm = withInjectedPMs(cm, byClass, bySet,
                    lineageOf(cm, view));
            rewritten.add(injectedCm != null ? injectedCm : cm);
        }
        // HOIST: an owner set that lives only in an INCLUDED definition is
        // copied up with its injections. Of a class this definition maps
        // through sets of its own, only a set with lines of its own is.
        Set<String> hoisted = new HashSet<>();
        Set<String> hoistedClasses = new HashSet<>();
        for (LegacyMappingDefinition m : view.closure.mappings()) {
            for (ClassMapping cm : m.classMappings()) {
                String id = ResolvedMapping.idOf(cm);
                if (ownSetIds.contains(id) || !hoisted.add(id)
                        || ownClasses.contains(cm.className())
                                && bySet.values().stream().noneMatch(sets -> sets.containsKey(id))) {
                    continue;
                }
                ClassMapping.Relational injectedCm = withInjectedPMs(MappingPrePass.withInherited(cm, view, model),
                        ownClasses.contains(cm.className()) ? Map.of() : byClass, bySet, lineageOf(cm, view));
                if (injectedCm != null) {
                    rewritten.add(injectedCm);
                    hoistedClasses.add(cm.className());
                }
            }
        }
        return md.withClassMappings(keepingRoots(rewritten, hoistedClasses, view, model));
    }

    /** The id of the set {@code line} goes to, null where it names none. */
    static @com.legend.base.Nullable String targetId(AssociationPropertyMapping line) {
        return line.body() instanceof PropertyMapping.Join join && join.targetSetId() != null
                ? join.targetSetId() : line.targetSetId();
    }

    /** {@code sets}, each of {@code classes} with the root {@code view} gives it, starred: a class's root is its
     *  starred set or its only one, and a copy is one more, or the only one this mapping has. */
    private static List<ClassMapping> keepingRoots(List<ClassMapping> sets, Set<String> classes,
            ResolvedMapping view, ModelBuilder model) {
        List<ClassMapping> out = new ArrayList<>(sets.size());
        Set<String> rootElsewhere = new java.util.LinkedHashSet<>();
        for (ClassMapping cm : sets) {
            rootElsewhere.add(cm.className());
        }
        rootElsewhere.retainAll(classes);
        for (ClassMapping cm : sets) {
            if (!classes.contains(cm.className())) {
                out.add(cm);
                continue;
            }
            ClassMapping root = view.root(cm.className());
            boolean isRoot = root != null && ResolvedMapping.idOf(root).equals(ResolvedMapping.idOf(cm));
            if (isRoot) {
                rootElsewhere.remove(cm.className());
            }
            out.add(cm.root() == isRoot ? cm : withRoot(cm, isRoot));
        }
        for (String cls : rootElsewhere) {
            ClassMapping root = view.root(cls);
            if (root != null) {
                ClassMapping whole = MappingPrePass.withInherited(root, view, model);
                out.add(whole.root() ? whole : withRoot(whole, true));
            }
        }
        return out;
    }

    /** A set's EXTENDS lineage: its own id, then each ancestor's (a set
     * inherits the pair entries its ancestors own — engine
     * allSuperSetImplementationIds). */
    private static List<String> lineageOf(ClassMapping cm, ResolvedMapping view) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String cur = ResolvedMapping.idOf(cm);
        while (cur != null && seen.add(cur)) {
            out.add(cur);
            ClassMapping up = view.set(cur);
            cur = up instanceof ClassMapping.Relational ur ? ur.extendsSetId() : null;
        }
        return out;
    }

    private static ClassMapping withRoot(ClassMapping set, boolean root) {
        return switch (set) {
            case ClassMapping.Relational r -> new ClassMapping.Relational(r.className(), r.setId(), r.extendsSetId(),
                    root, r.mainTable(), r.filter(), r.distinct(), r.groupBy(), r.primaryKey(), r.propertyMappings(),
                    r.propertyTargetSets(), r.aggregation());
            case ClassMapping.Pure p -> new ClassMapping.Pure(p.className(), p.setId(), p.extendsSetId(), root,
                    p.sourceClass(), p.filter(), p.propertyBindings(), p.aggregateViews());
            case ClassMapping.Union u -> new ClassMapping.Union(u.className(), u.setId(), u.extendsSetId(), root,
                    u.memberSetIds(), u.merge());
            case ClassMapping.Inheritance i -> new ClassMapping.Inheritance(i.className(), i.setId(),
                    i.extendsSetId(), root);
            case ClassMapping.RelationFunction f -> new ClassMapping.RelationFunction(f.className(), f.setId(),
                    f.extendsSetId(), root, f.funcRef(), f.inlineSource(), f.columns(), f.primaryKey());
        };
    }

    /** The class mapping with this class's/set's pending injections
     * appended; null when none apply. */
    private static ClassMapping.@com.legend.base.Nullable Relational withInjectedPMs(ClassMapping cm,
            Map<String, List<PropertyMapping>> byClass,
            Map<String, Map<String, List<PropertyMapping>>> bySet, List<String> lineage) {
        if (!(cm instanceof ClassMapping.Relational rcm)) return null;
        List<PropertyMapping> add = new ArrayList<>();
        List<PropertyMapping> forClass = byClass.get(rcm.className());
        if (forClass != null) add.addAll(forClass);
        // per-SET injections match by SET ID under any owner key: the
        // association end's owner may be a SUPERCLASS of the set's class
        // (ownedVehicles on VehicleOwner, set per1 maps Person — the
        // sourceSetId pins the exact set; set ids are unique in scope).
        // An ANCESTOR set's entries are inherited (extends lineage), a
        // property the set already maps (or a nearer ancestor's entry)
        // shadowing them.
        Set<String> have = new HashSet<>();
        for (PropertyMapping pm : rcm.propertyMappings()) {
            have.add(pm.propertyName());
        }
        for (String id : lineage) {
            boolean own = id.equals(ResolvedMapping.idOf(rcm));
            for (Map<String, List<PropertyMapping>> sets : bySet.values()) {
                List<PropertyMapping> forSet = sets.get(id);
                if (forSet == null) continue;
                for (PropertyMapping pm : forSet) {
                    if (own || have.add(pm.propertyName())) {
                        add.add(pm);
                    }
                }
            }
            if (own) {
                for (PropertyMapping pm : add) {
                    have.add(pm.propertyName());
                }
            }
        }
        // EMBEDDED-set sources: an entry keyed <thisSetId>_<embProp> (or
        // the default <classFqnUnderscored>_<embProp>) belongs INSIDE this
        // set's embedded block — location[f1_address, loc] appends to
        // Firm[f1]'s address block, whose join chain then hoists through
        // the ordinary embedded sub-PM machinery.
        List<PropertyMapping> pms = new ArrayList<>(rcm.propertyMappings());
        boolean nested = false;
        String sid = ResolvedMapping.idOf(rcm);
        String classId = com.legend.model.SetId.defaultFor(rcm.className());
        for (Map<String, List<PropertyMapping>> anySets : bySet.values()) {
            for (var en : anySets.entrySet()) {
                String key = en.getKey();
                String prop = key.startsWith(sid + "_")
                        ? key.substring(sid.length() + 1)
                        : key.startsWith(classId + "_")
                                ? key.substring(classId.length() + 1) : null;
                if (prop == null) {
                    continue;
                }
                for (int i = 0; i < pms.size(); i++) {
                    if (pms.get(i) instanceof PropertyMapping.Embedded emb
                            && emb.propertyName().equals(prop)) {
                        List<PropertyMapping> sub =
                                new ArrayList<>(emb.propertyMappings());
                        sub.addAll(en.getValue());
                        pms.set(i, new PropertyMapping.Embedded(
                                emb.propertyName(), sub));
                        nested = true;
                    }
                }
            }
        }
        if (add.isEmpty() && !nested) return null;
        pms.addAll(add);
        return new ClassMapping.Relational(
                rcm.className(), rcm.setId(), rcm.extendsSetId(), rcm.root(),
                rcm.mainTable(), rcm.filter(), rcm.distinct(), rcm.groupBy(),
                rcm.primaryKey(), pms, rcm.propertyTargetSets(), rcm.aggregation());
    }


    /** Record WHY no predicate binding was emitted for {@code am}, under the
     * association's own poison key, so the query-side "association not
     * mapped" wall can say it (audit 2026-09-15 P3-3: these paths withheld
     * the binding with no reason and the user got a reasonless wall). Not an
     * error: the reason surfaces only if someone navigates. */
    private static void recordWithheld(ResolvedMapping md, AssociationDefinition ad, MappingLedger ledger,
            String reason) {
        ledger.poison(new com.legend.model.PoisonKey.ForAssociation(ad.qualifiedName()),
                "no predicate binding was emitted: " + reason
                        + "; mapping=" + md.qualifiedName());
    }

    /** The class association property {@code propName} holds; null where it is neither end's, or that end is no plain
     *  class. */
    static @com.legend.base.Nullable String associationTargetClass(AssociationDefinition ad, String propName) {
        if (ad.property1().propertyName().equals(propName)) {
            return MappingNormalizer.nameRefOrNull(ad.property1().targetClass());
        }
        if (ad.property2().propertyName().equals(propName)) {
            return MappingNormalizer.nameRefOrNull(ad.property2().targetClass());
        }
        return null;
    }

    /** The association each association mapping of {@code md} maps, by position; null where the model has none. */
    static com.legend.model.@com.legend.base.Nullable AssociationDefinition[] associations(
            LegacyMappingDefinition md, ModelBuilder model) {
        List<AssociationMapping> written = md.associationMappings();
        com.legend.model.@com.legend.base.Nullable AssociationDefinition[] found =
                new AssociationDefinition[written.size()];
        for (int i = 0; i < found.length; i++) {
            found[i] = resolveAssociation(model, md, written.get(i)).orElseGet(MissProbe::miss);
        }
        return found;
    }

    /** The mapped association, resolved through the MAPPING's import
     * scope when the header spells a SIMPLE name (the engine grammar:
     * {@code Driver : Relational { AssociationMapping (...) }} inside a
     * file importing the model package). */
    private static java.util.Optional<AssociationDefinition> resolveAssociation(
            ModelBuilder model, LegacyMappingDefinition md,
            AssociationMapping am) {
        String name = am.associationName();
        var direct = model.findAssociation(name);
        if (direct.isPresent() || name.contains("::")) {
            return direct;
        }
        for (String pkg : model.importsOf(md.qualifiedName()).wildcards()) {
            var hit = model.findAssociation(pkg + "::" + name);
            if (hit.isPresent()) {
                return hit;
            }
        }
        // same-package fallback (an unimported sibling)
        int cut = md.qualifiedName().lastIndexOf("::");
        return cut < 0 ? java.util.Optional.empty()
                : model.findAssociation(
                        md.qualifiedName().substring(0, cut) + "::" + name);
    }

    /** The sets the predicate of an association mapping of {@code ad} pairs, by the ids its lines go between. None for a
     *  model join, which pairs every set of the two classes. */
    static List<MappingDefinition.AssociationBinding.Ends> ends(AssociationDefinition ad,
            @com.legend.base.Nullable ResolvedAssociation resolved) {
        if (resolved instanceof ResolvedAssociation.OfObjects of) {
            return of.between();
        }
        AssociationPropertyMapping line = resolved instanceof ResolvedAssociation.Predicate predicate
                ? predicate.line() : null;
        if (line == null) {
            return List.of();
        }
        boolean toFirst = ad.property1().propertyName().equals(line.propertyName());
        return List.of(new MappingDefinition.AssociationBinding.Ends(
                com.legend.model.SetId.of(toFirst ? targetId(line) : line.sourceSetId(),
                        ad.property1().targetClassFqn()),
                com.legend.model.SetId.of(toFirst ? line.sourceSetId() : targetId(line),
                        ad.property2().targetClassFqn())));
    }

    /** The function of the association mapping at {@code position} of {@code md}, one the record did not refuse
     *  (it refuses a mapping of an association the model has not, whichever its kind). */
    static @com.legend.base.Nullable FunctionDefinition synthesizeAssociationMapping(ResolvedMapping md,
                                                                  int position,
                                                                  MappingLedger ledger) {
        AssociationMapping am = md.associationMappings().get(position);
        AssociationDefinition ad = java.util.Objects.requireNonNull(md.association(position),
                "the association of an association mapping the record did not refuse");
        String classA = ad.property1().targetClassFqn();
        String classB = ad.property2().targetClassFqn();
        ResolvedAssociation.Predicate resolved;
        switch (am) {
            case AssociationMapping.ModelJoin mj -> {
                ResolvedAssociation.OfObjects join = resolved(md, position);
                return function(md, mj, AssociationConditions.FIRST, classA, AssociationConditions.SECOND, classB,
                        provenance(md, mj), b -> AssociationConditions.writtenModelJoin(b, join.condition().found(),
                                md.qualifiedName()));
            }
            case AssociationMapping.Cross xs -> {
                ResolvedAssociation.OfObjects cross = resolved(md, position);
                return function(md, xs, AssociationConditions.FIRST, classA, AssociationConditions.SECOND, classB,
                        provenance(md, xs), b -> AssociationConditions.written(b, cross.condition().found()));
            }
            case AssociationMapping.Relational rel -> resolved = resolved(md, position);
        }
        AssociationPropertyMapping firstAm = resolved.line();
        if (firstAm == null) {
            Set<String> written = new java.util.LinkedHashSet<>();
            for (AssociationLines.Line line : md.associationLines().own(position)) {
                written.add("'" + line.property() + "' from '" + line.source() + "'");
            }
            recordWithheld(md, ad, ledger, "each of its lines is read from the set it is written for, "
                    + String.join(", ", written));
            return null;
        }
        FunctionDefinition.Synthesized from = new FunctionDefinition.Synthesized(SynthHat.ASSOC, md.qualifiedName(),
                am.associationName(), firstAm.propertyName()).ofRelationalLanguage();
        if (!(firstAm.body() instanceof PropertyMapping.Join firstJoin)) {
            return function(md, am, classA, classB, from, b -> {
                throw new UnsupportedMappingException(
                        "AssociationMapping property body kind "
                      + firstAm.body().getClass().getSimpleName()
                      + " not supported (only Join bodies are bridged); mapping="
                      + md.qualifiedName()
                      + ". See docs/MAPPING_LEGACY_TO_FUNCTION.md §5.6.");
            });
        }
        // Multi-hop association: realized as per-end navigation injected into
        // the class realizing functions (Option A; see
        // docs/MAPPING_LEGACY_TO_FUNCTION.md §5.6.1b). A (A,B)->Boolean predicate
        // cannot bind the intermediate row, so no standalone predicate is
        // emitted — return null and let injectMultiHopAssociationPMs handle it.
        if (firstJoin.joins().size() >= 2) {
            return null;
        }
        // First-PM-wins is RETAINED (audit 23 probed-and-reverted): a
        // direction-agreement wall broke testSimpleQueryToAssociationMapping
        // + testProjectThroughAssoWithAssociationMapping — classic
        // association mappings legitimately spell the two directions with
        // DIFFERENT (inverse-equivalent) joins, and the first join's
        // predicate is row-correct for both (engine joins are
        // direction-neutral). Residual: two directions with genuinely
        // NON-equivalent joins would still take the first silently.
        // An end class with NO ~mainTable mapping (its properties live only
        // as Join PMs on the other end) cannot anchor a standalone
        // (A,B)->Boolean predicate — no binding is emitted, and NAVIGATING
        // the association stays loud at resolve time ("association not
        // mapped in mapping"). Declaring it is not an error.
        // ENGINE RULE: an end written with a set id (prop[sourceId, targetId])
        // anchors on THAT set (RelationalValidator.validateAssociationId); an
        // end without one keeps the class rule below
        Found<EndAnchors> anchors = resolved.anchors();
        if (anchors == null || anchors.value() == null && anchors.failure() == null) {
            // WITHHELD, with the reason recorded: navigating this association
            // is loud at resolve time, and before audit 2026-09-15 P3-3 the
            // wall had NO reason to read — the binding simply was not there
            recordWithheld(md, ad, ledger, "end class '" + resolved.tableless()
                    + "' has no table to anchor a (source, target) predicate on"
                    + " (its properties live only as Join property mappings on the"
                    + " other end, or neither end's set is visible from this"
                    + " mapping); declaring the association is not an error, but"
                    + " navigating it has no step");
            return null;
        }
        // an OPERATION-mapped end (union / inheritance) has no one table
        // to anchor on: its pairs inject onto the member sets (above), and
        // a class-level predicate anchored on one member's table would join
        // that member alone — no predicate; a navigation without a step is
        // loud at demand
        if (md.unionOf(classA) != null || md.inheritanceOf(classA) != null
                || md.unionOf(classB) != null || md.inheritanceOf(classB) != null) {
            recordWithheld(md, ad, ledger, "an end class is OPERATION-mapped"
                    + " (union or inheritance), so there is no single table to anchor a"
                    + " (source, target) predicate on — the pair entries inject onto the"
                    + " member sets instead; a navigation that finds no step here is loud");
            return null;
        }

        // A SELF-JOIN between two DIFFERENT classes over ONE table (the
        // store's single-table hierarchy: TableAlias -> Table, both rows of
        // relational_elements): the join's table-named side is the first
        // line's SOURCE set and {target} its target set — when that source
        // set maps classB, {target} is classA's row. Same-class
        // self-associations keep the pinned convention (property1's
        // destination on tgtRow; the resolver reverses by property name).
        ClassMapping srcSet = !classA.equals(classB) && firstAm.sourceSetId() != null
                ? md.set(firstAm.sourceSetId()) : null;
        boolean targetIsA = srcSet != null && srcSet.className().equals(classB);
        Found<Landed> joined = java.util.Objects.requireNonNull(resolved.landed(),
                "the join of an association's predicate");
        // The condition is over the two ends' ROWS, whose tables the load knows: the call holds them, and the
        // resolver reads them there instead of re-deriving them from the classes' mappings.
        return function(md, am, classA, classB, from, b -> {
            EndAnchors at = anchors.found();
            Landed landed = joined.found();
            boolean swap = targetIsA && MappingNormalizer.containsTargetColumnRef(landed.on());
            return b.linked(at.a().rows(b, md.views()), at.b().rows(b, md.views()),
                    (src, tgt) -> predicate(b, landed, at.a().table(), swap ? tgt : src, swap ? src : tgt, md));
        });
    }

    private static FunctionDefinition.Synthesized provenance(ResolvedMapping md, AssociationMapping am) {
        return new FunctionDefinition.Synthesized(SynthHat.ASSOC, md.qualifiedName(), am.associationName());
    }

    /** The function {@code am} is realized as: whether an object of each of its two classes, a and b, are linked. */
    private static FunctionDefinition function(ResolvedMapping md, AssociationMapping am, String classA, String classB,
            FunctionDefinition.Synthesized from, com.legend.compiler.spec.BodyWriter body) {
        return function(md, am, "a", classA, "b", classB, from, body);
    }

    /** {@link #function}, its two objects under names of their own. */
    private static FunctionDefinition function(ResolvedMapping md, AssociationMapping am, String first, String classA,
            String second, String classB, FunctionDefinition.Synthesized from,
            com.legend.compiler.spec.BodyWriter body) {
        FunctionDefinition.ParameterDefinition a = new FunctionDefinition.ParameterDefinition(
                first, new TypeExpression.NameRef(classA), Multiplicity.Concrete.PURE_ONE);
        FunctionDefinition.ParameterDefinition b = new FunctionDefinition.ParameterDefinition(
                second, new TypeExpression.NameRef(classB), Multiplicity.Concrete.PURE_ONE);
        return new FunctionDefinition(
                SynthFqn.mappingAssoc(md.qualifiedName(), am.associationName()),
                List.of(), List.of(), List.of(a, b),
                new TypeExpression.NameRef("meta::pure::metamodel::type::Boolean"),
                Multiplicity.Concrete.PURE_ONE,
                body,
                List.of(), List.of())
                .withSynthesizedFrom(from);
    }

    /** What the record resolved of the association mapping at {@code position} of {@code md}, of the kind its
     *  function is written from. */
    @SuppressWarnings("unchecked")
    private static <R extends ResolvedAssociation> R resolved(ResolvedMapping md, int position) {
        return (R) java.util.Objects.requireNonNull(md.resolvedAssociation(position),
                "an association mapping the record did not refuse, as it resolved it");
    }

    /** The two ends' predicate anchor tables: each end's own set's table
     * when this mapping's closure sees it; otherwise — an end class mapped
     * OUTSIDE the closure (the stress corpus' reporting::BookHasRollup:
     * the association is mapped in the rollup mapping, positions::Book in
     * the positions mapping, and only the queried mapping includes both;
     * the engine resolves an association's ends under the QUERIED
     * mapping) — the table the single-hop join names for that end, which
     * is the same table any including mapping's set would bind. Null
     * when neither end is visible (there is nothing to orient the join
     * by) or the join does not name exactly one other table. */
    /** The two ends' anchor tables, {@code a} for classA and {@code b} for classB. */
    record EndAnchors(StoreRelation a, StoreRelation b) {
    }

    /** The two ends' OWN anchors for an association mapping's line, {@code a} for classA and {@code b} for
     *  classB, either null when that end has no table this mapping sees. */
    record OwnAnchors(@com.legend.base.Nullable StoreRelation a, @com.legend.base.Nullable StoreRelation b) {
    }

    /** {@code line}'s own anchors (the engine's rule, {@link #endAnchor}). */
    static OwnAnchors lineAnchors(ResolvedMapping md, AssociationDefinition ad, AssociationPropertyMapping line,
            ModelBuilder model) {
        String srcId = line.sourceSetId();
        String tgtId = targetId(line);
        boolean onProperty1 = ad.property1().propertyName().equals(line.propertyName());
        return new OwnAnchors(
                endAnchor(md, ad.property1().targetClassFqn(), onProperty1 ? tgtId : srcId, model),
                endAnchor(md, ad.property2().targetClassFqn(), onProperty1 ? srcId : tgtId, model));
    }

    static @com.legend.base.Nullable EndAnchors endAnchors(OwnAnchors own, String joinDb,
            ModelBuilder.IndexedJoin join, ModelBuilder model) {
        StoreRelation a = own.a();
        StoreRelation b = own.b();
        if (a != null && b != null) {
            return new EndAnchors(a, b);
        }
        StoreRelation known = a != null ? a : b;
        if (known == null) {
            return null;
        }
        if (join.navigates()) {
            throw RelOpTranslator.gap("JoinNavigation inside join condition");
        }
        String other = join.landsOn(known.table());     // a self-join: {target} is the same table
        if (other == null) {
            return null;
        }
        StoreRelation derived = StoreRelation.of(new LegacyMappingDefinition.TableReference(joinDb, other), model);
        return a != null ? new EndAnchors(a, derived) : new EndAnchors(derived, known);
    }

    /** The one hop of a predicate's line, {@code join} read from {@code hopDb}, between the tables of {@code ends}:
     *  its condition, {@code on}, each plain view it names but an end's own read as the table that reads, and the
     *  table it lands on, the second end's. */
    record Landed(RelationalOperation on, String table) {
    }

    static Landed landed(ModelBuilder.IndexedJoin join, String joinName, String hopDb, EndAnchors ends,
            String association, AssociationDefinition ad, ResolvedMapping md, ModelBuilder model) {
        String sourceTable = ends.a().table();
        String classBTable = ends.b().table();
        if (!Landing.mayReadAView(join, model) && classBTable.equals(join.landsOn(sourceTable))) {
            return new Landed(join.on(), classBTable);
        }
        RelationalOperation on = MappingNormalizer.resolveViewRefsInJoin(
                join.on(), hopDb, sourceTable, model, md.views(), md,
                model.findView(hopDb, sourceTable).isPresent() ? sourceTable : null,
                model.findView(hopDb, classBTable).isPresent() ? classBTable : null,
                /*anySide*/ true);
        String targetTable = MappingNormalizer.determineTargetTable(on, sourceTable,
                joinName, association, 1, md.qualifiedName());
        if (!targetTable.equals(classBTable)) {
            // a join landing on classB's OWN main source is fine even
            // when that source is a VIEW — the class-source override
            // already expands it, so tgtRow IS the view relation's row
            // (declared column names); any OTHER view target stays a
            // named wall
            MappingNormalizer.requireNonViewTarget(targetTable, hopDb, joinName, model, md);
            // the call declares tgtRow's row type as classB's ~mainTable; the
            // join must actually land there, or the lambda's column reads
            // would silently mistype
            throw new UnsupportedMappingException(
                    "AssociationMapping join '" + joinName + "' lands on table '"
                  + targetTable + "' but the target end class '" + ad.property2().targetClassFqn()
                  + "' is mapped to ~mainTable '" + classBTable + "'; an "
                  + "association joining through a non-mainTable row is not "
                  + "supported. Association='" + association + "', mapping="
                  + md.qualifiedName());
        }
        return new Landed(on, targetTable);
    }

    /** The condition an association's join {@code landed} makes: {@code named} the row of the table it names,
     *  {@code sourceTable}, and {@code target} the row of its {@code {target}}. */
    private static TypedSpec predicate(BodyBuilder b, Landed landed, String sourceTable, TypedSpec named, TypedSpec target,
            ResolvedMapping md) {
        Map<String, TypedSpec> tables = new LinkedHashMap<>();
        tables.put(sourceTable, named);
        if (!landed.table().equals(sourceTable)) {
            tables.put(landed.table(), target);
        }
        return new RelOpTranslator(b, tables, target, null, RelOpTranslator.PipelineView.outside(true, md.names()))
                .translate(landed.on());
    }

    /** The set whose table ANCHORS an association end in the predicate: the class's own
     * root/sole set, or — for a class mapped ONLY as an
     * EMBEDDED block — the OWNING set (engine: an embedded
     * set implementation shares its owner's table; Join Firm_Organizations
     * anchors on PERSON_FIRM_DENORM). Null when neither has a table. */
    static ClassMapping.@com.legend.base.Nullable Relational anchorOf(ResolvedMapping md, String classFqn,
            ModelBuilder model) {
        ClassMapping.Relational own = md.readFrom(classFqn);
        if (own != null) {
            return own;
        }
        for (LegacyMappingDefinition m : md.closure()) {
            for (ClassMapping cm : m.classMappings()) {
                if (!(cm instanceof ClassMapping.Relational rcm)) {
                    continue;
                }
                for (PropertyMapping pm : rcm.propertyMappings()) {
                    if (!(pm instanceof PropertyMapping.Embedded
                            || pm instanceof PropertyMapping
                                    .OtherwiseEmbedded)) {
                        continue;
                    }
                    ClassDefinition owner =
                            model.knowledge().mappedClass(m.qualifiedName(), rcm.className());
                    TypeExpression pt = owner == null ? null
                            : model.knowledge().propertyType(owner, pm.propertyName());
                    if (pt instanceof TypeExpression.NameRef nr
                            && nr.name().equals(classFqn) && md.mainNameOf(rcm) != null) {
                        return rcm;
                    }
                }
            }
        }
        return null;
    }

    /** One end's anchor: the set its id names when written and resolvable
     * (the engine's rule), else the class's ({@link #anchorOf}). An
     * unresolvable id is only a WARNING in the engine
     * (validateAssociationId's useWarning), so the class rule stands in. */
    private static @com.legend.base.Nullable StoreRelation endAnchor(ResolvedMapping md, String classFqn,
            @com.legend.base.Nullable String setId, ModelBuilder model) {
        ClassMapping.Relational byId = setId == null ? null : anchorOfSet(md, setId);
        ClassMapping.Relational anchor = byId != null && md.mainNameOf(byId) != null ? byId
                : anchorOf(md, classFqn, model);
        return anchor == null ? null : md.mainOf(anchor, model);
    }

    /** The set whose table the set {@code setId} names has: a Relational set
     * itself, or — an EMBEDDED set, id {@code <ownerId>_<property>} —
     * its owner (engine findMainTableAlias: an embedded set shares its
     * owner's main table). Null when the id names no such set. */
    private static ClassMapping.@com.legend.base.Nullable Relational anchorOfSet(ResolvedMapping md, String setId) {
        if (md.set(setId) instanceof ClassMapping.Relational rcm) {
            return rcm;
        }
        for (int cut = setId.lastIndexOf('_'); cut > 0; cut = setId.lastIndexOf('_', cut - 1)) {
            String prop = setId.substring(cut + 1);
            if (md.set(setId.substring(0, cut)) instanceof ClassMapping.Relational owner
                    && owner.propertyMappings().stream().anyMatch(pm ->
                            (pm instanceof PropertyMapping.Embedded
                                    || pm instanceof PropertyMapping.OtherwiseEmbedded)
                                    && pm.propertyName().equals(prop))) {
                return owner;
            }
        }
        return null;
    }
}
