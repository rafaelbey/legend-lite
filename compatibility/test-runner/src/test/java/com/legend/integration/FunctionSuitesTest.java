// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.compat.ServiceTestRunner;
import com.legend.compiler.NameResolver;
import com.legend.testing.LaneFloor;
import com.legend.testing.Own;
import java.util.List;
import org.junit.jupiter.api.Test;

/** A function's own tests run its body on the runtime it names, over the data the suite gives, and answer
 *  legend-engine's {@code RAW} format. The verdicts are legend-engine's. */
@org.junit.jupiter.api.extension.ExtendWith(LaneFloor.class)
class FunctionSuitesTest {

    private static final String MODEL = """
            ###Pure
            import fn::*;
            Enum fn::Size { BIG, SMALL }
            Class fn::P { name: String[1]; age: Integer[0..1]; }
            function fn::add(a: Integer[1], b: Integer[1]): Integer[1] { $a + $b }
            { three | add(1, 2) => 3; wrong | add(1, 2) => 4; float | add(1, 2) => 3.0; }
            function fn::greet(n: String[1]): String[1] { 'Hello ' + $n }
            { hi | greet('Ann') => 'Hello Ann'; }
            function fn::isBig(n: Integer[1]): Boolean[1] { $n > 10 }
            { no | isBig(3) => false; yes | isBig(30) => true; }
            function fn::kind(n: Number[1]): String[1] { 'number' }
            function fn::kind(n: Integer[1]): String[1] { 'integer' }
            function fn::kind(n: String[0..1]): String[1] { 'may be empty' }
            function fn::kind(n: String[1]): String[1] { 'one' }
            function fn::byType(n: Number[1]): String[1] { kind($n) }
            { is | byType(1) => 'number'; isNot | byType(1) => 'integer'; }
            function fn::byMany(n: String[0..1]): String[1] { kind($n) }
            { is | byMany('a') => 'may be empty'; isNot | byMany('a') => 'one'; }
            function fn::three(): Integer[1] { 3 }
            { text | three() => '3'; json | three() => (JSON) '3'; is | three() => 3; }
            function fn::yes(): Boolean[1] { true }
            { text | yes() => 'true'; json | yes() => (JSON) 'true'; }
            function fn::exact(): Decimal[1] { 1.5D }
            { float | exact() => 1.5; }
            function fn::size(): fn::Size[1] { fn::Size.BIG }
            { text | size() => 'BIG'; }
            function fn::written(): String[1] { '{"a":1}' }
            { json | written() => (JSON) '{"a":1}'; text | written() => '{"a":1}'; other | written() => (JSON) '{"a":2}'; }
            function fn::word(): String[1] { 'abc' }
            { quoted | word() => (JSON) '"abc"'; bare | word() => 'abc'; number | word() => 3; }
            function fn::words(): String[*] { ['a','b'] }
            { json | words() => (JSON) '["a","b"]'; }
            function fn::half(n: Float[1]): Float[1] { $n / 2.0 }
            { h | half(3.0) => 1.5; }
            function fn::over(n: Integer[1]): String[1] { 'integer' }
            { i | over(1) => 'integer'; }
            function fn::over(n: String[1]): String[1] { 'string' }
            { s | over('1') => 'string'; }
            function fn::named(n: String[0..1]): meta::pure::tds::TabularDataSet[1]
            { P.all()->filter(p|$p.name == $n)->project([p|$p.name, p|$p.age], ['name','age'])->from(fn::M, fn::RT) }
            { fn::DB: fn::Rows; one | named('Ann') => (JSON) '[{"name":"Ann","age":3}]'; null | named('Bob') => (JSON) '[{"name":"Bob","age":null}]'; none | named('Zed') => (JSON) '[]'; }
            function fn::among(ns: String[*]): meta::pure::metamodel::relation::Relation<(name:String, age:Integer)>[1]
            { P.all()->filter(p|$p.name->in($ns))->project(~[name: p|$p.name, age: p|$p.age])->from(fn::M, fn::RT) }
            { named
              (
                fn::DB: Relational #{ default.P: 'NAME,AGE\\nAnn,3\\nBob,\\nCy,5\\n'; }#;
                two | among(['Ann','Bob']) => (JSON) '[{"name":"Ann","age":3},{"name":"Bob","age":null}]';
                swapped | among(['Ann','Cy']) => (JSON) '[{"name":"Cy","age":5},{"name":"Ann","age":3}]';
                bad | among(['Ann']) => (JSON) '[{"name":"Ann","age":4}]';
                nobody | among([]) => (JSON) '[]';
              )
            }
            function fn::graph(): String[1] { P.all()->graphFetch(#{ fn::P { name, age } }#)->serialize(#{ fn::P { name, age } }#)->from(fn::M, fn::RT) }
            { s ( fn::DB: fn::Rows; g | graph() => (JSON) '[{"name":"Ann","age":3},{"name":"Bob","age":null}]'; ) }
            function fn::none(): Integer[1] { 7 }
            { s ( fn::DB: fn::Rows; c | none() => 7; ) }
            ###Relational
            Database fn::DB ( Table P (NAME VARCHAR(20) PRIMARY KEY, AGE INTEGER) )
            ###Data
            Data fn::Rows { Relational #{ default.P: 'NAME,AGE\\nAnn,3\\nBob,\\n'; }# }
            ###Mapping
            Mapping fn::M ( *fn::P: Relational { ~mainTable [fn::DB] P name: [fn::DB] P.NAME, age: [fn::DB] P.AGE } )
            ###Connection
            RelationalDatabaseConnection fn::C { store: fn::DB; type: H2; specification: LocalH2 {}; auth: DefaultH2; }
            ###Runtime
            Runtime fn::RT { mappings: [ fn::M ]; connections: [ fn::DB: [ c: fn::C ] ]; }
            """;

