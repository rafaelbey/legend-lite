// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compat;

import com.legend.edge.PureText;

import com.legend.database.PlanStyle;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.dialect.SqlDialect;
import com.legend.testplan.EngineTestText;

/**
 * THE TESTS' RENDER TARGET (2026-11-26, the edition program's step 9, slice 2): the edge's styles as legend-engine's
 * own tests need them run on a database they were not written for. One hook is test machinery and no product's:
 * legend-engine's H2 text translated for DuckDB and Postgres ({@link RawSqlBoundary}, the Rust library's harness style on
 * the port: a test body's
 * {@code executeInDb} text and its inline setup SQL, written for the H2 its connection declares, when the lane runs it
 * elsewhere). (The second, legend-engine's scan order made explicit for the corpus lanes, was deleted 2026-11-30: step
 * 8's part B's B9, carried by step 9, register row S446.) Until slice 2 the edge's own dialects carried both, in the
 * product's sources;
 * a shipped road never reached either (the product's door refuses a statement's own SQL text and inline seeds, and a
 * declared connection's setup SQL is rendered by the dialect of the database it declares).
 *
 * <p>ALL OF IT IS THE HARNESS'S, AND THE CORE OPENS NOTHING FOR IT (step 9's S11, 2026-11-30; the user: "Can we put
 * the dialect extensions in the test side instead and not make them public?"). Its DuckDB and Postgres subclass the
 * product's own dialects, whose {@code raw} is a spelling arm a subclass may override already; every other database's dialect is the edge's ({@link PureText#dialect}). Each style here is one of
 * {@link PureText}'s in every facet, form and edition ({@link Style}, which wraps it), and each judges legend-engine's
 * SQL text, the arm the harness holds ({@link EdgeEngineTestText}; step 9's S3, 2026-11-30: the shipped edge's styles
 * judge none). Until this slice the harness shared the edge's package and reached a package-private factory there,
 * and a first cut of this slice gave the edge a public door for the hooks; both are gone.
 */
public final class HarnessText {

    private HarnessText() {
    }

    /** {@link PureText#UPSTREAM} for a test that sends legend-engine's H2 text to DuckDB or Postgres (core's edge
     *  tests of {@code executeInDb} and of the referee's replay). */
    public static final PlanStyle UPSTREAM = new Style(PureText.UPSTREAM);

    /** {@link PureText#ENGINE_TESTS} for the relational corpus's lanes. */
    public static final PlanStyle ENGINE_TESTS = new Style(PureText.ENGINE_TESTS);

    /** The harness's dialect of {@code type}: its own DuckDB and Postgres, the edge's for every other database.
     *
     *  <p>On the Rust port (the merge of main at {@code f9d7c7c530}, stage C, 2026-12-02; the owner's ruling 52): main's
     *  two are Java subclasses of the product's DuckDb and Postgres overriding {@code raw}; the port's dialects are the
     *  Rust library's behind final shims, so the harness's two are the library's dialect of that name in the harness's
     *  style, chosen through the seam's spec by name ({@link #HARNESS_STYLE}), as the edge's are in the upstream style.
     *  No Java dialect comes back. */
    public static SqlDialect dialect(DatabaseType type) {
        if (type == DatabaseType.DuckDB) {
            return harness("DuckDb");
        }
        if (type == DatabaseType.Postgres) {
            return harness("Postgres");
        }
        return PureText.dialect(type);
    }

    /** The seam's name of the harness's style (rust/lite-dialect/SEAM.md §2, {@code "style"}): the product's dialect of
     *  the name with legend-engine's H2 text translated by {@code raw} for DuckDB and Postgres (the library's
     *  {@code raw_sql::raw}: main's two {@code raw} arms over {@code RawSqlBoundary.translated}, whose Java the port
     *  deleted once the library answered as main's two classes do, stage C, 2026-12-02; the owner's ruling 52). The
     *  library refuses the style for any other dialect by name, as main has no other harness class. */
    static final String HARNESS_STYLE = "harness";

    /** The Rust library's dialect {@code name} in the harness's style. */
    private static SqlDialect harness(String name) {
        return com.legend.sql.dialect.RustDialects.provider()
                .dialect(name, () -> java.util.Map.of("style", HARNESS_STYLE));
    }

    /** Whether {@code style} is one of this class's: a plan in legend-pure's words, as {@link PureText#isEdgeStyle}'s
     *  are (the harness's style was the edge's own class until step 9's S11, 2026-11-30, which that method knew). */
    static boolean isHarnessStyle(PlanStyle style) {
        return style instanceof Style;
    }

    /** One of the edge's styles, {@code base}, in every facet, form and edition, its dialects this class's
     *  ({@link #dialect}), and answering the test planner's facet for legend-engine's SQL text with the harness's arm.
     *  Private: made by this class's two constants alone (until step 9's S11, 2026-11-30, the edge's
     *  {@code PureText.Redialected}, held there by the outside audit's finding 1 of 2026-11-26). */
    private static final class Style implements PlanStyle {

        private final PlanStyle base;

        private Style(PlanStyle base) {
            this.base = base;
        }

        @Override
        public SqlDialect dialect(DatabaseType type) {
            return HarnessText.dialect(type);
        }

        /** The base's kinds and the harness's arm: the test planner's facet for legend-engine's SQL text. */
        @Override
        public boolean answers(Class<?> kind) {
            return kind == EngineTestText.class || base.answers(kind);
        }

        @Override
        public @com.legend.base.Nullable TraceCell traceCell() {
            return base.traceCell();
        }

        @Override
        public String graphKeyDate(String written) {
            return base.graphKeyDate(written);
        }

        @Override
        public String graphKeyString(String value) {
            return base.graphKeyString(value);
        }

        /** The harness's arm for the test planner's facet; every declared kind the edge's. */
        @Override
        public <F> F facet(Class<F> kind) {
            return kind == EngineTestText.class ? kind.cast(EdgeEngineTestText.INSTANCE) : base.facet(kind);
        }

        @Override
        public <F> F facet(Class<F> kind, java.util.function.Supplier<? extends RuntimeException> refusal) {
            return kind == EngineTestText.class ? kind.cast(EdgeEngineTestText.INSTANCE) : base.facet(kind, refusal);
        }

        @Override
        public <F> F twoForm(Class<F> kind, F productForm) {
            return base.twoForm(kind, productForm);
        }
    }

    // (DuckDb and Postgres, main's subclasses of the product's two dialects overriding raw -- legend-engine's H2 text
    // translated by RawSqlBoundary.translated, Postgres's with DOUBLE PRECISION, SMALLINT and a bare name in lower case
    // -- are the Rust library's harness style on the port, rust/lite-dialect/src/raw_sql.rs: dialect(type) above; the
    // merge of main at f9d7c7c530, stage C, 2026-12-02.)
}
