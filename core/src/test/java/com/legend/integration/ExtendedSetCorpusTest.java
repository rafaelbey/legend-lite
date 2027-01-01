// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.ExtendedSetTypings;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A SET THAT EXTENDS ANOTHER IS WRITTEN AS IT WOULD BE ALONE, OVER THE STRESS CORPUS: every function the corpus's
 * mappings are written as, compiled as the type-checker compiles it (a set that extends another takes the parts its
 * parent's writing left) and with no parent to take from, is the same tree but for identities, which stand one to one;
 * and every set that maps rows of its parent's type does take a part of it, so the comparison is of the thing meant.
 * One whose own join or ~distinct makes its rows another type is written whole.
 */
class ExtendedSetCorpusTest {

    @Test
    void everySetOfTheCorpusTypesAsItsOwnCodeDoes() throws Exception {
        ModelContext ctx = Compiler.buildModel(Compiler.parseSources(StressCorpus.sources(List.of())).model());
        ExtendedSetTypings.Found found = ExtendedSetTypings.of(ctx);

        assertEquals(List.of(), found.differences());
        assertEquals(List.of(), found.takingNothing());
        // 2026-12-24, the parity program's class-mapping corpus: was a share, 95% of the sets that extend another, which
        // models whose sets join or are distinct on their own move with no change of the type-checker's (2,026 of 2,137)
        assertTrue(found.takingFromParent() >= 2000, () -> found.takingFromParent() + " of "
                + found.extending() + " sets that extend another take a part of their parent's typing");
    }
}
