// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.ffi;

import com.legend.base.Nullable;
import com.legend.json.Json;

import java.lang.foreign.MemorySegment;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;

import static java.lang.foreign.ValueLayout.JAVA_BYTE;

/**
 * The reader of a dialect op's answer where the library left it ({@link Lite#dialect(String, String, String,
 * Lite.AnswerReader)}; stage S, step S4): the answer's JSON as {@link Json#parse} reads it, node for node, with the
 * answer's SQL TEXT decoded straight from the library's bytes into a {@code String} of exactly its length.
 *
 * <p>WHY. Main's Java writes a statement's text into one {@code StringBuilder} and takes its {@code String}: at its
 * peak the heap holds the builder's array (the text's length or more, up to twice) and the {@code String}. The
 * hand-off used to take the library's answer as a {@code String} of the whole JSON, and {@code Json.parse} un-escaped
 * its {@code sql} into a builder grown by doubling beside it -- the JSON, the builder's array and the text at once,
 * three times the text or more. MEASURED (docs/rust-port/SQL_FUZZ.md round 10): at the suite's own heaps
 * ({@code -Xmx512m}, {@code -Xmx4096m}) the swapped product ended in {@code Java heap space} one nesting level before
 * main. Read here, the answer's text costs the JVM's heap a builder of EXACTLY the text's length and its
 * {@code String} -- main's own least -- and the JSON never enters the heap.
 *
 * <p>WHAT IS READ IN PLACE: an answer of {@link #IN_PLACE_FROM} bytes or more whose form is one of the library's own
 * for an op that answers text (rust/lite-dialect/SEAM.md §4) -- a JSON string; a statement, {@code {"sql":"...",...}};
 * either as the {@code answer} of a hand-off's {@code {"types":[...],"answer":...}} -- written compactly, as the
 * library writes. The text is measured (its chars counted), every byte of the answer outside it is parsed by
 * {@code Json.parse} with the text's place left empty, the text is decoded, and the node is put in its place.
 * EVERYTHING ELSE -- a shorter answer, any other form, a text that is not strictly a JSON string of well-formed UTF-8
 * (so every error {@code Json.parse} raises, at its position) -- is read as before: the bytes as a {@code String},
 * {@code Json.parse} of it. The two readings give equal nodes (RustDialectAnswerTest holds them to each other).
 */
final class RustDialectAnswer {

    private RustDialectAnswer() {
    }

    /** The answer's length in bytes from which its text is read in place. Under it the text, read three times over,
     *  is under a fifth of a megabyte of heap, and the reading is the one every answer had (no second scan of a
     *  small answer). A test lowers it to hold the two readings to each other on small answers. */
    static volatile long IN_PLACE_FROM = 1 << 16;

