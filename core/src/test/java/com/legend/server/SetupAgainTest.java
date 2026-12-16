// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.error.DataError;
import com.legend.testing.Lean;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WHAT A CONNECTION'S DECLARED SETUP LEAVES FROM ONE REQUEST TO THE NEXT (PR #217's ask 7, the serving path's step 6,
 * 2026-12-13): the server keeps a project's in-memory database between requests and runs the connection's setup on
 * every one, as legend-engine 4.145.0 does (its LocalH2 runs the setup on every connection it takes, on a database its
 * pool keeps alive). Asked three times each, legend-engine answered as this test does
 * (docs/records/serving-path-2026-12-11/results/30-setup-again): a repeatable setup the same rows each time; a setup
 * that adds rows without clearing them, its rows again each time; a setup that fails when run again, its rows, then the
 * failure, then its rows on a fresh database (lite: a database its setup left part-way is never lent again).
 */
class SetupAgainTest {

    /** A setup that leaves the same rows however often it runs. */
    private static final String REPEATABLE = """
            Class again1::P { id: Integer[1]; }
            ###Relational
            Database again1::DB ( Table T (ID INTEGER PRIMARY KEY) )
            ###Mapping
            Mapping again1::M ( again1::P: Relational { ~mainTable [again1::DB]T id: [again1::DB]T.ID } )
            ###Connection
            RelationalDatabaseConnection again1::C { store: again1::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['DROP TABLE IF EXISTS T', 'CREATE TABLE T(ID INT)', 'INSERT INTO T VALUES (1)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime again1::RT { mappings: [again1::M]; connections: [ again1::DB: [ c: again1::C ] ]; }
            """;

    /** A setup that adds its rows again each time it runs on the same database. */
    private static final String ADDS = """
            Class again2::P { id: Integer[1]; }
            ###Relational
            Database again2::DB ( Table T (ID INTEGER PRIMARY KEY) )
            ###Mapping
            Mapping again2::M ( again2::P: Relational { ~mainTable [again2::DB]T id: [again2::DB]T.ID } )
            ###Connection
            RelationalDatabaseConnection again2::C { store: again2::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['CREATE TABLE IF NOT EXISTS T(ID INT)', 'INSERT INTO T VALUES (1)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime again2::RT { mappings: [again2::M]; connections: [ again2::DB: [ c: again2::C ] ]; }
            """;

    /** A setup that fails when run again on the same database. */
    private static final String FAILS_AGAIN = """
            Class again3::P { id: Integer[1]; }
            ###Relational
            Database again3::DB ( Table T (ID INTEGER PRIMARY KEY) )
            ###Mapping
            Mapping again3::M ( again3::P: Relational { ~mainTable [again3::DB]T id: [again3::DB]T.ID } )
            ###Connection
            RelationalDatabaseConnection again3::C { store: again3::DB; type: H2; specification: LocalH2 {
                testDataSetupSqls: ['CREATE TABLE T(ID INT)', 'INSERT INTO T VALUES (1)'];
            }; auth: DefaultH2; }
            ###Runtime
            Runtime again3::RT { mappings: [again3::M]; connections: [ again3::DB: [ c: again3::C ] ]; }
            """;

    private static List<List<Object>> asked(String model, String name) {
        return Lean.service(model, "|" + name + "::P.all()->project(~[id: p|$p.id])", name + "::RT").rows();
    }

    @Test
    void aRepeatableSetupAnswersTheSameRowsEachTime() {
        for (int request = 1; request <= 3; request++) {
            assertEquals(List.of(List.of(1L)), asked(REPEATABLE, "again1"), "request " + request);
        }
    }

    @Test
    void aSetupThatAddsRowsAddsThemAgainEachTime() {
        assertEquals(List.of(List.of(1L)), asked(ADDS, "again2"));
        assertEquals(List.of(List.of(1L), List.of(1L)), asked(ADDS, "again2"));
        assertEquals(List.of(List.of(1L), List.of(1L), List.of(1L)), asked(ADDS, "again2"));
    }

    @Test
    void aSetupThatFailsWhenRunAgainFailsOnce_thenRunsOnAFreshDatabase() {
        assertEquals(List.of(List.of(1L)), asked(FAILS_AGAIN, "again3"));
        DataError again = assertThrows(DataError.class, () -> asked(FAILS_AGAIN, "again3"));
        assertTrue(again.getMessage().startsWith("Table \"T\" already exists"), again.getMessage());
        assertEquals(List.of(List.of(1L)), asked(FAILS_AGAIN, "again3"));
    }
}
