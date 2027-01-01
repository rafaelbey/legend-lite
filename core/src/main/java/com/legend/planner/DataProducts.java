// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.base.Nullable;
import com.legend.compiler.ResolvedNames;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.AccessPointReads;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.model.DataProductDefinition;
import com.legend.model.IngestDefinition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.platform.CoreFn;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.DataProductAccessor;
import com.legend.protocol.spec.IngestAccessor;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.SqlIsland;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * WHAT A DATA PRODUCT READS (docs/DEPLOYMENT_DESIGN_2026_11_14.md §7, step 2): the datasets a deployment of it lands --
 * upstream's deploy artifact's {@code dependencyDatasets} (legend-studio {@code V1_DataProductArtifact.ts}) -- each
 * an ingest's dataset: the tables its model groups' mappings map their classes onto (each relational class binding's
 * main table, through the mapping's includes, as the compiled mapping stamps it), and the tables its access points'
 * functions read ({@code #>{db.table}#} or {@code #I{ingest.DATASET}#}, written there or read through another access
 * point, {@code #P{product.accessPoint}#}, through a class, or through a store's own view), each found among the ingests
 * its store includes. A table no ingest makes is named, never passed over: nothing would land it. What stands behind another
 * team's product is no part of it ({@link #enters}): each read here is of one deployment.
 */
public final class DataProducts {

    private DataProducts() {
    }

    /** An ingest's dataset, by their names. */
    public record Dataset(String ingest, String name) {
        @Override
        public String toString() {
            return ingest + "." + name;
        }
    }

    /** What is read: the ingests' datasets, in order, and every table no ingest makes (a problem a deployment names).
     *  {@code through}: the classes, the stores' own views and the queries in another language that a text reads, whose
     *  tables the text does not name, and each name it calls that more than one function has, one of which reads a table
     *  no ingest makes; none in what is known {@link #whole}. {@code refused}: why lite does not plan the
     *  one function this is of, and {@code datasets} is then what its text names. {@code products}: each access point read of
     *  another team's product, by its path. */
    public record Read(Set<Dataset> datasets, List<String> unlanded, Set<String> through, @Nullable String refused,
            Set<String> products) {
        Read() {
            this(new LinkedHashSet<>(), new ArrayList<>(), new LinkedHashSet<>(), null);
        }

        Read(Set<Dataset> datasets, List<String> unlanded, Set<String> through, @Nullable String refused) {
            this(datasets, unlanded, through, refused, new LinkedHashSet<>());
        }

        private void add(Read other) {
            datasets.addAll(other.datasets());
            other.unlanded().stream().filter(u -> !unlanded.contains(u)).forEach(unlanded::add);
            through.addAll(other.through());
            products.addAll(other.products());
        }
    }

    /** A walk through what one function reads: the functions and the access points it has {@code entered}, and the products
     *  whose access points it {@code enters}. */
    private record Walk(Set<String> entered, Predicate<String> enters) {
    }

    /** Whether {@code deployment} works a product out from the tables behind it, which it then lands: one of its own, and any
     *  product where its queries run on live tables, or where no deployment is named. Another team's is read as that team
     *  deployed it. */
    private static Predicate<String> enters(ModelContext ctx, @Nullable String deployment) {
        if (deployment == null) {
            return product -> true;
        }
        Protocol.PDeployment d = ctx.findDeployment(deployment).orElseThrow().deployment();
        return d.live() != null ? product -> true : d.deploys()::contains;
    }

    /** What {@code product} reads on {@code deployment} as far as its texts tell it, with nothing planned: of an access point
     *  whose text does not name every table it reads, what is wrong with it alone. */
    static Read said(ModelContext ctx, String deployment, DataProductDefinition product) {
        return read(ctx, product, ap -> {
            Read written = datasets(ctx, deployment, product, ap);
            return written.through().isEmpty() ? written
                    : new Read(new LinkedHashSet<>(), written.unlanded(), written.through(), null);
        });
    }

    /** What {@code product}'s access point {@code ap} reads, as its text says it. */
    private static Read datasets(ModelContext ctx, @Nullable String deployment, DataProductDefinition product,
            Protocol.PLakehouseAccessPoint ap) {
        return read(ctx, ap.func(), new Walk(new HashSet<>(Set.of(product.qualifiedName() + "." + ap.id())),
                enters(ctx, deployment)));
    }

    /** What {@code product} reads on {@code deployment}, the tables behind the classes its access points read among them. */
    static Read whole(ModelContext ctx, String deployment, DataProductDefinition product) {
        return read(ctx, product, ap -> whole(ctx, deployment, product, ap));
    }

    static Read whole(ModelContext ctx, @Nullable String deployment, DataProductDefinition product,
            Protocol.PLakehouseAccessPoint ap) {
        return whole(ctx, deployment, product.qualifiedName() + "." + ap.id(), ap.func(), datasets(ctx, deployment, product,
                ap));
    }

    static Read whole(ModelContext ctx, String deployment, IngestDefinition.View view) {
        return whole(ctx, deployment, view.name(), view.function(), read(ctx, view.function(), new Walk(new HashSet<>(),
                enters(ctx, deployment))));
    }

    /** As {@code written}, its text's own, where that tells every table; else as it is {@link #planned}. Where lite
     *  refuses to plan it, what its text tells, and why. */
    private static Read whole(ModelContext ctx, @Nullable String deployment, String name, LambdaFunction function,
            Read written) {
        if (written.through().isEmpty()) {
            return written;
        }
        Read planned = planned(ctx, deployment, name, function);
        return planned.refused() == null ? planned
                : new Read(written.datasets(), written.unlanded(), written.through(), planned.refused());
    }

    /** What the function of {@code view} reads, as its refresh does; nothing known where lite refuses to plan it. */
    static Optional<Read> planned(ModelContext ctx, String deployment, IngestDefinition.View view) {
        return Optional.of(planned(ctx, deployment, view.name(), view.function())).filter(read -> read.refused() == null);
    }

    /** What each function planned so far reads, by its deployment and its name. */
    private static final class Planned {
        private final Map<String, Read> reads = new ConcurrentHashMap<>();
    }

    /** What {@code function}, {@code name}'s, reads, typed, so that each call is of the overload it runs, and planned as
     *  far as the tables that each class and view it reads stands on: once a model and a deployment. */
    private static Read planned(ModelContext ctx, @Nullable String deployment, String name, LambdaFunction function) {
        Map<String, Read> known = ctx.derived(Planned.class, c -> new Planned()).reads;
        Read planned = known.get(deployment + " " + name);
        if (planned == null) {
            try {
                Read reads = new Read();
                for (TypedTableReference t : CrossStoreGuard.tables(ProductStatements.resolved(Compiler.queryResolved(
                        ctx, function), (read, dated) -> {
                            if (enters(ctx, deployment).test(read.product())) {
                                return null;
                            }
                            reads.products().add(read.product() + "." + read.accessPoint());
                            return AccessPointReads.elsewhere(read);
                        }))) {
                    land(ctx, t.connectedStore(), t.historyOf() != null ? t.historyOf() : t.table(), reads);
                }
                planned = reads;
            } catch (RuntimeException | StackOverflowError refused) {
                planned = new Read(Set.of(), List.of(), Set.of(), refused.getMessage() != null ? refused.getMessage()
                        : refused.getClass().getSimpleName());
            }
            known.putIfAbsent(deployment + " " + name, planned);
        }
        return planned;
    }

    /** Why no rows can be computed for {@code view}: it, or a view it reads, reads itself, by the functions and the classes
     *  of the views between, which the typing of a view's function does not enter, and by other teams' products; null where
     *  none does. */
    static @Nullable String loop(ModelContext ctx, String deployment, IngestDefinition.View view) {
        return loop(ctx, deployment, view, List.of(), new HashSet<>());
    }

    private static @Nullable String loop(ModelContext ctx, String deployment, IngestDefinition.View view, List<String> path,
            Set<String> entered) {
        List<String> on = new ArrayList<>(path);
        on.add(view.name());
        if (path.contains(view.name())) {
            return AccessPointReads.itself("view", view.name(), on.subList(path.indexOf(view.name()), on.size()));
        }
        return entered.add(view.name()) ? planned(ctx, deployment, view).map(read -> loop(ctx, deployment, read, on, entered))
                .orElse(null) : null;
    }

    /** The views of {@code view}'s own ingest that it stands on through other teams' products, by their datasets' names. */
    static Set<String> throughOthers(ModelContext ctx, String deployment, IngestDefinition.View view) {
        Set<String> found = new LinkedHashSet<>();
        throughOthers(ctx, deployment, whole(ctx, deployment, view), view.ingest().qualifiedName(), false, found, new HashSet<>());
        return found;
    }

    private static void throughOthers(ModelContext ctx, String deployment, Read read, String ingest, boolean through,
            Set<String> found, Set<String> entered) {
        for (Dataset dataset : read.datasets()) {
            IngestDefinition.View its = ctx.findIngestView(dataset.ingest(), dataset.name()).orElse(null);
            if (its == null) {
                continue;
            }
            if (through && dataset.ingest().equals(ingest)) {
                found.add(dataset.name());
            }
            if (entered.add(through + its.name())) {
                throughOthers(ctx, deployment, whole(ctx, deployment, its), ingest, through, found, entered);
            }
        }
        for (String other : read.products()) {
            int at = other.lastIndexOf('.');
            String by = DeploymentPlanner.deployerOf(ctx, other.substring(0, at), deployment);
            if (by != null && entered.add(other)) {
                DataProductDefinition product = ctx.findDataProduct(other.substring(0, at)).orElseThrow();
                throughOthers(ctx, by, whole(ctx, by, product, product.dataProduct().accessPointGroups().stream().flatMap(g ->
                        g.accessPoints().stream()).filter(ap -> ap.id().equals(other.substring(at + 1))).findFirst().orElseThrow()),
                        ingest, true, found, entered);
            }
        }
    }

    /** {@link #loop} of what {@code read}, by the last of {@code path} on {@code deployment}, stands on. */
    private static @Nullable String loop(ModelContext ctx, String deployment, Read read, List<String> path, Set<String> entered) {
        for (Dataset dataset : read.datasets()) {
            String loop = ctx.findIngestView(dataset.ingest(), dataset.name()).map(v -> loop(ctx, deployment, v, path, entered))
                    .orElse(null);
            if (loop != null) {
                return loop;
            }
        }
        for (String other : read.products()) {
            int at = other.lastIndexOf('.');
            String by = DeploymentPlanner.deployerOf(ctx, other.substring(0, at), deployment);
            if (by == null || !entered.add(other)) {
                continue;
            }
            DataProductDefinition product = ctx.findDataProduct(other.substring(0, at)).orElseThrow();
            Protocol.PLakehouseAccessPoint point = product.dataProduct().accessPointGroups().stream().flatMap(g ->
                    g.accessPoints().stream()).filter(ap -> ap.id().equals(other.substring(at + 1))).findFirst().orElseThrow();
            List<String> on = new ArrayList<>(path);
            on.add(other);
            String loop = loop(ctx, by, whole(ctx, by, product, point), on, entered);
            if (loop != null) {
                return loop;
            }
        }
        return null;
    }

    /** The datasets that the text of {@code view}'s function names, and every function of the names it calls: what is
     *  known of its reads where lite refuses to plan it. */
    static Set<Dataset> named(ModelContext ctx, String deployment, IngestDefinition.View view) {
        return read(ctx, view.function(), new Walk(new HashSet<>(), enters(ctx, deployment))).datasets();
    }

    private static Read read(ModelContext ctx, DataProductDefinition product,
            Function<Protocol.PLakehouseAccessPoint, Read> of) {
        Read read = new Read();
        for (Protocol.PAccessPointGroup g : product.dataProduct().accessPointGroups()) {
            if (g.mapping() != null) {
                for (LegacyMappingDefinition.TableReference t : mainTables(ctx, g.mapping(), read.unlanded())) {
                    land(ctx, t.database(), t.table(), read);
                }
            }
            g.accessPoints().forEach(ap -> read.add(of.apply(ap)));
        }
        return read;
    }

    private static Read read(ModelContext ctx, ValueSpecification function, Walk walk) {
        Read read = new Read();
        List<IngestDefinition.TableRead> reads = new ArrayList<>();
        scan(ctx, function, reads, walk, read);
        for (IngestDefinition.TableRead r : reads) {
            if (datasetOf(ctx, r.database(), r.name()) == null && ctx.findView(r.database(), r.name()).isPresent()) {
                read.through().add(r.database() + "." + r.name());
            } else {
                land(ctx, r.database(), r.name(), read);
            }
        }
        return read;
    }

    /** Each relational class binding's main table, through the mapping's includes, in order: the compiled mapping's
     *  stamped source (MappingDefinition.RelationalSource, docs/LEGACY_MAPPING_REACHBACK_CENSUS.md's razor: a
     *  closed fact read verbatim from the binding, never from the parse). */
    private static List<LegacyMappingDefinition.TableReference> mainTables(ModelContext ctx, String mapping,
            List<String> unlanded) {
        Optional<com.legend.model.MappingDefinition> m = ctx.findMapping(mapping);
        if (m.isEmpty()) {
            unlanded.add("the mapping " + mapping + ", which the model does not declare");
            return List.of();
        }
        List<LegacyMappingDefinition.TableReference> tables = new ArrayList<>();
        for (com.legend.model.MappingDefinition.ClassBinding b : com.legend.compiler.element.MappingIncludes.bindings(ctx, m.get())) {
            if (b instanceof com.legend.model.MappingDefinition.ClassBinding.Relational r
                    && r.source() instanceof com.legend.model.MappingDefinition.RelationalSource t) {
                LegacyMappingDefinition.TableReference ref = new LegacyMappingDefinition.TableReference(t.database(),
                        t.table());
                if (!tables.contains(ref)) {
                    tables.add(ref);
                }
            }
        }
        return tables;
    }

    /** The dataset {@code table} ({@code T}, or {@code SCHEMA.T}) of {@code database} is, a materialized view among
     *  them, which has no table in the model; null where no ingest makes the table. */
    static @Nullable Dataset datasetOf(ModelContext ctx, String database, String table) {
        String owner = ownerOf(ctx, database, table);
        return owner == null ? null : ctx.findIngest(owner).flatMap(ingest -> ingest.dataset(table)).map(d ->
                new Dataset(owner, d.name())).orElse(null);
    }

    /** The dataset whose rows, or the record of whose batches, {@code table} reads; null where no ingest makes it. */
    static @Nullable Dataset datasetOf(ModelContext ctx, TypedTableReference table) {
        return datasetOf(ctx, table.connectedStore(), table.historyOf() != null ? table.historyOf() : table.table());
    }

    /** The store that has {@code table}, as a read of {@code database} finds it; null where none does. */
    static @Nullable String ownerOf(ModelContext ctx, String database, String table) {
        return ctx.findDatasetOwner(database, table).orElse(null);
    }

    /** {@code table} of {@code database} added to what is read: the dataset it is, or a table no ingest makes. */
    private static void land(ModelContext ctx, String database, String table, Read into) {
        Dataset dataset = datasetOf(ctx, database, table);
        if (dataset != null) {
            into.datasets().add(dataset);
            return;
        }
        String what = unmade(database, table);
        if (!into.unlanded().contains(what)) {
            into.unlanded().add(what);
        }
    }

    /** {@code table} of {@code database}, which no ingest makes, as a refusal names it. */
    static String unmade(String database, String table) {
        return "the table " + table + " of " + database + ", which no ingest makes";
    }

    /** Every table a function reads ({@code #>{db.table}#}, {@code #I{ingest.DATASET}#}), in order: wherever the read
     *  is written (the one walk every reader of a specification shares, {@link ValueSpecification#children}), through
     *  the functions of the model it calls and through the access points it reads of the products it enters ({@code
     *  #P{product.accessPoint}#}, found as a query's read finds them, {@code AccessPointReads.lookup}, a problem it
     *  names added to what is {@code unlanded}), each entered once (an access point by {@code product.accessPoint}). */
    private static void scan(ModelContext ctx, ValueSpecification v, List<IngestDefinition.TableRead> out,
            Walk walk, Read into) {
        if (v instanceof AppliedFunction f) {
            IngestDefinition.TableRead r = IngestDefinition.tableRead(f);
            if (r != null) {
                out.add(r);
            } else if (ResolvedNames.form(f).filter(READS_A_CLASS::contains).isPresent()) {
                into.through().add(f.parameters().getFirst() instanceof PackageableElementPtr c ? c.fullPath() : f.function());
            } else if (walk.entered().add(f.function())) {
                List<com.legend.model.FunctionDefinition> called = ctx.findFunctionDefinitions(f.function());
                if (called.size() == 1) {
                    called.getFirst().statements().forEach(b -> scan(ctx, b, out, walk, into));
                } else {
                    called.forEach(one -> oneOf(ctx, f.function(), one, out, walk, into));
                }
            }
        } else if (v instanceof SqlIsland island) {
            into.through().add(island.opening() + "}#");
        } else if (v instanceof DataProductAccessor read) {
            AccessPointReads.Found found = AccessPointReads.lookup(ctx, read);
            Protocol.PLakehouseAccessPoint point = found.point();
            String name = read.product() + "." + read.accessPoint();
            if (point == null) {
                String what = "#P{" + name + "}#, refused: " + found.problem();
                if (!into.unlanded().contains(what)) {
                    into.unlanded().add(what);
                }
            } else if (!walk.enters().test(read.product())) {
                into.products().add(read.product() + "." + point.id());
            } else if (walk.entered().add(name)) {
                scan(ctx, point.func(), out, walk, into);
            }
        } else if (v instanceof IngestAccessor read) {
            out.add(new IngestDefinition.TableRead(read.ingest(), null, read.dataset()));
        }
        v.children().forEach(c -> scan(ctx, c, out, walk, into));
    }

    /** {@link #scan} of {@code one} of the functions named {@code name}: which of them is called its types say, so a table
     *  no ingest makes is not known to be read. */
    private static void oneOf(ModelContext ctx, String name, com.legend.model.FunctionDefinition one,
            List<IngestDefinition.TableRead> out, Walk walk, Read into) {
        List<IngestDefinition.TableRead> reads = new ArrayList<>();
        Read its = new Read();
        one.statements().forEach(b -> scan(ctx, b, reads, walk, its));
        into.through().addAll(its.through());
        if (!its.unlanded().isEmpty()) {
            into.through().add(name);
        }
        for (IngestDefinition.TableRead r : reads) {
            if (datasetOf(ctx, r.database(), r.name()) != null || ctx.findView(r.database(), r.name()).isPresent()) {
                out.add(r);
            } else {
                into.through().add(name);
            }
        }
    }

    private static final Set<CoreFn> READS_A_CLASS = Set.of(CoreFn.GET_ALL, CoreFn.GET_ALL_FOR_EACH_DATE,
            CoreFn.GET_ALL_VERSIONS, CoreFn.GET_ALL_VERSIONS_IN_RANGE);

    /**
     * What answers an access point a statement reads ({@code #P{product.accessPoint}#}, as the inliner meets it) on
     * {@code runtime}: what is deployed for it, where the runtime is a deployment that keeps history alone
     * ({@link AccessPointPlanner#asDeployed}); null where its function is inlined. One with a target is served only on a runtime of that engine -- the database the runtime's connections
     * declare, by its name ({@code Compiler.executesOn}) -- and refused by name elsewhere, naming the access point, its
     * target and the runtime's database (docs/DEPLOYMENT_DESIGN_2026_11_14.md §7); one with no target wherever the
     * query runs. A query on no runtime is refused where one is asked for.
     */
    public static @Nullable TypedSpec served(ModelContext ctx, com.legend.compiler.spec.typed.TypedAccessPointRead read,
            boolean dated, @Nullable String runtime) {
        if (runtime == null) {
            return null;
        }
        String database = read.target() == null ? null : Compiler.executesOn(ctx, runtime).type().name();
        if (database != null && !database.equals(read.target())) {
            throw new com.legend.error.MappingResolutionException("the access point " + read.product() + "."
                    + read.accessPoint() + " is served on " + read.target() + " (its target), and "
                    + DeploymentPlanner.place(ctx, runtime) + " runs on " + database,
                    runtime);
        }
        return AccessPointPlanner.asDeployed(ctx, read, dated, runtime);
    }
}
