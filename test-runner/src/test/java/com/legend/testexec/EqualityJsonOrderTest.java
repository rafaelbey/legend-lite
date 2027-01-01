// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.testexec;


import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.sql.Json;
import com.legend.testexecutionplan.JsonOrder;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

/** Two documents compared where some arrays have no order of their own: those in any order, every other as written. */
class EqualityJsonOrderTest {

    private static final String B = "{\"legalName\":\"Firm B\",\"employees\":[{\"lastName\":\"Bala\"},{\"lastName\":\"Raman\"}]}";
    private static final String X = "{\"legalName\":\"Firm X\",\"employees\":[{\"lastName\":\"Scott\"},{\"lastName\":\"Anand\"}]}";
    private static final String X_SWAPPED = "{\"legalName\":\"Firm X\",\"employees\":[{\"lastName\":\"Anand\"},{\"lastName\":\"Scott\"}]}";
    private static final String A = "{\"legalName\":\"Firm A\",\"employees\":[{\"lastName\":\"Roberts\"}]}";

    private static final JsonOrder ROOT = JsonOrder.of(true, List.of());
    private static final JsonOrder EMPLOYEES = JsonOrder.of(false, List.of(List.of("employees")));
    private static final JsonOrder BOTH = JsonOrder.of(true, List.of(List.of("employees")));

    private static @com.legend.base.Nullable String diff(String expected, String actual, JsonOrder order) {
        return Equality.pureJson(Json.parse(expected), Json.parse(actual), order);
    }

    @Test
    @DisplayName("root arrays with the same elements in another order are equal where the root has none")
    void rootOrder() {
        String expected = "[" + B + "," + X + "," + A + "]";
        String actual = "[" + X + "," + A + "," + B + "]";
        assertEquals("$[0].legalName expected Firm B, got Firm X", diff(expected, actual, JsonOrder.WRITTEN));
        assertEquals("$[0].legalName expected Firm B, got Firm X", diff(expected, actual, EMPLOYEES));
        assertNull(diff(expected, actual, ROOT));
    }

    @Test
    @DisplayName("a property's array is compared in any order only where that property has none")
    void aPropertysOrder() {
        assertEquals("$.employees[0].lastName expected Scott, got Anand", diff(X, X_SWAPPED, JsonOrder.WRITTEN));
        assertNull(diff(X, X_SWAPPED, EMPLOYEES));
        String expected = "[" + B + "," + X + "]";
        String actual = "[" + X_SWAPPED + "," + B + "]";
        assertNotNull(diff(expected, actual, ROOT));
        assertNotNull(diff(expected, actual, EMPLOYEES));
        assertNull(diff(expected, actual, BOTH));
    }

    @Test
    @DisplayName("a missing or repeated element is a difference, never a silent pass")
    void theSameElementsTheSameTimes() {
        String missing = diff("[" + B + "," + X + "]", "[" + X + "]", ROOT);
        assertTrue(missing != null && missing.contains("expected 2 element(s), got 1") && missing.contains("Firm B"),
                missing);
        assertEquals("$.a (in any order) expected 3 element(s), got 3; missing [1,], unexpected [2,]",
                diff("{\"a\":[1,2,1]}", "{\"a\":[2,1,2]}", JsonOrder.of(false, List.of(List.of("a")))));
    }

    @Test
    @DisplayName("a key that calls a property is that property's, however its arguments are written")
    void aKeyThatCallsAProperty() {
        assertNull(diff("{\"employees(%2020-01-01)\":[1,2]}", "{\"employees(%2020-01-01)\":[2,1]}", EMPLOYEES));
        assertNotNull(diff("{\"employeesOf(1)\":[1,2]}", "{\"employeesOf(1)\":[2,1]}", EMPLOYEES));
    }

    @Test
    @DisplayName("the order of a document another one holds is that of its place there")
    void aDocumentWithinAnother() {
        String expected = "{\"builder\":[1,2],\"values\":[" + B + "," + X + "]}";
        String actual = "{\"builder\":[1,2],\"values\":[" + X_SWAPPED + "," + B + "]}";
        JsonOrder within = BOTH.within(List.of("values"));
        assertNull(diff(expected, actual, within));
        assertNotNull(diff(expected, actual, BOTH));
        assertNotNull(diff(expected, actual.replace("[1,2]", "[2,1]"), within));
    }

    @Test
    @DisplayName("an object compares as a document")
    void anObjectRoot() {
        assertNull(diff(B, B, ROOT));
        assertEquals("$.legalName expected Firm B, got Firm X", diff(B, X, ROOT));
    }
}
