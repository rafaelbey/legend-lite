// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import com.legend.door.Parse;
import com.legend.protocol.Protocol;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * What a compile says of a data quality rule: legend-engine's answers in every edition (legend-pure has no such
 * element), and in lite's edition also what legend-engine lets pass and then runs without, or refuses only when it
 * writes the rule's query.
 */
class DataQualityRulesByEditionTest {

    private static final String MODEL = """
            ###Pure
            Class test::Product [ coded: $this.code != '' ] { code: String[1]; }
            Class test::Trade extends test::Product [ positiveQty: $this.qty > 0 ] { id: Integer[1]; qty: Integer[1]; book: test::Book[0..1]; }
            Class test::Book [ named: $this.name != '' ] { name: String[1]; }
            ###Relational
            Database test::DB
            (
                Table TRADE (ID INTEGER PRIMARY KEY, QTY INTEGER, CODE VARCHAR(20), PRICE DOUBLE, AMT DECIMAL(10,2), DIGEST VARCHAR(32), BOOK_ID INTEGER)
                Table COPY (ID INTEGER PRIMARY KEY, QTY VARCHAR(20), CODE VARCHAR(20), PRICE INTEGER, AMT INTEGER, DIGEST INTEGER, BOOK_ID INTEGER)
                Table SUMMED (ID INTEGER PRIMARY KEY, QTY VARCHAR(20), DIGEST VARCHAR(32))
                Table BOOK (ID INTEGER PRIMARY KEY, NAME VARCHAR(20))
                Join TradeBook(TRADE.BOOK_ID = BOOK.ID)
            )
            ###Mapping
            Mapping test::M
            (
                test::Trade: Relational { ~mainTable [test::DB] TRADE id: [test::DB] TRADE.ID, qty: [test::DB] TRADE.QTY, code: [test::DB] TRADE.CODE, book: [test::DB] @TradeBook }
                test::Book: Relational { ~mainTable [test::DB] BOOK name: [test::DB] BOOK.NAME }
            )
            ###Connection
            RelationalDatabaseConnection test::Conn { store: test::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }
            ###Runtime
            Runtime test::RT { mappings: [ test::M ]; connections: [ test::DB: [ main: test::Conn ] ]; }
            ###DataSpace
            DataSpace test::Space { executionContexts: [ { name: 'main'; mapping: test::M; defaultRuntime: test::RT; } ]; defaultExecutionContext: 'main'; }
            ###DataQualityValidation
            """;

    /** A model of legend-engine's own test, and the sentence it is refused with; none where it compiles. */
    private record Case(String name, String model, String refusal) {
    }

    /** Where both refuse and lite says it in its own words: a column a function's call names, as it words any such
     *  mistake, and a rule that names nothing, which legend-engine says as a broken constraint of its own metamodel. */
    private static final Map<String, String> LITES_WORDS = Map.of(
            "testRootClassEmptyTree", "names a property to show or a constraint of the class: this one names neither",
            "testRowsWithNegativeValueWhenColumnNotFound", "unknown column 'ied' in (id:Integer[0..1], other:String[0..1])",
            "testRowsWithNegativeValueWhenColumnNotNumber", "column 'other' has type String but the constraint requires Number",
            "testRowsWithColumnLongerThanWhenColumnNotString", "column 'id' has type Integer but the constraint requires String");

    @Test
    void legendEnginesOwnCompilerTestsAnswerTheSameInEveryEdition() throws IOException {
        List<Executable> asked = new ArrayList<>();
        for (Case c : legendEnginesCases()) {
            for (Edition edition : Edition.values()) {
                asked.add(() -> said(c.name(), c.model(), edition, LITES_WORDS.getOrDefault(c.name(), c.refusal())));
            }
        }
        assertAll(asked);
    }

