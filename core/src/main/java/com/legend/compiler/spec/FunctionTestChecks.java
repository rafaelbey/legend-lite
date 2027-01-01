package com.legend.compiler.spec;

import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.TypedParameter;
import com.legend.compiler.element.type.ExprType;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.FunctionDefinition;
import com.legend.protocol.Protocol;


/**
 * A function's tests' parameter values as legend-engine's FunctionValidator checks them (at the pin), held by the
 * type-checker's compile check ({@link SpecCompiler#checkEveryBody}): each value, typed, stands where the function's
 * parameter of its name is written (a subtype; the parameter's multiplicity subsumes the value's). The tests' other
 * rules are the model's ({@code ModelIntegrity}). legend-pure has no function test, so every edition holds it.
 */
final class FunctionTestChecks {

    private FunctionTestChecks() {
    }

    /** Refuse {@code fd}'s first test value that does not stand where its parameter is written, its refusal the
     *  function's. */
    static void check(FunctionDefinition fd, SpecCompiler specs) {
        TypedFunction typed = null;
        for (TypedFunction tf : specs.ctx().findFunction(fd.qualifiedName())) {
            if (tf.definition() == fd) {
                typed = tf;
            }
        }
        if (typed == null) {
            return;
        }
        TypedFunction function = typed;
        for (Protocol.PTestSuite suite : fd.testSuites()) {
            for (Protocol.PFunctionTest test : suite.tests()) {
                for (Protocol.PTestParam value : test.parameters()) {
                    // each value a program of its own (SpecCompiler.program)
                    specs.program(() -> {
                        try {
                            ExprType type = specs.typeTestValue(value.value());
                            for (TypedParameter parameter : function.parameters()) {
                                if (parameter.name().equals(value.name())) {
                                    ServiceChecks.requireConforms(parameter, type, specs);
                                }
                            }
                        } catch (LegendCompileException e) {
                            throw e.element() != null ? e : ModelException.attributed(e, fd.qualifiedName());
                        }
                    });
                }
            }
        }
    }
}
