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

/** A service's test runs over the mapping its execution names, whichever others the runtime lists; a service of several
 *  executions by key, over each its test names, or every one where it names none. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestExecutionsTest {

    private static final String MODEL = """
            ###Pure
            Class ex::P { name: String[0..1]; }
            ###Relational
            Database ex::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
            Database ex::DB3 ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
            Database ex::DB4 ( Table T (ID VARCHAR(9) PRIMARY KEY, OTHER INTEGER) )
            Database ex::DB2 ( Table U (ID INTEGER PRIMARY KEY) )
            ###Mapping
            Mapping ex::Plain ( *ex::P: Relational { ~mainTable [ex::DB] T name: [ex::DB] T.NAME } )
            Mapping ex::Upper ( *ex::P: Relational { ~mainTable [ex::DB] T name: toUpper([ex::DB] T.NAME) } )
            ###Connection
            RelationalDatabaseConnection ex::D { store: ex::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            RelationalDatabaseConnection ex::E { store: ex::DB2; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            RelationalDatabaseConnection ex::S { store: ex::DB; type: H2; specification: LocalH2 { testDataSetupCSV: 'default\\nT\\nID,NAME\\n1,Ann\\n2,Bob\\n'; }; auth: DefaultH2; }
            RelationalDatabaseConnection ex::C { store: ex::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            ###Runtime
            Runtime ex::Both { mappings: [ ex::Plain, ex::Upper ]; connections: [ ex::DB: [ c: ex::C ] ]; }
            Runtime ex::Other { mappings: [ ex::Plain ]; connections: [ ex::DB: [ d: ex::D ] ]; }
            Runtime ex::Two { mappings: [ ex::Plain ]; connections: [ ex::DB: [ c: ex::C ], ex::DB2: [ e: ex::E ] ]; }
            Runtime ex::Listed { mappings: [ ex::Plain ]; connectionStores: [ ex::C: [ ex::DB ] ]; }
            Runtime ex::ReadFirst { mappings: [ ex::Plain ]; connectionStores: [ ex::C: [ ex::DB, ex::DB2 ] ]; }
            Runtime ex::SameTable { mappings: [ ex::Plain ]; connectionStores: [ ex::C: [ ex::DB3, ex::DB ] ]; }
            Runtime ex::Unlike { mappings: [ ex::Plain ]; connectionStores: [ ex::C: [ ex::DB, ex::DB4 ] ]; }
            Runtime ex::ReadLast { mappings: [ ex::Plain ]; connectionStores: [ ex::C: [ ex::DB2, ex::DB ] ]; }
            Runtime ex::Seeded { mappings: [ ex::Plain ]; connections: [ ex::DB: [ c: ex::S ] ]; }
            Runtime ex::SeededBoth { mappings: [ ex::Plain, ex::Upper ]; connections: [ ex::DB: [ c: ex::S ] ]; }
            Runtime ex::Own { mappings: [ ex::Upper ]; connections: [ ex::DB: [ c: ex::C ] ]; }
            ###Service
            Service ex::Named
            {
              pattern: '/named'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Upper; runtime: ex::Both; }
              testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"ANN"},{"n":"BOB"}]'; }#; }# ] } ] } ]
            }
            Service ex::Keyed
            {
              pattern: '/keyed'; documentation: '';
              execution: Multi
              {
                query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending());
                key: 'env';
                executions['plain']: { mapping: ex::Plain; runtime: ex::Both; }
                executions['upper']: { mapping: ex::Upper; runtime: ex::Own; }
              }
              testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [
                plain: { serializationFormat: PURE_TDSOBJECT; keys: [ 'plain' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] },
                upper: { serializationFormat: PURE_TDSOBJECT; keys: [ 'upper' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"ANN"},{"n":"BOB"}]'; }#; }# ] },
                wrong: { serializationFormat: PURE_TDSOBJECT; keys: [ 'upper' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] },
                both: { serializationFormat: PURE_TDSOBJECT; keys: [ 'plain', 'upper' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] },
                every: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"ANN"},{"n":"BOB"}]'; }#; }# ] },
                none: { serializationFormat: PURE_TDSOBJECT; keys: [ 'other' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::Places
            {
              pattern: '/places'; documentation: '';
              execution: Multi
              {
                query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending());
                key: 'env';
                executions['one']: { mapping: ex::Plain; runtime: ex::Both; }
                executions['two']: { mapping: ex::Plain; runtime: ex::Other; }
              }
              testSuites:
              [
                s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }#,
                    d: Relational #{ default.T: 'ID,NAME\\n1,Cy\\n'; }# ] ] tests: [
                  one: { serializationFormat: PURE_TDSOBJECT; keys: [ 'one' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] },
                  two: { serializationFormat: PURE_TDSOBJECT; keys: [ 'two' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Cy"}]'; }#; }# ] } ] },
                unknown: { data: [ connections: [ e: Relational #{ default.T: 'ID,NAME\\n1,Cy\\n'; }# ] ] tests: [ lost: { serializationFormat: PURE_TDSOBJECT; keys: [ 'one' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] }
              ]
            }
            Service ex::OwnData
            {
              pattern: '/OwnData'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Upper; runtime: ex::Seeded; }
              testSuites: [ s: { tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"ANN"},{"n":"BOB"}]'; }#; }# ] } ] } ]
            }
            Service ex::OwnDataOfTwo
            {
              pattern: '/OwnDataOfTwo'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Upper; runtime: ex::SeededBoth; }
              testSuites: [ s: { tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"ANN"},{"n":"BOB"}]'; }#; }# ] } ] } ]
            }
            Service ex::OwnDataByKey
            {
              pattern: '/ownByKey'; documentation: '';
              execution: Multi
              {
                query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending());
                key: 'env';
                executions['plain']: { mapping: ex::Plain; runtime: ex::Seeded; }
                executions['upper']: { mapping: ex::Upper; runtime: ex::Seeded; }
              }
              testSuites: [ s: { tests: [
                plain: { serializationFormat: PURE_TDSOBJECT; keys: [ 'plain' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] },
                upper: { serializationFormat: PURE_TDSOBJECT; keys: [ 'upper' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"ANN"},{"n":"BOB"}]'; }#; }# ] },
                wrong: { serializationFormat: PURE_TDSOBJECT; keys: [ 'upper' ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::HalfGiven
            {
              pattern: '/HalfGiven'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Plain; runtime: ex::Two; }
              testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::ByName
            {
              pattern: '/ByName'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Plain; runtime: ex::Other; }
              testSuites: [ s: { data: [ connections: [ 'ex::D': Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::ByNameOfItsStores
            {
              pattern: '/ByNameOfItsStores'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Plain; runtime: ex::Listed; }
              testSuites: [ s: { data: [ connections: [ 'ex::C': Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::ByNameOfItsStoresFirst
            {
              pattern: '/ByNameOfItsStoresFirst'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Plain; runtime: ex::ReadFirst; }
              testSuites: [ s: { data: [ connections: [ 'ex::C': Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::TwoStoresOfOneTable
            {
              pattern: '/TwoStoresOfOneTable'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Plain; runtime: ex::SameTable; }
              testSuites: [ s: { data: [ connections: [ 'ex::C': Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::TwoStoresUnlike
            {
              pattern: '/TwoStoresUnlike'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Plain; runtime: ex::Unlike; }
              testSuites: [ s: { data: [ connections: [ 'ex::C': Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            Service ex::ByNameOfItsStoresLast
            {
              pattern: '/ByNameOfItsStoresLast'; documentation: '';
              execution: Single { query: |ex::P.all()->project(~[n: x|$x.name])->sort(~n->ascending()); mapping: ex::Plain; runtime: ex::ReadLast; }
              testSuites: [ s: { data: [ connections: [ 'ex::C': Relational #{ default.T: 'ID,NAME\\n1,Ann\\n2,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"},{"n":"Bob"}]'; }#; }# ] } ] } ]
            }
            """;

    @Test
    void aTestRunsEachExecutionItIsOf() {
        String model = MODEL.replace("type: H2;", "type: " + LaneFloor.backend().type() + ";");
        List<String> verdicts;
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(model),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.SHARED,
                LaneFloor.backend().type())) {
            verdicts = Own.model(model).elements().stream().flatMap(e -> runner.run(e).stream())
                    .map(r -> r.testable() + "." + r.testId() + (r.pass() ? "" : ": " + r.reason())).toList();
        }
        assertEquals(List.of("ex::Named.t", "ex::Keyed.plain", "ex::Keyed.upper",
                "ex::Keyed.wrong: key 'upper': " + noRow("Ann"), "ex::Keyed.both: key 'upper': " + noRow("Ann"),
                "ex::Keyed.every: key 'plain': " + noRow("ANN"),
                "ex::Keyed.none: refused by name: the test's keys [other] name none of the service's executions",
                "ex::Places.one", "ex::Places.two",
                "ex::Places.lost" + noData("c", "ex::Both"), "ex::OwnData.t", "ex::OwnDataOfTwo.t", "ex::OwnDataByKey.plain",
                "ex::OwnDataByKey.upper", "ex::OwnDataByKey.wrong: key 'upper': " + noRow("Ann"),
                "ex::HalfGiven.t" + noData("e", "ex::Two"), "ex::ByName.t" + noData("d", "ex::Other"),
                "ex::ByNameOfItsStores.t", "ex::ByNameOfItsStoresFirst.t",
                "ex::TwoStoresOfOneTable.t",
                "ex::TwoStoresUnlike.t: refused by name: the test data of ex::DB, ex::DB4 holds the table T, which they"
                        + " declare with different columns", "ex::ByNameOfItsStoresLast.t"),
                verdicts);
    }

    private static String noData(String connection, String runtime) {
        return ": refused by name: the suite gives data, and none to the connection '" + connection + "' of runtime '"
                + runtime + "'";
    }

    private static String noRow(String name) {
        return "a: $[0] expected {n=" + name + "} has no equal element in the actual array (no actual element shares its"
                + " first field)";
    }
}
