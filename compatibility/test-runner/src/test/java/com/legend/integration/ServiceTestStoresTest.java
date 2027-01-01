// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.compat.ServiceTestRunner;
import com.legend.testing.LaneFloor;
import com.legend.testing.Own;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A test that gives several stores data reads each store's own rows. The answers are legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestStoresTest {

    private static final String MODEL = """
            ###Pure
            Class local::Person { name: String[1]; firmId: Integer[0..1]; }
            Class local::Firm { id: Integer[1]; legal: String[0..1]; }
            Association local::Works { firm: local::Firm[0..1]; staff: local::Person[*]; }
            ###Relational
            Database local::People ( Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(32), FIRM INTEGER) )
            ###Relational
            Database local::Firms
            (
                Table FIRM (ID INTEGER PRIMARY KEY, LEGAL VARCHAR(32))
            )
            ###Mapping
            Mapping local::M
            (
                *local::Person[p]: Relational { ~primaryKey ([local::People] PERSON.ID) ~mainTable [local::People] PERSON
                    name: [local::People] PERSON.NAME, firmId: [local::People] PERSON.FIRM }
                *local::Firm[f]: Relational { ~primaryKey ([local::Firms] FIRM.ID) ~mainTable [local::Firms] FIRM
                    id: [local::Firms] FIRM.ID, legal: [local::Firms] FIRM.LEGAL }
                local::Works: XStore { firm[p, f]: $this.firmId == $that.id, staff[f, p]: $this.id == $that.firmId }
            )
            ###Connection
            RelationalDatabaseConnection local::PeopleConn { store: local::People; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            RelationalDatabaseConnection local::FirmsConn { store: local::Firms; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            ###Runtime
            Runtime local::RT { mappings: [ local::M ]; connections: [ local::People: [ people: local::PeopleConn ],
                local::Firms: [ firms: local::FirmsConn ] ]; }
            ###Service
            Service local::Up
            {
              pattern: '/Up'; documentation: '';
              execution: Single
              {
                query: |local::Person.all()->graphFetch(#{ local::Person { name, firm { legal } } }#)->serialize(#{ local::Person { name, firm { legal } } }#);
                mapping: local::M; runtime: local::RT;
              }
              testSuites: [ s: {
                data: [ connections: [
                  people: Relational #{ default.PERSON: 'ID,NAME,FIRM\\n1,Ann,1\\n2,Bob,\\n3,Cy,1\\n4,Di,9\\n5,Ed,2\\n'; }#,
                  firms: Relational #{ default.FIRM: 'ID,LEGAL\\n1,Acme\\n2,\\n3,Idle\\n'; }# ] ]
                tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{
                  contentType: 'application/json'; data: '[{"name":"Ann","firm":{"legal":"Acme"}},{"name":"Bob","firm":null},{"name":"Cy","firm":{"legal":"Acme"}},{"name":"Di","firm":null},{"name":"Ed","firm":{"legal":null}}]'; }#; }# ] } ] } ]
            }
            Service local::Down
            {
              pattern: '/Down'; documentation: '';
              execution: Single
              {
                query: |local::Firm.all()->graphFetch(#{ local::Firm { id, staff { name } } }#)->serialize(#{ local::Firm { id, staff { name } } }#);
                mapping: local::M; runtime: local::RT;
              }
              testSuites: [ s: {
                data: [ connections: [
                  firms: Relational #{ default.FIRM: 'ID,LEGAL\\n1,Acme\\n2,\\n3,Idle\\n'; }#,
                  people: Relational #{ default.PERSON: 'ID,NAME,FIRM\\n1,Ann,1\\n2,Bob,\\n3,Cy,1\\n4,Di,9\\n5,Ed,2\\n'; }# ] ]
                tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{
                  contentType: 'application/json'; data: '[{"id":1,"staff":[{"name":"Ann"},{"name":"Cy"}]},{"id":2,"staff":[{"name":"Ed"}]},{"id":3,"staff":[]}]'; }#; }# ] } ] } ]
            }
            """;

    private static List<String> verdicts(String model, ServiceTestRunner.Sessions sessions) {
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(model),
                () -> ServiceSessions.of(LaneFloor.backend()), sessions, LaneFloor.backend().type())) {
            return Own.model(model).elements().stream().flatMap(e -> runner.run(e).stream())
                    .map(r -> r.testable() + (r.pass() ? "" : ": " + r.reason())).toList();
        }
    }

    @Test
    void eachStoreIsReadFromItsOwnData() {
        for (ServiceTestRunner.Sessions sessions : ServiceTestRunner.Sessions.values()) {
            assertEquals(List.of("local::Up", "local::Down"), verdicts(MODEL, sessions));
        }
    }

    /** In one database a table's name has no case, and {@code main} (DuckDB, SQLite) or {@code PUBLIC} (H2) is the
     *  default schema, so a name two stores share may be one table. */
    @Test
    void aTableNameTwoOfTheStoresShareIsRefused() {
        refused(MODEL.replace("FIRM (ID", table("PERSON") + " Table FIRM (ID"));
        refused(MODEL.replace("FIRM (ID", table("Person") + " Table FIRM (ID"));
        for (String schema : List.of("default", "main", "PUBLIC", "other")) {
            refused(MODEL.replace("    Table FIRM (ID", "    Schema " + schema + " ( Table " + table("person")
                    + " ) Table FIRM (ID"));
        }
        // an included store's table is the including one's too
        refused(MODEL.replace("local::Firms\n(", "local::Firms\n(\n    include local::Shared")
                + SHARED);
    }

    private static final String SHARED = """
            ###Relational
            Database local::Shared ( Table person (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
            """;

    private static String table(String name) {
        return name + " (ID INTEGER PRIMARY KEY, NAME VARCHAR(32))";
    }

    private static void refused(String model) {
        String why = ": refused by name: the test data of local::People holds the table PERSON, and local::Firms"
                + " declares one of that name: the test runtime keeps both stores in one database";
        assertEquals(List.of("local::Up" + why, "local::Down" + why),
                verdicts(model, ServiceTestRunner.Sessions.FRESH_PER_TEST));
    }
}
