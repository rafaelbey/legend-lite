// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.lexer.Lexer;
import com.legend.lexer.TokenStream;
import com.legend.parser.GrammarLevel;
import com.legend.parser.ParseException;
import com.legend.parser.PmcdParser;
import com.legend.parser.SectionGrammarRegistry;
import com.legend.parser.SpecParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.TreeSet;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The parser's shadows at main e1ec68ff6f (stage R, step R2), on a target of its own so that it builds whatever the
 * state of the other tests' library: the members main added ({@code PmcdParser.Parsed.lineStart},
 * {@code PmcdParser.parseElements}), the derived component computed on the Java side held to main's own
 * {@code TokenStream.lineStart}, the registry's lexable names held to main's lexer, and the four placed refusals of
 * the parser selection (the owner's rulings 71 and 72) arriving in Java as {@code ParseException}s at their places
 * with the census token.
 */
class ParserResyncShadowTest {

    private static final List<String> TEXTS = List.of("", "a", "\n", "a\n", "a\nb", "a\r\nb\r\n", "\n\n\n", "a\rb",
            "Class a::A\n{\n  x: String[1];\n}\n\nClass a::B {}\n", "// \u00e9\n'\ud834\udd1ex'\n\n");

    /** {@code FrontRead.LineStarts} is main's {@code TokenStream.lineStart} of the whole text's lex, line by line,
     *  the lines the text has not included. */
    @Test
    void theDerivedLineStartIsMainsTokenStreamLineStart() {
        for (String text : TEXTS) {
            TokenStream main = Lexer.tokenize(text);
            IntUnaryOperator rust = new FrontRead.LineStarts(text);
            for (int line = -2; line <= 12; line++) {
                assertEquals(main.lineStart(line), rust.applyAsInt(line), "line " + line + " of <" + text + ">");
            }
            assertEquals(main.lineStart(Integer.MAX_VALUE), rust.applyAsInt(Integer.MAX_VALUE));
            assertEquals(main.lineStart(Integer.MIN_VALUE), rust.applyAsInt(Integer.MIN_VALUE));
        }
    }

    /** The model door's answer carries it: read without travelling in the codec. */
    @Test
    void aParsedModelAnswersLineStartAsMainsLexDoes() {
        String text = "Class a::A\n{\n  x: String[1];\n}\n\nClass a::B {}\n";
        TokenStream main = Lexer.tokenize(text);
        for (GrammarLevel dialect : GrammarLevel.values()) {
            PmcdParser.Parsed parsed = PmcdParser.parse(text, dialect);
            assertEquals(2, parsed.model().elements().stream()
                    .filter(e -> e instanceof com.legend.protocol.Protocol.PClass).count());
            for (int line = -1; line <= 9; line++) {
                assertEquals(main.lineStart(line), parsed.lineStart().applyAsInt(line), "line " + line);
            }
        }
    }

    /** {@code PmcdParser.parseElements}: the elements as a JSON array, of the chosen kinds alone or all. */
    @Test
    void parseElementsEmitsTheChosenKinds() {
        String text = "Class a::A\n{\n  x: String[1];\n}\n\nEnum a::E { X }\n";
        String all = PmcdParser.parseElements(text, GrammarLevel.LEGEND_LITE, null);
        assertTrue(all.startsWith("[") && all.contains("\"name\":\"A\"") && all.contains("\"name\":\"E\""), all);
        String classes = PmcdParser.parseElements(text, GrammarLevel.LEGEND_LITE, java.util.Set.of("class"));
        assertTrue(classes.contains("\"name\":\"A\"") && !classes.contains("\"name\":\"E\""), classes);
    }

    /** {@code LexerRegistryAgreementTest}'s agreement, on the shadow registry: main's lexer reads exactly the sections
     *  the registry calls lexable (26 at e1ec68ff6f: {@code Lakehouse} and {@code DataProduct} joined). */
    @Test
    void theRegistrysLexableNamesAreMainsLexers() {
        TreeSet<String> lexable = new TreeSet<>();
        SectionGrammarRegistry.all().forEach((name, grammar) -> {
            if (grammar.lexable()) {
                lexable.add(name);
            }
        });
        assertEquals(new TreeSet<>(Lexer.lexableSections()), lexable);
        assertTrue(lexable.contains("Lakehouse") && lexable.contains("DataProduct"), lexable.toString());
    }

    private static void refused(String area, int ruling, int line, int column, Runnable parse) {
        ParseException e = assertThrows(ParseException.class, parse::run);
        assertTrue(e.getMessage().contains("refused under the swap [" + area + "] (--//core_rust:swap; ruling " + ruling
                + "); main's Java answers it with the flag unset"), e.getMessage());
        assertTrue(e.getMessage().contains(" is not in the Rust parser yet: "), e.getMessage());
        assertEquals(line, e.line(), e.getMessage());
        assertEquals(column, e.column(), e.getMessage());
    }

    /** The four placed refusals cross the library as the parser's own exception, placed. */
    @Test
    void theFourRefusalsArriveAsPlacedParseExceptions() {
        for (GrammarLevel dialect : List.of(GrammarLevel.LEGEND_LITE, GrammarLevel.LEGEND_PLATFORM)) {
            refused("lakehouse-section", 71, 2, 4,
                    () -> PmcdParser.parse("Class a::A {}\n###Lakehouse\nIngest a::I {}\n", dialect));
            refused("dataproduct-section", 71, 1, 4,
                    () -> PmcdParser.parse("###DataProduct\nDataProduct a::P {}\n", dialect));
            refused("connection-kind", 72, 5, 9, () -> PmcdParser.parse("###Connection\n"
                    + "RelationalDatabaseConnection a::C\n{\n  store: a::DB;\n  type: Kafka;\n"
                    + "  specification: LocalH2 { };\n  auth: DefaultH2;\n}\n", dialect));
        }
        for (GrammarLevel dialect : GrammarLevel.values()) {
            refused("accessor", 71, 1, 1, () -> SpecParser.parse("#P{a::Prod.point('C1')}#", dialect));
            refused("accessor", 71, 1, 1, () -> SpecParser.parse("#I{a::Ing.DS | metadata}#", dialect));
        }
        // the engine's dialect: main's own words for a section it never reads
        ParseException engine = assertThrows(ParseException.class,
                () -> PmcdParser.parse("###Lakehouse\nIngest a::I {}\n", GrammarLevel.LEGEND_ENGINE));
        assertTrue(engine.getMessage().contains("'Lakehouse' is not a known section parser"), engine.getMessage());
        // legend-pure's legacy graph fetch rooted at a class named P: read at the platform's dialect as before
        assertTrue(SpecParser.parse("#P{name}#", GrammarLevel.LEGEND_PLATFORM)
                instanceof com.legend.protocol.spec.GraphFetchLiteral);
    }

    /** {@code SpecParser.parseTestValue} (main at e1ec68ff6f, {@code SpecParser.java:312-394}): the Rust library's
     *  fifth token entry -- the grammar's {@code primitiveValue}; the engine's dialect refuses anything else in main's
     *  words, at the token where the value stopped, and lite's reads any expression. */
    @Test
    void parseTestValueIsTheGrammarsPrimitiveValue() {
        for (GrammarLevel level : GrammarLevel.values()) {
            var signed = (com.legend.protocol.spec.CInteger) SpecParser.parseTestValue(Lexer.tokenize("-3"), level);
            assertEquals(-3L, signed.value().longValue(), level.toString());
            assertEquals(new com.legend.protocol.SourceInfo("", 1, 1, 1, 2), signed.pos(), level.toString());
            var enumValue = (com.legend.protocol.spec.EnumValue) SpecParser.parseTestValue(
                    Lexer.tokenize("my::E.A"), level);
            assertEquals(new com.legend.protocol.spec.EnumValue("my::E", "A", null,
                    new com.legend.protocol.SourceInfo("", 1, 1, 1, 7)), enumValue, level.toString());
            assertTrue(enumValue.node(), level.toString());
            var bytes = (com.legend.protocol.spec.CByteArray) SpecParser.parseTestValue(
                    Lexer.tokenize("toBytes('ab')"), level);
            assertEquals("YWI=", bytes.value(), level.toString());
            var list = (com.legend.protocol.spec.PureCollection) SpecParser.parseTestValue(
                    Lexer.tokenize("[1, -2.5, 'a']"), level);
            assertEquals(3, list.values().size(), level.toString());
            assertEquals(-2.5, ((com.legend.protocol.spec.CFloat) list.values().get(1)).value(), level.toString());
        }
        ParseException refused = assertThrows(ParseException.class,
                () -> SpecParser.parseTestValue(Lexer.tokenize("1 + 2"), GrammarLevel.LEGEND_ENGINE));
        assertEquals("[1:3] a test's value is a literal, an enumeration's value or a list of them: unexpected +",
                refused.getMessage());
        assertEquals(SpecParser.parse(Lexer.tokenize("1 + 2"), GrammarLevel.LEGEND_LITE),
                SpecParser.parseTestValue(Lexer.tokenize("1 + 2"), GrammarLevel.LEGEND_LITE));
        // a slice of a file's tokens, as main's ElementParser hands a test's value over: the offsets are the file's
        var file = Lexer.tokenize("function a::f(): Any[*] { 1 }\n{ t | f(-1) => -2; }");
        int sign = -1;
        for (int i = 0; i < file.count(); i++) {
            if (file.start(i) == file.source().indexOf("-2")) {
                sign = i;
            }
        }
        var expected = (com.legend.protocol.spec.CInteger) SpecParser.parseTestValue(
                file.slice(sign, sign + 2), GrammarLevel.LEGEND_ENGINE);
        assertEquals(-2L, expected.value().longValue());
        assertEquals(new com.legend.protocol.SourceInfo("", 2, 16, 2, 17), expected.pos());
    }

    /** A token entry's stream carries its line shift (main's {@code TokenStream.lexRange(from, to, linesUp)}, the
     *  aggregate lambda of {@code MappingProtocolParser.parseAggLambda}): spans and errors are reported that many
     *  lines above their place, as main's stream reports them. */
    @Test
    void aTokenEntryReportsAShiftedStreamsLinesAsMainsStreamDoes() {
        var file = Lexer.tokenize("~modelOperation:\n\n{\n  x | $x.a + 1 }\n");
        int from = file.source().indexOf("x |");
        int to = file.source().indexOf(" }");
        for (int up = 0; up <= 3; up++) {
            var shifted = file.lexRange(from, to, up);
            var lambda = (com.legend.protocol.spec.LambdaFunction) SpecParser.parseCodeBlock(shifted,
                    GrammarLevel.LEGEND_ENGINE).get(0);
            assertEquals(shifted.startLine(0), lambda.pos().startLine(), "up " + up);
            assertEquals(4 - up, lambda.pos().startLine(), "up " + up);
            var open = file.lexRange(from, to - 1, up);
            ParseException e = assertThrows(ParseException.class,
                    () -> SpecParser.parseCodeBlock(open, GrammarLevel.LEGEND_ENGINE), "up " + up);
            assertEquals(4 - up, e.line(), "up " + up);
        }
    }
}
