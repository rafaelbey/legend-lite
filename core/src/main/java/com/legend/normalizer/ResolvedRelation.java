// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.error.UnsupportedMappingException;
import com.legend.model.ClassDefinition;
import com.legend.model.ClassMapping;
import com.legend.model.EnumerationMapping;
import com.legend.model.Function;
import com.legend.model.FunctionDefinition;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * A Relation set as the load step resolved it: the relation its rows are read from, and its lines in their order,
 * each with what its class declares of it. The set's function and the record's typing programs are written from
 * this.
 */
record ResolvedRelation(Found<Rows> rows, Block block) implements Resolved {

    /** The relation a set reads: its inline source, or its function's one expression. {@code gap}: why lite reads
     *  none, where the model holds no such function as one of no parameter and one expression. */
    record Rows(@Nullable ValueSpecification written, @Nullable String gap) {
        /** The relation, as the set's function reads it. */
        com.legend.compiler.spec.typed.TypedSpec read(com.legend.compiler.spec.BodyBuilder b) {
            return b.written(java.util.Objects.requireNonNull(orGap().written));
        }

        /** These rows, their gap raised. */
        Rows orGap() {
            if (written == null) {
                throw new UnsupportedMappingException(java.util.Objects.requireNonNull(gap));
            }
            return this;
        }
    }

    /** A run of lines of one class. {@code owner}: the class, null where the model has none of the name. */
    record Block(String className, @Nullable ClassDefinition owner, List<Line> lines) {
    }

    /** One line. */
    sealed interface Line {
        ClassMapping.RelationFunction.Col written();
    }

    /** An Inline line that returns to a set being spliced, which has no instance to end at: a gap of lite's. */
    record Returning(ClassMapping.RelationFunction.Col written) implements Line {
    }

    /** An Inline line: the sibling Relation set's lines in its place, over the same row. */
    record Spliced(ClassMapping.RelationFunction.Col written, Found<ClassDefinition.PropertyDefinition> stored,
            Block block) implements Line {
    }

    /** An embedded block: the lines of the class its property holds, over the same row. */
    record Embedded(ClassMapping.RelationFunction.Col written, Found<ClassDefinition.PropertyDefinition> stored,
            Block block) implements Line {
    }

    /**
     * A column or an expression. {@code document}: what is read of it through its Binding, null for a line of none.
     * {@code enumeration}: the enumeration mapping it is read through, null where it names none. {@code stored}: the
     * class's property, null for one of the set alone. {@code unread}: where the line has a Binding, the multiplicity
     * its class declares of the property, an association's end too, for the rule of a line whose Binding is not read.
     */
    record Value(ClassMapping.RelationFunction.Col written, Found<ClassDefinition.PropertyDefinition> stored,
            @Nullable Found<BoundDocument.Shape> document, @Nullable Found<Multiplicity> unread,
            @Nullable EnumerationMapping enumeration) implements Line {
    }

    /** {@code rf} resolved: each spliced set a Relation set of the mapping, each embedded block's property a
     *  class's, each enumeration mapping one the mapping or its includes hold. */
    static ResolvedRelation of(ClassMapping.RelationFunction rf, ResolvedMapping md, ModelBuilder model) {
        Block block = block(rf.columns(), rf.className(), md, model, new HashSet<>());
        return new ResolvedRelation(Found.of(() -> rows(rf, model)), block);
    }

