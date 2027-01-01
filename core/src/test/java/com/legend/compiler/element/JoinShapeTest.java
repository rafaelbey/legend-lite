// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.element;

import com.legend.Compiler;
import com.legend.error.ModelException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A join names one table or two, as legend-engine checks it when it compiles a database
 * (HelperRelationalBuilder.processDatabaseJoinSecondPass, 4.145.0), whether a mapping uses the join or not: none is
 * refused, more than two is refused, and one only as a directed self join written with {@code {target}} (the audit of
 * PR #323, M1, 2026-12-17; the user: "yeah that is a user error so should be compile error right?"). A join
 * navigation's terminal is not among the join's tables, as both upstreams count them (the second audit, M2).
 */
class JoinShapeTest {

    private static String database(String join) {
        return """
                ###Relational
                Database w::DB (
                  Table PERSON (ID INTEGER PRIMARY KEY, MGR_ID INTEGER, FIRM_ID INTEGER)
                  Table FIRM (ID INTEGER PRIMARY KEY, CITY_ID INTEGER)
                  Table CITY (ID INTEGER PRIMARY KEY)
                  %s
                )
                """.formatted(join);
    }

    private static String refusal(String join) {
        ModelException e = assertThrows(ModelException.class, () -> Compiler.compileModel(database(join)), join);
        assertEquals("w::DB", e.element());
        return e.getMessage();
    }

    @Test
    @DisplayName("a self join with no {target}, used by no mapping, is refused in legend-engine's words")
    void anUndirectedSelfJoin() {
        assertTrue(refusal("Join PersonMgr(PERSON.MGR_ID = PERSON.ID)").contains(
                "The system can only find one table in the join. Please use the '{target}' notation in order to"
                        + " define a directed self join."));
    }

    @Test
    @DisplayName("a join of three tables is refused")
    void aJoinOfThreeTables() {
        assertTrue(refusal("Join Three(PERSON.FIRM_ID = FIRM.ID and FIRM.CITY_ID = CITY.ID)").contains(
                "A join can only contain 2 tables."));
    }

    @Test
    @DisplayName("a join that names no table is refused")
    void aJoinOfNoTable() {
        assertTrue(refusal("Join Nothing(1 = 1)").contains("A join must refer to at least one table"));
    }

    @Test
    @DisplayName("a join navigation's terminal is not among the join's tables (the second audit of PR #323, M2)")
    void aNavigationsTerminalIsNotTheJoins() {
        // two tables of its own and a navigation to a third: legend-engine and legend-pure count two
        assertDoesNotThrow(() -> Compiler.compileModel(database("""
                Join FirmCity(FIRM.CITY_ID = CITY.ID)
                  Join PersonFirm(PERSON.FIRM_ID = FIRM.ID and PERSON.ID = @FirmCity | CITY.ID)""")));
        // one table of its own and no {target}: both upstreams count one
        assertTrue(refusal("""
                Join FirmCity(FIRM.CITY_ID = CITY.ID)
                  Join PersonCity(PERSON.ID = @FirmCity | CITY.ID)""").contains(
                "The system can only find one table in the join."));
    }

    @Test
    @DisplayName("a directed self join, and a join of two tables, compile")
    void theJoinsThatCompile() {
        assertDoesNotThrow(() -> Compiler.compileModel(database("Join PersonMgr(PERSON.MGR_ID = {target}.ID)")));
        assertDoesNotThrow(() -> Compiler.compileModel(database("Join PersonFirm(PERSON.FIRM_ID = FIRM.ID)")));
    }
}