    private static final byte[] TYPES = "{\"types\":".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] ANSWER = ",\"answer\":".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] SQL = "{\"sql\":".getBytes(StandardCharsets.US_ASCII);

    /** The answer at bytes {@code from} to {@code to} of {@code answer}, parsed to {@code depth} levels. */
    static Json.Node read(MemorySegment answer, long from, long to, int depth) {
        if (to - from >= IN_PLACE_FROM) {
            Json.Node read = inPlace(answer, from, to, depth);
            if (read != null) {
                return read;
            }
        }
        return Json.parse(text(answer, from, to), new Json.Config(depth));
    }

    /** The bytes as a {@code String}: what {@code MemorySegment.getString} made of the whole answer. */
    private static String text(MemorySegment answer, long from, long to) {
        return new String(answer.asSlice(from, to - from).toArray(JAVA_BYTE), StandardCharsets.UTF_8);
    }

    /** The answer with its text read in place, or null where it is not one of the forms read so. */
    static Json.@Nullable Node inPlace(MemorySegment answer, long from, long to, int depth) {
        long at = from;
        boolean tabled = starts(answer, at, to, TYPES);
        if (tabled) {
            at = skipped(answer, at + TYPES.length, to);
            if (at < 0 || !starts(answer, at, to, ANSWER)) {
                return null;
            }
            at += ANSWER.length;
        }
        boolean statement = starts(answer, at, to, SQL);
        if (statement) {
            at += SQL.length;
        }
        if (at >= to || answer.get(JAVA_BYTE, at) != '"') {
            return null;
        }
        long open = at + 1;
        long[] extent = new long[2];
        if (!measured(answer, open, to, extent)) {
            return null;
        }
        long close = extent[0];
        // the answer around the text first (small: its nodes alone stay), then the text
        Json.Node around = around(answer, from, open, close, to, depth);
        if (around == null) {
            return null;
        }
        Json.Node own = around;
        if (tabled) {
            if (!(around instanceof Json.Obj table) || !table.has("answer")) {
                return null;
            }
            own = table.get("answer");
        }
        if (statement ? !(own instanceof Json.Obj o && o.has("sql")) : !(own instanceof Json.Str)) {
            return null;
        }
        Json.Node text = new Json.Str(decoded(answer, open, close, (int) extent[1]));
        if (statement) {
            text = with((Json.Obj) own, "sql", text);
        }
        return tabled ? with((Json.Obj) around, "answer", text) : text;
    }

    /** {@code object} with {@code value} at {@code key}, a key it has: at the key's own place among its fields. */
    private static Json.Obj with(Json.Obj object, String key, Json.Node value) {
        LinkedHashMap<String, Json.Node> fields = new LinkedHashMap<>(object.fields());
        fields.put(key, value);
        return new Json.Obj(fields);
    }

    /** The answer less the text between {@code open} and {@code close} (its quotes kept: an empty string), parsed;
     *  null where {@code Json.parse} refuses it (the whole answer's reading then raises that error, at its place). */
    private static Json.@Nullable Node around(MemorySegment answer, long from, long open, long close, long to,
            int depth) {
        long length = (open - from) + (to - close);
        if (length > Integer.MAX_VALUE - 8) {
            return null;
        }
        byte[] bytes = new byte[(int) length];
        MemorySegment.copy(answer, JAVA_BYTE, from, bytes, 0, (int) (open - from));
        MemorySegment.copy(answer, JAVA_BYTE, close, bytes, (int) (open - from), (int) (to - close));
        try {
            return Json.parse(new String(bytes, StandardCharsets.UTF_8), new Json.Config(depth));
        } catch (IllegalArgumentException refused) {
            return null;
        }
    }

    private static boolean starts(MemorySegment answer, long at, long to, byte[] prefix) {
        if (to - at < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if (answer.get(JAVA_BYTE, at + i) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    /** Where the JSON value at {@code at} ends (the byte after it), -1 where the text ends first: strings crossed by
     *  their quotes and escapes, containers by their brackets' count -- no recursion, no check of the value's form
     *  ({@code Json.parse} reads these bytes after, and refuses what is no JSON). */
    private static long skipped(MemorySegment answer, long at, long to) {
        int open = 0;
        long i = at;
        while (i < to) {
            byte c = answer.get(JAVA_BYTE, i++);
            if (c == '"') {
                while (true) {
                    if (i >= to) {
                        return -1;
                    }
                    byte s = answer.get(JAVA_BYTE, i++);
                    if (s == '\\') {
                        i++;
                    } else if (s == '"') {
                        break;
                    }
                }
                if (open == 0) {
                    return i;
                }
            } else if (c == '[' || c == '{') {
                open++;
            } else if (c == ']' || c == '}') {
                if (--open <= 0) {
                    return open == 0 ? i : -1;
                }
            } else if (open == 0 && (c == ',' || c == ' ' || c == '\n' || c == '\r' || c == '\t')) {
                // a scalar's end (the library writes `"types":[...]`: not reached by its answers)
                return i - 1;
            }
        }
        return -1;
    }

    /**
     * The JSON string whose first byte after its quote is at {@code open}: {@code extent[0]} its closing quote's
     * place and {@code extent[1]} its length in chars, decoded. False -- nothing is read in place -- where it is
     * not strictly one of well-formed UTF-8 ({@code Json.parse} of the whole answer then says what it is: an escape
     * it does not know, a control character, an end; and a malformed UTF-8 sequence is the decoder's U+FFFD there),
     * or is longer than a {@code String}.
     */
    private static boolean measured(MemorySegment answer, long open, long to, long[] extent) {
        long i = open;
        long chars = 0;
        while (i < to) {
            int c = answer.get(JAVA_BYTE, i) & 0xff;
            if (c == '"') {
                extent[0] = i;
                extent[1] = chars;
                return chars <= Integer.MAX_VALUE - 8;
            }
            if (c == '\\') {
                if (i + 1 >= to) {
                    return false;
                }
                int e = answer.get(JAVA_BYTE, i + 1);
                if (e == 'u') {
                    if (i + 6 > to || hex4(answer, i + 2) < 0) {
                        return false;
                    }
                    i += 6;
                } else if (unescaped(e) >= 0) {
                    i += 2;
                } else {
                    return false;
                }
                chars++;
            } else if (c < 0x20) {
                return false;
            } else if (c < 0x80) {
                i++;
                chars++;
            } else if (c < 0xc2) {
                return false;
            } else if (c < 0xe0) {
                if (i + 1 >= to || !continues(answer, i + 1)) {
                    return false;
                }
                i += 2;
                chars++;
            } else if (c < 0xf0) {
                if (i + 2 >= to || !continues(answer, i + 1) || !continues(answer, i + 2)) {
                    return false;
                }
                int second = answer.get(JAVA_BYTE, i + 1) & 0xff;
                // an overlong form, a surrogate: not UTF-8
                if ((c == 0xe0 && second < 0xa0) || (c == 0xed && second >= 0xa0)) {
                    return false;
                }
                i += 3;
                chars++;
            } else if (c < 0xf5) {
                if (i + 3 >= to || !continues(answer, i + 1) || !continues(answer, i + 2)
                        || !continues(answer, i + 3)) {
                    return false;
                }
                int second = answer.get(JAVA_BYTE, i + 1) & 0xff;
                // an overlong form, a code point past U+10FFFF: not UTF-8
                if ((c == 0xf0 && second < 0x90) || (c == 0xf4 && second >= 0x90)) {
                    return false;
                }
                i += 4;
                // a surrogate pair
                chars += 2;
            } else {
                return false;
            }
        }
        return false;
    }

    private static boolean continues(MemorySegment answer, long at) {
        return (answer.get(JAVA_BYTE, at) & 0xc0) == 0x80;
    }

    /** The char of the escape {@code \e}, -1 where JSON has none ({@code u} is {@link #hex4}'s). */
    private static int unescaped(int e) {
        return switch (e) {
            case '"' -> '"';
            case '\\' -> '\\';
            case '/' -> '/';
            case 'n' -> '\n';
            case 'r' -> '\r';
            case 't' -> '\t';
            case 'b' -> '\b';
            case 'f' -> '\f';
            default -> -1;
        };
    }

    /** The four hex digits at {@code at} as a char's value, -1 where one is no ASCII hex digit. */
    private static int hex4(MemorySegment answer, long at) {
        int value = 0;
        for (int k = 0; k < 4; k++) {
            int digit = Character.digit(answer.get(JAVA_BYTE, at + k), 16);
            if (digit < 0) {
                return -1;
            }
            value = (value << 4) | digit;
        }
        return value;
    }

    /**
     * The measured string's chars, from {@code open} to its closing quote at {@code close}: into a builder of exactly
     * {@code chars} -- never grown; one byte a char while every char is Latin-1, as main's own builder is -- and the
     * builder's {@code String}. Nothing else is live in this frame: the builder's array is garbage at the return.
     */
    private static String decoded(MemorySegment answer, long open, long close, int chars) {
        StringBuilder out = new StringBuilder(chars);
        long i = open;
        while (i < close) {
            int c = answer.get(JAVA_BYTE, i) & 0xff;
            if (c == '\\') {
                int e = answer.get(JAVA_BYTE, i + 1);
                if (e == 'u') {
                    out.append((char) hex4(answer, i + 2));
                    i += 6;
                } else {
                    out.append((char) unescaped(e));
                    i += 2;
                }
            } else if (c < 0x80) {
                out.append((char) c);
                i++;
            } else if (c < 0xe0) {
                out.append((char) (((c & 0x1f) << 6) | (answer.get(JAVA_BYTE, i + 1) & 0x3f)));
                i += 2;
            } else if (c < 0xf0) {
                out.append((char) (((c & 0x0f) << 12) | ((answer.get(JAVA_BYTE, i + 1) & 0x3f) << 6)
                        | (answer.get(JAVA_BYTE, i + 2) & 0x3f)));
                i += 3;
            } else {
                int point = ((c & 0x07) << 18) | ((answer.get(JAVA_BYTE, i + 1) & 0x3f) << 12)
                        | ((answer.get(JAVA_BYTE, i + 2) & 0x3f) << 6) | (answer.get(JAVA_BYTE, i + 3) & 0x3f);
                out.append(Character.highSurrogate(point)).append(Character.lowSurrogate(point));
                i += 4;
            }
        }
        return out.toString();
    }
}
