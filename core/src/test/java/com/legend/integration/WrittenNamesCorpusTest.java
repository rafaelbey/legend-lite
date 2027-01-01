// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.spec.BodyWriter;
import com.legend.compiler.spec.SpecCompiler;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WHAT LITE WRITES NAMES ONLY WHAT IS THERE, OVER THE STRESS CORPUS: every function the corpus's mappings and views are
 * written as compiles, so each table, column, class, property and function its writer named was found; but for the few
 * the corpus holds of what lite does not support, or of a model's mistake.
 */
class WrittenNamesCorpusTest {

    @Test
    void everyFunctionLiteWritesCompiles() throws Exception {
        ModelContext ctx = Compiler.buildModel(Compiler.parseSources(StressCorpus.sources(List.of())).model());
        SpecCompiler compiler = new SpecCompiler(ctx);
        Map<String, String> refused = new TreeMap<>();
        int written = 0;
        for (String fqn : ctx.functionFqns()) {
            for (TypedFunction function : ctx.findFunction(fqn)) {
                if (!(function.body().orElse(null) instanceof BodyWriter)) {
                    continue;
                }
                written++;
                try {
                    compiler.refusals(compiler.compile(function))
                            .forEach(refusal -> refused.put(fqn, refusal.atUse().getMessage()));
                } catch (RuntimeException e) {
                    refused.put(fqn, String.valueOf(e.getMessage()));
                }
            }
        }

        assertEquals(13, refused.size(), refused::toString);
        int functions = written;
        assertTrue(functions >= 2500, () -> "the corpus's functions lite writes: " + functions);
    }
}
