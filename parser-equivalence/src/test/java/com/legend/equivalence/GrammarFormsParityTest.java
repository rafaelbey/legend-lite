// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.equivalence;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.finos.legend.engine.language.pure.grammar.from.PureGrammarParser;
import org.finos.legend.engine.shared.core.ObjectMapperFactory;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Forms of legend-engine's grammar that no upstream test writes and Legend Studio's own models do
 * ({@code packages/legend-manual-tests}, its grammar round-trip cases), each in every place the grammar admits it and in
 * the places beside them it does not. legend-engine's parser is asked about each: a form it reads must give its JSON,
 * source information included, and a form it refuses must be refused.
 */
class GrammarFormsParityTest {

    private static final ObjectMapper MAPPER =
            ObjectMapperFactory.getNewStandardObjectMapperWithPureProtocolExtensionSupports();

    private static final String DOC = "'''\nDocumentation.\n'''\n";

    @Test
    @DisplayName("documentation before an element: a service, a function activator but Deephaven's, a data-quality "
            + "validation; nothing else outside ###Pure and ###Relational")
    void documentationBeforeAnElement() {
        String service = element("Service", "<<a::P.s>> a::S { pattern: '/x'; documentation: ''; execution: Single {"
                + " query: |1; mapping: a::M; runtime: a::R; } }");
        String activator = "function: a::f():Any[1]; ownership: Deployment { identifier: 'x' };";
        read(section("Service", DOC + service),
                section("Service", service + "\n" + DOC + service.replace("a::S", "a::T")),
                section("HostedService", DOC + "HostedService a::S { pattern: '/x'; documentation: ''; " + activator + " }"),
                section("BigQuery", DOC + "BigQueryFunction a::F { functionName: 'x'; " + activator + " }"),
                section("MemSql", DOC + "MemSqlFunction a::F { functionName: 'x'; " + activator + " }"),
                section("Snowflake", DOC + "SnowflakeApp a::F { applicationName: 'x'; " + activator + " }"),
                section("Snowflake", DOC + "SnowflakeM2MUdf a::F { udfName: 'x'; deploymentSchema: 'x';"
                        + " deploymentStage: 'x'; " + activator + " }"),
                section("FunctionJar", DOC + "FunctionJar a::F { " + activator + " }"),
                section("DataQualityValidation", DOC + "DataQualityValidation a::V { context: fromMappingAndRuntime(a::M,"
                        + " a::R); validationTree: $[ a::C{ x } ]$; }"),
                section("DataQualityValidation", DOC + "DataQualityRelationValidation a::V { query: |#>{a::DB.T}#;"
                        + " validations: [ { name: 'v'; assertion: rel|$rel->isEmpty(); type: ROW_LEVEL; } ]; }"));
        refused(section("Service", DOC + "ExecutionEnvironment a::E { executions: [ ]; }"),
                section("Service", "'Not a block.'\n" + service),
                section("Service", "'''One line.'''\n" + service),
                section("Service", DOC + DOC + service),
                section("Service", DOC),
                section("Service", DOC + service.replace("<<a::P.s>>", "{doc.doc = 'x'}")),
                section("Deephaven", DOC + "DeephavenApp a::F { applicationName: 'x'; " + activator + " }"),
                section("HostedService", "HostedService a::S { documentation: ''; " + activator + " }"),
                section("Runtime", DOC + element("Runtime", "a::R { mappings: [ ]; }")),
                section("Mapping", DOC + "Mapping a::M ( )"));
    }

    @Test
    @DisplayName("a join sequence, its joins typed and in databases of their own, reads the same in a view's filter, a "
            + "class mapping's filter and a column's navigation")
    void joinSequences() {
        List<String> read = List.of("[t::DB] @PF | [t::DB] F", "[t::DB] (INNER) @PF | [t::DB] F",
                "[t::DB](OUTER)@PF|[t::DB]F", "[t::DB] @PF > @FA | [t::DB] A", "[t::DB] @PF > (OUTER) @FA | [t::DB] A",
                "[t::DB] @PF > (OUTER) [t::DB] @FA | [t::DB] A", "[t::DB] (INNER) @PF > [t::DB] @FA | [t::DB] A");
        List<String> refused = List.of("[t::DB] (inner) @PF | [t::DB] F", "[t::DB] (LEFT) @PF | [t::DB] F",
                "[t::DB] (INNER) [t::DB] @PF | [t::DB] F", "[t::DB] (INNER) F", "[t::DB] @PF > | [t::DB] F",
                "[t::DB] @PF @FA | [t::DB] A", "[t::DB] @PF | F", "@PF | [t::DB] F");
        for (String filter : read) {
            read(database("~filter " + filter, "P.N"), mapping("~filter " + filter, "[t::DB]P.N"));
        }
        for (String filter : refused) {
            refused(database("~filter " + filter, "P.N"), mapping("~filter " + filter, "[t::DB]P.N"));
        }
        for (String column : List.of("@PF | F.T", "(INNER) @PF | F.T", "(OUTER)@PF > (INNER)@FA | A.C",
                "concat((INNER) @PF | F.T, 'x')", "(P.N)", "[t::DB] (INNER) @PF > (OUTER) [t::DB] @FA | A.C")) {
            read(database("", column), mapping("", column));
        }
        refused(database("", "@PF > | F.T"), database("", "@PF @FA | A.C"), database("", "(LEFT) @PF | F.T"));
    }

