package com.legend.compiler.spec;

import com.legend.builtin.NativeFn;
import com.legend.builtin.Pure;
import com.legend.compiler.ResolvedNames;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.TypedParameter;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CompileKind;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.ServiceDefinition;
import com.legend.platform.CoreFn;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;

import java.util.List;

/**
 * The rules of a service that type a value, legend-engine's (ServiceCompilerExtensionImpl and HelperServiceBuilder at
 * the pin; legend-pure has no service, so every edition holds them), held by the type-checker's compile check
 * ({@link SpecCompiler#checkEveryBody}); the service's other rules are the model's ({@code ModelIntegrity}). In
 * legend-engine's order: a legacy test's parameter values are typed, and its assertions' parameters; each test's
 * parameter values are typed, then each stands where the query's parameter of its name is written; each post
 * validation's parameters are typed, and its assertions' parameters, and each assertion's one parameter is the query's
 * result, by type and multiplicity. One rule more is an edition's ({@link #requireAVariableKey}): the compile check
 * asks whether its edition holds it.
 */
final class ServiceChecks {

    private ServiceChecks() {
    }

    /** Refuse {@code sv} where one of these rules refuses it; {@code multisKeyIsAVariable}: whether the edition holds
     *  the rule of a multi execution's key ({@code EditionRules.MappingChecks}). */
    static void check(ServiceDefinition sv, boolean multisKeyIsAVariable, SpecCompiler specs) {
        if (multisKeyIsAVariable) {
            requireAVariableKey(sv, specs);
        }
        Protocol.PLegacyServiceTest legacy = sv.test();
        if (legacy != null) {
            List<Protocol.PLegacyServiceTest.PLegacyAssert> asserts = new java.util.ArrayList<>(legacy.asserts());
            legacy.keyedTests().forEach(k -> asserts.addAll(k.asserts()));
            for (Protocol.PLegacyServiceTest.PLegacyAssert a : asserts) {
                // each value and each assertion a program of its own (SpecCompiler.program)
                a.parametersValues().forEach(v -> specs.program(() -> specs.typeTestValue(v)));
                specs.program(() -> parameterTypes(a.assertion(), specs));
            }
        }
        TypedFunction query = query(sv, specs);
        if (sv.testSuites() != null) {
            for (Protocol.PServiceTestSuite suite : sv.testSuites()) {
                for (Protocol.PServiceTestSuite.PSuiteTest test : suite.tests()) {
                    if (test.parameters() == null) {
                        continue;
                    }
                    for (Protocol.PServiceTestSuite.PSuiteParam value : test.parameters()) {
                        specs.program(() -> {
                            ExprType typed = specs.typeTestValue(value.value());
                            TypedParameter parameter = query == null ? null : query.parameters().stream()
                                    .filter(p -> p.name().equals(value.name())).findFirst().orElse(null);
                            if (parameter != null) {
                                requireConforms(parameter, typed, specs);
                            }
                        });
                    }
                }
            }
        }
        List<Protocol.PPostValidation> validations = sv.checked().postValidations();
        if (validations.isEmpty()) {
            return;
        }
        for (Protocol.PPostValidation v : validations) {
            v.parameters().forEach(p -> specs.program(() -> specs.typeWritten(sv.qualifiedName(), p, java.util.Map.of())));
            v.assertions().forEach(a -> specs.program(() -> parameterTypes(a.assertion(), specs)));
        }
        if (query == null) {
            return;
        }
        ExprType result;
        try {
            result = last(specs.compile(query).body());
        } catch (LegendCompileException | com.legend.error.NotImplementedException e) {
            // the query's own refusal, which the compile check reports at the query's function, or lite's gap there,
            // which the first query that reaches it meets: no result to hold the assertions to
            return;
        }
        for (Protocol.PPostValidation v : validations) {
            for (Protocol.PPostValidationAssertion a : v.assertions()) {
                if (a.assertion() instanceof LambdaFunction lf && lf.parameters().size() == 1
                        && lf.parameters().get(0).type() != null) {
                    ExprType declared = specs.declaredParameterType(lf.parameters().get(0));
                    if (!sameType(declared.type(), result.type())
                            || !declared.multiplicity().equals(result.multiplicity())) {
                        throw new ModelException(LegendCompileException.Phase.TYPE,
                                CompileKind.SERVICE_POST_VALIDATION_TYPE,
                                List.of(simple(declared), simple(result)));
                    }
                }
            }
        }
    }

    /** Refuse {@code sv} where its multi execution lists no executions and its query reads an execution environment by a
     *  first key that is no variable: the execution's key is that variable. Read off the query's function as it is
     *  written, whose typed form holds what an environment's {@code get} names and no {@code get}. */
    private static void requireAVariableKey(ServiceDefinition sv, SpecCompiler specs) {
        TypedFunction query = query(sv, specs);
        if (sv.multiExecution() == null || sv.multiExecution().executions() != null || query == null) {
            return;
        }
        java.util.Map<String, ExprType> scope = new java.util.HashMap<>();
        query.parameters().forEach(p -> scope.put(p.name(), new ExprType(p.type(), p.multiplicity())));
        for (ValueSpecification statement : query.statements().orElseThrow()) {
            requireAVariableKey(statement, scope, specs);
            if (statement instanceof AppliedFunction let && ResolvedNames.form(let).orElse(null) == CoreFn.LET
                    && let.parameters().size() == 2 && let.parameters().get(0) instanceof CString name) {
                TypedSpec value = typed(let.parameters().get(1), scope, specs);
                if (value != null) {
                    scope.put(name.value(), value.info());
                }
            }
        }
    }

