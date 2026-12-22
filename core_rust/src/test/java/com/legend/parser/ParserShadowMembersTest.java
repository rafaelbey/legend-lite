// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.parser;

import com.legend.lexer.Lexer;
import com.legend.lexer.TokenStream;
import com.legend.lexer.TokenType;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.ValueSpecification;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE MEMBERS MAIN'S CALLERS LINK AGAINST BEYOND THE DOORS, ANSWERED BY RUST (stage G, step G5; the owner's ruling 65:
 * a test that fails only because a shadow lacks a public member is not excluded, the shadow is fixed). This target
 * carries the parser layer for itself, so the classes under test are the overlay's whatever the flag says:
 * {@code PmcdParser.parseSections} and its records, {@code SectionGrammarRegistry.all()} and its built-ins,
 * {@code SpecParser}'s four entries over a caller's {@link TokenStream}.
 */
class ParserShadowMembersTest {

    private static final String MODEL = """
            import a::*;
            Class a::A { x: String[1]; }
            ###Relational
            Database a::D ()
            ###Pure
            Enum a::E { X }
            Class a::A { x: String[1]; }
            Class a::A { x: String[1]; }
            function a::f(): Integer[1]
            {
              1 + 2
            }
            """;

    @Test
    void theShadowsAreTheOverlays() {
        for (Class<?> c : List.of(PmcdParser.class, SpecParser.class, SectionGrammarRegistry.class)) {
            String jar = c.getProtectionDomain().getCodeSource().getLocation().getPath();
            assertTrue(jar.endsWith("libparser_doors.jar"), c.getName() + " was loaded from " + jar);
        }
    }

    @Test
    void parseSectionsCutsTheModelDoorsRecordsBackIntoSections() {
        List<PmcdParser.DocSection> sections = PmcdParser.parseSections(MODEL);
        assertEquals(List.of("Pure", "Relational", "Pure"), sections.stream().map(PmcdParser.DocSection::parserName)
                .toList());
        // every element, a path declared twice listed twice (the section index lists it once)
        assertEquals(List.of(List.of("a::A"), List.of("a::D"), List.of("a::E", "a::A", "a::A", "a::f__Integer_1_")),
                sections.stream().map(s -> s.elements().stream().map(PmcdParser.DocElement::path).toList()).toList());
        assertEquals(List.of("a"), sections.get(0).imports());
        assertEquals(List.of(), sections.get(1).imports());

        // the sections are the model door's records, cut: flattened they are its elements, and each one's entry in
        // the section index is built from the section (main's PmcdParser.parse builds the index so)
        Protocol.PureModelContextData model = PmcdParser.parse(MODEL, GrammarLevel.LEGEND_ENGINE).model();
        List<Protocol.Element> flat = new ArrayList<>();
        sections.forEach(s -> s.elements().forEach(e -> flat.add(e.element())));
        assertEquals(model.elements().subList(0, model.elements().size() - 1), flat);
        Protocol.PSectionIndex index = (Protocol.PSectionIndex) model.elements().get(model.elements().size() - 1);
        assertEquals(sections.size(), index.sections().size());
        for (int i = 0; i < sections.size(); i++) {
            PmcdParser.DocSection s = sections.get(i);
            Protocol.PSection p = index.sections().get(i);
            assertEquals(p.parserName(), s.parserName());
            assertEquals(p.imports(), s.imports());
            assertEquals(p.sourceInformation(), s.span());
            assertEquals(p.elements(), s.elements().stream().map(PmcdParser.DocElement::path).distinct().toList());
        }
        // an element's record, its class and its wire JSON (the emitter over the record)
        PmcdParser.DocElement first = sections.get(0).elements().get(0);
        assertEquals(Protocol.PClass.class, first.kind());
        assertEquals(com.legend.protocol.ProtocolEmitter.emitElement(first.element()), first.json());
        assertTrue(first.json().startsWith("{\"_type\":\"class\""), first.json());

        // the door's refusal is the model door's
        ParseException sectioned = assertThrows(ParseException.class, () -> PmcdParser.parseSections("Class a::A {"));
        ParseException whole = assertThrows(ParseException.class,
                () -> PmcdParser.parse("Class a::A {", GrammarLevel.LEGEND_ENGINE));
        assertEquals(whole.getMessage(), sectioned.getMessage());
        // an unknown section is refused by name at the engine's dialect, before any grammar is asked
        assertTrue(assertThrows(ParseException.class, () -> PmcdParser.parseSections("###NoSuchSection\nx"))
                .getMessage().contains("'NoSuchSection' is not a known section parser"));
    }

