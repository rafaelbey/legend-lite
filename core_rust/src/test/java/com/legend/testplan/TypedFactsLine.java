// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testplan;

import com.legend.frontoracle.TypedAnswers;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * THE TYPED ORACLE'S RUN, THE TEST RUNNER'S ENTRY (the Rust port; the owner's ruling 52, 2026-12-02): the core's
 * {@code frontoracle.TypedAnswers} (rust/oracles/typed) run with its {@code K} line's facts writer,
 * {@link ProgramFacts#of}, and its record's class handed in -- {@link ProgramFacts}, which main's step 9 moved from the
 * planner into the test runner ({@code c013ece326}, {@code e94ded659f}; merged into the port at {@code f9d7c7c530}).
 * A core test reaches no test machinery ({@code //tools/deps:core_tests_reach_no_test_machinery_test}), so the
 * dependency points the other way: this target ({@code //test-runner:typed_facts_line}) depends on the core's test
 * library, and the build graph sees it (the coordinator's direction of 2026-12-02; TypedAnswers asked this class by
 * name until then). The facts stay frozen and compared.
 * <pre>
 *   java ... com.legend.testplan.TypedFactsLine answers OUT QUESTIONS.jsonl HITS.tsv [CASES.jsonl ...] [options]
 *   java ... com.legend.testplan.TypedFactsLine schema OUT
 * </pre>
 * {@code answers}: TypedAnswers' run, its arguments as its header gives them; {@code schema}: the canonical text's
 * schema (FrontCodegen's typed mode, rust/oracles/typed/schema.txt) with the K line's record. The run that asks every
 * ask again at legend-engine's and legend-pure's editions (the owner's ruling 55, 2026-12-09) is compatibility's
 * {@code compat.TypedEditionsLine}: the doors' admits are the compatibility edge's, which the test runner does not
 * reach, so that entry hands them to {@link #answers} as this one hands TypedAnswers the facts writer.
 */
public final class TypedFactsLine {

    private TypedFactsLine() {
    }

    /** TypedAnswers' run with the K line's facts writer and every ask asked again in each edition of {@code admits},
     *  as its door admits a query (compatibility's {@code compat.TypedEditionsLine} hands the doors' admits). */
    public static void answers(String[] args,
            Map<com.legend.compiler.spec.edition.Edition, UnaryOperator<com.legend.TypedQuery>> admits)
            throws Exception {
        TypedAnswers.answer(args, ProgramFacts::of, ProgramFacts.class, admits);
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "" : args[0];
        switch (mode) {
            case "answers" -> TypedAnswers.answer(Arrays.copyOfRange(args, 1, args.length), ProgramFacts::of,
                    ProgramFacts.class);
            case "schema" -> {
                if (args.length != 2) {
                    throw new IllegalArgumentException("schema OUT, not " + Arrays.toString(args));
                }
                Files.writeString(Path.of(args[1]), TypedAnswers.schema(ProgramFacts.class), StandardCharsets.UTF_8);
            }
            default -> throw new IllegalArgumentException("a mode is answers or schema, not '" + mode + "'");
        }
    }
}
