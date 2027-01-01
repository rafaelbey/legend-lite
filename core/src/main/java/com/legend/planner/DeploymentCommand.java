// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.compiler.element.ModelContext;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.ExecutionPlan;
import com.legend.json.Json;
import com.legend.sql.RaiseKind;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

/**
 * A COMMAND ON A DEPLOYMENT: what a person asks a deployment to do beside answering queries
 * (docs/designs/2026-12-22-lakehouse-end-to-end.md: "loading is a command"). Each is data, and {@link #plan} is the one
 * place a command becomes a plan, so every command runs through one door ({@code Execution#command}).
 */
public sealed interface DeploymentCommand {

    /** A dataset's file of a delivery. */
    sealed interface DatasetFile {

        /** Its first line, without its end, where whoever sends it has read it, and lines after it where a quote may be open at
         *  its end: a CSV one is then read by its columns' names; null where nobody has. */
        @Nullable String firstLine();

        /** One the run is handed, named by the SHA-256 of its bytes. */
        record Handed(DataRef ref, @Nullable String firstLine) implements DatasetFile {
            public Handed(DataRef ref) {
                this(ref, null);
            }
        }

        /** One the run is handed and sends as the text of a statement, by which the deployment's database writes it into the
         *  storage of whoever runs the load, in {@code folder}, a name of this sending's own: for a run that reaches its
         *  database by statements alone (a page's). The load takes it away as it ends. */
        record AsText(DataRef ref, String folder, @Nullable String firstLine) implements DatasetFile {
            public AsText {
                Objects.requireNonNull(ref, "ref");
                if (!folder.matches("[A-Za-z0-9-]{16,64}")) {
                    throw new IllegalArgumentException("a file sent as a text is written into a folder of its own, named by"
                            + " 16 to 64 letters, digits and hyphens that no other sending has: '" + folder + "'");
                }
            }
        }

        /** One the deployment's database reads by itself, where it is. {@code digest}: the SHA-256 its caller says it has,
         *  or null where its caller has not read it. {@code sent}: whether its caller sent it there for this load alone,
         *  having checked its lines as a runner that sends one does: the load takes it away as it ends. */
        record Located(LoadPlanner.PlainLocation at, @Nullable String digest, boolean sent, @Nullable String firstLine)
                implements DatasetFile {
            public Located {
                Objects.requireNonNull(at, "at");
                if (digest != null) {
                    DataRef.requireDigest(digest);
                } else if (sent) {
                    throw new IllegalArgumentException("a file sent for one load names its digest: " + at.url());
                }
            }

            /** The file at {@code address}, refused where the address carries a token. */
            public static Located of(String address, @Nullable String digest, boolean sent) {
                return of(address, digest, sent, null);
            }

            public static Located of(String address, @Nullable String digest, boolean sent,
                    @Nullable String firstLine) {
                return new Located(new LoadPlanner.PlainLocation(address), digest, sent, firstLine);
            }
        }
    }

    /** A delivery's {@code files}, those of each dataset by its name, landed as {@code ingest}'s next batch, as {@link
     *  HistoryPlanner#load} reads them; {@code rows}: how many rows a dataset's were sent with, where the sender says it;
     *  {@code mayBeMissing}: the columns that a file may lack, which is then null in each of its rows; {@code attributes}:
     *  what the batch says of itself ({@link BatchDocument}), or null; {@code byRow}: its files are read so that a refusal of
     *  a row says which it is, which takes longer: asked once the load was refused ({@link #toldByRow}). */
    record Load(String ingest, Map<String, List<DatasetFile>> files, Map<String, Long> rows, Set<String> mayBeEmpty,
            Set<String> mayBeMissing, @Nullable String request, Json.@Nullable Obj attributes, boolean byRow)
            implements DeploymentCommand {
        public Load(String ingest, Map<String, List<DatasetFile>> files, Map<String, Long> rows, Set<String> mayBeEmpty,
                Set<String> mayBeMissing, @Nullable String request, Json.@Nullable Obj attributes) {
            this(ingest, files, rows, mayBeEmpty, mayBeMissing, request, attributes, false);
        }

        /** This load, its files read by their rows. */
        public Load readByRow() {
            return new Load(ingest, files, rows, mayBeEmpty, mayBeMissing, request, attributes, true);
        }

        public Load(String ingest, Map<String, List<DatasetFile>> files, Map<String, Long> rows, Set<String> mayBeEmpty,
                @Nullable String request, Json.@Nullable Obj attributes) {
            this(ingest, files, rows, mayBeEmpty, Set.of(), request, attributes);
        }
    }

