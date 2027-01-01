// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.builtin;

/**
 * The legacy TDS vocabulary (upstream {@code tds.pure} spellings — functions
 * with pure bodies the platform desugars at typing instead of carrying as
 * catalog rows) as a CLOSED set: each member is its upstream identity, and
 * {@link #matches} is the one place an applied name is read against it — the
 * exact FQN or the bare name, never a suffix (the exact-FQN identification
 * rule; the 2026-09-11 simple-name census retired {@code Typer.simpleFnName}
 * and {@code tdsVocab} into this enum).
 *
 * <p>These are NOT platform inventions: every member names a function
 * upstream declares — under {@code meta::pure::tds} (restrict, tdsRows,
 * columnValues, olapGroupBy, …), a TDS-era column-spec form (col, func,
 * window, columnByName), or the {@code math::olap} rank functions the legacy
 * olapGroupBy lambdas call. Carrying their BODIES as prelude functions instead
 * of typer desugars is an open finding of the batch-5 audit.
 */
public enum TdsLegacy {
    /** the TDS-era aggregate spec groupBy's legacy form takes ({@code agg('count', x|$x, y|$y->count())}) */
    AGG("meta::pure::tds::agg"),
    COL("meta::pure::tds::col"),
    FUNC("meta::pure::tds::func"),
    WINDOW("meta::pure::tds::window"),
    COLUMN_BY_NAME("meta::pure::tds::columnByName"),
    COLUMN_VALUES("meta::pure::tds::columnValues"),
    OLAP_GROUP_BY("meta::pure::tds::olapGroupBy"),
    PROJECT("meta::pure::tds::project"),
    PROJECT_WITH_COLUMN_SUBSET("meta::pure::tds::projectWithColumnSubset"),
    RENAME_COLUMN("meta::pure::tds::renameColumn"),
    RENAME_COLUMNS("meta::pure::tds::renameColumns"),
    RESTRICT("meta::pure::tds::restrict"),
    RESTRICT_DISTINCT("meta::pure::tds::restrictDistinct"),
    TDS_ROWS("meta::pure::tds::tdsRows"),
    /** the legacy olap rank lambdas ({@code y|$y->rank()}) — upstream
     *  mathExtension.pure's {@code math::olap} functions; the olapGroupBy
     *  desugar maps them to the modern window functions */
    OLAP_RANK("meta::pure::functions::math::olap::rank"),
    OLAP_DENSE_RANK("meta::pure::functions::math::olap::denseRank"),
    OLAP_ROW_NUMBER("meta::pure::functions::math::olap::rowNumber"),
    OLAP_AVERAGE_RANK("meta::pure::functions::math::olap::averageRank");

    private final String fqn;
    /** The name after the last {@code ::}, kept: {@link #matches} reads it for every call the typer types (cut once
     *  a call, it was a measured share of a large model's compile in the browser's module, 2026-12-16,
     *  {@code docs/records/pmcd-json-speed-2026-12-15/}). */
    private final String bare;

    TdsLegacy(String fqn) {
        this.fqn = fqn;
        this.bare = fqn.substring(fqn.lastIndexOf("::") + 2);
    }

    public String bare() {
        return bare;
    }

    public String fqn() {
        return fqn;
    }

    private static final java.util.Set<String> FQNS;
    private static final java.util.Set<String> BARES;

    static {
        java.util.Set<String> fqns = new java.util.LinkedHashSet<>();
        java.util.Set<String> bares = new java.util.LinkedHashSet<>();
        for (TdsLegacy each : values()) {
            fqns.add(each.fqn);
            bares.add(each.bare);
        }
        FQNS = java.util.Collections.unmodifiableSet(fqns);
        BARES = java.util.Collections.unmodifiableSet(bares);
    }

    /** Whether a call names any of these functions: what {@link #matches} asks of one, asked of them all at once,
     *  so that a call that names none is asked once and not of each. */
    public static boolean names(com.legend.protocol.spec.AppliedFunction af) {
        return names(af.function(), af.referents());
    }

    /** {@link #names(com.legend.protocol.spec.AppliedFunction)} of a call known by its names alone. */
    public static boolean names(String name, java.util.List<String> referents) {
        if (FQNS.contains(name)) {
            return true;
        }
        if (referents.isEmpty()) {
            return BARES.contains(name);
        }
        for (String referent : referents) {
            if (FQNS.contains(referent)) {
                return true;
            }
        }
        return false;
    }

    /** Whether a call names this function (build rebuild Phase 3): its exact FQN, or among the candidates the
     *  resolver left on a bare name; a bare name the resolver found nothing for is read by its spelling. */
    public boolean matches(com.legend.protocol.spec.AppliedFunction af) {
        String name = af.function();
        if (name.equals(fqn)) {
            return true;
        }
        // a bare name's candidates, else (the resolver found nothing for it) its spelling — a full name that is not
        // this one is neither
        return af.referents().isEmpty() ? name.equals(bare()) : af.referents().contains(fqn);
    }
}
