package com.legend.lexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** A source's tokens answer one {@code String} for each name it writes, in every slice and range of them. */
class NamesTest {

    @Test
    void aNameWrittenTwiceIsOneString() {
        TokenStream tokens = Lexer.tokenize("Class my::Person { name: my::Name[1]; } Class my::Name { }");
        assertEquals("my", tokens.text(1));
        assertSame(tokens.text(1), tokens.text(7));
        assertEquals("my::Name", tokens.name(tokens.start(7), tokens.end(9)));
        assertSame(tokens.name(tokens.start(7), tokens.end(9)), tokens.name(tokens.start(16), tokens.end(18)));
    }

    @Test
    void aSliceAndARangeShareTheirSourcesNames() {
        String source = "f(this) + g(this)";
        TokenStream tokens = Lexer.tokenize(source);
        String written = tokens.text(2);
        assertEquals("this", written);
        assertSame(written, tokens.slice(5, tokens.count()).text(2));
        assertSame(written, tokens.lexRange(source.indexOf("g("), source.length()).text(2));
    }

    @Test
    void aLongTextIsNotKept() {
        String text = "'" + "x".repeat(200) + "'";
        TokenStream tokens = Lexer.tokenize(text + " " + text);
        assertEquals(text, tokens.text(0));
        assertNotSame(tokens.text(0), tokens.text(1));
    }

    @Test
    void theNamesOfALargeSourceAreRightAndNearlyAllShared() {
        StringBuilder half = new StringBuilder();
        for (int i = 0; i < 5_000; i++) {
            half.append("name").append(i).append(" and some more text between\n");
        }
        TokenStream tokens = Lexer.tokenize(half.toString().repeat(2));
        int shared = 0;
        for (int i = 0; i < 5_000; i++) {
            String first = tokens.text(i * 6);
            assertEquals("name" + i, first);
            assertEquals(first, tokens.text((i + 5_000) * 6));
            shared += first == tokens.text((i + 5_000) * 6) ? 1 : 0;
        }
        assertTrue(shared > 4_900, "shared: " + shared);
    }
}
