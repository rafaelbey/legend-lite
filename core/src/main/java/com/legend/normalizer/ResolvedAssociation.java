// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.model.AssociationPropertyMapping;
import com.legend.model.ClassMapping;
import com.legend.model.MappingDefinition;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;
import java.util.Map;

/**
 * What the load step resolved of one association mapping. Its function is written from this, and looks nothing
 * of it up again.
 */
sealed interface ResolvedAssociation {

    /**
     * A Relational association mapping's predicate. {@code line}: the line it is made of; null where every line is
     * its source set's own. {@code anchors}: the two ends' tables for that line, one of an end that has none of its
     * own taken from the join; null where the line is no join of one hop, or an end has none. {@code landed}: the
     * line's one hop between them, which the predicate reads; null where it reads none. {@code tableless}: where an
     * end has no table of its own, the class the reason for withholding the predicate names.
     */
    record Predicate(@Nullable AssociationPropertyMapping line,
            @Nullable Found<AssociationSynthesis.EndAnchors> anchors,
            @Nullable Found<AssociationSynthesis.Landed> landed, @Nullable String tableless)
            implements ResolvedAssociation {
    }

    /**
     * An association mapping whose condition a person wrote in Pure, a cross-store one or a model join.
     * {@code between}: the sets its lines go between, one of each end; none of a model join, which goes between every
     * set of the two classes. {@code condition}: raises what its function cannot be written for.
     */
    record OfObjects(List<MappingDefinition.AssociationBinding.Ends> between, Found<Condition> condition)
            implements ResolvedAssociation {
    }

    /** A condition as it was written, over the first and the second object of its association's function. */
    record Condition(ValueSpecification written, End first, End second) {
    }

    /** One of the two objects: the variable the condition names it by, and the properties that the sets it is of map for
     *  themselves alone ({@code +p}), which its class has not. */
    record End(String variable, Map<String, Own> own) {
    }

    /** What a set declares a property of its own as. */
    record Own(TypeExpression type, Multiplicity multiplicity) {

        static Own of(ClassMapping.Pure.LocalType declared) {
            return new Own(new TypeExpression.NameRef(declared.type()), declared.multiplicity());
        }
    }
}
