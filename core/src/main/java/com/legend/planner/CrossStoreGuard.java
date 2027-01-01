// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.error.LakehouseFeature;

import java.util.List;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The CROSS-STORE execution wall (C2.2): a resolved query names every
 * physical table's store, and the runtime maps stores to connections —
 * but execution runs on ONE session connection. When the runtime binds
 * the touched stores to DIFFERENT connections, executing them all on
 * the session connection would silently return rows from the wrong
 * database (the corpus only ever surfaced this as a plan NPE). Multiple
 * Database elements sharing one connection — the ordinary corpus shape
 * — pass untouched; only a genuine multi-connection demand walls.
 */
public final class CrossStoreGuard {

    private CrossStoreGuard() {
    }

    /** {@code body}, checked against where it runs, as that place keeps the tables it reads: a table's key is a fact
     *  of the table as its target keeps it, and an appended dataset's holds only where its table is made with it
     *  ({@link DeploymentPlanner#keepsAnAppendedKey}). Elsewhere a read of one carries no key. */
    public static List<TypedSpec> check(List<TypedSpec> body, ModelContext ctx,
            @com.legend.base.Nullable String runtimeFqn) {
        // a statement executes only after Compiler.executesOn decided its session, which refuses
        // no runtime and an undefined one first (C3b: these were silent passes; measured unreached
        // 2026-10-03 across both corpora, the core tests, PCT and Channel B)
        if (runtimeFqn == null) {
            throw new IllegalStateException("a statement executes with no runtime: Compiler.executesOn"
                    + " refuses that before execution");
        }
        if (ctx.findDeployment(runtimeFqn).isPresent()) {
            onDeployment(body, ctx, runtimeFqn);
            var on = ctx.findDeployment(runtimeFqn).orElseThrow().deployment();
            List<TypedSpec> held = viewsAsHeld(body, ctx, view -> DeploymentPlanner.heldAs(ctx, runtimeFqn, view));
            List<TypedSpec> keyed = on.live() != null && DeploymentPlanner.keepsAnAppendedKey(ctx, on.live().connection())
                    ? held : appendedWithoutKeys(held, ctx);
            return on.live() != null || on.history() == null || on.history().catalog() == null ? keyed
                    : named(keyed, ctx, HistoryPlanner.landing(ctx, on.history()));
        }
        var rt = ctx.findRuntime(runtimeFqn).orElseThrow(() -> new IllegalStateException(
                "runtime '" + runtimeFqn + "' is not defined: Compiler.executesOn refuses that before execution"));
        // WHAT THE STATEMENT READS FIRST, then only what that needs (2026-11-29: until then every call walked the
        // includes of every store the runtime binds before it looked at the statement -- 5% of a relational corpus
        // run, for setups of hundreds of statements that read no table at all, under a runtime that binds dozens of
        // stores; docs/records/corpus-speed-2026-11-29.md). The platform's own metamodel store is the one exemption:
        // no runtime binds it, the executor routes it to the system database
        var touched = new TreeSet<String>();
        for (TypedSpec n : body) {
            BodyPlanner.collectStores(n, touched);
        }
        touched.remove(com.legend.builtin.SystemMetamodel.STORE_FQN);
        if (touched.isEmpty()) {
            return body;
        }
        for (TypedTableReference t : tables(body)) {
            notYetRead(t);
            if (t.historyOf() != null) {
                throw new com.legend.error.MappingResolutionException("the query reads " + history(t) + ", which a"
                        + " deployment's history target keeps: runtime '" + runtimeFqn + "' is no deployment, and lite"
                        + " cannot tell that its database keeps batches", runtimeFqn);
            }
        }
        // a store the runtime binds by name is read from its own binding; only a store it does not name can be one
        // a bound database INCLUDES, and only then are the bindings' includes walked
        var direct = rt.connectionBindings();
        var bindings = direct.keySet().containsAll(touched) ? direct : withIncludes(direct, ctx);
        // store -> bound connection, touched stores only. A touched store the runtime does not bind is REFUSED by
        // name (it rode the session connection before C3b -- legend-engine's connectionByElement at(0);
        // SEMANTICS_REGISTER S27)
        var conns = new TreeMap<String, String>();
        // (in the touched stores' order, which is sorted: the refusal names them in one order)
        var unbound = new java.util.ArrayList<String>();
        for (String store : touched) {
            java.util.List<String> bound = bindings.get(store);
            if (bound == null) {
                unbound.add(store);
                continue;
            }
            // a store bound to SEVERAL connections is itself the multi-connection shape the distinct-check below
            // refuses, so record each under a keyed name
            for (int i = 0; i < bound.size(); i++) {
                conns.put(i == 0 ? store : store + "#" + i, bound.get(i));
            }
        }
        if (!unbound.isEmpty()) {
            throw new com.legend.error.NotImplementedException("the query reads " + unbound + ", which runtime '"
                    + runtimeFqn + "' does not bind to a connection");
        }
        // a store bound to a connection no query runs on (a topic store's brokers, a drop location, a simulated
        // source) is refused by name: the session's target is decided among the runtime's other connections
        // (Compiler.executesOn), so its tables would be read from another store's database (PR #339's audit,
        // 2026-12-18: such a query answered a DuckDB table of the topic's name)
        for (var e : conns.entrySet()) {
            var conn = ctx.findConnection(e.getValue());
            if (conn.isPresent() && !com.legend.database.Databases.answersQueries(conn.get().databaseType())) {
                String store = e.getKey().contains("#") ? e.getKey().substring(0, e.getKey().indexOf('#'))
                        : e.getKey();
                throw new com.legend.error.NotImplementedException("the query reads " + store + ", which runtime '"
                        + runtimeFqn + "' binds to connection '" + e.getValue() + "', a "
                        + conn.get().databaseType() + " connection: no query runs on it (its rows are queried"
                        + " where an ingest lands them)");
            }
        }
        var distinct = new TreeSet<>(conns.values());
        if (distinct.size() > 1) {
            throw new com.legend.error.NotImplementedException(
                    "query touches stores bound to DIFFERENT connections "
                    + conns + " under runtime '" + runtimeFqn
                    + "' — multi-connection execution is not modeled"
                    + " (one session connection per query)");
        }
        // a view read on a server whose tables a deployment's plan makes is read as that plan makes it
        List<TypedSpec> held = distinct.size() != 1 ? body
                : viewsAsHeld(body, ctx, view -> DeploymentPlanner.heldOn(ctx, distinct.first(), view, runtimeFqn));
        return distinct.stream().allMatch(c -> DeploymentPlanner.keepsAnAppendedKey(ctx, c)) ? held
                : appendedWithoutKeys(held, ctx);
    }

