// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compat.ServiceTestRunner;
import com.legend.model.ServiceDefinition;
import com.legend.testing.LaneFloor;
import com.legend.testing.Own;
import org.junit.jupiter.api.Test;

/** A service test whose query answers a Relation reads {@code substring}'s indexes as Pure does; one whose query answers
 *  a legacy TDS sends them to the database as written: legend-engine's runner sets its flag for the first alone. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestSubstringTest {

    private static String model(String query, String expected) {
        return """
                ###Pure
                Class local::P { id: Integer[1]; name: String[1]; }
                ###Relational
                Database local::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
                ###Mapping
                Mapping local::M ( *local::P: Relational { ~mainTable [local::DB] T
                    id: [local::DB] T.ID, name: [local::DB] T.NAME } )
                ###Connection
                RelationalDatabaseConnection local::Conn
                { type: DuckDB; specification: DuckDB { }; auth: Test; }
                ###Runtime
                Runtime local::RT
                { mappings: [ local::M ]; connections: [ local::DB: [ c1: local::Conn ] ]; }
                ###Service
                Service local::S
                {
                  pattern: '/s';
                  documentation: '';
                  execution: Single
                  {
                    query: |local::P.all()->project(~[part: x | $x.name]);
                    mapping: local::M;
                    runtime: local::RT;
                  }
                  testSuites:
                  [
                    suite:
                    {
                      data: [ connections: [ c1: Relational #{ default.T: 'ID,NAME\\n1,abcd\\n'; }# ] ]
                      tests:
                      [
                        one:
                        {
                          serializationFormat: PURE_TDSOBJECT;
                          asserts:
                          [
                            rows:
                              EqualToJson
                              #{
                                expected:
                                  ExternalFormat
                                  #{
                                    contentType: 'application/json';
                                    data: '[{"part":"abcd"}]';
                                  }#;
                              }#
                          ]
                        }
                      ]
                    }
                  ]
                }
                """.replace("local::P.all()->project(~[part: x | $x.name])", query).replace("\"abcd\"", "\"" + expected + "\"");
    }

    private static void passes(String query, String expected) {
        String model = model(query, expected);
        ServiceDefinition svc = Own.model(model).elements().stream()
                .filter(e -> e instanceof ServiceDefinition).map(e -> (ServiceDefinition) e).findFirst().orElseThrow();
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(model),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.FRESH_PER_TEST,
                LaneFloor.backend().type())) {
            ServiceTestRunner.Result r = runner.run(svc).get(0);
            if ("sqlite".equals(LaneFloor.lane())) {
                // the runner reads a test in legend-engine's edition, which has no substring checked on SQLite
                assertTrue(String.valueOf(r.reason()).contains("is not yet checked on SQLite"), r.reason());
                return;
            }
            assertEquals(ServiceTestRunner.Status.PASS, r.status(), r.reason());
        }
    }

    @Test
    void aRelationReadsPuresIndexes() {
        passes("local::P.all()->project(~[part: x | $x.name->substring(1, 3)])", "bc");
        passes("local::P.all()->project(~[name: x | $x.name])->extend(~[part: r | $r.name->substring(2)])"
                + "->select(~[part])", "cd");
        passes("local::P.all()->filter(x | $x.name->substring(0, 2) == 'ab')->project(~[part: x | $x.name])", "abcd");
    }

    @Test
    void aLegacyTdsSendsTheIndexesAsWritten() {
        passes("local::P.all()->project([x | $x.name->substring(1, 3)], ['part'])", "abc");
    }
}
