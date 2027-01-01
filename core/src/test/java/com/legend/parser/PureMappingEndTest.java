// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.Compiler;
import com.legend.model.ClassMapping;
import com.legend.model.LegacyMappingDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Where a Pure class mapping ends. In legend-pure, whose files the platform's grammar reads, a line with no comma after
 * it is the last, and what follows it is read by nothing; legend-engine's grammar, and lite's own, refuse it.
 */
class PureMappingEndTest {

    private static final String MODEL = """
            ###Pure
            Class m::S { x: String[1]; }
            Class m::T { a: String[1]; b: String[0..1]; }
            ###Mapping
            Mapping m::M ( *m::T: Pure { ~src m::S %s } )
            """;

    @ParameterizedTest
    @ValueSource(strings = {
            "a: $src.x;",
            "a: $src.x->toUpper() b: []",
            "a: $src.x; b: $src.x->map(x|{y: String[1]|$y}->eval($x))"})
    void legendPureReadsTheLinesUpToTheFirstWithNoComma(String lines) {
        assertEquals(List.of("a"), properties(lines));
    }

    @Test
    void linesWithACommaBetweenAreAllRead() {
        assertEquals(List.of("a", "b"), properties("a: $src.x, b: $src.x->map(x: String[1]|$x)"));
    }

    @ParameterizedTest
    @EnumSource(value = GrammarLevel.class, names = "LEGEND_PLATFORM", mode = EnumSource.Mode.EXCLUDE)
    void theOtherGrammarsRefuseIt(GrammarLevel level) {
        assertTrue(errors("a: $src.x;", level).get(0).contains("';' is not a mapping separator"));
        assertTrue(errors("a: $src.x b: []", level).get(0).contains("trailing tokens"));
    }

    private static List<String> errors(String lines, GrammarLevel level) {
        List<String> errors = new ArrayList<>();
        Compiler.parseSources(List.of(new Compiler.ModelSource("m.pure", MODEL.formatted(lines))),
                (name, error) -> errors.add(error), level);
        return errors;
    }

    private static List<String> properties(String lines) {
        LegacyMappingDefinition mapping = Compiler.parseSources(
                List.of(new Compiler.ModelSource("m.pure", MODEL.formatted(lines))),
                (name, error) -> {
                    throw new AssertionError(error);
                }, GrammarLevel.LEGEND_PLATFORM).model().elements().stream()
                .filter(LegacyMappingDefinition.class::isInstance).map(LegacyMappingDefinition.class::cast)
                .findFirst().orElseThrow();
        ClassMapping.Pure pure = (ClassMapping.Pure) mapping.classMappings().get(0);
        return pure.propertyBindings().stream().map(ClassMapping.Pure.PropertyBinding::propertyName).toList();
    }
}
