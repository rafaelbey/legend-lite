// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.Compiler;
import com.legend.exec.Sessions;
import com.legend.executionplan.PlanJson;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.protocol.ProtocolEmitter;
import com.legend.protocol.ProtocolReader;
import com.legend.protocol.PureComposer;
import com.legend.protocol.SourceInformation;
import com.legend.protocol.spec.CBoolean;
import com.legend.protocol.spec.CDate;
import com.legend.protocol.spec.CDecimal;
import com.legend.protocol.spec.CFloat;
import com.legend.protocol.spec.CInteger;
import com.legend.protocol.spec.CLatestDate;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.CTime;
import com.legend.protocol.spec.DataProductAccessor;
import com.legend.protocol.spec.EnumValue;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testing.Lean;
import com.legend.values.PureDateLiteral;
import com.legend.values.PureTimeLiteral;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A data product's access point read as a relation, {@code #P{product.accessPoint}#}
 * (docs/designs/2026-12-18-querying-data-products.md, item 1 and the proof's core part; register:
 * data-product-shape): parsed at every door, legend-pure's legacy graph fetch rooted at a class named {@code P}
 * unchanged at the platform door; compiled and run on DuckDB, its rows its function's and a query on it composed as on
 * the function's relation, in the same SQL; an access point with a target served only on a runtime of that engine;
 * what is no access point's read refused by name; legend-studio's JSON read, and the engine's form of it written back
 * byte for byte (Studio's {@code multiplicity} key, [1], is read and not written back).
 */
class DataProductAccessorTest {

    private static final TestBackend DUCKDB = TestBackends.of(DatabaseType.DuckDB);

    private static final String MODEL = """
            ###Relational
            Database m::DB
            (
              Table T (ID INTEGER PRIMARY KEY, NAME VARCHAR(10), N INTEGER)
              Table U (ID INTEGER PRIMARY KEY, NAME VARCHAR(10), N INTEGER)
              Table Q (ID INTEGER PRIMARY KEY, DAY DATE, CLIENT VARCHAR(10), SIDE VARCHAR(4), PRICE DOUBLE)
            )

            ###Connection
            RelationalDatabaseConnection m::Conn
            {
              store: m::DB; type: DuckDB;
              specification: LocalH2 { testDataSetupCSV: 'default\\nT\\nID,NAME,N\\n1,a,1\\n2,b,5\\n3,c,7\\n-\\ndefault\\nQ\\nID,DAY,CLIENT,SIDE,PRICE\\n1,2026-12-21,C1,BUY,1.5\\n2,2026-12-22,C1,SELL,2.5\\n3,2026-12-22,C2,BUY,0.25\\n'; };
              auth: DefaultH2;
            }
            RelationalDatabaseConnection m::Empty { store: m::DB; %s }

            ###Pure
            Enum m::Side { BUY, SELL }
            Class m::Person { id: Integer[1]; name: String[0..1];
              peers() {#P{m::Product.allOnDuckDb}#->size()}: Integer[1];
              slowPeers() {#P{m::Product.onDeephaven}#->size()}: Integer[1]; }
            Class m::Slow { id: Integer[1]; name: String[0..1]; }

            function m::viaF(): meta::pure::metamodel::relation::Relation<Any>[1]
            {
              #P{m::Product.loop}#
            }
            function m::people(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{m::Product.onDuckDb}# }
            function m::slow(): meta::pure::metamodel::relation::Relation<Any>[1] { #P{m::Product.onDeephaven}# }
            function m::duckDbs(): FunctionDefinition<{->meta::pure::metamodel::relation::Relation<Any>[1]}>[1]
            {
              {|#P{m::Product.onDuckDb}#}
            }
            function m::deephavens(): FunctionDefinition<{->meta::pure::metamodel::relation::Relation<Any>[1]}>[1]
            {
              {|#P{m::Product.onDeephaven}#}
            }

            ###Mapping
            Mapping m::M
            (
              *m::Person: Relation { ~func m::people():Relation<Any>[1] id: ID, name: NAME }
              *m::Slow: Relation { ~func m::slow():Relation<Any>[1] id: ID, name: NAME }
            )

            ###Runtime
            Runtime m::RT { mappings: [m::M]; connections: [ m::DB: [ c: m::Conn ] ]; }
            Runtime m::Unlanded { mappings: []; connections: [ m::DB: [ c: m::Empty ] ]; }

            ###DataProduct
            DataProduct m::Product
            {
              accessPoints: [
                big ('Rows with N above 1') [
                  everyone: LH(|#>{m::DB.T}#->filter(r|$r.N > 1))
                ],
                served [
                  onDuckDb: LH(DuckDB, |#>{m::DB.T}#->select(~[ID, NAME])),
                  allOnDuckDb: LH(DuckDB, |#>{m::DB.T}#),
                  onDeephaven: LH(Deephaven, |#>{m::DB.T}#)
                ],
                odd [
                  notARelation: LH(|1),
                  itself: LH(|#P{m::Product.itself}#->limit(1)),
                  composed: LH(|#P{m::Product.everyone}#->select(~[ID])),
                  loop: LH(|m::viaF()->limit(1)),
                  x: LH(|#>{m::DB.T}#->filter(r|$r.N > 5))
                ],
                again [
                  x: LH(|#>{m::DB.T}#->filter(r|$r.N > 1)),
                  'x (above)': LH(n: Integer[1]|#P{m::Product.above($n)}#->select(~[ID]))
                ],
                given [
                  positions: LH({day: StrictDate[1], client: String[1]|
                    #>{m::DB.Q}#->filter(r|$r.DAY == $day && $r.CLIENT == $client)}),
                  since: LH(day: Date[1]|#>{m::DB.Q}#->filter(r|$r.DAY >= $day)),
                  above: LH(n: Integer[1]|#>{m::DB.T}#->filter(r|$r.N > $n)),
                  less: LH(n: Integer[1]|#>{m::DB.T}#->extend(~M: r|$r.ID - $n)->select(~[ID, M])),
                  priced: LH(p: Number[1]|#>{m::DB.Q}#->filter(r|$r.PRICE > $p)),
                  named: LH(names: String[*]|#>{m::DB.T}#->filter(r|$r.NAME->in($names))),
                  sided: LH(side: m::Side[1]|#>{m::DB.Q}#->filter(r|$r.SIDE == $side.name)),
                  either: LH(first: Boolean[1]|if($first, |#>{m::DB.T}#, |#>{m::DB.U}#)),
                  untyped: LH(n|#>{m::DB.T}#->filter(r|$r.N > $n)),
                  outside: LH(|#>{m::DB.T}#->filter(r|$r.N > $n)),
                  through: LH(n: Integer[1]|#P{m::Product.above($n)}#->select(~[ID]))
                ]
              ]
            }
            """;

    private static String model() {
        return MODEL.formatted(DUCKDB.connectionBody());
    }

    /** {@code query} run on DuckDB: on {@code m::RT}, whose connection declares {@code T}'s three rows, landed on the
     *  session as the model declares them; else on {@code m::Unlanded}, whose connection lands nothing. */
    private static List<List<Object>> run(String query, boolean landed) {
        try (Sessions.Session session = DUCKDB.openSession()) {
            return Lean.established(model(), query, landed ? "m::RT" : "m::Unlanded", session).rows();
        }
    }

    private static String sql(String query) {
        return Compiler.query(Compiler.compileModel(model()), query).plan("m::RT").sql();
    }

    /** The whole plan: its SQL, its slots and the parameters they take. */
    private static String plan(String query) {
        return PlanJson.write(Compiler.query(Compiler.compileModel(model()), query).executionPlan("m::RT"));
    }

    private static RuntimeException refusal(String query) {
        return assertThrows(RuntimeException.class, () -> run(query, true), query);
    }

    private static void says(RuntimeException e, String... words) {
        for (String word : words) {
            assertTrue(String.valueOf(e.getMessage()).contains(word), word + " in: " + e.getMessage());
        }
    }

    @Test
    void theAccessorParsesAtEveryDoor() {
        for (GrammarLevel door : GrammarLevel.values()) {
            assertEquals(new DataProductAccessor("a::b::Product", "daily", List.of(), null),
                    SpecParser.parse("#P{a::b::Product.daily}#", door), door.name());
            assertEquals(new DataProductAccessor("Product", "daily", List.of(), null),
                    SpecParser.parse("#P{Product.daily}#", door), door.name());
        }
    }

    /** A name that is no identifier is quoted, as the data product declares it: a name JSON holds is written as text
     *  that reads back. */
    @Test
    void aNameThatIsNoIdentifierIsQuoted() {
        assertEquals(List.of(List.of(3L)), run("|#P{m::Product.'x (above)'(5)}#", true));
        assertEquals("#P{m::'my product'.'my point'('C1')}#", PureComposer.valueSpecification(
                new DataProductAccessor("m::my product", "my point", List.of(new CString("C1")), null),
                PureComposer.Style.STANDARD));
        for (String name : List.of("my point", "x.y", "a|b", "a(1)", "it's", "a}#b", "#{a", "a::b", "4x", "Größe",
                "A$B", "true story")) {
            DataProductAccessor read = new DataProductAccessor("m::my product", name, List.of(new CString("C1")), null);
            String text = PureComposer.valueSpecification(read, PureComposer.Style.STANDARD);
            for (GrammarLevel door : GrammarLevel.values()) {
                assertEquals(read, SpecParser.parse(text, door), text + " at " + door);
            }
        }
    }

    /** legend-pure's legacy graph fetch rooted at a class named P holds a tree of properties, never a name with a '.':
     *  at the platform door it parses as it did, as the modern spelling, and as any class's legacy tree does. */
    @Test
    void theLegacyGraphFetchIsUnchangedAtThePlatformDoor() {
        assertEquals(SpecParser.parse("#{P{name, address{street}}}#", GrammarLevel.LEGEND_PLATFORM),
                SpecParser.parse("#P{name, address{street}}#", GrammarLevel.LEGEND_PLATFORM));
        assertEquals(SpecParser.parse("#{a::P{name}}#", GrammarLevel.LEGEND_PLATFORM),
                SpecParser.parse("#a::P{name}#", GrammarLevel.LEGEND_PLATFORM));
        assertEquals(SpecParser.parse("#{Person{name}}#", GrammarLevel.LEGEND_PLATFORM),
                SpecParser.parse("#Person{name}#", GrammarLevel.LEGEND_PLATFORM));
    }

    /** At the lite and engine doors a #P{...}# that is no access point's read is refused by name, naming the form. */
    @Test
    void whatIsNoAccessPointsReadIsRefusedByName() {
        for (GrammarLevel door : List.of(GrammarLevel.LEGEND_LITE, GrammarLevel.LEGEND_ENGINE)) {
            for (String island : List.of("#P{name}#", "#P{name, address{street}}#", "#P{a::Product.}#",
                    "#P{.daily}#")) {
                ParseException e = assertThrows(ParseException.class, () -> SpecParser.parse(island, door), island);
                assertTrue(e.getMessage().contains("#P{product.accessPoint}#"), island + " at " + door + ": "
                        + e.getMessage());
            }
        }
        for (GrammarLevel door : GrammarLevel.values()) {
            // legend-studio copies a parameterized access point with its parameters' names, to be replaced by values
            for (String bad : List.of("businessDate", "1, ", ", 1", "[1, ]", "1]", "-", "- 1", "-'a'", "1 2", "1 + 2", "$day->adjust(1, DurationUnit.DAYS)", "%", "1,",
                    "0x1F", "[1, 2", "[[1]]", "|1")) {
                ParseException e = assertThrows(ParseException.class,
                        () -> SpecParser.parse("#P{a::Product.daily(" + bad + ")}#", door), bad);
                says(e, "a::Product.daily", bad.equals("[1, 2") ? "is not closed" : "is not a value: write a literal");
            }
        }
    }

    /** Every kind of value, read alike from the text and from legend-studio's JSON, which holds each as its text, and
     *  written back alike by both. */
    @Test
    void aReadsValuesReadAlikeFromTheTextAndTheJson() {
        java.util.Map<String, ValueSpecification> values = new java.util.LinkedHashMap<>();
        values.put("%2026-12-22", new CDate(PureDateLiteral.parse("2026-12-22")));
        values.put("%2026-12-22T10:30:00.000+0000", new CDate(PureDateLiteral.parse("2026-12-22T10:30:00.000+0000")));
        values.put("%10:30:00", new CTime(PureTimeLiteral.parse("10:30:00")));
        values.put("%latest", new CLatestDate());
        values.put("'C1'", new CString("C1"));
        values.put("''", new CString(""));
        values.put("'it\\'s a #{tag}#, (x) [y] \\\\ $z\\n'", new CString("it's a #{tag}#, (x) [y] \\ $z\n"));
        values.put("42", new CInteger(42L));
        values.put("-42", new CInteger(-42L));
        values.put("1.5", new CFloat(1.5));
        values.put("-1.0E-4", new CFloat(-1.0E-4));
        values.put("1.50D", new CDecimal(new java.math.BigDecimal("1.50")));
        values.put("true", new CBoolean(true));
        values.put("$day", new Variable("day"));
        values.put("a::Side.BUY", new EnumValue("a::Side", "BUY"));
        values.put("[1, 2]", new PureCollection(List.of(new CInteger(1L), new CInteger(2L))));
        values.put("['a, b', $c]", new PureCollection(List.of(new CString("a, b"), new Variable("c"))));
        values.put("[]", new PureCollection(List.of()));
        for (java.util.Map.Entry<String, ValueSpecification> e : values.entrySet()) {
            String text = "#P{a::Product.daily(" + e.getKey() + ")}#";
            DataProductAccessor read = new DataProductAccessor("a::Product", "daily", List.of(e.getValue()), null);
            for (GrammarLevel door : GrammarLevel.values()) {
                assertEquals(read, SpecParser.parse(text, door), door + ": " + text);
            }
            // the text to JSON and back, and what each prints, the same read
            String json = ProtocolEmitter.emitLambda(SpecParser.parseLambda("|" + text));
            assertEquals(read, ProtocolReader.lambda(json).body().get(0), json);
            String printed = PureComposer.lambda(json, PureComposer.Style.STANDARD);
            assertEquals(read, SpecParser.parseLambda(printed).body().get(0), printed);
            assertEquals(printed, PureComposer.lambda(ProtocolReader.lambda(json), PureComposer.Style.STANDARD));
        }
        // several, blanks between them, and none
        assertEquals(new DataProductAccessor("a::Product", "daily",
                List.of(new CDate(PureDateLiteral.parse("2026-12-22")), new CString("C1")), null),
                SpecParser.parse("#P{ a::Product.daily( %2026-12-22 ,\n'C1' ) }#", GrammarLevel.LEGEND_LITE));
        assertEquals(new DataProductAccessor("a::Product", "daily", List.of(), null),
                SpecParser.parse("#P{a::Product.daily()}#", GrammarLevel.LEGEND_LITE));
    }

    /** The read is its function's relation: its rows, and a query on it composed as on the function's relation, in
     *  the same SQL (no new SQL: what the function reads lowers as it does in any query). */
    @Test
    void anAccessPointsRowsAreItsFunctions() {
        assertEquals(List.of(List.of(2L, "b", 5L), List.of(3L, "c", 7L)),
                run("|#P{m::Product.everyone}#->sort(~ID->ascending())", true));
        String composed = "|#P{m::Product.everyone}#->filter(r|$r.ID < 3)->select(~[ID, NAME])";
        String inline = "|#>{m::DB.T}#->filter(r|$r.N > 1)->filter(r|$r.ID < 3)->select(~[ID, NAME])";
        assertEquals(List.of(List.of(2L, "b")), run(composed, true));
        assertEquals(run(inline, true), run(composed, true));
        assertEquals(sql(inline), sql(composed));
        // an access point read inside another's function, and one with a target on a runtime of that engine
        assertEquals(List.of(List.of(2L), List.of(3L)),
                run("|#P{m::Product.composed}#->sort(~ID->ascending())", true));
        assertEquals(List.of(List.of(1L, "a")), run("|#P{m::Product.onDuckDb}#->filter(r|$r.ID == 1)", true));
    }

    /** A read gives its access point's function a value for each parameter: the rows, and the SQL, are the function's
     *  with the values in their place. */
    @Test
    void anAccessPointIsReadWithValuesForItsParameters() {
        assertEquals(List.of(List.of(2L)),
                run("|#P{m::Product.positions(%2026-12-22, 'C1')}#->select(~[ID])", true));
        assertEquals(List.of(List.of(2L), List.of(3L)),
                run("|#P{m::Product.since(%2026-12-22)}#->select(~[ID])->sort(~ID->ascending())", true));
        assertEquals(List.of(List.of(1L, 4L), List.of(2L, 5L), List.of(3L, 6L)),
                run("|#P{m::Product.less(-3)}#->sort(~ID->ascending())", true));
        assertEquals(List.of(List.of(1L), List.of(2L)),
                run("|#P{m::Product.priced(1.0E0)}#->select(~[ID])->sort(~ID->ascending())", true));
        assertEquals(List.of(List.of(1L), List.of(3L)),
                run("|#P{m::Product.named(['a', 'c'])}#->select(~[ID])->sort(~ID->ascending())", true));
        assertEquals(List.of(), run("|#P{m::Product.named([])}#", true));
        assertEquals(List.of(List.of(1L), List.of(3L)),
                run("|#P{m::Product.sided(m::Side.BUY)}#->select(~[ID])->sort(~ID->ascending())", true));
        assertEquals(List.of(List.of(2L), List.of(3L)),
                run("|#P{m::Product.through(1)}#->sort(~ID->ascending())", true));
        assertEquals(sql("|#>{m::DB.Q}#->filter(r|$r.DAY == %2026-12-22 && $r.CLIENT == 'C1')"),
                sql("|#P{m::Product.positions(%2026-12-22, 'C1')}#"));
    }

    /** A value is a variable of the query around the read: its own parameter, or a let. The function's names are its
     *  own, whatever the query calls its: the plan is the inlined query's, each slot the same parameter's. */
    @Test
    void aValueIsAVariableOfTheQuery() {
        assertEquals(plan("{a: StrictDate[1], b: String[1]|#>{m::DB.Q}#->filter(x|$x.DAY == $a && $x.CLIENT == $b)}"),
                plan("{a: StrictDate[1], b: String[1]|#P{m::Product.positions($a, $b)}#}"));
        // the query's names are the function's own, swapped, and its row's
        assertEquals(plan("{client: StrictDate[1], day: String[1]|"
                        + "#>{m::DB.Q}#->filter(x|$x.DAY == $client && $x.CLIENT == $day)}"),
                plan("{client: StrictDate[1], day: String[1]|#P{m::Product.positions($client, $day)}#}"));
        assertEquals(plan("{r: StrictDate[1], x: String[1]|#>{m::DB.Q}#->filter(y|$y.DAY == $r && $y.CLIENT == $x)}"),
                plan("{r: StrictDate[1], x: String[1]|#P{m::Product.positions($r, $x)}#}"));
        assertEquals(List.of(List.of(3L, "c", 7L)),
                run("|let n = 5; #P{m::Product.above($n)}#;", true));
        // a value a let works out from the same access point: no read inside its own function
        assertEquals(List.of(List.of(2L), List.of(3L)), run("|let n = #P{m::Product.above(1)}#->size();"
                + " #P{m::Product.above($n)}#->select(~[ID])->sort(~ID->ascending());", true));
    }

    /** A value that settles a condition picks its branch, as it does in a user function's body. */
    @Test
    void aValuePicksAnAccessPointsBranch() {
        assertEquals(plan("|#>{m::DB.T}#"), plan("|#P{m::Product.either(true)}#"));
        assertEquals(plan("|#>{m::DB.U}#"), plan("|let first = false; #P{m::Product.either($first)}#;"));
    }

    @Test
    void valuesThatDoNotFitAreRefusedByName() {
        String takes = "m::Product.positions takes 2 values (day, client)";
        says(refusal("|#P{m::Product.positions}#"), takes, "read with no values");
        says(refusal("|#P{m::Product.positions(%2026-12-22)}#"), takes, "read with 1 value");
        says(refusal("|#P{m::Product.everyone(1)}#"), "m::Product.everyone takes no values", "read with 1 value");
        says(refusal("|#P{m::Product.positions('C1', %2026-12-22)}#"), "m::Product.positions's 'day'", "StrictDate",
                "String");
        says(refusal("|#P{m::Product.positions(%2026-12-22, ['C1', 'C2'])}#"), "m::Product.positions's 'client'");
        says(refusal("|#P{m::Product.above(1.5)}#"), "m::Product.above's 'n'", "Integer", "Float");
        says(refusal("|#P{m::Product.above($nope)}#"), "nope");
        says(refusal("|#P{m::Product.untyped(1)}#"), "in the access point 'm::Product.untyped'",
                "its parameter 'n' has no type");
        // the query's variables are not the function's
        says(refusal("|let n = 1; #P{m::Product.outside}#;"), "in the access point 'm::Product.outside'", "n");
    }

    /** A compile finds what a query's read of each access point would, before any query reads it. */
    @Test
    void aCompileChecksEveryAccessPointsFunction() {
        java.util.Map<String, String> found = Compiler.compileAllBodies(Compiler.compileModel(model()));
        assertEquals(java.util.Set.of("m::Product.notARelation", "m::Product.itself", "m::Product.untyped",
                "m::Product.outside", "m::Product.x"), found.keySet(), found.toString());
        assertTrue(found.get("m::Product.notARelation").contains("not a relation"), found.toString());
        assertTrue(found.get("m::Product.untyped").contains("its parameter 'n' has no type"), found.toString());
        assertTrue(found.get("m::Product.x").contains("names no one access point"), found.toString());
    }

    /** What it reads is there where a deployment landed it; on any other database a read of a table nobody landed
     *  fails as a query of that table fails, naming it. */
    @Test
    void anAccessPointReadWhereItsTablesWereNeverLandedFailsAsAQueryOfThemFails() {
        RuntimeException direct = assertThrows(RuntimeException.class,
                () -> run("|#>{m::DB.T}#->filter(r|$r.N > 1)", false));
        RuntimeException read = assertThrows(RuntimeException.class, () -> run("|#P{m::Product.everyone}#", false));
        assertEquals(direct.getClass(), read.getClass());
        assertEquals(direct.getMessage(), read.getMessage());
        assertTrue(read.getMessage().contains("Table with name T does not exist"), read.getMessage());
    }

    /** Whatever part of a query reads it, an access point with a target is served on that engine alone: each query
     *  answers over the one whose target is the runtime's, and is refused by name over the other. */
    @Test
    void anAccessPointWithATargetIsRefusedByNameOnAnotherEngine() {
        String run = ", m::M, ^meta::core::runtime::Runtime(), [])";
        for (String query : List.of(
                "|#P{m::Product.%s}#->limit(1)",
                "|#P{m::Product.%s}#->size()",
                // a query an execute runs, written there, handed over by a function, or picked
                "|execute(|#P{m::Product.%s}#" + run + ".values->at(0)",
                "|execute(|#P{m::Product.%s}#" + run + ".values->size()",
                "|execute(|#P{m::Product.%s}#->size()" + run + ".values->at(0)",
                "|execute(if(true, |{|#P{m::Product.%s}#->size()}, |{|1})" + run + ".values->at(0)",
                "|meta::legend::executeLegendQuery(|#P{m::Product.%s}#->size()->from(m::M, m::RT), [], [])")) {
            run(query.replace("%s", "onDuckDb"), true);
            says(refusal(query.replace("%s", "onDeephaven")), "m::Product.onDeephaven", "Deephaven (its target)",
                    "m::RT", "DuckDB");
        }
        run("|execute(m::duckDbs()" + run + ".values->at(0)", true);
        says(refusal("|execute(m::deephavens()" + run + ".values->at(0)"), "m::Product.onDeephaven",
                "Deephaven (its target)", "DuckDB");
        // in a query of a class's instances
        says(refusal("|m::Person.all()->filter(p|$p.id < #P{m::Product.onDeephaven}#->size())"
                + "->project(~[id: x|$x.id])"), "m::Product.onDeephaven", "Deephaven (its target)", "DuckDB");
        // on the SQL text's road as on the run's
        RuntimeException e = assertThrows(RuntimeException.class, () -> sql("|#P{m::Product.onDeephaven}#"));
        says(e, "m::Product.onDeephaven", "Deephaven", "DuckDB");
    }

    /** A class is mapped over an access point as over any function of a relation: its rows, and refused by name where
     *  the access point's target is another engine. */
    @Test
    void aClassIsMappedOverAnAccessPoint() {
        String people = "|m::Person.all()->project(~[id: x|$x.id, name: x|$x.name])->sort(~id->ascending())";
        assertEquals(List.of(List.of(1L, "a"), List.of(2L, "b"), List.of(3L, "c")), run(people, true));
        String nested = "|#>{m::DB.T}#->filter(r|m::Person.all()->filter(p|$p.id > 2)->isNotEmpty())->select(~[ID])"
                + "->sort(~ID->ascending())";
        assertEquals(List.of(List.of(1L), List.of(2L), List.of(3L)), run(nested, true));
        String executed = "|execute(|m::Person.all()->project(~[name: x|$x.name]), m::M,"
                + " ^meta::core::runtime::Runtime(), []).values->at(0)";
        assertEquals(3, run(executed, true).size());
        for (String query : List.of(people, nested, executed)) {
            says(refusal(query.replace("m::Person", "m::Slow")), "m::Product.onDeephaven", "Deephaven (its target)",
                    "m::RT", "DuckDB");
        }
    }

    /** A class's own code reads one too, in a table of its instances and in a graph of them. */
    @Test
    void aDerivedPropertyReadsAnAccessPoint() {
        String table = "|m::Person.all()->filter(p|$p.id == 2)->project(~[id: x|$x.id, n: x|$x.peers()])";
        String graph = "|m::Person.all()->filter(p|$p.id == 2)->graphFetch(#{m::Person{id, peers()}}#)"
                + "->serialize(#{m::Person{id, peers()}}#)";
        assertEquals(List.of(List.of(2L, 3L)), run(table, true));
        assertEquals("[[{\"id\":2,\"peers()\":3}]]", run(graph, true).toString());
        for (String query : List.of(table, graph)) {
            says(refusal(query.replace("peers()", "slowPeers()")), "m::Product.onDeephaven",
                    "Deephaven (its target)", "m::RT", "DuckDB");
        }
    }

    @Test
    void anUnknownProductOrAccessPointIsRefusedByName() {
        says(refusal("|#P{m::Nope.everyone}#"), "m::Nope", "does not declare");
        says(refusal("|#P{m::Product.nope}#"), "m::Product", "'nope'", "everyone", "onDuckDb", "composed");
        says(refusal("|#P{m::Product.notARelation}#"), "m::Product.notARelation", "not a relation");
        says(refusal("|#P{m::Product.itself}#"), "m::Product.itself", "reads itself");
        // read again through a function of the model, refused by name where phase G½ meets it inside itself
        says(refusal("|#P{m::Product.loop}#"), "m::Product.loop", "reads itself");
        // an id two groups hold names no one access point: both groups named, never the last taken
        says(refusal("|#P{m::Product.x}#"), "m::Product", "'x'", "'odd'", "'again'", "names no one access point");
    }

    /** legend-studio's JSON ({@code V1_DataProductAccessor}: a classInstance of type P, its path the product's full
     *  name then the access point's id, its parameters), read in either order, and the engine's form (its fields
     *  alphabetical, no {@code multiplicity} key) written back byte for byte: Studio's {@code multiplicity} [1] is read
     *  and not written back; printed as legend-cube's IRPrinter writes it. */
    @Test
    void legendStudiosJsonReadsAndWritesBack() {
        String json = "{\"_type\":\"lambda\",\"body\":[{\"_type\":\"classInstance\",\"type\":\"P\",\"value\":"
                + "{\"parameters\":[],\"path\":[\"demo::Product\",\"trades\"]}}],\"parameters\":[]}";
        assertEquals(json, ProtocolEmitter.emitLambda(ProtocolReader.lambda(json)));
        assertEquals(new DataProductAccessor("demo::Product", "trades", List.of(), null),
                ProtocolReader.lambda(json).body().get(0));
        assertEquals("|#P{demo::Product.trades}#", PureComposer.lambda(json, PureComposer.Style.STANDARD));
        // Studio's own JSON, its path first and its multiplicity [1] on the classInstance, read as the same read
        String empty = "{\"parameters\":[],\"path\":[\"demo::Product\",\"trades\"]}";
        String studio = json.replace("\"type\":\"P\",", "\"multiplicity\":{\"lowerBound\":1,\"upperBound\":1},"
                + "\"type\":\"P\",").replace(empty, "{\"path\":[\"demo::Product\",\"trades\"],\"parameters\":[]}");
        assertEquals(new DataProductAccessor("demo::Product", "trades", List.of(), null),
                ProtocolReader.lambda(studio).body().get(0));
        // text to JSON and back, its spans kept
        String parsed = ProtocolEmitter.emitLambda(SpecParser.parseLambda("|#P{demo::Product.trades}#->limit(11)"));
        assertTrue(parsed.contains("\"type\":\"P\",\"value\":" + empty), parsed);
        assertEquals(parsed, ProtocolEmitter.emitLambda(ProtocolReader.lambda(parsed)));
        assertEquals(SourceInformation.stripAll(parsed),
                ProtocolEmitter.emitLambda(ProtocolReader.lambda(SourceInformation.stripAll(parsed))));
        // its values, each its Pure text
        String given = json.replace(empty, empty.replace("[]", "[\"%2026-12-22\",\"'C1'\"]"));
        assertEquals(given, ProtocolEmitter.emitLambda(ProtocolReader.lambda(given)));
        assertEquals("|#P{demo::Product.trades(%2026-12-22, 'C1')}#",
                PureComposer.lambda(given, PureComposer.Style.STANDARD));
        // what is no value, two in one, and a path of another shape, refused by name
        for (String value : List.of("{\"path\":[\"demo::Product\",\"trades\"],\"parameters\":[\"day\"]}",
                "{\"path\":[\"demo::Product\",\"trades\"],\"parameters\":[\"1, 2\"]}",
                "{\"path\":[\"demo::Product\",\"trades\"],\"parameters\":[\"\"]}",
                "{\"path\":[\"demo::Product\"],\"parameters\":[]}", "{\"path\":[\"demo::Product\",\"trades\"]}")) {
            String bad = json.replace(empty, value);
            assertInstanceOf(IllegalArgumentException.class,
                    assertThrows(RuntimeException.class, () -> ProtocolReader.lambda(bad)), value);
        }
    }
}
