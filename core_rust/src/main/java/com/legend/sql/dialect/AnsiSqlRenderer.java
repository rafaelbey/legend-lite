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
 * It also carries the members of main's class that main's same-package tests ask and the library answers
 * ({@link #passed}, {@link #quotedIdentifier}; stage S, the SQL gate): never a member whose answer would be Java's.
 *
 * main's own class cannot serve as the base: its {@code renderInline} is final, so a subclass of it would render in
 * Java.
 */
public abstract class AnsiSqlRenderer implements SqlDialect {

    /** The Rust library's dialect this shadow answers with (each of the twelve gives its own; H2's carries its
     *  settings). */
    abstract SqlDialect delegate();

    /** {@inheritDoc} main's interface default, which no dialect of main's overrides: here the library's answer (the
     *  seam's {@code inlineRows}), as every method of a shadow is (stage S, 2026-12-23: no Java of the layer with
     *  logic runs on the swapped path). */
    @Override
    public com.legend.sql.SqlSource inlineRows(DataPayload payload) {
        return delegate().inlineRows(payload);
    }

    /** The query after this dialect's passes (main's package-private member of the name, the cast-and-case census's
     *  reader through {@code PassedTrees}): the library's tree (the seam's {@code passed}). */
    com.legend.sql.SqlQuery passed(com.legend.sql.SqlQuery query) {
        return RustDialects.provider().passed(delegate(), query);
    }

    /** Whether {@code name} is already one delimited identifier in {@code quote} (main's package-private static of
     *  the name, which {@code PreQuotedNamesTest} asks): the library's check (rust/lite-dialect src/ansi.rs
     *  {@code quoted_identifier}). */
    static boolean quotedIdentifier(String name, char quote) {
        return RustDialects.provider().quotedIdentifier(name, quote);
    }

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
