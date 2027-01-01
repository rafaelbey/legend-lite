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
import java.util.List;
import org.junit.jupiter.api.Test;

/** An assertion the service test runner does not judge FAILS, refused by name (census F14, 2026-12-06,
 *  docs/records/build-both-judges-2026-12-06/BUILD.md; until then it was SKIPPED, a test no verdict was given counted
 *  apart from the failures). The control: the same service with an assertion the runner judges passes. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestUnjudgedAssertionTest {

    private static String json(String contentType) {
        return """
                EqualToJson
                #{
                  expected:
                    ExternalFormat
                    #{
                      contentType: '%s';
                      data: '[{"name":"a"}]';
                    }#;
                }#""".formatted(contentType);
    }

    private static String equalTo(String expected) {
        return "EqualTo #{ expected: " + expected + "; }#";
    }

    private static String model(String query, String assertion) {
        return """
                ###Pure
                Class local::P { name: String[1]; }
                ###Relational
                Database local::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
                ###Mapping
                Mapping local::M ( *local::P: Relational { ~mainTable [local::DB] T
                    name: [local::DB] T.NAME } )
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
                    query: |local::P.all()->project(~[name: x | $x.name]);
                    mapping: local::M;
                    runtime: local::RT;
                  }
                  testSuites:
                  [
                    suite:
                    {
                      data:
                      [
                        connections:
                        [
                          c1:
                            Relational
                            #{
                              default.T:
                                'ID,NAME\\n1,a\\n';
                            }#
                        ]
                      ]
                      tests:
                      [
                        reads:
                        {
                          serializationFormat: PURE_TDSOBJECT;
                          asserts:
                          [
                            rows:
                              EqualTo #{ expected: 'the assertion'; }#
                          ]
                        }
                      ]
                    }
                  ]
                }
                """.replace("local::P.all()->project(~[name: x | $x.name])", query)
                .replace("EqualTo #{ expected: 'the assertion'; }#", assertion);
    }

    private static ServiceTestRunner.Result run(String assertion) {
        return run("local::P.all()->project(~[name: x | $x.name])", assertion);
    }

    private static ServiceTestRunner.Result run(String query, String assertion) {
        String model = model(query, assertion);
        var ctx = Compiler.compileModel(model);
        ServiceDefinition svc = Own.model(model).elements().stream()
                .filter(e -> e instanceof ServiceDefinition)
                .map(e -> (ServiceDefinition) e).findFirst().orElseThrow();
        try (ServiceTestRunner runner = new ServiceTestRunner(ctx, () -> ServiceSessions.of(LaneFloor.backend()),
                ServiceTestRunner.Sessions.FRESH_PER_TEST, LaneFloor.backend().type())) {
            List<ServiceTestRunner.Result> results = runner.run(svc);
            assertEquals(1, results.size(), results.toString());
            return results.get(0);
        }
    }

    @Test
    void anAssertionItJudgesPasses() {
        ServiceTestRunner.Result r = run(json("application/json"));
        assertEquals(ServiceTestRunner.Status.PASS, r.status(), r.reason());
    }

    @Test
    void anAssertionItDoesNotJudgeFailsRefusedByName_neverSkipped() {
        ServiceTestRunner.Result r = run(json("application/xml"));
        assertEquals(ServiceTestRunner.Status.FAIL, r.status(), r.reason());
        assertEquals("refused by name: assertion 'rows': content type 'application/xml' is not judged by this runner",
                r.reason());
    }

    /** An {@code EqualTo} holds the answer's text in the test's format, character for character. */
    @Test
    void anEqualToJudgesTheAnswersText() {
        ServiceTestRunner.Result same = run(equalTo("'[{\"name\":\"a\"}]'"));
        assertEquals(ServiceTestRunner.Status.PASS, same.status(), same.reason());
        ServiceTestRunner.Result spaced = run(equalTo("'[{\"name\": \"a\"}]'"));
        assertEquals(ServiceTestRunner.Status.FAIL, spaced.status(), spaced.reason());
        assertEquals("rows: expected:[{\"name\": \"a\"}], Found : [{\"name\":\"a\"}]", spaced.reason());
    }

    /** A query that answers one text answers the text itself, not its JSON. */
    @Test
    void anEqualToJudgesAQuerysOneText() {
        ServiceTestRunner.Result one = run("'a' + 'b'", equalTo("'ab'"));
        assertEquals(ServiceTestRunner.Status.PASS, one.status(), one.reason());
        ServiceTestRunner.Result number = run("1 + 1", equalTo("2"));
        assertEquals("refused by name: assertion 'rows': EqualTo a value that is no text is not judged by this runner",
                number.reason());
    }
}
