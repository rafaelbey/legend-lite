// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.compiler.ModelBuilder;
import com.legend.model.ClassMapping;
import com.legend.model.EnumerationMapping;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.MappingDefinition;
import com.legend.model.MappingInclude;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * A mapping RESOLVED for synthesis (B1, B3.3): its pre-passed record (extends
 * flattened, same-extent inheritance applied, store refs qualified, implicit
 * operation sets appended — every step a rewrite of THIS record under
 * construction, {@link MappingPrePass}), its authored surface, the sets' own
 * declared keys, the sets the validation walled, and its include closure.
 * Every closure question synthesis asks — a set by id, the operation set of
 * a class, roots, pair entries, a union member's ordinal — is asked of this
 * record, in one construction from the mapping's text and its closure.
 * Whether a class is MAPPED for this mapping is the ledger's answer over the
 * pre-passed closure ({@link MappingLedger#isMapped}), never a graph-wide fact.
 */
final class ResolvedMapping {
    final LegacyMappingDefinition md;
    final MappingClosures.Closure closure;
    private final LegacyMappingDefinition surface;
    private final Map<String, MappingDefinition.ClassBinding.DeclaredKeys> declaredKeys;
    /** The sets the validation walled, BY SET ID (never by object: the
     * construction steps rebuild the records) with the recorded reason. */
    private final Map<String, String> invalid;
    /** The association mappings the record refused (MappingReferences), BY
     * POSITION in {@link #associationMappings()} (no construction step
     * rebuilds or reorders that list), with the recorded reason. */
    private final Map<Integer, String> invalidAssociations;
    /** The association each of {@link #associationMappings()} maps, by position; null where the model has none. */
    private final com.legend.model.@com.legend.base.Nullable AssociationDefinition[] associations;
    /** What the record resolved of each of {@link #associationMappings()}, by position; null for one it refused
     *  and for a model join, of which it resolves nothing. Empty until the record is written. */
    private final com.legend.normalizer.@com.legend.base.Nullable ResolvedAssociation[] resolvedAssociations;
    /** The mapping the expansion synthesizes, as the record checked it (the normalizer on demand): the multi-hop and
     *  routed association ends injected as class-typed join property mappings, included sets hoisted with them
     *  ({@link MappingReferences#expansionView}). Null until the record is written. */
    private final @com.legend.base.Nullable LegacyMappingDefinition expansionMapping;
    /** The sets of {@link #expansionMapping} as the record resolved them, each by the set itself, and with them
     *  the inheritance sets of the mapping's includes, which a route can reach. Empty until the record is written. */
    private final Map<ClassMapping, Resolved> resolved;
    /** What each relational set's class declares of its lines, as the validation found it. */
    private final Map<ClassMapping, Declared> declaredSets;
    /** The frame of each relational set of the mapping, by the set as the mapping holds it and as
     *  {@link #expansionMapping} does. Empty until the record is written. */
    private final Map<ClassMapping, SetFrame> frames;
    /** The lines of the Relational association mappings this mapping sees. Null until the record is written. */
    private final @com.legend.base.Nullable AssociationLines associationLines;
    /** The lifted view bodies (E.5, LiftedViews) every view-expansion site of
     * this mapping reads — an input of the phase, never recomputed here. */
    private final LiftedViews views;
    /** The section this mapping's own text is written in: what a function its relational text names means. */
    private final SynthesizedNames.Section names;
    /** This record's OWN sets keyed the two ways synthesis asks of them —
     * by class (declaration order) and by effective id (the first set
     * declaring an id) — and the ROOT set per class over the whole closure.
     * Built with the record, so every class or id question is a lookup,
     * never a walk of the sets. */
    private final Map<String, List<ClassMapping>> ownByClass;
    private final Map<String, ClassMapping> ownById;
    /** The id of every set this mapping and its includes write ({@link #writes}); no construction step moves it. */
    private final Set<String> writtenIds;

    ResolvedMapping(LegacyMappingDefinition md, LegacyMappingDefinition surface,
            Map<String, MappingDefinition.ClassBinding.DeclaredKeys> declaredKeys,
            Map<String, String> invalid, MappingClosures.Closure closure, LiftedViews views,
            SynthesizedNames.Section names,
            com.legend.model.@com.legend.base.Nullable AssociationDefinition[] associations) {
        this(md, surface, declaredKeys, invalid, Map.of(), associations, new ResolvedAssociation[0], null,
                Map.of(), Map.of(), Map.of(), null, closure, views, names, writtenIds(md, closure));
    }

    private ResolvedMapping(LegacyMappingDefinition md, LegacyMappingDefinition surface,
            Map<String, MappingDefinition.ClassBinding.DeclaredKeys> declaredKeys,
            Map<String, String> invalid, Map<Integer, String> invalidAssociations,
            com.legend.model.@com.legend.base.Nullable AssociationDefinition[] associations,
            com.legend.normalizer.@com.legend.base.Nullable ResolvedAssociation[] resolvedAssociations,
            @com.legend.base.Nullable LegacyMappingDefinition expansionMapping,
            Map<ClassMapping, Resolved> resolved, Map<ClassMapping, Declared> declaredSets,
            Map<ClassMapping, SetFrame> frames, @com.legend.base.Nullable AssociationLines associationLines,
            MappingClosures.Closure closure, LiftedViews views, SynthesizedNames.Section names,
            Set<String> writtenIds) {
        this.frames = frames;
        this.associationLines = associationLines;
        this.md = md;
        this.associations = associations;
        this.resolvedAssociations = resolvedAssociations;
        this.names = names;
        this.writtenIds = writtenIds;
        this.closure = closure;
        this.surface = surface;
        this.declaredKeys = declaredKeys;
        this.invalid = invalid;
        this.invalidAssociations = invalidAssociations;
        this.expansionMapping = expansionMapping;
        this.resolved = resolved;
        this.declaredSets = declaredSets;
        this.views = views;
        Map<String, List<ClassMapping>> byClass = new HashMap<>();
        Map<String, ClassMapping> byId = new HashMap<>();
        for (ClassMapping cm : md.classMappings()) {
            byClass.computeIfAbsent(cm.className(), k -> new ArrayList<>()).add(cm);
            byId.putIfAbsent(idOf(cm), cm);
        }
        this.ownByClass = byClass;
        this.ownById = byId;
    }

    /** {@code of} with other findings: the same mapping, so the same indexes of its sets. */
    private ResolvedMapping(ResolvedMapping of, Map<String, String> invalid,
            Map<Integer, String> invalidAssociations,
            com.legend.normalizer.@com.legend.base.Nullable ResolvedAssociation[] resolvedAssociations,
            @com.legend.base.Nullable LegacyMappingDefinition expansionMapping,
            Map<ClassMapping, Resolved> resolved, Map<ClassMapping, Declared> declaredSets,
            Map<ClassMapping, SetFrame> frames, @com.legend.base.Nullable AssociationLines associationLines) {
        this.frames = frames;
        this.associationLines = associationLines;
        this.md = of.md;
        this.associations = of.associations;
        this.resolvedAssociations = resolvedAssociations;
        this.names = of.names;
        this.writtenIds = of.writtenIds;
        this.closure = of.closure;
        this.surface = of.surface;
        this.declaredKeys = of.declaredKeys;
        this.invalid = invalid;
        this.invalidAssociations = invalidAssociations;
        this.expansionMapping = expansionMapping;
        this.resolved = resolved;
        this.declaredSets = declaredSets;
        this.views = of.views;
        this.ownByClass = of.ownByClass;
        this.ownById = of.ownById;
    }

    private static Set<String> writtenIds(LegacyMappingDefinition md, MappingClosures.Closure closure) {
        Set<String> ids = new HashSet<>();
        for (LegacyMappingDefinition.WrittenSet set : md.writtenSets()) {
            ids.add(set.id());
        }
        for (LegacyMappingDefinition included : closure.mappings()) {
            for (LegacyMappingDefinition.WrittenSet set : included.writtenSets()) {
                ids.add(set.id());
            }
        }
        return ids;
    }

    LiftedViews views() { return views; }

    SynthesizedNames.Section names() { return names; }

    /** The same record over a rewritten mapping (a construction step, the
     * multi-hop injection). */
    ResolvedMapping withMapping(LegacyMappingDefinition rewritten) {
        // a step that changed nothing: every index is derived from the mapping and its closure, so this record holds
        if (rewritten == md) {
            return this;
        }
        return new ResolvedMapping(rewritten, surface, declaredKeys, invalid, invalidAssociations, associations,
                resolvedAssociations, expansionMapping, resolved, declaredSets, frames, associationLines, closure,
                views, names, writtenIds);
    }

    /** The same record with the sets the validation walled (by set id), the
     * association mappings the record refused (by position), the mapping
     * the expansion synthesizes, as the record checked it, its sets and its association mappings as the
     * record resolved them, its relational sets' frames, and the lines of the association mappings it sees. */
    ResolvedMapping withInvalid(Map<String, String> walled, Map<Integer, String> walledAssociations,
            LegacyMappingDefinition expansionMapping, Map<ClassMapping, Resolved> resolved,
            com.legend.normalizer.@com.legend.base.Nullable ResolvedAssociation[] resolvedAssociations,
            Map<ClassMapping, SetFrame> frames, AssociationLines associationLines) {
        return new ResolvedMapping(this, walled, walledAssociations, resolvedAssociations, expansionMapping,
                resolved, declaredSets, frames, associationLines);
    }

    /** This record with what each of its relational sets' classes declares of its lines. */
    ResolvedMapping withDeclared(Map<ClassMapping, Declared> declared) {
        return new ResolvedMapping(this, invalid, invalidAssociations, resolvedAssociations, expansionMapping,
                resolved, declared, frames, associationLines);
    }

    /** This record while it is written: what is found so far of its relational sets' frames, and of its sets, is
     *  read from {@code frames} and {@code resolved}, which the writer adds to; the lines of the association mappings
     *  it sees are found over the frames of the sets it holds. */
    ResolvedMapping writing(Map<ClassMapping, SetFrame> frames, Map<ClassMapping, Resolved> resolved,
            ModelBuilder model) {
        ResolvedMapping framed = new ResolvedMapping(this, invalid, invalidAssociations, resolvedAssociations,
                expansionMapping, resolved, declaredSets, frames, null);
        return new ResolvedMapping(this, invalid, invalidAssociations, resolvedAssociations, expansionMapping,
                resolved, declaredSets, frames, AssociationLines.of(framed, model));
    }

    /** The lines of the Relational association mappings this mapping sees. */
    AssociationLines associationLines() {
        return java.util.Objects.requireNonNull(associationLines,
                "the mapping's record is written before its association lines are read");
    }

    /** The frame of {@code set}, a relational set of this mapping; null for a set of a mapping it includes, which
     *  the record frames nowhere. */
    @com.legend.base.Nullable SetFrame frame(ClassMapping.Relational set) {
        return frames.get(set);
    }

    /** The table the rows of {@code set}, a relational set this mapping sees, are read from: its frame's, or for a
     *  set of a mapping this one includes, found here; null where it has none. */
    @com.legend.base.Nullable StoreRelation mainOf(ClassMapping.Relational set, ModelBuilder model) {
        SetFrame frame = frames.get(set);
        if (frame != null) {
            return frame.main();
        }
        LegacyMappingDefinition.TableReference named = SetFrame.tableOf(set);
        return named == null ? null : StoreRelation.of(named, model);
    }

    /** The name of {@link #mainOf}'s table. */
    LegacyMappingDefinition.@com.legend.base.Nullable TableReference mainNameOf(ClassMapping.Relational set) {
        SetFrame frame = frames.get(set);
        if (frame == null) {
            return SetFrame.tableOf(set);
        }
        StoreRelation main = frame.main();
        return main == null ? null : main.named();
    }

    /** The set whose table {@code classFqn} is read from as this mapping sees it: its root set, which {@code .all()}
     *  and every association's predicate read, else its first set that has a table; null where no relational set of
     *  the class has one. */
    ClassMapping.@com.legend.base.Nullable Relational readFrom(@com.legend.base.Nullable String classFqn) {
        ClassMapping.Relational first = null;
        for (ClassMapping.Relational set : relationalSets(classFqn)) {
            if (first != null && !set.root() || mainNameOf(set) == null) {
                continue;
            }
            if (set.root()) {
                return set;
            }
            first = set;
        }
        return first;
    }

    /** What {@code set}'s class declares of its lines: as the validation found it where it read these lines of
     *  this set, else found now (a set whose lines the expansion's view added to, a view's set); null where the
     *  model has no class of the set's. */
    @com.legend.base.Nullable Declared declared(ClassMapping.Relational set, ModelBuilder model) {
        ResolvedSet resolved = resolved(set);
        if (resolved != null) {
            return resolved.declared();
        }
        return Declared.ofSet(set, declaredSets.isEmpty() ? null : declaredSets.get(set), model);
    }

    /** {@code set} as the record resolved it; null for a set the record did not resolve (one it refused, one
     *  rewritten over a view's frame). */
    @com.legend.base.Nullable ResolvedSet resolved(ClassMapping.Relational set) {
        return resolved.isEmpty() ? null : (ResolvedSet) resolved.get(set);
    }

    /** The Pure set {@code set} as the record resolved it. */
    ResolvedPure resolved(ClassMapping.Pure set) {
        return (ResolvedPure) java.util.Objects.requireNonNull(resolved.get(set),
                "a Pure set the record resolved");
    }

    /** The properties {@code set} takes of its source ({@link ResolvedPure#taken}): a Pure set does, no other. */
    List<String> taken(ClassMapping set) {
        return set instanceof ClassMapping.Pure pure ? resolved(pure).taken() : List.of();
    }

    /** The Relation set {@code set} as the record resolved it. */
    ResolvedRelation resolved(ClassMapping.RelationFunction set) {
        return (ResolvedRelation) java.util.Objects.requireNonNull(resolved.get(set),
                "a Relation set the record resolved");
    }

    /** The record the expansion reads: the mapping the record checked, its association ends injected and included
     *  sets hoisted with them -- one view, computed once, by the record ({@link MappingReferences#expansionView}). */
    ResolvedMapping expansionView() {
        return withMapping(java.util.Objects.requireNonNull(expansionMapping,
                "the mapping's record is written before its expansion"));
    }

    LegacyMappingDefinition surface() { return surface; }
    Map<String, MappingDefinition.ClassBinding.DeclaredKeys> declaredKeys() { return declaredKeys; }

    /** The validation's recorded reason for {@code cm}'s set, else null. */
    @com.legend.base.Nullable String invalidReason(ClassMapping cm) { return invalid.get(idOf(cm)); }

    /** The association the association mapping at {@code position} in {@link #associationMappings()} maps, found
     *  where this record was made; null where the model has none, which the record refuses the mapping for. */
    @com.legend.base.Nullable AssociationDefinition association(int position) {
        return associations[position];
    }

    /** The member sets of {@code hierarchy}, this mapping's or an included one's, as this mapping sees them: found
     *  where the record first meets the set, as its own or as what a line is routed to. */
    UnionSynthesis.Members members(ClassMapping.Inheritance hierarchy, ModelBuilder model) {
        Resolved found = resolved.get(hierarchy);
        if (found == null) {
            found = UnionSynthesis.membersOf(this, hierarchy, model);
            resolved.put(hierarchy, found);
        }
        return (UnionSynthesis.Members) found;
    }

    /** The member sets of {@code operation}, a union or an inheritance set the mapping builds, as the record found
     *  them. */
    UnionSynthesis.Members members(ClassMapping operation) {
        return (UnionSynthesis.Members) java.util.Objects.requireNonNull(resolved.get(operation),
                "the members of an operation set the mapping sees");
    }

    /** What the record resolved of the association mapping at {@code position}; null for one it refused, and
     *  for a model join. */
    @com.legend.base.Nullable ResolvedAssociation resolvedAssociation(int position) {
        return resolvedAssociations[position];
    }

    /** The record's reason for the association mapping at {@code position}
     * in {@link #associationMappings()}, else null. */
    @com.legend.base.Nullable String invalidAssociationReason(int position) {
        return invalidAssociations.get(position);
    }




    // ---- the raw record's face ------------------------------------------

    LegacyMappingDefinition raw() { return md; }
    String qualifiedName() { return md.qualifiedName(); }
    List<ClassMapping> classMappings() { return md.classMappings(); }
    List<MappingInclude> includes() { return md.includes(); }
    List<AssociationMapping> associationMappings() { return md.associationMappings(); }
    List<EnumerationMapping> enumerationMappings() { return md.enumerationMappings(); }

    // ---- identities -----------------------------------------------------

    /** A set's EFFECTIVE id — {@link com.legend.model.SetId}, the one rule. */
    static String idOf(ClassMapping cm) {
        return com.legend.model.SetId.of(cm);
    }

    // ---- resolutions (today's rules; B2 adopts the engine's) -------------
    /** The set with id {@code setId}: this mapping's own first, else one
     * visible through the includes. Null for a null id or no such set. */
    @com.legend.base.Nullable ClassMapping set(@com.legend.base.Nullable String setId) {
        if (setId == null) {
            return null;
        }
        ClassMapping own = ownById.get(setId);
        return own != null ? own : closure.sets().get(setId);
    }

    /** The mapping that defines {@code set}, a set this mapping sees: this one, else one it includes. */
    LegacyMappingDefinition defining(ClassMapping set) {
        String id = idOf(set);
        ClassMapping own = ownById.get(id);
        return own != null && own.className().equals(set.className()) ? md : closure.defining(id);
    }

    /** Whether this mapping or one it includes writes a class mapping of the id {@code setId}: as written, so a set
     * the model does not keep (a ServiceStore's, a merge Operation) is one, and a set lite adds is none. */
    boolean writes(String setId) {
        return writtenIds.contains(setId);
    }

    /** This mapping then its includes, depth-first in include order, each once. */
    List<LegacyMappingDefinition> closure() {
        List<LegacyMappingDefinition> out = new ArrayList<>(closure.mappings().size() + 1);
        out.add(md);
        out.addAll(closure.mappings());
        return out;
    }

    /** {@code classFqn}'s Relational sets, of {@link #setsWritten}. */
    List<ClassMapping.Relational> relationalSets(@com.legend.base.Nullable String classFqn) {
        List<ClassMapping.Relational> out = new ArrayList<>();
        for (ClassMapping cm : setsWritten(classFqn)) {
            if (cm instanceof ClassMapping.Relational rcm) {
                out.add(rcm);
            }
        }
        return out;
    }

    /** {@code classFqn}'s sets across {@link #closure()}, each as its mapping writes it: this mapping's own in
     *  declaration order, then each include's (association mappings routinely live in a mapping that only INCLUDES the
     *  class-mapping definitions). */
    List<ClassMapping> setsWritten(@com.legend.base.Nullable String classFqn) {
        return together(ownByClass.getOrDefault(classFqn, List.of()), closure.setsWritten(classFqn));
    }

    private static List<ClassMapping> together(List<ClassMapping> own, List<ClassMapping> included) {
        if (own.isEmpty() || included.isEmpty()) {
            return own.isEmpty() ? included : own;
        }
        List<ClassMapping> out = new ArrayList<>(own);
        out.addAll(included);
        return out;
    }

    /** Set ids visible through the includes (a later include overrides an
     * earlier one; substitutions applied); own sets excluded. */
    Map<String, ClassMapping> includedSets() {
        return closure.sets();
    }

    /** This mapping's own set with the id {@code setId}, null where it has none. */
    @com.legend.base.Nullable ClassMapping ownSet(String setId) {
        return ownById.get(setId);
    }

    /** The sets of {@code classFqn} this mapping sees: its own, then those of the mappings it includes. */
    List<ClassMapping> sets(String classFqn) {
        return together(ownByClass.getOrDefault(classFqn, List.of()), closure.sets(classFqn));
    }

    /** Whether this mapping sees a set of {@code classFqn}. */
    boolean maps(String classFqn) {
        return ownByClass.containsKey(classFqn) || !closure.sets(classFqn).isEmpty();
    }

    /** The Union operation set for {@code classFqn}: own first, else the
     * first found through the includes. */
    ClassMapping.@com.legend.base.Nullable Union unionOf(@com.legend.base.Nullable String classFqn) {
        for (ClassMapping cm : ownByClass.getOrDefault(classFqn, List.of())) {
            if (cm instanceof ClassMapping.Union u) {
                return u;
            }
        }
        return closure.union(classFqn);
    }

    /** The Inheritance operation set for {@code classFqn}, the same rule. */
    ClassMapping.@com.legend.base.Nullable Inheritance inheritanceOf(String classFqn) {
        for (ClassMapping cm : ownByClass.getOrDefault(classFqn, List.of())) {
            if (cm instanceof ClassMapping.Inheritance ih) {
                return ih;
            }
        }
        return closure.inheritance(classFqn);
    }

    /** {@code classFqn}'s root set: this mapping's own, the {@code *} set or the class's sole one, else the nearest of
     *  the includes'. */
    @com.legend.base.Nullable ClassMapping root(String classFqn) {
        List<ClassMapping> own = ownByClass.getOrDefault(classFqn, List.of());
        if (own.size() == 1) {
            return own.get(0);
        }
        for (int i = own.size() - 1; i >= 0; i--) {
            if (own.get(i).root()) {
                return own.get(i);
            }
        }
        return closure.roots().get(classFqn);
    }

    /** Is {@code set} the ROOT (or sole) set of its class — the engine's
     * {@code rootClassMappingByClass} answer? ONE owner (audit 2026-09-15
     * P2-2: six sites counted sole-ness over different scopes; the sharpest
     * resolved a route's set THROUGH the include closure but counted over
     * the QUERYING mapping's own sets, so an included class with one
     * unmarked set counted zero). Judged in the OWNING scope: the closure's
     * roots with this mapping's own overriding. */
    boolean isRootOrSole(ClassMapping set) {
        ClassMapping root = root(set.className());
        return root != null && idOf(root).equals(idOf(set));
    }

    /** Own enumeration mappings plus the includes', transitively. */
    List<EnumerationMapping> enumerationMappingsWithIncludes() {
        List<EnumerationMapping> out = new ArrayList<>(md.enumerationMappings());
        out.addAll(closure.enumerationMappings());
        return out;
    }

    /** The ordinal of the union member the set {@code setId} extends, at any depth; -1 where it extends none. */
    int extendedMember(List<String> memberIds, String setId) {
        Set<String> seen = new HashSet<>();
        for (String id = setId; set(id) instanceof ClassMapping.Relational r && r.extendsSetId() != null
                && seen.add(r.extendsSetId()); id = r.extendsSetId()) {
            int member = memberIds.indexOf(r.extendsSetId());
            if (member >= 0) {
                return member;
            }
        }
        return -1;
    }

    /** A union member's ordinal for {@code setId}: the member itself, or
     * the member whose {@code extends} chain reaches it; -1 otherwise. */
    int memberOrdinal(List<String> memberIds, @com.legend.base.Nullable String setId) {
        int direct = memberIds.indexOf(setId);
        if (direct >= 0) {
            return direct;
        }
        for (int i = 0; i < memberIds.size(); i++) {
            ClassMapping m = set(memberIds.get(i));
            Set<String> seen = new HashSet<>();
            while (m instanceof ClassMapping.Relational r
                    && r.extendsSetId() != null && seen.add(r.extendsSetId())) {
                if (r.extendsSetId().equals(setId)) {
                    return i;
                }
                m = set(r.extendsSetId());
            }
        }
        return -1;
    }
}
