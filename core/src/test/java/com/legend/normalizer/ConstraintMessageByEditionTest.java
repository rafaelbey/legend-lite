// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.SpecCompiler;
import com.legend.compiler.spec.edition.Edition;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A CONSTRAINT'S MESSAGE BY EDITION (register {@code constraint-message-by-edition}; the principle,
 * {@code docs/decisions/check-what-is-asked.md}). A message that does not compile is legend-pure's compile error alone:
 * legend-engine compiles the model with a warning and keeps no message for the constraint
 * ({@code HelperModelBuilder.processConstraints}). So lite's and legend-pure's editions refuse it at compile, and
 * legend-engine's compiles the model and refuses the first query that evaluates the constraint, with the message's
 * error. The constraint's function is checked on every edition, as both upstreams check it. An edge's test: the two
 * upstream editions are installed with the edge.
 */
class ConstraintMessageByEditionTest {

    /** legend-engine's testFunctionWithExpressionInParameter: a message adding Integers and a String. */
    private static final String PLUS_OF_ANY = """
            Class test::A
            [
              constraint1
              (    ~externalId: 'ext ID'
                ~function: greaterThanEqual($this.start, $this.end-1000)
                ~enforcementLevel: Warn
                ~message: $this.start + ' should be greater or equal ' + $this.end
              )
            ]
            {
              start: Integer[1];
              end: Integer[1];
            }
            """;

    /** legend-engine's testComplexConstraint: a message adding a property of two values to a String. */
    private static final String TWO_VALUES = """
            Class test::A
            [
              constraint1
              (    ~externalId: 'ext ID'
                ~function: if($this.ok == 'ok', |true, |false)
                ~enforcementLevel: Warn
                ~message: $this.ok + ' is not ok'
              )
            ]
            {
              ok: Integer[1..2];
            }
            """;

    /** A constraint whose function reads a property the class has not: both upstreams' compile error. */
    private static final String FUNCTION_WRONG = """
            Class test::A
            [
              constraint1
              (    ~function: $this.nope > 1
                ~message: 'too small'
              )
            ]
            {
              start: Integer[1];
            }
            """;

    private static final String MESSAGE = "test::A$constraintMsg$constraint1";

    @Test
    @DisplayName("a message that does not compile is refused on lite's and legend-pure's editions, not legend-engine's")
    void aMessageThatDoesNotCompileIsLegendPuresError() {
        for (String model : List.of(PLUS_OF_ANY, TWO_VALUES)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE), model);
            for (Edition edition : List.of(Edition.LITE, Edition.PURE)) {
                List<String> failures = MappingCheckedAsPureTest.compileRoute(model, edition);
                assertTrue(failures.stream().anyMatch(f -> f.contains("in function '" + MESSAGE + "'")),
                        edition + ": " + failures);
            }
        }
    }

    @Test
    @DisplayName("on legend-engine's edition the query that evaluates the constraint meets the message's error")
    void theQueryThatEvaluatesTheConstraintIsRefused() {
        for (String model : List.of(PLUS_OF_ANY, TWO_VALUES)) {
            ModelContext ctx = com.legend.Compiler.compileModel(model);
            // what a checked graph fetch compiles for the constraint's message (resolver.ClassSources)
            RuntimeException refused = assertThrows(RuntimeException.class,
                    () -> new SpecCompiler(ctx, Edition.ENGINE).compile(ctx.findFunction(MESSAGE).get(0)));
            assertTrue(String.valueOf(refused.getMessage()).contains(MESSAGE), refused.getMessage());
        }
    }

    @Test
    @DisplayName("a constraint's function is checked on every edition")
    void aConstraintsFunctionIsCheckedOnEveryEdition() {
        for (Edition edition : List.of(Edition.LITE, Edition.PURE, Edition.ENGINE)) {
            List<String> failures = MappingCheckedAsPureTest.compileRoute(FUNCTION_WRONG, edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains("nope"), edition + ": " + failures);
        }
    }
    @Test
    @DisplayName("a query evaluates the constraint only in a checked graph fetch: that one is refused, the others answer")
    void onlyTheQueryThatEvaluatesTheConstraintIsRefused() {
        // PR #407's first audit, S1: the query the register row names, planned (a relational class over DuckDB)
        String model = MappingCheckedAsPureTest.MODEL.replace("Class w::Person {", """
                Class w::Person
                [
                  c1
                  (
                    ~function: $this.name->isNotEmpty()
                    ~message: $this.name + ' is ' + $this.age
                  )
                ]
                {""");
        assertTrue(model.contains("~message: $this.name"), "the model holds the constraint");
        assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, Edition.ENGINE));
        com.legend.compiler.element.PureModelContext ctx =
                (com.legend.compiler.element.PureModelContext) com.legend.Compiler.compileModel(model);
        String tree = "#{w::Person{name}}#";
        RuntimeException refused = assertThrows(RuntimeException.class, () -> com.legend.Compiler.query(ctx,
                "|w::Person.all()->graphFetchChecked(" + tree + ")->serialize(" + tree + ")->from(w::M, w::RT)")
                .plan("w::RT"));
        assertTrue(String.valueOf(refused.getMessage()).contains("w::Person$constraintMsg$c1"), refused.getMessage());
        for (String answers : List.of("|w::Person.all()->project(~[name: p|$p.name])->from(w::M, w::RT)",
                "|w::Person.all()->graphFetch(" + tree + ")->serialize(" + tree + ")->from(w::M, w::RT)")) {
            com.legend.Compiler.query(ctx, answers).plan("w::RT");
        }
    }
}
