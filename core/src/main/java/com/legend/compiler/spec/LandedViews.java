// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedLambda;
import com.legend.compiler.spec.typed.TypedLet;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.error.LegendCompileException;
import com.legend.error.NotImplementedException;
import com.legend.error.TypeInferenceException;
import com.legend.model.DeploymentDefinition;
import com.legend.model.IngestDefinition;
import com.legend.protocol.IngestWords;
import com.legend.protocol.Protocol;
import com.legend.sql.SqlType;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * WHAT NO DATABASE COULD LAND OF A MATERIALIZED VIEW, once a deployment that keeps history lands it
 * (docs/designs/2026-12-28-who-makes-and-who-loads.md): an error at compile in lite's edition ({@link
 * SpecCompiler#checkEveryBody}), and the words in which a deploy and a refresh refuse it in every edition. It is told from the
 * view's function as typed, each call in it inlined; what its rows ask of the database, from the statement that a refresh lands
 * them by ({@link Asked}). What else only a class's mapping says, and what only the database does, is asked where the
 * refresh is planned ({@code planner.HistoryPlanner}).
 */
public final class LandedViews {

    /** What a view asks of its database, as its deploy lands it: the planner's to answer ({@code
     *  planner.HistoryPlanner.viewAsks}). */
    @FunctionalInterface
    public interface Asked {
        /** The refusal of what the statement that {@code deployment} lands {@code view} by asks for afresh, itself or in what it
         *  reads of another team; null where it asks for nothing so, and where there is none, which its deploy says. */
        @Nullable String asks(String deployment, IngestDefinition.View view);
    }

    private final SpecCompiler specs;
    private final Asked asked;
    /** The deployment that keeps the history of each ingest or data product that one does, by the name it deploys. */
    private final Map<String, String> keptBy = new HashMap<>();
    /** The one that lands each view, by the view's name. */
    private final Map<String, String> landedBy = new HashMap<>();
    private final Map<String, List<TypedSpec>> functions = new HashMap<>();

    /** Of one compile, whose deployments land what they name: an ingest's views, and those {@link #readBy} is told of. */
    LandedViews(SpecCompiler specs, Asked asked) {
        this.specs = specs;
        this.asked = asked;
        specs.ctx().deployments().map(DeploymentDefinition::deployment).filter(d -> d.history() != null).forEach(d -> d.deploys()
                .forEach(named -> keptBy.putIfAbsent(named, d.qualifiedName())));
        keptBy.forEach((named, deployment) -> specs.ctx().findIngest(named).ifPresent(ingest -> views(ingest).forEach(v ->
                landedBy.put(v.name(), deployment))));
    }

    private Stream<IngestDefinition.View> views(IngestDefinition ingest) {
        return ingest.ingest().datasets().stream().filter(specs.ctx()::isView).map(d -> new IngestDefinition.View(ingest, d));
    }

    /** Lands the views that {@code body}, the function of an access point of {@code product}, reads, where a deployment that
     *  keeps history deploys that. */
    void readBy(String product, TypedSpec body) {
        String deployment = keptBy.get(product);
        if (deployment != null) {
            views(AccessPointReads.inlined(specs, List.of(body))).forEach(v -> landedBy.putIfAbsent(v.name(), deployment));
        }
    }

    /** Refuses {@code view}, one whose read is typed, where a deployment lands it and no database could. */
    void check(IngestDefinition.View view) {
        String deployment = landedBy.get(view.name());
        if (deployment == null) {
            return;
        }
        refuse(besides(view, typed(view)), deployment);
        String loop = loop(view, List.of(), new HashSet<>());
        if (loop != null) {
            throw new TypeInferenceException(loop);
        }
        refuse(unlanded(view, function(view), deployment), deployment);
    }