    /** Its tables made, and its access points as views and functions ({@link AccessPointPlanner#deploy}). */
    record Deploy() implements DeploymentCommand {
    }

    /** {@code ingest}'s materialized views landed as its next batch, as {@link HistoryPlanner#refresh} computes them;
     *  {@code attributes} as a load's. */
    record Refresh(String ingest, Set<String> mayBeEmpty, Json.@Nullable Obj attributes, AtItsBarrier barrier)
            implements DeploymentCommand {
    }

    /** What a refresh does where its ingest's barrier does not hold ({@link IngestBarrier}). */
    enum AtItsBarrier {
        /** It is refused: a person's own. */
        REFUSED,
        /** It lands nothing and answers what its views wait for: one that a run goes on to. */
        WAITS,
        /** The barrier is not asked, and each view's record says so: a person's, who says it. */
        IGNORES
    }

    /** The plan that does {@code command} on {@code deployment}, refused with every reason it cannot be landed. */
    static ExecutionPlan plan(ModelContext ctx, String deployment, DeploymentCommand command) {
        DeploymentPlanner.landable(ctx, deployment);
        return switch (command) {
            case Load l -> HistoryPlanner.load(ctx, deployment, l);
            case Deploy d -> AccessPointPlanner.deploy(ctx, deployment);
            case Refresh r -> HistoryPlanner.refresh(ctx, deployment, r.ingest(), r.mayBeEmpty(), r.attributes(),
                    r.barrier());
        };
    }

    /** What a refused run of {@code command} on {@code deployment} is asked again for, its files read by their rows ({@link
     *  Load#byRow}): these refusals of lite's, and any of the database's own of a file, which may be of a row too. None where the plan
     *  says the row at once, or reads no file: a batch is then planned once. */
    static Set<String> toldByRow(ModelContext ctx, String deployment, DeploymentCommand command) {
        return command instanceof Load l && !l.byRow() && HistoryPlanner.readsByRow(ctx, deployment) ? Arrays.stream(
                RaiseKind.values()).filter(RaiseKind::ofARow).map(Enum::name).collect(Collectors.toCollection(TreeSet::new)) : Set.of();
    }

    /** What a run goes on to once {@code command} has landed on {@code deployment}: the refreshes of the ingests marked
     *  {@code autoTrigger=true} whose views read what it lands ({@link AutoTrigger}). */
    static Next next(ModelContext ctx, String deployment, DeploymentCommand command) {
        return switch (command) {
            case Load l -> AutoTrigger.next(ctx, deployment, l.ingest(), false, l.attributes());
            case Deploy d -> Next.NOTHING;
            case Refresh r -> AutoTrigger.next(ctx, deployment, r.ingest(), true, r.attributes());
        };
    }

    /** What a run goes on to: {@code commands}, each in its turn; or, where they have no order, {@code refused}, why it
     *  goes on to none and ends as failed, what it landed staying landed. */
    record Next(List<Follower> commands, @Nullable String refused) {
        static final Next NOTHING = new Next(List.of(), null);

        public Next {
            commands = List.copyOf(commands);
        }
    }

    /** A command a run goes on to: {@code name} is what its failure is said of, and {@code after} names those before it
     *  whose views it reads, so that it is passed by where one of them failed or was passed by itself. */
    record Follower(String name, Refresh command, List<String> after) {
        public Follower {
            after = List.copyOf(after);
        }
    }
}