    private static List<String> verdicts(String model) {
        try (ServiceTestRunner runner = new ServiceTestRunner(Compiler.compileModel(model),
                () -> ServiceSessions.of(LaneFloor.backend()), ServiceTestRunner.Sessions.SHARED,
                LaneFloor.backend().type())) {
            return NameResolver.resolve(Own.model(model)).elements().stream().flatMap(e -> runner.run(e).stream())
                    .map(r -> r.testable() + "." + r.suiteId() + "." + r.testId() + (r.pass() ? "" : ": " + r.reason()))
                    .toList();
        }
    }

    @Test
    void eachTestRunsTheFunctionWithItsValues() {
        assertEquals(List.of("fn::add.default.three",
                "fn::add.default.wrong: default: expected:4, Found : 3",
                "fn::add.default.float: default: expected:3.0, Found : 3",
                "fn::greet.default.hi", "fn::isBig.default.no", "fn::isBig.default.yes",
                "fn::byType.default.is", "fn::byType.default.isNot: default: expected:integer, Found : number",
                "fn::byMany.default.is", "fn::byMany.default.isNot: default: expected:one, Found : may be empty",
                "fn::three.default.text: default: expected:3, Found : 3",
                "fn::three.default.json: default: the function answers no String of JSON, but 3", "fn::three.default.is",
                "fn::yes.default.text: default: expected:true, Found : true",
                "fn::yes.default.json: default: the function answers no String of JSON, but true",
                "fn::exact.default.float: default: expected:1.5, Found : 1.5",
                "fn::size.default.text: default: expected:BIG, Found : BIG",
                "fn::written.default.json", "fn::written.default.text",
                "fn::written.default.other: default: $.a expected 2, got 1",
                "fn::word.default.quoted: default: the function's String, read as JSON, does not parse: For input"
                        + " string: \"\"",
                "fn::word.default.bare", "fn::word.default.number: default: expected:3, Found : abc",
                "fn::words.default.json: default: the function answers no String of JSON, but [\"a\",\"b\"]",
                "fn::half.default.h",
                "fn::over.default.i", "fn::over.default.s",
                "fn::named.default.one", "fn::named.default.null", "fn::named.default.none",
                "fn::among.named.two", "fn::among.named.swapped",
                "fn::among.named.bad: default: $[0] expected {name=Ann, age=4} has no equal element in the actual array"
                        + " (nearest actual {name=Ann, age=3} differs: $[0].age expected 4, got 3)",
                "fn::among.named.nobody", "fn::graph.s.g", "fn::none.s.c"), verdicts(MODEL));
    }

    /** What the suite's data would have to take the place of, or has no place in, is refused by name. */
    @Test
    void dataTheRuntimeCannotTakeIsRefused() {
        String own = MODEL.replace("specification: LocalH2 {};",
                "specification: LocalH2 { testDataSetupCSV: 'default\\nP\\nNAME,AGE\\nOwn,1\\n'; };");
        assertEquals("fn::graph.s.g: refused by name: the suite gives data, and a connection of the function's runtime"
                + " fn::RT declares test data of its own, which would be loaded beside it", of(own, "fn::graph"));
        String elsewhere = MODEL.replace("{ s ( fn::DB: fn::Rows; g |", "{ s ( fn::Other: fn::Rows; g |")
                + "###Relational\nDatabase fn::Other ( Table P (NAME VARCHAR(20) PRIMARY KEY, AGE INTEGER) )\n";
        assertEquals("fn::graph.s.g: refused by name: the suite gives data to fn::Other, which the function's runtime"
                + " fn::RT does not bind", of(elsewhere, "fn::graph"));
    }

    private static String of(String model, String function) {
        return verdicts(model).stream().filter(v -> v.startsWith(function + ".")).findFirst().orElseThrow();
    }
}
