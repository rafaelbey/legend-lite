package com.legend.compiler.spec;

import com.legend.error.TypeInferenceException;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * <strong>Ported from engine's {@code compiler/CompileFunctionTest.java}</strong> &mdash; the
 * type-only, function-based behavioral spec for the Phase-G function-compile path
 * ({@link SpecCompiler#compile}). It is the corpus that matches this work: engine's
 * {@code *CheckerTest} are DuckDB integration tests (typecheck &rarr; SQL &rarr; execute) and
 * can't run in a type-only phase; this one asserts only on inferred types.
 *
 * <p>Translation: engine {@code TypeChecker.check(PureFunction)} &rarr; core
 * {@code SpecCompiler.compile(TypedFunction)}; {@code compiled.returnType()} &rarr;
 * {@code cf.signature().returnType()}; {@code body.hir().type()} &rarr; {@code cf.result().info().type()}.
 */
class CompileFunctionTest {

    private static CompiledFunction compile(String model, String fnFqn) {
        ModelContext ctx = Compiler.compileModel(model);
        return new SpecCompiler(ctx).compile(ctx.findFunction(fnFqn).get(0));
    }

    @Test
    void aGraphFetchTreeWrittenAsAValueIsARootGraphFetchTree() {
        // legend-engine's testCompilationForGraphFetchTreeWithSubTypeTreeAtRootLevel: a function returning a tree
        String model = """
                Class test::Address { zipCode: String[1]; }
                Class test::Street extends test::Address { street: String[1]; }
                function test::tree(): Any[*] { #{ test::Address { zipCode, ->subType(@test::Street) { street } } }# }
                function test::bad(): Any[*] { #{ test::Address { nope } }# }
                """;
        assertEquals(new Type.GenericType("meta::pure::graphFetch::RootGraphFetchTree",
                java.util.List.of(new Type.ClassType("test::Address")), java.util.List.of()),
                compile(model, "test::tree").result().info().type());
        // its nodes are validated as a tree argument's are
        RuntimeException bad = assertThrows(RuntimeException.class, () -> compile(model, "test::bad"));
        assertTrue(bad.getMessage().contains("nope"), bad.getMessage());
    }

    @Test
    void aRootTreesSubtypeTreesFollowLegendEnginesTwoRules() {
        // legend-engine's buildRootGraphFetchTree: one subtype tree a class, and none naming (by alias, else name) a
        // property the root level names; a property tree's own ->subType is not a root's subtype tree
        String model = """
                Class test::Address { zipCode: String[1]; name: String[1]; }
                Class test::Street extends test::Address { street: String[1]; }
                Class test::Road extends test::Address { lanes: Integer[1]; }
                function test::twice(): Any[*]
                { #{ test::Address { zipCode, ->subType(@test::Street) { street }, ->subType(@test::Street) { name } } }# }
                function test::named(): Any[*] { #{ test::Address { name, ->subType(@test::Street) { name } } }# }
                function test::aliased(): Any[*]
                { #{ test::Address { 'alias':name, ->subType(@test::Street) { 'alias':zipCode } } }# }
                function test::fine(): Any[*]
                { #{ test::Address { 'n':name, ->subType(@test::Street) { name }, ->subType(@test::Road) { lanes } } }# }
                """;
        assertEquals("There are multiple subTypeTrees having subType test::Street, Only one is allowed",
                assertThrows(com.legend.error.ModelException.class, () -> compile(model, "test::twice")).getMessage());
        assertEquals("Property \"name\" is present at root level hence should not be specified at subType level",
                assertThrows(com.legend.error.ModelException.class, () -> compile(model, "test::named")).getMessage());
        assertEquals("Property \"alias\" is present at root level hence should not be specified at subType level",
                assertThrows(com.legend.error.ModelException.class, () -> compile(model, "test::aliased")).getMessage());
        compile(model, "test::fine");
    }

    @Test
    void binaryIsLegendEnginesNameForByte() {
        // legend-engine's compiler indexes the bare name Binary as Byte (testCompilationOfBinaryType)
        CompiledFunction cf = compile("""
                Class test::C { binary: Binary[1]; }
                function test::b(c: test::C[1]): Byte[1] { $c.binary }
                """, "test::b");
        assertEquals(Type.Primitive.BYTE, cf.result().info().type());
    }

    @Test
    void aConstructorSetsATemporalClasssGeneratedDates() {
        // real pure adds businessDate (and processingDate) to a temporal class, so a constructor may set it: legend-engine's
        // TestMilestonedPropertyUsageInFunctionExpresions, whose models construct ^Classification(businessDate=$bd)
        String model = """
                Class <<temporal.businesstemporal>> test::Classification { name: String[0..1]; }
                Class <<temporal.bitemporal>> test::Both { name: String[0..1]; }
                Class test::Plain { name: String[0..1]; }
                function test::biz(bd: Date[1]): test::Classification[1] { ^test::Classification(businessDate=$bd) }
                function test::both(bd: Date[1], pd: Date[1]): test::Both[1]
                { ^test::Both(businessDate=$bd, processingDate=$pd) }
                function test::wrong(): test::Classification[1] { ^test::Classification(businessDate='x') }
                function test::bizOnly(pd: Date[1]): test::Classification[1] { ^test::Classification(processingDate=$pd) }
                function test::plain(bd: Date[1]): test::Plain[1] { ^test::Plain(businessDate=$bd) }
                """;
        assertEquals(new Type.ClassType("test::Classification"), compile(model, "test::biz").result().info().type());
        assertEquals(new Type.ClassType("test::Both"), compile(model, "test::both").result().info().type());
        // typed as the generated member is: a Date, on a class of that milestoning only
        assertThrows(TypeInferenceException.class, () -> compile(model, "test::wrong"));
        TypeInferenceException notGenerated =
                assertThrows(TypeInferenceException.class, () -> compile(model, "test::bizOnly"));
        assertTrue(notGenerated.getMessage().contains("has no property 'processingDate'"), notGenerated.getMessage());
        TypeInferenceException plain = assertThrows(TypeInferenceException.class, () -> compile(model, "test::plain"));
        assertTrue(plain.getMessage().contains("has no property 'businessDate'"), plain.getMessage());
    }

    @Test
    void aQueryThatBuildsATemporalClasssGeneratedDateIsRefusedWhereItIsResolved() {
        // PR #407's first audit, M5: lite's instances carry the properties their class declares, so a constructor's
        // generated date is a refusal in its place: refused where the query is resolved, never a struct without the
        // field (DuckDB: "Could not find key "businessdate" in struct"), and no compile error (a gap of lite's)
        ModelContext ctx = Compiler.compileModel(
                "Class <<temporal.businesstemporal>> t::Tm { name: String[0..1]; }");
        String two = "[^t::Tm(businessDate=%2020-01-01, name='a'), ^t::Tm(businessDate=%2021-01-01, name='b')]";
        String one = "^t::Tm(businessDate=%2020-01-01, name='a')";
        for (String query : java.util.List.of("|" + two + "->filter(x|$x.businessDate > %2020-06-01).name",
                "|" + two + "->map(x|$x.businessDate)", "|" + one, "|" + one + ".businessDate")) {
            com.legend.error.NotImplementedException refused = assertThrows(
                    com.legend.error.NotImplementedException.class, () -> Compiler.query(ctx, query).plan(null));
            assertTrue(refused.getMessage().contains("generated date 'businessDate'"), refused.getMessage());
        }
        // a query that reads only the declared property is not refused for the date: it is resolved, and stops only
        // at the runtime this test does not give
        RuntimeException name = assertThrows(RuntimeException.class,
                () -> Compiler.query(ctx, "|" + one + ".name").plan(null));
        assertTrue(name instanceof com.legend.error.MappingResolutionException, name.toString());
    }

    @Test
    void aQueryThatNeedsAGraphFetchTreeAsAValueIsRefusedWhereItIsResolved() {
        // PR #407's first audit, S3: the tree types as a value, and a query that needs it meets lite's gap
        ModelContext ctx = Compiler.compileModel("Class t::A { name: String[1]; }");
        com.legend.error.NotImplementedException refused = assertThrows(com.legend.error.NotImplementedException.class,
                () -> Compiler.query(ctx, "|#{t::A{name}}#").plan(null));
        assertTrue(refused.getMessage().contains("read as a value is not supported yet"), refused.getMessage());
    }

    @Test
    void anUpstreamFunctionDeclaredWithoutItsBodyCompilesAndIsRefusedWhereAQueryReachesIt() {
        // the user, 2026-12-20 ("1 yes"): legend-engine's functions lite does not run are declared by their
        // signatures, their bodies withheld. A bare call finds one as legend-engine's compiler extensions register it
        // (the relational extension's columnValueDifference, the external format's internalize and externalize), a
        // Binding element is a value of legend-engine's Binding class, and the first query that reaches the function
        // meets lite's gap: no compile error (legend-engine's edition, installed with the compatibility edge, is held
        // by the compile parity ledger: TestRelationalFunctionHandler's and testBindingServices's rows)
        String model = """
                Class t::Firm { name: String[1]; }
                function t::diff(a: meta::pure::tds::TabularDataSet[1], b: meta::pure::tds::TabularDataSet[1]):
                    meta::pure::tds::TabularDataSet[1]
                {
                  $a->columnValueDifference($b, ['k'], ['v'])
                }
                function t::roundTrip(data: String[1]): String[1]
                {
                  t::Firm->internalize(t::B1, $data)->externalize(t::B1, #{t::Firm{name}}#)
                }
                function t::count(data: String[1]): Integer[1]
                {
                  t::Firm->internalize(t::B1, $data)->size()
                }
                ###ExternalFormat
                Binding t::B1
                {
                  contentType: 'application/json';
                  modelIncludes: [ t::Firm ];
                }
                """;
        assertEquals(java.util.List.of(), Compiler.compileFailures(model, com.legend.compiler.spec.edition.Edition.LITE)
                .stream().map(Throwable::getMessage).toList());
        ModelContext ctx = Compiler.compileModel(com.legend.testbackend.StorelessRuntime.with(model,
                com.legend.database.Databases.PLATFORM));
        com.legend.error.NotImplementedException refused = assertThrows(com.legend.error.NotImplementedException.class,
                () -> Compiler.query(ctx, "|t::count('{}')").plan(com.legend.testbackend.StorelessRuntime.RUNTIME));
        assertTrue(refused.getMessage().contains("'meta::external::format::shared::functions::internalize' is declared"
                + " by the spec and not implemented by the platform"), refused.getMessage());
    }

    @Test
    void producesTypedFunctionBody() {
        CompiledFunction cf = compile(
                "function test::add(a: Integer[1], b: Integer[1]): Integer[1] { $a + $b }", "test::add");
        TypedFunction sig = cf.signature();
        assertEquals("test::add", sig.qualifiedName());
        assertEquals(2, sig.parameters().size());
        assertEquals("a", sig.parameters().get(0).name());
        assertEquals(Type.Primitive.INTEGER, sig.parameters().get(0).type());
        assertEquals(Multiplicity.Bounded.ONE, sig.parameters().get(0).multiplicity());
        assertEquals(Type.Primitive.INTEGER, sig.returnType());
        assertEquals(Multiplicity.Bounded.ONE, sig.returnMultiplicity());
        assertNotNull(cf.result().info(), "Function body must carry a typed HIR root");
    }

    @Test
    void fromOverAFunctionTypedParameterRunsTheFunction() {
        // from(FunctionDefinition<{->T[m]}>, Runtime) beats from<T|m>(T[m], Runtime) for a function value,
        // as in legend-pure: the result is the function's Integer[*], not the function (audit B1, 2026-10-07)
        String model = "function test::viaParam(q: FunctionDefinition<{->Integer[*]}>[1]): Integer[*]"
                + " { $q->from(^meta::core::runtime::Runtime())->map(x|$x + 1) }\n"
                + "function test::viaParamToOne(q: FunctionDefinition<{->Integer[*]}>[1]): Integer[*]"
                + " { $q->from(^meta::core::runtime::Runtime()) }\n";
        for (String fn : java.util.List.of("test::viaParam", "test::viaParamToOne")) {
            CompiledFunction cf = compile(model, fn);
            assertEquals(Type.Primitive.INTEGER, cf.result().info().type(), fn);
            assertEquals(Multiplicity.Bounded.ZERO_MANY, cf.result().info().multiplicity(), fn);
        }
    }

    @Test
    void evalOnFunctionTypedParameter() {
        // $f is a function-typed PARAMETER — the concrete lambda arrives per call site,
        // so eval types from the declared function type's result (engine EvalChecker's
        // Variable branch). Exercises the element-side classify of Function<{…}> params
        // AND EvalChecker.variableEval end-to-end.
        CompiledFunction cf = compile(
                "function test::apply(f: Function<{Integer[1]->Integer[1]}>[1]): Integer[1] { $f->eval(2) }",
                "test::apply");
        assertEquals(Type.Primitive.INTEGER, cf.result().info().type());
        assertEquals(Multiplicity.Bounded.ONE, cf.result().info().multiplicity());
    }

    @Test
    void evalOnFunctionTypedParameterRejectsWrongArgType() {
        assertThrows(TypeInferenceException.class, () -> compile(
                "function test::apply(f: Function<{Integer[1]->Integer[1]}>[1]): Integer[1] { $f->eval('x') }",
                "test::apply"));
    }

    @Test
    void multiStatementBody() {
        CompiledFunction cf = compile(
                "function test::addOne(a: Integer[1]): Integer[1] { let x = $a + 1; $x; }", "test::addOne");
        assertEquals(Type.Primitive.INTEGER, cf.result().info().type(),
                "Multi-statement body's last statement must type-check to Integer");
    }

    @Test
    void multiValuedLetPreservesMultiplicity() {
        // let xs = [1,2,3] : Integer[*]; binding must stay many — IMPOSSIBLE under the old
        // letFunction(String[1], T[1]):T[1] signature (forced [1]). The corrected real-legend-pure
        // letFunction(String[1], T[m]):T[m] makes the standard pipeline preserve the value's [m].
        CompiledFunction cf = compile(
                "function test::xs(): Integer[*] { let xs = [1, 2, 3]; $xs; }", "test::xs");
        assertEquals(Type.Primitive.INTEGER, cf.result().info().type());
        assertNotEquals(Multiplicity.Bounded.ONE, cf.result().info().multiplicity(),
                "a multi-valued let binding must not collapse to [1]");
    }

    @Test
    void returnTypeMismatchFailsLoudly() {
        TypeInferenceException ex = assertThrows(TypeInferenceException.class, () -> compile(
                "function test::mismatch(a: Integer[1]): String[1] { $a + 1 }", "test::mismatch"));
        assertTrue(String.valueOf(ex.getMessage()).contains("String") && String.valueOf(ex.getMessage()).contains("Integer"),
                "Error must mention both the declared return type and the actual body type. Got: "
                        + ex.getMessage());
    }

    @Test
    void memoizesByFqn() {
        ModelContext ctx = Compiler.compileModel("function test::greeting(): String[1] { 'hello' }");
        SpecCompiler sc = new SpecCompiler(ctx);
        TypedFunction fn = ctx.findFunction("test::greeting").get(0);
        assertSame(sc.compile(fn), sc.compile(fn),
                "Repeat compile of the same function must return the cached CompiledFunction");
    }

    @Test
    void identityFunctionBodyTypesToString() {
        CompiledFunction cf = compile(
                "function test::identity(s: String[1]): String[1] { $s }", "test::identity");
        assertEquals(Type.Primitive.STRING, cf.result().info().type());
    }

    @Test
    void zeroParamFunction() {
        CompiledFunction cf = compile("function test::pi(): Float[1] { 3.14 }", "test::pi");
        assertEquals(0, cf.signature().parameters().size());
        assertEquals(Type.Primitive.FLOAT, cf.signature().returnType());
    }

    @Test
    void classReturnTypeIsPreserved() {
        CompiledFunction cf = compile(
                "Class test::Box { value: String[1]; }\n"
              + "function test::makeBox(): test::Box[1] { ^test::Box(value='hi') }", "test::makeBox");
        assertTrue(cf.signature().returnType().typeName().contains("Box"),
                "Return type must reference the user class by name. Got: " + cf.signature().returnType());
    }

    // ===== function-value classifiers (m3.pure hierarchy: LambdaFunction /
    // ConcreteFunctionDefinition extend FunctionDefinition extends Function) =====

    @Test
    void lambdaLiteralClassifiesAsLambdaFunction() {
        // A lambda literal's m3 classifier is LambdaFunction<ft>, never the
        // bare structural FunctionType (engine stamps
        // LambdaFunction<{->Integer[1]}> on the instance).
        CompiledFunction cf = compile(
                "function test::t(): Any[1] { {x:Integer[1]|$x + 1} }", "test::t");
        Type t = cf.result().info().type();
        assertTrue(t instanceof Type.GenericType g
                        && com.legend.compiler.element.type.PlatformTypes
                                .LAMBDA_FUNCTION.equals(g.rawFqn())
                        && g.arguments().get(0) instanceof Type.FunctionType,
                "lambda literal must classify as LambdaFunction<ft>, got " + t.typeName());
    }

    @Test
    void functionDefinitionParamAcceptsLambdaLiteral() {
        // pkOfFunc shape (engine pkInferenceTests.pure): a
        // FunctionDefinition<Any>[1] formal accepts a lambda literal —
        // LambdaFunction ≤ FunctionDefinition on the class lattice.
        CompiledFunction cf = compile(
                "function test::pk(func: FunctionDefinition<Any>[1]): Integer[1] { 1 }\n"
              + "function test::t(): Integer[1] { test::pk({|2}) }", "test::t");
        assertEquals(Type.Primitive.INTEGER, cf.result().info().type());
    }

    @Test
    void functionDefinitionParamAcceptsConcreteFunctionReference() {
        // A mangled reference to a body-bearing user function classifies as
        // ConcreteFunctionDefinition<ft> ≤ FunctionDefinition (the engine
        // call shape: pkOfFunc(pkTestBare__Relation_1_)).
        CompiledFunction cf = compile(
                "function test::inc(i: Integer[1]): Integer[1] { $i + 1 }\n"
              + "function test::pk(func: FunctionDefinition<Any>[1]): Integer[1] { 1 }\n"
              + "function test::t(): Integer[1] { test::pk(test::inc_Integer_1__Integer_1_) }",
                "test::t");
        assertEquals(Type.Primitive.INTEGER, cf.result().info().type());
    }

    @Test
    void prevalAcceptsLambdaVerbatimSignature() {
        // preval<T>(f:FunctionDefinition<T>[1], ...) — engine-verbatim
        // (preeval.pure:53; audit R4 fix): the lambda self-types against
        // the nominal carrier, T binds the whole FunctionType.
        CompiledFunction cf = compile(
                "function test::t(): Any[1] { meta::pure::router::preeval::preval({|1}, []) }",
                "test::t");
        Type t = cf.result().info().type();
        assertTrue(t instanceof Type.GenericType g
                        && com.legend.compiler.element.type.PlatformTypes
                                .FUNCTION_DEFINITION.equals(g.rawFqn()),
                "preval must return FunctionDefinition<T> resolved, got " + t.typeName());
    }

    @Test
    void routerExecuteAcceptsLambdaLiteral() {
        // router execute<T|y>(f:FunctionDefinition<{->T[y]}>[1], ...) —
        // engine-verbatim (router_entry.pure:20; audit R4 fix): a lambda
        // conforms (LambdaFunction ≤ FunctionDefinition).
        CompiledFunction cf = compile(
                // upstream's signature (batch 5): a Mapping and a Runtime, spelled as
                // the instances real pure builds — the lambda is the point of the test
                "function test::t(): Any[1] { meta::pure::router::execute({|1},"
                        + " ^meta::pure::mapping::Mapping(name='m'), ^meta::core::runtime::Runtime(), []) }",
                "test::t");
        assertTrue(cf.result().info().type().typeName().contains("Result"),
                "router execute must produce a Result, got "
                        + cf.result().info().type().typeName());
    }

    @Test
    void routerExecuteRejectsFunctionTypedVariable() {
        // The verbatim FunctionDefinition formal must REJECT a value only
        // known to be a Function — the supertype direction (audit R4/R5).
        assertThrows(TypeInferenceException.class, () -> compile(
                "function test::t(f: Function<{->Integer[1]}>[1]): Any[1]"
                + " { meta::pure::router::execute($f, 'm', 'r', []) }",
                "test::t"));
    }

    @Test
    void lambdaFunctionFormalRejectsFunctionCarrier() {
        // concatenateTemporalTdsQueries(lfs:LambdaFunction<{->TDS[1]}>[*])
        // — the nominal gate judges BEFORE the structural unwrap (audit
        // R5's hole, closed): a Function-carrier value with a MATCHING
        // signature still does not conform to a LambdaFunction formal.
        assertThrows(TypeInferenceException.class, () -> compile(
                "function test::t(f: Function<{->meta::pure::tds::TabularDataSet[1]}>[1]): Any[1]"
                + " { meta::relational::milestoning::concatenateTemporalTdsQueries($f) }",
                "test::t"));
    }

    @Test
    void functionDefinitionParamRejectsFunctionTypedVariable() {
        // A Function<{…}>-DECLARED parameter is only known to be a Function —
        // Function is the SUPERTYPE of FunctionDefinition, so it must NOT
        // conform (native-function references are Functions but not
        // FunctionDefinitions; the lattice direction is load-bearing).
        assertThrows(TypeInferenceException.class, () -> compile(
                "function test::pk(func: FunctionDefinition<Any>[1]): Integer[1] { 1 }\n"
              + "function test::t(f: Function<{Integer[1]->Integer[1]}>[1]): Integer[1] { test::pk($f) }",
                "test::t"));
    }
}
