// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import java.util.List;

/**
 * THE SQL LAYER'S SHADOW OF main's renderer base, by name only: no rendering lives here. main's compiled code names
 * this class in two places outside the layer, and both must link when the layer is swapped:
 *
 * <ul>
 *   <li>{@code Databases.dialect}: its switch over the twelve dialect classes was compiled with this class as the
 *       arms' common type, so the JVM's verifier asks that each of the twelve be assignable to it (measured
 *       2026-12-20: with shadows that only implemented {@link SqlDialect}, 8,509 test cases died of
 *       {@code VerifyError} at that one method) -- hence every dialect shadow {@code extends} this class;</li>
 *   <li>{@link SqlDialect}'s script door calls {@link #terminatedEach}.</li>
 * </ul>
 *
 * main's own class cannot serve as the base: its {@code renderInline} is final, so a subclass of it would render in
 * Java.
 */
public abstract class AnsiSqlRenderer implements SqlDialect {

    /** A script's statements, one a line, each ended by exactly one {@code ;} (main's contract of the same name). */
    static String terminatedEach(List<String> statements) {
        StringBuilder script = new StringBuilder();
        for (String statement : statements) {
            if (script.length() > 0) {
                script.append('\n');
            }
            script.append(statement);
            if (!statement.endsWith(";")) {
                script.append(';');
            }
        }
        return script.toString();
    }
}
