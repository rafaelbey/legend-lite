// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.error.TypeInferenceException;
import com.legend.model.MappingExpansion;

import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * A mapping's ModelJoin association mappings as legend-engine compiles them (HelperMappingBuilder's
 * processModelJoinAssociationMapping and PropertyMappingBuilder at the pin), held by the type-checker's compile check
 * ({@link SpecCompiler#checkEveryBody}): the lambda takes two parameters, which pair with the association's two ends
 * by type (both typed, the ends of two classes) or by name, and its body is a Boolean[1] for every pair of sets of the
 * two ends' classes. legend-pure has no ModelJoin, so every edition holds them.
 *
 * <p>The association's function is that body over the two classes, so typing it answers for the sets of these classes;
 * the record writes a program for each other pair ({@link MappingExpansion#modelJoins()}).
 */
final class ModelJoinChecks {

    private ModelJoinChecks() {
    }

    private static final ExprType HOLDS = ExprType.one(Type.Primitive.BOOLEAN);

    /**
     * Refuse the mapping's first ModelJoin that breaks a rule, its refusal the mapping's. {@code functions}: the first
     * function at a path, null where there is none. {@code said}: takes the path of each function that is not typed
     * besides, being refused here, or being no typing of legend-engine's; {@code everyFunction}: the edition types
     * every body all the same, where nothing here types this one.
     */
    static void check(MappingExpansion record, SpecCompiler specs,
            Function<String, @Nullable TypedFunction> functions, boolean everyFunction, Set<String> said) {
        for (MappingExpansion.ModelJoinTyping join : record.modelJoins()) {
            if (!join.itself() && !(everyFunction && join.programs().isEmpty())) {
                said.add(join.function());
            }
            try {
                TypedFunction function = join.itself() ? functions.apply(join.function()) : null;
                if (function != null) {
                    specs.program(() -> typed(function, record.mappingFqn(), specs));
                }
                for (MappingExpansion.Program program : join.programs()) {
                    // each a program of its own (SpecCompiler.program)
                    specs.program(() -> typed(program, record.mappingFqn(), specs));
                }
            } catch (LegendCompileException refused) {
                said.add(join.function());
                throw refused;
            }
        }
    }

    private static void typed(TypedFunction function, String mappingFqn, SpecCompiler specs) {
        try {
            specs.compile(function);
        } catch (TypeInferenceException e) {
            // the rule's refusal is of the condition, not of the function lite writes it as
            throw ModelException.attributed(e.getCause() instanceof LegendCompileException of ? of : e, mappingFqn);
        }
    }

    private static void typed(MappingExpansion.Program program, String mappingFqn, SpecCompiler specs) {
        ExprType last;
        try {
            List<TypedSpec> typed = specs.typeProgram(program);
            last = typed.get(typed.size() - 1).info();
        } catch (LegendCompileException e) {
            throw e.element() != null ? e : ModelException.attributed(e, mappingFqn);
        }
        if (!last.equals(HOLDS)) {
            throw new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.MODEL_JOIN_BOOLEAN, List.of(),
                    mappingFqn);
        }
    }
}
