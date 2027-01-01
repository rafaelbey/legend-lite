// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compat.ServiceTestRunner;
import com.legend.model.ServiceDefinition;
import com.legend.testing.LaneFloor;
import com.legend.testing.Own;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A service whose query takes parameters is tested with each bound to the test's value: the query's body runs, never
 *  the lambda as a value. A parameter that may be empty and is given no value is empty; a required one given none is
 *  the model's compile error; a value for no parameter of the query is not read. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestParametersTest {

    private static final String MODEL = """
                ###Pure
                Class local::P { id: Integer[1]; name: String[1]; }
                function local::kind(p: String[0..1]): String[1] { 'a' }
                function local::kind(p: String[1]): String[1] { 'b' }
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
                Service local::Required
                {
                  pattern: '/required';
                  documentation: '';
                  execution: Single
                  {
                    query: {n: Integer[1]|local::P.all()->filter(x|$x.id >= $n)->project(~[name: x | $x.name])};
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
                                'ID,NAME\\n1,a\\n2,b\\n';
                            }#
                        ]
                      ]
                      tests:
                      [
                        given:
                        {
                          parameters: [ n = 2 ]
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
                                    data: '[{"name":"b"}]';
                                  }#;
                              }#
                          ]
                        },
                        alsoGivenAValueForNoParameter:
                        {
                          parameters: [ n = 2, other = 'unread' ]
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
                                    data: '[{"name":"b"}]';
                                  }#;
                              }#
                          ]
                        }
                      ]
                    }
                  ]
                }
                Service local::Optional
                {
                  pattern: '/optional';
                  documentation: '';
                  execution: Single
                  {
                    query: {p: String[0..1]|local::P.all()->filter(x|$p->isEmpty() || $x.name->in($p))->project(~[name: x | $x.name])};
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
                                'ID,NAME\\n1,a\\n2,b\\n';
                            }#
                        ]
                      ]
                      tests:
                      [
                        given:
                        {
                          parameters: [ p = 'a' ]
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
                                    data: '[{"name":"a"}]';
                                  }#;
                              }#
                          ]
                        },
                        givenNoValue:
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
                                    data: '[{"name":"a"},{"name":"b"}]';
                                  }#;
                              }#
                          ]
                        }
                      ]
                    }
                  ]
                }
                Service local::Declared
                {
                  pattern: '/declared';
                  documentation: '';
                  execution: Single
                  {
                    query: {p: String[0..1]|local::P.all()->filter(x|$x.name == local::kind($p))->project(~[name: x | $x.name])};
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
                                'ID,NAME\\n1,a\\n2,b\\n';
                            }#
                        ]
                      ]
                      tests:
                      [
                        given:
                        {
                          parameters: [ p = 'z' ]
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
                                    data: '[{"name":"a"}]';
                                  }#;
                              }#
                          ]
                        }
                      ]
                    }
                  ]
                }
                Service local::Many
                {
                  pattern: '/many';
                  documentation: '';
                  execution: Single
                  {
                    query: {ns: Integer[*]|local::P.all()->filter(x|$ns->isEmpty() || $x.id->in($ns))->project(~[name: x | $x.name])};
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
                                'ID,NAME\\n1,a\\n2,b\\n';
                            }#
                        ]
                      ]
                      tests:
                      [
                        given:
                        {
                          parameters: [ ns = [2, 3] ]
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
                                    data: '[{"name":"b"}]';
                                  }#;
                              }#
                          ]
                        },
                        givenNoValue:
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
                                    data: '[{"name":"a"},{"name":"b"}]';
                                  }#;
                              }#
                          ]
                        }
                      ]
                    }
                  ]
                }
                """;

    private static final String A_REQUIRED_PARAMETER_LEFT_OUT = """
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
                Service local::LeftOut
                {
                  pattern: '/leftout';
                  documentation: '';
                  execution: Single
                  {
                    query: {n: Integer[1]|local::P.all()->filter(x|$x.id >= $n)->project(~[name: x | $x.name])};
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
                                'ID,NAME\\n1,a\\n2,b\\n';
                            }#
                        ]
                      ]
                      tests:
                      [
                        givenNoValue:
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
                                    data: '[]';
                                  }#;
                              }#
                          ]
                        }
                      ]
                    }
                  ]
                }
                """;

    /** The value is one string; the parameter, which may be empty, chooses the overload the query calls. */
    @Test
    void aValueIsOfItsParametersDeclaredType() {
        pass("local::Declared", 1);
    }

    /** Both tests of the service {@code name}, each passing. */
    private static void bothPass(String name) {
        pass(name, 2);
    }

    private static void pass(String name, int tests) {
        var ctx = Compiler.compileModel(MODEL);
        ServiceDefinition svc = Own.model(MODEL).elements().stream()
                .filter(e -> e instanceof ServiceDefinition s && s.qualifiedName().equals(name))
                .map(e -> (ServiceDefinition) e).findFirst().orElseThrow();
        try (ServiceTestRunner runner = new ServiceTestRunner(ctx, () -> ServiceSessions.of(LaneFloor.backend()),
                ServiceTestRunner.Sessions.FRESH_PER_TEST, LaneFloor.backend().type())) {
            List<ServiceTestRunner.Result> results = runner.run(svc);
            assertEquals(tests, results.size(), results.toString());
            for (ServiceTestRunner.Result r : results) {
                assertEquals(ServiceTestRunner.Status.PASS, r.status(), r.testId() + ": " + r.reason());
            }
        }
    }

    @Test
    void aValueGivenIsBound_andOneForNoParameterIsNotRead() {
        bothPass("local::Required");
    }

    @Test
    void anOptionalParameterTakesItsValue_andGivenNoneIsEmpty() {
        bothPass("local::Optional");
    }

    @Test
    void aListParameterTakesItsValues_andGivenNoneIsEmpty() {
        bothPass("local::Many");
    }

    @Test
    void aRequiredParameterGivenNoValueIsTheModelsCompileError() {
        com.legend.error.ModelException e = assertThrows(com.legend.error.ModelException.class,
                () -> Compiler.compileModel(A_REQUIRED_PARAMETER_LEFT_OUT));
        assertTrue(e.getMessage().contains("Parameter value required for parameter: 'n'"), e.getMessage());
    }
}
