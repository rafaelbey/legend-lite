// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;
import com.legend.executionplan.ExecutionPlan;
import com.legend.model.DatabaseDefinition;
import com.legend.protocol.Protocol;
import com.legend.sql.dialect.HostOperation;
import com.legend.sql.dialect.HostOperations;
import com.legend.sql.dialect.SqlDialect;

import java.util.List;

/**
 * INGEST PLANS (docs/DESK_DATA_ROADMAP_2026_10_29.md C0; the user's go of 2026-11-14): how a dataset's rows land in a
 * host's database, planned ONCE from the ingest's own declaration and run by the host for every batch -- the platform's
 * answer to main's total wall (data enters a database only through a planned load) for rows that keep arriving. Three
 * HOST_SESSION loads, each a plan:
 *
 * <ul>
 *   <li><b>make</b>: the table as the ingest declares it, empty, a milestoned one keyed by the dataset's own key;</li>
 *   <li><b>land</b>: one batch -- the value the host holds under {@code held}, attached by name as the planner's own
 *   relation (the host holds it, the plan never does), put in by the dataset's write mode ({@code append_only} an insert
 *   from it, {@code batch_milestoned} kept current an upsert: each key's last row of the batch replacing the table's
 *   version, its milestoning columns computed by the database, a row the ingest's delete indicator marks removing its
 *   key; docs/DEPLOYMENT_DESIGN_2026_11_14.md §5) and by the ingest's read mode (a {@code Snapshot} is the whole set:
 *   the table replaced, an appended one emptied first, a milestoned one losing every key the snapshot does not hold; of
 *   a partitioned dataset, the whole set of the partitions its rows are in, which alone are replaced), the attached
 *   copy dropped before and after;</li>
 *   <li><b>keep</b>, where the dataset keeps a retention: {@code LastRows(n)} the rows older than the latest n by arrival
 *   deleted, run when a tenth of n has arrived since the last ({@link Plans#keepEvery}, data the host reads).</li>
 * </ul>
 *
 * The host writes no statement and knows no write mode. A table no ingest makes, a write mode or a retention the
 * database cannot land, is refused by name.
 */
public final class IngestPlanner {

    /** Why no live table keeps a dataset whose rows say the dates they hold for. */
    static final String NO_PERIODS = "keeps business dates, a row for each period of a key, and a live table keeps one row"
            + " a key and no history: deploy it on a history target alone";

    private IngestPlanner() {
    }

    /** The three plans of one dataset's landing, and how many rows arrive between two runs of {@code keep} (null with
     *  it, for a dataset that keeps everything). {@code reads}: for a materialized view, the tables its function reads,
     *  by their names: its {@code land} attaches no batch and puts in its function's rows, which a host runs after each
     *  change to one of them; null for any other dataset. */
    public record Plans(ExecutionPlan make, ExecutionPlan land, @com.legend.base.Nullable ExecutionPlan keep,
            @com.legend.base.Nullable Long keepEvery, @com.legend.base.Nullable List<String> reads) {
        public Plans {
            if ((keep == null) != (keepEvery == null)) {
                throw new IllegalArgumentException("a keep plan runs at a cadence, and a cadence is a keep plan's");
            }
            reads = reads == null ? null : List.copyOf(reads);
        }
    }

    /** The relation a batch is attached as, before it is put in: the planner's own name, one a table. */
    static String landingOf(String table) {
        return "__land_" + table;
    }

    /**
     * The plans that land rows in {@code table.schema().table()} of {@code table.database()} -- a table an ingest's
     * dataset makes, reached from that database through its includes ({@code include Ingest x::Y}) -- on a database
     * {@code dialect} writes, each batch attached under {@code held}.
     */
    public static Plans plans(SqlDialect dialect, com.legend.executionplan.DatabaseType type,
            LoadPlanner.DeclaredTable table, String held) {
        return plans(dialect, type, table, held, null);
    }

