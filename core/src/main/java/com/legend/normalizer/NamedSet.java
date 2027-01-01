// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.SynthFqn;
import com.legend.model.ClassMapping;
import com.legend.model.LegacyMappingDefinition;
import java.util.List;

/**
 * A set a mapping names by its id, where a route goes or a union's member is: the set as that mapping sees it, the
 * mapping that defines it, the table its rows are read from ({@code main}), null for a set that has none, and the
 * relation a Relation set reads ({@code rows}), null for another.
 */
record NamedSet(LegacyMappingDefinition defining, ClassMapping set, @Nullable StoreRelation main,
        @Nullable Found<ResolvedRelation.Rows> rows) {

    /** {@code set}, one {@code md} sees: its own, or one its includes show it. */
    static NamedSet seen(ClassMapping set, ResolvedMapping md, ModelBuilder model) {
        return of(md.defining(set), set, md, model);
    }

    private static NamedSet of(LegacyMappingDefinition defining, ClassMapping set, ResolvedMapping md,
            ModelBuilder model) {
        return new NamedSet(defining, set,
                set instanceof ClassMapping.Relational relational ? md.mainOf(relational, model) : null,
                set instanceof ClassMapping.RelationFunction function
                        ? Found.of(() -> ResolvedRelation.rows(function, model)) : null);
    }

    /**
     * The set of the id {@code setId} as {@code md} names it: the one it sees, else the model's only one of the id.
     * Both upstreams compile a line that names a set its mapping does not include, and find it where a query runs;
     * lite's function of the line names the set's own function, so it is found here. Null where no set has the id,
     * and where several outside the mapping's includes do.
     */
    static @Nullable NamedSet of(String setId, ResolvedMapping md, ModelBuilder model) {
        ClassMapping set = md.set(setId);
        if (set != null) {
            return seen(set, md, model);
        }
        List<ModelBuilder.LegacySet> elsewhere = model.legacySetsWithId(setId);
        if (elsewhere.size() != 1) {
            return null;
        }
        return of(elsewhere.get(0).defining(), elsewhere.get(0).set(), md, model);
    }

    String id() {
        return ResolvedMapping.idOf(set);
    }

    /** The function that makes the set's rows, named under the mapping that defines the set: by its class where it
     *  is the class's root or only set there, else by its class and its id. */
    String function() {
        String cls = set.className();
        return set.root() || defining.classMappings().stream().filter(cm -> cm.className().equals(cls)).count() <= 1
                ? SynthFqn.mappingClass(defining.qualifiedName(), cls)
                : SynthFqn.mappingClassSet(defining.qualifiedName(), cls, id());
    }
}
