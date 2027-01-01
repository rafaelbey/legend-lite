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

/** A test's JSON document takes the place of the one its runtime's model connection holds, whether the runtime names the
 *  connection or writes it in place; a mapping's test and a function's name the document's class themselves. The verdicts
 *  are legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class ServiceTestDocumentsTest {

    private static final String MODEL = """
            ###Pure
            Class js::In { first: String[1]; last: String[1]; age: Integer[0..1]; }
            Class js::Out { name: String[1]; age: Integer[0..1]; }
            function js::outs(): String[1]
            { js::Out.all()->graphFetch(#{ js::Out { name, age } }#)->serialize(#{ js::Out { name, age } }#)->from(js::M, js::Named) }
            { s ( ModelStore: ModelStore #{ js::In: ExternalFormat #{ contentType: 'application/json'; data: '[{"first":"Ann","last":"Lee","age":3},{"first":"Bob","last":"Ray"}]'; }# }#; two | outs() => (JSON) '[{"name":"Ann Lee","age":3},{"name":"Bob Ray","age":null}]'; ) }
            ###Data
            Data js::Doc { ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Cy","last":"Dow","age":5}'; }# }
            ###Mapping
            Mapping js::M
            (
              *js::Out: Pure { ~src js::In name: $src.first + ' ' + $src.last, age: $src.age }
              testSuites:
              [
                s:
                {
                  function: |js::Out.all()->graphFetch(#{ js::Out { name, age } }#)->serialize(#{ js::Out { name, age } }#);
                  tests:
                  [
                    two: { data: [ ModelStore: ModelStore #{ js::In: ExternalFormat #{ contentType: 'application/json'; data: '[{"first":"Ann","last":"Lee","age":3},{"first":"Bob","last":"Ray"}]'; }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"Ann Lee","age":3},{"name":"Bob Ray","age":null}]'; }#; }# ]; },
                    one: { data: [ ModelStore: ModelStore #{ js::In: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Cy","last":"Dow","age":5}'; }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Cy Dow","age":5}'; }#; }# ]; },
                    referred: { data: [ ModelStore: ModelStore #{ js::In: Reference #{ js::Doc }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Cy Dow","age":5}'; }#; }# ]; },
                    none: { data: [ ModelStore: ModelStore #{ js::In: ExternalFormat #{ contentType: 'application/json'; data: '[]'; }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ]; },
                    wrong: { data: [ ModelStore: ModelStore #{ js::In: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Cy","last":"Dow","age":5}'; }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"Ann Lee","age":3},{"name":"Bob Ray","age":null}]'; }#; }# ]; }
                  ];
                }
              ]
            )
            ###Connection
            JsonModelConnection js::C { class: js::In; url: 'data:application/json,{"first":"Not","last":"This"}'; }
            ###Runtime
            Runtime js::Named { mappings: [ js::M ]; connections: [ ModelStore: [ json: js::C ] ]; }
            Runtime js::InPlace { mappings: [ js::M ]; connections: [ ModelStore: [ json: #{ JsonModelConnection { class: js::In; url: 'data:application/json,{"first":"Nor","last":"This"}'; } }# ] ]; }
            ###Service
            Service js::ByName
            {
              pattern: '/ByName'; documentation: '';
              execution: Single { query: |js::Out.all()->graphFetch(#{ js::Out { name, age } }#)->serialize(#{ js::Out { name, age } }#); mapping: js::M; runtime: js::Named; }
              testSuites: [ s: { data: [ connections: [ json: ExternalFormat #{ contentType: 'application/json'; data: '[{"first":"Ann","last":"Lee","age":3},{"first":"Bob","last":"Ray"}]'; }# ] ]
                tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"Ann Lee","age":3},{"name":"Bob Ray","age":null}]'; }#; }# ] } ] } ]
            }
            Service js::Within
            {
              pattern: '/Within'; documentation: '';
              execution: Single { query: |js::Out.all()->graphFetch(#{ js::Out { name, age } }#)->serialize(#{ js::Out { name, age } }#); mapping: js::M; runtime: js::InPlace; }
              testSuites: [ s: { data: [ connections: [ json: ExternalFormat #{ contentType: 'application/json'; data: '[{"first":"Ann","last":"Lee","age":3},{"first":"Bob","last":"Ray"}]'; }# ] ]
                tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"Ann Lee","age":3},{"name":"Bob Ray","age":null}]'; }#; }# ] } ] } ]
            }
            Service js::Referred
            {
              pattern: '/Referred'; documentation: '';
              execution: Single { query: |js::Out.all()->graphFetch(#{ js::Out { name, age } }#)->serialize(#{ js::Out { name, age } }#); mapping: js::M; runtime: js::Named; }
              testSuites: [ s: { data: [ connections: [ json: Reference #{ js::Doc }# ] ]
                tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Cy Dow","age":5}'; }#; }# ] } ] } ]
            }
            ###Pure
            Class h::In { first: String[1]; }
            Class h::Out { name: String[1]; }
            Class h::P { name: String[0..1]; }
            ###Relational
            Database h::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) )
            ###Mapping
            Mapping h::M ( *h::P: Relational { ~mainTable [h::DB] T name: [h::DB] T.NAME } *h::Out: Pure { ~src h::In name: $src.first } )
            ###Connection
            RelationalDatabaseConnection h::C { store: h::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            JsonModelConnection h::J { class: h::In; url: 'data:application/json,{"first":"Own"}'; }
            ###Runtime
            Runtime h::R { mappings: [ h::M ]; connections: [ h::DB: [ c: h::C ], ModelStore: [ j: h::J ] ]; }
            ###Service
            Service h::OnlyRows { pattern: '/a'; documentation: ''; execution: Single { query: |h::P.all()->project(~[n: x|$x.name]); mapping: h::M; runtime: h::R; } testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"}]'; }#; }# ] } ] } ] }
            Service h::OnlyJson { pattern: '/b'; documentation: ''; execution: Single { query: |h::Out.all()->graphFetch(#{ h::Out { name } }#)->serialize(#{ h::Out { name } }#); mapping: h::M; runtime: h::R; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Given"}'; }#; }# ] } ] } ] }
            Service h::Both { pattern: '/c'; documentation: ''; execution: Single { query: |h::P.all()->project(~[n: x|$x.name]); mapping: h::M; runtime: h::R; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }#, c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"n":"Ann"}]'; }#; }# ] } ] } ] }
            ###Pure
            Class o::In { first: String[1]; }
            Class o::Else { first: String[1]; }
            Class o::Out { name: String[1]; }
            Class o::OutElse { name: String[1]; }
            ###Mapping
            Mapping o::M ( *o::Out: Pure { ~src o::In name: $src.first } *o::OutElse: Pure { ~src o::Else name: $src.first } )
            ###Connection
            JsonModelConnection o::J { class: o::In; url: 'data:application/json,{"first":"Own"}'; }
            ###Runtime
            Runtime o::R { mappings: [ o::M ]; connections: [ ModelStore: [ j: o::J ] ]; }
            ###Service
            Service o::Same { pattern: '/c'; documentation: ''; execution: Single { query: |o::Out.all()->graphFetch(#{ o::Out { name } }#)->serialize(#{ o::Out { name } }#); mapping: o::M; runtime: o::R; } testSuites: [ s: { data: [ connections: [ j: ModelStore #{ o::In: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"50% #1+2 café"}'; }# }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"50% #1+2 café"}'; }#; }# ] } ] } ] }
            Service o::Odd { pattern: '/d'; documentation: ''; execution: Single { query: |o::Out.all()->graphFetch(#{ o::Out { name } }#)->serialize(#{ o::Out { name } }#); mapping: o::M; runtime: o::R; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"50% #1+2 café"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"50% #1+2 café"}'; }#; }# ] } ] } ] }
            ###Pure
            Class x::In { first: String[1]; }
            Class x::Other { first: String[1]; }
            Class x::Out { name: String[1]; }
            ###Mapping
            Mapping x::M
            (
              *x::Out: Pure { ~src x::In name: $src.first }
              testSuites: [ s: { function: |x::Out.all()->graphFetch(#{ x::Out { name } }#)->serialize(#{ x::Out { name } }#); tests: [ several: { data: [ ModelStore: ModelStore #{ x::In: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"A"}'; }#, x::Other: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"B"}'; }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"A"}'; }#; }# ]; }, entries: { data: [ ModelStore: ModelStore #{ x::In: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"A"}'; }# }#, ModelStore: ModelStore #{ x::Other: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"B"}'; }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"A"}'; }#; }# ]; } ]; } ]
            )
            ###Connection
            JsonModelConnection x::J { class: x::In; url: 'data:application/json,{"first":"Named"}'; }
            XmlModelConnection x::X { class: x::Other; url: 'data:application/xml,<a/>'; }
            ###Runtime
            Runtime x::Named { mappings: [ x::M ]; connections: [ ModelStore: [ j: x::J ] ]; }
            Runtime x::InPlace { mappings: [ x::M ]; connections: [ ModelStore: [ j: #{ JsonModelConnection { class: x::In; url: 'data:application/json,{"first":"InPlace"}'; } }# ] ]; }
            Runtime x::BesideXml { mappings: [ x::M ]; connections: [ ModelStore: [ j: x::J, x: x::X ] ]; }
            ###Service
            Service x::ToXml { pattern: '/ToXml'; documentation: ''; execution: Single { query: |x::Out.all()->graphFetch(#{ x::Out { name } }#)->serialize(#{ x::Out { name } }#); mapping: x::M; runtime: x::BesideXml; } testSuites: [ s: { data: [ connections: [ x: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Given"}'; }#; }# ] } ] } ] }
            Service x::ToJsonBesideXml { pattern: '/ToJsonBesideXml'; documentation: ''; execution: Single { query: |x::Out.all()->graphFetch(#{ x::Out { name } }#)->serialize(#{ x::Out { name } }#); mapping: x::M; runtime: x::BesideXml; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Given"}'; }#; }# ] } ] } ] }
            Service x::OtherCase { pattern: '/OtherCase'; documentation: ''; execution: Single { query: |x::Out.all()->graphFetch(#{ x::Out { name } }#)->serialize(#{ x::Out { name } }#); mapping: x::M; runtime: x::Named; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/JSON'; data: '{"first":"Given"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Given"}'; }#; }# ] } ] } ] }
            Service x::SourceNamed { pattern: '/SourceNamed'; documentation: ''; execution: Single { query: |x::In.all()->graphFetch(#{ x::In { first } }#)->serialize(#{ x::In { first } }#); mapping: x::M; runtime: x::Named; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }#; }# ] } ] } ] }
            Service x::SourceInPlace { pattern: '/SourceInPlace'; documentation: ''; execution: Single { query: |x::In.all()->graphFetch(#{ x::In { first } }#)->serialize(#{ x::In { first } }#); mapping: x::M; runtime: x::InPlace; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }#; }# ] } ] } ] }
            Service x::TwoForOne { pattern: '/TwoForOne'; documentation: ''; execution: Single { query: |x::Out.all()->graphFetch(#{ x::Out { name } }#)->serialize(#{ x::Out { name } }#); mapping: x::M; runtime: x::Named; } testSuites: [ s: { data: [ connections: [ j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Given"}'; }#, j: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Second"}'; }# ] ] tests: [ t: { serializationFormat: PURE; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Given"}'; }#; }# ] } ] } ] }
            ###Pure
            Class w::P { name: String[0..1]; other: String[0..1]; }
            ###Relational
            Database w::DB ( Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) Table U (ID INTEGER PRIMARY KEY, NAME VARCHAR(32)) Join J(T.ID = U.ID) )
            ###Mapping
            Mapping w::M
            (
              *w::P: Relational { ~mainTable [w::DB] T name: [w::DB] T.NAME, other: [w::DB] @J | U.NAME }
              testSuites: [ s: { function: |w::P.all()->graphFetch(#{ w::P { name, other } }#)->serialize(#{ w::P { name, other } }#); tests: [ twoTables: { data: [ w::DB: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }#, w::DB: Relational #{ default.U: 'ID,NAME\\n1,Uno\\n'; }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Ann","other":"Uno"}'; }#; }# ]; }, sameTable: { data: [ w::DB: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }#, w::DB: Relational #{ default.U: 'ID,NAME\\n1,Uno\\n'; }#, w::DB: Relational #{ default.T: 'ID,NAME\\n1,Bob\\n'; }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Ann","other":"Uno"}'; }#; }# ]; }, sameTableLast: { data: [ w::DB: Relational #{ default.T: 'ID,NAME\\n1,Bob\\n'; }#, w::DB: Relational #{ default.U: 'ID,NAME\\n1,Uno\\n'; }#, w::DB: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"name":"Ann","other":"Uno"}'; }#; }# ]; } ]; } ]
            )
            ###Connection
            RelationalDatabaseConnection w::C { store: w::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            ###Runtime
            Runtime w::R { mappings: [ w::M ]; connections: [ w::DB: [ c: w::C ] ]; }
            ###Service
            Service w::TwoTables { pattern: '/TwoTables'; documentation: ''; execution: Single { query: |w::P.all()->project(~[name: x|$x.name, other: x|$x.other]); mapping: w::M; runtime: w::R; } testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }#, c: Relational #{ default.U: 'ID,NAME\\n1,Uno\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"Ann","other":"Uno"}]'; }#; }# ] } ] } ] }
            Service w::SameTable { pattern: '/SameTable'; documentation: ''; execution: Single { query: |w::P.all()->project(~[name: x|$x.name, other: x|$x.other]); mapping: w::M; runtime: w::R; } testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }#, c: Relational #{ default.U: 'ID,NAME\\n1,Uno\\n'; }#, c: Relational #{ default.T: 'ID,NAME\\n1,Bob\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"Ann","other":"Uno"}]'; }#; }# ] } ] } ] }
            Service w::SameTableLast { pattern: '/SameTableLast'; documentation: ''; execution: Single { query: |w::P.all()->project(~[name: x|$x.name, other: x|$x.other]); mapping: w::M; runtime: w::R; } testSuites: [ s: { data: [ connections: [ c: Relational #{ default.T: 'ID,NAME\\n1,Bob\\n'; }#, c: Relational #{ default.U: 'ID,NAME\\n1,Uno\\n'; }#, c: Relational #{ default.T: 'ID,NAME\\n1,Ann\\n'; }# ] ] tests: [ t: { serializationFormat: PURE_TDSOBJECT; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[{"name":"Ann","other":"Uno"}]'; }#; }# ] } ] } ] }
            """;

    @Test
    void theTestsDocumentIsRead() {
        String oneJson = ": refused by name: the suite's document is for a runtime of one JSON connection and no other of"
                + " the model store, which x::BesideXml is not";
        String several = ": refused by name: the test gives the model store several documents, and legend-engine reads one"
                + " alone";
        String twice = ": refused by name: the test gives the store w::DB data twice";
        String rows = ": refused by name: the test gives the table default.T rows twice";
        for (ServiceTestRunner.Sessions sessions : ServiceTestRunner.Sessions.values()) {
            try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(MODEL),
                    () -> ServiceSessions.of(LaneFloor.backend()), sessions, LaneFloor.backend().type())) {
                assertEquals(List.of("js::outs.two: refused by name: the suite gives the model store a document, and the function"
                                + " reads its runtime js::Named's own",
                        "js::M.two", "js::M.one", "js::M.referred", "js::M.none",
                        "js::M.wrong: a: $ expected array [{name=Ann Lee, age=3}, {name=Bob Ray, age=null}], got object"
                                + " {name=Cy Dow, age=5}",
                        "js::ByName.t", "js::Within.t", "js::Referred.t",
                        "h::OnlyRows.t: refused by name: the suite gives data, and none to the JSON or XML connection of"
                                + " runtime 'h::R'",
                        "h::OnlyJson.t: refused by name: the suite gives data, and none to the connection 'c' of runtime"
                                + " 'h::R'", "h::Both.t",
                        "o::Same.t: harness: NotImplementedException: a service test's data for the store ModelStore: ModelStore"
                                + " (a model store's instances) data is not implemented yet (legend-lite loads a relational"
                                + " store's rows and a model store's JSON alone; census M17)", "o::Odd.t",
                        "x::M.several" + several, "x::M.entries: refused by name: the test gives the store ModelStore data twice",
                        "x::ToXml.t" + oneJson, "x::ToJsonBesideXml.t" + oneJson, "x::OtherCase.t: harness: NotImplementedException: a service test's data for the store ModelStore:"
                                + " ExternalFormat (a document of application/JSON) data is not implemented yet (legend-lite"
                                + " loads a relational store's rows and a model store's JSON alone; census M17)",
                       
                        "x::SourceNamed.t", "x::SourceInPlace.t", "x::TwoForOne.t" + several,
                        "w::M.twoTables" + twice, "w::M.sameTable" + twice, "w::M.sameTableLast" + twice, "w::TwoTables.t",
                        "w::SameTable.t" + rows, "w::SameTableLast.t" + rows),
                        Own.model(MODEL).elements().stream().flatMap(e -> runner.run(e).stream())
                                .map(r -> r.testable() + "." + r.testId() + (r.pass() ? "" : ": " + r.reason()))
                                .toList());
            }
        }
    }

    /** legend-engine refuses it: the mapping has no set of the class (docs/register/unmapped-class-from-runtime-json.md). */
    @Test
    void aMappingsTestMayAskTheSourceClassItself() {
        String model = """
                ###Pure
                Class s::In { first: String[1]; }
                Class s::Out { name: String[1]; }
                ###Mapping
                Mapping s::M
                (
                  *s::Out: Pure { ~src s::In name: $src.first }
                  testSuites: [ s: { function: |s::In.all()->graphFetch(#{ s::In { first } }#)->serialize(#{ s::In { first } }#); tests: [ t: { data: [ ModelStore: ModelStore #{ s::In: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Ann"}'; }# }# ]; asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '{"first":"Ann"}'; }#; }# ]; } ]; } ]
                )
                """;
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(model),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.SHARED, LaneFloor.backend().type())) {
            assertEquals(List.of("s::M.t true"), Own.model(model).elements().stream().flatMap(e -> runner.run(e).stream())
                    .map(r -> r.testable() + "." + r.testId() + " " + r.pass()).toList());
        }
    }
}
