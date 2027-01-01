// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.ModelBuilder;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.AssociationMapping;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PropertyMapping;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * VALIDATION BEFORE SYNTHESIS (T4.1 step 5): the user-model checks Phase
 * E used to raise from inside a class's synthesis — a property mapping
 * naming a property its class does not declare, an M2M binding whose
 * {@code [source, target]} route is not benign — run over every set of
 * the pre-passed mapping before any synthesis, with §6's line held:
 * a STRICT build rejects them (the engine rejects them at compile time),
 * a MODULE build records them as per-set poisons and synthesis skips
 * the set (the binding is withheld; the reason raises at use). The
 * roadmap gaps ({@code UnsupportedMappingException}) are not validation:
 * they stay per-set poisons in both builds.
 *
 * <p>The record (the normalizer on demand, step 1, 2026-12-16; {@link #record}): once every mapping is pre-passed
 * and validated, the reference and structure checks the expansion raised from inside ({@link MappingReferences}),
 * over the sets the expansion synthesizes in its order, then over the association mappings, then every column the
 * sets' property mappings read. A set's first reason wins (these checks' before the record's); a strict build
 * rejects the first in that order (the sets', the associations', the columns').
 */
final class MappingValidation {

    private MappingValidation() {}

    /** What the validation found: the invalid sets BY SET ID and the invalid association mappings BY POSITION in
     *  the mapping's list (no construction step rebuilds or reorders that list), each with its reason, and the
     *  error a strict build rejects. */
    record Findings(Map<String, ModelException> sets, Map<Integer, ModelException> associations,
            @com.legend.base.Nullable ModelException first,
            com.legend.model.@com.legend.base.Nullable LegacyMappingDefinition expansionMapping,
            Map<ClassMapping, Resolved> resolved,
            com.legend.normalizer.@com.legend.base.Nullable ResolvedAssociation[] resolvedAssociations,
            Map<ClassMapping, SetFrame> frames, @com.legend.base.Nullable AssociationLines associationLines) {
    }

    /** What each relational set's class declares of its lines, by the set, and the sets whose lines break the build's
     *  rules of them, each with its error, which {@link #run} reports in the sets' order. */
    record Names(Map<ClassMapping, Declared> declared, Map<ClassMapping, ModelException> refused) {
    }

    /** {@link #validatePmNames} of every relational set of {@code r}. */
    static Names names(ResolvedMapping r, ModelBuilder model) {
        Map<ClassMapping, Declared> declared = new java.util.IdentityHashMap<>();
        Map<ClassMapping, ModelException> refused = new java.util.IdentityHashMap<>(1);
        for (ClassMapping cm : r.classMappings()) {
            if (cm instanceof ClassMapping.Relational rcm) {
                try {
                    Declared lines = validatePmNames(rcm, model, r.raw(),
                            rcm.extendsSetId() == null ? null : declared.get(r.set(rcm.extendsSetId())));
                    if (lines != null) {
                        declared.put(rcm, lines);
                    }
                } catch (ModelException e) {
                    refused.put(rcm, e);
                }
            }
        }
        return new Names(declared, refused);
    }

    /** The invalid sets of {@code md} BY SET ID, in declaration order, with
     * the engine's compile-time rejection of each — recorded, never thrown
     * here: the driver applies strict/module (B4). The key is the set's id,
     * never the object: later construction steps (the multi-hop injection)
     * rebuild the {@code ClassMapping} records, and an identity key lost the
     * verdict there (audit 2026-09-15 P0-1, proven by probe); declaration
     * order makes "a strict build rejects the first" a stable statement
     * (P0-2). Mapping-level errors (duplicate ids) still throw: they are the
     * mapping's, not a set's. {@code refused}: the sets that broke the rules of
     * their lines' names ({@link #names}). */
    static Findings run(ResolvedMapping r, Map<ClassMapping, ModelException> refused, ModelBuilder model) {
        LegacyMappingDefinition md = r.raw();
        // MAPPING-level errors the engine's compiler raises (R5): a class
        // mapping id taken by two distinct sets across the include closure,
        // (an include listed twice is rejected where the include graph is
        // first walked, StoreSubstitutionRewrite.resolveAllStores). Thrown in BOTH builds — a module build
        // walls the whole mapping through the pre-pass's own catch, exactly
        // as the engine rejects the mapping.
        MappingClosures.Closure closure = MappingClosures.of(model).closure(md.qualifiedName());
        // a class the mapping maps by several sets has exactly one root among them, counted over the sets AS
        // WRITTEN (ModelBuilder.classMappingRoots, the rule's one implementation: the builder asks it too, where
        // its index cannot hold the mapping). No root at all loaded until 2026-12-19, and the class was refused
        // only where a query fetched it (legend-engine's own compile tests, testClassMappingsRootsCount)
        ModelException roots = ModelBuilder.classMappingRoots(md);
        if (roots != null) {
            throw roots;
        }
        // an enumeration mapping's source values are of one kind: text, whole numbers or another enumeration's values
        // (legend-engine's MappingValidator.validateEnumerationMappings, run before its ids' checks; legend-pure:
        // "Only one source Type is allowed for an Enumeration Mapping"). Both upstream compilers refuse it when they
        // compile the mapping, used or not; lite let it through until 2026-12-19 (legend-engine's own compile tests,
        // testEnumerationMappingMixedSourceValueType). legend-engine checks the values written in today's JSON form
        // alone (its TODO for the older forms); lite's model does not keep which form it read, and refuses any, as
        // legend-pure does (register row enumeration-mapping-source-types)
        for (com.legend.model.EnumerationMapping em : md.enumerationMappings()) {
            Class<?> kind = null;
            for (com.legend.model.EnumerationMapping.EnumValueMapping value : em.valueMappings()) {
                for (com.legend.model.EnumerationMapping.SourceValue source : value.sourceValues()) {
                    if (kind == null) {
                        kind = source.getClass();
                    } else if (kind != source.getClass()) {
                        throw new ModelException(LegendCompileException.Phase.MODEL,
                                com.legend.error.CompileKind.ENUMERATION_MAPPING_SOURCE_TYPES, List.of(),
                                md.qualifiedName());
                    }
                }
            }
        }
        // no class mapping id is written twice across the mapping and its includes: upstream's rule, over the
        // sets as written (an id a relational set shares with a ServiceStore set is taken twice; until 2026-12-19
        // only the sets the model keeps were read)
        String writtenTwice = closure.duplicateWrittenId();
        if (writtenTwice != null) {
            throw ModelBuilder.duplicateClassMappingIds(writtenTwice, md.qualifiedName());
        }
        // the same of the closure's enumeration mappings' ids, after the class mappings' as legend-engine's
        // validateMappingElementIds checks them (legend-pure: "Duplicate mapping found with id"); let through until
        // 2026-12-19 (legend-engine's own compile tests, testDuplicatedEnumerationMappingIds)
        String dupEnumerationId = closure.duplicateEnumerationId();
        if (dupEnumerationId != null) {
            throw new ModelException(LegendCompileException.Phase.MODEL,
                    com.legend.error.CompileKind.DUPLICATE_ENUMERATION_MAPPING_IDS,
                    List.of(dupEnumerationId, md.qualifiedName()), md.qualifiedName());
        }
        // an enumeration mapping names an enumeration that is declared: by the model (or a library it is compiled
        // over, indexed before phase E), by the boot layer's prelude (its enumerations join the index only at the E-to-F
        // gate, Compiler.boot(), so they are read from the prelude itself, the source the name resolver's boot universe
        // reads: DayOfWeek, Month, DurationUnit, ...), or by the native catalog. legend-engine refuses one that is not
        // when it compiles the mapping, used or not ("Can't find enumeration 'w::NoSuchEnum'", the engine runner,
        // 2026-12-17, PR #333); lite let it through until then. The mapping's own error, so thrown in both builds, as
        // the duplicate ids above
        for (com.legend.model.EnumerationMapping em : md.enumerationMappings()) {
            if (model.findEnum(em.enumName()).isEmpty()
                    && !com.legend.builtin.Prelude.enumFqns().contains(em.enumName())
                    && com.legend.builtin.Pure.findNativeEnum(em.enumName()).isEmpty()) {
                throw new ModelException(LegendCompileException.Phase.MODEL, com.legend.error.CompileKind.MISSING,
                        List.of("enumeration", em.enumName()), md.qualifiedName());
            }
        }
        Map<String, ModelException> invalid = new LinkedHashMap<>();
        List<ModelException> inOrder = new ArrayList<>();
        for (ClassMapping cm : md.classMappings()) {
            try {
                switch (cm) {
                    case ClassMapping.Relational rcm -> {
                        ModelException e = refused.get(rcm);
                        if (e != null) {
                            keepFirst(invalid, ResolvedMapping.idOf(rcm), e, inOrder);
                        }
                    }
                    case ClassMapping.Pure pcm -> validateM2mRoutes(pcm, model, r);
                    case ClassMapping.Union u -> validateUnionMembers(u, r);
                    default -> { }
                }
            } catch (ModelException e) {
                keepFirst(invalid, ResolvedMapping.idOf(cm), e, inOrder);
            }
        }
        return new Findings(invalid, Map.of(), inOrder.isEmpty() ? null : inOrder.get(0), null, Map.of(),
                new ResolvedAssociation[0], Map.of(), null);
    }

    /**
     * The record of {@code r} (the normalizer on demand, step 1), once EVERY mapping is pre-passed and validated
     * ({@code validated}: {@link #run}'s findings for {@code r}): the sets the expansion synthesizes (the association
     * ends injected, included sets hoisted with them), each as the expansion would meet it, a set already invalid
     * keeping its first reason; then the association mappings by position; then the columns. {@code prePassed}:
     * every mapping's pre-passed record, which say which classes the closure maps as the expansion's ledger reads
     * them ({@link MappingLedger#mappedInClosure}). The findings carry {@code validated}'s sets; their first is the
     * record's own.
     */
    static Findings record(ResolvedMapping r, ModelBuilder model, Map<String, ResolvedMapping> prePassed,
            Findings validated) {
        Map<String, ModelException> invalid = new LinkedHashMap<>(validated.sets());
        List<ModelException> inOrder = new ArrayList<>();
        // each relational set's frame, by the set: of a set already invalid too, which the structure rules read
        List<ClassMapping> held = r.classMappings();
        Map<ClassMapping, SetFrame> frames = new java.util.IdentityHashMap<>();
        for (ClassMapping cm : held) {
            if (cm instanceof ClassMapping.Relational rcm) {
                frames.put(rcm, SetFrame.of(rcm, r, model));
            }
        }
        // each set as it was resolved, by the set
        Map<ClassMapping, Resolved> resolved = new java.util.IdentityHashMap<>();
        ResolvedMapping view = MappingReferences.expansionView(r.writing(frames, resolved, model), model);
        // the view holds each of the mapping's sets at its place, an association's lines added to some: joins, which
        // name no main table, so a set so rebuilt has the frame it had. A set of an included mapping it holds a copy
        // of has one of its own
        List<ClassMapping> viewed = view.classMappings();
        for (int at = 0; at < viewed.size(); at++) {
            if (!(viewed.get(at) instanceof ClassMapping.Relational rcm) || frames.containsKey(rcm)) {
                continue;
            }
            if (at >= held.size()) {
                frames.put(rcm, SetFrame.of(rcm, view, model));
                continue;
            }
            if (!ResolvedMapping.idOf(held.get(at)).equals(ResolvedMapping.idOf(rcm))) {
                throw new IllegalStateException("the expansion's view moved the set "
                        + ResolvedMapping.idOf(held.get(at)) + " of " + r.qualifiedName());
            }
            frames.put(rcm, java.util.Objects.requireNonNull(frames.get(held.get(at)),
                    "the frame of a relational set of the mapping"));
        }
        Set<String> mapped = MappingLedger.mappedInClosure(r, prePassed);
        Map<String, Integer> setsPerClass = new HashMap<>();
        for (ClassMapping cm : view.classMappings()) {
            setsPerClass.merge(cm.className(), 1, Integer::sum);
        }
        // the first column each set reads that its store lacks, found as the set was resolved, in the sets' order
        Map<String, ModelException> columns = new LinkedHashMap<>();
        for (ClassMapping cm : view.classMappings()) {
            if (!invalid.isEmpty() && invalid.containsKey(ResolvedMapping.idOf(cm))) {
                continue;
            }
            try {
                resolved.put(cm, MappingReferences.checkSet(cm, view, model, mapped,
                        aggregateViews(cm, setsPerClass), resolved, columns));
            } catch (ModelException e) {
                keepFirst(invalid, ResolvedMapping.idOf(cm), e, inOrder);
            }
        }
        // the association mappings, by position (MappingNormalizer.normalizeMapping's association loop)
        Map<Integer, ModelException> invalidAssociations = new LinkedHashMap<>();
        List<AssociationMapping> associations = view.associationMappings();
        com.legend.normalizer.@com.legend.base.Nullable ResolvedAssociation[] resolvedAssociations =
                new ResolvedAssociation[associations.size()];
        for (int i = 0; i < associations.size(); i++) {
            try {
                resolvedAssociations[i] = MappingReferences.checkAssociation(i, view, model);
            } catch (ModelException e) {
                invalidAssociations.put(i, e);
                inOrder.add(e);
            }
        }
        // the columns the property mappings read, last: an error the expansion raised before stays first, and a
        // set refused for another rule is refused for that
        columns.forEach((id, e) -> keepFirst(invalid, id, e, inOrder));
        // the view these checks read is the one the expansion synthesizes: it rides the record (one view, computed
        // once)
        return new Findings(invalid, invalidAssociations, inOrder.isEmpty() ? null : inOrder.get(0), view.raw(),
                resolved, resolvedAssociations, frames, view.associationLines());
    }

    /** A set's first reason, kept; the order a strict build rejects in. */
    private static void keepFirst(Map<String, ModelException> invalid, String setId, ModelException e,
            List<ModelException> inOrder) {
        if (invalid.putIfAbsent(setId, e) == null) {
            inOrder.add(e);
        }
    }

    /** Whether the expansion synthesizes {@code cm}'s AggregationAware views (MappingNormalizer.normalizeMapping:
     *  a root or sole set's, never a non-root set of a class mapped several times). */
    private static boolean aggregateViews(ClassMapping cm, Map<String, Integer> setsPerClass) {
        return !(setsPerClass.getOrDefault(cm.className(), 0) > 1 && !cm.root());
    }

    /** An Operation union's every member set is a class mapping of the mapping or its includes, as legend-engine's
     * compiler requires (ClassMappingSecondPassBuilder: "Can't find class mapping"). */
    private static void validateUnionMembers(ClassMapping.Union u, ResolvedMapping r) {
        java.util.Set<String> ids = new java.util.HashSet<>(r.includedSets().keySet());
        for (ClassMapping cm : r.raw().classMappings()) {
            ids.add(ResolvedMapping.idOf(cm));
        }
        for (String member : u.memberSetIds()) {
            if (!ids.contains(member)) {
                throw new ModelException(LegendCompileException.Phase.MAPPING, com.legend.error.CompileKind.MISSING_CLASS_MAPPING,
                        java.util.List.of(member, r.raw().qualifiedName()), r.raw().qualifiedName());
            }
        }
    }

    /** The mapping's relational sets as written ({@link ResolvedMapping#surface}: before a set that extends another
     *  holds its parent's property mappings beside its own), by id; the first of an id. */
    private static Map<String, ClassMapping.Relational> writtenSets(ResolvedMapping r) {
        Map<String, ClassMapping.Relational> out = new HashMap<>();
        for (ClassMapping cm : r.surface().classMappings()) {
            if (cm instanceof ClassMapping.Relational w) {
                out.putIfAbsent(ResolvedMapping.idOf(w), w);
            }
        }
        return out;
    }

    /**
     * LEGEND-PURE'S STRUCTURE RULES over one mapping as it is written: the first refusal, with the class whose
     * mapping it is of, or null. Each relational set's lines ({@link MappingReferences#shape}: a property mapped
     * once, an enumeration property enum-mapped, a data type on no bare join, a class by a join), its filter's join
     * from its table, and the sets of its AggregationAware views. A set that extends another holds its parent's
     * property mappings beside its own: its own lines, as written, are the ones a property is counted in.
     *
     * <p>No part of the model's build ({@link #run} holds what both upstream compilers refuse) and nothing of an
     * edition: the record answers when it is asked ({@code MappingExpansion.structure}), and who asks is the
     * type-checker's to say (the compile check by edition, the design's amendment of 2026-12-18).
     */
    static com.legend.model.MappingExpansion.@com.legend.base.Nullable Refusal structure(ResolvedMapping r,
            ModelBuilder model) {
        LegacyMappingDefinition md = r.raw();
        // one map counts each set's lines in turn, and the sets as written are looked up once, for the first set
        // that extends another
        Map<String, PropertyMapping> lines = new HashMap<>();
        Map<String, ClassMapping.Relational> written = null;
        Map<String, Integer> setsPerClass = null;
        for (ClassMapping cm : md.classMappings()) {
            if (!(cm instanceof ClassMapping.Relational rcm)) {
                continue;
            }
            try {
                if (rcm.extendsSetId() != null && written == null) {
                    written = writtenSets(r);
                }
                structureOf(rcm, written, lines, model, r);
                if (rcm.aggregation() != null) {
                    if (setsPerClass == null) {
                        setsPerClass = new HashMap<>();
                        for (ClassMapping each : md.classMappings()) {
                            setsPerClass.merge(each.className(), 1, Integer::sum);
                        }
                    }
                    // the views whose sets the expansion synthesizes after their main set's (MappingReferences.checkSet)
                    if (aggregateViews(rcm, setsPerClass)) {
                        for (ClassMapping.AggregateView view : rcm.aggregation().views()) {
                            Declared ofView = r.declared(view.set(), model);
                            if (ofView != null) {
                                MappingReferences.shapes(ofView, view.set().className(),
                                        new MappingReferences.Within(view.set(), ""), null, md.qualifiedName(), model);
                            }
                        }
                    }
                }
            } catch (ModelException e) {
                // the record's refusal, placed at its mapping as a strict build places one
                return new com.legend.model.MappingExpansion.Refusal(rcm.className(),
                        e.element() != null ? e : ModelException.attributed(e, md.qualifiedName()));
            }
        }
        // then its association mappings' lines through joins
        return MappingReferences.associationChainsFromTheirTables(r, model);
    }

    /** {@link #structure} of one set. */
    private static void structureOf(ClassMapping.Relational rcm,
            @com.legend.base.Nullable Map<String, ClassMapping.Relational> written,
            Map<String, PropertyMapping> lines, ModelBuilder model, ResolvedMapping r) {
        Declared declared = r.declared(rcm, model);
        if (declared == null) {
            return;
        }
        String mapping = r.raw().qualifiedName();
        MappingReferences.Within within = new MappingReferences.Within(rcm, "");
        Map<String, PropertyMapping> seen = null;
        if (rcm.extendsSetId() == null) {
            lines.clear();
            seen = lines;
        } else {
            ClassMapping.Relational own = java.util.Objects.requireNonNull(written, "the sets as written")
                    .get(ResolvedMapping.idOf(rcm));
            if (own != null) {
                MappingReferences.onceEach(own.propertyMappings(), declared, rcm.className(), within, mapping);
            }
        }
        List<PropertyMapping> pms = rcm.propertyMappings();
        for (int i = 0; i < pms.size(); i++) {
            PropertyMapping pm = pms.get(i);
            if (!(pm instanceof PropertyMapping.LocalProperty)
                    && declared.type(i) instanceof com.legend.protocol.TypeExpression.NameRef named) {
                MappingReferences.shape(pm, named, declared.held(i), declared.block(i), rcm.className(), within, null,
                        mapping, model, seen);
            }
        }
        MappingReferences.filterJoinFromItsTable(rcm, r, model);
    }

    /** The class a set maps, or null where the model has none of the name (refused by that name, elsewhere). */
    private static @com.legend.base.Nullable ClassDefinition mappedClass(ClassMapping.Relational rcm,
            ModelBuilder model) {
        return MissProbe.knownMiss(model.knowledge().hierarchyClass(rcm.className()));
    }

    /**
     * THE BUILD'S RULES of a set's lines, in the order of legend-engine's two passes over them.
     *
     * <p>First the names ({@link #lineNames}), of the set and then of each view of an AggregationAware mapping (a
     * view is a relational set of the class too; until 2026-12-19 a view's lines were not read here): every
     * property mapping names a property its class declares or inherits, and an embedded mapping is on a property
     * of a class, each line inside it naming a property of that class ({@link MappingReferences#embedded}).
     *
     * <p>Then the joins, of the set and of each view: no line's first join is written with a join type
     * ({@link MappingReferences#firstJoinUntyped}). A mapping with both mistakes is refused for the name, as
     * legend-engine refuses it.
     *
     * <p>Legend-pure's other shape rules are {@link #structure}'s.
     */
    private static @com.legend.base.Nullable Declared validatePmNames(ClassMapping.Relational rcm,
            ModelBuilder model, LegacyMappingDefinition md, @com.legend.base.Nullable Declared parent) {
        ClassDefinition cd = mappedClass(rcm, model);
        if (cd == null) return null;
        List<ClassMapping.AggregateView> views = rcm.aggregation() == null ? List.of() : rcm.aggregation().views();
        Declared declared = lineNames(rcm, cd, false, model, md, parent);
        for (ClassMapping.AggregateView view : views) {
            lineNames(view.set(), cd, true, model, md, null);
        }
        firstJoins(rcm, md);
        for (ClassMapping.AggregateView view : views) {
            firstJoins(view.set(), md);
        }
        return declared;
    }

    /** Every line of {@code rcm} names a property of {@code cd}, and an embedded mapping's lines one of its class.
     *  {@code view}: {@code rcm} is a view's set. What {@code cd} declares of each line, as it was found here.
     *  {@code parent}: what the class of the set {@code rcm} extends declares of its lines, where this mapping has
     *  held them to these rules; a line of its that names the same property of {@code cd} has passed them. */
    private static Declared lineNames(ClassMapping.Relational rcm, ClassDefinition cd, boolean view,
            ModelBuilder model, LegacyMappingDefinition md, @com.legend.base.Nullable Declared parent) {
        List<PropertyMapping> pms = rcm.propertyMappings();
        Declared extending = parent == null ? null : Declared.extending(cd, pms, parent, model);
        Declared declared = extending != null ? extending : new Declared(cd, pms);
        int at = 0;
        for (PropertyMapping pm : pms) {
            int i = at++;
            com.legend.protocol.TypeExpression type =
                    extending != null ? declared.type(i) : declared.resolve(i, pm, model);
            if (pm instanceof PropertyMapping.LocalProperty
                    || type != null && extending != null && parent != null && declared.inherits(parent, i)) {
                continue;
            }
            if (type == null) {
                if (MappingReferences.edgePoint(pm.propertyName(), cd, model)) {
                    // a milestoned class's property named by its edge point (deskAllVersions): legend-engine
                    // compiles the line, and lite does not carry one on a set's line yet (a valid model it turns
                    // away, the record's list). Each as it was: a view's line, never read, compiles; a set's line
                    // is refused in lite's own words, never in legend-engine's sentence for a model it compiles
                    if (view) continue;
                    throw new ModelException(LegendCompileException.Phase.MODEL,
                            "PropertyMapping '" + pm.propertyName() + "' references property "
                          + "not declared on class '" + rcm.className() + "'; mapping="
                          + md.qualifiedName());
                }
                // legend-engine's sentence, as for a line inside an embedded mapping (lite's own until 2026-12-19:
                // "PropertyMapping 'x' references property not declared on class")
                throw MappingReferences.missingProperty(pm.propertyName(), cd, md.qualifiedName(), model);
            }
            if (type instanceof com.legend.protocol.TypeExpression.NameRef named) {
                MappingReferences.binding(pm, named, md.qualifiedName(), model);
                MappingReferences.embedded(pm, declared.held(i), rcm.className(), md.qualifiedName(), model,
                        declared.block(i));
            }
        }
        return declared;
    }

    /** No line of {@code rcm} writes a join type on its first join. */
    private static void firstJoins(ClassMapping.Relational rcm, LegacyMappingDefinition md) {
        for (PropertyMapping pm : rcm.propertyMappings()) {
            MappingReferences.firstJoinUntyped(pm, md.qualifiedName());
        }
    }

    /** Every M2M line that names its sets names sets there are. */
    private static void validateM2mRoutes(ClassMapping.Pure pcm,
            ModelBuilder model, ResolvedMapping md) {
        ClassDefinition tgt = MissProbe.knownMiss(model.knowledge().hierarchyClass(pcm.className()));
        for (ClassMapping.Pure.PropertyBinding pb : pcm.propertyBindings()) {
            M2mRouteGuards.requireRoute(pb, pcm, tgt, md, model);
        }
    }
}
