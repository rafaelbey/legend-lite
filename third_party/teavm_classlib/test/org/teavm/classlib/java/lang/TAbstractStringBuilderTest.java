// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package org.teavm.classlib.java.lang;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * The corrected builder's appends, run on the JVM: append(String) copies the string's characters at once, append(char)
 * stores its character, and append(TObject) and append(boolean) append their text so (2026-12-15; each went through the
 * general insert, a character at a time), each against the JDK's StringBuilder over random appends and inserts of
 * strings, characters, objects, booleans, nulls and empty strings, from every starting capacity, the text and the
 * length after each step.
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
