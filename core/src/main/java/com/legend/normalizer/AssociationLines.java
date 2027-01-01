// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.model.AssociationDefinition;
import com.legend.model.AssociationMapping;
import com.legend.model.AssociationPropertyMapping;
import com.legend.model.ClassMapping;
import com.legend.model.JoinChainElement;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PropertyMapping;
import com.legend.model.SetId;
import com.legend.protocol.TypeExpression;

import java.util.ArrayList;
import java.util.List;

/**
 * The lines of the Relational association mappings a mapping sees, its own in their order and then those of the
 * mappings it includes, each with the sets it goes between in this mapping. Found once, as the mapping's record is
 * written and before the sets that write some of them are given them
 * ({@link AssociationSynthesis#injectMultiHopAssociationPMs}); whatever asks of an association's lines reads these.
 * A mapping of an association the model lacks is refused where it is written, and a mapping that includes it sees none
 * of its lines.
 */
final class AssociationLines {

    /**
     * One line. {@code owner}: the class whose property it maps, null where the association names none. {@code source}:
     * the id of the set it is written from: the one it names, else its class's of the default id (both upstreams'
     * rule), else, where the mapping has none, its class's root; null for a class with none. {@code betweenRoots}:
     * whether it goes between the roots of the association's two classes, as far as the mapping has its sets: an id of
     * no set (an embedded one's) is its class's, and a subclass's root is not the class's. {@code ofItsSet}: whether it
     * is a property mapping of its source set's own, as every line is in both upstreams; the others are read through
     * one predicate over the two classes' roots. {@code chain}: the joins of a line of the mapping's own; null for an
     * included mapping's, whose record holds them, and for a line that is no join.
     */
    record Line(AssociationPropertyMapping written, @Nullable String owner, @Nullable String source,
            boolean betweenRoots, boolean ofItsSet, ResolvedSet.@Nullable Chain chain) {

        String property() {
            return written.body().propertyName();
        }

        PropertyMapping.@Nullable Join join() {
            return written.body() instanceof PropertyMapping.Join join ? join : null;
        }
    }

    private final List<Line> all;
    /** Where the lines of each of the mapping's own association mappings start in {@link #all}, by position, and where
     *  the last one's end. */
    private final int[] own;

    private AssociationLines(List<Line> all, int[] own) {
        this.all = all;
        this.own = own;
    }

    static AssociationLines of(ResolvedMapping md, ModelBuilder model) {
        List<Line> all = new ArrayList<>(0);
        List<AssociationMapping> associations = md.associationMappings();
        int[] own = new int[associations.size() + 1];
        for (int position = 0; position < associations.size(); position++) {
            AssociationDefinition association = md.association(position);
            if (associations.get(position) instanceof AssociationMapping.Relational rel && association != null) {
                add(rel, association, true, md, model, all);
            }
            own[position + 1] = all.size();
        }
        for (LegacyMappingDefinition included : md.closure.mappings()) {
            for (AssociationMapping am : included.associationMappings()) {
                if (am instanceof AssociationMapping.Relational rel) {
                    model.findAssociation(rel.associationName())
                            .ifPresent(association -> add(rel, association, false, md, model, all));
                }
            }
        }
        return new AssociationLines(all, own);
    }

