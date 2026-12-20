// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compat;

import com.legend.TypedQuery;
import com.legend.compiler.spec.edition.Edition;
import com.legend.edge.EngineComparisons;
import com.legend.edge.PureComparisons;
import com.legend.testplan.TypedFactsLine;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * THE TYPER'S DIFFERENTIAL AT THE DOORS' EDITIONS, ITS ENTRY (the owner's ruling 55, 2026-12-09; the typer slice's stage
 * 1d, 1b): the test runner's typed run ({@code testplan.TypedFactsLine}, the core's {@code TypedAnswers} with the K
 * line's facts writer) handed the doors' admits, so every ask it asks at lite's edition is asked again at
 * legend-engine's and legend-pure's, each query admitted as its door admits it: {@link EngineComparisons#asTheDatabases}
 * (pure/v1 and legend-engine's runners) and {@link PureComparisons#asPures} (PCT's channel A through
 * {@code HarnessDoor}). The admits are the compatibility edge's, and the edition rows come with it as a service: this
 * package depends on the edge, the test runner does not (the coordinator's direction of 2026-12-09), so the entry is
 * here and hands them in, as the test runner's entry hands in the facts writer.
 * <pre>
 *   java ... com.legend.compat.TypedEditionsLine answers OUT QUESTIONS.jsonl HITS.tsv [CASES.jsonl ...] [options]
 * </pre>
 * The arguments are TypedAnswers' (its header); beside {@code OUT.models.tsv} and {@code OUT.queries.tsv}, lite's
 * answers as the test runner's entry writes them, it writes {@code OUT.models.editions.tsv} and
 * {@code OUT.queries.editions.tsv}, each ask's line once per edition, ENGINE then PURE
 * ({@code rust/oracles/typed/models.editions.tsv.zst}, {@code queries.editions.tsv.zst}).
 */
public final class TypedEditionsLine {

    private TypedEditionsLine() {
    }

    /** The doors' admits, in the order the run asks the editions: legend-engine's, then legend-pure's. */
    public static Map<Edition, UnaryOperator<TypedQuery>> admits() {
        Map<Edition, UnaryOperator<TypedQuery>> admits = new LinkedHashMap<>();
        admits.put(Edition.ENGINE, EngineComparisons::asTheDatabases);
        admits.put(Edition.PURE, PureComparisons::asPures);
        return Collections.unmodifiableMap(admits);
    }

    public static void main(String[] args) throws Exception {
        String mode = args.length == 0 ? "" : args[0];
        if (!mode.equals("answers")) {
            throw new IllegalArgumentException("the mode is answers (the schema is the test runner's entry's), not '"
                    + mode + "'");
        }
        TypedFactsLine.answers(Arrays.copyOfRange(args, 1, args.length), admits());
    }
}
