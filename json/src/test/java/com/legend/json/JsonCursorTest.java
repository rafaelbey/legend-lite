// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.json;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** The cursor reads what {@link Json#parse} reads, and refuses what it refuses, with its messages at its places. */
class JsonCursorTest {

    /** The value at the cursor, built from what the cursor gives, member by member. */
    private static Json.Node build(JsonCursor c) {
        return switch (c.kind()) {
            case JsonCursor.OBJECT -> {
                c.enterObject();
                LinkedHashMap<String, Json.Node> fields = new LinkedHashMap<>();
                for (String k; (k = c.nextKey()) != null; ) {
                    fields.put(k, build(c));
                }
                yield new Json.Obj(fields);
            }
            case JsonCursor.ARRAY -> {
                c.enterArray();
                List<Json.Node> items = new ArrayList<>();
                while (c.nextItem()) {
                    items.add(build(c));
                }
                yield new Json.Arr(items);
            }
            case JsonCursor.STRING -> new Json.Str(c.string());
            case JsonCursor.NUMBER -> c.number();
            case JsonCursor.TRUE, JsonCursor.FALSE -> new Json.Bool(c.bool());
            default -> {
                c.nul();
                yield Json.Null.INSTANCE;
            }
        };
    }

    private static String read(String text) {
        JsonCursor c = JsonCursor.of(text, Json.Config.DEFAULT);
        Json.Node n = build(c);
        c.end();
        return Json.toCompact(n);
    }

