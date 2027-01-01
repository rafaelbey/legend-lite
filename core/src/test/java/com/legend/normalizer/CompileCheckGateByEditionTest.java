// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.edition.Edition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE COMPILE CHECK'S ONE GATE ({@code SpecCompiler.counts}; the ruling {@code docs/decisions/check-what-is-asked.md}):
 * every failure the check meets, a rule's (a service's or a mapping's test, a data element, ...) as a function body's,
 * is a compile error only where the edition counts it: a gap of lite's never, a kind raised at run only in lite's
 * edition. An edge's test: the two upstream editions are installed with the edge.
 */
class CompileCheckGateByEditionTest {

    private static final List<Edition> EVERY = List.of(Edition.LITE, Edition.PURE, Edition.ENGINE);

    /** A service test's parameter written as bytes (legend-engine's testBindingServices writes {@code toBytes}). */
    private static final String BYTES_PARAMETER = """
            ###Service
            Service t::S
            {
              pattern: '/s';
              documentation: '';
              autoActivateUpdates: false;
              execution: Single
              {
                query: data: Byte[*]|$data->size();
              }
              testSuites:
              [
                testSuite1:
                {
                  tests:
                  [
                    test1:
                    {
                      parameters:
                      [
                        data = toBytes('abc')
                      ]
                      asserts:
                      [
                        assert1:
                          EqualToJson
                          #{
                            expected:
                              ExternalFormat
                              #{
                                contentType: 'application/json';
                                data: '3';
                              }#;
                          }#
                      ]
                    }
                  ]
                }
              ]
            }
            """;

    /** A mapping test's query naming, by a string, a column its legacy TDS lacks. */
    private static final String MAPPING_TEST = """
            ###Pure
            Class t::A { name: String[1]; }
            Class t::S { name: String[1]; }
            ###Mapping
            Mapping t::M
            (
              *t::A: Pure
              {
                ~src t::S
                name: $src.name
              }
              MappingTests
              [
                test1
                (
                  query: |t::A.all()->project([col(x|$x.name, 'n')])->restrict(['zz']);
                  data: [ <Object, JSON, t::S, '{"name":"a"}'> ];
                  assert: '[]';
                )
              ]
            )
            """;

    /** A function and a mapping's two tests calling functions legend-engine registers and lite does not carry yet:
     *  one named in full, one bare (PR #407's second audit, its must-fix A). */
    private static final String UPSTREAM_FUNCTIONS = """
            ###Pure
            Class t::A { name: String[1]; }
            Class t::S { name: String[1]; }
            function t::after(s: String[1]): String[1]
            {
              $s->meta::pure::functions::string::substringAfter('a')
            }
            function t::outer(s: String[1]): String[1]
            {
              $s->t::after()->toUpper()
            }
            function t::digits(s: String[*]): Boolean[*]
            {
              $s->map(x|$x->isDigit())
            }
            ###Mapping
            Mapping t::M
            (
              *t::A: Pure
              {
                ~src t::S
                name: $src.name
              }
              MappingTests
              [
                test1
                (
                  query: |t::A.all()->project([col(x|$x.name->meta::pure::functions::string::substringAfter('a'), 'n')]);
                  data: [ <Object, JSON, t::S, '{"name":"a"}'> ];
                  assert: '[]';
                ),
                test2
                (
                  query: |t::A.all()->filter(x|$x.name->equalIgnoreCase('A'))->project([col(x|$x.name, 'n')]);
                  data: [ <Object, JSON, t::S, '{"name":"a"}'> ];
                  assert: '[]';
                )
              ]
            )
            """;

