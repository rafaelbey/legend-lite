// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.json.Json;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE ANSWER READ IN THE LIBRARY'S MEMORY IS THE ANSWER READ AS A STRING (stage S, step S4; {@link RustDialectAnswer},
 * {@link Lite#dialectAnswer}):
 * the hand-off decodes a large answer's SQL text straight from the library's bytes, so that the JVM's heap holds it as
 * main's own heap holds main's text and no more. Held here: every form the library answers text in, over every JSON
 * escape and every width of UTF-8, gives the nodes {@code Json.parse} gives of the same bytes as a {@code String};
 * whatever is not strictly such an answer is left to {@code Json.parse}, its errors its own; real answers of the
 * library read both ways are the same; and an answer is the library's until it is closed, a refusal's freed at once.
 */
class RustDialectAnswerTest {

    private static final int DEPTH = RustDialect.ANSWER_DEPTH;

    /** The JSON spellings of a string's inside, each well-formed: the reader decodes them itself. */
    private static final List<String> TEXTS = List.of(
            "",
            "SELECT 1",
            // every escape JSON has
            "a\\\"b\\\\c\\/d\\be\\ff\\ng\\rh\\ti",
            // \\u: NUL, a control, Latin-1's last, the first char past it, either case of digit
            "x\\u0000y\\u001fz\\u00ff",
            "x\\u00FFy\\u0100z\\uabCD",
            // a lone surrogate (main's Java text may hold one; UTF-8 cannot, so the library escapes it), and a pair
            "a\\ud800b",
            "a\\udfffb\\ud83d\\ude00c",
            // UTF-8 of two bytes: Latin-1 (U+00E9, U+00FF, U+0080) and past it (U+0100, U+07FF)
            "caf\u00e9 \u00ff \u0080",
            "\u0100 \u07ff",
            // of three (U+0800, U+4E2D, U+D7FF, U+E000, U+FFFF) and of four (U+10000, U+1F600, U+10FFFF)
            "\u0800 \u4e2d \ud7ff \ue000 \uffff",
            "\ud800\udc00 \ud83d\ude00 \udbff\udfff",
            // Latin-1 first and a wide char last (the builder changes its coder at the last char), and the reverse
            "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\u4e2d",
            "\u4e2daaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            // an escaped quote last, an escaped backslash last
            "a\\\"",
            "a\\\\");

    /** Insides that are no JSON string, or not strictly: left to {@code Json.parse}, whatever it makes of them. */
    private static final List<String> NOT_STRICT = List.of(
            "a\\xb",
            "a\\u12g4",
            "a\\u+123",
            "a\\u12",
            "a\u0001b",
            "a\nb",
            "a\\");

    /** The forms the library answers text in, around a string's inside. */
    private static List<String> forms(String inside) {
        String statement = "{\"sql\":\"" + inside + "\",\"binds\":[{\"parameter\":\"#n\",\"binding\":{\"_type\":"
                + "\"one\"}}],\"regions\":[],\"sites\":[{\"n\":1,\"kind\":\"K\",\"operands\":[\"\\\"}]\"]}]}";
        String types = "{\"types\":[{\"struct\":[[\"a \\\" ] } \\\\\",0]]},[],\"s\",7],\"answer\":";
        return List.of("\"" + inside + "\"", statement, types + "\"" + inside + "\"}", types + statement + "}");
    }

    private static <T> T inSegment(byte[] utf8, java.util.function.Function<MemorySegment, T> body) {
        try (Arena arena = Arena.ofConfined()) {
            // not at the segment's start, and nothing after: the reader is given its bounds
            MemorySegment segment = arena.allocate(utf8.length + 3L);
            MemorySegment.copy(utf8, 0, segment, JAVA_BYTE, 3, utf8.length);
            return body.apply(segment);
        }
    }

    /** What a reading gives: its node, or its exception's class and message. */
    private static Object outcome(Callable<Json.Node> reading) {
        try {
            Json.Node node = reading.call();
            // the nodes, and their text (an object's fields in their order)
            return List.of(node, Json.toCompact(node));
        } catch (Exception e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    private static void sameAsParsed(byte[] utf8, boolean inPlace, String what) {
        Object parsed = outcome(() -> Json.parse(new String(utf8, StandardCharsets.UTF_8), new Json.Config(DEPTH)));
        long before = RustDialectAnswer.IN_PLACE_FROM;
        try {
            RustDialectAnswer.IN_PLACE_FROM = 0;
            Object read = inSegment(utf8, s -> outcome(() -> RustDialectAnswer.read(s, 3, 3 + utf8.length, DEPTH)));
            assertEquals(parsed, read, what);
            Json.Node placed = inSegment(utf8, s -> RustDialectAnswer.inPlace(s, 3, 3 + utf8.length, DEPTH));
            if (inPlace) {
                assertNotNull(placed, "read in place: " + what);
                assertEquals(parsed, List.of(placed, Json.toCompact(placed)), what);
            } else {
                assertNull(placed, "left to Json.parse: " + what);
            }
            // under the length the in-place reading starts at: Json.parse's reading
            RustDialectAnswer.IN_PLACE_FROM = Long.MAX_VALUE;
            assertEquals(parsed,
                    inSegment(utf8, s -> outcome(() -> RustDialectAnswer.read(s, 3, 3 + utf8.length, DEPTH))), what);
        } finally {
            RustDialectAnswer.IN_PLACE_FROM = before;
        }
    }

    @Test
    void everyFormOfAnAnswersTextIsReadInPlaceAsJsonParseReadsIt() {
        for (String inside : TEXTS) {
            for (String form : forms(inside)) {
                sameAsParsed(form.getBytes(StandardCharsets.UTF_8), true, form);
            }
        }
    }

    @Test
    void whatIsNotStrictlyAnAnswersTextIsLeftToJsonParse() {
        for (String inside : NOT_STRICT) {
            for (String form : forms(inside)) {
                sameAsParsed(form.getBytes(StandardCharsets.UTF_8), false, form);
            }
        }
        // other forms: an answer that is no text (facts, a tree), a statement whose text is not first, an end
        for (String other : List.of("{\"relational\":true}", "[\"a\",\"b\"]", "true", "{\"binds\":[],\"sql\":\"a\"}",
                "{\"types\":[],\"other\":\"a\"}", "{\"types\":[", "\"a", "{\"sql\":\"a\"", "{\"sql\":\"a\",}",
                "{\"types\":[],\"answer\":\"a\"", "\"a\"x")) {
            sameAsParsed(other.getBytes(StandardCharsets.UTF_8), false, other);
        }
        // bytes that are not UTF-8 inside the text (the library writes none): an overlong form, a surrogate's
        // bytes, a lone continuation, a lead with no continuation, a code point past U+10FFFF, 0xFF
        for (int[] bad : new int[][] {{0xc0, 0x80}, {0xc1, 0xbf}, {0xe0, 0x80, 0x80}, {0xed, 0xa0, 0x80}, {0x80},
                {0xc3}, {0xe4, 0xb8}, {0xf0, 0x80, 0x80, 0x80}, {0xf4, 0x90, 0x80, 0x80}, {0xf5, 0x80, 0x80, 0x80},
                {0xff}, {0xc3, 0x41}}) {
            byte[] utf8 = new byte[bad.length + 4];
            utf8[0] = '"';
            utf8[1] = 'a';
            for (int i = 0; i < bad.length; i++) {
                utf8[2 + i] = (byte) bad[i];
            }
            utf8[bad.length + 2] = 'b';
            utf8[bad.length + 3] = '"';
            sameAsParsed(utf8, false, java.util.Arrays.toString(bad));
        }
    }

    @Test
    void aLongTextIsReadInPlaceAtItsOwnLength() {
        // past the length the in-place reading starts at, with nothing lowered: 200,000 chars, each kind of char
        StringBuilder inside = new StringBuilder();
        StringBuilder text = new StringBuilder();
        for (int i = 0; inside.length() < 200_000; i++) {
            inside.append("SELECT \\\"c").append(i).append("\\\" \u00e9\\n");
            text.append("SELECT \"c").append(i).append("\" \u00e9\n");
        }
        byte[] latin1 = ("{\"sql\":\"" + inside + "\",\"binds\":[],\"regions\":[],\"sites\":[]}")
                .getBytes(StandardCharsets.UTF_8);
        assertTrue(latin1.length >= RustDialectAnswer.IN_PLACE_FROM);
        Json.Obj read = (Json.Obj) inSegment(latin1, s -> RustDialectAnswer.read(s, 3, 3 + latin1.length, DEPTH));
        assertEquals(text.toString(), read.getString("sql"));
        assertEquals(List.of("sql", "binds", "regions", "sites"), new ArrayList<>(read.fields().keySet()));
        byte[] wide = ("\"" + inside + "\u4e2d\"").getBytes(StandardCharsets.UTF_8);
        Json.Str readWide = (Json.Str) inSegment(wide, s -> RustDialectAnswer.read(s, 3, 3 + wide.length, DEPTH));
        assertEquals(text + "\u4e2d", readWide.value());
    }

    private static final List<OutputCol> COLUMNS = List.of(new OutputCol("n", SqlType.Scalar.BIGINT, true));

    private static final SqlSource TABLE = new SqlSource.Table("t", "t0", COLUMNS, false, Map.of(), NameQuoting.BARE);

    private static SqlQuery over(SqlExpr x) {
        return new SqlSelect(List.of(new SqlSelect.Projection(x, "v", null)), false, TABLE, null, List.of(), null,
                null, List.of(), null, null, List.of());
    }

    /** What a dialect's call gives: its answer, or its exception's class and message. */
    private static Object answered(Callable<Object> call) {
        try {
            return call.call();
        } catch (Exception e) {
            return e.getClass().getName() + ": " + e.getMessage();
        }
    }

    @Test
    void theLibrarysOwnAnswersAreTheSameReadBothWays() {
        // literals whose text the library must escape, or write as UTF-8 of each width
        List<SqlQuery> queries = new ArrayList<>();
        for (String literal : List.of("plain", "quote \" backslash \\ slash /", "line\nfeed\ttab\rreturn\b\f",
                "control \u0001 \u001f", "caf\u00e9 \u00ff", "\u0100 \u4e2d", "\ud83d\ude00", "lone \ud800 surrogate",
                "it's")) {
            queries.add(over(new SqlExpr.StringLit(literal)));
        }
        long before = RustDialectAnswer.IN_PLACE_FROM;
        try {
            for (String name : List.of("DuckDb", "H2", "Postgres", "MariaDb", "Trino", "BigQuery")) {
                RustDialect dialect = new RustDialect(name);
                for (SqlQuery q : queries) {
                    List<Object> both = new ArrayList<>();
                    for (long from : new long[] {0, Long.MAX_VALUE}) {
                        RustDialectAnswer.IN_PLACE_FROM = from;
                        both.add(List.of(answered(() -> dialect.render(q)), answered(() -> dialect.renderInline(q)),
                                answered(() -> dialect.renderStatement(q)), answered(() -> dialect.passed(q))));
                    }
                    assertEquals(both.get(1), both.get(0), name);
                    assertEquals(0, Lite.shared().unfreed());
                }
            }
        } finally {
            RustDialectAnswer.IN_PLACE_FROM = before;
        }
    }

    @Test
    void anAnswerIsTheLibrarysUntilItIsClosed_andARefusalIsFreed() {
        Lite lite = Lite.shared();
        assertEquals(0, lite.unfreed());
        String asText = lite.dialect("{\"dialect\":\"DuckDb\"}", "facts", "{}");
        IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> {
            try (Lite.Answer answer = lite.dialectAnswer("{\"dialect\":\"DuckDb\"}", "facts", "{}")) {
                assertEquals(1, lite.unfreed());
                assertEquals(answer.to(), answer.bytes().byteSize());
                assertEquals("OK\n" + asText, new String(answer.bytes().toArray(JAVA_BYTE), StandardCharsets.UTF_8));
                assertEquals(asText, new String(answer.bytes().asSlice(answer.from(), answer.to() - answer.from())
                        .toArray(JAVA_BYTE), StandardCharsets.UTF_8));
                // closed twice is freed once
                answer.close();
                assertEquals(0, lite.unfreed());
                throw new IllegalStateException("the reader's own");
            }
        });
        assertEquals("the reader's own", thrown.getMessage());
        assertEquals(0, lite.unfreed());
        // a refusal is thrown as the String-returning call throws it, its answer freed
        LiteRefusal refused = assertThrows(LiteRefusal.class,
                () -> lite.dialectAnswer("{\"dialect\":\"NoSuch\"}", "facts", "{}"));
        LiteRefusal refusedAsText = assertThrows(LiteRefusal.class,
                () -> lite.dialect("{\"dialect\":\"NoSuch\"}", "facts", "{}"));
        assertEquals(refusedAsText.kind(), refused.kind());
        assertEquals(refusedAsText.getMessage(), refused.getMessage());
        assertEquals(0, lite.unfreed());
    }

    @Test
    void aTextsLengthIsItsBytesBeforeItsNulAtEveryAlignment() {
        try (Arena arena = Arena.ofConfined()) {
            for (int offset = 0; offset < 16; offset++) {
                for (int length = 0; length < 40; length++) {
                    MemorySegment segment = arena.allocate(offset + length + 1L + 16, 8);
                    segment.fill((byte) 0x80);
                    for (int i = 0; i < length; i++) {
                        // bytes of every kind but zero: 0x01 and 0x80 are what the word test must not take for one
                        segment.set(JAVA_BYTE, offset + i, (byte) (i % 3 == 0 ? 0x01 : i % 3 == 1 ? 0x80 : 'a'));
                    }
                    segment.set(JAVA_BYTE, offset + length, (byte) 0);
                    assertEquals(length, Lite.length(segment.asSlice(offset).reinterpret(Long.MAX_VALUE)),
                            offset + "+" + length);
                }
            }
        }
    }
}
