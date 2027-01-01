// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.Compiler;
import com.legend.error.LegendCompileException;
import com.legend.error.ModelException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The normalizer on demand, step 2's fidelity (docs/records/normalizer-on-demand-2026-12-16/STEP2.md, step 3): each
 * mapping shape where lite answered otherwise than legend-engine 4.145.0, run through the engine runner on
 * 2026-12-17, now answered as upstream answers it. A column mapped to a user-declared primitive (DeclaredCoercions)
 * is pinned on the integration path, queried and answered, by MappingFidelityIntegrationTest, the extension-test host
 * of its {@code Primitive} model (OwnDialectCensusTest), and where upstream's own model has it: legend-pure's
 * core_relational test model's {@code Interaction_ExtendedPrimitives}, whose class function the reference lane and the
 * manifest census type.
 */
class Step2FidelityTest {

    private static Compiler.BuiltModule module(String text) {
        return Compiler.buildModule(Compiler.parseSources(List.of(new Compiler.ModelSource("m.pure", text))).model());
    }

    @Test
    @DisplayName("an enumeration mapping of an enumeration nothing declares is refused, used or not")
    void enumerationMappingOfAnUndeclaredEnumeration() {
        // legend-engine 4.145.0 refuses it when it compiles the mapping: "Can't find enumeration 'w::NoSuchEnum'"
        String text = """
                Enum w::Kind { A, B }
                Class w::Person { name: String[1]; kind: w::Kind[0..1]; }
                ###Relational
                Database w::DB ( Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(100), KIND VARCHAR(10)) )
                ###Mapping
                Mapping w::M (
                  w::Kind : EnumerationMapping KM { A: 'a', B: 'b' }
                  w::NoSuchEnum : EnumerationMapping KM2 { A: 'a' }
                  *w::Person[p] : Relational { ~mainTable [w::DB] PERSON name: [w::DB] PERSON.NAME, kind: EnumerationMapping KM: [w::DB] PERSON.KIND }
                )
                """;
        ModelException strict = assertThrows(ModelException.class, () -> Compiler.compileModel(text));
        assertEquals(LegendCompileException.Phase.MODEL, strict.phase());
        assertTrue(strict.getMessage().contains("Can't find enumeration 'w::NoSuchEnum'"), strict.getMessage());
        String wall = module(text).walls().get("w::M");
        assertNotNull(wall, "the module build walls the mapping");
        assertTrue(wall.contains("Can't find enumeration 'w::NoSuchEnum'"), wall);
        // the model's enumeration, and the platform's, are found
        Compiler.compileModel(text.replace("  w::NoSuchEnum : EnumerationMapping KM2 { A: 'a' }\n", ""));
        Compiler.compileModel(text.replace("w::NoSuchEnum : EnumerationMapping KM2 { A: 'a' }",
                "meta::pure::functions::hash::HashType : EnumerationMapping KM2 { MD5: 'md5' }"));
    }
}
