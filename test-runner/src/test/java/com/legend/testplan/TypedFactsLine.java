// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testplan;

/**
 * THE TYPED ORACLE'S FACTS LINE, THE TEST RUNNER'S (the Rust port; the owner's ruling 52, 2026-12-02): a query's
 * {@link ProgramFacts}, which main's step 9 moved from the planner into the test runner ({@code c013ece326},
 * {@code e94ded659f}; merged into the port at {@code f9d7c7c530}), for the {@code K} line of the core's
 * {@code frontoracle.TypedAnswers} (rust/oracles/typed). A core test reaches no test machinery
 * ({@code //tools/deps:core_tests_reach_no_test_machinery_test}), so TypedAnswers asks this class by name, on a
 * classpath that holds this target's jar ({@code //test-runner:typed_facts_line}); the facts stay frozen and compared.
 */
public final class TypedFactsLine {

    private TypedFactsLine() {
    }

    /** The facts of {@code body}, a query's statements as {@code specs} typed them: {@link ProgramFacts#of}. */
    public static ProgramFacts of(java.util.List<com.legend.compiler.spec.typed.TypedSpec> body,
            com.legend.compiler.spec.SpecCompiler specs) {
        return ProgramFacts.of(body, specs);
    }
}
