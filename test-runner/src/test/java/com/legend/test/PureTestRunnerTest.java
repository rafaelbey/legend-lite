// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.test;

import com.legend.database.Databases;
import com.legend.testbackend.TestBackends;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * THE PROOF that the test runner is product surface (upstream boundary batch
 * 7a): a five-line model with two {@code <<test.Test>>} functions and one
 * {@code <<test.BeforePackage>>} setup, discovered and run through the runner
 * against an in-memory DuckDB — no engine checkout, no corpus, no harness.
 * One pass, one fail with the failed assert named, one excluded-by-mark test
 * reported and not run.
 */
class PureTestRunnerTest {

    private static final String MODEL = """
            function <<test.BeforePackage>> t::setUp(): Boolean[1]
            {
              true;
            }
            function <<test.Test>> t::passes(): Boolean[1]
            {
              assertEquals(2, 1 + 1);
            }
            function <<test.Test>> t::fails(): Boolean[1]
            {
              assertEquals(3, 1 + 1);
            }
            function <<test.Test, test.ToFix>> t::later(): Boolean[1]
            {
              assertEquals(1, 1);
            }
            """;

    @Test
    @DisplayName("a user's model: discovered, ordered, run — one pass, one named failure, one mark reported")
    void discoversAndRunsAUsersTests() throws Exception {
        Compiler.ParsedModule parsed = Compiler.parseSources(
                List.of(new Compiler.ModelSource("t.pure", MODEL), new Compiler.ModelSource("storeless.pure",
                        com.legend.testbackend.StorelessRuntime.declaration(Databases.PLATFORM))));
        ModelContext ctx = Compiler.buildModule(parsed.model()).context();
        PureTests.Discovery found = PureTests.discover(parsed.model(), Set.of());
        assertEquals(List.of("t::fails", "t::later", "t::passes"),
                found.tests().stream().map(PureTests.TestCase::fqn).toList());
        assertEquals(List.of("t::fails", "t::passes"),
                found.runnable().stream().map(PureTests.TestCase::fqn).toList(),
                "ToFix is REPORTED, and the caller (here: the runnable view) skips it");
        assertEquals(Map.of("t", List.of("t::setUp")), found.setupsByPackage());
        try (PureTestRunner runner = new PureTestRunner(ctx, com.legend.testbackend.StorelessRuntime.RUNTIME,
                TestBackends.platform()::openSession,
                List.of(), found.setupsByPackage(), TestObserver.NONE)) {
            PureTestRunner.Result fails = runner.run(found.runnable().get(0));
            PureTestRunner.Result passes = runner.run(found.runnable().get(1));
            assertEquals(PureTestRunner.Status.PASS, passes.status(), passes.reason());
            assertEquals(1, passes.verdictCount());
            assertEquals(PureTestRunner.Status.FAIL, fails.status());
            // the platform raises the assert's own failure (expected/actual, whole,
            // on one line); that IS the reason — never truncated, never re-derived
            assertEquals("AssertFailed: expected: 3, actual: 2", fails.reason(),
                    "the failed assert's own message is the reason: " + fails.reason());
            assertEquals(Set.of("t::setUp"), runner.inertSetups(),
                    "a setup with no statement effects is derived inert and never runs");
        }
    }

    @Test
    @DisplayName("a test's body reads a name from its file's imports before its own package, as any function's does")
    void anImportedNameComesBeforeTheTestsOwnPackage() {
        Compiler.ParsedModule parsed = Compiler.parseSources(List.of(new Compiler.ModelSource("t.pure", """
                ###Pure
                import a::imported::*;
                Class a::imported::Shape { imported: String[1]; }
                Class a::tests::Shape { own: String[1]; }
                Class a::tests::Alone { own: String[1]; }
                function <<test.Test>> a::tests::imported(): Boolean[1]
                {
                  assertEquals('i', ^Shape(imported = 'i').imported);
                }
                function <<test.Test>> a::tests::own(): Boolean[1]
                {
                  assertEquals('o', ^Alone(own = 'o').own);
                }
                """), new Compiler.ModelSource("storeless.pure",
                        com.legend.testbackend.StorelessRuntime.declaration(Databases.PLATFORM))));
        ModelContext ctx = Compiler.buildModule(parsed.model()).context();
        PureTests.Discovery found = PureTests.discover(parsed.model(), Set.of());
        try (PureTestRunner runner = new PureTestRunner(ctx, com.legend.testbackend.StorelessRuntime.RUNTIME,
                TestBackends.platform()::openSession, List.of(), found.setupsByPackage(), TestObserver.NONE)) {
            for (PureTests.TestCase t : found.runnable()) {
                PureTestRunner.Result r = runner.run(t);
                assertEquals(PureTestRunner.Status.PASS, r.status(), t.fqn() + ": " + r.reason());
            }
        }
    }

