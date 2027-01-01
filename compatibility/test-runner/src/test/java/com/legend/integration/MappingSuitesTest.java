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

/** A mapping's own test runs its suite's query over the mapping and the data the test gives its stores, and answers
 *  legend-engine's {@code RAW} format, a graph fetch's objects with nothing around them. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class MappingSuitesTest {

    private static final String MODEL = """
            ###Pure
            Class local::P { name: String[1]; }
            ###Relational
            Database local::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
            ###Data
            Data local::Rows { Relational #{ default.T: 'ID,NAME\\n1,a\\n2,b\\n'; }# }
            ###Mapping
            Mapping local::Base ( *local::P: Relational { ~mainTable [local::DB] T
                name: [local::DB] T.NAME } )
            Mapping local::M
            (
                include mapping local::Base
                testSuites:
                [
                    rows:
                    {
                        function: |local::P.all()->project(~[name: x | $x.name]);
                        tests:
                        [
                            given:
                            {
                                data: [ local::DB: Relational #{ default.T: 'ID,NAME\\n1,a\\n'; }# ];
                                asserts: [ rows: EqualToJson #{ expected:
                                    ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"a"}]'; }#; }# ];
                            },
                            referred:
                            {
                                data: [ local::DB: Reference #{ local::Rows }# ];
                                asserts: [ rows: EqualToJson #{ expected:
                                    ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"a"},{"name":"b"}]'; }#; }# ];
                            },
                            wrong:
                            {
                                data: [ local::DB: Relational #{ default.T: 'ID,NAME\\n1,a\\n'; }# ];
                                asserts: [ rows: EqualToJson #{ expected:
                                    ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"b"}]'; }#; }# ];
                            },
                            without:
                            {
                                data: [ ];
                                asserts: [ rows: EqualToJson #{ expected:
                                    ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ];
                            }
                        ];
                    },
                    objects:
                    {
                        function: |local::P.all()->graphFetch(#{ local::P { name } }#)->serialize(#{ local::P { name } }#);
                        tests:
                        [
                            several:
                            {
                                data: [ local::DB: Reference #{ local::Rows }# ];
                                asserts: [ rows: EqualToJson #{ expected:
                                    ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"a"},{"name":"b"}]'; }#; }# ];
                            },
                            one:
                            {
                                data: [ local::DB: Relational #{ default.T: 'ID,NAME\\n1,a\\n'; }# ];
                                asserts: [ rows: EqualToJson #{ expected:
                                    ExternalFormat #{ contentType: 'application/json'; data: '{"name":"a"}'; }#; }# ];
                            },
                            none:
                            {
                                data: [ local::DB: Relational #{ default.T: 'ID,NAME\\n'; }# ];
                                asserts: [ rows: EqualToJson #{ expected:
                                    ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ];
                            }
                        ];
                    }
                ]
            )
            """;

    @Test
    void eachTestRunsOnItsOwnData() {
        List<String> verdicts;
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(MODEL),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.FRESH_PER_TEST,
                LaneFloor.backend().type())) {
            verdicts = Own.model(MODEL).elements().stream().flatMap(e -> runner.run(e).stream())
                    .map(r -> r.testable() + "." + r.suiteId() + "." + r.testId() + (r.pass() ? "" : ": " + r.reason()))
                    .toList();
        }
        assertEquals(List.of("local::M.rows.given", "local::M.rows.referred",
                "local::M.rows.wrong: rows: $[0] expected {name=b} has no equal element in the actual array (no actual"
                        + " element shares its first field)",
                "local::M.rows.without: refused by name: the test gives no store any data",
                "local::M.objects.several", "local::M.objects.one", "local::M.objects.none"), verdicts);
    }
}