    /**
     * {@link #plans}, what the table keeps decided by {@code deployment} (docs/DEPLOYMENT_DESIGN_2026_11_14.md §8, step
     * 5): its live target's {@code keep} for the dataset, never the ingest's {@code retention}; a dataset the deployment
     * does not land refused by name. Null: the ingest's own retention.
     */
    public static Plans plans(SqlDialect dialect, com.legend.executionplan.DatabaseType type,
            LoadPlanner.DeclaredTable table, String held, @com.legend.base.Nullable String deployment) {
        String name = "default".equals(table.schema()) ? table.table() : table.schema() + "." + table.table();
        // the model keeps no table for a view: its columns are its function's
        com.legend.model.IngestDefinition.View view = table.ctx().findIngestView(table.database(), name).orElse(null);
        if (view != null) {
            return computed(dialect, type, table, view, deployment);
        }
        DatabaseDefinition.TableDefinition def = table.ctx().findTableDefinition(table.database(), name)
                .orElseThrow(() -> new IllegalArgumentException("an ingest's plans: the Database " + table.database()
                        + " declares no table " + table.schema() + "." + table.table()));
        com.legend.model.IngestDefinition ingest = ingestOf(table, name);
        Protocol.PIngestDataset dataset = ingest.ingest().datasets().stream()
                .filter(d -> table.table().equals(d.name())).findFirst()
                .orElseThrow(() -> new IllegalStateException("the ingest " + ingest.qualifiedName() + " owns the table "
                        + table.table() + " and has no dataset of its name"));
        String mode = ingest.writeModeOf(dataset);
        if (ingest.keepsBusinessDates(dataset)) {
            throw new IllegalArgumentException("the ingest " + ingest.qualifiedName() + "'s dataset " + dataset.name()
                    + " " + NO_PERIODS);
        }
        boolean milestoned = "batch_milestoned".equals(mode);
        if (milestoned) {
            def = latestAlone(def);
        }
        // the key the table declares: written, or the read table's (IngestDefinition.database)
        List<String> key = def.columns().stream().filter(DatabaseDefinition.ColumnDefinition::primaryKey)
                .map(DatabaseDefinition.ColumnDefinition::name).toList();
        String unlanded = unlanded(ingest, dataset, key);
        if (unlanded != null) {
            throw new IllegalArgumentException(
                    "the ingest " + ingest.qualifiedName() + "'s dataset " + dataset.name() + " " + unlanded);
        }
        HostOperations host = HostOperations.of(dialect);
        HostOperation.Name target = HostOperation.Name.declared(table.schema(), table.table());
        List<HostOperation.Column> columns = def.columns().stream()
                .map(c -> new HostOperation.Column(c.name(), c.name())).toList();
        // a batch's own columns: the milestoning columns are the landing's, never a delivery's
        List<String> lake = com.legend.protocol.IngestWords.MILESTONES;
        List<HostOperation.Column> own = columns.stream().filter(c -> !lake.contains(c.target())).toList();
        ExecutionPlan.Target into = Targets.of(new ExecutionPlan.Database.Platform(type, null), dialect);

        // make: the table, empty
        com.legend.setup.LoadSteps.Builder made = new com.legend.setup.LoadSteps.Builder();
        String schema = "default".equals(table.schema()) ? null : table.schema();
        if (schema != null) {
            made.statement(dialect.render(new com.legend.sql.SqlDdl.CreateSchema(schema, def.schemaQuoted())));
        }
        made.statement(dialect.render(com.legend.setup.Ddl.dropDeclaredTable(def, schema)));
        made.statement(dialect.render(com.legend.setup.Ddl.createTable(def, schema)));

        // land: the batch attached as the planner's relation, put in by the write mode, the relation dropped around it
        HostOperation.Name landing = HostOperation.Name.of(landingOf(table.table()));
        HostOperation.Source.Relation from = new HostOperation.Source.Relation(landing);
        Protocol.PIngestReadMode read = ingest.ingest().readMode();
        // a snapshot is the whole set each time (§5, the user's ruling of 2026-11-15: "the whole table replaced"), or
        // the whole set of its partitions: a delta's batch is the changes
        HostOperation.Whole whole = read != null && read.kind().equals("Snapshot")
                ? new HostOperation.Whole(dataset.ingestPartitionColumns()) : null;
        List<HostOperation> put = switch (mode == null ? "" : mode) {
            case "append_only" -> whole != null
                    ? List.of(new HostOperation.Clear(target, whole, from), new HostOperation.Insert(target, columns, from))
                    : List.of(new HostOperation.Insert(target, columns, from));
            case "batch_milestoned" -> {
                Protocol.PIngestDeleteIndicator d = IngestTopics.deletes(ingest, dataset, own.stream().map(
                        HostOperation.Column::target).toList());
                yield List.of(new HostOperation.Upsert(target, own, key, from,
                        new HostOperation.Milestones(com.legend.protocol.IngestWords.LAKE_DIGEST,
                                com.legend.protocol.IngestWords.LAKE_IN_ID, com.legend.protocol.IngestWords.LAKE_OUT_ID,
                                com.legend.protocol.IngestWords.OPEN_BATCH_ID),
                        d == null ? null : new HostOperation.DeleteWhen(d.deleteField(), d.deleteValues()), whole));
            }
            default -> throw new IllegalArgumentException("the ingest " + ingest.qualifiedName() + "'s dataset "
                    + dataset.name() + " lands " + (mode == null ? "by no write mode" : "as " + mode)
                    + ": an ingest's plans land appended (AppendOnly) or keyed, each key's current version kept"
                    + " (BatchMilestoned)");
        };
        ExecutionPlan make = ExecutionPlan.writing(List.of(), LoadPlanner.load(ExecutionPlan.Load.Cadence.HOST_SESSION,
                made.build().steps(), into));
        com.legend.setup.LoadSteps.Builder landed = new com.legend.setup.LoadSteps.Builder();
        List<String> drop = host.statements(new HostOperation.Drop(HostOperation.Kind.TABLE, landing));
        drop.forEach(landed::statement);
        landed.add(com.legend.setup.LoadSteps.attach(held, landingOf(table.table()), ExecutionPlan.Reach.DATABASE));
        put.forEach(op -> host.statements(op).forEach(landed::statement));
        drop.forEach(landed::statement);

        // keep: the retention, by arrival -- the deployment's keep, or the ingest's own retention
        ExecutionPlan keep = null;
        Long every = null;
        Long kept = deployment == null ? null : DeploymentPlanner.keptRows(table.ctx(), deployment, ingest, dataset.name());
        if (kept != null || deployment == null && dataset.retention() != null) {
            long rows = kept != null ? kept : switch (java.util.Objects.requireNonNull(dataset.retention())) {
                case Protocol.PIngestLastRows r -> r.rows();
                case Protocol.PIngestLast l -> throw new IllegalArgumentException("the ingest "
                        + ingest.qualifiedName() + "'s dataset " + dataset.name() + " keeps Last('" + l.duration()
                        + "'), which reads when each row arrived, and a table here records no arrival time: keep its"
                        + " latest rows (LastRows(n))");
            };
            com.legend.setup.LoadSteps.Builder trimmed = new com.legend.setup.LoadSteps.Builder();
            host.statements(new HostOperation.Bound(target, rows))
                    .forEach(trimmed::statement);
            keep = ExecutionPlan.writing(List.of(), LoadPlanner.load(ExecutionPlan.Load.Cadence.HOST_SESSION,
                    trimmed.build().steps(), into));
            every = Math.max(1, rows / 10);
        }
        return new Plans(make, ExecutionPlan.writing(List.of(), LoadPlanner.load(ExecutionPlan.Load.Cadence.HOST_SESSION,
                landed.build().steps(), into)), keep, every, null);
    }

