package com.legend.compiler.spec;

import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import com.legend.model.LegacyMappingDefinition;
import com.legend.protocol.Protocol;

/**
 * A mapping's tests' queries, as legend-engine builds them (MappingCompilerExtension's third pass at the pin: each
 * legacy test's query, each test suite's function), typed by the type-checker's compile check
 * ({@link SpecCompiler#checkEveryBody}); the tests' other rules are the model's ({@code ModelIntegrity}). legend-pure
 * has no mapping test, so every edition holds them.
 */
final class MappingTestChecks {

    private MappingTestChecks() {
    }

    /** Refuse {@code md} where one of its tests' queries does not type, each query judged on its own
     *  ({@link SpecCompiler#program}: one the check sets aside hides no other). */
    static void check(LegacyMappingDefinition md, SpecCompiler specs) {
        for (Protocol.PLegacyMappingTest legacy : md.tests().legacy()) {
            specs.program(() -> query(md, legacy.query(), specs));
        }
        for (Protocol.PMappingTestSuite suite : md.tests().suites()) {
            specs.program(() -> query(md, suite.func(), specs));
        }
    }

    /** One test's query, typed: its refusal {@code md}'s. */
    private static void query(LegacyMappingDefinition md, com.legend.protocol.spec.ValueSpecification query,
            SpecCompiler specs) {
        try {
            specs.typeWritten(md.qualifiedName(), query, java.util.Map.of());
        } catch (LegendCompileException e) {
            throw e.element() != null ? e : ModelException.attributed(e, md.qualifiedName());
        }
    }
}
