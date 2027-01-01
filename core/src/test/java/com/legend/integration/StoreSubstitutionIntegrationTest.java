// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.error.NotImplementedException;
import com.legend.exec.Sessions;
import com.legend.testing.LaneFloor;
import com.legend.testing.Lean;
import java.util.List;
import org.junit.jupiter.api.Test;

/** {@code include m[A->B]}: a query over the including mapping reads the tables {@code m} names in {@code A} on
 *  {@code B}'s connection. The answers are legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class StoreSubstitutionIntegrationTest {

    private static final String MODEL = """
            ###Pure
            Class ss::Firm { legal: String[0..1]; }
            Class ss::Person { name: String[1]; }
            Association ss::Works { firm: ss::Firm[0..1]; staff: ss::Person[*]; }
            ###Relational
            Database ss::Dev
            (
                Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(32))
                Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(32), FIRM INTEGER)
                Join Works(PERSON.FIRM = FIRM.ID)
            )
            ###Relational
            Database ss::Uat ( include ss::Dev )
            ###Relational
            Database ss::Prod
            (
                Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(32))
                Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(32), FIRM INTEGER)
            )
            ###Mapping
            Mapping ss::Base
            (
                *ss::Firm[f]: Relational { ~mainTable [ss::Dev] FIRM legal: [ss::Dev] FIRM.LEGAL }
                *ss::Person[p]: Relational { ~mainTable [ss::Dev] PERSON name: [ss::Dev] PERSON.NAME }
                ss::Works: Relational { AssociationMapping ( firm[p, f]: [ss::Dev] @Works, staff[f, p]: [ss::Dev] @Works ) }
            )
            Mapping ss::One ( include ss::Base[ss::Dev->ss::Prod] )
            Mapping ss::Mid ( include ss::Base[ss::Dev->ss::Uat] )
            Mapping ss::Two ( include ss::Mid[ss::Uat->ss::Prod] )
            ###Connection
            RelationalDatabaseConnection ss::C
            {
                store: ss::Prod; type: H2;
                specification: LocalH2 { testDataSetupCSV: 'default\\nFIRM\\nID,LEGAL\\n1,Acme\\n2,\\n3,Idle\\n-\\ndefault\\nPERSON\\nID,NAME,FIRM\\n1,Ann,1\\n2,Bob,\\n3,Cy,1\\n4,Di,9\\n5,Ed,2\\n'; };
                auth: DefaultH2;
            }
            ###Runtime
            Runtime ss::RT { mappings: [ ss::One ]; connections: [ ss::Prod: [ prod: ss::C ] ]; }
            """;

    private static final String PROJECTED =
            "ss::Person.all()->project(~[name: x|$x.name, legal: x|$x.firm.legal])->sort(~name->ascending())";

    private static Lean.Result run(String mapping, String query) {
        try (Sessions.Session session = LaneFloor.backend().openSession()) {
            String model = MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";")
                    .replace("mappings: [ ss::One ]", "mappings: [ " + mapping + " ]");
            return Lean.established(model, query, "ss::RT", session);
        }
    }

    @Test
    void theIncludedMappingsTablesAreReadOnTheSubstitutesConnection() {
        for (String mapping : List.of("ss::One", "ss::Two")) {
            assertEquals(List.of("[Ann, Acme]", "[Bob, null]", "[Cy, Acme]", "[Di, null]", "[Ed, null]"),
                    run(mapping, PROJECTED).rows().stream().map(String::valueOf).toList(), mapping);
        }
    }

    @Test
    void aGraphFetchReadsThemThereToo() {
        String tree = "#{ ss::Firm { legal, staff { name } } }#";
        // neither the firms nor their staff have an order
        assertEquals(List.of("{\"legal\":\"Acme\",\"staff\":[{\"name\":\"Ann\"},{\"name\":\"Cy\"}]}",
                "{\"legal\":\"Idle\",\"staff\":[]}", "{\"legal\":null,\"staff\":[{\"name\":\"Ed\"}]}"),
                run("ss::Two", "ss::Firm.all()->graphFetch(" + tree + ")->serialize(" + tree + ")").values().stream()
                        .map(o -> String.valueOf(o).replace("{\"name\":\"Cy\"},{\"name\":\"Ann\"}",
                                "{\"name\":\"Ann\"},{\"name\":\"Cy\"}")).sorted().toList());
    }

    /** A class's write goes to the substitute, and a staged let reads it: the let's rows are the ones before the write. */
    @Test
    void aWriteAndAStagedLetGoThereToo() {
        assertEquals(List.of("[Acme, 2]", "[Idle, 2]", "[New, 1]", "[null, 2]"),
                run("ss::Two", "{|let before = ss::Firm.all()->project(~[legal: f|$f.legal])->meta::legend::lite::stage();"
                        + " #TDS\nk, legal\n8, New\n#->meta::legend::lite::writeInstances(ss::Firm, ~k);"
                        + " $before->concatenate(ss::Firm.all()->project(~[legal: f|$f.legal]))"
                        + "->groupBy(~legal, ~n: r|1: ns|$ns->sum())->sort(~legal->ascending());}")
                        .rows().stream().map(String::valueOf).sorted().toList());
    }

    @Test
    void aStoreNothingSubstitutesIsStillItsOwn() {
        NotImplementedException e = assertThrows(NotImplementedException.class, () -> run("ss::Base", PROJECTED));
        assertTrue(e.getMessage().contains("the query reads [ss::Dev]"), e.getMessage());
    }
}