    private static void requireAVariableKey(ValueSpecification read, java.util.Map<String, ExprType> scope,
            SpecCompiler specs) {
        // which get the call is, an environment's or a Map's, its receiver's type says
        if (read instanceof AppliedFunction get && get.parameters().size() > 1
                && !(get.parameters().get(1) instanceof Variable)
                && ResolvedNames.names(get, Pure.GET__EXECUTION_ENVIRONMENT_1__STRING_1.qualifiedName())
                && typed(get, scope, specs) instanceof TypedNativeCall call
                && NativeFn.ResolverForm.of(call.callee().id()).orElse(null) == NativeFn.ResolverForm.ENVIRONMENT_GET) {
            throw new ModelException(LegendCompileException.Phase.TYPE, CompileKind.SERVICE_MULTI_EXECUTION_KEY,
                    List.of());
        }
        read.children().forEach(child -> requireAVariableKey(child, scope, specs));
    }

    /** {@code code}, typed where {@code scope} is in scope; null where it has no type there: the query's own refusal,
     *  which the compile check reports at the query's function, or a read of a lambda's parameter. */
    private static @com.legend.base.Nullable TypedSpec typed(ValueSpecification code,
            java.util.Map<String, ExprType> scope, SpecCompiler specs) {
        try {
            return specs.typeExpression(code, scope);
        } catch (LegendCompileException | com.legend.error.NotImplementedException e) {
            return null;
        }
    }

    /** An assertion's parameters' declared types, each one a type of the model (legend-engine types the whole
     *  lambda; lite types its parameters alone: an assertion's body calls legend-engine's own test and validation
     *  library, meta::legend::service::validation's assertTabularDataSetEmpty among it, which lite does not declare,
     *  and lite runs no legacy test or post validation). */
    private static void parameterTypes(ValueSpecification assertion, SpecCompiler specs) {
        if (assertion instanceof LambdaFunction lf) {
            lf.parameters().stream().filter(p -> p.type() != null).forEach(specs::declaredParameterType);
        }
    }

    /** The function the service's query is lifted to ({@code <service>$query}), or null where its query names a
     *  function of the model (a bare path) or none was lifted. */
    private static @com.legend.base.Nullable TypedFunction query(ServiceDefinition sv, SpecCompiler specs) {
        List<TypedFunction> lifted = specs.ctx().findFunction(com.legend.compiler.SynthFqn.query(sv.qualifiedName()));
        return lifted.size() == 1 ? lifted.get(0) : null;
    }

    /** A test's value against the query's parameter (HelperModelBuilder.checkCompatibility at the pin): its type
     *  conforms (but an empty collection's, Nil), then the parameter's multiplicity subsumes the value's. */
    static void requireConforms(TypedParameter parameter, ExprType value, SpecCompiler specs) {
        if (!PlatformTypes.isNil(value.type()) && !specs.conforms(parameter.type(), value.type())) {
            throw new ModelException(LegendCompileException.Phase.TYPE, CompileKind.PARAMETER_VALUE_TYPE,
                    List.of(parameter.name(), value.type().typeName(), parameter.type().typeName()));
        }
        if (parameter.multiplicity() instanceof Multiplicity.Bounded declared
                && value.multiplicity() instanceof Multiplicity.Bounded actual
                && !(actual.lower() >= declared.lower() && (declared.upper() == null
                        || (actual.upper() != null && actual.upper() <= declared.upper())))) {
            throw new ModelException(LegendCompileException.Phase.TYPE,
                    CompileKind.PARAMETER_VALUE_MULTIPLICITY,
                    List.of(parameter.name(), declared.text(), actual.text()));
        }
    }

    /** Whether {@code declared} is {@code result}'s type (legend-engine's genericTypesEqual): the same type, or both
     *  tabular (lite types a TabularDataSet query, legacy {@code project()} among them, as the relation it is, so a
     *  TabularDataSet written for its result is that relation's type). */
    private static boolean sameType(Type declared, Type result) {
        return declared.equals(result) || PlatformTypes.isTdsShaped(declared) && PlatformTypes.isTdsShaped(result);
    }

    /** A type and multiplicity as legend-engine's GenericType.print and Multiplicity.print write them: a class by its
     *  name alone, a generic type of no argument by its raw name. */
    private static String simple(ExprType t) {
        String name = t.type() instanceof Type.GenericType g && g.arguments().isEmpty() ? g.rawFqn()
                : t.type().typeName();
        return com.legend.protocol.Protocol.splitFqn(name)[1] + t.multiplicity().text();
    }

    private static ExprType last(List<com.legend.compiler.spec.typed.TypedSpec> body) {
        return body.get(body.size() - 1).info();
    }
}
