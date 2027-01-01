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

/** Test data given as relations' rows fills the tables the relations name, for a service, a mapping and a function: an
 *  empty cell is no value, a quoted one keeps its comma. The verdicts are legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestRelationRowsTest {

    private static final String MODEL = """
            ###Pure
            Class rd::P { id: Integer[1]; name: String[0..1]; on: StrictDate[0..1]; firm: String[0..1]; }
            function rd::names(): meta::pure::tds::TabularDataSet[1]
            { rd::P.all()->project([p|$p.name], ['n'])->sort([asc('n')])->from(rd::M, rd::R) }
            { s ( rd::DB: Relation
                      #{
                        default.PERSON:
                          ID,NAME,ON_DAY,FIRM
                          1,Ann,2024-01-02,A
                          2,"Ray, Bob",2024-02-03,A;
                        firms.FIRM:
                          CODE,NAME
                          A,Acme;
                      }#; two | names() => (JSON) '[{"n":"Ann"},{"n":"Ray, Bob"}]'; )
              blankLines ( rd::DB: Relation #{ default.PERSON:

            ID,NAME

            1,Ann

            2,Bob

            ; }#; two | names() => (JSON) '[{"n":"Ann"},{"n":"Bob"}]'; ) }
            ###Data
            Data rd::Rows { Relation
                      #{
                        default.PERSON:
                          ID,NAME,ON_DAY,FIRM
                          1,Ann,2024-01-02,A
                          2,"Ray, Bob",2024-02-03,A;
                        firms.FIRM:
                          CODE,NAME
                          A,Acme;
                      }# }
            ###Relational
            Database rd::DB
            (
              Table PERSON (ID INTEGER PRIMARY KEY, NAME VARCHAR(20), ON_DAY DATE, FIRM VARCHAR(5))
              Schema firms ( Table FIRM (CODE VARCHAR(5) PRIMARY KEY, NAME VARCHAR(20)) )
              Join F(PERSON.FIRM = firms.FIRM.CODE)
            )
            ###Mapping
            Mapping rd::M
            (
              *rd::P: Relational
              {
                ~mainTable [rd::DB] PERSON
                id: [rd::DB] PERSON.ID, name: [rd::DB] PERSON.NAME, on: [rd::DB] PERSON.ON_DAY, firm: [rd::DB] @F | firms.FIRM.NAME
              }
              testSuites:
              [
                s:
                {
                  function: |rd::P.all()->graphFetch(#{ rd::P { id, name, on, firm } }#)->serialize(#{ rd::P { id, name, on, firm } }#);
                  tests:
                  [
                    here: { data: [ rd::DB: Relation
                      #{
                        default.PERSON:
                          ID,NAME,ON_DAY,FIRM
                          1,Ann,2024-01-02,A
                          2,"Ray, Bob",2024-02-03,A;
                        firms.FIRM:
                          CODE,NAME
                          A,Acme;
                      }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"name":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"name":"Ray, Bob","on":"2024-02-03","firm":"Acme"}]'; }#; }# ]; },
                    referred: { data: [ rd::DB: Reference #{ rd::Rows }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"name":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"name":"Ray, Bob","on":"2024-02-03","firm":"Acme"}]'; }#; }# ]; },
                    blankLines: { data: [ rd::DB: Relation
                      #{
                        default.PERSON:
                          ID,NAME,ON_DAY,FIRM
                          
                          1,Ann,2024-01-02,A

                          2,"Ray, Bob",2024-02-03,A;
                        firms.FIRM:
                          CODE,NAME
                          A,Acme;
                      }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"name":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"name":"Ray, Bob","on":"2024-02-03","firm":"Acme"}]'; }#; }# ]; }
                  ];
                }
              ]
            )
            ###Connection
            RelationalDatabaseConnection rd::C { store: rd::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            ###Runtime
            Runtime rd::R { mappings: [ rd::M ]; connections: [ rd::DB: [ c: rd::C ] ]; }
            ###Service
            Service rd::Empty
            {
              pattern: '/Empty'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation
                      #{
                        default.PERSON:
                          ID,NAME,ON_DAY,FIRM
                          1,Ann,2024-01-02,A
                          2,,2024-02-03,;
                        firms.FIRM:
                          CODE,NAME
                          A,Acme;
                      }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"n":null,"on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::Quoted
            {
              pattern: '/Quoted'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation
                      #{
                        default.PERSON:
                          ID,NAME,ON_DAY,FIRM
                          1,Ann,2024-01-02,A
                          2,"Ray, Bob",2024-02-03,A;
                        firms.FIRM:
                          CODE,NAME
                          A,Acme;
                      }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"n":"Ray, Bob","on":"2024-02-03","firm":"Acme"}]'; }#; }# ] } ] } ]
            }
            Service rd::Referred
            {
              pattern: '/Referred'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Reference #{ rd::Rows }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"n":"Ray, Bob","on":"2024-02-03","firm":"Acme"}]'; }#; }# ] } ] } ]
            }
            Service rd::Wrong
            {
              pattern: '/Wrong'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation
                      #{
                        default.PERSON:
                          ID,NAME,ON_DAY,FIRM
                          1,Ann,2024-01-02,A
                          2,,2024-02-03,;
                        firms.FIRM:
                          CODE,NAME
                          A,Acme;
                      }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"n":"Ray, Bob","on":"2024-02-03","firm":"Acme"}]'; }#; }# ] } ] } ]
            }
            Service rd::ShortRow
            {
              pattern: '/ShortRow'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,FIRM
            1,Ann; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"n":null,"on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::NoSchema
            {
              pattern: '/NoSchema'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ PERSON:
            ID,NAME
            1,Ann; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":"Acme"},{"id":2,"n":null,"on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::NoRows
            {
              pattern: '/NoRows'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,ON_DAY,FIRM;
            firms.FIRM:
            CODE,NAME; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ] } ] } ]
            }
            Service rd::BlankTds
            {
              pattern: '/BlankTds'; documentation: '';
              execution: Single { query: |rd::P.all()->project([x|$x.id, x|$x.name, x|$x.on, x|$x.firm], ['id','n','on','firm'])->sort([asc('id')]); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,ON_DAY

            1,Ann,2024-01-02

            2,Bob,2024-02-03;
            firms.FIRM:
            CODE,NAME
            A,Acme; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":null},{"id":2,"n":"Bob","on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::OwnLine
            {
              pattern: '/OwnLine'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,ON_DAY
            1,Ann,2024-01-02
            2,Bob,2024-02-03
            ;
            firms.FIRM:
            CODE,NAME
            A,Acme; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":null},{"id":2,"n":"Bob","on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::BlankLast
            {
              pattern: '/BlankLast'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,ON_DAY
            1,Ann,2024-01-02
            2,Bob,2024-02-03


            ;
            firms.FIRM:
            CODE,NAME
            A,Acme; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":null},{"id":2,"n":"Bob","on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::BlankBetween
            {
              pattern: '/BlankBetween'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,ON_DAY
            1,Ann,2024-01-02

            2,Bob,2024-02-03;
            firms.FIRM:
            CODE,NAME
            A,Acme; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":null},{"id":2,"n":"Bob","on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::BlankFirst
            {
              pattern: '/BlankFirst'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,ON_DAY

            1,Ann,2024-01-02
            2,Bob,2024-02-03;
            firms.FIRM:
            CODE,NAME
            A,Acme; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":null},{"id":2,"n":"Bob","on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::Extra
            {
              pattern: '/Extra'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON:
            ID,NAME,ON_DAY
            1,Ann,2024-01-02,more
            2,Bob,2024-02-03;
            firms.FIRM:
            CODE,NAME
            A,Acme; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":null},{"id":2,"n":"Bob","on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            Service rd::ThreeParts
            {
              pattern: '/ThreeParts'; documentation: '';
              execution: Single { query: |rd::P.all()->project(~[id: x|$x.id, n: x|$x.name, on: x|$x.on, firm: x|$x.firm])->sort(~id->ascending()); mapping: rd::M; runtime: rd::R; }
              testSuites: [ s: { data: [ connections: [ c: Relation #{ default.PERSON.x:
            ID,NAME,ON_DAY
            1,Ann,2024-01-02
            2,Bob,2024-02-03;
            firms.FIRM:
            CODE,NAME
            A,Acme; }# ] ]
                tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"id":1,"n":"Ann","on":"2024-01-02","firm":null},{"id":2,"n":"Bob","on":"2024-02-03","firm":null}]'; }#; }# ] } ] } ]
            }
            """;

    @Test
    void theRowsFillTheTables() {
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(MODEL),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.SHARED,
                LaneFloor.backend().type())) {
            assertEquals(List.of("rd::names.two", "rd::names.two", "rd::M.here", "rd::M.referred", "rd::M.blankLines", "rd::Empty.t", "rd::Quoted.t",
                    "rd::Referred.t", "rd::Wrong.t: a: $[1] expected {id=2, n=Ray, Bob, on=2024-02-03, firm=Acme} has"
                            + " no equal element in the actual array (nearest actual {id=2, n=null, on=2024-02-03,"
                            + " firm=null} differs: $[1].firm expected 'Acme', got null)",
                    "rd::ShortRow.t: refused by name: the test data's relation default.PERSON has a row of 2 cells under 3"
                            + " columns",
                    "rd::NoSchema.t: refused by name: the test data's relation PERSON is no schema and table",
                    "rd::NoRows.t", "rd::BlankTds.t", "rd::OwnLine.t", "rd::BlankLast.t", "rd::BlankBetween.t", "rd::BlankFirst.t",
                    "rd::Extra.t", "rd::ThreeParts.t"),
                    Own.model(MODEL).elements().stream().flatMap(e -> runner.run(e).stream())
                            .map(r -> r.testable() + "." + r.testId() + (r.pass() ? "" : ": " + r.reason())).toList());
        }
    }
}
