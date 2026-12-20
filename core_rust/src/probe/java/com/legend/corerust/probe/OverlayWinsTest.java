// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * EVERY CLASS OF A SWAPPED LAYER IS THE OVERLAY'S (the Rust port's stage O, step O2): under
 * {@code --//core_rust:swap=//core_rust:parser}, {@code :sql} or {@code :every_layer}, each class of that layer --
 * the shadows with the names of main's classes and the hand-off classes behind them -- is loaded from the overlay's
 * jar, in a test's JVM and in a build action's; and a class of a layer that is not swapped never is (it is core's own,
 * or on no class path). Class by class, because the overlay's class and core's of the same name can be the same code
 * (they are, between steps O2 and O3), so no other test can tell which one a JVM loaded.
 */
class OverlayWinsTest {

    @Test
    void inAJunitTest() throws IOException {
        check(OverlayProbe.report(rows()));
    }

    @Test
    void inAJavaRun() throws IOException {
        check(read("core_rust.overlay.run"));
    }

    private static void check(String report) throws IOException {
        List<OverlayProbe.Row> rows = rows();
        assertTrue(rows.size() >= 20, "the overlay's class list is short: the probe is not looking: " + rows.size());
        List<String> expected = OverlayProbe.expected(rows, read("core_rust.overlay.swap").strip());
        List<String> lines = report.lines().toList();
        assertEquals(rows.size(), lines.size());
        for (int i = 0; i < lines.size(); i++) {
            if (expected.get(i) != null) {
                assertEquals(expected.get(i), lines.get(i));
            } else {
                assertFalse(lines.get(i).contains("=core_rust/"), "a layer that is not swapped answered from the overlay: " + lines.get(i));
            }
        }
    }

    private static List<OverlayProbe.Row> rows() throws IOException {
        return OverlayProbe.rows(Path.of(System.getProperty("core_rust.overlay.classes")));
    }

    private static String read(String property) throws IOException {
        return Files.readString(Path.of(System.getProperty(property)), StandardCharsets.UTF_8);
    }
}