    private static void skip(String text) {
        JsonCursor c = JsonCursor.of(text, Json.Config.DEFAULT);
        c.skip();
        c.end();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{}", "[]", "1", "-0.0", "1e5", "\"a\"", "true", "false", "null", " { \"a\" : [ 1 , 2 , {} , [ ] ] } ",
            "{\"a\":1,\"b\":{\"c\":[true,false,null,\"x\\n\\u0041\"]},\"a\":2}",
            "[[[[]]],[{}],{\"\":\"\"}]", "{\"k\":12345678901234567890123}", "[0.1,-2.5E-3,7]"})
    void readsWhatParseReads(String text) {
        assertEquals(Json.toCompact(Json.parse(text)), read(text));
        skip(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "{", "[", "{\"a\":1,}", "[1,]", "{\"a\" 1}", "{\"a\":1 \"b\":2}", "[1 2]", "\"abc", "\"\\q\"",
            "{\"a\":tru}", "01", "1.", "-", "{} x", "{\"a\":", "\"\\u12\"", "\"a\u0001\"", "{1:2}", "[nul]",
            "{\"a\":{\"b\":[1,2,}]}}"})
    void refusesWhatParseRefuses(String text) {
        IllegalArgumentException parse = assertThrows(IllegalArgumentException.class, () -> Json.parse(text));
        IllegalArgumentException cursor = assertThrows(IllegalArgumentException.class, () -> read(text));
        assertEquals(parse.getMessage(), cursor.getMessage());
        IllegalArgumentException skipped = assertThrows(IllegalArgumentException.class, () -> skip(text));
        assertEquals(parse.getMessage(), skipped.getMessage());
    }

    /** A number in the grammar that {@link Json#parse} refuses as it reads it: an exponent its exact decimal does not
     *  hold, a digit not ASCII in a float. A skip passed them unread, and lite's request check with it (the second
     *  audit of PR #324, 2026-12-16, S1). */
    @ParameterizedTest
    @ValueSource(strings = {"1e99999999999", "[1e2147483649]", "{\"a\":1.5e-2147483647}", "[0.1e-2147483647]",
            "1.\u0663", "[1e\u0663]"})
    void refusesTheNumbersParseRefusesAsItReadsThem(String text) {
        refusesWhatParseRefuses(text);
    }

    /** ...and passes the ones it reads: an exponent of nine digits, or of ten with a zero first, and a whole number with
     *  another script's digit. */
    @ParameterizedTest
    @ValueSource(strings = {"1e999999999", "[1E-0000000001]", "{\"a\":1.5e-999999999}", "1\u0663"})
    void readsTheNumbersParseReads(String text) {
        readsWhatParseReads(text);
    }

    @Test
    void refusesNestingPastTheLimitAsParseDoes() {
        String deep = "[".repeat(40) + "]".repeat(40);
        Json.Config config = new Json.Config(32);
        IllegalArgumentException parse = assertThrows(IllegalArgumentException.class, () -> Json.parse(deep, config));
        IllegalArgumentException cursor = assertThrows(IllegalArgumentException.class, () -> {
            JsonCursor c = JsonCursor.of(deep, config);
            build(c);
        });
        assertEquals(parse.getMessage(), cursor.getMessage());
    }

    @Test
    void aKeyReadBeforeIsTheSameString() {
        JsonCursor c = JsonCursor.of("[{\"name\":1},{\"name\":2}]", Json.Config.DEFAULT);
        c.enterArray();
        c.nextItem();
        c.enterObject();
        String first = c.nextKey();
        c.number();
        assertNull(c.nextKey());
        c.nextItem();
        c.enterObject();
        assertSame(first, c.nextKey());
    }

    /** {@code count} distinct strings, then each of them again. */
    private static String eachTwice(int count) {
        StringBuilder text = new StringBuilder("[");
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < count; i++) {
                text.append(pass + i == 0 ? "" : ",").append("\"name").append(i).append('"');
            }
        }
        return text.append(']').toString();
    }

    /** The strings of {@link #eachTwice}'s text, in order. */
    private static List<String> strings(String text, Json.Config config) {
        JsonCursor c = JsonCursor.of(text, config);
        List<String> read = new ArrayList<>();
        c.enterArray();
        while (c.nextItem()) {
            read.add(c.string());
        }
        c.end();
        return read;
    }

    @Test
    void aReaderOfNamesKeepsEveryOne() {
        int count = Json.Config.FEW_NAMES * 3;
        List<String> read = strings(eachTwice(count), new Json.Config(64, Json.Config.EVERY_NAME));
        for (int i = 0; i < count; i++) {
            assertEquals("name" + i, read.get(i));
            assertSame(read.get(i), read.get(count + i));
        }
    }

    @Test
    void pastTheNamesAReaderKeepsAStringIsReadAnewAndEqual() {
        int count = Json.Config.FEW_NAMES * 3;
        List<String> read = strings(eachTwice(count), new Json.Config(64));
        for (int i = 0; i < count; i++) {
            assertEquals("name" + i, read.get(count + i));
            assertEquals(i < Json.Config.FEW_NAMES, read.get(i) == read.get(count + i), "string " + i);
        }
    }

    @Test
    void stringsThatShareAHashAreReadEqualAndFewOfThemKept() {
        // "Aa" and "BB" have one hash, so every string of thirteen of them has one hash: 8,192 distinct strings in one
        // run of the table. Each is read as itself, and no more are kept than a lookup probes for, so reading one
        // compares it with a bounded number of others however many the document spells
        int count = 1 << 13;
        StringBuilder text = new StringBuilder("[");
        List<String> spelled = new ArrayList<>();
        for (int pass = 0; pass < 2; pass++) {
            for (int i = 0; i < count; i++) {
                StringBuilder s = new StringBuilder();
                for (int bit = 0; bit < 13; bit++) {
                    s.append((i >> bit & 1) == 0 ? "Aa" : "BB");
                }
                spelled.add(s.toString());
                text.append(pass + i == 0 ? "" : ",").append('"').append(s).append('"');
            }
        }
        List<String> read = strings(text.append(']').toString(), new Json.Config(64, Json.Config.EVERY_NAME));
        assertEquals(spelled, read);
        int kept = 0;
        for (int i = 0; i < count; i++) {
            if (read.get(i) == read.get(count + i)) {
                kept++;
            }
        }
        assertEquals(true, kept > 0 && kept <= 64, "kept " + kept);
    }

    @Test
    void comesBackToAValueItPassed() {
        JsonCursor c = JsonCursor.of("{\"a\":{\"x\":[1,2]},\"b\":\"B\"}", Json.Config.DEFAULT);
        c.enterObject();
        assertEquals("a", c.nextKey());
        long a = c.mark();
        c.skip();
        assertEquals("b", c.nextKey());
        long b = c.mark();
        assertEquals("B", c.string());
        assertNull(c.nextKey());
        long end = c.mark();
        c.reset(a);
        assertEquals("{\"x\":[1,2]}", Json.toCompact(build(c)));
        c.reset(b);
        assertEquals("B", c.string());
        c.reset(end);
        c.end();
    }

    private static final String SHAPE = "{\"a\":#,\"b\":\"\",\"c\":#}";

    @Test
    void anObjectSpelledAsItsShapeIsTakenAtOnce() {
        JsonCursor c = JsonCursor.of(
                "{\"s\":{\"a\":12,\"b\":\"\",\"c\":0},\"t\":[ {\"a\":999999999,\"b\":\"\",\"c\":7} ,3]}",
                Json.Config.DEFAULT);
        c.enterObject();
        assertEquals("s", c.nextKey());
        assertTrue(c.shaped(SHAPE));
        assertEquals(12, c.shapedNumber(0));
        assertEquals(0, c.shapedNumber(1));
        assertEquals("t", c.nextKey());
        c.enterArray();
        assertTrue(c.nextItem());
        assertTrue(c.shaped(SHAPE));
        assertEquals(999999999, c.shapedNumber(0));
        assertEquals(7, c.shapedNumber(1));
        assertTrue(c.nextItem());
        assertEquals("3", Json.toCompact(c.number()));
        assertFalse(c.nextItem());
        assertNull(c.nextKey());
        c.end();
    }

    /** Spelled any other way the object is not taken: the cursor stays, and its fields read one by one answer, or
     *  refuse, as {@link Json#parse} does. */
    @ParameterizedTest
    @ValueSource(strings = {
            "{\"a\":1,\"b\":\"\",\"c\":2 }", "{ \"a\":1,\"b\":\"\",\"c\":2}", "{\"a\": 1,\"b\":\"\",\"c\":2}",
            "{\"b\":\"\",\"a\":1,\"c\":2}", "{\"a\":1,\"b\":\"x\",\"c\":2}", "{\"a\":1,\"b\":\"\",\"c\":2,\"d\":3}",
            "{\"a\":1,\"b\":\"\"}", "{\"a\":-1,\"b\":\"\",\"c\":2}", "{\"a\":1234567890,\"b\":\"\",\"c\":2}",
            "{\"a\":1.5,\"b\":\"\",\"c\":2}", "{\"a\":1e2,\"b\":\"\",\"c\":2}", "{\"a\":1,\"b\":\"\",\"c\":2.0}",
            "{\"a\":01,\"b\":\"\",\"c\":2}", "{\"a\":00,\"b\":\"\",\"c\":2}", "{\"a\":,\"b\":\"\",\"c\":2}",
            "{\"a\":1,\"b\":\"\",\"c\":}", "{\"a\":1,\"b\":\"\",\"c\":2", "{\"a\":1,\"b\":\"\",\"c\":", "{\"a\":1",
            "{\"a\":\u0661,\"b\":\"\",\"c\":2}", "{\"a\":true,\"b\":\"\",\"c\":2}", "[1,\"\",2]", "{}", "12", ""})
    void anObjectSpelledAnotherWayIsReadFieldByField(String text) {
        JsonCursor c = JsonCursor.of(text, Json.Config.DEFAULT);
        long before = c.mark();
        assertFalse(c.shaped(SHAPE));
        assertEquals(before, c.mark());
        String parsed;
        try {
            parsed = Json.toCompact(Json.parse(text));
        } catch (IllegalArgumentException refused) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> {
                build(c);
                c.end();
            });
            assertEquals(refused.getMessage(), e.getMessage());
            return;
        }
        assertEquals(parsed, Json.toCompact(build(c)));
        c.end();
    }

    /** An object one level too deep is not taken, so that reading it refuses the depth as any object's does. */
    @Test
    void anObjectPastTheNestingLimitIsNotTaken() {
        Json.Config config = new Json.Config(32);
        String object = "{\"a\":1,\"b\":\"\",\"c\":2}";
        JsonCursor at = JsonCursor.of("[".repeat(31) + object + "]".repeat(31), config);
        for (int i = 0; i < 31; i++) {
            at.enterArray();
            assertTrue(at.nextItem());
        }
        assertTrue(at.shaped(SHAPE));
        for (int i = 0; i < 31; i++) {
            assertFalse(at.nextItem());
        }
        at.end();

        String deep = "[".repeat(32) + object + "]".repeat(32);
        JsonCursor past = JsonCursor.of(deep, config);
        for (int i = 0; i < 32; i++) {
            past.enterArray();
            assertTrue(past.nextItem());
        }
        assertFalse(past.shaped(SHAPE));
        IllegalArgumentException parse = assertThrows(IllegalArgumentException.class, () -> Json.parse(deep, config));
        IllegalArgumentException cursor = assertThrows(IllegalArgumentException.class, () -> build(past));
        assertEquals(parse.getMessage(), cursor.getMessage());
    }

    @Test
    void namesTheLineAndColumnOfAPlace() {
        JsonCursor c = JsonCursor.of("{\n  \"a\": [1,\n    2]}", Json.Config.DEFAULT);
        c.enterObject();
        c.nextKey();
        c.enterArray();
        c.nextItem();
        c.number();
        c.nextItem();
        assertEquals("line 3, column 5", c.place(c.offset()));
        assertNull(JsonCursor.of(Json.parse("[1]")).place(1));
    }
}
