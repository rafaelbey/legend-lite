// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compat;

/**
 * THE raw-SQL boundary (audit 23 / R0 relocation): the engine's H2 text, translated for the database a session runs
 * on. The engine's test corpus hands {@code executeInDb} LITERAL H2-flavored DDL/DML strings (unquoted keyword column
 * names, {@code CURRENT_TIMESTAMP()}, H2 type kinds, H2 statement orderings), written for the H2 its connections
 * declare.
 *
 * <p>Which text crosses is decided by the database its connection DECLARES (decision D2, the dialect program's Phase
 * 1c; {@code SqlDialect.raw}): only text written for {@link #ENGINE_TEXT}, and only through the tests' harness's dialects
 * that translate it ({@link HarnessText#dialect}; the product runs every raw statement as written since Phase 6's B4
 * (ii), 2026-11-17, as legend-engine does, and so do the edge's own dialects since 2026-11-26, the edition program's
 * step 9, slice 2: a test body's text sent to another database than it was written for is the tests'). Text written
 * for any other database runs as written, and SQL a dialect rendered never passes through here.
 *
 * <p>On the Rust port (the merge of main at {@code f9d7c7c530}, stage C, 2026-12-02; the owner's ruling 52): the
 * translation itself -- main's {@code translated} with its recognizers, {@code quoteCreateColumns} and
 * {@code mapColumnTypes}, which main's {@code HarnessText.DuckDb} and {@code .Postgres} call from their {@code raw} --
 * is the Rust library's ({@code rust/lite-dialect/src/raw_sql.rs}, {@code raw_sql::raw}): its dialects' {@code raw}
 * in the tests' harness style ({@code "style": "harness"}), which {@link HarnessText#dialect} asks for by name, held to
 * main's {@code HarnessText} at {@code f9d7c7c530} by the stage's harness differential (the engine's H2 text the
 * corpus seeds and the boundary's own cases, answered by main's two classes: zero differences). No Java caller of
 * {@code translated} is left, so it is deleted here; this class keeps the two constants the harness and its tests
 * read: {@link #ENGINE_TEXT} (the declared database whose text is translated) and {@link #H2_DIALECT_VERSION} (pinned
 * to legend-engine's POM by {@code spec}'s EngineH2VersionPinTest; the library's {@code raw_sql::H2_DIALECT_VERSION}
 * answers {@code SELECT H2VERSION()} with it). RawSqlLedgerTest pins the caller set of {@code translated}: none.
 */
public final class RawSqlBoundary {

    private RawSqlBoundary() {
    }

    /** The H2 dialect LEVEL this boundary translates from: the engine's
     * v2_1_214 extension (its goldens' "upgraded" branch), legend-engine's own
     * H2 ({@code EngineH2VersionPinTest} in spec ties this literal to the pinned
     * engine POM's {@code h2.version}; lite's own jar is 2.5.252 since
     * 2026-11-05). {@code SELECT H2VERSION()} on an H2-typed connection — the
     * engine's assertEqualsH2Compatible / createDbExtensionForH2 version probe —
     * answers with it. */
    public static final String H2_DIALECT_VERSION = "2.1.214";

    /** The declared database whose text is legend-engine's H2 (the engine's test database): the one language raw
     *  text is translated from (decision D2, {@code SqlDialect.raw}). */
    public static final String ENGINE_TEXT = "H2";

    // (translated, quoteCreateColumns, mapColumnTypes and their patterns: the Rust library's raw_sql.rs on the port,
    // stage C, 2026-12-02 -- see the class's javadoc)
}
