// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.corerust.probe;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/**
 * THE SWAP HOLDS (the Rust port's stage O, step O1): a class of the overlay with the name of one of main's is the one
 * the JVM loads when the build flag names the overlay, and main's is when it does not -- in a test's JVM (junit_test)
 * and in a build action's (java_run). Class-path order deciding between two classes of one name is what the whole
 * overlay rests on and no documented contract of the Java rules, so this test holds it. What to expect is read from
 * //core_rust:swap_name, the flag's value written by the build, never from the class path under test.
 */
class ShadowWinsTest {

    @Test
    void inAJunitTest() throws IOException {
        assertEquals(ShadowProbe.expected(swap()), ShadowProbe.report());
    }

    @Test
    void inAJavaRun() throws IOException {
        assertEquals(ShadowProbe.expected(swap()), read("core_rust.probe.run"));
    }

    /** The overlay target the build flag names: {@code none} when unset. */
    private static String swap() throws IOException {
        return read("core_rust.probe.swap").strip();
    }

    private static String read(String property) throws IOException {
        return Files.readString(Path.of(System.getProperty(property)), StandardCharsets.UTF_8);
    }
}
