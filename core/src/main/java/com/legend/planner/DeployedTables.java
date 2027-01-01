// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.compiler.element.ModelContext;
import com.legend.executionplan.ExecutionPlan;
import com.legend.planner.HistoryPlanner.Batch;
import com.legend.planner.HistoryPlanner.InSteps;
import com.legend.planner.HistoryPlanner.Kept;
import com.legend.sql.NameQuoting;
import com.legend.sql.SqlDdl;
import com.legend.sql.dialect.BatchLanding;
import com.legend.sql.dialect.DeployedViews;
import com.legend.sql.dialect.LandingInOneText;
import com.legend.sql.dialect.LandingInSteps;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * THE TABLES A DEPLOY MAKES on a deployment's history target: each dataset's and each materialized view's, and lite's own
 * beside them, where an ingest's batches take their turns, their record and the days something was said for. Each is made
 * where it is missing. One that is there is given each column of its model's that it lacks and can be given, no row of it read
 * or changed, and the deploy is refused where it is otherwise not as its model declares it ({@link BatchLanding#asDeclared}).
 * A load and a refresh make none and add nothing ({@link HistoryPlanner}), and nothing drops one.
 */
final class DeployedTables {

    private final BatchLanding on;
    private final SqlDialect dialect;
    private final ExecutionPlan.Target target;
    private final List<DeployedViews.Unmade> leftOut;
    private final List<Kept> kept;
    private final List<BatchLanding.Deployed> own;
    private final List<DeployedViews.Behind> behind;

    DeployedTables(ModelContext ctx, String deployment, SqlDialect dialect, ExecutionPlan.Target target) {
        this.on = HistoryPlanner.landing(ctx, deployment);
        this.dialect = dialect;
        this.target = target;
        this.leftOut = HistoryPlanner.landsViews(on) ? List.of() : DeploymentPlanner.landed(ctx, deployment).views().stream().map(v ->
                new DeployedViews.Unmade(null, v.ingest() + "." + v.name(), "a refresh does not land views on "
                        + DeploymentPlanner.history(ctx, deployment).databaseType() + " so far")).toList();
        List<HistoryPlanner.Tables> each = HistoryPlanner.tables(ctx, deployment);
        this.kept = each.stream().flatMap(t -> t.kept().stream()).toList();
        this.own = once(each.stream().flatMap(t -> t.own().stream()));
        this.behind = each.stream().flatMap(t -> t.behind().stream()).toList();
    }

    /** Each view that has none, since no refresh would land it there. */
    List<DeployedViews.Unmade> leftOut() {
        return leftOut;
    }

    /** Each view, and how the database tells that its next refresh works it out by another function than its last. */
    List<DeployedViews.Behind> behind() {
        return behind;
    }

    /** Every one of them, its schema said. */
    List<SqlDdl.CreateTable> all() {
        return tables().map(t -> t.schema() != null ? t : new SqlDdl.CreateTable(on.defaultSchema(), t.table(), new NameQuoting(
                true, t.quoting().table(), t.quoting().in()), t.columns(), t.ifNotExists())).toList();
    }

    private Stream<SqlDdl.CreateTable> tables() {
        return deployed().map(BatchLanding.Deployed::table);
    }

    private Stream<BatchLanding.Deployed> deployed() {
        return Stream.concat(own.stream(), kept.stream().map(Kept::deployed));
    }

    private List<SqlDdl.CreateSchema> schemas() {
        return once(tables().map(Batch::schemaOf).filter(Objects::nonNull));
    }

    /** Each of {@code all} where it comes first: ingests of one schema share what is made there. */
    private static <T> List<T> once(Stream<T> all) {
        return List.copyOf(all.collect(Collectors.toCollection(LinkedHashSet::new)));
    }

    /** Whether the deploy's one transaction undoes all that these do. */
    boolean undone() {
        return on instanceof LandingInSteps && on.catalog() == null;
    }

    /** Whether what makes them is sent before that transaction, each statement committed by itself: in a catalog, and where a
     *  database makes them by a text that answers nothing. */
    boolean alone() {
        return on.catalog() != null || on instanceof LandingInOneText text && !text.answersAMaking();
    }

    /** Each as what reads it finds it once {@link #made}, by every name that a statement has for it. */
    List<DeployedViews.WillBe> willBe() {
        return Stream.concat(tables(), all().stream()).map(t -> new DeployedViews.WillBe(t, on.asEmpty(t))).toList();
    }

    /** The queries that refuse the deploy where one of them is there and is not as its model declares it, and change nothing.
     *  None where {@link #made} asks that itself. */
    List<ExecutionPlan.Node> asked() {
        List<ExecutionPlan.Node> asked = new ArrayList<>();
        if (kept.isEmpty() || undone()) {
            return asked;
        }
        switch (on) {
            case LandingInSteps landing -> {
                for (Kept k : kept) {
                    SqlDdl.CreateTable model = InSteps.modelOf(k);
                    asked.add(sent(landing.modelled(model)));
                    asked.addAll(checks(landing.whereThere(k.table(), landing.asDeclared(k.deployed(), model, null))));
                    asked.add(new ExecutionPlan.Effect(PlanMaker.dropping(dialect, model.table(), target)));
                    asked.addAll(checks(landing.whereThere(k.records(), dialect.renderStatement(InSteps.keyedOtherwise(k)))));
                }
            }
            case LandingInOneText landing -> asked.addAll(checks(landing.asking(deployed().toList())));
        }
        return asked;
    }

    private List<ExecutionPlan.Node> checks(List<RenderedStatement> statements) {
        return statements.stream().map(s -> PlanMaker.sql(s, dialect, target)).<ExecutionPlan.Node>map(ExecutionPlan.Check::new)
                .toList();
    }

    /** What a deploy waits for another by, before it reads or makes anything: it is given what others deployed as it reads that,
     *  and one that held it while it waited would keep them from replacing it. */
    List<ExecutionPlan.Node> locked() {
        return undone() && on instanceof LandingInSteps landing ? landing.locksADeploy().stream().<ExecutionPlan.Node>map(s ->
                new ExecutionPlan.Effect(PlanMaker.text("a lock", s, target))).toList() : List.of();
    }

    /** The steps that make those that are missing and give the others what they lack. */
    List<ExecutionPlan.Node> made() {
        List<ExecutionPlan.Node> steps = new ArrayList<>();
        if (kept.isEmpty()) {
            return steps;
        }
        switch (on) {
            case LandingInSteps landing -> {
                Stream<String> making = Stream.concat(schemas().stream(), undone() ? own.stream().map(
                        BatchLanding.Deployed::table) : tables()).map(on::whereMissing);
                List<String> growing = landing.growing(once(kept.stream().map(Kept::ingest)), kept.stream().map(Kept::deployed)
                        .toList());
                if (undone()) {
                    making.map(this::sent).forEach(steps::add);
                    for (Kept k : kept) {
                        SqlDdl.CreateTable model = InSteps.modelOf(k);
                        landing.making(k.table(), model, k.open()).stream().map(this::sent).forEach(steps::add);
                        steps.addAll(InSteps.asDeclared(landing, dialect, target, k, model, null));
                    }
                    growing.stream().map(this::sent).forEach(steps::add);
                } else {
                    making.map(this::sent).forEach(steps::add);
                    if (!growing.isEmpty()) {
                        // one commit for them all, and one question of the catalog a table
                        steps.add(PlanMaker.script("the tables' new columns", growing, dialect, target));
                    }
                }
            }
            case LandingInOneText landing -> steps.addAll(checks(landing.making(schemas(), deployed().toList())));
        }
        return steps;
    }

    private ExecutionPlan.Effect sent(String statement) {
        return new ExecutionPlan.Effect(PlanMaker.text("a table's making", statement, target), null);
    }
}