    /**
     * The plans of {@code view} on a live target, which keeps no history
     * (docs/designs/2026-12-24-materialized-views-and-availability.md, "The tab and Deephaven"): its table, of the
     * columns its function answers, and a land plan that attaches no batch: its function's rows, as the SQL lite writes
     * for it as a query on {@code deployment}, each value as the table keeps it or the run refused, put in as the whole
     * set by its write mode, all in the one transaction a plan's writes are.
     */
    private static Plans computed(SqlDialect dialect, com.legend.executionplan.DatabaseType type,
            LoadPlanner.DeclaredTable table, com.legend.model.IngestDefinition.View view,
            @com.legend.base.Nullable String deployment) {
        String where = "the view " + view.name();
        if (deployment == null) {
            throw new IllegalArgumentException(where + " lands its function's rows over what a deployment lands: an"
                    + " ingest's plans are asked for it with the deployment");
        }
        ExecutionPlan.Target into = Targets.of(new ExecutionPlan.Database.Platform(type, null), dialect);
        com.legend.sql.dialect.LandingInSteps staging = switch (dialect.batchLanding()) {
            case com.legend.sql.dialect.LandingInSteps steps -> steps;
            case com.legend.sql.dialect.LandingInOneText text -> throw unstaged(where, into);
            case null -> throw unstaged(where, into);
        };
        Protocol.PIngestDataset dataset = view.dataset();
        String unlanded = unlanded(view.ingest(), dataset, dataset.primaryKey());
        if (unlanded != null) {
            throw new IllegalArgumentException(where + " " + unlanded);
        }
        Answer function = answer(table.ctx(), view, deployment, type.toString(), "the whole set put in again");
        com.legend.sql.SqlQuery rows = function.rows();
        ExecutionPlan.TdsResult answered = function.answered();
        boolean milestoned = function.milestoned();
        List<String> reads = function.reads();
        // its table as a history target would make it, but that each key has one row here: its latest
        String schema = "default".equals(table.schema()) ? null : table.schema();
        com.legend.sql.SqlDdl.CreateTable history = HistoryPlanner.viewTable(view, answered.columns(), rows, milestoned,
                staging.longestName(), type.toString());
        com.legend.sql.SqlDdl.CreateTable kept = new com.legend.sql.SqlDdl.CreateTable(schema, history.table(),
                history.quoting(), history.columns().stream().map(c -> c.name().equals(
                        com.legend.protocol.IngestWords.LAKE_IN_ID) ? new com.legend.sql.SqlDdl.Column(c.name(),
                                c.declaredQuoted(), c.type(), c.notNull(), false) : c).toList(), false);
        List<com.legend.sql.SqlDdl.Column> own = kept.columns().stream().filter(c ->
                !com.legend.protocol.IngestWords.MILESTONES.contains(c.name())).toList();

        com.legend.setup.LoadSteps.Builder made = new com.legend.setup.LoadSteps.Builder();
        if (schema != null) {
            made.statement(dialect.render(new com.legend.sql.SqlDdl.CreateSchema(schema, kept.quoting().schema())));
        }
        made.statement(dialect.render(new com.legend.sql.SqlDdl.DropTable(schema, kept.table(), kept.quoting(), true)));
        made.statement(dialect.render(kept));

        HostOperations host = HostOperations.of(dialect);
        HostOperation.Name target = HostOperation.Name.declared(table.schema(), table.table());
        String landing = landingOf(table.table());
        HostOperation.Source.Relation from = new HostOperation.Source.Relation(HostOperation.Name.of(landing));
        List<HostOperation.Column> columns = own.stream().map(c -> new HostOperation.Column(c.name(), c.name())).toList();
        // a view's rows are the whole set each time, or the whole set of the partitions it gives
        HostOperation.Whole whole = new HostOperation.Whole(dataset.ingestPartitionColumns());
        List<HostOperation> put = milestoned ? List.of(new HostOperation.Upsert(target, columns, dataset.primaryKey(), from,
                new HostOperation.Milestones(com.legend.protocol.IngestWords.LAKE_DIGEST,
                        com.legend.protocol.IngestWords.LAKE_IN_ID, com.legend.protocol.IngestWords.LAKE_OUT_ID,
                        com.legend.protocol.IngestWords.OPEN_BATCH_ID), null, whole))
                : List.of(new HostOperation.Clear(target, whole, from), new HostOperation.Insert(target, columns, from));

        String answer = landing + "_rows";
        List<ExecutionPlan.Node> steps = new java.util.ArrayList<>();
        List<String> drop = host.statements(new HostOperation.Drop(HostOperation.Kind.TABLE, HostOperation.Name.of(landing)));
        drop.forEach(s -> steps.add(new ExecutionPlan.Effect(PlanMaker.text("a view's landing", s, into), null)));
        steps.add(new ExecutionPlan.Update(PlanMaker.sql(new com.legend.sql.SqlDml.CreateTempTableAs(answer,
                com.legend.sql.SqlSelect.starOf(new com.legend.sql.SqlSource.Subselect(rows, "f", null)), own.stream().map(
                        com.legend.sql.SqlDdl.Column::name).toList(), false), dialect, into), null));
        staging.staged(temporary(landing, own), null, temporary(answer, own), table.table()).forEach(s ->
                steps.add(new ExecutionPlan.Effect(PlanMaker.sql(s, dialect, into), null)));
        steps.add(new ExecutionPlan.Effect(PlanMaker.dropping(dialect, answer, into), null));
        put.forEach(op -> host.statements(op).forEach(s -> steps.add(new ExecutionPlan.Effect(PlanMaker.text(
                "a view's landing", s, into), null))));
        drop.forEach(s -> steps.add(new ExecutionPlan.Effect(PlanMaker.text("a view's landing", s, into), null)));
        return new Plans(ExecutionPlan.writing(List.of(), LoadPlanner.load(ExecutionPlan.Load.Cadence.HOST_SESSION,
                made.build().steps(), into)), ExecutionPlan.writing(List.of(), new ExecutionPlan.Sequence(steps)), null,
                null, reads);
    }