    /** {@code body} with each read of a materialized view carrying the type its table holds each column in, where
     *  {@code held} says them for the view: the model keeps no table for a view, and a table made from a plan is read
     *  against what the plan declares. A node two statements share stays one node. */
    private static List<TypedSpec> viewsAsHeld(List<TypedSpec> body, ModelContext ctx, java.util.function.Function<
            DataProducts.Dataset, java.util.Map<String, com.legend.sql.SqlDdl.ColumnType>> held) {
        var done = new java.util.IdentityHashMap<TypedSpec, TypedSpec>();
        var out = new java.util.ArrayList<TypedSpec>(body.size());
        boolean same = true;
        for (TypedSpec n : body) {
            TypedSpec kept = asHeld(n, ctx, held, done);
            same &= kept == n;
            out.add(kept);
        }
        return same ? body : out;
    }

    private static TypedSpec asHeld(TypedSpec n, ModelContext ctx, java.util.function.Function<DataProducts.Dataset,
            java.util.Map<String, com.legend.sql.SqlDdl.ColumnType>> held, java.util.Map<TypedSpec, TypedSpec> done) {
        TypedSpec was = done.get(n);
        if (was != null) {
            return was;
        }
        TypedSpec kept;
        if (n instanceof TypedTableReference t) {
            kept = t;
            if (t.historyOf() == null && !t.store().equals(com.legend.builtin.SystemMetamodel.STORE_FQN)
                    && ctx.findIngestView(t.connectedStore(), t.table()).isPresent()) {
                var types = held.apply(java.util.Objects.requireNonNull(DataProducts.datasetOf(ctx, t.connectedStore(),
                        t.table())));
                kept = types.isEmpty() ? t : t.heldAs(types);
            }
        } else {
            kept = n.mapChildren(c -> asHeld(c, ctx, held, done));
        }
        done.put(n, kept);
        return kept;
    }

    /** {@code body} with each read of an appended dataset's table carrying no key: a batch may bring a key again, and
     *  the table is kept with none. A node two statements share stays one node. */
    private static List<TypedSpec> appendedWithoutKeys(List<TypedSpec> body, ModelContext ctx) {
        var done = new java.util.IdentityHashMap<TypedSpec, TypedSpec>();
        var out = new java.util.ArrayList<TypedSpec>(body.size());
        boolean same = true;
        for (TypedSpec n : body) {
            TypedSpec kept = withoutKeys(n, ctx, done);
            same &= kept == n;
            out.add(kept);
        }
        return same ? body : out;
    }

