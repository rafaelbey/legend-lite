// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.compiler.element.ModelContext;
import com.legend.database.Databases;
import com.legend.model.ConnectionDefinition;
import com.legend.model.ConnectionSpecification;
import com.legend.model.DeploymentDefinition;
import com.legend.model.IngestDefinition;
import com.legend.protocol.IngestWords;
import com.legend.protocol.Protocol;
import com.legend.sql.DialectCapability;
import com.legend.sql.dialect.Deephaven;
import com.legend.sql.dialect.DeephavenLoad;
import com.legend.sql.dialect.HostOperation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * A DEPLOYMENT, CHECKED AND RENDERED (docs/DEPLOYMENT_DESIGN_2026_11_14.md §8 and §9): what one environment lands
 * ({@code deploys}), from which sources ({@code sources}), on which targets ({@code live}, {@code history}), keeping
 * how much ({@code keep}).
 *
 * <p>{@code deploys} names ingests and data products; a product lands the datasets it reads ({@link DataProducts}).
 * {@link #validate} names every reason the deployment cannot be landed: a name that is not what it should be (an
 * ingest or a data product deployed, a connection, a store a source feeds; a table a product reads that no ingest
 * makes); a connection whose type and specification are two kinds'; a dataset whose store the sources do not bind to
 * where its rows come from (on a tab, the one world simulated in it; on a Deephaven server, a topic's one Kafka
 * connection or a delivered ingest's one drop location, a Files connection); a dataset with no {@code keep} on a live
 * target, or one that does not fit its write mode (an appended dataset keeps rows, a span or all of them; a
 * milestoned one its {@code current} version a key, or its {@code versions}) -- the compiler assumes no default
 * (AGENTS.md invariant 4); and what is not landed yet, each by name (a pull, a view).
 *
 * <p>A live target is one of two kinds. A database lite runs a host's loads on, a tab's own DuckDB (the design's step
 * 5), lands by its ingests' plans ({@link IngestPlanner}), each asked with the deployment, whose {@code keep}
 * {@link #keptRows} reads. A server whose tables are made at its start (Deephaven's, the design's steps 1 to 4) lands by
 * its plan, which {@link #deephaven} renders: data, for lite's fixed loader ({@link DeephavenLoad}), never code; and a
 * runtime that connects to it checks first that it holds what its deployments land there ({@link #onConnect}). Nothing
 * is applied here: installing is the loader's. Either kind lands an ingest's materialized views, each its function's
 * rows: whether it lands one is a fact of that view, which its plans say ({@link #unlandedView}).
 *
 * <p>A history target keeps every row and every version of what it lands, on a database whose tables outlast the
 * program that lands them, each batch by a plan of its own ({@link HistoryPlanner}). A query on a deployment runs on its
 * live target, or on its history target where it has no other.
 */
public final class DeploymentPlanner {

    private DeploymentPlanner() {
    }

    /** Where a query runs, as a refusal names it: a deployment, or a runtime. */
    public static String place(ModelContext ctx, String name) {
        return (ctx.findDeployment(name).isPresent() ? "deployment '" : "runtime '") + name + "'";
    }

    /** Every reason {@code deployment} cannot be landed, in the order they are found; empty when it can. */
    public static List<String> validate(ModelContext ctx, String deployment) {
        return validate(ctx, deployment, DataProducts::whole);
    }

    private static List<String> validate(ModelContext ctx, String deployment, ReadBy reads) {
        DeploymentDefinition dp = find(ctx, deployment);
        List<String> problems = new ArrayList<>(new Check(ctx, dp, reads).run());
        String notWhole = notWhole(ctx, dp);
        if (notWhole != null) {
            problems.add(notWhole);
        }
        return problems;
    }

    /** Why lite keeps no history on {@code dp}'s history target for whoever asks, though a load there can be planned
     *  ({@link com.legend.sql.dialect.BatchLanding#notWhole}); or null. */
    private static @com.legend.base.Nullable String notWhole(ModelContext ctx, DeploymentDefinition dp) {
        Protocol.PDeploymentTarget history = dp.deployment().history();
        ConnectionDefinition c = history == null ? null : ctx.findConnection(history.connection()).orElse(null);
        if (c == null || !HistoryPlanner.landsOn(c.databaseType())) {
            return null;
        }
        String why = HistoryPlanner.landingOn(c.databaseType()).notWhole();
        return why == null ? null : "the deployment " + dp.qualifiedName() + "'s history target " + c.qualifiedName() + " is a "
                + c.databaseType() + " connection, on which lite keeps no history yet: " + why;
    }

    /** Why {@code deployment}'s live target cannot land {@code view}, or null: what the view's plans refuse, a host's
     *  ({@link IngestPlanner#plans}) on a database lite runs a host's loads on, the server's own ({@link #served})
     *  on one whose tables are made at its start. */
    static @com.legend.base.Nullable String unlandedView(ModelContext ctx, String deployment, DataProducts.Dataset view) {
        ConnectionDefinition target = ctx.findConnection(live(find(ctx, deployment).deployment()).connection())
                .orElseThrow();
        if (targetOf(target) == Target.DEEPHAVEN) {
            return served(ctx, deployment, view).why();
        }
        return IngestPlanner.unlandedView(ctx, deployment, target, ctx.findIngest(view.ingest()).orElseThrow(),
                view.name());
    }

    /** The types {@code deployment}'s live target holds {@code view}'s columns in, where its tables are made from a
     *  plan that says them (a server's, each column checked against it as the view is made and as it is read); empty
     *  on any other target, and for a view the target does not land. */
    static Map<String, com.legend.sql.SqlDdl.ColumnType> heldAs(ModelContext ctx, String deployment,
            DataProducts.Dataset view) {
        Protocol.PDeploymentTarget live = find(ctx, deployment).deployment().live();
        return live != null && targetOf(ctx.findConnection(live.connection()).orElseThrow()) == Target.DEEPHAVEN
                ? served(ctx, deployment, view).held() : Map.of();
    }

    /** {@link #heldAs} for a query on {@code runtime}, whose one connection is {@code connection}: where that is a
     *  server whose tables are made at its start, the view as the first deployment that lands it there makes it; a
     *  view no deployment lands there is refused by name, since nothing says what the server holds of it. */
    static Map<String, com.legend.sql.SqlDdl.ColumnType> heldOn(ModelContext ctx, String connection,
            DataProducts.Dataset view, String runtime) {
        if (ctx.findConnection(connection).map(c -> targetOf(c) != Target.DEEPHAVEN).orElse(true)) {
            return Map.of();
        }
        List<String> why = new ArrayList<>();
        for (DeploymentDefinition dp : ctx.deployments().toList()) {
            Protocol.PDeploymentTarget live = dp.deployment().live();
            if (live == null || !live.connection().equals(connection)) {
                continue;
            }
            Landed landed = landed(ctx, dp.qualifiedName());
            if (!landed.problems().isEmpty() || !landed.views().contains(view)) {
                continue;
            }
            Served served = served(ctx, dp.qualifiedName(), view);
            if (served.why() == null) {
                return served.held();
            }
            why.add("the deployment " + dp.qualifiedName() + "'s live target cannot land it (" + served.why() + ")");
        }
        throw new com.legend.error.MappingResolutionException("the query reads the materialized view " + view
                + " on the connection " + connection + ", a server whose tables are made at its start: "
                + (why.isEmpty() ? "no deployment lands it there" : String.join("; ", why)), runtime);
    }

    /** A view as a server whose tables are made at its start makes it: its entry in the server's plan and the type
     *  each of its columns is held in, or {@code why} it is not made there. */
    private record Served(DeephavenLoad.@com.legend.base.Nullable View view, @com.legend.base.Nullable String why,
            Map<String, com.legend.sql.SqlDdl.ColumnType> held) {
    }

    /** The views a model's servers make, each planned once a model: a view's plan is asked for by the server's plan,
     *  by the list of tables and by every query that reads the view or a view over it. */
    private static final class ServedViews {
        private final Map<String, Served> planned = new java.util.concurrent.ConcurrentHashMap<>();
    }

    /** {@code view} as {@code deployment}'s server makes it. */
    private static Served served(ModelContext ctx, String deployment, DataProducts.Dataset view) {
        Map<String, Served> planned = ctx.derived(ServedViews.class, c -> new ServedViews()).planned;
        String key = deployment + " " + view;
        Served was = planned.get(key);
        if (was != null) {
            return was;
        }
        Served made = serve(ctx, deployment, view);
        planned.putIfAbsent(key, made);
        return made;
    }

    /** {@link #served}, planned: what the view's plans refuse is why it is not made. */
    private static Served serve(ModelContext ctx, String deployment, DataProducts.Dataset dataset) {
        IngestPlanner.Planned<Served> planned = IngestPlanner.planned(() -> made(ctx, deployment, dataset));
        return planned.plans() != null ? planned.plans() : new Served(null, planned.why(), Map.of());
    }

    /** {@code dataset}, a view, as {@code deployment}'s server makes it: its function as a query on the deployment,
     *  its request as the server reads it, its columns as the server holds them; each refusal by name. */
    private static Served made(ModelContext ctx, String deployment, DataProducts.Dataset dataset) {
        IngestDefinition ingest = ctx.findIngest(dataset.ingest()).orElseThrow();
        IngestDefinition.View view = new IngestDefinition.View(ingest, datasetOf(ctx, dataset));
        String where = "the view " + view.name();
        if (ingest.ingest().datasetGroup() != null) {
            throw new DialectCapability(where + " is in the dataset group " + ingest.ingest().datasetGroup()
                    + ": a server whose tables are made at its start has one namespace of tables");
        }
        String type = ctx.findConnection(live(find(ctx, deployment).deployment()).connection()).orElseThrow()
                .databaseType().toString();
        IngestPlanner.Answer answer = IngestPlanner.answer(ctx, view, deployment, type,
                "the view made again at the server's next start");
        com.legend.sql.SqlDdl.CreateTable table = HistoryPlanner.viewTable(view, answer.answered().columns(),
                answer.rows(), answer.milestoned(), Integer.MAX_VALUE, type);
        Map<String, com.legend.sql.SqlDdl.ColumnType> held = new LinkedHashMap<>();
        List<DeephavenLoad.Column> columns = new ArrayList<>();
        for (com.legend.sql.SqlDdl.Column c : table.columns()) {
            held.put(c.name(), c.type());
            String java = Deephaven.columnJavaType(c.type(), view.name() + "." + c.name());
            if (!answer.milestoned() || !IngestWords.MILESTONES.contains(c.name())) {
                columns.add(new DeephavenLoad.Column(c.name(), java));
            }
        }
        // the views it reads, by the names the server holds them under
        List<String> views = landed(ctx, deployment).views().stream().filter(v -> answer.reads().contains(
                new IngestDefinition.View(ctx.findIngest(v.ingest()).orElseThrow(), datasetOf(ctx, v)).table()))
                .map(DataProducts.Dataset::name).toList();
        return new Served(view(dataset.name(), answer.answered(), columns, views, answer.milestoned()
                ? new HostOperation.Milestones(IngestWords.LAKE_DIGEST, IngestWords.LAKE_IN_ID, IngestWords.LAKE_OUT_ID,
                        IngestWords.OPEN_BATCH_ID) : null), null, held);
    }

    private static Protocol.PIngestDataset datasetOf(ModelContext ctx, DataProducts.Dataset dataset) {
        return ctx.findIngest(dataset.ingest()).orElseThrow().ingest().datasets().stream()
                .filter(d -> d.name().equals(dataset.name())).findFirst().orElseThrow();
    }

    /** The plan for {@code deployment}'s live target, a Deephaven server, as data for the fixed loader: its tables, its
     *  materialized views and its data products' access points. Refused, with every reason, when the deployment does not
     *  validate, and by name when its live target is a tab's. */
    public static DeephavenLoad.Plan deephaven(ModelContext ctx, String deployment) {
        List<DeephavenLoad.Table> tables = landedTables(ctx, deployment);
        List<DeephavenLoad.View> views = views(ctx, deployment);
        List<DeephavenLoad.Unmade> unmade = new ArrayList<>();
        views.addAll(accessPoints(ctx, deployment, unmade));
        return DeephavenLoad.plan(deployment, tables, views, unmade);
    }

    /** The tables {@code deployment} lands on its server ({@link #deephaven}). */
    private static List<DeephavenLoad.Table> landedTables(ModelContext ctx, String deployment) {
        Protocol.PDeployment d = landable(ctx, deployment).deployment();
        Protocol.PDeploymentTarget live = live(d);
        if (targetOf(ctx.findConnection(live.connection()).orElseThrow()) != Target.DEEPHAVEN) {
            throw new IllegalArgumentException("the deployment " + deployment + "'s live target " + live.connection()
                    + " is a database lite runs a host's loads on (a tab's own DuckDB): it lands by its ingests' plans,"
                    + " each asked with this deployment (its keep), not by a Deephaven server's plan");
        }
        Map<String, Protocol.PKeepRule> keep = keepByScope(live);
        List<DeephavenLoad.Table> tables = new ArrayList<>();
        for (Deployed deployed : deployed(ctx, d)) {
            for (Landing t : deployed.landings(ctx)) {
                DeephavenLoad.Source source = t.topic() != null
                        ? new DeephavenLoad.Topic(t.topic(), kafka(ctx, d, t.store()).orElseThrow().bootstrapServers())
                        : new DeephavenLoad.File(fileUrl(files(ctx, d, t.store()).get(0), t));
                Protocol.PKeepRule rule = ruleOf(keep, t.table(), !t.key().isEmpty());
                DeephavenLoad.Keep k = switch (java.util.Objects.requireNonNull(rule)) {
                    case Protocol.PKeepRows r -> new DeephavenLoad.Rows(r.rows());
                    case Protocol.PKeepAll a -> new DeephavenLoad.All();
                    case Protocol.PKeepCurrent c -> new DeephavenLoad.Current(t.key(), new HostOperation.Milestones(
                            IngestWords.LAKE_DIGEST, IngestWords.LAKE_IN_ID, IngestWords.LAKE_OUT_ID,
                            IngestWords.OPEN_BATCH_ID), t.delete() == null ? null : new HostOperation.DeleteWhen(
                                    t.delete().deleteField(), t.delete().deleteValues()));
                    // the check refuses these on every live target
                    case Protocol.PKeepFor f -> throw new IllegalStateException("validated: " + f);
                    case Protocol.PKeepVersions v -> throw new IllegalStateException("validated: " + v);
                };
                tables.add(new DeephavenLoad.Table(t.table(), source, t.format(), t.columns().stream()
                        .map(c -> new DeephavenLoad.Column(c.name(), Deephaven.columnJavaType(c.type(), t.table() + "."
                                + c.name()))).toList(), k));
            }
        }
        return tables;
    }

    /** The access points of the data products {@code deployment} deploys that its server makes, each a view of the rows
     *  lite's own read of it gives there, for whoever reads the server without lite
     *  (docs/designs/2026-12-23-access-points-as-views.md); each it makes none of, with why, in {@code unmade}. */
    private static List<DeephavenLoad.View> accessPoints(ModelContext ctx, String deployment,
            List<DeephavenLoad.Unmade> unmade) {
        Protocol.PDeployment d = find(ctx, deployment).deployment();
        String type = ctx.findConnection(live(d).connection()).orElseThrow().databaseType().name();
        List<DeephavenLoad.View> made = new ArrayList<>();
        for (String name : new java.util.LinkedHashSet<>(d.deploys())) {
            com.legend.model.DataProductDefinition product = ctx.findDataProduct(name).orElse(null);
            if (product == null) {
                continue;
            }
            for (Protocol.PAccessPointGroup group : product.dataProduct().accessPointGroups()) {
                for (Protocol.PLakehouseAccessPoint point : group.accessPoints()) {
                    IngestPlanner.Planned<DeephavenLoad.View> planned = point.targetEnvironment() != null
                            && !point.targetEnvironment().equals(type)
                                    ? new IngestPlanner.Planned<>(null, "its target is " + point.targetEnvironment())
                                    : IngestPlanner.planned(() -> accessPoint(ctx, deployment, type, product, point));
                    if (planned.plans() != null) {
                        made.add(planned.plans());
                    } else {
                        unmade.add(new DeephavenLoad.Unmade(name + "." + point.id(), java.util.Objects.requireNonNull(
                                planned.why())));
                    }
                }
            }
        }
        return made;
    }

    /** {@code point} of {@code product} as {@code deployment}'s server makes it: named for its product and itself, since
     *  a server has one namespace of tables ({@code trades::Desk.positions} is {@code trades__Desk__positions}); each
     *  refusal by name. */
    private static DeephavenLoad.View accessPoint(ModelContext ctx, String deployment, String type,
            com.legend.model.DataProductDefinition product, Protocol.PLakehouseAccessPoint point) {
        if (!point.func().parameters().isEmpty()) {
            throw new DialectCapability("it takes parameters, and a table on a " + type + " server takes none: lite's own"
                    + " read of it gives them");
        }
        String name = product.qualifiedName();
        PlanMaker.Read planned = PlanMaker.read(com.legend.Compiler.queryResolved(ctx, com.legend.protocol.spec
                .DataProductAccessor.withItsOwnParameters(name, point.id(), List.of())), deployment, java.util.Set.of(),
                false);
        com.legend.sql.SqlQuery rows = planned.statement();
        if (rows == null || !(planned.plan().root() instanceof com.legend.executionplan.ExecutionPlan.TdsResult answered)) {
            throw new DialectCapability("it is not read by one statement on " + type);
        }
        List<DeephavenLoad.Column> columns = new ArrayList<>();
        for (int i = 0; i < answered.columns().size(); i++) {
            com.legend.executionplan.ExecutionPlan.Column c = answered.columns().get(i);
            columns.add(new DeephavenLoad.Column(c.name(), Deephaven.columnJavaType(c.store() != null ? c.store()
                    : HistoryPlanner.keptAs("the access point", c.name(), rows.outputs().get(i).type()),
                    point.id() + "." + c.name())));
        }
        java.util.Set<DataProducts.Dataset> read = DataProducts.whole(ctx, deployment, product, point).datasets();
        return view(name.replace("::", "__") + "__" + point.id(), answered, columns, landed(ctx, deployment).views().stream()
                .filter(read::contains).map(DataProducts.Dataset::name).toList(), null);
    }

    /** A view of a server's plan: {@code answered}'s request as the server reads it, published as {@code name}. */
    private static DeephavenLoad.View view(String name, com.legend.executionplan.ExecutionPlan.TdsResult answered,
            List<DeephavenLoad.Column> columns, List<String> reads,
            HostOperation.@com.legend.base.Nullable Milestones milestones) {
        com.legend.executionplan.ExecutionPlan.Request request = answered.sql().request();
        if (request == null || !request.reads().isEmpty()) {
            throw new IllegalStateException(name + "'s statement is no request of its own to a server");
        }
        return new DeephavenLoad.View(name, request.bytes(), request.exports().stream()
                .map(com.legend.executionplan.ExecutionPlan.Request.Export::at).toList(), columns, reads, milestones);
    }

    /** The views {@code deployment}'s server makes, each after the views it reads: those its plans do not refuse
     *  ({@link #served}; one refused is said by the list of tables and by a query that reads it). Two of one name are
     *  both here, for the plan's own check to refuse. */
    private static List<DeephavenLoad.View> views(ModelContext ctx, String deployment) {
        List<DeephavenLoad.View> waiting = new ArrayList<>();
        for (DataProducts.Dataset view : landed(ctx, deployment).views()) {
            DeephavenLoad.View made = served(ctx, deployment, view).view();
            if (made != null) {
                waiting.add(made);
            }
        }
        List<DeephavenLoad.View> ordered = new ArrayList<>();
        java.util.Set<String> placed = new java.util.HashSet<>();
        while (!waiting.isEmpty()) {
            // a view reads only views planned before it could be, so each round places one at least
            List<DeephavenLoad.View> next = waiting.stream().filter(v -> placed.containsAll(v.reads())).toList();
            if (next.isEmpty()) {
                throw new IllegalStateException("the views " + waiting.stream().map(DeephavenLoad.View::name).toList()
                        + " of " + deployment + " read each other, which the plan of each refuses");
            }
            ordered.addAll(next);
            next.forEach(v -> placed.add(v.name()));
            waiting.removeAll(next);
        }
        return ordered;
    }

    /**
     * How many rows {@code deployment}'s live target keeps of {@code ingest}'s dataset (docs/DEPLOYMENT_DESIGN_2026_11_14.md
     * §8, step 5: a tab's landing): its {@code LastRows(n)}, or null when it keeps every row ({@code all}) or a milestoned
     * dataset's current version a key. Refused, with every reason, when the deployment does not validate, and by name
     * when it does not land the dataset.
     */
    public static @com.legend.base.Nullable Long keptRows(ModelContext ctx, String deployment, IngestDefinition ingest,
            String dataset) {
        DeploymentDefinition dp = landable(ctx, deployment);
        // the ingest as the deployment holds it (the same record), and the dataset's landing there
        Landing landing = deployed(ctx, dp.deployment()).stream()
                .filter(d -> d.ingest().equals(ingest) && d.datasetNames(ctx).contains(dataset))
                .flatMap(d -> d.landings(ctx).stream()).filter(l -> l.table().equals(dataset)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("the deployment " + deployment + " lands no dataset "
                        + dataset + " of " + ingest.qualifiedName()));
        boolean milestoned = !landing.key().isEmpty();
        Protocol.PKeepRule rule = java.util.Objects.requireNonNull(ruleOf(keepByScope(live(dp.deployment())), dataset,
                milestoned));
        return rule instanceof Protocol.PKeepRows r ? r.rows() : null;
    }

    /** What a deployment lands, and every reason it cannot ({@link #validate}): the {@code datasets} it is delivered
     *  or reads from a source, and the materialized {@code views} of the ingests it deploys, which a refresh lands
     *  where its history is kept ({@link HistoryPlanner#refresh}). */
    record Landed(java.util.Set<DataProducts.Dataset> datasets, java.util.Set<DataProducts.Dataset> views,
            List<String> problems) {
    }

    /** What {@code deployment} lands. */
    static Landed landed(ModelContext ctx, String deployment) {
        return landed(ctx, deployment, DataProducts::whole);
    }

    /** What {@code deployment} lands as far as its data products' texts tell it ({@link DataProducts#said}): all of it is
     *  {@link #landed}, but for a problem, which may be of a function that nothing runs. */
    static Landed said(ModelContext ctx, String deployment) {
        return landed(ctx, deployment, DataProducts::said);
    }

    private static Landed landed(ModelContext ctx, String deployment, ReadBy reads) {
        java.util.Set<DataProducts.Dataset> datasets = new java.util.LinkedHashSet<>();
        java.util.Set<DataProducts.Dataset> views = new java.util.LinkedHashSet<>();
        for (Deployed d : deployed(ctx, find(ctx, deployment).deployment(), new ArrayList<>(), reads)) {
            d.datasetNames(ctx).forEach(n -> datasets.add(new DataProducts.Dataset(d.ingest().qualifiedName(), n)));
            d.viewNames(ctx).forEach(n -> views.add(new DataProducts.Dataset(d.ingest().qualifiedName(), n)));
        }
        return new Landed(datasets, views, validate(ctx, deployment, reads));
    }

    /**
     * A table a page opens on a deployment: an ingest's dataset, or a data product's access point.
     *
     * @param of          the ingest or the data product
     * @param name        the dataset's name, or the access point's id
     * @param accessPoint whether it is an access point
     * @param view        whether it is a materialized view, which a refresh lands and no file is loaded into
     * @param businessDates whether its rows say the days they hold for, so that a reader may ask it for one
     * @param on          the deployments a page reads it on: live, or, of one that keeps history alone, its history
     * @param why         why there is none; null where there is one
     */
    public record Table(String of, String name, boolean accessPoint, boolean view, boolean businessDates,
            List<String> on, @com.legend.base.Nullable String why) {
    }

    /** Every dataset and access point of the model, each with the deployments that hold it live: those that load every
     *  dataset it reads and, where the access point names the engine it is served on, whose live target is that engine --
     *  what a query is held to when it is planned ({@link CrossStoreGuard}, {@link DataProducts#served}). A deployment
     *  that keeps history alone holds them where its history is on a database a page opens one in, another team's access point
     *  too that is deployed there; any other is a server's to read. */
    public static List<Table> tables(ModelContext ctx) {
        com.legend.compiler.ModelBuilder model = ctx.index().orElseThrow(() -> new IllegalStateException("a model's"
                + " tables are listed from its index, and this context has none"));
        // each kind collected first: what a deployment loads expands mappings, which adds elements to the index
        Map<String, Landed> deployments = new LinkedHashMap<>();
        model.deployments().toList().forEach(d -> deployments.put(d.qualifiedName(), landed(ctx, d.qualifiedName())));
        List<Table> tables = new ArrayList<>();
        model.ingests().toList().forEach(i -> i.ingest().datasets().forEach(d -> tables.add(table(ctx,
                i.qualifiedName(), d.name(), false, i.keepsBusinessDates(d),
                new DataProducts.Read(java.util.Set.of(new DataProducts.Dataset(i.qualifiedName(), d.name())), List.of(),
                        java.util.Set.of(), null), null, null, deployments))));
        model.dataProducts().toList().forEach(p -> p.dataProduct().accessPointGroups().forEach(g -> g.accessPoints()
                .forEach(ap -> tables.add(table(ctx, p.qualifiedName(), ap.id(), true, false,
                        DataProducts.whole(ctx, null, p, ap), ap.targetEnvironment(), deployment ->
                                DataProducts.whole(ctx, deployment, p, ap), deployments)))));
        return tables;
    }

    /** {@code read}: what it reads, down to the last table; {@code deployed}: what a deployment that deploys its product lands
     *  for it, null for a dataset. */
    private static Table table(ModelContext ctx, String of, String name, boolean accessPoint, boolean businessDates,
            DataProducts.Read read, @com.legend.base.Nullable String target,
            java.util.function.@com.legend.base.Nullable Function<String, DataProducts.Read> deployed,
            Map<String, Landed> deployments) {
        List<String> on = new ArrayList<>();
        List<String> why = new ArrayList<>(read.unlanded().stream().map(u -> "it reads " + u).toList());
        if (why.isEmpty() && read.refused() != null) {
            why.add("no deployment runs its function: " + read.refused());
        }
        if (why.isEmpty()) {
            deployments.forEach((deployment, landed) -> {
                boolean opensHistory = openedHistory(ctx, deployment, Databases.OPENED_FROM_A_PAGE) != null;
                Protocol.PDeployment its = find(ctx, deployment).deployment();
                java.util.Set<DataProducts.Dataset> datasets = read.datasets();
                if (deployed != null && its.live() == null) {
                    if (its.deploys().contains(of)) {
                        datasets = deployed.apply(deployment).datasets();
                    } else if (deployerOf(ctx, of, deployment) == null) {
                        return;
                    } else {
                        // another team's is read as it is deployed: this deployment lands nothing for it
                        datasets = java.util.Set.of();
                    }
                }
                // a view is held live where its deployment's live target lands views, and in any history it is refreshed in
                if (!datasets.stream().allMatch(d -> landed.datasets().contains(d) || landed.views().contains(d)
                        && (opensHistory || landsViewsLive(ctx, deployment)))) {
                    return;
                }
                if (!landed.problems().isEmpty()) {
                    why.add("the deployment " + deployment + " cannot be landed: " + String.join("; ",
                            landed.problems()));
                    return;
                }
                if (!opensHistory && its.live() == null) {
                    why.add("the deployment " + deployment + " keeps its history alone, with no live tables to open");
                    return;
                }
                String engine = com.legend.Compiler.executesOn(ctx, deployment).type().name();
                if (target != null && !target.equals(engine)) {
                    why.add("it is served on " + target + ", and the deployment " + deployment + " runs on " + engine);
                    return;
                }
                // a view the live target cannot land opens nowhere there, nor does what reads it: its plans say why
                for (DataProducts.Dataset d : datasets) {
                    String unlanded = !opensHistory && landed.views().contains(d) ? unlandedView(ctx, deployment, d)
                            : null;
                    if (unlanded != null) {
                        why.add("the deployment " + deployment + "'s live target cannot land " + (accessPoint
                                ? "the materialized view " + d + ", which it reads" : "it") + ": " + unlanded);
                        return;
                    }
                }
                on.add(deployment);
            });
        }
        if (on.isEmpty() && why.isEmpty()) {
            why.add("no deployment loads " + (accessPoint ? "all it reads: " + String.join(", ", read.datasets().stream()
                    .map(DataProducts.Dataset::toString).toList()) : "it"));
        }
        boolean view = !accessPoint && read.datasets().stream().allMatch(d -> deployments.values().stream()
                .anyMatch(landed -> landed.views().contains(d)));
        return new Table(of, name, accessPoint, view, businessDates, on, on.isEmpty() ? String.join("; ", why) : null);
    }

    /** The connection a page reads {@code deployment}'s tables on from its history: it has no live target, and its
     *  history is on one of {@code databases}. Null where it reads none so. */
    private static @com.legend.base.Nullable ConnectionDefinition openedHistory(ModelContext ctx, String deployment,
            java.util.Set<ConnectionDefinition.DatabaseType> databases) {
        Protocol.PDeployment d = find(ctx, deployment).deployment();
        Protocol.PDeploymentTarget history = d.history();
        return d.live() != null || history == null ? null : ctx.findConnection(history.connection())
                .filter(c -> databases.contains(c.databaseType())).orElse(null);
    }

    /** Each deployment whose history a page keeps in a database of its own, with the database that history is in: two of one database share it,
     *  as they do on a server ({@link #sameDatabase}). */
    public static Map<String, String> histories(ModelContext ctx) {
        Map<String, String> out = new LinkedHashMap<>();
        for (DeploymentDefinition d : ctx.deployments().toList()) {
            ConnectionDefinition on = openedHistory(ctx, d.qualifiedName(), Databases.IN_A_PAGE);
            if (on != null) {
                out.put(d.qualifiedName(), on.specification().databaseIdentity().toString());
            }
        }
        return out;
    }

    /**
     * A table a runtime's server must hold when the runtime connects (docs/DEPLOYMENT_DESIGN_2026_11_14.md §9, step 3):
     * the server's connection, the deployment that lands the table there, the store of the runtime's that offers it,
     * and the table. Its {@link #query} reads it whole, so its plan checks each declared column against the server's
     * (DH16).
     */
    public record Held(String connection, String deployment, String store, String table) {
        /** The query that reads the table whole: {@code |#>{store.table}#}, the table's name an identifier (a server's
         *  plan admits no other: {@link DeephavenLoad#plan}). */
        public String query() {
            return "|#>{" + store + "." + table + "}#";
        }
    }

    /**
     * What {@code runtime}'s servers must hold when it connects (a runtime, or a deployment queries run on: its own
     * tables, each read by the ingest that makes it): for each connection it binds that is a server whose
     * tables are made at its start (Deephaven's), every table a deployment whose live target is that connection lands
     * there, each read through a store the runtime binds to such a server that offers it. A server's tables are the
     * deployment's, not the runtime's: no runtime knows what is on a server, so its host reads each before the desk
     * opens and refuses the desk naming every one missing or held otherwise. A table no store of the runtime's offers is
     * no table it reads, and is not asked for; a table the runtime reads that no deployment lands is refused where a
     * query reads it (DH16), naming it. Every deployment whose live target is such a server is planned, whether or not
     * the runtime reads its tables, so one that cannot be landed refuses the check with its every reason: the server
     * holds every such deployment's tables, and what it holds is not known while one of them has no plan.
     */
    public static List<Held> onConnect(ModelContext ctx, String runtime) {
        if (ctx.findDeployment(runtime).isPresent()) {
            DeploymentDefinition dp = landable(ctx, runtime);
            Protocol.PDeploymentTarget live = dp.deployment().live();
            return live == null || targetOf(ctx.findConnection(live.connection()).orElseThrow()) != Target.DEEPHAVEN
                    ? List.of()
                    : held(ctx, dp, deployed(ctx, dp.deployment()).stream()
                            .map(d -> d.ingest().qualifiedName()).toList());
        }
        com.legend.model.RuntimeDefinition rt = ctx.findRuntime(runtime).orElseThrow(() -> new IllegalArgumentException(
                "the model declares no Runtime " + runtime));
        // the runtime's stores bound to a server whose tables are made at its start, and those servers' connections
        List<String> stores = new ArrayList<>();
        java.util.Set<String> servers = new java.util.LinkedHashSet<>();
        rt.connectionBindings().forEach((store, connections) -> {
            for (String c : connections) {
                // the compiler refuses a binding to a connection the model does not hold (ModelIntegrity); one it holds
                // that is no database's (a model connection) is no server
                Optional<ConnectionDefinition> conn = ctx.findConnection(c);
                if (conn.isPresent() && targetOf(conn.get()) == Target.DEEPHAVEN) {
                    servers.add(c);
                    if (!stores.contains(store)) {
                        stores.add(store);
                    }
                }
            }
        });
        List<Held> held = new ArrayList<>();
        for (DeploymentDefinition dp : ctx.deployments().toList()) {
            Protocol.PDeploymentTarget live = dp.deployment().live();
            if (live == null || !servers.contains(live.connection())) {
                continue;
            }
            held.addAll(held(ctx, dp, stores));
        }
        return held;
    }

    /** The tables {@code dp} lands on its server, each read through the first of {@code stores} that offers it. Its
     *  materialized views are not among them: one not made, or not made yet, refuses the queries that read it alone. */
    private static List<Held> held(ModelContext ctx, DeploymentDefinition dp, List<String> stores) {
        String server = live(dp.deployment()).connection();
        List<Held> held = new ArrayList<>();
        for (DeephavenLoad.Table t : DeephavenLoad.plan(dp.qualifiedName(), landedTables(ctx, dp.qualifiedName()),
                List.of(), List.of()).tables()) {
            stores.stream().filter(s -> ctx.findTableDefinition(s, t.name()).isPresent()).findFirst()
                    .ifPresent(s -> held.add(new Held(server, dp.qualifiedName(), s, t.name())));
        }
        return held;
    }

    private static DeploymentDefinition find(ModelContext ctx, String deployment) {
        return ctx.findDeployment(deployment).orElseThrow(() -> new IllegalArgumentException("the model declares no"
                + " Deployment " + deployment));
    }

    /** The connection {@code deployment} keeps its history on. Refused by name when it keeps none and, with every
     *  reason, when the deployment does not validate (on {@code ctx} read as its history alone, when that target does not);
     *  but not for a load there being undone by nothing, which is asked of whoever asks for one ({@link
     *  DeploymentCommand#plan}). */
    static ConnectionDefinition history(ModelContext ctx, String deployment) {
        Protocol.PDeploymentTarget history = find(ctx, deployment).deployment().history();
        if (history == null) {
            throw new IllegalArgumentException("the deployment " + deployment + " has no history target (history: ...):"
                    + " a load's batches are kept on one");
        }
        landable(deployment, new Check(ctx, find(ctx, deployment), DataProducts::whole).run());
        return ctx.findConnection(history.connection()).orElseThrow();
    }

    /** {@code d}'s live target; a deployment that has none refused by name. */
    private static Protocol.PDeploymentTarget live(Protocol.PDeployment d) {
        if (d.live() == null) {
            throw new IllegalArgumentException("the deployment " + d.qualifiedName() + " has no live target (live: ...)");
        }
        return d.live();
    }

    /** {@code deployment}, refused with its every reason when it cannot be landed. */
    static DeploymentDefinition landable(ModelContext ctx, String deployment) {
        landable(deployment, validate(ctx, deployment));
        return find(ctx, deployment);
    }

    private static void landable(String deployment, List<String> problems) {
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException("the deployment " + deployment + " cannot be landed: "
                    + String.join("; ", problems));
        }
    }

    /** One dataset a deployment lands: its table, the store its source binds ({@code store}: a topic store, or the
     *  ingest its files are delivered to), its topic (null: a delivered file), its format, columns, the key its
     *  milestoned versions are kept by (empty: appended), and its delete indicator. */
    private record Landing(String table, String store, @com.legend.base.Nullable String topic, String format,
            List<IngestTopics.Column> columns, List<String> key,
            @com.legend.base.Nullable Protocol.PIngestDeleteIndicator delete) {
        /** Where its rows come from, said in a problem. */
        String from() {
            return topic != null ? "reads the topic " + topic + " of " + store : "is delivered to " + store + " as files";
        }
    }

    /** A delivered file's URL: its source's drop location, then the dataset and the format's extension
     *  ({@code file:///var/desk/positions/POSITION.csv}). */
    private static String fileUrl(ConnectionSpecification.Files drop, Landing t) {
        String at = drop.location();
        return at + (at.endsWith("/") ? "" : "/") + t.table() + "." + t.format().toLowerCase(java.util.Locale.ROOT);
    }

    /** An ingest a deployment lands, and which of its datasets: all of them ({@code datasets} null) when it is deployed
     *  itself, those a deployed data product reads otherwise. */
    private record Deployed(IngestDefinition ingest, java.util.@com.legend.base.Nullable Set<String> datasets) {
        /** Its datasets, those it lands: each a topic's records or a delivered file. */
        List<Landing> landings(ModelContext ctx) {
            List<Landing> out = new ArrayList<>();
            for (IngestTopics.Topic t : IngestTopics.ofIngest(ctx, ingest)) {
                out.add(new Landing(t.table(), t.store(), t.topic(), t.format(), t.columns(), t.key(), t.delete()));
            }
            for (IngestTopics.DeliveredFile f : IngestTopics.filesOf(ctx, ingest)) {
                out.add(new Landing(f.table(), f.store(), null, f.format(), f.columns(), f.key(), f.delete()));
            }
            return out.stream().filter(t -> datasets == null || datasets.contains(t.table())).toList();
        }

        /** Its datasets that are delivered or read from a source. A materialized view is none: a deployment's own
         *  command lands one, from the datasets it reads. */
        List<String> datasetNames(ModelContext ctx) {
            return ingest.ingest().datasets().stream().filter(d -> !ctx.isView(d)).map(Protocol.PIngestDataset::name)
                    .filter(n -> datasets == null || datasets.contains(n)).toList();
        }

        /** Its materialized views. */
        List<String> viewNames(ModelContext ctx) {
            return ingest.ingest().datasets().stream().filter(ctx::isView).map(Protocol.PIngestDataset::name)
                    .filter(n -> datasets == null || datasets.contains(n)).toList();
        }
    }

    /** How what a data product reads is told: {@link DataProducts#whole}, or {@link DataProducts#said}. */
    private interface ReadBy {
        DataProducts.Read of(ModelContext ctx, String deployment, com.legend.model.DataProductDefinition product);
    }

    private static List<Deployed> deployed(ModelContext ctx, Protocol.PDeployment d) {
        return deployed(ctx, d, new ArrayList<>(), DataProducts::whole);
    }

    /** What {@code d} deploys, as ingests: each ingest it names, and the datasets each data product it names reads
     *  (DataProducts), in its order, an ingest named twice once; a name that is neither, and a table a product reads
     *  that no ingest makes, added to {@code problems}. */
    private static List<Deployed> deployed(ModelContext ctx, Protocol.PDeployment d, List<String> problems,
            ReadBy reads) {
        Map<String, Deployed> out = new LinkedHashMap<>();
        String where = "the deployment " + d.qualifiedName();
        for (String name : d.deploys()) {
            Optional<IngestDefinition> ingest = ctx.findIngest(name);
            Optional<com.legend.model.DataProductDefinition> product = ctx.findDataProduct(name);
            if (ingest.isPresent()) {
                out.put(name, new Deployed(ingest.get(), null));
            } else if (product.isPresent()) {
                DataProducts.Read read = reads.of(ctx, d.qualifiedName(), product.get());
                read.unlanded().forEach(u -> problems.add(where + "'s data product " + name + " reads " + u));
                for (DataProducts.Dataset dataset : read.datasets()) {
                    java.util.Set<String> some = out.computeIfAbsent(dataset.ingest(), i -> new Deployed(
                            ctx.findIngest(i).orElseThrow(), new java.util.LinkedHashSet<>())).datasets();
                    if (some != null) {
                        some.add(dataset.name());
                    }
                }
            } else {
                problems.add(where + " deploys " + name + ", which is no Ingest or DataProduct the model declares");
            }
        }
        return new ArrayList<>(out.values());
    }

    /** A target's {@code keep}, by scope: a dataset's name, or {@code appended} / {@code milestoned}. */
    private static Map<String, Protocol.PKeepRule> keepByScope(Protocol.PDeploymentTarget t) {
        Map<String, Protocol.PKeepRule> m = new LinkedHashMap<>();
        for (Protocol.PKeep k : t.keep()) {
            m.put(k.scope(), k.rule());
        }
        return m;
    }

    private static final String APPENDED = "appended";
    private static final String MILESTONED = "milestoned";

    /** What a dataset keeps: its own rule, else its write mode's; null when neither is written. */
    private static Protocol.@com.legend.base.Nullable PKeepRule ruleOf(Map<String, Protocol.PKeepRule> keep,
            String dataset, boolean milestoned) {
        Protocol.PKeepRule own = keep.get(dataset);
        return own != null ? own : keep.get(milestoned ? MILESTONED : APPENDED);
    }

    /** What a live target is: a server whose tables are made at its start (Deephaven's), or a database lite runs a
     *  host's loads on (a tab's own DuckDB). */
    private enum Target { DEEPHAVEN, TAB }

    /** Whether {@code deployment} has a live target to land its ingests' materialized views on: a database lite runs
     *  a host's loads on, each view's rows put in again after what it reads changes, or a server whose tables are
     *  made at its start, which makes each view after them. */
    static boolean landsViewsLive(ModelContext ctx, String deployment) {
        Protocol.PDeploymentTarget live = ctx.findDeployment(deployment).orElseThrow().deployment().live();
        return live != null && ctx.findConnection(live.connection()).map(c -> targetOf(c) != null).orElse(false);
    }

    /** {@code c}'s kind of live target, by its dialect: a server whose tables are made at its start from a deployment's
     *  plan (Deephaven's, a host executes its plans), or a database the platform runs plans on, where lite runs a host's
     *  loads; null for any other. */
    private static @com.legend.base.Nullable Target targetOf(ConnectionDefinition c) {
        ConnectionDefinition.DatabaseType type = c.databaseType();
        boolean platform = com.legend.database.Databases.implemented().contains(type);
        if ((platform || com.legend.database.Databases.hostExecuted().contains(type))
                && com.legend.database.Databases.dialect(type).tablesMadeAtStartup()) {
            return Target.DEEPHAVEN;
        }
        return platform ? Target.TAB : null;
    }

    /** Whether the table lite makes of an appended dataset on {@code connection}'s database keeps the dataset's key: a
     *  database lite runs a host's loads on makes it with that key, so a key that comes again is refused there. A
     *  server whose tables its loader makes appends each row as it comes, and a history target keeps the table with no
     *  key, since a later batch may bring one again: so does any connection to a history target's database, whoever
     *  reads it. A connection the model does not declare keeps none. */
    static boolean keepsAnAppendedKey(ModelContext ctx, String connection) {
        return ctx.findConnection(connection).map(c -> targetOf(c) == Target.TAB).orElse(false)
                && !historyTarget(ctx, connection);
    }

    /** Whether {@code connection} is on a history target, which keeps every row a batch brings: the connection a
     *  deployment names as its own, or another to the same database. */
    static boolean historyTarget(ModelContext ctx, String connection) {
        return ctx.deployments().anyMatch(d -> d.deployment().history() != null
                && sameDatabase(ctx, connection, d.deployment().history().connection()));
    }

    /** The deployment that deploys {@code product} where {@code deployment} keeps its history; null where none does. */
    static @com.legend.base.Nullable String deployerOf(ModelContext ctx, String product, String deployment) {
        String on = java.util.Objects.requireNonNull(find(ctx, deployment).deployment().history()).connection();
        return ctx.deployments().map(DeploymentDefinition::deployment).filter(d -> d.deploys().contains(product)
                && d.history() != null && sameDatabase(ctx, on, d.history().connection()))
                .map(Protocol.PDeployment::qualifiedName).findFirst().orElse(null);
    }

    /** Where a query given no place runs that reads {@code products}: the deployment of the first of them, on whose database
     *  the others are too; null where it reads none, or the model deploys no data product. Refused by name where none
     *  deploys one of them, where no one database holds them all, and where several do: which one is the caller's to say. */
    static @com.legend.base.Nullable String placeOf(ModelContext ctx,
            java.util.function.Supplier<java.util.SequencedSet<String>> products) {
        List<Protocol.PDeployment> all = ctx.deployments().map(DeploymentDefinition::deployment)
                .filter(d -> d.queried() != null).toList();
        if (all.stream().flatMap(d -> d.deploys().stream()).noneMatch(n -> ctx.findDataProduct(n).isPresent())) {
            return null;
        }
        java.util.SequencedSet<String> read = products.get();
        if (read.isEmpty()) {
            return null;
        }
        List<Protocol.PDeployment> places = all;
        for (String product : read) {
            List<Protocol.PDeployment> its = all.stream().filter(d -> d.deploys().contains(product)).toList();
            if (its.isEmpty()) {
                throw new com.legend.error.MappingResolutionException("no deployment of the model deploys the data product "
                        + product + ", so which one a query on it runs on is the caller's to say");
            }
            places = (places == all ? its : places).stream().filter(d -> its.stream().anyMatch(o -> onOneDatabase(ctx, d, o)))
                    .toList();
        }
        if (places.isEmpty()) {
            throw new com.legend.error.MappingResolutionException("the data products " + read
                    + ", which the query reads, are deployed in no one database");
        }
        Protocol.PDeployment first = places.get(0);
        if (!places.stream().allMatch(d -> onOneDatabase(ctx, first, d))) {
            throw new com.legend.error.MappingResolutionException((read.size() == 1 ? "the data product " + read.getFirst()
                    + ", which the query reads, is" : "the data products " + read + ", which the query reads, are")
                    + " deployed in more than one database, by " + String.join(", ", places.stream()
                            .map(Protocol.PDeployment::qualifiedName).toList()) + ": which one it runs on is the caller's to"
                    + " say");
        }
        return first.qualifiedName();
    }

    private static boolean onOneDatabase(ModelContext ctx, Protocol.PDeployment one, Protocol.PDeployment other) {
        return sameDatabase(ctx, java.util.Objects.requireNonNull(one.queried()).connection(),
                java.util.Objects.requireNonNull(other.queried()).connection());
    }

    /** Whether two connections name one database: one connection, or two of one type whose specifications name the same
     *  one ({@code ConnectionSpecification.databaseIdentity}), a database that outlasts the program that opens it (two
     *  in a program's memory are two databases). */
    private static boolean sameDatabase(ModelContext ctx, String one, String other) {
        if (one.equals(other)) {
            return true;
        }
        ConnectionDefinition a = ctx.findConnection(one).orElse(null);
        ConnectionDefinition b = ctx.findConnection(other).orElse(null);
        return a != null && b != null && a.databaseType() == b.databaseType()
                && a.specification().databaseIdentity().equals(b.specification().databaseIdentity())
                && !Check.inMemory(ConnectionPlans.of(a).specification(), a.databaseType());
    }

    /** The one Kafka connection {@code d}'s sources bind {@code store} to, if there is exactly one. */
    private static Optional<ConnectionSpecification.Kafka> kafka(ModelContext ctx, Protocol.PDeployment d, String store) {
        List<ConnectionSpecification.Kafka> found = kafkas(ctx, d, store);
        return found.size() == 1 ? Optional.of(found.get(0)) : Optional.empty();
    }

    /** The Kafka connections {@code d}'s sources bind {@code store} to: its topics' brokers. */
    private static List<ConnectionSpecification.Kafka> kafkas(ModelContext ctx, Protocol.PDeployment d, String store) {
        List<ConnectionSpecification.Kafka> found = new ArrayList<>();
        for (Protocol.PDeploymentSource s : d.sources()) {
            if (s.stores().contains(store)) {
                ctx.findConnection(s.connection()).ifPresent(c -> {
                    if (c.specification() instanceof ConnectionSpecification.Kafka k) {
                        found.add(k);
                    }
                });
            }
        }
        return found;
    }

    /** The Files connections {@code d}'s sources bind {@code store} to: its drop locations. */
    private static List<ConnectionSpecification.Files> files(ModelContext ctx, Protocol.PDeployment d, String store) {
        List<ConnectionSpecification.Files> found = new ArrayList<>();
        for (Protocol.PDeploymentSource s : d.sources()) {
            if (s.stores().contains(store)) {
                ctx.findConnection(s.connection()).ifPresent(c -> {
                    if (c.specification() instanceof ConnectionSpecification.Files f) {
                        found.add(f);
                    }
                });
            }
        }
        return found;
    }

    /** How many Simulated connections {@code d}'s sources bind {@code store} to. */
    private static int simulated(ModelContext ctx, Protocol.PDeployment d, String store) {
        int found = 0;
        for (Protocol.PDeploymentSource s : d.sources()) {
            if (s.stores().contains(store) && ctx.findConnection(s.connection())
                    .filter(c -> c.specification() instanceof ConnectionSpecification.Simulated).isPresent()) {
                found++;
            }
        }
        return found;
    }

    /** One deployment's checks, their problems gathered. */
    private static final class Check {
        private final ModelContext ctx;
        private final Protocol.PDeployment d;
        private final String name;
        private final String where;
        private final ReadBy reads;
        private final List<String> problems = new ArrayList<>();

        Check(ModelContext ctx, DeploymentDefinition dp, ReadBy reads) {
            this.reads = reads;
            this.ctx = ctx;
            this.d = dp.deployment();
            this.name = dp.qualifiedName();
            this.where = "the deployment " + name;
        }

        /** Every problem of the deployment; those of its history target alone where it is read as keeping nothing else ({@link
         *  ModelContext#onHistoryOf}): the rest is asked of the deployment itself, not of each statement planned there. */
        List<String> run() {
            Protocol.PDeploymentTarget history = d.history();
            if (history != null && ctx.isOnHistoryOf(name)) {
                historyTarget(history);
                return problems;
            }
            List<Deployed> ingests = deployed(ctx, d, problems, reads);
            sources();
            Protocol.PDeploymentTarget live = d.live();
            if (live == null && history == null) {
                problems.add(where + " names no target (live: or history:)");
            }
            if (live != null) {
                Target target = liveTarget(live);
                if (target != null) {
                    for (Deployed ingest : ingests) {
                        landed(ingest, live, target);
                    }
                    scopes(live, ingests);
                }
            }
            if (history != null) {
                ConnectionDefinition connection = historyTarget(history);
                if (connection != null) {
                    history(history, connection, ingests);
                }
            }
            return problems;
        }

        /** Each source a connection, each store it feeds a Database or an Ingest. */
        private void sources() {
            for (Protocol.PDeploymentSource s : d.sources()) {
                Optional<ConnectionDefinition> source = ctx.findConnection(s.connection());
                if (source.isEmpty()) {
                    problems.add(where + "'s source " + s.connection() + " is no connection the model declares");
                } else {
                    paired(source.get(), "source");
                }
                for (String store : s.stores()) {
                    if (ctx.findDatabase(store).isEmpty() && ctx.findIngest(store).isEmpty()) {
                        problems.add(where + "'s source " + s.connection() + " feeds " + store
                                + ", which is no Database or Ingest the model declares");
                    }
                }
            }
        }

        /** A connection's type and its specification together, as a runtime's are read ({@code database.Databases}): a
         *  deployment reads a source by its specification and a target by its type, so one written with the other's is
         *  a problem named here. */
        private boolean paired(ConnectionDefinition c, String as) {
            try {
                com.legend.database.Databases.requireItsSpecification(c);
                return true;
            } catch (com.legend.error.ModelException e) {
                problems.add(where + "'s " + as + ": " + e.getMessage());
                return false;
            }
        }

        /** What the live target is -- a Deephaven server, or a tab's own DuckDB -- a problem named when it is anything
         *  else, or no query runs on it (null). */
        private @com.legend.base.Nullable Target liveTarget(Protocol.PDeploymentTarget live) {
            Optional<ConnectionDefinition> c = ctx.findConnection(live.connection());
            if (c.isEmpty()) {
                problems.add(where + "'s live target " + live.connection() + " is no connection the model declares");
                return null;
            }
            if (!paired(c.get(), "live target")) {
                return null;
            }
            if (live.format() != null) {
                problems.add(where + "'s live target " + live.connection() + " says as " + live.format().word() + ": a live"
                        + " target keeps what is asked now in tables of its own, and a history target alone keeps them so");
                return null;
            }
            Target target = targetOf(c.get());
            if (target == null) {
                problems.add(where + "'s live target " + live.connection() + " is a " + c.get().databaseType()
                        + " connection: a live target is a Deephaven server (its plan for lite's loader) or a database"
                        + " lite runs a host's loads on, as a tab's own DuckDB (its ingests' plans)");
                return null;
            }
            return queried("live target") ? target : null;
        }

        /** Whether a query runs on the target a query on the deployment is sent to ({@code as}); where none does, its
         *  tables would be read by nothing, a problem named. */
        private boolean queried(String as) {
            try {
                com.legend.Compiler.executesOn(ctx, name);
                return true;
            } catch (com.legend.error.LegendCompileException | com.legend.error.NotImplementedException e) {
                problems.add(where + "'s " + as + ": " + e.getMessage());
                return false;
            }
        }

        /** What the history target is: a database lite lands batches on, whose tables outlast the program that lands
         *  them; null, a problem named, when it is none. */
        private @com.legend.base.Nullable ConnectionDefinition historyTarget(Protocol.PDeploymentTarget history) {
            String target = "history target " + history.connection();
            Optional<ConnectionDefinition> c = ctx.findConnection(history.connection());
            if (c.isEmpty()) {
                problems.add(where + "'s " + target + " is no connection the model declares");
                return null;
            }
            if (!paired(c.get(), "history target")) {
                return null;
            }
            if (!HistoryPlanner.landsOn(c.get().databaseType())) {
                problems.add(where + "'s " + target + " is a " + c.get().databaseType() + " connection, on which lite"
                        + " keeps no history yet");
                return null;
            }
            if (history.format() != null && !keepsSo(history, target + " says as " + history.format().word(),
                    c.get().databaseType())) {
                return null;
            }
            if (inMemory(ConnectionPlans.of(c.get()).specification(), c.get().databaseType())) {
                problems.add(where + "'s " + target + " is a database in the memory of the program that opens it, gone"
                        + " when it ends: name the file it is kept in (path: '...')");
                return null;
            }
            return d.live() != null || queried("history target") ? c.get() : null;
        }

        /** Whether lite keeps the tables of {@code history}, a {@code type} database, in the format and the catalog it says:
         *  Snowflake in its own, DuckDB in one that takes several tables in one commit, as a load of it changes its
         *  tables, its record and its lock together. Where it does not, a problem named. */
        private boolean keepsSo(Protocol.PDeploymentTarget history, String says, ConnectionDefinition.DatabaseType type) {
            com.legend.sql.dialect.SqlDialect dialect = com.legend.database.Databases.dialect(type);
            Protocol.PTableCatalog in = history.catalog();
            String its = where + "'s " + says + (in == null ? "" : "(catalog=" + in.connection() + ")") + ", and is a " + type
                    + " connection";
            if (in == null) {
                if (dialect.icebergLanding() != null) {
                    return true;
                }
                problems.add(its + (dialect.landingInACatalog() != null ? ", whose Iceberg tables are in a catalog it names (as"
                        + " Iceberg(catalog=a::Lake, namespace='desk'))" : "") + ": with no catalog named, "
                        + "lite keeps Iceberg tables on Snowflake alone so far");
                return false;
            }
            if (dialect.landingInACatalog() == null) {
                problems.add(its + ": " + (dialect.icebergLanding() != null ? "it keeps Iceberg tables in its own catalog (as"
                        + " Iceberg, with no catalog named)" : "lite keeps no tables of it in a catalog"));
                return false;
            }
            String named = where + "'s catalog " + in.connection();
            Optional<ConnectionDefinition> c = ctx.findConnection(in.connection());
            if (c.isEmpty()) {
                problems.add(named + " is no connection the model declares");
                return false;
            }
            if (!paired(c.get(), "catalog")) {
                return false;
            }
            if (!(c.get().specification() instanceof com.legend.model.ConnectionSpecification.Iceberg lake)) {
                problems.add(named + " is a " + c.get().databaseType() + " connection"
                        + (com.legend.database.Databases.answersQueries(c.get().databaseType())
                                && com.legend.database.Databases.dialect(c.get().databaseType()).icebergLanding() != null
                        ? ": its catalog takes one table in a commit from a program outside it, and a load lands all of its"
                                + " tables in one, so " + type + " loads nothing there (it loads its own: history: "
                                + in.connection() + " as Iceberg)"
                        : ", and no catalog of tables (type: Iceberg)"));
                return false;
            }
            String wrong = ConnectionPlans.noCatalog(lake, c.get().authentication(), in.namespace());
            if (wrong != null) {
                problems.add(named + " " + wrong);
                return false;
            }
            return true;
        }

        /** Whether {@code on} is a database in the memory of the program that opens it: one that names no file, or a
         *  path that its database reads as none. */
        private static boolean inMemory(com.legend.executionplan.ConnectionSpecification on,
                ConnectionDefinition.DatabaseType type) {
            String path = com.legend.database.Databases.dialect(type).inMemoryPath();
            return com.legend.executionplan.ConnectionSpecification.madeInProcess(on)
                    || on instanceof com.legend.executionplan.ConnectionSpecification.LocalFile file
                    && (file.path().strip().isEmpty() || path != null && file.path().startsWith(path));
        }

        /** What the history target, {@code connection}'s database, keeps: every row and every version, each dataset one it
         *  lands, in a table of its own. */
        private void history(Protocol.PDeploymentTarget history, ConnectionDefinition connection, List<Deployed> ingests) {
            ConnectionDefinition.DatabaseType type = connection.databaseType();
            for (Protocol.PKeep k : history.keep()) {
                if (!(k.scope().equals(APPENDED) && k.rule() instanceof Protocol.PKeepAll)
                        && !(k.scope().equals(MILESTONED) && k.rule() instanceof Protocol.PKeepVersions)) {
                    problems.add(where + "'s history target keeps " + k.scope() + " by a rule of its own: a history"
                            + " target keeps every row and every version (keep [ appended: all, milestoned: versions ],"
                            + " or nothing written)");
                }
            }
            Map<String, String> tables = new LinkedHashMap<>();
            com.legend.sql.dialect.BatchLanding on = HistoryPlanner.landing(ctx, history);
            for (Deployed deployed : ingests) {
                IngestDefinition ingest = deployed.ingest();
                try {
                    WrittenTimes.check(ctx, ingest, com.legend.database.Databases.dialect(type).timestampColumnDigits());
                    WrittenLayout.check(ingest, type);
                } catch (IllegalArgumentException e) {
                    problems.add(where + "'s ingest " + ingest.qualifiedName() + ": " + e.getMessage());
                }
                for (Protocol.PIngestDataset dataset : ingest.ingest().datasets()) {
                    // a view's table is kept as a dataset's is, and told from every other as one is
                    boolean view = deployed.viewNames(ctx).contains(dataset.name());
                    if (!view && !deployed.datasetNames(ctx).contains(dataset.name())) {
                        continue;
                    }
                    String of = ingest.qualifiedName() + "." + dataset.name();
                    String unkept = view ? HistoryPlanner.unkeptView(ingest, dataset, on, type)
                            : HistoryPlanner.unkept(ingest, dataset, on, type);
                    if (unkept != null) {
                        problems.add(where + (view ? "'s materialized view " : "'s dataset ") + of + " " + unkept);
                    }
                    String other = tables.putIfAbsent(HistoryPlanner.tableOf(ingest, dataset, on, connection), of);
                    if (other != null) {
                        problems.add(where + " keeps the datasets " + other + " and " + of + " in one table: put one in a"
                                + " dataset group of its own (datasetGroup=...)");
                    }
                }
            }
        }

        /** An ingest's datasets on the live target: arriving on topics or delivered as files, each one's store bound to
         *  where its rows come from -- on a tab, the one world simulated in it (a Simulated connection: a browser tab
         *  opens no Kafka connection); on a Deephaven server, a topic's one Kafka connection, or a delivered ingest's one
         *  drop location (a Files connection) -- each dataset kept by a rule that fits its write mode. */
        private void landed(Deployed deployed, Protocol.PDeploymentTarget live, Target target) {
            IngestDefinition ingest = deployed.ingest();
            String of = where + "'s ingest " + ingest.qualifiedName();
            for (Protocol.PIngestDataset d : ingest.ingest().datasets()) {
                if (deployed.datasetNames(ctx).contains(d.name()) && HistoryPlanner.cleaned(d)) {
                    problems.add(where + "'s dataset " + ingest.qualifiedName() + "." + d.name() + " has its deliveries cleaned"
                            + " (preprocessors=[ ... ]), which a live target does not do yet");
                }
            }
            // a view's rows are its function's, on either kind of live target: what it declares is held to that here
            for (Protocol.PIngestDataset view : ingest.ingest().datasets().stream().filter(ctx::isView).toList()) {
                String unlanded = target == Target.TAB ? IngestPlanner.unlanded(ingest, view, view.primaryKey())
                        : view.ingestPartitionColumns().isEmpty() ? null : "is partitioned by "
                                + view.ingestPartitionColumns() + " (ingestPartitionColumns), and a Deephaven server's"
                                + " loader lands nothing by partition";
                if (unlanded != null) {
                    problems.add(of + "'s materialized view " + view.name() + " " + unlanded);
                }
                if (HistoryPlanner.cleaned(view)) {
                    problems.add(of + "'s materialized view " + view.name() + " has its rows cleaned"
                            + " (preprocessors=[ ... ]), which a live target does not do: a view's rows are what its"
                            + " function gives");
                }
            }
            if (ingest.ingest().datasets().stream().allMatch(ctx::isView)) {
                return;
            }
            if (!IngestTopics.readsTopics(ingest) && !IngestTopics.receivesFiles(ctx, ingest)) {
                Protocol.PIngestReadMode read = ingest.ingest().readMode();
                problems.add(of + " lands " + (read == null ? "by no read mode" : "by " + read.kind()
                        + (read.format() == null ? "" : "<" + read.format().type() + ">")
                        + (ingest.ingest().schedule() == null ? "" : " on a schedule")) + ", which a live target"
                        + " does not land yet (a topic's records do, Delta<JSON>, and delivered files, Snapshot<CSV>;"
                        + " pulls are a later step)");
                return;
            }
            List<Landing> landings;
            try {
                landings = deployed.landings(ctx);
            } catch (IllegalArgumentException | IllegalStateException e) {
                problems.add(of + ": " + e.getMessage());
                return;
            }
            Protocol.PIngestReadMode read = ingest.ingest().readMode();
            if (read != null && "CSV".equals(read.formatType())) {
                try {
                    if (!WrittenLayout.of(ingest).equals(WrittenLayout.HEADED)) {
                        problems.add(of + " lays its files out otherwise than a live target reads them yet: with a comma"
                                + " between values, a double quote around one and a first line of the columns' names"
                                + " (CSV(parseHeader=true, quoteCharacter='\"'))");
                    }
                } catch (IllegalArgumentException e) {
                    problems.add(of + ": " + e.getMessage());
                }
            }
            if (target != Target.TAB && WrittenTimes.said(ingest)) {
                problems.add(of + " says how its files write their dates and times (dateFormat, timestampFormat,"
                        + " timeZone, columnOverrides), which a Deephaven server's loader does not follow yet");
            }
            Map<String, Protocol.PKeepRule> keep = keepByScope(live);
            for (Landing t : landings) {
                Protocol.PIngestDataset landed = ingest.ingest().datasets().stream().filter(x -> x.name().equals(
                        t.table())).findFirst().orElseThrow();
                String unlanded = target == Target.TAB ? IngestPlanner.unlanded(ingest, landed, t.key())
                        : landed.ingestPartitionColumns().isEmpty() ? null : "is partitioned by "
                                + landed.ingestPartitionColumns() + " (ingestPartitionColumns), and a Deephaven server's"
                                + " loader lands no dataset by partition";
                if (unlanded != null) {
                    problems.add(of + "'s dataset " + t.table() + " " + unlanded);
                }
                if (target == Target.TAB) {
                    // a tab's world publishes its topics and drops its files in the tab (a browser opens no Kafka
                    // connection): every source a Simulated one
                    int bound = simulated(ctx, d, t.store());
                    if (bound != 1) {
                        problems.add(of + "'s dataset " + t.table() + " " + t.from() + ", which the deployment's sources"
                                + " bind to " + (bound == 0 ? "no Simulated connection" : bound + " Simulated connections")
                                + ": a tab lands from the world simulated in it");
                    }
                } else {
                    // a server's loader declares each column as the Java type a Deephaven column holds it as (DH16):
                    // a type none holds is refused by name, on a server's road alone (a tab's own DuckDB holds every
                    // declared type)
                    for (IngestTopics.Column c : t.columns()) {
                        try {
                            Deephaven.columnJavaType(c.type(), t.table() + "." + c.name());
                        } catch (DialectCapability e) {
                            problems.add(of + ": " + e.getMessage());
                        }
                    }
                    // a server reads a topic on its cluster's brokers, and a delivered file at its drop location
                    int bound = t.topic() != null ? kafkas(ctx, d, t.store()).size() : files(ctx, d, t.store()).size();
                    String kind = t.topic() != null ? "Kafka" : "Files";
                    if (bound != 1) {
                        problems.add(of + "'s dataset " + t.table() + " " + t.from() + ", which the deployment's sources"
                                + " bind to " + (bound == 0 ? "no " + kind + " connection" : bound + " " + kind
                                        + " connections") + ": " + (t.topic() != null ? "a topic's brokers are one Kafka"
                                        + " connection" : "a delivered ingest's files arrive at one drop location"));
                    }
                }
                boolean milestoned = !t.key().isEmpty();
                Protocol.PKeepRule rule = ruleOf(keep, t.table(), milestoned);
                String dataset = of + "'s dataset " + t.table();
                if (rule == null) {
                    problems.add(dataset + " keeps nothing on the live target: name its rule (" + t.table() + ": ... or "
                            + (milestoned ? MILESTONED + ": current" : APPENDED + ": LastRows(n)")
                            + "); the compiler assumes no default");
                    continue;
                }
                switch (rule) {
                    case Protocol.PKeepRows r -> appendedOnly(dataset, milestoned, "LastRows(" + r.rows() + ")");
                    case Protocol.PKeepAll a -> appendedOnly(dataset, milestoned, "all");
                    case Protocol.PKeepFor f -> problems.add(dataset + " keeps Last('" + f.duration() + "'): a span of"
                            + " time is not kept on a live target yet (keep its latest rows, LastRows(n))");
                    case Protocol.PKeepCurrent c -> {
                        if (!milestoned) {
                            problems.add(dataset + " is appended and keeps current: one row a key is a milestoned"
                                    + " dataset's (BatchMilestoned)");
                        }
                    }
                    case Protocol.PKeepVersions v -> problems.add(dataset + " keeps versions on the live target:"
                            + " every version is the history tier's (docs/DEPLOYMENT_DESIGN_2026_11_14.md §5); a live"
                            + " target keeps current");
                }
            }
        }

        private void appendedOnly(String dataset, boolean milestoned, String rule) {
            if (milestoned) {
                problems.add(dataset + " is milestoned and keeps " + rule + ": a milestoned dataset keeps current or"
                        + " versions");
            }
        }

        /** Each {@code keep} scope a write mode's or a deployed dataset's, its rule one that write mode keeps. */
        private void scopes(Protocol.PDeploymentTarget live, List<Deployed> ingests) {
            List<String> datasets = new ArrayList<>();
            for (Deployed ingest : ingests) {
                datasets.addAll(ingest.datasetNames(ctx));
            }
            for (Protocol.PKeep k : live.keep()) {
                boolean rows = !(k.rule() instanceof Protocol.PKeepCurrent || k.rule() instanceof Protocol.PKeepVersions);
                if (k.scope().equals(APPENDED) && !rows || k.scope().equals(MILESTONED) && rows) {
                    problems.add(where + " keeps " + k.scope() + " datasets by a rule of the other write mode"
                            + " (appended: LastRows(n), Last('PT..'), all; milestoned: current, versions)");
                } else if (!k.scope().equals(APPENDED) && !k.scope().equals(MILESTONED)
                        && !datasets.contains(k.scope())) {
                    problems.add(where + " keeps " + k.scope() + ", which is no dataset of an ingest it deploys");
                }
            }
        }
    }
}