    @Test
    void everyEditionRefusesWhatLegendEnginesCompilerRefuses() {
        String tree = "validationTree: $[ test::Trade<positiveQty>{ id } ]$;";
        String on = "context: fromMappingAndRuntime(test::M, test::RT); ";
        List<Executable> asked = new ArrayList<>();
        for (Case c : List.of(
                onAClass("no such class", on + "validationTree: $[ test::Nope<positiveQty>{ id } ]$;", "Can't find class 'test::Nope'"),
                onAClass("no such mapping", "context: fromMappingAndRuntime(test::Nope, test::RT); " + tree, "Can't find mapping 'test::Nope'"),
                onAClass("no such runtime", "context: fromMappingAndRuntime(test::M, test::Nope); " + tree, "Can't find runtime 'test::Nope'"),
                onAClass("no such data space", "context: fromDataSpace(test::Nope, 'main'); " + tree, "Can't find data space 'test::Nope'"),
                onAClass("a property the class has not", on + "validationTree: $[ test::Trade<positiveQty>{ nope } ]$;", "nope"),
                onAClass("a filter that does not type", on + tree + " filter: t|$t.nope > 1;", "nope"),
                onARelation("a query that gives no relation", "|1 + 1", row("$row.QTY > 0"), "Relation expected from lambda"),
                onARelation("a column the rows have not", trades(), row("$row.NOPE > 0"), "NOPE"),
                onARelation("a name written twice", trades(), row("$row.QTY > 0") + ", " + row("$row.ID > 0"), "Duplicated validation 'r'"),
                onARelation("a row rule of two parameters", trades(), "{ name: 'r'; assertion: {row, other|$row.QTY > 0}; type: ROW_LEVEL; }",
                        "Assertion should have one input param!2"),
                compared("a key written twice", "COPY", "keys: [ID, id];", "Duplicate keys column(s) found: [id]"),
                compared("a compared column written twice", "COPY", "keys: [ID]; columnsToCompare: [CODE, CODE];",
                        "Duplicate columnsToCompare column(s) found: [CODE]"),
                compared("a suite with no test", "COPY", "keys: [ID]; columnsToCompare: [CODE]; testSuites: [ s: { tests: [ ] } ]",
                        "DataQualityRelationComparison TestSuites should have at least 1 test"))) {
            for (Edition edition : Edition.values()) {
                asked.add(() -> said(c.name(), c.model(), edition, c.refusal()));
            }
        }
        assertAll(asked);
    }

    /** Refused at compile in lite's edition; in the others the model compiles, and the rule's first run refuses it. */
    @Test
    void litesEditionRefusesWhatLegendEngineLetsPass() {
        String on = "context: fromMappingAndRuntime(test::M, test::RT); ";
        List<Executable> asked = new ArrayList<>();
        for (Case c : List.of(
                onAClass("a constraint the class has not", on + "validationTree: $[ test::Trade<positivQty>{ id } ]$;",
                        "The class 'test::Trade' has no constraint 'positivQty'"),
                onAClass("a constraint below the class", on + "validationTree: $[ test::Trade<positiveQty>{ id, book<named>{ name } } ]$;",
                        "Nested constraints are not currently supported!"),
                onAClass("a context the data space has not", "context: fromDataSpace(test::Space, 'other');"
                        + " validationTree: $[ test::Trade<positiveQty>{ id } ]$;", "The data space 'test::Space' has no execution context 'other'"),
                onAClass("a filter that gives no Boolean", on + "validationTree: $[ test::Trade<positiveQty>{ id } ]$; filter: t|$t.qty;",
                        "The filter of a rule on a class takes one object and gives a Boolean: this one takes 1 and gives Integer"),
                compared("a text against a number", "COPY", "keys: [ID]; columnsToCompare: [QTY];",
                        "The comparison holds 'QTY' of the source, which is Integer, against 'QTY' of the target, which is String"),
                compared("a Float against a whole number", "COPY", "keys: [ID]; columnsToCompare: [PRICE];",
                        "The comparison holds 'PRICE' of the source, which is Float, against 'PRICE' of the target, which is Integer"),
                compared("every column, one of two types", "COPY", "keys: [ID];",
                        "The comparison holds 'QTY' of the source, which is Integer, against 'QTY' of the target, which is String"),
                compared("a key of two types", "COPY", "keys: [QTY]; columnsToCompare: [CODE];",
                        "The comparison holds 'QTY' of the source, which is Integer, against 'QTY' of the target, which is String"),
                compared("a digest that is no text", "COPY", "keys: [ID];", "MD5Hash { targetHashColumn: DIGEST; }",
                        "The comparison holds 'DIGEST' of the source, which is String, against 'DIGEST' of the target, which is Integer"))) {
            for (Edition edition : Edition.values()) {
                asked.add(() -> said(c.name(), c.model(), edition, edition == Edition.LITE ? c.refusal() : ""));
            }
        }
        assertAll(asked);
    }