    @Test
    @DisplayName("a name: a generation's property of several parts, a diagram view's id in quotes, an element's in "
            + "quotes where an expression refers to it")
    void names() {
        for (String property : List.of("version", "generator.version", "a.b.c", "generator . version",
                "'generator.version'", "generator.'version'", "'generator'.version", "generator.import",
                "scopeElements.x")) {
            read(generation(property));
        }
        refused(generation("generator."), generation(".generator"), generation("a.1"), generation("a-b"));
        for (String id : List.of("v1", "'a view'", "'v1'", "3c4b6e3a-8a8d-4f0e-9a0e-2b8f4d6e7a10", "'a.b'", "'it\\'s'",
                "''")) {
            read(diagram(id));
        }
        refused(diagram("a.b"));
        for (String expression : List.of("t::'A Class'.all()", "t::'An Enum'.A", "t::'An Enum'.'A b'",
                "^t::'A Class'(x=1)", "t::'a function'(1)", "$a->t::'a function'()", "$a->cast(@t::'A Class')")) {
            read(function(expression));
        }
    }

    @Test
    @DisplayName("a test's value is a literal, a signed number one literal, an enumeration's value, bytes, or a list of "
            + "them: in a function's test, a service's suite and a service's legacy test")
    void testValues() {
        for (String value : List.of("1", "-1", "+1", "- 1", "-1.5", "-1.5e3", "1.0D", "'a'", "'''\na\n'''", "true",
                "%2020-01-01", "%2020-01-01T10:20:30+0000", "%10:20:30", "t::E.A", "t::'E x'.'A b'", "toBytes('ab')",
                "[]", "[1, 2]", "[-1, 2]", "[t::E.A, t::E.B]", "[toBytes('ab')]")) {
            read(functionTest(value, "1"), functionTest("1", value), suite(value), legacyTest(value));
        }
        for (String value : List.of("1 + 2", "-1 + 2", "--1", "-1.5d", "(1)", "abs(1)", "^t::C(x=1)", "%latest",
                "[[1], 2]", "[1,]")) {
            refused(functionTest(value, "1"), functionTest("1", value), suite(value), legacyTest(value));
        }
    }

    @Test
    @DisplayName("a relation class mapping's property lines nest: embedded, inlined and local ones in an embedded one")
    void relationMappingLines() {
        for (String line : List.of("b ( y: N )", "b ( y: N, +z: String[0..1]: N )",
                "b ( +z: String[0..1]: $row.N->map(c|$c->toUpper()), y: N )", "b ( c ( +z: String[1]: N ) )",
                "b ( y: N, c () Inline [s] )", "b () Inline [s]", "b ( )", "b ( y: N ), +w: Integer[*]: ID")) {
            read(relationMapping(line));
        }
        refused(relationMapping("b ( y: N, )"), relationMapping("b ( y: N ),"), relationMapping("+b ( y: N )"),
                relationMapping("+b () Inline [s]"), relationMapping("b ( y: N z: N )"));
    }

    @Test
    @DisplayName("where a form ends: a multi-line string on the line it starts on, an annotated column at its name, a "
            + "table literal at its closer")
    void ends() {
        read(function("let x = '''\na\nb'''"), function("'a'->t::g('''\na\nb''')"),
                "Class t::A\n[\n  c: $this.x == '''\na\n'''\n]\n{\n  x: String[1] = '''\nb\nc''';\n  q() { '''\na\n'''"
                        + " + $this.x }: String[1];\n}\n",
                function("#TDS{\n  a, b\n  1, 2\n}#->t::g('x')"), function("#TDS{\n  a, b\n  1, 2\n}#"));
        String profile = "Profile t::P { stereotypes: [s]; tags: [t]; }\n";
        for (String column : List.of("~<<t::P.s>> a", "~{t::P.t='v'} a", "~<<t::P.s>> 'a b'", "~[<<t::P.s>> a, b]",
                "~<<t::P.s>> a:x|$x.b", "~<<t::P.s>> a:x|$x.b:y|$y->sum()", "~a", "~a:x|$x.b")) {
            read(profile + function("$a->t::g(" + column + ")"));
        }
    }