    /** Refuses the share that {@code ingest} says a snapshot keeps where it would guard nothing: of a view landed that gives
     *  only what is new or has changed. */
    void checkKept(IngestDefinition ingest) {
        List<IngestDefinition.View> changes = views(ingest).filter(v -> landedBy.containsKey(v.name()) && function(v).stream()
                .anyMatch(ViewReads::incremental)).toList();
        if (!changes.isEmpty()) {
            try {
                ingest.checkKept(specs.ctx()::isView, changes.stream().map(v -> v.dataset().name()).collect(Collectors.toSet()));
            } catch (IllegalArgumentException guardsNothing) {
                refuse(guardsNothing.getMessage(), landedBy.get(changes.getFirst().name()));
            }
        }
    }

    private static void refuse(@Nullable String why, @Nullable String deployment) {
        if (why != null) {
            throw new TypeInferenceException(why + " (the deployment " + deployment + " lands it)");
        }
    }

    private List<TypedSpec> typed(IngestDefinition.View view) {
        return ((TypedLambda) specs.typeBody(view.function(), Env.empty(), Expected.infer())).body();
    }

    /** What {@code view}'s function gives, each call in it inlined and each let read in its place, alone in a list; none where
     *  it does not type, which is that view's own error. */
    private List<TypedSpec> function(IngestDefinition.View view) {
        List<TypedSpec> known = functions.get(view.name());
        if (known == null) {
            try {
                known = AccessPointReads.inlined(specs, typed(view));
            } catch (LegendCompileException | NotImplementedException untyped) {
                known = List.of();
            }
            functions.put(view.name(), known);
        }
        return known;
    }

    /** The views that {@code body} reads. */
    private List<IngestDefinition.View> views(List<TypedSpec> body) {
        List<IngestDefinition.View> read = new ArrayList<>();
        body.forEach(statement -> statement.eachNode(n -> {
            if (n instanceof TypedTableReference t) {
                specs.ctx().findIngestView(t.connectedStore(), t.historyOf() != null ? t.historyOf() : t.table()).ifPresent(
                        read::add);
            }
        }));
        return read;
    }

    /** Why no rows can be computed for {@code view}: it, or a view it reads, reads itself; null where none does. */
    private @Nullable String loop(IngestDefinition.View view, List<String> path, Set<String> entered) {
        List<String> on = new ArrayList<>(path);
        on.add(view.name());
        if (path.contains(view.name())) {
            return AccessPointReads.itself("view", view.name(), on.subList(path.indexOf(view.name()), on.size()));
        }
        if (entered.add(view.name())) {
            for (IngestDefinition.View read : views(function(view))) {
                String loop = loop(read, on, entered);
                if (loop != null) {
                    return loop;
                }
            }
        }
        return null;
    }

    // ---- what is wrong with a view itself

    /** Why {@code body}, {@code view}'s function as typed, is no one question of rows, or null. */
    public static @Nullable String besides(IngestDefinition.View view, List<TypedSpec> body) {
        return body.subList(0, body.size() - 1).stream().allMatch(TypedLet.class::isInstance) ? null : "the view " + view.name()
                + "'s function does something besides giving its rows: only let statements stand before its last expression";
    }

    /** Why no table could keep the rows that {@code function} gives for {@code view}, landed by {@code deployment}, or null. */
    private @Nullable String unlanded(IngestDefinition.View view, List<TypedSpec> function, String deployment) {
        String where = "the view " + view.name();
        if (function.isEmpty()) {
            return null;
        }
        TypedSpec rows = function.getFirst();
        boolean incremental = ViewReads.incremental(rows);
        // which batches a class's rows are of is its mapping's to say
        String mode = !incremental && rows.anyNode(TypedGetAll.class::isInstance) ? null : unlandedAs(view, incremental);
        if (mode != null) {
            return mode;
        }
        String asks = asked.asks(deployment, view);
        if (asks != null) {
            return asks;
        }
        Type.RelationType its = Type.relationSchema(rows.info().type());
        if (its == null) {
            return null;
        }
        Set<String> named = new HashSet<>();
        for (Type.Column c : its.columns()) {
            String taken = taken(view, c.name(), named);
            if (taken != null) {
                return where + "'s function gives a column that " + taken;
            }
            if (c.type() == Type.Primitive.STRICT_TIME) {
                return unkept(where, c.name(), SqlType.Scalar.TIME);
            }
        }
        return incremental ? unmarked(view, its.columns().stream().map(Type.Column::name).toList()) : null;
    }

