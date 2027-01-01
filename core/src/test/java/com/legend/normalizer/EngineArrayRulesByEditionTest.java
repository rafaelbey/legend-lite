// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.edition.Edition;
import com.legend.error.CompileKind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE RULES OF AN ARRAY OPERATION ({@link EngineArrayRulesTest}) ON EACH EDITION'S COMPILE CHECK: the model's
 * errors, so legend-engine's, legend-pure's and lite's checks all hold them (legend-pure has no such grammar, and
 * a rule one upstream holds is held where it has the construct: the user, 2026-12-19); and a line the rules pass
 * compiles on each. An edge's test: the two upstream editions are installed with the edge.
 */
class EngineArrayRulesByEditionTest {

    private static final String OVER_A_VARCHAR =
            "array_size(array_filter([model::DB]T.NAME, " + EngineArrayRulesTest.HEADCOUNT + "))";
    private static final String OVER_A_DOCUMENT =
            "array_size(array_filter([model::DB]T.DOC, " + EngineArrayRulesTest.HEADCOUNT + "))";

    @Test
    @DisplayName("every edition's compile check refuses an array lambda over a VARCHAR column, in the one sentence")
    void everyEditionHoldsThem() {
        String sentence = CompileKind.ARRAY_LAMBDA_COLUMN_NOT_SEMISTRUCTURED.sentence(List.of("NAME"));
        for (Edition edition : List.of(Edition.ENGINE, Edition.PURE, Edition.LITE)) {
            List<String> failures =
                    MappingCheckedAsPureTest.compileRoute(EngineArrayRulesTest.mapping("", OVER_A_VARCHAR), edition);
            assertEquals(1, failures.size(), edition + ": " + failures);
            assertTrue(failures.get(0).contains(sentence), edition + ": " + failures);
        }
    }

    @Test
    @DisplayName("a line the rules pass compiles on every edition's check: lite writes no lambda yet, a gap its "
            + "check does not report and the first query that reads the set does (EngineArrayRulesTest)")
    void aLineTheRulesPassCompilesOnEveryEdition() {
        String model = EngineArrayRulesTest.mapping("", OVER_A_DOCUMENT);
        for (Edition edition : List.of(Edition.ENGINE, Edition.PURE, Edition.LITE)) {
            assertEquals(List.of(), MappingCheckedAsPureTest.compileRoute(model, edition), edition.toString());
        }
    }
}
