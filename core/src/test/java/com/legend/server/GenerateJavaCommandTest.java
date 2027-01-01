// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@code legend-lite generate-java}, as a build runs it. */
class GenerateJavaCommandTest {

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    private int run(String... args) {
        out.reset();
        err.reset();
        return GenerateJavaCommand.run(args, new PrintStream(out), new PrintStream(err));
    }

    @Test
    void writesChecksAndCleansItsOwnFilesAndNoOthers(@TempDir Path dir) throws Exception {
        Path model = dir.resolve("m.pure");
        Files.writeString(model, "Class shop::Item { name: String[1]; }\nEnum shop::Kind { A, B }\n");
        Path folder = dir.resolve("java");
        String[] base = {"generate-java", "--model", model.toString(), "--out", folder.toString()};
        assertEquals(0, run(base), err.toString());
        assertEquals("wrote 2, unchanged 0, removed 0", out.toString().trim());
        assertTrue(Files.readString(folder.resolve("shop/Item.java")).contains("public class Item"));
        assertEquals(0, run(with(base, "--check")), "what was just written is up to date");
        // an option changes what is written, and the check says the folder is behind
        assertEquals(1, run(with(base, "--check", "--style", "immutable")));
        assertTrue(err.toString().contains("not up to date: shop/Item.java"), err.toString());
        assertEquals(0, run(with(base, "--style", "immutable")));
        assertEquals("wrote 1, unchanged 1, removed 0", out.toString().trim());
        // a class that left the model: its file stays until the run is asked to clean
        Files.writeString(model, "Class shop::Item { name: String[1]; }\n");
        assertEquals(0, run(with(base, "--style", "immutable", "--clean")));
        assertEquals("wrote 0, unchanged 1, removed 1", out.toString().trim());
        assertFalse(Files.exists(folder.resolve("shop/Kind.java")));
        // a person's own file is never written over, and nothing else is written either
        Files.writeString(folder.resolve("shop/Item.java"), "package shop; class Item { }");
        assertEquals(1, run(with(base, "--builder", "true")));
        assertTrue(err.toString().contains("legend-lite did not write it"), err.toString());
        assertEquals("package shop; class Item { }", Files.readString(folder.resolve("shop/Item.java")));
    }

    @Test
    void aWrongCommandLineOrModelIsToldInWords(@TempDir Path dir) throws Exception {
        Path model = dir.resolve("m.pure");
        Files.writeString(model, "Class shop::Item { name: Strin[1]; }\n");
        assertEquals(2, run("generate-java", "--model", model.toString()));
        assertTrue(err.toString().contains("--model and --out are both needed"), err.toString());
        assertEquals(2, run("generate-java", "--model", model.toString(), "--out", dir.toString(), "--style", "pojo"));
        assertTrue(err.toString().contains("option 'style' is one of [bean, immutable, record], not 'pojo'"));
        assertEquals(1, run("generate-java", "--model", model.toString(), "--out", dir.toString()));
        assertTrue(err.toString().startsWith("ERROR:"), err.toString());
        assertEquals(0, run("generate-java", "--help"));
        assertTrue(out.toString().contains("--style bean|immutable|record   (bean)"), out.toString());
    }

    private static String[] with(String[] base, String... more) {
        String[] all = java.util.Arrays.copyOf(base, base.length + more.length);
        System.arraycopy(more, 0, all, base.length, more.length);
        return all;
    }
}