    @Test
    void theRegistryHoldsTheRustWalksSectionsAsItsBuiltIns() {
        List<String> names = new ArrayList<>(SectionGrammarRegistry.all().keySet());
        // main's registration order: the four stand-ins first
        assertEquals(List.of("Pure", "Mapping", "Relational", "Data"), names.subList(0, 4));
        assertTrue(names.containsAll(RustParsers.provider().knownSections(GrammarLevel.LEGEND_ENGINE)), names.toString());
        for (String s : List.of("Pure", "Mapping", "Relational", "Connection", "Runtime", "Diagram", "Service",
                "DataSpace", "Persistence")) {
            assertTrue(SectionGrammarRegistry.lookup(s).isPresent(), s);
            assertEquals(s, SectionGrammarRegistry.lookup(s).orElseThrow().name());
        }
        assertTrue(SectionGrammarRegistry.lookup("NoSuchSection").isEmpty());
        // lexable(): what main's Java lexer reads (LexerRegistryAgreementTest's check, here on the built-ins alone)
        java.util.Set<String> lexable = new java.util.TreeSet<>();
        for (RustParsers.BuiltInSection s : RustParsers.provider().builtInSections()) {
            if (s.lexable()) {
                lexable.add(s.name());
            }
            assertEquals(s.lexable(), SectionGrammarRegistry.all().get(s.name()).lexable(), s.name());
        }
        assertEquals(new java.util.TreeSet<>(Lexer.lexableSections()), lexable);
        assertFalse(SectionGrammarRegistry.lookup("Diagram").orElseThrow().lexable());
        // a built-in is read by the walk, never through the SPI: main's words
        IllegalStateException wiring = assertThrows(IllegalStateException.class,
                () -> SectionGrammarRegistry.lookup("Pure").orElseThrow().parse(null, null));
        assertEquals("built-in section 'Pure' parses through the main pipeline, not the SPI", wiring.getMessage());
    }

    @Test
    void theTokenEntriesReadACallersTokensAsTheTextDoorsReadTheText() {
        for (GrammarLevel dialect : GrammarLevel.values()) {
            for (String text : List.of("1 + 2", "$x->filter(y | $y.name == 'a')->size()", "|a::A.all()->project(~[n: x | $x.name])")) {
                assertEquals(SpecParser.parse(text, dialect), SpecParser.parse(Lexer.tokenize(text), dialect), text);
            }
            String block = "let x = 1 + 2; $x->toString();";
            List<ValueSpecification> read = SpecParser.parseCodeBlock(block, dialect);
            assertEquals(2, read.size());
            assertEquals(read, SpecParser.parseCodeBlock(Lexer.tokenize(block), dialect));
            assertEquals(read, SpecParser.parseCodeBlock(Lexer.tokenize(block), "", dialect));
            assertEquals(read, SpecParser.parseInstanceData(Lexer.tokenize(block), "", dialect));
        }
    }

