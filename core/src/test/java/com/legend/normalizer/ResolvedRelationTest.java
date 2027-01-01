// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.edition.Edition;
import com.legend.error.ModelException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A Relation set is resolved once, where its mapping's record is written ({@link ResolvedRelation}), and its
 * function is written from that. What only the writing read of the model is found at load and raised where it is
 * read: the load step raises nothing it did not raise before.
 */
class ResolvedRelationTest {

    private static final String MODEL = """
            ###Pure
            Enum p::Kind { A, B }
            Class p::Body { ref: String[0..1]; qty: Integer[0..1]; }
            Class p::Firm { id: Integer[1]; name: String[0..1]; body: p::Body[0..1]; }
            function p::firms(): meta::pure::metamodel::relation::Relation<Any>[1] { #>{p::DB.FIRM}# }

            ###ExternalFormat
            Binding p::Json { contentType: 'application/json'; modelIncludes: [ p ]; }

            ###Relational
            Database p::DB ( Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), DOC SEMISTRUCTURED) )

            ###Mapping
            Mapping p::M
            (
              p::Kind: EnumerationMapping KM { A: ['a'], B: ['b'] }
              *p::Firm: Relation
              {
                ~func p::firms():Relation<Any>[1]
                id: ID,
                name: NAME,
                body: Binding p::Json: DOC
              }
            )
            """;

    /** {@link #MODEL} with {@code written} in place of {@code text}, which it holds once. */
    private static String with(String model, String text, String written) {
        assertEquals(model.indexOf(text), model.lastIndexOf(text), text);
        assertTrue(model.contains(text), text);
        return model.replace(text, written);
    }

    @Test
    @DisplayName("a set whose lines are resolved at load compiles, its function written from them")
    void aRelationSetCompiles() {
        assertDoesNotThrow(() -> com.legend.Compiler.compileModel(MODEL));
        assertEquals(List.of(), com.legend.Compiler.compileFailures(MODEL, Edition.LITE));
    }

    @Test
    @DisplayName("a class above a broken one is the model's error at the class, never the mapping's at load")
    void aBrokenClassAboveALineIsNotRaisedAtLoad() {
        // the set's class and its document's class each extend a class the model lacks. Finding what is read
        // through the Binding walks the set's class; the first error is still the first class's own
        String model = with(with(MODEL, "p::Firm {", "p::Firm extends p::MissingOfFirm {"),
                "p::Body {", "p::Body extends p::MissingOfBody {");
        ModelException first = assertThrows(ModelException.class, () -> com.legend.Compiler.compileModel(model));
        assertTrue(String.valueOf(first.getMessage()).contains("'p::MissingOfBody'"), first.getMessage());
    }

    @Test
    @DisplayName("a line read through a Binding is refused an enumeration mapping the mapping lacks, as any line is")
    void aBoundLinesUnknownEnumerationMappingIsRefusedAtLoad() {
        for (String line : List.of("body: EnumerationMapping NOPE: Binding p::Json: DOC", "body: EnumerationMapping NOPE: DOC")) {
            String model = with(MODEL, "body: Binding p::Json: DOC", line);
            String refusal = "enum-mapped property 'body' references unknown enum mapping 'NOPE'; mapping=p::M";
            ModelException strict = assertThrows(ModelException.class, () -> com.legend.Compiler.compileModel(model), line);
            assertTrue(String.valueOf(strict.getMessage()).endsWith(refusal), strict.getMessage());
            assertEquals(List.of(strict.getMessage()), com.legend.Compiler.compileFailures(model, Edition.LITE).stream()
                    .map(RuntimeException::getMessage).toList(), line);
        }
    }
}
