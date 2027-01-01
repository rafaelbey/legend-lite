// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.model.DatabaseDefinition;
import com.legend.setup.Ddl;
import com.legend.testbackend.Fixture;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Models as Legend Studio writes them, run: an element whose name stands in quotes ({@code test::'Legal Firm'}), read by
 * the queries that name it, and a relation class mapping whose embedded lines declare a local property, or none.
 */
@DisplayName("quoted element names, and a relation mapping's nested lines, in queries")
@ExtendWith(LaneFloor.class)
class QuotedNamesAndNestedLinesTest {

    private static final String MODEL = """
            ###Pure
            Class test::'Legal Firm' { name: String[1]; address: test::Address[1]; spare: test::Address[1]; }
            Class test::Address { city: String[1]; }
            Enum test::'Firm Type' { 'Limited Company', LLP }
            function test::'shout it'(s: String[1]): String[1] { $s + '!' }

            ###Relational
            Database store::DB ( Table FIRM (ID INTEGER PRIMARY KEY, NAME VARCHAR(20) NOT NULL, CITY VARCHAR(20) NOT NULL) )

            ###Mapping
            Mapping test::M
            (
              *test::'Legal Firm': Relation
              {
                ~src #>{store::DB.FIRM}#
                name: NAME,
                address ( +region: String[1]: NAME, city: CITY ),
                spare ( )
              }
            )

            ###Connection
            RelationalDatabaseConnection store::Conn { type: DuckDB; specification: DuckDB { }; auth: Test; }

            ###Runtime
            Runtime test::RT { mappings: [ test::M ]; connections: [ store::DB: [ environment: store::Conn ] ]; }
            """;

    private Sessions.Session conn;

    @BeforeEach
    void setUp() {
        conn = LaneFloor.backend().openSession();
        DatabaseDefinition.TableDefinition firm = Compiler.parseModel(MODEL).elements().stream()
                .filter(DatabaseDefinition.class::isInstance).map(DatabaseDefinition.class::cast)
                .flatMap(db -> db.tables().stream()).findFirst().orElseThrow();
        try (Fixture s = Fixture.on(conn)) {
            s.execute(LaneFloor.backend().dialect().render(Ddl.createTable(firm, null)));
            s.load(firm, List.of(Fixture.cells(1, "Acme", "Oslo"), Fixture.cells(2, "Bolt", "Rome")));
        }
    }

    @AfterEach
    void tearDown() {
        if (conn != null && !Sessions.closed(conn)) {
            conn.close();
        }
    }

    private List<String> rows(String query) {
        return Lean.run(MODEL, query, "test::RT", conn).rows().stream().map(r -> String.valueOf(r.get(0))).sorted().toList();
    }

    @Test
    @DisplayName("a class, an enumeration and a function named in quotes are found by the query that names them")
    void quotedNamesAreFound() {
        assertEquals(List.of("Acme!", "Bolt!"),
                rows("test::'Legal Firm'.all()->project(~[n: f|test::'shout it'($f.name)])"));
        assertEquals(List.of("Limited Company", "Limited Company"),
                rows("test::'Legal Firm'.all()->project(~[t: f|test::'Firm Type'.'Limited Company'->toString()])"));
    }

    @Test
    @DisplayName("an embedded line's own properties are read beside its local one; one of no lines maps nothing")
    void nestedRelationLines() {
        assertEquals(List.of("Oslo", "Rome"), rows("test::'Legal Firm'.all()->project(~[c: f|$f.address.city])"));
        RuntimeException unmapped = assertThrows(RuntimeException.class,
                () -> rows("test::'Legal Firm'.all()->project(~[c: f|$f.spare.city])"));
        assertTrue(unmapped.getMessage().contains("city"), unmapped.getMessage());
    }
}