    /** What a view's function answers where it is planned: its statement, the plan's answer, the tables it reads, and
     *  whether its rows are kept by key. */
    record Answer(com.legend.sql.SqlQuery rows, ExecutionPlan.TdsResult answered, List<String> reads, boolean milestoned) {
    }

    /**
     * {@code view}'s function as a query on {@code deployment}, whose live target is a database of {@code type}, held
     * to what a target that keeps no batches lands of a view: one expression, read by one statement; datasets alone,
     * once it stands on the tables it reads, and never the batches it has not read yet; and no clock, no reader and no
     * value drawn afresh, since {@code again} (what such a target does with the function a second time) would give
     * other rows. Each refusal by name.
     */
    static Answer answer(com.legend.compiler.element.ModelContext ctx, com.legend.model.IngestDefinition.View view,
            String deployment, String type, String again) {
        String where = "the view " + view.name();
        String mode = view.ingest().writeModeOf(view.dataset());
        boolean milestoned = "batch_milestoned".equals(mode);
        if (!milestoned && !"append_only".equals(mode)) {
            throw new IllegalArgumentException(where + " lands " + (mode == null ? "by no write mode" : "as " + mode)
                    + ": a view's rows are put in appended (AppendOnly) or keyed (BatchMilestoned)");
        }
        HistoryPlanner.readsNoRowsOfItsOwn(ctx, deployment, view);
        List<String> reads = new java.util.ArrayList<>();
        PlanMaker.Read planned = PlanMaker.read(com.legend.Compiler.queryResolved(ctx, view.function()), deployment,
                java.util.Set.of(), false, function -> {
                    if (function.size() != 1) {
                        throw new NotImplementedException(LakehouseFeature.MATERIALIZED_VIEWS,
                                where + "'s function is " + function.size() + " statements: a view lands whose function is"
                                        + " one expression so far");
                    }
                    // what it reads is what it is landed after: datasets, as a refresh holds it to
                    com.legend.compiler.spec.ViewReads.held(ctx, view, function.getFirst());
                    if (com.legend.compiler.spec.ViewReads.incremental(function.getFirst())) {
                        throw new IllegalArgumentException(where + " reads the batches it has not read yet (|incoming): a"
                                + " live target keeps no batches, so an incremental view is for a history target");
                    }
                    function.getFirst().eachNode(n -> {
                        if (n instanceof com.legend.compiler.spec.typed.TypedTableReference read
                                && !reads.contains(read.table())) {
                            reads.add(read.table());
                        }
                    });
                    return function;
                });
        com.legend.sql.SqlQuery rows = planned.statement();
        if (rows == null || !(planned.plan().root() instanceof ExecutionPlan.TdsResult answered)) {
            throw new NotImplementedException(LakehouseFeature.MATERIALIZED_VIEWS, where
                    + "'s function is not read by one statement on " + type + ", so it does not land so far");
        }
        HistoryPlanner.keptAgain(where, rows, again);
        return new Answer(rows, answered, List.copyOf(reads), milestoned);
    }

