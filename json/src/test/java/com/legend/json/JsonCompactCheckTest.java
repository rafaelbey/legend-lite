package com.legend.json;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Random;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link Json.CompactCheck}: a document it calls compact is one that reading and writing changes no byte of (a true
 * is never wrong), and the documents a database writes are ones it calls compact (or its reader gains nothing).
 */
class JsonCompactCheckTest {

    private static final Json.CompactCheck CHECK = new Json.CompactCheck();

    private static boolean compact(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        // read from inside a longer buffer, as a column's cells are
        byte[] held = new byte[bytes.length + 5];
        Arrays.fill(held, (byte) '7');
        System.arraycopy(bytes, 0, held, 3, bytes.length);
        return CHECK.compact(held, 3, 3 + bytes.length);
    }

    @Test
    void aDocumentTheWriterWritesBackAsItStandsIsCompact() {
        for (String text : List.of(
                "{}", "[]", "null", "true", "false", "0", "7", "-7", "12345678901234567", "-12345678901234567",
                "1.50", "-0.0", "1E2", "1e-2", "1.0E+10", "0.1e5", "\"\"", "\"a b\"", "\"caf\u00e9 \u4e2d \ud83d\ude00\"",
                "\"a\\\"b\\\\c\\nd\\re\\tf\\bg\\fh\"", "\"\\u0000\\u0001\\u000b\\u000e\\u001f\"", "\"/\"",
                "{\"a\":1}", "{\"a\":1,\"b\":\"name-1\"}", "[1,2,3]", "[[],{},[{}]]",
                "{\"a\":{\"a\":{\"a\":[null,true,false,\"x\",1.5]}},\"b\":[{\"a\":1},{\"a\":2}]}",
                "{\"\":0,\" \":1,\"a b\":2}")) {
            assertTrue(compact(text), text);
            assertEquals(text, Json.toCompact(Json.parse(text)), text);
        }
    }

    @Test
    void aDocumentTheWriterWritesAnotherWayIsNotCompact() {
        for (String text : List.of(
                // white space
                " 1", "1 ", "{\"a\": 1}", "{\"a\":1, \"b\":2}", "[1, 2]", "[ ]", "{ }", "{\"a\":1}\n", "\t[]",
                // an escape the writer writes another way
                "\"\\/\"", "\"\\u0041\"", "\"\\u00e9\"", "\"\\u000a\"", "\"\\u0008\"", "\"\\u0009\"", "\"\\u000c\"",
                "\"\\u000d\"", "\"\\u001F\"", "\"\\ud83d\\ude00\"", "\"\\u0020\"",
                // a number the writer writes another way
                "-0", "[-0]",
                // a member named twice: its last value is written at its first place
                "{\"a\":1,\"a\":2}", "{\"a\":1,\"b\":2,\"a\":3}", "{\"x\":{\"a\":1,\"b\":[{\"c\":1}],\"a\":2}}")) {
            assertFalse(compact(text), text);
            assertFalse(text.equals(Json.toCompact(Json.parse(text))), text + " is written back as it stands");
        }
    }

    @Test
    void whatTheReaderRefusesIsNotCompact() {
        for (String text : List.of(
                "", "{", "[", "}", "]", "\"", "\"a", "{\"a\"}", "{\"a\":}", "{\"a\":1,}", "[1,]", "[,1]", "{,}", "{a:1}",
                "{'a':1}", "tru", "truE", "nul", "fals", "truefalse", "nullx", "01", "1.", ".5", "1e", "1e+", "+1", "-",
                "--1", "1x", "\"\\x\"", "\"\\u12\"", "\"a\nb\"", "\"\u0001\"", "[1 2]", "{\"a\":1 \"b\":2}", "[1]]",
                "{}{}", "NaN", "Infinity", "-Infinity", "[NaN]")) {
            assertFalse(compact(text), text);
        }
    }

    /** The audit of the serving path's phase 7 (2026-12-15, M1): the check called {@code 1e99999999999} compact,
     *  and the reader's exact decimal refuses its exponent, so a batch of such cells answered where one read cell by
     *  cell was refused. */
    @Test
    void aNumberWhoseExponentTheReaderRefusesIsNotCompact() {
        for (String text : List.of("1e99999999999", "[1e99999999999]", "{\"a\":1e2147483649}", "1e-2147483648",
                "1.5e-2147483647", "0e99999999999", "1E+2147483649", "[0.1e-2147483647]")) {
            assertFalse(compact(text), text);
            assertThrows(RuntimeException.class, () -> Json.parse(text), text);
        }
    }

    @Test
    void aNumberWhoseExponentTheReaderReadsIsCompactToNineDigitsOfIt() {
        for (String text : List.of("1e999999999", "1.5e-999999999", "[1E+999999999]", "{\"a\":0e999999999}",
                "1e-000000001")) {
            assertTrue(compact(text), text);
            assertEquals(text, Json.toCompact(Json.parse(text)), text);
        }
        // ten digits or more are answered false unread, whatever they spell
        for (String text : List.of("1e0000000001", "[1.5E-0000000000]")) {
            assertFalse(compact(text), text);
            assertEquals(text, Json.toCompact(Json.parse(text)), text);
        }
    }