    private static void add(AssociationMapping.Relational rel, AssociationDefinition association, boolean own,
            ResolvedMapping md, ModelBuilder model, List<Line> all) {
        End first = End.of(association.property1().targetClass(), md);
        End second = End.of(association.property2().targetClass(), md);
        // whether one predicate can pair the two classes, each read from one table; found for the first line that asks
        Boolean paired = null;
        for (AssociationPropertyMapping written : rel.propertyMappings()) {
            ResolvedSet.Chain chain = own && written.body() instanceof PropertyMapping.Join join
                    ? ResolvedSet.chain(join.joins(), join.database(), join.propertyName(), null, md, model, md.views())
                    : null;
            String property = written.body().propertyName();
            boolean toFirst = property.equals(association.property1().propertyName());
            if (!toFirst && !property.equals(association.property2().propertyName())) {
                // no property of the association's, which the record refuses, or its edge point
                all.add(new Line(written, null, written.sourceSetId(), true, false, chain));
                continue;
            }
            End from = toFirst ? second : first;
            End to = toFirst ? first : second;
            boolean betweenRoots = from.rootOrNone(from.set(written.sourceSetId(), md))
                    && to.rootOrNone(to.set(AssociationSynthesis.targetId(written), md));
            String source = written.sourceSetId() != null ? written.sourceSetId() : from.id();
            boolean ofItsSet;
            if (to.cls() == null) {
                ofItsSet = false;
            } else if (!betweenRoots) {
                ofItsSet = source != null;
            } else if (written.sourceSetId() == null) {
                ofItsSet = false;
            } else {
                if (paired == null) {
                    paired = from.hasOneTable(md, model) && to.hasOneTable(md, model);
                }
                ofItsSet = !paired;
            }
            all.add(new Line(written, from.cls(), source, betweenRoots, ofItsSet, chain));
        }
    }

    /** One of an association's two classes as the mapping has it. {@code cls}: null where the association's end is no
     *  plain class. {@code unnamed}: the class's set of the default id, which a line that names none is of;
     *  {@code root}: its root set. */
    record End(@Nullable String cls, @Nullable ClassMapping unnamed, @Nullable ClassMapping root) {

        static End of(TypeExpression type, ResolvedMapping md) {
            String cls = MappingNormalizer.nameRefOrNull(type);
            return cls == null ? new End(null, null, null)
                    : new End(cls, md.set(SetId.defaultFor(cls)), md.root(cls));
        }

        /** The set of this class that a line names by {@code id}, null where the mapping sees none. */
        @Nullable ClassMapping set(@Nullable String id, ResolvedMapping md) {
            return cls == null ? null : id == null ? unnamed : md.set(id);
        }

        /** Whether {@code set}, what a line names for this class, is the class's root or no set at all. */
        boolean rootOrNone(@Nullable ClassMapping set) {
            return set == null || root != null
                    && (set == root || ResolvedMapping.idOf(set).equals(ResolvedMapping.idOf(root)));
        }

        /** The id of the set a line that names none is written from. */
        @Nullable String id() {
            ClassMapping set = unnamed != null ? unnamed : root;
            return set == null ? null : ResolvedMapping.idOf(set);
        }

        /** Whether the class's rows are read from one table: a union's and an inheritance's are not, nor are those of
         *  a class with no set of its own. */
        boolean hasOneTable(ResolvedMapping md, ModelBuilder model) {
            return cls != null && md.unionOf(cls) == null && md.inheritanceOf(cls) == null
                    && AssociationSynthesis.anchorOf(md, cls, model) != null;
        }
    }

    /** Every line the mapping sees. */
    List<Line> all() {
        return all;
    }

    /** The lines of the mapping's own association mapping at {@code position}. */
    List<Line> own(int position) {
        return all.subList(own[position], own[position + 1]);
    }

    /** Whether an association's mapping writes a line of {@code property} through {@code joins}. */
    boolean write(@Nullable String property, List<JoinChainElement> joins) {
        for (Line line : all) {
            PropertyMapping.Join join = line.join();
            if (join != null && join.propertyName().equals(property) && join.joins().equals(joins)) {
                return true;
            }
        }
        return false;
    }

    /** The join each line written from the set {@code id} of {@code md} starts with. One that is not found is the
     *  error of the mapping that writes the line. */
    List<ModelBuilder.IndexedJoin> joinsFrom(String id, ResolvedMapping md, ModelBuilder model) {
        List<ModelBuilder.IndexedJoin> joins = new ArrayList<>(0);
        for (Line line : all) {
            PropertyMapping.Join join = line.join();
            if (join == null || !id.equals(line.source())) {
                continue;
            }
            ResolvedSet.Chain chain = line.chain() != null ? line.chain() : ResolvedSet.chain(
                    join.joins().subList(0, 1), join.database(), join.propertyName(), null, md, model, md.views());
            if (!chain.joins().isEmpty()) {
                joins.add(chain.joins().get(0));
            }
        }
        return joins;
    }
}