    private static NotImplementedException unstaged(String where, ExecutionPlan.Target into) {
        return new NotImplementedException(LakehouseFeature.MATERIALIZED_VIEWS, where
                + " lands on a live target of " + into.database().type() + ", where a view's rows are not landed yet");
    }

    private static com.legend.sql.SqlDdl.CreateTable temporary(String name, List<com.legend.sql.SqlDdl.Column> columns) {
        return new com.legend.sql.SqlDdl.CreateTable(null, name, com.legend.sql.NameQuoting.BARE, columns, true);
    }

    /** {@code table}, a batch milestoned dataset's, as a landing that keeps each key's latest row alone makes it: keyed
     *  by the dataset's own key. */
    private static DatabaseDefinition.TableDefinition latestAlone(DatabaseDefinition.TableDefinition table) {
        return new DatabaseDefinition.TableDefinition(table.name(), table.columns().stream().map(c -> c.name().equals(
                com.legend.protocol.IngestWords.LAKE_IN_ID) ? new DatabaseDefinition.ColumnDefinition(c.name(),
                        c.dataType(), false, c.notNull(), c.quoted()) : c).toList(), table.milestoning(),
                table.function(), table.quoted(), table.schemaQuoted());
    }

    /** Why {@code dataset} of {@code ingest}, of the key {@code key}, cannot land, or null: a milestoned one's
     *  partitions are part of its key, since a key could else be current in two at once. */
    static @com.legend.base.Nullable String unlanded(com.legend.model.IngestDefinition ingest,
            Protocol.PIngestDataset dataset, List<String> key) {
        List<String> outside = dataset.ingestPartitionColumns().stream().filter(p -> !key.contains(p)).toList();
        return outside.isEmpty() || !ingest.milestoned(dataset) ? null
                : "is partitioned by " + outside + " (ingestPartitionColumns), which its key " + key + " does not hold: a"
                        + " key could be current in two partitions at once (add it to pk)";
    }