    /** A model given as records alone can hold a rule with no validation: the grammar asks for one. */
    @Test
    void aRuleWithNoValidationIsLitesEditionsToRefuse() {
        Protocol.PureModelContextData written = Parse.engineRecords(onARelation("", trades(), row("$row.QTY > 0"), "").model());
        Protocol.PureModelContextData model = new Protocol.PureModelContextData(written.elements().stream()
                .map(e -> e instanceof Protocol.PDataQualityRelationValidation v ? new Protocol.PDataQualityRelationValidation(
                        v.pkg(), v.name(), v.stereotypes(), v.taggedValues(), v.query(), List.of(), v.testSuites(),
                        v.sourceInformation()) : e).toList(), written.serializer(), written.origin());
        for (Edition edition : Edition.values()) {
            said("no validation", Compiler.compileFailures(model, edition), edition, edition == Edition.LITE
                    ? "Expect at least one validation to exist on data quality validation" : "");
        }
    }

    @Test
    void aRulesCodeWrittenWithoutItsBarIsALambdaOfNoParameter() {
        Protocol.PureModelContextData written = Parse.engineRecords(onARelation("", trades(), "{ name: 'r'; assertion: 1 == 1; }",
                "").model() + "DataQualityValidation test::Filtered { context: fromMappingAndRuntime(test::M, test::RT);"
                + " validationTree: $[ test::Trade{ id } ]$; filter: true; }\n");
        assertEquals(List.of(0, 0), written.elements().stream().flatMap(e -> switch (e) {
            case Protocol.PDataQualityRelationValidation v -> Stream.of(v.validations().get(0).assertion().parameters().size());
            case Protocol.PDataQualityValidation v -> Stream.of(Objects.requireNonNull(v.filter()).parameters().size());
            default -> Stream.<Integer>empty();
        }).toList());
    }

    @Test
    void whereARuleRunsIsOneOfTwoForms() {
        String tree = " validationTree: $[ test::Trade{ id } ]$;";
        for (Case c : List.of(
                onAClass("another form", "context: fromElsewhere(test::M, test::RT);" + tree, "Unexpected token 'fromElsewhere'"),
                onAClass("no runtime", "context: fromMappingAndRuntime(test::M);" + tree, "COMMA"),
                onAClass("a context that is no text", "context: fromDataSpace(test::Space, main);" + tree, "STRING"),
                onARelation("no validation", trades(), "", "BRACE_OPEN"))) {
            said(c.name(), c.model(), Edition.ENGINE, c.refusal());
        }
    }

    @Test
    void aSoundRuleCompilesInEveryEdition() {
        List<Executable> asked = new ArrayList<>();
        for (Case c : List.of(
                onAClass("a constraint of a class above", "context: fromDataSpace(test::Space, 'main');"
                        + " validationTree: $[ test::Trade<coded, positiveQty>{ id, book{ name } } ]$; filter: t|$t.qty < 100;", ""),
                onAClass("no constraint, a property to show", "context: fromMappingAndRuntime(test::M, test::RT);"
                        + " validationTree: $[ test::Trade{ id } ]$;", ""),
                onARelation("a rule on rows and one on the whole", trades(), row("$row.QTY > 0")
                        + ", { name: 'w'; assertion: rel|$rel->rowsWithEmptyColumn(~CODE)->assertRelationEmpty(~[ID]); }", ""),
                compared("a decimal against a whole number, both exact", "COPY", "keys: [ID]; columnsToCompare: [AMT];", ""),
                compared("columns of two types, not compared where each side has a digest of its own", "SUMMED", "keys: [ID];",
                        "MD5Hash { sourceHashColumn: DIGEST; targetHashColumn: DIGEST; }", ""))) {
            for (Edition edition : Edition.values()) {
                asked.add(() -> said(c.name(), c.model(), edition, ""));
            }
        }
        assertAll(asked);
    }

