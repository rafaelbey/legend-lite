// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.Compiler;
import com.legend.compiler.spec.edition.Edition;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/**
 * The code a person writes in an element, a data quality rule's or a mapping's test's, is held by a compile to all that a
 * function's body of the same code is, and to no more, in each edition and in the same words: lite's edition refuses a
 * comparison across types, and its and legend-engine's hold the two rules legend-engine has of a typed body.
 */
class CodeInAnElementByEditionTest {

    private static final String MODEL = """
            ###Pure
            Class test::Trade [ positiveQty: $this.qty > 0 ] { id: Integer[1]; qty: Integer[1]; lots: Integer[0..1]; note: String[0..1]; }
            Class <<temporal.businesstemporal>> test::Desk { name: String[1]; }
            Association test::TradeDesk { desk: test::Desk[0..1]; trades: test::Trade[*]; }
            function test::f(): Any[*] { WRITTEN }
            ###Relational
            Database test::DB ( Table TRADE (ID INTEGER PRIMARY KEY, QTY INTEGER, CODE VARCHAR(20)) )
            ###Mapping
            Mapping test::M
            (
              *test::Trade: Relational { ~mainTable [test::DB] TRADE id: [test::DB] TRADE.ID, qty: [test::DB] TRADE.QTY }
            )
            ###Connection
            RelationalDatabaseConnection test::Conn { store: test::DB; type: DuckDB; specification: DuckDB { path: ''; }; auth: Test; }
            ###Runtime
            Runtime test::RT { mappings: [ test::M ]; connections: [ test::DB: [ main: test::Conn ] ]; }
            """;

    /** Where a model holds the code of a case. */
    private static final String WRITTEN = "WRITTEN";

    private static final String TRADES = "#>{test::DB.TRADE}#";
    private static final String ON_OBJECTS = "{t: test::Trade[1]|%s}";

    /** Values of two types, one never empty or both perhaps empty, a value among a column's of another type, and a dated
     *  end read with no date: each as a condition on a row or on an object, and as a function's body. */
    private static final Map<String, String> OF_A_ROW = Map.of("$x.ID == 'a'", TRADES + "->filter(x|$x.ID == 'a')",
            "$x.QTY == $x.CODE", TRADES + "->filter(x|$x.QTY == $x.CODE)",
            "$x.QTY != $x.CODE", TRADES + "->filter(x|$x.QTY != $x.CODE)",
            "$x.ID->in(" + TRADES + "->select(~[CODE]))", TRADES + "->filter(x|$x.ID->in(" + TRADES + "->select(~[CODE])))");
    private static final Map<String, String> OF_AN_OBJECT = Map.of("$x.id == 'a'", ON_OBJECTS.formatted("$t.id == 'a'"),
            "$x.lots == $x.note", ON_OBJECTS.formatted("$t.lots == $t.note"),
            "$x.desk.name == 'x'", ON_OBJECTS.formatted("$t.desk.name == 'x'"));

    @Test
    void aRuleOnARelation() {
        held(OF_A_ROW, condition -> rule("|" + TRADES + "->filter(x|" + condition + ")->from(test::RT)", "x|$x.QTY > 0", "ROW_LEVEL"));
        held(OF_A_ROW, condition -> rule("|" + TRADES + "->from(test::RT)", "x|" + condition, "ROW_LEVEL"));
        held(OF_A_ROW, condition -> rule("|" + TRADES + "->from(test::RT)", "rel|$rel->filter(x|" + condition
                + ")->assertRelationEmpty(~[ID])", "AGGREGATE"));
    }

    private static String rule(String query, String assertion, String type) {
        return "###DataQualityValidation\nDataQualityRelationValidation test::Rule { query: " + query + "; validations: [ { name: 'r';"
                + " assertion: " + assertion + "; type: " + type + "; } ]; }\n";
    }

    @Test
    void aRuleOnAClass() {
        held(OF_AN_OBJECT, condition -> "###DataQualityValidation\nDataQualityValidation test::Rule { context:"
                + " fromMappingAndRuntime(test::M, test::RT); validationTree: $[ test::Trade<positiveQty>{ id } ]$; filter: x|"
                + condition + "; }\n");
    }

    @Test
    void aMappingsTest() {
        held(OF_AN_OBJECT, condition -> """
                ###Mapping
                Mapping test::Tested
                (
                  *test::Trade: Relational { ~mainTable [test::DB] TRADE id: [test::DB] TRADE.ID, qty: [test::DB] TRADE.QTY }

                  testSuites:
                  [
                    s:
                    {
                      function: |test::Trade.all()->filter(x|WRITTEN)->project(~[id: x|$x.id]);
                      tests:
                      [
                        t:
                        {
                          data: [ test::DB: Relational #{ default.TRADE: 'ID,QTY\\n1,1\\n'; }# ];
                          asserts: [ a: EqualToJson #{ expected: ExternalFormat #{ contentType: 'application/json'; data: '[]'; }#; }# ];
                        }
                      ];
                    }
                  ]
                )
                """.replace(WRITTEN, condition));
    }

    /** A service's post validation takes a program for each parameter of its query. */
    @Test
    void aServicesPostValidation() {
        held(Stream.of("1 == 'a'", "test::Trade.all()->filter(x|$x.lots == $x.note)->size() == 0").collect(Collectors.toMap(
                code -> code, code -> code)), condition -> """
                ###Service
                Service test::S
                {
                  pattern: '/s';
                  documentation: '';
                  autoActivateUpdates: true;
                  execution: Single { query: {b: Boolean[1]|test::Trade.all()->project(~[id: x|$x.id])}; mapping: test::M; runtime: test::RT; }
                  postValidations: [ { description: 'd'; params: [ |WRITTEN ]; assertions: [ ]; } ]
                }
                """.replace(WRITTEN, condition));
    }

    /** An ingest's barrier is checked in lite's edition alone: neither upstream compiler has one. */
    @Test
    void anIngestsBarrier() {
        held(Map.of("$x.batch_id->toOne() == 'a'", TRADES + "->filter(x|$x.ID == 'a')"), condition -> """
                ###Lakehouse
                Ingest test::Trades Snapshot<CSV> writeMode=BatchMilestoned [ TRADES( ID: Int, QTY: Int ) pk=[ ID ]; ]
                Ingest test::Views barrier={latest | $latest->filter(x|WRITTEN)->size() == 0}
                [ V( |#I{test::Trades.TRADES}#->latest()->select(~[ID]) ) pk=[ ID ] writeMode=BatchMilestoned; ]
                """.replace(WRITTEN, condition));
    }

    /** Writes an element round a condition. */
    private interface Written {
        String around(String condition);
    }

    /** Each of {@code codes}, a condition and the function's body that says the same, is refused in the element as in the
     *  function, or in neither. */
    private static void held(Map<String, String> codes, Written element) {
        List<Executable> asked = new ArrayList<>();
        codes.forEach((condition, body) -> {
            for (Edition edition : Edition.values()) {
                asked.add(() -> assertEquals(said(MODEL.replace(WRITTEN, body), edition), said(MODEL.replace(WRITTEN, "1")
                        + element.around(condition), edition), condition + ", " + edition));
            }
            asked.add(() -> assertEquals(1, said(MODEL.replace(WRITTEN, body), Edition.LITE).size(), condition));
        });
        assertAll(asked);
    }

    private static List<String> said(String model, Edition edition) {
        return Compiler.compileFailures(model, edition).stream().map(e -> String.valueOf(e.getMessage())).toList();
    }
}
