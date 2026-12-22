// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.parser;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A TEXT NESTED PAST THE PARSER'S LIMIT IS REFUSED AT THE TOKEN THAT PASSES IT, AND A LONG CHAIN ANSWERS (stage G,
 * step G5, bar item 4; docs/rust-port/PARSER_FUZZ.md). Main's Java answers a nesting as deep as its thread's stack
 * holds and raises {@code StackOverflowError} past that (a default thread: 2,000 to 35,000 levels by the shape); the
 * Rust parser counts the levels and refuses the 65,537th with a placed {@link ParseException} -- never a crash, never
 * the JVM's death -- and a chain it reads in a loop ({@code 1<1<1...}) has no limit: main answers it at any length.
 * This target carries the parser layer for itself, so the parser under test is Rust's whatever the flag says.
 */
class NestingLimitRefusalTest {

    /** {@code lite_front::stack::LIMIT}. */
    private static final int LIMIT = 65_536;

    /** The chain's length in the lane, which is this target's heap's: at 1,000,000 links ({@code
     *  -Dlegend.lite.deepChain}) the test JVM is out of heap reading the answer (1.7 GB of JSON at 4,000,000). The
     *  chains to 4,000,000 links are measured outside the lane (docs/rust-port/PARSER_FUZZ.md). */
    private static final int CHAIN = Integer.getInteger("legend.lite.deepChain", 100_000);

    @Test
    void aNestingPastTheLimitIsRefusedAtTheTokenThatPassesIt() {
        // the expression is level 1 and each parenthesis opens one more: the operand after LIMIT parentheses is the
        // first level past the limit, at column LIMIT + 1
        String deep = "(".repeat(70_000) + "1" + ")".repeat(70_000);
        for (GrammarLevel dialect : GrammarLevel.values()) {
            ParseException refused = assertThrows(ParseException.class, () -> SpecParser.parse(deep, dialect));
            assertEquals(1, refused.line(), "the refusal is placed");
            assertEquals(LIMIT + 1, refused.column(), "at the token that passes the limit");
            assertTrue(refused.getMessage().contains("nests deeper than the parser's limit of 65536 levels"),
                    refused.getMessage());
        }
    }

    @Test
    void theOtherDoorsRefuseItTheSameWay() {
        String deep = "!".repeat(70_000) + "true";
        ParseException lambda = assertThrows(ParseException.class, () -> SpecParser.parseLambda("|" + deep));
        assertEquals(1, lambda.line());
        assertTrue(lambda.getMessage().contains("nests deeper than the parser's limit"), lambda.getMessage());
        ParseException block = assertThrows(ParseException.class,
                () -> SpecParser.parseCodeBlock("1;\n" + deep, GrammarLevel.LEGEND_LITE));
        assertEquals(2, block.line());
        assertEquals(LIMIT + 1, block.column());
        ParseException model = assertThrows(ParseException.class,
                () -> PmcdParser.parse("Class a::A { }\nfunction a::f(): Any[*]\n{\n" + deep + "\n}",
                        GrammarLevel.LEGEND_LITE));
        assertEquals(4, model.line());
        assertTrue(model.getMessage().contains("nests deeper than the parser's limit"), model.getMessage());
    }

    @Test
    void aNestingAtTheLimitAnswers() {
        // LIMIT - 1 prefixes: the operand is level LIMIT. Main's Java overflows a default thread's stack from 31,659
        // `!` and from 17,812 parentheses; here the records, LIMIT - 1 `not`s deep, come back through the hand-off,
        // read on a thread sized to the answer
        for (GrammarLevel dialect : GrammarLevel.values()) {
            assertNotNull(SpecParser.parse("!".repeat(LIMIT - 1) + "true", dialect));
            assertNotNull(SpecParser.parse("(".repeat(LIMIT - 1) + "1" + ")".repeat(LIMIT - 1), dialect));
        }
    }

    @Test
    void aLongChainAnswers() {
        for (String link : new String[] {"<1", ".b", "+1", "&&true"}) {
            String first = link.equals(".b") ? "$x" : link.equals("&&true") ? "true" : "1";
            String chain = first + link.repeat(CHAIN);
            for (GrammarLevel dialect : GrammarLevel.values()) {
                assertNotNull(SpecParser.parse(chain, dialect), link + " x " + CHAIN + " at " + dialect);
            }
        }
    }
}