    @Test
    void aSliceOfAFilesTokensKeepsTheFilesPlaces() {
        // as main's ElementParser hands a function's body over: the tokens between its braces, their offsets the file's
        TokenStream file = Lexer.tokenize(MODEL);
        int open = -1;
        int close = -1;
        for (int i = 0; i < file.count(); i++) {
            if (file.type(i) == TokenType.BRACE_OPEN) {
                open = i;
            } else if (file.type(i) == TokenType.BRACE_CLOSE) {
                close = i;
            }
        }
        ValueSpecification body = SpecParser.parse(file.slice(open + 1, close), GrammarLevel.LEGEND_ENGINE);
        // the function's body as the model door reads it: the same record, at the same place in the file
        Protocol.PureModelContextData model = PmcdParser.parse(MODEL, GrammarLevel.LEGEND_ENGINE).model();
        Protocol.PFunction f = model.elements().stream().filter(Protocol.PFunction.class::isInstance)
                .map(Protocol.PFunction.class::cast).findFirst().orElseThrow();
        assertEquals(f.body(), List.of(body));
        // a span source id is carried into the spans
        List<ValueSpecification> named = SpecParser.parseCodeBlock(file.slice(open + 1, close), "a::M",
                GrammarLevel.LEGEND_ENGINE);
        assertTrue(named.toString().contains("a::M"), named.toString());
    }

    @Test
    void aTokenEntrysErrorIsMainsCursors() {
        // past a stream's last token: at that token's end (TokenStreamCursor.throwAt), whatever blanks follow
        ParseException open = assertThrows(ParseException.class,
                () -> SpecParser.parse(Lexer.tokenize("1 +   "), GrammarLevel.LEGEND_ENGINE));
        assertEquals(List.of(1, 4), List.of(open.line(), open.column()));
        assertThrows(NullPointerException.class, () -> SpecParser.parse((TokenStream) null, GrammarLevel.LEGEND_ENGINE));
    }

    /** What the four token entries answer for {@code date} where it stands in {@code tokens}: the placed
     *  {@link ParseException} the text door answers. */
    private static void refusedAt(int line, int column, TokenStream tokens, GrammarLevel dialect) {
        List<org.junit.jupiter.api.function.Executable> entries = List.of(
                () -> SpecParser.parse(tokens, dialect),
                () -> SpecParser.parseCodeBlock(tokens, dialect),
                () -> SpecParser.parseCodeBlock(tokens, "a::M", dialect),
                () -> SpecParser.parseInstanceData(tokens, "a::M", dialect));
        for (org.junit.jupiter.api.function.Executable entry : entries) {
            ParseException refused = assertThrows(ParseException.class, entry);
            assertEquals(List.of(line, column), List.of(refused.line(), refused.column()), refused.getMessage());
            assertEquals("[" + line + ":" + column + "] invalid date literal '" + OFFSET_DATE
                    + "': Invalid date 'FEBRUARY 30'", refused.getMessage());
        }
    }

    private static final String OFFSET_DATE = "%2024-02-30T10:00+0500";

    /** The texts main's SpecParser answers with a raw JDK exception at its text door and its token entries alike
     *  (measured on main's jars, 2026-12-21: DateTimeException, NumberFormatException, IllegalArgumentException,
     *  StringIndexOutOfBoundsException, IndexOutOfBoundsException, at every dialect): rust/lite-front/PARITY.md rows
     *  3, 6, 8, 9, 83, 84, 86. lite_front::probes::tests holds the same list. */
    private static final List<String> MAIN_CRASHES_ON = List.of(
            OFFSET_DATE, "%2023-02-29T10:30+0100", "@Varchar(99999999999999999999)", "1.5ed", "1.5e+d", "1.5ef",
            "1.5e", "1.5e99999999999d", "1.ed", "1.e+", "1.e", "'x\\u12'::f()", "'''\\u12'''", "'''\nDo", "'''", "#{",
            "#/");

