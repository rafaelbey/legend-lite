// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.ffi.LiteSwapRefusal;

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

    /** One of the twelve shadows (and a test's own subclass of this shadow): nothing to make. Declared since main
     *  e1ec68ff6f, when {@link #AnsiSqlRenderer(Lexicon)} took the implicit one's place (stage R, the resync). */
    public AnsiSqlRenderer() {
    }

    /**
     * main's constructor of a dialect RENDERED BY MAIN'S JAVA BASE over its own lexicon, which the twelve shadows never
     * call: of the product's dialects only main's {@code Deephaven} does ({@code Databases.dialect}, its
     * {@code super(LEXICON)}), a dialect new at main e1ec68ff6f that the Rust library has not. REFUSED UNDER THE SWAP,
     * placed (the owner's ruling 71, area {@code deephaven}; stage R), in the class {@link LiteSwapRefusal} throws
     * the area as (ruling 73). Until it was declared the call ended in {@code NoSuchMethodError}.
     */
    protected AnsiSqlRenderer(Lexicon lexicon) {
        throw LiteSwapRefusal.of("the dialect " + getClass().getName() + ", which main's Java renderer base renders"
                + " (AnsiSqlRenderer(Lexicon): of main's dialects, Deephaven's alone)", LiteSwapRefusal.Area.DEEPHAVEN);
    }

    /** The placed refusal of {@code member} ({@code DuckDb.batchLanding()}), a member main's class of the name
     *  overrides since e1ec68ff6f and the Rust library has not: refused under the swap in {@code area} (the owner's
     *  rulings 71 and 72; {@link LiteSwapRefusal} holds the one wording). Only on the (dialect, member) pairs main
     *  overrides: elsewhere {@link SqlDialect}'s default is main's own answer, written out at this class's end. */
    static RuntimeException refusedUnderTheSwap(String member, LiteSwapRefusal.Area area) {
        return LiteSwapRefusal.of(member, area);
    }

    /** Whether {@code body} asks who is reading it (main's package-private static of the name, new at e1ec68ff6f,
     *  which main's public static {@code DeployedViews.askingTheirReader} calls): the deployed views' question,
     *  refused under the swap with them (ruling 71), placed. */
    static boolean asksItsReader(com.legend.sql.SqlQuery body) {
        throw refusedUnderTheSwap("AnsiSqlRenderer.asksItsReader(SqlQuery) (whether a deployed view asks who reads"
                + " it)", LiteSwapRefusal.Area.DEPLOYED_VIEWS);
    }

    /** The Rust library's dialect this shadow answers with (each of the twelve gives its own; H2's carries its
     *  settings). */
    abstract SqlDialect delegate();

    /** {@inheritDoc} main's fact of e1ec68ff6f, abstract on the interface (main's own base answers no; ClickHouse,
     *  Postgres and Trino yes): here the library's answer for this dialect (the seam's fact {@code hasErf}), for
     *  each of the twelve. */
    @Override
    public boolean hasErf() {
        return delegate().hasErf();
    }

    /** {@inheritDoc} main's fact of e1ec68ff6f (Postgres states two statements; read for every host plan,
     *  {@code planner.HostPlans}): the library's answer (the seam's fact {@code landingSessionSetup}). */
    @Override
    public List<String> landingSessionSetup() {
        return delegate().landingSessionSetup();
    }

    /** {@inheritDoc} main's member of e1ec68ff6f, an interface default ({@code renderStatement}) that main's
     *  {@code Snowflake} alone overrides ({@code SnowflakeLoneStatements}: a statement written to go alone, its
     *  request's one setting beside it): here the library's answer for each of the twelve (the seam's
     *  {@code query.renderAlone}; rust/lite-dialect src/snowflake/lone.rs), the owner's ruling 72 (ported; stage R,
     *  T4). Main's callers: {@code planner.PlanMaker} (a plan's one statement) and {@code planner.PlanAllocations}. */
    @Override
    public RenderedStatement renderAlone(com.legend.sql.SqlQuery query) {
        return delegate().renderAlone(query);
    }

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

    /** Whether {@code e} is an instant, which each session reads in its own time zone (main's package-private static
     *  of e1ec68ff6f, which its un-shadowed {@code SnowflakeLoneStatements.keptBy} asks): the library's answer
     *  (rust/lite-dialect src/ansi.rs {@code in_a_sessions_zone}; stage R, T4). */
    static boolean inASessionsZone(com.legend.sql.SqlExpr e) {
        return RustDialects.provider().inASessionsZone(e);
    }

    /** A deployed view's name as its kept text reads it (main's package-private member of e1ec68ff6f, which
     *  {@code SnowflakeLoneStatements.keptBy} asks for a {@code SqlSource.Deployed}). REFUSED UNDER THE SWAP, placed
     *  (area {@code deployed-views}, the owner's ruling 71): the library reads no deployed source (its reader refuses
     *  one, area {@code deployed-read}), so no tree of its holds one. */
    final String keptName(String schema, String name) {
        throw refusedUnderTheSwap("AnsiSqlRenderer.keptName(String, String) (a deployed view's name in a kept text)",
                LiteSwapRefusal.Area.DEPLOYED_VIEWS);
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

    // ---- main's defaults of SqlDialect, written out (stage R, step R3; //core_rust:sql_entry_points_test holds that no
    // method of the interface is left to it): each of the fourteen below is a `default` of main's SqlDialect at
    // e1ec68ff6f whose body is the answer of every dialect that does not override it, copied here word for word so
    // that WHERE the shadows answer is read in this class and no Java of main's answers through the swap. Where main's own class
    // of a dialect overrides one, that dialect's shadow declares it (ported, or the placed refusal of its area).

    /** Main's default: no rights an account is to be given are stated. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable AccountRights accountRights() {
        return null;
    }

    /** Main's default: this dialect lands no batch. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable BatchLanding batchLanding() {
        return null;
    }

    /** Main's default: this dialect keeps no deployed views. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable DeployedViews deployedViews() {
        return null;
    }

    /** Main's default: what the planner tells the lowering of this dialect's database, of its two facts. */
    @Override
    public com.legend.sql.TargetFacts facts() {
        return new com.legend.sql.TargetFacts(floatLiteralKind(), hasErf());
    }

    /** Main's default: the database has accounts. */
    @Override
    public boolean hasAccounts() {
        return true;
    }

    /** Main's default: this dialect lands no batch in Iceberg tables. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable BatchLanding icebergLanding() {
        return null;
    }

    /** Main's default: a relation a let names is not kept by the session. */
    @Override
    public boolean keepsRelationLets() {
        return false;
    }

    /** Main's default: this dialect lands no batch in a catalog. */
    @Override
    public java.util.function.@com.legend.base.Nullable Function<com.legend.sql.NameQuoting.Catalog,
            com.legend.sql.dialect.BatchLanding> landingInACatalog() {
        return null;
    }

    /** Main's default: a function's body is written by this dialect itself. */
    @Override
    public com.legend.sql.dialect.SqlDialect ofAFunction() {
        return this;
    }

    /** Main's default: this dialect names no value of a query's statement. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable RenderedStatement renderNamed(
            com.legend.sql.SqlQuery query) {
        return null;
    }

    /** Main's default: this dialect names no value of a write's statement. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable RenderedStatement renderNamed(com.legend.sql.SqlDml dml) {
        return null;
    }

    /** Main's default: this dialect signs in to no catalog. */
    @Override
    public com.legend.sql.dialect.@com.legend.base.Nullable CatalogSignIn signsIn(String name, String uri,
            String warehouse) {
        return null;
    }

    /** Main's default: no table is made when the database starts. */
    @Override
    public boolean tablesMadeAtStartup() {
        return false;
    }

    /** Main's default: a table's operations are not written. */
    @Override
    public boolean writesTableOperations() {
        return false;
    }
}
