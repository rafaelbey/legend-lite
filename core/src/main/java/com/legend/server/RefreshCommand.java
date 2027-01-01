// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.Compiler;
import com.legend.base.Nullable;
import com.legend.error.DataError;
import com.legend.error.LegendCompileException;
import com.legend.error.NotImplementedException;
import com.legend.executionplan.DataStores;
import com.legend.json.Json;
import com.legend.planner.DeploymentCommand;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The server program's {@code refresh}: an ingest's materialized views, landed as its next batch on a deployment's
 * history target, and what follows it ({@link CommandRun}). A view is a dataset whose rows the database computes from
 * datasets it holds, so nothing is read here but the command line, and no row leaves the database. A command and no route
 * of the server's, as {@link LoadCommand} is: whoever runs it is the caller.
 */
final class RefreshCommand {

    static final int LANDED = 0;
    static final int REFUSED = 1;
    static final int NOT_UNDERSTOOD = 2;

    static final String IGNORE_BARRIER = "--ignore-barrier";

    static final String USAGE = """
            legend-lite refresh --model PATH... --deployment NAME --ingest NAME
                                [--may-be-empty VIEW]... [--attributes JSON] [--ignore-barrier]
                                [--duckdb-library FILE] [--help]
              --model PATH         the model: a .pure file, or a folder with every .pure file under it; repeatable
              --deployment NAME    the deployment whose history target the views are kept on: DuckDB, Postgres or
                                   Snowflake
              --ingest NAME        the ingest whose materialized views are landed, one the deployment deploys
              --may-be-empty VIEW  a view whose function may give no rows: it ends every row kept, or, of a
                                   partitioned view, none. Any other view that gives no rows is refused. So is one that
                                   gives fewer than its ingest keeps of the rows there (lake::landing.keepAtLeast), and
                                   this lets that land too; repeatable
              --attributes JSON    what the batch says of itself, as legend-lite load takes it. A refresh that lands nothing
                                   keeps none
              --ignore-barrier     refreshes the views though the ingest's barrier does not hold, over the last batch
                                   each ingest they read has landed, and says so in each view's record. The barrier is
                                   not asked. An ingest with none refuses it
              --duckdb-library FILE  as the server's
            A materialized view is a dataset of an ingest made by a function of other datasets. A refresh computes each
            view of the ingest in the database and lands them all as the ingest's next batch, whole or not at all, as a
            load lands a delivery's files: each view's rows are compared with those kept, what changed or is gone is
            closed, and what is new or changed is added. A view declared BatchMilestoned keeps every version; a view
            that reads another view of its ingest is computed after it.
            A view reads every ingest as of one batch: another ingest's last, as it was when the refresh began, and its
            own as this batch leaves it. Its record in batch_metadata says the function it was computed by and the batch
            read of each ingest, so what a batch landed can be worked out again.
            A refresh that would compute every view by the same function from the same batches lands nothing, and is
            answered with the batch each view was left at: run it as often as you like.
            An ingest's barrier (barrier={latest | ...}) says over which batches its views are refreshed. Where this refresh
            would land a batch and the barrier does not hold, it lands nothing and exits with 1.
            Prints, as CSV, a line for each view: its batch's number, whether it had landed already, the rows its
            function gave, the rows it added, changed and ended, and the batch read of each ingest.
            Then goes on, as legend-lite load does, to the ingests marked autoTrigger=true whose views read these
            (legend-lite load --help).
            Exits with 0 where these views are current, and those of every ingest it goes on to are current or wait for
            their barrier, 1 where any refresh is refused or fails, 2 where this command line is wrong.
            It signs in as legend-lite load does (legend-lite load --help), and what it reads must have been loaded by
            the same deployment. The views' tables are there already: legend-lite deploy makes them. A DuckDB file is one
            program's at a time, as it is for a load.""";

    private RefreshCommand() {
    }

    /** Whether {@code args} ask for a refresh. */
    static boolean asked(String[] args) {
        return LoadCommand.word(args, "refresh") < args.length;
    }

    /** The command {@code args} name, run: its answer printed on {@code out}, why it lands nothing on {@code err}, and
     *  the code the program ends with answered. */
    static int run(String[] args, Map<String, String> environment, PrintStream out, PrintStream err) {
        int code = NOT_UNDERSTOOD;
        String why;
        try {
            Asked asked = read(args);
            if (asked == null) {
                out.println(USAGE);
                return LANDED;
            }
            code = REFUSED;
            return CommandRun.run(Compiler.compileModel(LoadCommand.sources(asked.models())), asked.deployment(),
                    new DeploymentCommand.Refresh(asked.ingest(), asked.mayBeEmpty(), asked.attributes(),
                            asked.barrier()),
                    DataStores.none(), environment, out, err) ? LANDED : REFUSED;
        } catch (IOException | UncheckedIOException e) {
            why = e.toString();
        } catch (LegendCompileException | DataError | NotImplementedException | IllegalArgumentException e) {
            why = CommandRun.said(e);
        }
        err.println("ERROR: " + why + (code == NOT_UNDERSTOOD ? " (legend-lite refresh --help)" : ""));
        return code;
    }

    /** {@code args} read, or null where they ask for help. */
    private static @Nullable Asked read(String[] args) {
        List<String> models = new ArrayList<>();
        Set<String> mayBeEmpty = new LinkedHashSet<>();
        Map<String, String> once = new LinkedHashMap<>();
        DeploymentCommand.AtItsBarrier barrier = DeploymentCommand.AtItsBarrier.REFUSED;
        int word = LoadCommand.word(args, "refresh");
        for (int i = 0; i < args.length; i++) {
            String option = args[i];
            if (i == word) {
                continue;
            }
            if (option.equals(IGNORE_BARRIER)) {
                barrier = DeploymentCommand.AtItsBarrier.IGNORES;
                continue;
            }
            if (option.equals("--help") || option.equals("-h")) {
                return null;
            }
            if (!List.of("--model", "--deployment", "--ingest", "--may-be-empty", "--attributes",
                    "--duckdb-library").contains(option)) {
                throw new IllegalArgumentException("refresh takes no " + option);
            }
            if (++i == args.length) {
                throw new IllegalArgumentException(option + " names nothing");
            }
            if (option.equals("--model")) {
                models.add(args[i]);
            } else if (option.equals("--may-be-empty")) {
                mayBeEmpty.add(args[i]);
            } else if (once.put(option, args[i]) != null) {
                throw new IllegalArgumentException("refresh takes one " + option);
            }
        }
        String library = once.get("--duckdb-library");
        if (library != null) {
            LegendHttpServer.useLibrary(library);
        }
        if (models.isEmpty()) {
            throw new IllegalArgumentException("refresh needs a --model");
        }
        return new Asked(models, needed(once, "--deployment"), needed(once, "--ingest"), mayBeEmpty,
                LoadCommand.attributes(once.get("--attributes")), barrier);
    }

    private static String needed(Map<String, String> given, String option) {
        String value = given.get(option);
        if (value == null) {
            throw new IllegalArgumentException("refresh needs " + option);
        }
        return value;
    }

    /** A command line, read. */
    private record Asked(List<String> models, String deployment, String ingest, Set<String> mayBeEmpty,
            Json.@Nullable Obj attributes, DeploymentCommand.AtItsBarrier barrier) {
    }
}
