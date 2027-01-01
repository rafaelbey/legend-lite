// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.protocol.Multiplicity;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * What the writing of a relation-function set's function finds of its lines, for the compile check to refuse
 * ({@link RelationFunctionChecks}): a property's multiplicity subsumes that of what its line reads of a row
 * (legend-engine's MappingValidator, legend-pure's RelationFunctionInstanceSetImplementationValidator). A query through
 * the set is not refused for one.
 */
public final class RelationLines {

    private final String mapping;
    private final List<Runnable> rules = new ArrayList<>(0);

    RelationLines(String mapping) {
        this.mapping = mapping;
    }

    /** The line of {@code property} reads {@code value}, before anything is made of it. */
    public void reads(String property, Multiplicity declared, TypedSpec value) {
        ModelException refusal = refusal(property, declared, value);
        if (refusal != null) {
            rules.add(() -> {
                throw refusal;
            });
        }
    }

    /** The line of {@code property}, which the set's function leaves out, reads {@code value}: typed where the check
     *  asks, and what does not type is the line's refusal. */
    public void leftOut(String property, @Nullable Multiplicity declared, Supplier<TypedSpec> value) {
        if (declared != null) {
            rules.add(() -> {
                ModelException refusal = refusal(property, declared, value.get());
                if (refusal != null) {
                    throw refusal;
                }
            });
        }
    }

    /** One for each line that may break the rule, in the lines' order: raises the line's refusal, if it does. */
    List<Runnable> rules() {
        return rules;
    }

    private @Nullable ModelException refusal(String property, Multiplicity declared, TypedSpec value) {
        return declared instanceof Multiplicity.Concrete of
                && value.info().multiplicity() instanceof com.legend.compiler.element.type.Multiplicity.Bounded read
                && !subsumes(of, read)
                ? new ModelException(LegendCompileException.Phase.MAPPING, CompileKind.RELATION_PROPERTY_MULTIPLICITY,
                        List.of(property, text(of), read.text()), mapping)
                : null;
    }

    /** Whether {@code declared} subsumes {@code actual} (legend-pure's Multiplicity.subsumes). */
    private static boolean subsumes(Multiplicity.Concrete declared,
            com.legend.compiler.element.type.Multiplicity.Bounded actual) {
        return declared.lowerBound() <= actual.lower() && (declared.upperBound() == null
                || actual.upper() != null && actual.upper() <= declared.upperBound());
    }

    /** {@code m} as legend-pure prints a multiplicity ({@code [1]}, {@code [0..1]}, {@code [*]}, {@code [1..*]}). */
    private static String text(Multiplicity.Concrete m) {
        return new com.legend.compiler.element.type.Multiplicity.Bounded(m.lowerBound(), m.upperBound()).text();
    }
}
