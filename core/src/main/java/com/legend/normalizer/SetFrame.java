// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.error.ModelException;
import com.legend.model.ClassMapping;
import com.legend.model.FilterMapping;
import com.legend.model.LegacyMappingDefinition;

/**
 * What the load step finds of a relational set before it resolves its lines: the table or view its rows are read
 * from, the one it writes or the one its lines' columns name, and the chain of a filter it reads through joins. Found
 * once for each relational set of the mapping, before anything asks which table a set reads, and kept whether or not
 * the set's rules hold. {@code refusal}: why the columns of a set that writes no main table name none.
 */
record SetFrame(@Nullable StoreRelation main, @Nullable ModelException refusal,
        ResolvedSet.@Nullable Chain throughFilter) {

    static SetFrame of(ClassMapping.Relational set, ResolvedMapping md, ModelBuilder model) {
        LegacyMappingDefinition.TableReference main = set.mainTable();
        ModelException refusal = null;
        if (main == null) {
            MappingNormalizer.Inferred columns = MappingNormalizer.mainTableByColumns(set, model);
            main = columns.table();
            refusal = columns.refusal();
        }
        StoreRelation found = main == null ? null : StoreRelation.of(main, model);
        return new SetFrame(found, refusal, through(set, found, md, model));
    }

    /** The name of the table the rows of {@code set}, a set with no frame, are read from: the one it writes, else
     *  the one its lines' columns name; null where they name none, or several. */
    static LegacyMappingDefinition.@Nullable TableReference tableOf(ClassMapping.Relational set) {
        return set.mainTable() != null ? set.mainTable() : MappingNormalizer.mainTableByColumns(set, null).table();
    }

    /** The chain of the filter {@code set}, whose main table is {@code main}, reads through joins, a hop that names no
     *  database read in the filter's, else in the main table's; null for a set with no such filter. */
    private static ResolvedSet.@Nullable Chain through(ClassMapping.Relational set, @Nullable StoreRelation main,
            ResolvedMapping md, ModelBuilder model) {
        return set.filter() instanceof FilterMapping.JoinMediated jm
                ? ResolvedSet.chain(jm.joins(), jm.sourceDb(), null, main, md, model, md.views()) : null;
    }

    /** The set's main table, null where it has none; the refusal raised. */
    @Nullable StoreRelation mainOrRefusal() {
        if (refusal != null) {
            throw refusal;
        }
        return main;
    }
}
