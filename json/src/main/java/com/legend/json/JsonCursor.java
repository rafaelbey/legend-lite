// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.json;

/**
 * A JSON text read front to back, one value at a time, by a reader that builds its own records from it (the protocol's
 * readers, {@code com.legend.protocol}): no tree of nodes and no index of the text. The reader asks what the next value
 * is ({@link #kind}) and takes it: an object's fields one by one ({@link #enterObject}, {@link #nextKey}), an array's
 * items ({@link #enterArray}, {@link #nextItem}), a scalar ({@link #string}, {@link #number}, {@link #bool},
 * {@link #nul}), a value it keeps as JSON ({@link #tree}) or one it passes ({@link #skip}).
 *
 * <p>The text is checked as {@link Json#parse} checks it, by the same parser, with the same messages at the same
 * places, as far as it is read: a reader reads a document to its end ({@link #end}), so all of it is checked, the
 * values it passes too. A key the parser has read before in the document is the same {@code String} again (its
 * table of short strings), so a reader's switch on a key copies nothing. {@link #mark} and {@link #reset} return to a
 * value the reader passed: a field read after one written later, or one looked ahead for.
 *
 * <p>(2026-12-16, {@code docs/designs/2026-12-16-pmcd-one-pass-reader.md}, amended: the protocol's readers read a
 * model's text through this cursor; the index they read before, of every value, cost more than the readers' work.)
 */
public final class JsonCursor {

    /** A value's kind ({@link #kind}). */
    public static final int OBJECT = 0;
    public static final int ARRAY = 1;
    public static final int STRING = 2;
    public static final int NUMBER = 3;
    public static final int TRUE = 4;
    public static final int FALSE = 5;
    public static final int NULL = 6;

    /** The most numbers a shape holds ({@link #shaped}). */
    public static final int SHAPED_NUMBERS = 8;

    private final Json.Parser p;
    /** Whether a place names a text's line and column: not for a text written from a tree ({@link #of(Json.Node)}). */
    private final boolean placed;
    /** Whether the container entered last has given none of its members yet. */
    private boolean first;
    /** The numbers the last {@link #shaped} read. */
    private final int[] shapedNumbers = new int[SHAPED_NUMBERS];

    private JsonCursor(String text, Json.Config config, boolean placed, int at) {
        this.p = new Json.Parser(text, config);
        this.placed = placed;
        p.pos = at;
    }

    /** A cursor at the start of {@code text}. */
    public static JsonCursor of(String text, Json.Config config) {
        return new JsonCursor(text, config, true, 0);
    }

    /** A cursor at the value at {@code offset} of {@code text}, read as a document of its own from there (its places
     *  still the text's). */
    public static JsonCursor at(String text, int offset, Json.Config config) {
        return new JsonCursor(text, config, true, offset);
    }

    /** A cursor over {@code json} written and read again: a value a reader made, not one a text held, so no
     *  {@link #place} names anywhere in it. */
    public static JsonCursor of(Json.Node json) {
        return new JsonCursor(Json.toCompact(json), new Json.Config(Integer.MAX_VALUE), false, 0);
    }

    public String text() {
        return p.src;
    }

    /** The next value's kind; refused at the text's end. Anything that starts no other kind is a number, refused when
     *  read as {@link Json#parse} refuses it. */
    public int kind() {
        p.skipWs();
        if (p.pos >= p.src.length()) {
            throw p.error("Unexpected end of input");
        }
        return switch (p.src.charAt(p.pos)) {
            case '{' -> OBJECT;
            case '[' -> ARRAY;
            case '"' -> STRING;
            case 't' -> TRUE;
            case 'f' -> FALSE;
            case 'n' -> NULL;
            default -> NUMBER;
        };
    }

    /** Where the next value starts in the text. */
    public int offset() {
        p.skipWs();
        return p.pos;
    }

    /**
     * {@code "line L, column C"} of {@code offset} in the text, as a refusal names it; null for a text written from a
     * tree ({@link #of(Json.Node)}). Counted when asked: a refusal's, never a read's.
     */
    public @com.legend.base.Nullable String place(int offset) {
        if (!placed) {
            return null;
        }
        String text = p.src;
        int line = 1;
        int lineStart = 0;
        for (int i = 0; i < offset; i++) {
            if (text.charAt(i) == '\n') {
                line++;
                lineStart = i + 1;
            }
        }
        return "line " + line + ", column " + (offset - lineStart + 1);
    }

    // ---------------------------------------------------------------------
    // Containers
    // ---------------------------------------------------------------------

    /** Into the object that is the next value: its fields are then given by {@link #nextKey}. */
    public void enterObject() {
        p.skipWs();
        p.expect('{');
        p.enterContainer();
        first = true;
    }

    /**
     * The next field's key, the cursor at its value, which the reader takes before it asks again; null when the object
     * has no more fields, the cursor past its end. A key read before in the document is the same {@code String}.
     */
    public @com.legend.base.Nullable String nextKey() {
        p.skipWs();
        if (first) {
            first = false;
            if (p.peek() == '}') {
                p.pos++;
                p.leaveContainer();
                return null;
            }
        } else {
            char c = p.next();
            if (c == '}') {
                p.leaveContainer();
                return null;
            }
            if (c != ',') {
                throw p.error("Expected ',' or '}' in object");
            }
            p.skipWs();
        }
        String key = p.parseString();
        p.skipWs();
        p.expect(':');
        return key;
    }