    /** {@code body} with each table named as {@code on} keeps it ({@link HistoryPlanner#named}). A node two statements
     *  share stays one node. */
    private static List<TypedSpec> named(List<TypedSpec> body, ModelContext ctx, com.legend.sql.dialect.BatchLanding on) {
        var done = new java.util.IdentityHashMap<TypedSpec, TypedSpec>();
        return body.stream().map(n -> named(n, ctx, on, done)).toList();
    }

    private static TypedSpec named(TypedSpec n, ModelContext ctx, com.legend.sql.dialect.BatchLanding on,
            java.util.Map<TypedSpec, TypedSpec> done) {
        TypedSpec was = done.get(n);
        if (was != null) {
            return was;
        }
        TypedSpec its = n instanceof TypedTableReference t ? HistoryPlanner.named(ctx, on, t)
                : n.mapChildren(c -> named(c, ctx, on, done));
        done.put(n, its);
        return its;
    }

    private static TypedSpec withoutKeys(TypedSpec n, ModelContext ctx, java.util.Map<TypedSpec, TypedSpec> done) {
        TypedSpec was = done.get(n);
        if (was != null) {
            return was;
        }
        TypedSpec kept = n instanceof TypedTableReference t && !t.key().isEmpty() && appended(ctx, t) ? t.withoutKey()
                : n.mapChildren(c -> withoutKeys(c, ctx, done));
        done.put(n, kept);
        return kept;
    }

    /** Whether {@code t} reads an appended dataset's table. */
    private static boolean appended(ModelContext ctx, TypedTableReference t) {
        DataProducts.Dataset dataset = DataProducts.datasetOf(ctx, t.connectedStore(), t.table());
        if (dataset == null) {
            return false;
        }
        var ingest = ctx.findIngest(dataset.ingest()).orElseThrow();
        return ingest.ingest().datasets().stream().anyMatch(d -> d.name().equals(dataset.name())
                && "append_only".equals(ingest.writeModeOf(d)));
    }

    /** A deployment holds the datasets it loads and nothing else: a read of any other table is refused by name, since its
     *  database may hold one of that name with other rows. A read of a dataset's history is refused where the
     *  deployment's queries run on its live target, which keeps the current rows alone. */
    private static void onDeployment(List<TypedSpec> body, ModelContext ctx, String deployment) {
        var tables = tables(body);
        if (tables.isEmpty()) {
            return;
        }
        tables.forEach(CrossStoreGuard::notYetRead);
        DeploymentPlanner.Landed said = DeploymentPlanner.said(ctx, deployment);
        // a plan of what its data products read is asked only where their texts tell of a problem or not of a table read
        DeploymentPlanner.Landed landed = said.problems().isEmpty() && tables.stream().map(t -> DataProducts.datasetOf(ctx,
                t)).allMatch(d -> d == null || said.datasets().contains(d) || said.views().contains(d)) ? said
                        : DeploymentPlanner.landed(ctx, deployment);
        if (!landed.problems().isEmpty()) {
            throw new com.legend.error.MappingResolutionException("the query runs on the deployment " + deployment
                    + ", which cannot be landed: " + String.join("; ", landed.problems()), deployment);
        }
        var missing = new java.util.LinkedHashSet<String>();
        boolean elsewhere = false;
        for (TypedTableReference t : tables) {
            String table = t.historyOf() != null ? t.historyOf() : t.table();
            DataProducts.Dataset dataset = DataProducts.datasetOf(ctx, t.connectedStore(), table);
            if (dataset == null) {
                missing.add(DataProducts.unmade(t.connectedStore(), table));
            } else if (landed.views().contains(dataset)) {
                // a view's rows are where a refresh lands them
                String unread = HistoryPlanner.viewsUnread(ctx, deployment, dataset);
                if (unread != null) {
                    missing.add("the materialized view " + dataset + ", which " + unread);
                }
            } else if (!landed.datasets().contains(dataset)) {
                missing.add((ctx.findIngestView(t.connectedStore(), table).isPresent() ? "the materialized view "
                        : "the dataset ") + dataset);
                elsewhere |= ctx.deployments().anyMatch(d -> d.deployment().deploys().contains(dataset.ingest()));
            }
        }
        if (!missing.isEmpty()) {
            throw new com.legend.error.MappingResolutionException("the query reads " + String.join(" and ", missing)
                    + ": the deployment " + deployment + " does not load it" + (elsewhere ? ". What another team's deployment"
                    + " loads is read through that team's data product, #P{product.accessPoint}#" : ""), deployment);
        }
        var on = ctx.findDeployment(deployment).orElseThrow().deployment();
        var live = on.live();
        for (TypedTableReference t : tables) {
            if (t.dated() && live == null) {
                var kept = ctx.findConnection(java.util.Objects.requireNonNull(on.history()).connection()).orElseThrow();
                var landing = com.legend.database.Databases.dialect(kept.databaseType()).batchLanding();
                if (landing == null || !landing.readsAtADate()) {
                    throw new com.legend.error.NotImplementedException(LakehouseFeature.READING_THE_PAST,
                            "the query reads " + history(t) + ", which lite does not do on " + kept.databaseType()
                                    + " yet: read the dataset by a batch there, #I{...}#->forVectorJSON(...)");
                }
            }
            if (t.historyOf() != null && live != null) {
                throw new com.legend.error.MappingResolutionException("the query reads " + history(t) + ", which a"
                        + " history target keeps: a query on the deployment " + deployment + " runs on its live target "
                        + live.connection() + ", which keeps the current rows alone", deployment);
            }
        }
    }