    @Test
    @DisplayName("an expected table's span wherever it starts, on its brace's line or the next, one line or several: in a "
            + "service's test, a mapping's test and a data space's sample values")
    void expectedTables() {
        for (String table : List.of("#{ a, b; }#", "#{\n  a, b;\n}#", "#{ a, b\n  1, 2; }#", "#{\n  a, b\n  1, 2;\n}#",
                "#{a,b\n1,2;}#", "#{ a, b\n  1, 2\n  ; }#", "#{\n\n  a, b\n\n  1, 2;\n\n}#")) {
            read(section("Service", "Service t::S\n{\n  pattern: '/x';\n  documentation: '';\n  execution: Single { query:"
                            + " |1; mapping: t::M; runtime: t::R; }\n  testSuites:\n  [\n    s\n    (\n      t => Relation "
                            + table + ";\n    )\n  ]\n}"),
                    section("Mapping", "Mapping t::M\n(\n  testSuites:\n  [\n    s:\n    {\n      function: |1;\n      tests:\n"
                            + "      [\n        t: { data: [ t::DB: Reference #{ t::D }# ]; asserts: [ a: Relation " + table
                            + " ]; }\n      ];\n    }\n  ]\n)"),
                    section("DataSpace", "DataSpace t::Space\n{\n  executionContexts:\n  [\n    {\n      name: 'c';\n"
                            + "      mapping: t::M;\n      defaultRuntime: t::R;\n    }\n  ];\n  defaultExecutionContext: 'c';\n"
                            + "  executables:\n  [\n    {\n      id: 1;\n      title: 'x';\n      query: |1;\n"
                            + "      executionContextKey: 'c';\n      sampleValues: Relation " + table + ";\n    }\n  ];\n}"));
        }
    }

    @Test
    @DisplayName("a stubbed request's JSON body keeps its escapes, a plain one's are read")
    void stubbedBodies() {
        for (String pattern : List.of("EqualToJson #{ expected: '{\\\"n\\\": 1}'; }#",
                "EqualTo #{ expected: 'a\\'b'; }#", "EqualToJson #{ expected: '{}'; }#")) {
            read(section("Data", "Data t::D\n{\n  ServiceStore\n  #{\n    [\n      {\n        request: { method: POST;"
                    + " url: '/e'; bodyPatterns: [ " + pattern + " ]; };\n        response: { body: ExternalFormat #{"
                    + " contentType: 'application/json'; data: '1'; }#; };\n      }\n    ]\n  }#\n}\n"));
        }
    }

    // ---- the models the forms stand in

    /** An element's text without its section, written in two parts: no literal of it reads as a model of its own, which
     *  the census of our tests' models would refuse. */
    private static String element(String kind, String rest) {
        return kind + " " + rest;
    }

    private static String section(String section, String text) {
        return String.join("\n###", "###Pure\nClass a::C { x: String[1]; }", section + "\n" + text + "\n");
    }

    private static String database(String filter, String column) {
        return "###Relational\nDatabase t::DB\n(\n  Table P (ID INTEGER PRIMARY KEY, FID INTEGER, N VARCHAR(10))\n"
                + "  Table F (ID INTEGER PRIMARY KEY, AID INTEGER, T VARCHAR(10))\n"
                + "  Table A (ID INTEGER PRIMARY KEY, C VARCHAR(10))\n  Join PF(P.FID = F.ID)\n  Join FA(F.AID = A.ID)\n"
                + "  Filter F(F.T = 'x')\n  Filter A(A.C = 'x')\n  View V\n  (\n    " + filter + "\n    id: P.ID PRIMARY KEY,"
                + "\n    c: " + column + "\n  )\n)\n";
    }

    private static String mapping(String filter, String column) {
        return "###Pure\nClass t::C { c: String[1]; }\n###Mapping\nMapping t::M\n(\n  *t::C: Relational\n  {\n    " + filter
                + "\n    ~mainTable [t::DB]P\n    c: " + (column.startsWith("[") || column.startsWith("concat")
                || column.startsWith("(") || column.startsWith("@") ? column : "[t::DB]" + column) + "\n  }\n)\n";
    }

    private static String generation(String property) {
        return section("FileGeneration", "Avro a::G\n{\n  scopeElements: [a];\n  " + property + ": 'v1';\n}");
    }

