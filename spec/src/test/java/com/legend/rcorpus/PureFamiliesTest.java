// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.rcorpus;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What {@link PureFamilies} reads a file's tests from: its text without Strings and comments. */
class PureFamiliesTest {

    /** The pattern {@link PureFamilies#code} answers as: a match of it is as deep as a String is long. */
    private static final Pattern AS_A_PATTERN =
            Pattern.compile("'(?:[^'\\\\]|\\\\.)*'|/\\*.*?\\*/|//[^\\n]*", Pattern.DOTALL);

    @Test
    @DisplayName("a String of a million characters is left out, on a small stack")
    void aLongStringIsLeftOut() throws InterruptedException {
        String text = "before '" + "x\\'y ".repeat(250_000) + "' after // 'no String\nlast";
        AtomicReference<Object> answer = new AtomicReference<>();
        Thread small = new Thread(null, () -> {
            try {
                answer.set(PureFamilies.code(text));
            } catch (StackOverflowError e) {
                answer.set(e);
            }
        }, "a small stack", 256 * 1024);
        small.start();
        small.join();
        assertEquals("before  after \nlast", answer.get());
    }

    @Test
    @DisplayName("Strings, escapes and both comments are left out, and a quote inside a comment opens nothing")
    void whatIsNotCode() {
        assertEquals("a  b  c \nd", PureFamilies.code("a 'it\\'s // here' b /* 'x\n */ c // don't\nd"));
        assertEquals("a  b", PureFamilies.code("a '' b"));
        assertEquals("a 'never closed", PureFamilies.code("a 'never closed"));
    }

    @Test
    @DisplayName("on legend-engine's own files the text is the pattern's")
    void theSameTextOnUpstreamsFiles() throws Exception {
        List<Path> files = new ArrayList<>(MinimalCorpus.pureFiles(Corpus.M2M_TESTS));
        files.addAll(MinimalCorpus.pureFiles(Corpus.CORE_PURE.resolve("pure/graphFetch/tests")));
        assertTrue(files.size() > 50, "the two families' files: " + files.size());
        List<String> differ = new ArrayList<>();
        AtomicReference<Throwable> failed = new AtomicReference<>();
        // a stack the pattern fits on every file
        Thread deep = new Thread(null, () -> {
            try {
                for (Path f : files) {
                    String text = Files.readString(f);
                    if (!AS_A_PATTERN.matcher(text).replaceAll("").equals(PureFamilies.code(text))) {
                        differ.add(f.getFileName().toString());
                    }
                }
            } catch (Throwable t) {
                failed.set(t);
            }
        }, "a deep stack", 1L << 30);
        deep.start();
        deep.join();
        assertEquals(null, failed.get());
        assertEquals(List.of(), differ);
    }
}