    /** Refuses {@code t} where it reads the batches a materialized view has not read yet: which those are is a
     *  refresh's to say, of its view's own function, before its statement comes here. */
    private static void notYetRead(TypedTableReference t) {
        if (t.incoming() != null) {
            throw new com.legend.error.MappingResolutionException("the query reads the rows of the batches of the table "
                    + t.table() + " of " + t.store() + " that a materialized view has not read yet (|incoming):"
                    + " only a view's function reads them, as a refresh lands the view");
        }
    }

    /** What {@code t}, a read of a dataset's history, reads, as a refusal names it. */
    private static String history(TypedTableReference t) {
        if (t.dated()) {
            return "the table " + t.historyOf() + " of " + t.store() + " as it was known at a date a class is asked with";
        }
        return java.util.Objects.requireNonNull(t.historyOf()).equals(t.table())
                ? "the table " + t.table() + " of " + t.store() + " as it was at a batch"
                : "the record of the batches of the table " + t.historyOf() + " of " + t.store();
    }

    /** Refuses {@code stores}, the stores a resolved statement reads ({@code SystemRoutes.stores}), where they hold the
     *  system metamodel store beside a user store: no single session runs it, the system database being separate from
     *  user connections (the walk's route, {@code SystemRoutes.of}, and the program road's statements,
     *  {@code ProductStatements.prepare}, 2026-11-04). */
    public static void oneSession(java.util.Set<String> stores) {
        if (stores.size() > 1 && stores.contains(com.legend.builtin.SystemMetamodel.STORE_FQN)) {
            throw new com.legend.error.NotImplementedException("a query reading"
                    + " the system metamodel store AND a user store " + stores
                    + " has no single session — the system database is"
                    + " separate from user connections");
        }
    }

    /** The runtime's bindings, each also covering every store its database INCLUDES, at any depth: an included
     *  database's tables are part of the including one, reached through its connection (a store bound directly
     *  keeps its own binding too, so a conflicting one is still the multi-connection shape refused above). */
    private static java.util.Map<String, java.util.List<String>> withIncludes(
            java.util.Map<String, java.util.List<String>> bindings, ModelContext ctx) {
        var out = new TreeMap<String, java.util.List<String>>(bindings);
        for (var e : bindings.entrySet()) {
            var work = new java.util.ArrayDeque<String>(java.util.List.of(e.getKey()));
            var seen = new TreeSet<String>();
            while (!work.isEmpty()) {
                String store = work.poll();
                if (!seen.add(store)) {
                    continue;
                }
                ctx.findDatabase(store).ifPresent(db -> db.includes().forEach(inc -> {
                    out.putIfAbsent(inc, e.getValue());
                    work.add(inc);
                }));
            }
        }
        return out;
    }

    /** The table references of {@code body}, the platform's own metamodel store's aside. */
    static java.util.Set<TypedTableReference> tables(List<TypedSpec> body) {
        var into = new java.util.LinkedHashSet<TypedTableReference>();
        for (TypedSpec n : body) {
            n.eachNode(r -> {
                if (r instanceof TypedTableReference t
                        && !t.store().equals(com.legend.builtin.SystemMetamodel.STORE_FQN)) {
                    into.add(t);
                }
            });
        }
        return into;
    }
}