    private static String diagram(String id) {
        String at = "    position: (0.0,0.0);\n    rectangle: (1.0,1.0);\n  }\n";
        return section("Diagram", "Diagram a::D\n{\n  classView " + id + "\n  {\n    class: a::C;\n" + at
                + "  classView v2\n  {\n    class: a::C;\n" + at + "  generalizationView\n  {\n    source: v2;\n    target: "
                + id + ";\n    points: [(0.0,0.0)];\n  }\n  propertyView\n  {\n    property: a::C.x;\n    source: " + id
                + ";\n    target: v2;\n    points: [(0.0,0.0)];\n  }\n}");
    }

    private static String function(String expression) {
        return "function t::f(a: Any[*]): Any[*]\n{\n  " + expression + "\n}\n";
    }

    private static String functionTest(String argument, String expected) {
        return "function t::f(a: Any[*]): Any[*]\n{\n  $a\n}\n{\n  test1 | f(" + argument + ") => " + expected + ";\n}\n";
    }

    private static String suite(String value) {
        return section("Service", "Service t::S\n{\n  pattern: '/x';\n  documentation: '';\n  execution: Single { query:"
                + " |1; mapping: t::M; runtime: t::R; }\n  testSuites:\n  [\n    s1:\n    {\n      data: [ ]\n      tests:"
                + " [\n        t1:\n        {\n          serializationFormat: PURE;\n          parameters: [ a = " + value
                + " ]\n          asserts: [ a1: EqualToJson #{ expected: ExternalFormat #{ contentType:"
                + " 'application/json'; data: '1'; }#; }# ]\n        }\n      ]\n    }\n  ]\n}");
    }

    private static String legacyTest(String value) {
        return section("Service", "Service t::S\n{\n  pattern: '/x';\n  documentation: '';\n  execution: Single { query:"
                + " |1; mapping: t::M; runtime: t::R; }\n  test: Single\n  {\n    data: '';\n    asserts: [ { [" + value
                + "], res: Any[1]|true } ];\n  }\n}");
    }

    private static String relationMapping(String line) {
        return "###Pure\nClass t::A { x: String[1]; b: t::B[1]; }\nClass t::B { y: String[1]; }\n###Mapping\nMapping t::M\n(\n"
                + "  *t::A: Relation\n  {\n    ~src #>{t::DB.T}#\n    x: N,\n    " + line + "\n  }\n)\n";
    }

    // ---- legend-engine's answer and lite's

    private static void read(String... models) {
        List<String> wrong = new ArrayList<>();
        for (String model : models) {
            String engine = engine(model);
            String lite = lite(model);
            if (engine.startsWith("refused") || !engine.equals(lite)) {
                wrong.add(model + "\n  legend-engine: " + engine + "\n  lite: " + lite);
            }
        }
        assertEquals(List.of(), wrong);
    }

    private static void refused(String... models) {
        List<String> wrong = new ArrayList<>();
        for (String model : models) {
            String engine = engine(model);
            String lite = lite(model);
            if (!engine.startsWith("refused") || !lite.startsWith("refused")) {
                wrong.add(model + "\n  legend-engine: " + engine + "\n  lite: " + lite);
            }
        }
        assertEquals(List.of(), wrong);
    }

    private static String engine(String model) {
        try {
            return json(MAPPER.writeValueAsString(PureGrammarParser.newInstance().parseModel(model)));
        } catch (Exception e) {
            return "refused: " + e.getMessage();
        }
    }

    private static String lite(String model) {
        try {
            return json(Surfaces.engineDocument(model));
        } catch (com.legend.parser.ParseException e) {
            return "refused: " + e.getMessage();
        } catch (java.io.IOException e) {
            throw new IllegalStateException("lite's JSON does not read back", e);
        }
    }

    /** {@code json} with its keys in one order and its nulls left out, which upstream's mapper writes and reads alike. */
    private static String json(String json) throws java.io.IOException {
        return ordered(new ObjectMapper().readTree(json)).toString();
    }

    private static JsonNode ordered(JsonNode node) {
        if (node.isObject()) {
            ObjectNode out = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
            java.util.TreeMap<String, JsonNode> fields = new java.util.TreeMap<>();
            node.fields().forEachRemaining(f -> fields.put(f.getKey(), f.getValue()));
            fields.forEach((k, v) -> {
                if (!v.isNull()) {
                    out.set(k, ordered(v));
                }
            });
            return out;
        }
        if (node.isArray()) {
            var out = com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.arrayNode();
            node.forEach(n -> out.add(ordered(n)));
            return out;
        }
        return node;
    }
}