    /** Why {@code ingest}'s view {@code name} cannot be landed on {@code target}, the live target of {@code deployment},
     *  or null: what its plans refuse, by asking for them, so that the list of tables and a query that reads the view
     *  say what its landing would. */
    static @com.legend.base.Nullable String unlandedView(com.legend.compiler.element.ModelContext ctx, String deployment,
            com.legend.model.ConnectionDefinition target, com.legend.model.IngestDefinition ingest, String name) {
        String group = ingest.ingest().datasetGroup();
        return planned(() -> plans(com.legend.database.Databases.dialect(target.databaseType()),
                ConnectionPlans.type(target.databaseType()), new LoadPlanner.DeclaredTable(ctx, ingest.qualifiedName(),
                        group == null ? "default" : group, name), "batch", deployment)).why();
    }

    /** What a view's plans answer, or the words of what they refuse. */
    record Planned<T>(@com.legend.base.Nullable T plans, @com.legend.base.Nullable String why) {
    }

    /** {@code plans}, a view's on a live target, asked for: whether such a target lands a view is that view's own
     *  fact, and what its plans refuse by name is why it does not. */
    static <T> Planned<T> planned(java.util.function.Supplier<T> plans) {
        try {
            return new Planned<>(plans.get(), null);
        } catch (IllegalArgumentException | NotImplementedException | com.legend.error.LegendCompileException
                | com.legend.sql.DialectCapability e) {
            return new Planned<>(null, e.getMessage());
        }
    }

    /** The ingest whose dataset {@code name} of {@code table.database()} is; a table of a database no ingest is refused by
     *  name. */
    private static com.legend.model.IngestDefinition ingestOf(LoadPlanner.DeclaredTable table, String name) {
        String owner = DataProducts.ownerOf(table.ctx(), table.database(), name);
        if (owner == null) {
            throw new IllegalStateException("the table " + name + " is declared by " + table.database()
                    + " and owned by none of its includes");
        }
        return table.ctx().findIngest(owner).orElseThrow(() -> new IllegalArgumentException("the table "
                + table.table() + " is the Database " + owner + "'s own, not an ingest's dataset: its rows land by"
                + " no declaration (an ingest's plans land a dataset's rows)"));
    }
}