    @Test
    @DisplayName("a test function that does not compile fails alone, and the tests beside it run")
    void aTestThatDoesNotCompileFailsAlone() {
        Compiler.ParsedModule parsed = Compiler.parseSources(List.of(new Compiler.ModelSource("t.pure", """
                ###Pure
                import a::one::*;
                import a::two::*;
                Class a::one::S { x: String[1]; }
                Class a::two::S { x: String[1]; }
                function <<test.Test>> a::tests::ambiguous(): Boolean[1]
                {
                  assertEquals('i', ^S(x = 'i').x);
                }
                function <<test.Test>> a::tests::healthy(): Boolean[1]
                {
                  assertEquals(2, 1 + 1);
                }
                function <<test.Test>> a::tests::missing(): a::Missing[1]
                {
                  assertEquals(2, 1 + 1);
                }
                function <<test.Test, nowhere.Marked>> a::tests::marked(): Boolean[1]
                {
                  assertEquals(2, 1 + 1);
                }
                function <<test.Test, nowhere.Marked>> a::tests::markedAndMissing(): a::Missing[1]
                {
                  assertEquals(2, 1 + 1);
                }
                function <<test.Test, nowhere.Marked>> a::tests::markedAndAmbiguous(): Boolean[1]
                {
                  assertEquals('i', ^S(x = 'i').x);
                }
                function <<test.Test>> a::tests::two(x: Integer[1]): Boolean[1]
                {
                  assertEquals('i', 'i');
                }
                function <<test.Test>> a::tests::two(x: String[1]): Boolean[1]
                {
                  assertEquals('i', 'j');
                }
                """), new Compiler.ModelSource("storeless.pure",
                        com.legend.testbackend.StorelessRuntime.declaration(Databases.PLATFORM))));
        Compiler.BuiltModule built = Compiler.buildModule(parsed.model());
        PureTests.Discovery found = PureTests.discover(parsed.model(), Set.of());
        Map<String, String> answers = new java.util.LinkedHashMap<>();
        try (PureTestRunner runner = new PureTestRunner(built.context(),
                com.legend.testbackend.StorelessRuntime.RUNTIME, TestBackends.platform()::openSession, List.of(),
                found.setupsByPackage(), TestObserver.NONE, com.legend.testdoor.ExecuteOptions.NONE,
                built.walls())) {
            for (PureTests.TestCase t : found.runnable()) {
                PureTestRunner.Result r = runner.run(t);
                answers.put(com.legend.model.ParsedModel.keyOf(t.fn()), r.status() + " " + r.reason());
            }
        }

        String ambiguous = "FAIL resolve: ambiguous reference 'S' — matches via imports: [a::one::S, a::two::S]. Use"
                + " a fully qualified name. (taking it from the model: Unknown type: 'Boolean' is not a known"
                + " primitive, class, or enum)";
        String missing = "Unknown type: 'a::Missing' is not a known primitive, class, or enum";
        assertEquals(ambiguous, answers.get("a::tests::ambiguous__Boolean_1_"));
        assertEquals("FAIL resolve: " + missing, answers.get("a::tests::missing__Missing_1_"));
        assertEquals("PASS 1 verdict(s)", answers.get("a::tests::healthy__Boolean_1_"));
        // a stereotype of a profile the model does not hold is a remark of the build's, and the test runs
        assertEquals("Can't find the profile 'nowhere'", built.walls().get("a::tests::marked__Boolean_1_"));
        assertEquals("PASS 1 verdict(s)", answers.get("a::tests::marked__Boolean_1_"));
        // with such a remark on a function that does not compile, the failure says both
        assertEquals("FAIL resolve: Can't find the profile 'nowhere' (taking it from the model: " + missing + ")",
                answers.get("a::tests::markedAndMissing__Missing_1_"));
        assertEquals(ambiguous, answers.get("a::tests::markedAndAmbiguous__Boolean_1_"));
        // two functions of one name and as many parameters: each runs its own body
        assertEquals("PASS 1 verdict(s)", answers.get("a::tests::two_Integer_1__Boolean_1_"));
        assertEquals("FAIL AssertFailed: expected: \"i\", actual: \"j\"",
                answers.get("a::tests::two_String_1__Boolean_1_"));
        assertEquals(8, answers.size(), answers.toString());

        // a caller that hands the runner no build's refusals still gets a failure of that test alone
        try (PureTestRunner runner = new PureTestRunner(built.context(),
                com.legend.testbackend.StorelessRuntime.RUNTIME, TestBackends.platform()::openSession, List.of(),
                found.setupsByPackage(), TestObserver.NONE)) {
            for (PureTests.TestCase t : found.runnable()) {
                PureTestRunner.Result r = runner.run(t);
                assertEquals(answers.get(com.legend.model.ParsedModel.keyOf(t.fn())).startsWith("PASS"),
                        r.status() == PureTestRunner.Status.PASS, t.fqn() + ": " + r.reason());
            }
        }
    }

    /** A setup's fixture program is written through the parser (piece 2(b), decision 4): a name that needs quoting still
     *  parses, to the one call it names. */
    @Test
    @DisplayName("a setup's name that needs quoting is spelled so the parser reads it back")
    void aSetupNameThatNeedsQuotingStillParses() {
        assertEquals("meta::x::setUp", PureTestRunner.spelled("meta::x::setUp"));
        for (String fqn : List.of("meta::x::setUp", "meta::'my pkg'::set Up", "meta::x::it's")) {
            com.legend.protocol.spec.LambdaFunction fixture = (com.legend.protocol.spec.LambdaFunction)
                    Compiler.parseQuery("{|" + PureTestRunner.spelled(fqn) + "(); true;}");
            assertEquals(2, fixture.body().size(), fqn);
            com.legend.protocol.spec.AppliedFunction call = (com.legend.protocol.spec.AppliedFunction)
                    fixture.body().get(0);
            assertEquals(fqn.replace("'", "").equals(fqn) ? fqn : call.function(), call.function(), fqn);
            assertTrue(call.function().endsWith(fqn.substring(fqn.lastIndexOf("::") + 2)), fqn + " -> " + call.function());
        }
    }
}
