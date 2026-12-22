// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import com.legend.ffi.Lite;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.function.Executable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A TEXT WHOSE ANSWER NO JAVA STRING HOLDS IS REFUSED, PLACED (stage G, step G5, bar item 4; the owner's ruling of
 * 2026-12-22; docs/rust-port/PARSER_FUZZ.md, "A known difference from main"). The Rust parser's answer crosses to
 * Java as one string. A chain of 5,000,000 comparisons, a 10 MB text, has records of more than 2^31 bytes: main's
 * Java parser answers it (to 20,000,000 links, measured), and the hand-off threw a raw
 * {@code IllegalArgumentException} "String too large" from {@code MemorySegment.getString}. Now the library decides
 * the size where it knows it and the door refuses the text: a {@link ParseException} at line 1, column 1 -- the
 * start of the whole text, since no token of it is at fault -- in the words "answer too large". Natively the Rust
 * parser still answers. This is a difference from main on valid input, listed as one (class
 * behaviour-through-the-hand-off), not an error-only difference.
 *
 * <p>THE LANE'S CASES LOWER THE LIMIT ({@link Lite#answerLimit}) so that an answer of a megabyte is past it, and put
 * it back: an answer of 2 GiB is not a lane's input (the real case's process holds 7 GB, measured, its heap 512 MB).
 * THE REAL CASE, the JVM's own limits and the 10 MB text, runs with {@code -Dlegend.lite.answerTooLarge=full}
 * ({@code --jvmopt} under Bazel; measured: docs/rust-port/PARSER_FUZZ.md). This target carries the parser layer for
 * itself, so the parser under test is Rust's whatever the flag says.
 */
class AnswerTooLargeRefusalTest {

    /** The limit the lane's cases lower the hand-off to, in bytes: under the records of 5,000 links (2 MB). */
    private static final int LOWERED = 200_000;

    private static final String CHAIN = "1" + "<1".repeat(5_000);
    private static final String FUNCTION = "function a::f(): Any[*]\n{\n" + CHAIN + "\n}";

    /** {@code asks}, with the hand-off's limits lowered to {@code limits} and put back after. */
    private static void lowered(String limits, Runnable asks) {
        String before = Lite.shared().answerLimit(limits);
        try {
            asks.run();
        } finally {
            Lite.shared().answerLimit(before);
        }
    }

    private static void refusedAtTheTextsStart(String door, int limit, Executable ask) {
        ParseException refused = assertThrows(ParseException.class, ask, door);
        assertEquals(1, refused.line(), door + ": the refusal is placed at the text's start");
        assertEquals(1, refused.column(), door);
        assertTrue(refused.getMessage().contains("answer too large: the text's answer is more than the " + limit
                + " bytes its caller takes"), door + ": " + refused.getMessage());
    }

    @Test
    void theLimitsAreThisJvms() {
        // Integer.MAX_VALUE - 8 (getString's), and one under Integer.MAX_VALUE >> 1 (a UTF-16 String's bytes)
        assertEquals((Integer.MAX_VALUE - 8) + "," + ((Integer.MAX_VALUE >> 1) - 1), Lite.shared().answerLimit(""));
    }

    @Test
    void everyDoorRefusesAnAnswerPastTheLimitAtTheTextsStart() {
        lowered(LOWERED + "," + LOWERED, () -> {
            for (GrammarLevel dialect : GrammarLevel.values()) {
                refusedAtTheTextsStart("spec at " + dialect, LOWERED, () -> SpecParser.parse(CHAIN, dialect));
                refusedAtTheTextsStart("block at " + dialect, LOWERED, () -> SpecParser.parseCodeBlock(CHAIN, dialect));
                refusedAtTheTextsStart("lambda at " + dialect, LOWERED, () -> SpecParser.parseLambda(CHAIN, dialect));
                refusedAtTheTextsStart("model at " + dialect, LOWERED, () -> PmcdParser.parse(FUNCTION, dialect));
            }
            refusedAtTheTextsStart("sections", LOWERED, () -> PmcdParser.parseSections(FUNCTION));
            refusedAtTheTextsStart("document", LOWERED, () -> PmcdParser.parseDocument(FUNCTION, true));
            refusedAtTheTextsStart("lambdaJson", LOWERED, () -> SpecParser.lambdaJson(CHAIN, true));
        });
        // the limits back: the same texts answer
        for (GrammarLevel dialect : GrammarLevel.values()) {
            assertNotNull(SpecParser.parse(CHAIN, dialect));
            assertNotNull(PmcdParser.parse(FUNCTION, dialect));
        }
        assertNotNull(PmcdParser.parseDocument(FUNCTION, true));
        assertNotNull(SpecParser.lambdaJson(CHAIN, true));
        assertEquals(0, Lite.shared().unfreed());
    }

    @Test
    void anAnswerWithACharacterAboveU00ffHasTheSmallerLimit() {
        // such a String is UTF-16: Java sizes it by the bytes it decodes, and refuses half as many. U+00E9 is
        // Latin-1 (one byte of a Java String), U+20AC is not
        String latin = "'\u00e9'" + "<1".repeat(5_000);
        String wide = "'\u20ac'" + "<1".repeat(5_000);
        lowered((Integer.MAX_VALUE - 8) + "," + LOWERED, () -> {
            assertNotNull(SpecParser.parse(latin, GrammarLevel.LEGEND_LITE));
            assertNotNull(SpecParser.parse(CHAIN, GrammarLevel.LEGEND_LITE));
            refusedAtTheTextsStart("spec, wide", LOWERED, () -> SpecParser.parse(wide, GrammarLevel.LEGEND_LITE));
        });
        assertNotNull(SpecParser.parse(wide, GrammarLevel.LEGEND_LITE));
    }

    /** The real case: no limit lowered. 5,000,000 links' records are more than 2^31 bytes; 2,600,000 links' with a
     *  character above U+00FF are more than 2^30. The process holds 7 GB (measured), nearly all of it Rust's. */
    @Test
    @EnabledIfSystemProperty(named = "legend.lite.answerTooLarge", matches = "full")
    void theRealAnswersPastTheJvmsLimitsAreRefused() {
        refusedAtTheTextsStart("5,000,000 links", Integer.MAX_VALUE - 8,
                () -> SpecParser.parse("1" + "<1".repeat(5_000_000), GrammarLevel.LEGEND_LITE));
        refusedAtTheTextsStart("2,600,000 links after a character above U+00FF", (Integer.MAX_VALUE >> 1) - 1,
                () -> SpecParser.parse("'\u20ac'" + "<1".repeat(2_600_000), GrammarLevel.LEGEND_LITE));
        assertEquals(0, Lite.shared().unfreed());
    }
}
