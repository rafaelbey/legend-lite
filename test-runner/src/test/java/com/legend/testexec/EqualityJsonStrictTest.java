// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testexec;


import com.legend.sql.Json;
import com.legend.testexecutionplan.JsonOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNotNull;

/** {@code assertJsonStringsEqual}: an object never equals a one-element array holding it (json-simple's equals,
 *  CompiledSupport.jsonStringEquals; the user's ruling, 2026-11-03: the host's {@code [x] ≡ x} root unwrap is
 *  deleted) -- under the ordered compare and under an unsorted chain's root multiset alike
 *  ({@link EqualityJsonOrderTest}). */
class EqualityJsonStrictTest {

    private static final String B = "{\"legalName\":\"Firm B\",\"employees\":[{\"lastName\":\"Bala\"},{\"lastName\":\"Raman\"}]}";

    @Test
    @DisplayName("an object never equals a one-element array holding it")
    void anObjectIsNoArray() {
        JsonOrder anyRoot = JsonOrder.of(true, List.of());
        assertNotNull(Equality.pureJson(Json.parse(B), Json.parse("[" + B + "]"), JsonOrder.WRITTEN));
        assertNotNull(Equality.pureJson(Json.parse(B), Json.parse("[" + B + "]"), anyRoot));
        assertNotNull(Equality.pureJson(Json.parse("[" + B + "]"), Json.parse(B), anyRoot));
    }
}