    /** Into the array that is the next value: its items are then given by {@link #nextItem}. */
    public void enterArray() {
        p.skipWs();
        p.expect('[');
        p.enterContainer();
        first = true;
    }

    /** Whether the array has another item, the cursor at it, which the reader takes before it asks again; false when
     *  it has no more, the cursor past its end. */
    public boolean nextItem() {
        p.skipWs();
        if (first) {
            first = false;
            if (p.peek() == ']') {
                p.pos++;
                p.leaveContainer();
                return false;
            }
            return true;
        }
        char c = p.next();
        if (c == ']') {
            p.leaveContainer();
            return false;
        }
        if (c != ',') {
            throw p.error("Expected ',' or ']' in array");
        }
        return true;
    }

    // ---------------------------------------------------------------------
    // Scalars and whole values
    // ---------------------------------------------------------------------

    /** The string that is the next value; a short one read before in the document is the same {@code String}. */
    public String string() {
        p.skipWs();
        return p.parseString();
    }

    /** The number that is the next value, as {@link Json#parse} reads it. */
    public Json.Num number() {
        p.skipWs();
        return p.parseNumber();
    }

    /** The boolean that is the next value. */
    public boolean bool() {
        p.skipWs();
        return p.parseBool().value();
    }

    /** The null that is the next value. */
    public void nul() {
        p.skipWs();
        p.parseNull();
    }

    /**
     * The object that is the next value, taken at once when the text spells it exactly as {@code shape} does: the
     * shape's characters one for one, each {@code #} of it a whole number of one to nine digits with no sign and no
     * zero before it, kept for {@link #shapedNumber}. A writer spells a small object it writes many thousands of times
     * one way, and read so it costs one pass over its characters, where its fields read one by one cost a key looked
     * up and a number parsed for each.
     *
     * <p>False, the cursor where it was, when the text spells the object any other way, or the object lies deeper
     * than a document may go: the reader then reads it field by field, which accepts or refuses it as it does any
     * object. {@code shape} is a JSON object, whitespace and all, with {@code #} where a number goes, and holds at
     * most {@link #SHAPED_NUMBERS} of them.
     */
    public boolean shaped(String shape) {
        p.skipWs();
        if (p.depth >= p.config.maxDepth()) {
            return false;
        }
        String text = p.src;
        int end = text.length();
        int at = p.pos;
        int numbers = 0;
        for (int i = 0, n = shape.length(); i < n; i++) {
            char expected = shape.charAt(i);
            if (expected != '#') {
                if (at >= end || text.charAt(at) != expected) {
                    return false;
                }
                at++;
                continue;
            }
            int from = at;
            int value = 0;
            for (char c; at < end && (c = text.charAt(at)) >= '0' && c <= '9'; at++) {
                value = value * 10 + (c - '0');
            }
            int digits = at - from;
            if (digits == 0 || digits > 9 || (digits > 1 && text.charAt(from) == '0')) {
                return false;
            }
            shapedNumbers[numbers++] = value;
        }
        p.pos = at;
        first = false;
        return true;
    }

    /** The {@code i}th number, from 0, of the object {@link #shaped} took last. */
    public int shapedNumber(int i) {
        return shapedNumbers[i];
    }

    /** The next value and all it holds, as {@link Json#parse} builds it. */
    public Json.Node tree() {
        p.skipWs();
        return p.parseValue();
    }

    /** Past the next value and all it holds, each checked as {@link Json#parse} checks it, nothing kept. */
    public void skip() {
        p.skipWs();
        if (p.pos >= p.src.length()) {
            throw p.error("Unexpected end of input");
        }
        switch (p.src.charAt(p.pos)) {
            case '{' -> {
                enterObject();
                while (nextKey() != null) {
                    skip();
                }
            }
            case '[' -> {
                enterArray();
                while (nextItem()) {
                    skip();
                }
            }
            case '"' -> p.skipString();
            case 't', 'f' -> p.parseBool();
            case 'n' -> p.parseNull();
            default -> {
                int start = p.pos;
                int kind = p.scanNumber();
                if ((kind & Json.Parser.UNSURE) != 0) {
                    // read, so that it is refused as Json.parse refuses it (or passed as it passes it)
                    Json.Parser.numberOf(p.src, start, p.pos, (kind & Json.Parser.FLOAT) != 0,
                            (kind & Json.Parser.ASCII) != 0);
                }
            }
        }
        first = false;
    }

    /** The end of the document: nothing but whitespace after its value, or refused as {@link Json#parse} refuses it. */
    public void end() {
        p.skipWs();
        if (p.pos < p.src.length()) {
            throw p.error("Unexpected trailing content");
        }
    }

    // ---------------------------------------------------------------------
    // Coming back
    // ---------------------------------------------------------------------

    /** The cursor's state, for {@link #reset}: where it is, how deep, and whether its container has given a member. */
    public long mark() {
        p.skipWs();
        return (long) p.pos | (long) p.depth << 32 | (first ? 1L << 62 : 0L);
    }

    /** The cursor back (or on) at a state {@link #mark} gave. */
    public void reset(long mark) {
        p.pos = (int) mark;
        p.depth = (int) (mark >>> 32) & 0x3FFF_FFFF;
        first = (mark & 1L << 62) != 0;
    }
}