    /** That {@code of}'s column {@code column}, of {@code type}, is of none that a dataset's table has. */
    public static String unkept(String of, String column, SqlType type) {
        return of + "'s column '" + column + "' is a " + type + ", which no dataset's table keeps so far";
    }

    /** What a batch would do with a view's function a second time. */
    public static final String AGAIN = "a batch of them worked out again";

    /** Why the write mode of {@code view} keeps no batches of the rows its function gives, or null: {@code incremental}, those of
     *  the batches it has not read yet. */
    public static @Nullable String unlandedAs(IngestDefinition.View view, boolean incremental) {
        String mode = view.ingest().writeModeOf(view.dataset());
        if (view.ingest().milestoned(view.dataset()) || incremental && "append_only".equals(mode)) {
            return null;
        }
        return "the view " + view.name() + (incremental ? " reads the batches it has not read yet (|incoming), which are added to"
                + " a view declared AppendOnly or matched by key in one declared BatchMilestoned: "
                + (mode == null ? "it declares no write mode" : "its write mode is " + mode)
                : " gives a snapshot of its function's rows, each the whole set: a snapshot keeps its history in a view declared"
                        + " BatchMilestoned (writeMode=BatchMilestoned)");
    }

    /** What tells the rows that {@code view}, one that reads what is new alone, is to close: null for one that only adds. */
    public static Protocol.@Nullable PIngestDeleteIndicator marks(IngestDefinition.View view) {
        Protocol.PIngestReadMode read = view.ingest().ingest().readMode();
        return read == null || !view.ingest().milestoned(view.dataset()) ? null : read.deleteIndicator();
    }

    /** Why those of {@code view}, whose function gives {@code columns}, are not told, or null. */
    public static @Nullable String unmarked(IngestDefinition.View view, List<String> columns) {
        Protocol.PIngestDeleteIndicator deletes = marks(view);
        return deletes == null || columns.contains(deletes.deleteField()) ? null : "the view " + view.name() + " has no column '"
                + deletes.deleteField() + "', the field its ingest's delete indicator reads: a view's function gives it among its"
                + " rows";
    }

    /** Why {@code view}'s table has no column {@code column} beside {@code named}, those before it in lower case, or null: a
     *  database reads a name in any case, and one the view's history adds is that column's. */
    public static @Nullable String taken(IngestDefinition.View view, String column, Set<String> named) {
        List<String> added = !view.ingest().milestoned(view.dataset()) ? IngestWords.BATCHES : !view.ingest().keepsBusinessDates(
                view.dataset()) ? IngestWords.MILESTONES : Stream.concat(IngestWords.MILESTONES.stream(), IngestWords.HOLDS
                        .stream()).toList();
        return added.stream().anyMatch(column::equalsIgnoreCase) ? "is named " + column + ", to a database the name of a column"
                + " its history adds, whatever its letters' case" : named.add(column.toLowerCase(Locale.ROOT)) ? null
                        : "is the name " + column + " twice to a database, whatever its letters' case";
    }

    /** What a statement asks of the database that would be answered otherwise the next time. A view's rows are computed once
     *  and kept. */
    public enum Afresh {
        DATE("reads the clock (its statement asks the database for today's date)"),
        TIME("reads the clock (its statement asks the database for the time)"),
        READER("asks who is querying"),
        DRAW("draws a value afresh at each run (a random number, a new identifier)");

        /** What it does, as a refusal says it. */
        public final String asks;

        Afresh(String asks) {
            this.asks = asks;
        }

        /** The refusal of {@code where}'s function, {@code again} being what would be done with it a second time. */
        public String refusal(String where, String again) {
            return where + "'s function " + asks + ": a view's rows are computed once and kept, and " + again
                    + " would be other rows";
        }
    }
}
