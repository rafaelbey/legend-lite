package com.legend.compiler.spec;

import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.MappingExpansion;

/**
 * An AggregationAware set's views' specifications, typed as both upstream compilers type them (legend-engine's
 * HelperMappingBuilder.processAggregateSpecification, legend-pure's own processing of an aggregate specification),
 * held by the type-checker's compile check on every edition ({@link SpecCompiler#checkEveryBody}): the record writes
 * each group-by, map and aggregate function as a program ({@link MappingExpansion#aggregateTypings()}); this types
 * them. The views' sets are typed as any set is ({@code M2mChecks}).
 */
final class AggregateViewChecks {

    private AggregateViewChecks() {
    }

    /** Refuse the mapping's first specification the typer refuses, its refusal the mapping's, each judged on its own
     *  ({@link SpecCompiler#program}: one the check sets aside hides no other). */
    static void check(MappingExpansion record, SpecCompiler specs) {
        for (MappingExpansion.Program program : record.aggregateTypings()) {
            specs.program(() -> {
                try {
                    specs.typeProgram(program);
                } catch (LegendCompileException e) {
                    throw ModelException.attributed(e, record.mappingFqn());
                }
            });
        }
    }
}
