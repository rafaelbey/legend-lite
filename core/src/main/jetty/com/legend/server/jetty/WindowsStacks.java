// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server.jetty;

import com.legend.base.Nullable;
import com.sun.management.HotSpotDiagnosticMXBean;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * THE SHIPPED SERVER ON WINDOWS (#405's third audit, S1, 2026-12-20): it starts only in a JVM that commits each
 * thread's stack as the thread starts, the flags {@code bazel run} gives every JVM that loads DuckDB
 * ({@code WINDOWS_STACK_FLAGS}, tools/java/defs.bzl, which says why: without them a C++ exception DuckDB 2.0.1 throws
 * on a JVM thread can end the process, 0xC0000028). {@code java -jar} gives a JVM no flags of its own, so the server
 * refuses to start without them, naming them, where it would otherwise end later, on a statement DuckDB refuses.
 * HotSpot reports the switch ({@code AlwaysPreTouchStacks}, a diagnostic option): a JVM that reports none, or reports
 * it off, is refused.
 */
public final class WindowsStacks {

    /** The flags, as tools/java/defs.bzl's {@code WINDOWS_STACK_FLAGS} gives them. */
    public static final List<String> FLAGS = List.of("-XX:+UnlockDiagnosticVMOptions", "-XX:+AlwaysPreTouchStacks");

    private WindowsStacks() {
    }

    /** Why this JVM may not start the server, or null where it may. */
    static @Nullable String refusal() {
        return isWindows(Objects.requireNonNull(System.getProperty("os.name"), "the JVM names no os.name"))
                ? refusal(pretouched()) : null;
    }

    static boolean isWindows(String osName) {
        return osName.toLowerCase(Locale.ROOT).startsWith("windows");
    }

    /** On Windows: why a JVM whose {@code AlwaysPreTouchStacks} reads {@code pretouched} (null: it has no such option
     *  to read) may not start the server, or null where it may. */
    static @Nullable String refusal(@Nullable String pretouched) {
        if ("true".equals(pretouched)) {
            return null;
        }
        String found = pretouched == null ? "this JVM reports no AlwaysPreTouchStacks"
                : "its AlwaysPreTouchStacks is " + pretouched;
        return "on Windows the server starts only in a JVM that commits each thread's stack as the thread starts, and "
                + found + ": without it a C++ exception DuckDB throws can end the process. Start it as java "
                + String.join(" ", FLAGS) + " -jar server_deploy.jar";
    }

    /** This JVM's {@code AlwaysPreTouchStacks}, as HotSpot reports it; null where it reports no such option (a JVM
     *  not HotSpot, or one whose diagnostic options are locked, which this one is among). */
    static @Nullable String pretouched() {
        HotSpotDiagnosticMXBean hotSpot = ManagementFactory.getPlatformMXBean(HotSpotDiagnosticMXBean.class);
        if (hotSpot == null) {
            return null;
        }
        try {
            return hotSpot.getVMOption("AlwaysPreTouchStacks").getValue();
        } catch (IllegalArgumentException none) {
            // HotSpot's answer for an option it does not have, or a diagnostic one while those are locked
            return null;
        }
    }
}