    @Test
    void aBrokenRuleStopsNoQueryThatDoesNotReachIt() {
        String model = onAClass("broken", "context: fromMappingAndRuntime(test::Nope, test::Nope);"
                + " validationTree: $[ test::Nope<nope>{ nope } ]$;", "").model();
        assertTrue(Compiler.query(Compiler.compileModel(model), "|test::Trade.all()->project(~[id: t|$t.id])").plan("test::RT")
                .sql().contains("TRADE"));
    }

    private static void said(String name, String model, Edition edition, String expected) {
        said(name, Compiler.compileFailures(model, edition), edition, expected);
    }

    private static void said(String name, List<RuntimeException> found, Edition edition, String expected) {
        if (expected.isEmpty()) {
            assertEquals(List.of(), found, name + ", " + edition);
            return;
        }
        assertEquals(1, found.size(), name + ", " + edition + ", is refused once: " + found);
        assertTrue(String.valueOf(found.get(0).getMessage()).contains(expected), name + ", " + edition + ", is refused with '"
                + expected + "', got '" + found.get(0).getMessage() + "'");
    }

    private static Case onAClass(String name, String body, String refusal) {
        return new Case(name, MODEL + "DataQualityValidation test::Rule { " + body + " }\n", refusal);
    }

    private static Case onARelation(String name, String query, String validations, String refusal) {
        return new Case(name, MODEL + "DataQualityRelationValidation test::Rule { query: " + query + "; validations: [ "
                + validations + " ]; }\n", refusal);
    }

    private static Case compared(String name, String target, String columns, String refusal) {
        return compared(name, target, columns, "MD5Hash", refusal);
    }

    private static Case compared(String name, String target, String columns, String strategy, String refusal) {
        return new Case(name, MODEL + "DataQualityRelationComparison test::Rule { source: |#>{test::DB.TRADE}#->from(test::RT);"
                + " target: |#>{test::DB." + target + "}#->from(test::RT); strategy: " + strategy + "; " + columns + " }\n", refusal);
    }

    private static String trades() {
        return "|#>{test::DB.TRADE}#->from(test::RT)";
    }

    private static String row(String condition) {
        return "{ name: 'r'; assertion: row|" + condition + "; type: ROW_LEVEL; }";
    }

    private static List<Case> legendEnginesCases() throws IOException {
        String text;
        try (InputStream in = Objects.requireNonNull(DataQualityRulesByEditionTest.class.getResourceAsStream(
                "/data-quality/legend-engine-compile-tests.txt"))) {
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        List<Case> cases = new ArrayList<>();
        String shared = "";
        for (String part : text.split("(?m)^=== ")) {
            int end = part.indexOf('\n');
            String name = part.substring(0, end);
            String rest = part.substring(end + 1);
            if (name.equals("shared")) {
                shared = rest;
            } else if (!shared.isEmpty()) {
                String refusal = "";
                if (rest.startsWith("refused: ")) {
                    refusal = rest.substring("refused: ".length(), rest.indexOf('\n'));
                    rest = rest.substring(rest.indexOf('\n') + 1);
                }
                cases.add(new Case(name, rest.startsWith("...\n") ? shared + rest.substring(4) : rest, refusal));
            }
        }
        assertEquals(39, cases.size(), "the cases of legend-engine's own test");
        return cases;
    }
}