    @Test
    void whatMainCrashesOnIsThePlacedRefusalOfTheTextDoorAtEveryTokenEntry() {
        // each a crash-to-error difference of the text door's (PARITY.md, "The token entries"): the entries answer
        // the text door's own ParseException, class, place and words
        for (String text : MAIN_CRASHES_ON) {
            for (GrammarLevel dialect : GrammarLevel.values()) {
                ParseException door = assertThrows(ParseException.class, () -> SpecParser.parse(text, dialect), text);
                TokenStream tokens = Lexer.tokenize(text);
                List<org.junit.jupiter.api.function.Executable> entries = List.of(
                        () -> SpecParser.parse(tokens, dialect),
                        () -> SpecParser.parseCodeBlock(tokens, dialect),
                        () -> SpecParser.parseCodeBlock(tokens, "a::M", dialect),
                        () -> SpecParser.parseInstanceData(tokens, "a::M", dialect));
                for (org.junit.jupiter.api.function.Executable entry : entries) {
                    ParseException refused = assertThrows(ParseException.class, entry, text);
                    assertEquals(door.getMessage(), refused.getMessage(), text + " at " + dialect);
                    assertEquals(List.of(door.line(), door.column()), List.of(refused.line(), refused.column()), text);
                }
            }
        }
    }

    @Test
    void anImpossibleDateWithAnOffsetIsThePlacedRefusalOfTheTextDoorAtEveryTokenEntry() {
        // rust/lite-front/PARITY.md row 3, the coordinator's call 3 on the parser gate (2026-12-21): main's token
        // entries let a raw java.time.DateTimeException out (OffsetDateLiteralKnownDefectTest pins it at the text
        // door); the overlay's answer is the ParseException SpecParser.parse(String) gives, at the literal
        for (GrammarLevel dialect : GrammarLevel.values()) {
            ParseException door = assertThrows(ParseException.class, () -> SpecParser.parse(OFFSET_DATE, dialect));
            assertEquals("[1:1] invalid date literal '" + OFFSET_DATE + "': Invalid date 'FEBRUARY 30'",
                    door.getMessage());
            refusedAt(1, 1, Lexer.tokenize(OFFSET_DATE), dialect);
            // a slice of a file's tokens: the literal's place in the file
            TokenStream file = Lexer.tokenize("function a::f(): Any[1]\n{\n  " + OFFSET_DATE + "\n}");
            int at = -1;
            for (int i = 0; i < file.count(); i++) {
                if (file.text(i).equals(OFFSET_DATE)) {
                    at = i;
                }
            }
            assertTrue(at > 0, "the literal's token");
            refusedAt(3, 3, file.slice(at, at + 1), dialect);
        }
    }

    @Test
    void mainsCallersOfTheTokenEntriesPassThePlacedRefusalOn() {
        // No caller of main's recovers from a ParseException around a token entry (measured at main's pin
        // 5947f98e7b: no catch in ElementParser, MappingProtocolParser, the section grammars or the ide package), so
        // the text main crashes on is refused, never read on: main's ElementParser, driven as the ide package and
        // spec's PreludeGenerator drive it, over a function whose body holds the date
        String model = "function a::f(): Any[1]\n{\n  " + OFFSET_DATE + "\n}";
        for (GrammarLevel dialect : GrammarLevel.values()) {
            TokenStream file = Lexer.tokenize(model);
            ParseException at = assertThrows(ParseException.class,
                    () -> ElementParser.at(file, 0, dialect).parseFunctionProtocol());
            assertEquals(List.of(3, 3), List.of(at.line(), at.column()), at.getMessage());
            ParseException single = assertThrows(ParseException.class, () -> ElementParser.parseSingle(file, dialect));
            assertEquals(List.of(3, 3), List.of(single.line(), single.column()), single.getMessage());
            // and the model door, Rust's whole walk, answers the same refusal for the same text
            ParseException door = assertThrows(ParseException.class, () -> PmcdParser.parse(model, dialect));
            assertEquals(at.getMessage(), door.getMessage());
        }
        String jar = ElementParser.class.getProtectionDomain().getCodeSource().getLocation().getPath();
        assertFalse(jar.contains("core_rust"), "ElementParser is main's: " + jar);
    }
}
