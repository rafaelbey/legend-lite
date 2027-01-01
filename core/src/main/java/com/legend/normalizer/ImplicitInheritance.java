// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.AssociationPropertyMapping;
import com.legend.model.ClassMapping;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PropertyMapping;
import com.legend.protocol.TypeExpression;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * IMPLICIT same-extent inheritance pre-pass (relocated from
 * {@link MappingNormalizer} at the file guardrail) — see {@link #apply}.
 */
final class ImplicitInheritance {

    private ImplicitInheritance() {
    }

    /** IMPLICIT same-extent inheritance (memory/ProductWithConstraint
     * diagnosis — the engine's per-property routing serves an INHERITED
     * property through the declaring ancestor's set): a Relational class
     * mapping WITHOUT explicit {@code extends} whose CLASS extends an
     * ancestor that has exactly ONE Relational mapping in scope over the
     * SAME main table inherits that ancestor's UNQUALIFIED property
     * mappings for property names the child does not map itself
     * (set-qualified routes never inherit — they name the ancestor's
     * sets; different main tables never inherit — distinct extents stay
     * loud). Child attributes are authoritative (no table-attribute
     * merge — unlike explicit extends, the extents are the child's). */
    static LegacyMappingDefinition apply(ResolvedMapping resolved, ModelBuilder model) {
        LegacyMappingDefinition md = resolved.raw();
        boolean any = false;
        List<ClassMapping> rewritten = new ArrayList<>(md.classMappings().size());
        for (ClassMapping cm : md.classMappings()) {
            if (!(cm instanceof ClassMapping.Relational child)
                    || child.extendsSetId() != null) {
                rewritten.add(cm);
                continue;
            }
            ClassMapping.Relational ancestor = nearestMappedAncestor(child, model, resolved);
            if (ancestor == null) {
                rewritten.add(cm);
                continue;
            }
            Set<String> own = new HashSet<>();
            for (PropertyMapping pm : child.propertyMappings()) {
                own.add(pm.propertyName());
            }
            List<PropertyMapping> merged =
                    new ArrayList<>(child.propertyMappings());
            boolean added = false;
            for (PropertyMapping pm : ancestor.propertyMappings()) {
                if (!own.contains(pm.propertyName())
                        && (!(pm instanceof PropertyMapping.Join j)
                                || j.targetSetId() == null)) {
                    merged.add(pm);
                    added = true;
                }
            }
            if (!added) {
                rewritten.add(cm);
                continue;
            }
            any = true;
            rewritten.add(new ClassMapping.Relational(
                    child.className(), child.setId(), child.extendsSetId(),
                    child.root(), child.mainTable(), child.filter(),
                    child.distinct(), child.groupBy(), child.primaryKey(),
                    merged, child.propertyTargetSets(),
                    child.aggregation()));
        }
        return any ? md.withClassMappings(rewritten) : md;
    }

    /** IMPLICIT inheritance OP for UNMAPPED routed targets (engine
     * parity — router_operations getMappedLeafTypes: a class with no set
     * of its own is served by its mapped subclasses). Two spellings name
     * such a target: (a) a per-pair AssociationMapping entry
     * ({@code vehicle[o,c]: @Owner_Car}, MilestonedInheritanceMapping
     * golden) whose member set's class is a strict subclass of an
     * association END that has NO set anywhere in scope; (b) a routed
     * class-typed property mapping ({@code fnScope[map2]: @privateFnJoin}
     * + {@code fnScope[map3]: @publicFnJoin}, projection::exists
     * testExistsAsNullWithSubType — batch 140) whose set's class is a
     * strict subclass of the property's DECLARED class that has no set.
     * Appending an explicit {@code Inheritance} op makes every downstream
     * mechanism (route classification with member ordinals, the routed
     * union navigation, union synthesis, witness casts, milestoned heads)
     * engage unchanged — before (b), the first routed PM silently won the
     * navigation slot and {@code ->subType(@Other)} found no binding.
     * Conservative: only END / DECLARED classes with at least one routed
     * strict-subclass set qualify. */
    static LegacyMappingDefinition implicitOpsForRoutedTargets(
            ResolvedMapping r, ModelBuilder model) {
        LegacyMappingDefinition md = r.raw();
        Set<String> implied = new LinkedHashSet<>();
        List<AssociationMapping> associations = md.associationMappings();
        for (int position = 0; position < associations.size(); position++) {
            if (!(associations.get(position) instanceof AssociationMapping.Relational rel)) {
                continue;
            }
            // a mapping of an association the model has not is that model's error, in legend-engine's words
            // (2026-10-21, the independent audit: this "never fired" default was reachable from a user's text)
            AssociationDefinition ad = r.association(position);
            if (ad == null) {
                throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.MISSING,
                        List.of("association", rel.associationName()));
            }
            for (AssociationPropertyMapping line : rel.propertyMappings()) {
                String set = AssociationSynthesis.targetId(line);
                String end = set == null ? null
                        : AssociationSynthesis.associationTargetClass(ad, line.propertyName());
                if (end != null && !r.maps(end) && ofASubclass(set, end, r, model)) {
                    implied.add(end);
                }
            }
        }
        // (b) routed class-typed property mappings
        Routed routed = new Routed(r, model);
        for (ClassMapping cm : md.classMappings()) {
            if (cm instanceof ClassMapping.Relational rcm) {
                routed.implied(rcm, implied);
            }
        }
        if (implied.isEmpty()) {
            return md;
        }
        List<ClassMapping> rewritten = new ArrayList<>(md.classMappings());
        for (String cls : implied) {
            rewritten.add(new ClassMapping.Inheritance(cls, null, null, false));
        }
        return md.withClassMappings(rewritten);
    }

    /** Whether the set {@code id} names is of a strict subclass of {@code cls}. */
    private static boolean ofASubclass(@Nullable String id, String cls, ResolvedMapping md, ModelBuilder model) {
        ClassMapping set = md.set(id);
        return set != null && !set.className().equals(cls)
                && model.knowledge().isSubtype(set.className(), cls);
    }

    /** The lines of a relational set that go to a set they name, the blocks' and the spliced sets' among them, read
     *  off what the class each is under declares of it. */
    private static final class Routed {

        /** A line of {@code property}, which holds {@code cls}, a class the mapping sees no set of; {@code implies}:
         *  the line goes to a subclass's set. */
        private record Line(String property, String cls, boolean implies) {
        }

        private final ResolvedMapping md;
        private final ModelBuilder model;
        private final List<Line> unmapped = new ArrayList<>();
        /** The Inline sets being spliced right now: the one way the walk can return to a line. */
        private final Set<String> splicing = new LinkedHashSet<>();

        Routed(ResolvedMapping md, ModelBuilder model) {
            this.md = md;
            this.model = model;
        }

        /** Adds to {@code out} each class that the lines of {@code set} imply a set of, in the order its lines name
         *  the properties. */
        void implied(ClassMapping.Relational set, Set<String> out) {
            unmapped.clear();
            lines(set.propertyMappings(), set.className(), md.declared(set, model));
            for (Line line : unmapped) {
                if (unmapped.stream().anyMatch(each -> each.implies() && each.property().equals(line.property()))) {
                    out.add(line.cls());
                }
            }
        }

        private void lines(List<PropertyMapping> lines, String owner, @Nullable Declared declared) {
            int at = 0;
            for (PropertyMapping line : lines) {
                int i = at++;
                switch (line) {
                    case PropertyMapping.Join join when join.targetSetId() != null ->
                            line(join.propertyName(), join.targetSetId(), declared, i);
                    case PropertyMapping.Embedded embedded -> block(embedded.propertyMappings(), declared, i);
                    case PropertyMapping.OtherwiseEmbedded otherwise -> {
                        // the fallback join is a line of the property to the set it names
                        if (otherwise.fallback() instanceof PropertyMapping.Join join) {
                            line(otherwise.propertyName(), join.targetSetId() != null ? join.targetSetId()
                                    : otherwise.fallbackSetId(), declared, i);
                        }
                        block(otherwise.embedded(), declared, i);
                    }
                    case PropertyMapping.InlineEmbedded inline -> splice(inline, owner);
                    case PropertyMapping.LocalProperty local ->
                            lines(List.of(local.body()), owner, declared == null ? null : declared.block(i));
                    default -> {
                    }
                }
            }
        }

        /** The lines of the block that line {@code at} holds, of the class its property is declared to hold; none
         *  where the model has no such class. */
        private void block(List<PropertyMapping> lines, @Nullable Declared declared, int at) {
            Declared block = declared == null ? null : declared.block(at);
            if (block != null) {
                lines(lines, block.owner().qualifiedName(), block);
            }
        }

        private void splice(PropertyMapping.InlineEmbedded inline, String owner) {
            if (!splicing.add(inline.setId())) {
                throw new ModelException(LegendCompileException.Phase.NORMALIZE,
                        "Cycle materializing Inline embedded set '" + inline.setId()
                      + "' via '" + inline.propertyName() + "' on '" + owner
                      + "': the splice chain " + splicing + " returns to it; mapping="
                      + md.qualifiedName());
            }
            if (md.ownSet(inline.setId()) instanceof ClassMapping.Relational set) {
                lines(set.propertyMappings(), set.className(), md.declared(set, model));
            }
            splicing.remove(inline.setId());
        }

        /** Line {@code at}, of {@code property}, to the set {@code setId}. */
        private void line(String property, @Nullable String setId, @Nullable Declared declared, int at) {
            if (declared != null && declared.type(at) instanceof TypeExpression.NameRef holds
                    && !md.maps(holds.name()) && model.knowledge().hierarchyClass(holds.name()).isPresent()) {
                unmapped.add(new Line(property, holds.name(), ofASubclass(setId, holds.name(), md, model)));
            }
        }
    }

    /** The NEAREST class-hierarchy ancestor with exactly ONE Relational
     * mapping in scope over the child's main table; null otherwise. */
    private static ClassMapping.@com.legend.base.Nullable Relational nearestMappedAncestor(
            ClassMapping.Relational child, ModelBuilder model, ResolvedMapping md) {
        LegacyMappingDefinition.TableReference main = null;
        // ancestors nearest-first (the kernel's breadth-first order)
        for (String cls : model.knowledge().ancestorsAndSelf(child.className())) {
            List<ClassMapping> sets = cls.equals(child.className()) ? List.of() : md.sets(cls);
            if (sets.isEmpty()) {
                continue;
            }
            if (main == null) {
                main = SetFrame.tableOf(child);
                if (main == null) {
                    return null;
                }
            }
            ClassMapping.Relational over = null;
            for (ClassMapping cm : sets) {
                if (cm instanceof ClassMapping.Relational set && main.equals(SetFrame.tableOf(set))) {
                    if (over != null) {
                        return null;    // ambiguous: stays loud downstream
                    }
                    over = set;
                }
            }
            if (over != null) {
                return over;
            }
        }
        return null;
    }

}
