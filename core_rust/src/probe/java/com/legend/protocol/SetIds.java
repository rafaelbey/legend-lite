// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

/**
 * THE SWAP PROBE'S SHADOW (//core_rust:probe, the Rust port's stage O): a class with the NAME of core's
 * {@code com.legend.protocol.SetIds}, as every hand-off class of the overlay carries the name of the class of main's it
 * stands for. It is on a class path only under {@code --//core_rust:swap=//core_rust:probe}, and there it must be the
 * class the JVM loads: {@code ShadowWinsTest} asks core's own caller ({@code com.legend.model.SetId}) and reads this
 * class's marked answer. Never a product class; not a copy of main's (its answer differs on purpose).
 */
public final class SetIds {

    /** The mark every default id carries when this class answered. */
    public static final String MARK = "core_rust-probe:";

    /** A class of main's this one is compiled against, as a hand-off class is compiled against core. */
    static final Class<?> BESIDE = Documentation.class;

    private SetIds() {
    }

    /** As main's: {@code declared} unless empty, else the default derived from {@code fqn}. */
    public static String of(String declared, String fqn) {
        return !declared.isEmpty() ? declared : defaultFor(fqn);
    }

    /** Main's default id for {@code fqn}, MARKED. */
    public static String defaultFor(String fqn) {
        return MARK + fqn.replace("::", "_");
    }
}