    private static Block block(List<ClassMapping.RelationFunction.Col> cols, String ownerFqn, ResolvedMapping md,
            ModelBuilder model, Set<String> splicing) {
        ClassDefinition owner = MappingReferences.linesClass(ownerFqn, model);
        List<Line> lines = new ArrayList<>(cols.size());
        for (ClassMapping.RelationFunction.Col c : cols) {
            Found<ClassDefinition.PropertyDefinition> stored = Found.of(
                    () -> owner == null || c.local() ? null : model.knowledge().propertyDef(owner, c.property()));
            if (c.inlineSetId() != null) {
                ClassMapping.RelationFunction sibling = null;
                for (ClassMapping cm : md.classMappings()) {
                    if (cm instanceof ClassMapping.RelationFunction rf2
                            && c.inlineSetId().equals(ResolvedMapping.idOf(rf2))) {
                        sibling = rf2;
                        break;
                    }
                }
                if (sibling == null) {
                    throw MappingReferences.refused(MappingReferences.relationInlineNotARelationSet(
                            c.property(), c.inlineSetId(), md.qualifiedName()));
                }
                if (!splicing.add(c.inlineSetId())) {
                    lines.add(new Returning(c));
                    continue;
                }
                Block inner = block(sibling.columns(), sibling.className(), md, model, splicing);
                splicing.remove(c.inlineSetId());
                lines.add(new Spliced(c, stored, inner));
                continue;
            }
            if (c.isEmbedded()) {
                if (owner == null) {
                    throw MappingReferences.refused(
                            MappingReferences.relationEmbeddedUnknownOwner(c.property(), ownerFqn));
                }
                if (!(model.knowledge().propertyType(owner, c.property()) instanceof TypeExpression.NameRef nr)) {
                    throw MappingReferences.refused(
                            MappingReferences.relationEmbeddedNonClass(c.property(), ownerFqn));
                }
                lines.add(new Embedded(c, stored, block(c.embedded(), nr.name(), md, model, splicing)));
                continue;
            }
            Found<BoundDocument.Shape> document = null;
            Found<Multiplicity> unread = null;
            if (c.binding() != null) {
                // a line read through a Binding: legend-engine's rule, as a relational line's; its column is the
                // binding's input, never typed against the property. An unknown owner or property is refused
                // elsewhere
                String binding = c.binding();
                if (owner != null
                        && model.knowledge().propertyType(owner, c.property()) instanceof TypeExpression.NameRef nr) {
                    MappingReferences.binding(c.property(), binding, nr, md.qualifiedName(), model);
                }
                // under a class the model lacks there is no class to walk: the walk's own failure, which a line of a
                // JSON Binding meets where it is written
                document = owner == null && model.isJsonBinding(binding)
                        ? Found.failed(new IllegalStateException(
                                "class unresolved on a hierarchy walk (a real model gap): " + ownerFqn))
                        : Found.of(() -> BoundDocument.shape(ownerFqn, c.property(), binding, model));
                unread = Found.of(() -> owner == null || c.local() ? null
                        : M2mTypings.multiplicity(owner, c.property(), model));
            }
            EnumerationMapping enumeration = null;
            if (c.enumMappingId() != null) {
                MappingNormalizer.EnumDecode decode = MappingNormalizer.enumDecode(c.property(), c.enumMappingId(),
                        md, ownerFqn, model);
                if (decode.refusal() != null) {
                    throw MappingReferences.refused(decode.refusal());
                }
                enumeration = decode.mapping();
            }
            lines.add(new Value(c, stored, document, unread, enumeration));
        }
        return new Block(ownerFqn, owner, lines);
    }

    static Rows rows(ClassMapping.RelationFunction rf, ModelBuilder model) {
        if (rf.funcRef() == null) {
            // the ~src inline expression is the relation: legend-engine's _relationFunction holds the lambda itself
            return new Rows(java.util.Objects.requireNonNull(rf.inlineSource()), null);
        }
        String ref = rf.funcRef();
        List<Function> fns = model.findFunction(ref);
        if (fns.isEmpty()) {
            // the signature-id spelling f__Relation_1_ names one overload, registered under that exact id
            fns = model.findFunctionById(ref);
        }
        if (fns.size() != 1 || !(fns.get(0) instanceof FunctionDefinition fn)) {
            return new Rows(null, "Relation mapping for '" + rf.className() + "': ~func '" + ref
                    + "' resolves to " + fns.size() + " function(s)");
        }
        if (!fn.parameters().isEmpty() || fn.statements().size() != 1) {
            return new Rows(null, "Relation mapping ~func '" + fn.qualifiedName()
                    + "' must be a zero-arg single-expression function");
        }
        return new Rows(fn.statements().get(0), null);
    }
}