    @Test
    void aDocumentItDoesNotReadIsNotCompact_thoughTheWriterWouldWriteItBack() {
        // answered false unread: its caller reads and writes the document, which changes nothing
        StringBuilder wide = new StringBuilder("{");
        for (int i = 0; i <= Json.CompactCheck.MOST_MEMBERS; i++) {
            wide.append(i == 0 ? "" : ",").append("\"k").append(i).append("\":").append(i);
        }
        wide.append('}');
        for (String text : List.of("123456789012345678", "-123456789012345678", "18446744073709551615",
                wide.toString())) {
            assertFalse(compact(text), text);
            assertEquals(text, Json.toCompact(Json.parse(text)), text);
        }
        // an object of the most members it compares is read
        String most = wide.substring(0, wide.lastIndexOf(",")) + "}";
        assertTrue(compact(most));
        assertEquals(most, Json.toCompact(Json.parse(most)));
    }

    @Test
    void depthIsTheReadersOwnLimit() {
        String open = "[".repeat(Json.DEFAULT_MAX_DEPTH);
        String close = "]".repeat(Json.DEFAULT_MAX_DEPTH);
        assertTrue(compact(open + close));
        assertEquals(open + close, Json.toCompact(Json.parse(open + close)));
        assertFalse(compact("[" + open + close + "]"));
        String objects = "{\"a\":".repeat(Json.DEFAULT_MAX_DEPTH) + "1" + "}".repeat(Json.DEFAULT_MAX_DEPTH);
        assertTrue(compact(objects));
        assertFalse(compact("{\"a\":" + objects + "}"));
    }

    @Test
    void bytesThatAreNoWellFormedUtf8AreNotCompact() {
        byte[][] strings = {
                {'"', (byte) 0x80, '"'}, {'"', (byte) 0xC0, (byte) 0x80, '"'}, {'"', (byte) 0xC2, '"'},
                {'"', (byte) 0xE0, (byte) 0x80, (byte) 0x80, '"'}, {'"', (byte) 0xED, (byte) 0xA0, (byte) 0x80, '"'},
                {'"', (byte) 0xF0, (byte) 0x80, (byte) 0x80, (byte) 0x80, '"'},
                {'"', (byte) 0xF4, (byte) 0x90, (byte) 0x80, (byte) 0x80, '"'}, {'"', (byte) 0xF5, '"'},
                {'"', (byte) 0xE2, (byte) 0x82, '"'}};
        for (byte[] bytes : strings) {
            assertFalse(CHECK.compact(bytes, 0, bytes.length), Arrays.toString(bytes));
        }
        byte[] euro = {'"', (byte) 0xE2, (byte) 0x82, (byte) 0xAC, '"'};
        assertTrue(CHECK.compact(euro, 0, euro.length));
    }

    /** A true is never wrong: over documents written by the writer and then damaged a byte at a time, every one the
     *  check calls compact is read and written back as the very bytes it is. Seeded: the same documents every run. */
    @Test
    void everyDocumentItCallsCompactIsWrittenBackAsItsOwnBytes() {
        Random random = new Random(20261215L);
        byte[] alphabet = " \t\n{}[]\":,\\/ua0189-+.eE'ntrbf\u00e9x".getBytes(StandardCharsets.UTF_8);
        int compactAsWritten = 0;
        int compactDamaged = 0;
        for (int doc = 0; doc < 2_000; doc++) {
            String written = Json.toCompact(node(random, 0));
            byte[] bytes = written.getBytes(StandardCharsets.UTF_8);
            // what the writer writes is compact (the generator stays inside what the check reads)
            assertTrue(CHECK.compact(bytes, 0, bytes.length), written);
            compactAsWritten++;
            for (int damage = 0; damage < 20; damage++) {
                byte[] damaged = damaged(bytes, random, alphabet);
                if (!CHECK.compact(damaged, 0, damaged.length)) {
                    continue;
                }
                compactDamaged++;
                String text = new String(damaged, StandardCharsets.UTF_8);
                assertArrayEquals(damaged, Json.toCompact(Json.parse(text)).getBytes(StandardCharsets.UTF_8), text);
            }
        }
        assertEquals(2_000, compactAsWritten);
        // the damage is not all refused: some damaged documents are compact documents still, and were checked
        assertTrue(compactDamaged > 500, "damaged documents still compact: " + compactDamaged);
    }

