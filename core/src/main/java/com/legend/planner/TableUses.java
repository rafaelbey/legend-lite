// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.sql.NameQuoting;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSource;
import com.legend.sql.dialect.AccountRights.Use;
import com.legend.sql.dialect.LandingInOneText;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/** What statements do with the rows of each table they name, told from the statements themselves as they are written: what
 *  whoever sends them needs a right to. */
final class TableUses extends SqlRewriter {

    /** A table as a statement names it. */
    record Named(@Nullable String schema, String table, NameQuoting quoting) {
    }

    private final Map<Named, Set<Use>> uses = new LinkedHashMap<>();

    /** Each table that a statement has named so far, and what is done with it. */
    Map<Named, Set<Use>> all() {
        return uses;
    }

    private void add(@Nullable String schema, String table, NameQuoting quoting, Use use) {
        uses.computeIfAbsent(new Named(schema, table, quoting), t -> EnumSet.noneOf(Use.class)).add(use);
    }

    @Override
    protected SqlSource source(SqlSource s) {
        if (s instanceof SqlSource.Table t && !t.call()) {
            int dot = t.name().indexOf('.');
            add(dot <= 0 ? null : t.name().substring(0, dot), t.name().substring(dot + 1), t.quoting(), Use.READS);
        }
        return s;
    }

    void of(SqlQuery query) {
        rewrite(query);
    }

    void of(SqlDml statement) {
        switch (statement) {
            case SqlDml.InsertSelect i -> {
                add(i.schema(), i.table(), i.quoting(), Use.ADDS);
                rewrite(i.query());
            }
            case SqlDml.Update u -> {
                // a batch changes the rows that hold what it asks for
                add(u.schema(), u.table(), u.quoting(), Use.READS);
                add(u.schema(), u.table(), u.quoting(), Use.CHANGES);
                u.assignments().forEach(a -> rewriteExpr(a.value()));
                if (u.where() != null) {
                    rewriteExpr(u.where());
                }
            }
            case SqlDml.CreateTempTableAs made -> rewrite(made.query());
            case SqlDml.InsertValues i -> throw none(i);
            case SqlDml.InsertFromTable i -> throw none(i);
            case SqlDml.LoadCsv l -> throw none(l);
            case SqlDml.DeleteAll d -> throw none(d);
            case SqlDml.DeleteWhere d -> {
                // out of a table of the session's own, which asks for no right
                if (d.schema() != null || !d.table().startsWith("__")) {
                    throw none(d);
                }
                rewriteExpr(java.util.Objects.requireNonNull(d.where()));
            }
            case SqlDml.CreateTableAs c -> throw none(c);
            case SqlDml.Merge m -> throw none(m);
        }
    }

    private static IllegalStateException none(SqlDml statement) {
        return new IllegalStateException("no batch has a statement such as " + statement);
    }

    void of(LandingInOneText.Batch batch) {
        batch.before().forEach(this::of);
        of(batch.turn());
        batch.held().forEach(this::of);
        of(batch.number());
        batch.asked().forEach(this::of);
        batch.landed().forEach(this::of);
        batch.recorded().forEach(this::of);
        of(batch.answer());
    }

    private void of(LandingInOneText.Lane lane) {
        lane.acts().forEach(this::of);
    }

    private void of(LandingInOneText.Act act) {
        switch (act) {
            case LandingInOneText.Act.Copied c -> adds(c.table());
            case LandingInOneText.Act.Changed c -> of(c.rows());
            case LandingInOneText.Act.Asked a -> of(a.query());
            case LandingInOneText.Act.Held h -> of(h.read());
            case LandingInOneText.Act.Computed c -> {
                adds(c.into());
                of(c.rows());
            }
            // what the session has of its own, and what the catalog says
            case LandingInOneText.Act.Zones z -> { }
            case LandingInOneText.Act.Found f -> { }
            case LandingInOneText.Act.Header h -> { }
            case LandingInOneText.Act.Staged s -> { }
            case LandingInOneText.Act.Together t -> { }
            case LandingInOneText.Act.There t -> { }
            case LandingInOneText.Act.Own o -> { }
            case LandingInOneText.Act.Waiting w -> { }
        }
    }

    private void adds(SqlDdl.CreateTable table) {
        add(table.schema(), table.table(), table.quoting(), Use.ADDS);
    }
}