    @Test
    @DisplayName("a call of a function legend-engine has and lite does not carry yet is lite's gap: no compile fails")
    void aFunctionLiteDoesNotCarryFailsNoCompile() {
        // the typer could not tell such a call from a misspelling, and refused it as the model's error, on every
        // route that types a value (a mapping's test, a service's, a function's), on every edition. legend-engine
        // registers both functions (its Handlers.java): the call is lite's gap, which the one gate counts nowhere
        for (Edition edition : EVERY) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(UPSTREAM_FUNCTIONS, edition),
                    edition.toString());
        }
    }

    @Test
    @DisplayName("a misspelt function is still the model's error, on every edition")
    void aMisspeltFunctionIsStillTheModelsError() {
        String misspelt = UPSTREAM_FUNCTIONS.replace("$s->meta::pure::functions::string::substringAfter('a')",
                "$s->meta::pure::functions::string::substringAftr('a')");
        for (Edition edition : EVERY) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(misspelt, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("unknown function 'meta::pure::functions::string::substringAftr'"),
                    edition + ": " + failures);
        }
        // a function lite does not carry at an arity legend-engine has none of is the model's error too
        String wrongArity = UPSTREAM_FUNCTIONS.replace("substringAfter('a')\n", "substringAfter('a', 'b')\n");
        for (Edition edition : EVERY) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(wrongArity, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("the first query that reaches a function lite does not carry is refused, naming legend-engine's: "
            + "directly, through a function that calls it, and in a lambda a function hands on")
    void theQueryThatReachesItIsRefused() {
        // the inliner met the gap typing the body of the function the query calls, and left the call standing as a
        // body that cannot beta-reduce: the store resolver refused it as "uninlined", the gap's words lost (PR #407's
        // fourth round; until then a scan of the callees met the gap first). A lambda's gap is the gap, never a
        // candidate's mismatch: map's other overloads are not tried over it (the fourth audit, S2)
        com.legend.compiler.element.ModelContext ctx = com.legend.Compiler.compileModel(
                com.legend.testbackend.StorelessRuntime.with(UPSTREAM_FUNCTIONS, com.legend.database.Databases.PLATFORM));
        for (String[] query : List.of(
                new String[] {"|'xay'->t::after()", "substringAfter_String_1__String_1__String_1_"},
                new String[] {"|'xay'->t::outer()", "substringAfter_String_1__String_1__String_1_"},
                new String[] {"|['1', 'a']->t::digits()", "isDigit_String_1__Boolean_1_"})) {
            RuntimeException refused = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                    () -> com.legend.Compiler.query(ctx, query[0]).plan(com.legend.testbackend.StorelessRuntime.RUNTIME),
                    query[0]);
            java.util.List<String> chain = new java.util.ArrayList<>();
            for (Throwable c = refused; c != null; c = c.getCause()) {
                chain.add(c.getClass().getSimpleName() + ": " + c.getMessage());
            }
            assertTrue(chain.stream().anyMatch(m -> m.startsWith("NotImplementedException") && m.contains(query[1])),
                    query[0] + ": " + chain);
        }
    }

    @Test
    @DisplayName("an error in a lambda's body is the model's on every edition, beside an overload legend-engine has "
            + "and lite does not carry")
    void aLambdasErrorIsTheModelsBesideAnUndeclaredOverload() {
        // PR #407's fourth audit, its must-fix M4: every overload of from lite carries refused the call, the lambda's
        // body reading a property t::A lacks (or calling a function nothing defines); legend-engine's
        // from(FunctionDefinition, Mapping, PackageableRuntime), which lite does not carry, takes a written lambda, so
        // the lambda's own error was taken for lite's gap, and the functions compiled on every edition
        String model = """
                ###Pure
                Class t::A { name: String[1]; }
                function t::f(): Any[*] { {|t::A.all()->filter(a|$a.nope == 'x')}->from(t::M, t::RT) }
                function t::g(): Any[*] { {|t::A.all()->filter(a|$a.name->zzzUnknown())}->from(t::M, t::RT) }
                function t::ok(): Any[*] { {|t::A.all()->filter(a|$a.name == 'x')}->from(t::M, t::RT) }
                ###Mapping
                Mapping t::M ()
                ###Runtime
                Runtime t::RT
                {
                  mappings:
                  [
                    t::M
                  ];
                }
                """;
        for (Edition edition : EVERY) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(2, failures.size(), edition + ": " + failures);
            assertTrue(failures.stream().anyMatch(f -> f.contains("nope")), edition + ": " + failures);
            assertTrue(failures.stream().anyMatch(f -> f.contains("zzzUnknown")), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("a call lite does not carry yet ends the typing of its body: the body's later errors are met by the "
            + "first query that reaches it (register: upstream-function-gap-ends-typing)")
    void aGapEndsTheTypingOfItsBody() {
        // PR #407's fourth audit, S1: legend-engine refuses these (dayOfWeek of an Integer is a DayOfWeek, not a
        // String; a String plus a DayOfWeek); lite cannot type past a call it does not carry, so it compiles them on
        // every edition, and the first query that reaches the call is refused naming legend-engine's function.
        // Declaring the registry's functions by their signatures, their bodies withheld, removes the limit
        String model = """
                ###Pure
                Class t::A { n: Integer[1]; }
                function t::f(i: Integer[1]): String[1] { $i->dayOfWeek() }
                function t::g(i: Integer[1]): Any[1] { $i->dayOfWeek() + 'a' }
                function t::h(i: Integer[1]): Any[*] { let a = $i->dayOfWeek(); t::A.all()->filter(x|$x.nope == 1); }
                """;
        for (Edition edition : EVERY) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        // a later statement that does not read the call is hidden too (the sixth audit, S2: the row says so, and h
        // pins it): without the call before it, the same statement is the model's error on every edition
        String unhidden = model.replace("let a = $i->dayOfWeek(); ", "");
        for (Edition edition : EVERY) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(unhidden, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("nope"), edition + ": " + failures);
        }
    }

    /** Calls of overloads legend-engine registers beside ones lite carries, which lite does not carry yet: dayOfWeek
     *  and month of an Integer, isAfterDay of an optional date, and toJSON with its lambdas (PR #407's third audit, its
     *  must-fix A'). */
    private static final String BESIDE_DECLARED = """
            ###Pure
            Class t::A { n: Integer[1]; d: StrictDate[0..1]; }
            Class t::S { n: Integer[1]; }
            function t::dow(i: Integer[1]): Any[1] { $i->dayOfWeek() }
            function t::json(): String[1] { t::A.all()->toJSON([a:t::A[1]|$a.n]) }
            ###Mapping
            Mapping t::M
            (
              *t::A: Pure
              {
                ~src t::S
                n: $src.n
              }
              MappingTests
              [
                test1
                (
                  query: |t::A.all()->project([col(x|$x.n->dayOfWeek(), 'd'), col(x|$x.n->month(), 'm')]);
                  data: [ <Object, JSON, t::S, '{"n":1}'> ];
                  assert: '[]';
                ),
                test2
                (
                  query: |t::A.all()->filter(a|$a.d->isAfterDay(%2020-01-01))->project([col(x|$x.n, 'n')]);
                  data: [ <Object, JSON, t::S, '{"n":1}'> ];
                  assert: '[]';
                )
              ]
            )
            """;

    @Test
    @DisplayName("an overload legend-engine has beside one lite carries, which the arguments fit, is lite's gap: no "
            + "compile fails, and the query that reaches it is refused naming it")
    void anOverloadBesideOneLiteCarriesIsLitesGap() {
        // the overload lite carries refuses the arguments (dayOfWeek(Date[1]) an Integer, isAfterDay(Date[1], Date[1])
        // a date of [0..1]); legend-engine's that lite does not carry takes them: lite cannot type the call, and that
        // is its gap, not the model's error
        for (Edition edition : EVERY) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(BESIDE_DECLARED, edition),
                    edition.toString());
        }
        com.legend.compiler.element.ModelContext ctx = com.legend.Compiler.compileModel(
                com.legend.testbackend.StorelessRuntime.with(BESIDE_DECLARED, com.legend.database.Databases.PLATFORM));
        for (String[] query : List.of(new String[] {"|t::dow(3)", "dayOfWeek_Integer_1__DayOfWeek_1_"},
                new String[] {"|t::json()", "toJSON_T_MANY__LambdaFunction_MANY__String_1_"})) {
            RuntimeException refused = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                    () -> com.legend.Compiler.query(ctx, query[0]).plan(com.legend.testbackend.StorelessRuntime.RUNTIME),
                    query[0]);
            java.util.List<String> chain = new java.util.ArrayList<>();
            for (Throwable c = refused; c != null; c = c.getCause()) {
                chain.add(c.getClass().getSimpleName() + ": " + c.getMessage());
            }
            assertTrue(chain.stream().anyMatch(m -> m.startsWith("NotImplementedException") && m.contains(query[1])),
                    query[0] + ": " + chain);
        }
    }

    @Test
    @DisplayName("a call of a function lite does not carry whose arguments no overload of legend-engine's takes is the "
            + "model's error, on every edition")
    void argumentsNoUpstreamOverloadTakesAreTheModelsError() {
        // PR #407's third audit, its should-fix S2: the gap was taken by the name and the arity alone, so
        // substringAfter(String, Integer) compiled on legend-engine's edition, where legend-engine refuses it
        String model = """
                ###Pure
                function t::bad1(): String[1] { 'a'->substringAfter(1) }
                function t::bad2(): Boolean[1] { 'a'->equalIgnoreCase(1) }
                function t::bad3(i: Integer[1]): Any[1] { 'monday'->dayOfWeek() }
                """;
        for (Edition edition : EVERY) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(3, failures.size(), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("each program of a rule is judged on its own: a property mapping lite cannot type yet hides no error "
            + "of the next one, on every edition")
    void aGapInOnePropertyHidesNoOtherPropertysError() {
        // PR #407's fifth audit, its must-fix M1 (input P1): the M2M rule typed its properties in one loop and the
        // first refusal the check set aside, name's call of a function lite does not carry, ended the whole mapping's
        // check, so n's type error went unreported on every edition; legend-engine refuses it
        // (TestMappingCompilationFromGrammar at the pin: "'String' is not in the class hierarchy of 'Integer'")
        String model = """
                ###Pure
                Class t::A { name: String[1]; n: Integer[1]; }
                Class t::S { name: String[1]; }
                ###Mapping
                Mapping t::M
                (
                  *t::A: Pure
                  {
                    ~src t::S
                    name: $src.name->meta::pure::functions::string::substringAfter('a'),
                    n: $src.name
                  }
                )
                """;
        for (Edition edition : EVERY) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("'n'") && failures.get(0).contains("Integer"),
                    edition + ": " + failures);
        }
    }

    /** A mapping's two tests, the first's query {@code first} (written here as a projection, replaced), the second's
     *  reading a property t::A lacks. */
    private static String twoMappingTests(String first) {
        return """
                ###Pure
                Class t::A { name: String[1]; }
                Class t::S { name: String[1]; }
                ###Mapping
                Mapping t::M
                (
                  *t::A: Pure
                  {
                    ~src t::S
                    name: $src.name
                  }
                  MappingTests
                  [
                    test1
                    (
                      query: |t::A.all()->project([col(x|$x.name, 'first')]);
                      data: [ <Object, JSON, t::S, '{"name":"a"}'> ];
                      assert: '[]';
                    ),
                    test2
                    (
                      query: |t::A.all()->filter(x|$x.nope == 'a')->project([col(x|$x.name, 'n')]);
                      data: [ <Object, JSON, t::S, '{"name":"a"}'> ];
                      assert: '[]';
                    )
                  ]
                )
                """.replace("|t::A.all()->project([col(x|$x.name, 'first')])", first);
    }

    @Test
    @DisplayName("each of a mapping's tests is judged on its own: one the check sets aside hides no error of the next")
    void aMappingTestTheCheckSetsAsideHidesNoOther() {
        // PR #407's fifth audit, M1 (inputs MT1, MT5): the first test's query, lite's gap (a function it does not
        // carry) or a legacy TDS's column (raised at run on the upstream editions), ended the mapping's check, so the
        // second test's $x.nope went unreported
        String gap = twoMappingTests(
                "|t::A.all()->project([col(x|$x.name->meta::pure::functions::string::substringAfter('a'), 'n')])");
        for (Edition edition : EVERY) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(gap, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("nope"), edition + ": " + failures);
        }
        String atRun = twoMappingTests("|t::A.all()->project([col(x|$x.name, 'n')])->restrict(['zz'])");
        for (Edition edition : List.of(Edition.ENGINE, Edition.PURE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(atRun, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("nope"), edition + ": " + failures);
        }
        // lite's edition counts the legacy column, the first test's, and refuses the mapping with it
        List<String> lite = MappingCheckedAsPureTest.compileRoute(atRun, Edition.LITE);
        assertEquals(1, lite.size(), lite.toString());
        assertTrue(lite.get(0).contains("zz"), lite.toString());
    }

    @Test
    @DisplayName("the first query that reaches a function whose body lite cannot type yet is refused in the gap's own "
            + "words, never as a call left uninlined")
    void aBodysOwnGapIsTheQuerysRefusal() {
        // PR #407's fifth audit, S4: the inliner re-raises any gap of lite's met typing a callee's body, not the
        // registry's alone; until the fourth round the call stood, and the store resolver refused it as "uninlined"
        String model = """
                ###Pure
                function t::g(): Any[*] { #GQL{ query { a } }# }
                """;
        for (Edition edition : EVERY) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
        com.legend.compiler.element.ModelContext ctx = com.legend.Compiler.compileModel(
                com.legend.testbackend.StorelessRuntime.with(model, com.legend.database.Databases.PLATFORM));
        RuntimeException refused = org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> com.legend.Compiler.query(ctx, "|t::g()").plan(com.legend.testbackend.StorelessRuntime.RUNTIME));
        java.util.List<String> chain = new java.util.ArrayList<>();
        for (Throwable c = refused; c != null; c = c.getCause()) {
            chain.add(c.getClass().getSimpleName() + ": " + c.getMessage());
        }
        assertTrue(chain.stream().anyMatch(m -> m.startsWith("NotImplementedException")
                && m.contains("#GQL{...}# expression islands are not compilable")), chain.toString());
    }

    @Test
    @DisplayName("a service test's bytes are Byte[*], and the check compiles the service on every edition")
    void aServiceTestsBytesAreBytes() {
        // until the round's fix: the query typer refused the bytes as a gap, and the gap escaped the compile check
        for (Edition edition : EVERY) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(BYTES_PARAMETER, edition), edition.toString());
        }
    }

    @Test
    @DisplayName("a mapping test's legacy TDS column is raised at run on the upstream editions, at compile on lite's")
    void aMappingTestsLegacyColumnIsRaisedAtRunUpstream() {
        // the same expression in a function compiles on the upstream editions (LegacyTdsByEditionTest); a rule's
        // refusal passes the same gate as a function body's
        for (Edition edition : List.of(Edition.ENGINE, Edition.PURE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(MAPPING_TEST, edition), edition.toString());
        }
        List<String> lite = MappingCheckedAsPureTest.compileRoute(MAPPING_TEST, Edition.LITE);
        assertEquals(1, lite.size(), lite.toString());
        assertTrue(lite.get(0).contains("unknown column 'zz'"), lite.toString());
    }
}
