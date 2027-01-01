// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package org.teavm.classlib.java.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The corrected builder's appends, run on the JVM: append(String) copies the string's characters at once, append(char)
 * stores its character, and append(TObject) and append(boolean) append their text so (2026-12-15; each went through the
 * general insert, a character at a time), each against the JDK's StringBuilder over random appends and inserts of
 * strings, characters, objects, booleans, nulls and empty strings, from every starting capacity, the text and the
 * length after each step. A whole number appended is held to the JDK's so too; a search for a string takes a TString,
 * which runs only compiled (//wasm:conformance_test's builder family).
 */
class TAbstractStringBuilderTest {

    @Test
    void appendsAndInsertsAnswerAsTheJdks() {
        Random r = new Random(11);
        for (int round = 0; round < 2000; round++) {
            TAbstractStringBuilder ours = round % 3 == 0
                    ? new TAbstractStringBuilder() : new TAbstractStringBuilder(r.nextInt(4));
            StringBuilder jdk = new StringBuilder();
            for (int step = 0; step < 40; step++) {
                switch (r.nextInt(10)) {
                    case 0, 1 -> {
                        String s = text(r);
                        ours.append(s);
                        jdk.append(s);
                    }
                    case 2 -> {
                        char c = (char) r.nextInt(0x3000);
                        ours.append(c);
                        jdk.append(c);
                    }
                    case 3 -> {
                        ours.append((String) null);
                        jdk.append((String) null);
                    }
                    case 4 -> {
                        int at = r.nextInt(jdk.length() + 1);
                        String s = text(r);
                        ours.insert(at, s);
                        jdk.insert(at, s);
                    }
                    case 5 -> {
                        int at = r.nextInt(jdk.length() + 1);
                        char c = (char) r.nextInt(0x3000);
                        ours.insert(at, c);
                        jdk.insert(at, c);
                    }
                    case 6 -> {
                        ours.append("");
                        jdk.append("");
                    }
                    case 7 -> {
                        boolean b = r.nextBoolean();
                        ours.append(b);
                        jdk.append(b);
                    }
                    case 8 -> {
                        // an object's text, or null's, or the text of an object whose toString answers null
                        int k = r.nextInt(3);
                        String s = k == 0 ? text(r) : null;
                        TObject o = k == 1 ? null : new Spelled(s);
                        Object j = k == 1 ? null : new Object() {
                            @Override
                            public String toString() {
                                return s;
                            }
                        };
                        ours.append(o);
                        jdk.append(j);
                    }
                    default -> {
                        String s = text(r);
                        ours.append(new Spelled(s));
                        jdk.append((Object) s);
                    }
                }
                assertEquals(jdk.toString(), ours.toString(), "round " + round + ", step " + step);
                assertEquals(jdk.length(), ours.length(), "round " + round + ", step " + step);
            }
        }
    }

    /** A whole number appended: every count of digits and both signs, the least and the greatest, after any text and
     *  from every starting capacity, against the JDK's StringBuilder. */
    @Test
    void aWholeNumberAppendsAsTheJdks() {
        int[] edges = {0, 1, 9, 10, 11, 99, 100, 999, 1000, 9999, 10000, 99999, 100000, 999999, 1000000, 9999999,
            10000000, 99999999, 100000000, 999999999, 1000000000, 1000000001, Integer.MAX_VALUE - 1,
            Integer.MAX_VALUE, -1, -9, -10, -99, -100, -999999999, -1000000000, Integer.MIN_VALUE + 1,
            Integer.MIN_VALUE};
        for (int n : edges) {
            TAbstractStringBuilder ours = new TAbstractStringBuilder(0);
            ours.append(n);
            assertEquals(Integer.toString(n), ours.toString());
        }
        Random r = new Random(31);
        for (int round = 0; round < 2000; round++) {
            TAbstractStringBuilder ours = round % 3 == 0
                    ? new TAbstractStringBuilder() : new TAbstractStringBuilder(r.nextInt(4));
            StringBuilder jdk = new StringBuilder();
            for (int step = 0; step < 30; step++) {
                int n = switch (r.nextInt(4)) {
                    case 0 -> edges[r.nextInt(edges.length)];
                    case 1 -> r.nextInt() >> r.nextInt(32);
                    case 2 -> r.nextInt(1000);
                    default -> r.nextInt();
                };
                ours.append(n);
                jdk.append(n);
                if (r.nextInt(3) == 0) {
                    String s = text(r);
                    ours.append(s);
                    jdk.append(s);
                }
                assertEquals(jdk.toString(), ours.toString(), "round " + round + ", step " + step);
                assertEquals(jdk.length(), ours.length(), "round " + round + ", step " + step);
            }
        }
    }

    @Test
    void anAppendPastTheCapacityGrowsTheBuffer() {
        TAbstractStringBuilder ours = new TAbstractStringBuilder(0);
        StringBuilder jdk = new StringBuilder();
        for (int i = 0; i < 200; i++) {
            String s = "x".repeat(i % 37);
            ours.append(s);
            ours.append('|');
            jdk.append(s).append('|');
        }
        assertEquals(jdk.toString(), ours.toString());
    }

    /** A range of a character sequence appended: another builder's characters copied at once, any other sequence's
     *  one by one (2026-12-20; a string's are copied at once too, which only the compiled module can show: there a
     *  String is a character sequence, //wasm:conformance_test's string.join family), each against the JDK's
     *  StringBuilder; a range outside the sequence refused, the builder unchanged. */
    @Test
    void aRangeOfASequenceAppendsAsTheJdks() {
        Random r = new Random(23);
        for (int round = 0; round < 2000; round++) {
            TAbstractStringBuilder ours = new TAbstractStringBuilder(r.nextInt(4));
            StringBuilder jdk = new StringBuilder();
            for (int step = 0; step < 20; step++) {
                String s = text(r);
                int start = r.nextInt(s.length() + 1);
                int end = start + r.nextInt(s.length() - start + 1);
                if (r.nextBoolean()) {
                    TAbstractStringBuilder from = new TAbstractStringBuilder(r.nextInt(4));
                    from.append(s);
                    ours.append(from, start, end);
                } else {
                    ours.append(new Chars(s), start, end);
                }
                jdk.append(s, start, end);
                assertEquals(jdk.toString(), ours.toString(), "round " + round + ", step " + step);
                assertEquals(jdk.length(), ours.length(), "round " + round + ", step " + step);
            }
        }
        TAbstractStringBuilder ours = new TAbstractStringBuilder();
        ours.append("abc");
        TAbstractStringBuilder from = new TAbstractStringBuilder();
        from.append("xyz");
        assertThrows(TIndexOutOfBoundsException.class, () -> ours.append(from, 2, 4));
        assertThrows(TIndexOutOfBoundsException.class, () -> ours.append(from, -1, 2));
        assertThrows(TIndexOutOfBoundsException.class, () -> ours.append(new Chars("xyz"), 2, 1));
        assertEquals("abc", ours.toString());
        assertEquals(3, ours.length());
    }

    /** A character sequence that is neither a string nor a builder. */
    private static final class Chars implements TCharSequence {
        private final String text;

        Chars(String text) {
            this.text = text;
        }

        @Override
        public int length() {
            return text.length();
        }

        @Override
        public char charAt(int index) {
            return text.charAt(index);
        }

        @Override
        public boolean isEmpty() {
            return text.isEmpty();
        }

        @Override
        public TCharSequence subSequence(int start, int end) {
            return new Chars(text.substring(start, end));
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** A class library object whose text is the one given (TObject's own toString is the module's, not the JVM's). */
    private static final class Spelled extends TObject {
        private final String text;

        Spelled(String text) {
            this.text = text;
        }

        @Override
        public String toString() {
            return text;
        }
    }

    /** A string of up to 40 characters, a few beyond Latin-1, a surrogate now and then. */
    private static String text(Random r) {
        StringBuilder b = new StringBuilder();
        for (int i = r.nextInt(41); i > 0; i--) {
            int k = r.nextInt(10);
            b.append(k < 7 ? (char) ('a' + r.nextInt(26)) : k < 9 ? (char) r.nextInt(0x3000)
                    : (char) (0xD800 + r.nextInt(0x800)));
        }
        return b.toString();
    }
}
