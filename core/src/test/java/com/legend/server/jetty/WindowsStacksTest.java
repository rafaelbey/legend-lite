// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server.jetty;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE SHIPPED SERVER ON WINDOWS (#405's third audit, S1, 2026-12-20): started only where each thread's stack is
 * committed as it starts ({@link WindowsStacks}), refused by name elsewhere on Windows; never asked off Windows.
 */
final class WindowsStacksTest {

    @Test
    void onWindowsAJvmWithoutTheSwitchIsRefused_namingTheFlags() {
        assertNull(WindowsStacks.refusal("true"));
        for (String pretouched : new String[] {"false", null}) {
            String refused = WindowsStacks.refusal(pretouched);
            assertNotNull(refused, "AlwaysPreTouchStacks " + pretouched);
            assertTrue(refused.contains("java -XX:+UnlockDiagnosticVMOptions -XX:+AlwaysPreTouchStacks -jar"), refused);
        }
    }

    @Test
    void windowsIsTheOneSystemAsked() {
        assertTrue(WindowsStacks.isWindows("Windows Server 2022"));
        assertTrue(WindowsStacks.isWindows("Windows 11"));
        assertFalse(WindowsStacks.isWindows("Linux"));
        assertFalse(WindowsStacks.isWindows("Mac OS X"));
    }

    /** This test's own JVM, started as Bazel starts every JVM that loads DuckDB (tools/java/defs.bzl): on Windows its
     *  switch reads true, as HotSpot reports it, and it may start the server; elsewhere it is never asked. */
    @Test
    void aJvmStartedAsBazelStartsOneMayStartTheServer() {
        boolean windows = WindowsStacks.isWindows(System.getProperty("os.name"));
        assertEquals(windows, "true".equals(WindowsStacks.pretouched()), "AlwaysPreTouchStacks as HotSpot reports it");
        assertNull(WindowsStacks.refusal());
    }
}