    /**
     * A true is never wrong, over numbers: tokens written from JSON's own grammar with runs of digits past every
     * limit the check and the reader have (seventeen digits of a whole number, nine of an exponent), a digit run
     * left out or begun with a zero among them. The test above damages a byte at a time, which never writes an
     * exponent of ten digits: that is how {@code 1e99999999999} was called compact until the audit of 2026-12-15.
     * Seeded: the same tokens every run.
     */
    @Test
    void everyNumberItCallsCompactIsReadAndWrittenBackAsItsOwnBytes() {
        Random random = new Random(20261216L);
        int compact = 0;
        int refusedByTheReader = 0;
        for (int i = 0; i < 20_000; i++) {
            StringBuilder token = new StringBuilder(random.nextInt(3) == 0 ? "-" : "");
            digits(random, token, 1 + random.nextInt(21));
            if (random.nextBoolean()) {
                digits(random, token.append('.'), random.nextInt(24));
            }
            if (random.nextBoolean()) {
                token.append(random.nextBoolean() ? 'e' : 'E').append(List.of("", "+", "-").get(random.nextInt(3)));
                digits(random, token, random.nextInt(13));
            }
            String text = switch (random.nextInt(4)) {
                case 0 -> "[" + token + "]";
                case 1 -> "{\"a\":" + token + "}";
                default -> token.toString();
            };
            String written = null;
            try {
                written = Json.toCompact(Json.parse(text));
            } catch (RuntimeException refused) {
                refusedByTheReader++;
            }
            if (compact(text)) {
                assertEquals(text, written, text + " is called compact");
                compact++;
            }
        }
        // the tokens are not all one kind: thousands are compact, and thousands the reader refuses
        assertTrue(compact > 5_000, "numbers called compact: " + compact);
        assertTrue(refusedByTheReader > 1_000, "numbers the reader refuses: " + refusedByTheReader);
    }

    /** {@code count} digits, a run of one digit as often as not (zeros and nines reach a limit soonest). */
    private static void digits(Random random, StringBuilder out, int count) {
        int one = random.nextBoolean() ? random.nextInt(10) : -1;
        for (int i = 0; i < count; i++) {
            out.append((char) ('0' + (one >= 0 ? one : random.nextInt(10))));
        }
    }

    private static byte[] damaged(byte[] bytes, Random random, byte[] alphabet) {
        int at = random.nextInt(bytes.length + 1);
        byte b = alphabet[random.nextInt(alphabet.length)];
        switch (random.nextInt(4)) {
            case 0 -> {   // a byte put in
                byte[] out = new byte[bytes.length + 1];
                System.arraycopy(bytes, 0, out, 0, at);
                out[at] = b;
                System.arraycopy(bytes, at, out, at + 1, bytes.length - at);
                return out;
            }
            case 1 -> {   // a byte taken out
                if (bytes.length < 2) {
                    return bytes.clone();
                }
                int gone = Math.min(at, bytes.length - 1);
                byte[] out = new byte[bytes.length - 1];
                System.arraycopy(bytes, 0, out, 0, gone);
                System.arraycopy(bytes, gone + 1, out, gone, bytes.length - gone - 1);
                return out;
            }
            case 2 -> {   // a byte changed
                byte[] out = bytes.clone();
                out[Math.min(at, bytes.length - 1)] = b;
                return out;
            }
            default -> {  // a stretch written twice (a member named twice, an item repeated)
                int from = random.nextInt(bytes.length);
                int to = from + random.nextInt(bytes.length - from + 1);
                byte[] out = new byte[bytes.length + to - from];
                System.arraycopy(bytes, 0, out, 0, to);
                System.arraycopy(bytes, from, out, to, to - from);
                System.arraycopy(bytes, to, out, to + to - from, bytes.length - to);
                return out;
            }
        }
    }

    private static Json.Node node(Random random, int depth) {
        int kind = random.nextInt(depth > 3 ? 6 : 9);
        switch (kind) {
            case 0 -> {
                return Json.nil();
            }
            case 1 -> {
                return Json.bool(random.nextBoolean());
            }
            case 2 -> {
                return Json.num(random.nextInt(2_000) - 1_000);
            }
            case 3 -> {
                String token = (random.nextBoolean() ? "-" : "") + random.nextInt(100) + "." + random.nextInt(100)
                        + (random.nextInt(4) == 0 ? "E" + (random.nextBoolean() ? "+" : "-") + random.nextInt(20) : "");
                return Json.Num.ofToken(token, new java.math.BigDecimal(token));
            }
            case 4, 5 -> {
                return Json.str(string(random));
            }
            case 6 -> {
                List<Json.Node> items = new ArrayList<>();
                for (int i = random.nextInt(4); i > 0; i--) {
                    items.add(node(random, depth + 1));
                }
                return new Json.Arr(items);
            }
            default -> {
                LinkedHashMap<String, Json.Node> fields = new LinkedHashMap<>();
                for (int i = random.nextInt(4); i > 0; i--) {
                    fields.put(string(random), node(random, depth + 1));
                }
                return new Json.Obj(fields);
            }
        }
    }

    private static String string(Random random) {
        String alphabet = "ab \"\\/\n\t\u0001\u001f\u00e9\u4e2d,:{}[]";
        StringBuilder out = new StringBuilder();
        for (int i = random.nextInt(5); i > 0; i--) {
            out.append(alphabet.charAt(random.nextInt(alphabet.length())));
        }
        return out.toString();
    }
}
