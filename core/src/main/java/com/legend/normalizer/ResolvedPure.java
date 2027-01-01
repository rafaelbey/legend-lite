// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.EnumerationMapping;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A Pure set's lines as the load step resolved them, in their order. They end at the first line lite cannot expand
 * yet, which is where the set's function stops being written. {@code target}: the set's class, null where the model
 * has none of its name. {@code mappedAgain}: the properties more than one of its lines maps, by the names they are
 * kept under (a milestoned property and its all-versions sweep are one): a union of the lines' values, which the
 * constructor of its function has one place for, so a query that reads one is refused
 * ({@code resolver.ClassSources}). {@code taken}: the properties no line gives, whose value is the source's of the
 * same name. A set of no {@code ~src} expands nothing, and has no lines here.
 */
record ResolvedPure(@Nullable ClassDefinition target, List<Line> lines, List<String> mappedAgain, List<String> taken)
        implements Resolved {

    /** One line, and what the set's class declares of it. */
    sealed interface Line {
        ClassMapping.Pure.PropertyBinding written();
    }

    /** A local of the mapping. {@code collides}: the class has a property of its name, a gap of lite's. */
    record Local(ClassMapping.Pure.PropertyBinding written, boolean collides) implements Line {
    }

    /** An explosion, a gap of lite's. */
    record Explosion(ClassMapping.Pure.PropertyBinding written) implements Line {
    }

    /**
     * A property's value. {@code key}: the property it is kept under. {@code decode}: the enumeration mapping it is
     * read through, null where it names none. {@code valueClass}: the property's class, where its value is an
     * object of a class of the model.
     */
    record Value(ClassMapping.Pure.PropertyBinding written, String key, @Nullable EnumerationMapping decode,
            @Nullable String valueClass) implements Line {
    }

    /**
     * {@code pcm}'s lines, each decided: its enumeration mapping is one the mapping or its includes hold, its class
     * declares the property.
     */
    static ResolvedPure of(ClassMapping.Pure pcm, ResolvedMapping md, ModelBuilder model) {
        MappingReferences.enumerationMappingsFound(pcm, md);
        if (pcm.sourceClass() == null) {
            return new ResolvedPure(null, List.of(), List.of(), List.of());
        }
        ClassDefinition tgt = MissProbe.knownMiss(model.knowledge().hierarchyClass(pcm.className()));
        List<Line> lines = new ArrayList<>(pcm.propertyBindings().size());
        Set<String> mapped = new HashSet<>();
        List<String> again = new ArrayList<>(0);
        Set<String> gaps = new HashSet<>(0);
        for (ClassMapping.Pure.PropertyBinding pb : pcm.propertyBindings()) {
            // a local is decided first, so a name it shares with a declared, inherited or association property
            // never retargets it (legend-engine keeps a mapping's local properties distinct)
            if (pb.local()) {
                boolean collides = model.knowledge().propertyType(tgt, pb.propertyName()) != null;
                lines.add(new Local(pb, collides));
                if (collides) {
                    gaps.add(pb.propertyName());
                }
                if (!mapped.add(pb.propertyName()) && !collides) {
                    again.add(pb.propertyName());
                }
                continue;
            }
            EnumerationMapping em = null;
            if (pb.enumMappingId() != null) {
                MappingNormalizer.EnumDecode decode = MappingNormalizer.enumDecode(pb.propertyName(),
                        pb.enumMappingId(), md, pcm.className(), model);
                if (decode.refusal() != null) {
                    throw MappingReferences.refused(decode.refusal());
                }
                em = java.util.Objects.requireNonNull(decode.mapping());
            }
            java.util.function.Predicate<String> declared = b -> model.knowledge().propertyType(tgt, b) != null;
            String key = M2mRouteGuards.declaredKey(pb, tgt, declared);
            if (key == null) {
                throw MappingReferences.refused(java.util.Objects.requireNonNull(
                        M2mRouteGuards.undeclaredBinding(pb, tgt, md, declared)));
            }
            if (!mapped.add(key) && !gaps.contains(key)) {
                again.add(key);
            }
            if (pb.explode()) {
                lines.add(new Explosion(pb));
                continue;
            }
            // a class-typed property whose class no set maps is no name to decide: the value passes through as
            // written, and the typer checks its type against the property's where the set's function is typed
            lines.add(new Value(pb, key, em, em != null ? null : MappingNormalizer.m2mTargetClass(pb, tgt, model)));
        }
        return new ResolvedPure(tgt, lines, again, taken(pcm.sourceClass(), tgt, mapped, model));
    }

    /**
     * What a set of {@code target} takes of its class of origin, {@code source}, beside the properties {@code given} by
     * its lines: each property of a data type that {@code source} itself declares and {@code target} has one of the same
     * name for, which can hold its values. As legend-engine (noMappingPassThruSourceProperty) and Pure's own executor
     * have it.
     */
    private static List<String> taken(String source, @Nullable ClassDefinition target, Set<String> given,
            ModelBuilder model) {
        ClassDefinition from = MissProbe.knownMiss(model.knowledge().hierarchyClass(source));
        if (from == null || target == null) {
            return List.of();
        }
        List<String> taken = new ArrayList<>();
        for (ClassDefinition.PropertyDefinition p : from.properties()) {
            ClassDefinition.PropertyDefinition to = given.add(p.name())
                    ? model.knowledge().propertyDef(target, p.name()) : null;
            if (to != null && model.knowledge().holdsData(to, p)) {
                taken.add(p.name());
            }
        }
        return taken;
    }
}
