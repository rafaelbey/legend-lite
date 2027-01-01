package com.legend.lexer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** W0.8: an island's content is lexed in place -- the range's tokens carry the source's own offsets and the
 *  outer stream's line index, so a span inside an island is the document's span with no padded copy. */
class LexRangeTest {

    private static final String SOURCE = "###Mapping\nMapping a::M\n(\n  *a::C: Pure { ~src a::S }\n)\n"
            + "###Data\nData a::D #{ ExternalFormat #{ contentType: 'x'; data: 'y'; }# }#\n";

    @Test
    void theRangeCarriesTheSourcesOwnOffsetsAndLines() {
        TokenStream outer = Lexer.tokenize(SOURCE);
        int from = SOURCE.indexOf("ExternalFormat");
        int to = SOURCE.indexOf("}#", from);
        TokenStream inner = outer.lexRange(from, to);
        assertEquals("ExternalFormat", inner.text(0));
        assertEquals(from, inner.start(0), "the first token starts where the range starts, in the source's offsets");
        assertEquals(outer.lineOf(from), inner.startLine(0), "the line is the document's");
        assertEquals(outer.columnOf(from), inner.startColumn(0), "the column is the document's");
        assertSame(SOURCE, inner.source(), "the same source, not a copy");
        assertTrue(inner.end(inner.count() - 1) <= to, "no token reaches past the range");
    }

    @Test
    void aRangeReadFromALineAboveReportsEveryPositionThatManyLinesUp() {
        TokenStream outer = Lexer.tokenize(SOURCE);
        int from = SOURCE.indexOf("ExternalFormat");
        int to = SOURCE.indexOf("}#", from);
        TokenStream plain = outer.lexRange(from, to);
        TokenStream raised = outer.lexRange(from, to, 2);
        assertEquals(plain.count(), raised.count(), "the same tokens");
        for (int i = 0; i < plain.count(); i++) {
            assertEquals(plain.start(i), raised.start(i), "the offsets are the source's own");
            assertEquals(plain.startLine(i) - 2, raised.startLine(i), "a token starts two lines up");
            assertEquals(plain.endLine(i) - 2, raised.endLine(i), "and ends two lines up");
            assertEquals(plain.startColumn(i), raised.startColumn(i), "its columns are its own");
            assertEquals(plain.endColumn(i), raised.endColumn(i));
        }
        assertEquals(outer.lineOf(from) - 2, raised.lineOf(from), "a line by offset is read two lines up too");
        assertEquals(outer.columnOf(from), raised.columnOf(from));
        assertEquals(plain.startLine(1) - 2, raised.slice(1, raised.count()).startLine(0), "a slice keeps the shift");
        int inner = raised.start(raised.count() - 1);
        assertEquals(plain.lineOf(inner) - 2, raised.lexRange(inner, to).startLine(0),
                "and so does a range lexed again inside it");
    }

    @Test
    void aLinesStartIsItsOffsetInTheSource() {
        TokenStream outer = Lexer.tokenize(SOURCE);
        assertEquals(0, outer.lineStart(1));
        assertEquals(SOURCE.indexOf("Mapping a::M"), outer.lineStart(2));
        for (int i = 0; i < outer.count(); i++) {
            assertEquals(outer.start(i), outer.lineStart(outer.startLine(i)) + outer.startColumn(i) - 1,
                    "a token's line and column lead back to its offset");
        }
        assertEquals(-1, outer.lineStart(0), "the source has no line 0");
        assertEquals(-1, outer.lineStart(outer.lineOf(SOURCE.length()) + 1), "nor one past its last");
        int from = SOURCE.indexOf("ExternalFormat");
        TokenStream raised = outer.lexRange(from, SOURCE.indexOf("}#", from), 2);
        assertEquals(outer.lineStart(outer.lineOf(from)), raised.lineStart(raised.lineOf(from)),
                "a raised range's line starts where the line it stands on starts");
    }

    @Test
    void aRangeOutsideTheSourceIsRefused() {
        TokenStream outer = Lexer.tokenize(SOURCE);
        assertThrows(IndexOutOfBoundsException.class, () -> outer.lexRange(5, SOURCE.length() + 1));
        assertThrows(IndexOutOfBoundsException.class, () -> outer.lexRange(9, 3));
    }
}
