// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.builtin.EngineHandlers;
import com.legend.builtin.TdsLegacy;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.PureCollection;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The names lite holds with no declaration of them, read under a platform package that is not their own. */
class PlatformPathsTest {

    private static String read(String path) {
        var code = new PureCollection(List.of(Calls.exact(path, List.of())));
        return ((AppliedFunction) ((PureCollection) PlatformPaths.byLastName(code, declared -> false)).values().get(0))
                .function();
    }

    @Test
    @DisplayName("every legacy TDS function legend-engine registers is read by its last name, and its own path stays")
    void everyLegacyTdsFunction() {
        int registered = 0;
        for (TdsLegacy function : TdsLegacy.values()) {
            assertEquals(function.fqn(), read(function.fqn()));
            if (!EngineHandlers.idsOf(function.bare()).isEmpty()) {
                registered++;
                String elsewhere = "meta::pure::functions::string::" + function.bare();
                assertEquals(Calls.renamed(Calls.exact(elsewhere, List.of()), function.bare(), List.of()).function(),
                        read(elsewhere));
            }
        }
        assertTrue(registered > 10, "legend-engine registers " + registered);
    }

    @Test
    @DisplayName("a name lite does not have stays the path it was written as")
    void aNameLiteLacks() {
        assertEquals("meta::pure::functions::string::nosuch", read("meta::pure::functions::string::nosuch"));
    }
}
