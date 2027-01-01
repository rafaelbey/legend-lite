// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.Nullable;
import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.error.DataError;
import com.legend.error.LegendCompileException;
import com.legend.error.NotImplementedException;
import com.legend.executionplan.DataStores;
import com.legend.planner.DeploymentCommand;
import com.legend.result.Output;

import java.io.IOException;
import java.io.PrintStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The server program's {@code deploy}: the tables a deployment's loads and refreshes land in made in its history target's
 * database, and its access points put there, each as a view, or as a function where it takes parameters ({@link
 * Execution#command}), so that any tool that speaks SQL reads them. It reads its command line and prints what it deployed.
 * A command and no route of the server's, as {@link LoadCommand} is: whoever runs it is the caller.
 */
final class DeployCommand {

    static final int DEPLOYED = 0;
    static final int REFUSED = 1;
    static final int NOT_UNDERSTOOD = 2;

    static final String USAGE = """
            legend-lite deploy --model PATH... --deployment NAME [--duckdb-library FILE] [--help]
              --model PATH         the model: a .pure file, or a folder with every .pure file under it; repeatable
              --deployment NAME    the deployment: its tables, and its data products' access points, on its history
                                   target: DuckDB, Postgres or Snowflake, or its tables alone on BigQuery
              --duckdb-library FILE  as the server's
            First it makes each table that is missing: one for each dataset and each materialized view of the ingests the
            deployment deploys, and beside them the record of their batches, their locks and their business dates. A load
            and a refresh make none and add no column to one, so a deployment is deployed before its first load, and again
            when its model has a new dataset or a new column. A table that is there keeps its rows and is given each column
            that the model has and it lacks, empty in the rows it holds. So a dataset's new column has to be optional; a
            materialized view's may be required, and its next refresh fills it. A column taken away, or of another type (a
            longer text too, where the database keeps its length), or another key is refused by name: such a dataset takes a
            new name. A table is never dropped.
            Then each access point becomes a view, or a function where it takes parameters, in a schema named for its data
            product (trades::Desk.positions is trades__desk.positions). On Postgres and Snowflake
            #P{trades::Desk.positions}# on that deployment reads it, so whoever may read it needs no right on the tables
            behind it, and a change to the product is seen once it is deployed; on DuckDB legend-lite reads the tables
            themselves.
              SELECT * FROM trades__desk.positions
              SELECT * FROM trades__desk.trades_at('XLON')          on Snowflake: FROM TABLE(trades__desk.trades_at('XLON'))
            A function's parameter takes a String, an Integer, a Float, a Decimal, a Boolean, a StrictDate, a DateTime or
            one of an enumeration's values by its name, and no value where it is optional; or a list of Strings, Integers,
            StrictDates or an enumeration's values. On Snowflake an argument is written in its parameter's own type:
            1.5::FLOAT, NULL::VARCHAR, '2026-12-24 09:00:00'::TIMESTAMP_NTZ.
            A view or a function holds whatever legend-lite runs there as one statement. What the database itself takes in
            none, a full join on no equality on Postgres among them, is refused by its access point's name, and the whole
            deploy with it.
            Whoever reads one on a session of their own sets it as legend-lite sets its own: the time zone UTC, and on
            Snowflake WEEK_START = 1, WEEK_OF_YEAR_POLICY = 1 and TIMESTAMP_TYPE_MAPPING = 'TIMESTAMP_NTZ'. On one set
            another way a few answers can differ, and nothing says so: a text read as a date, a time bucket of weeks on
            Snowflake, a Float's digits on Postgres. On DuckDB a view answers as its reader's own queries do under what
            that session has changed (default_collation, default_order, integer_division and the like).
            currentUserId() alone is its reader's: the database user who is querying, so a filter on it gives each reader
            their own rows. A view or a function that asks it is made as the protected kind (on Postgres a view with
            security_barrier, on Snowflake SECURE), so that no reader is shown the rows it hides. On Snowflake the
            deploy first asks whether a view is told its reader, and deploys nothing where it is told none.
            Prints, as CSV, a line for each access point: its path, the name it is deployed under, and view or function.
            One whose target is another engine is left out, and says so. Then a line for each materialized view that is
            to be refreshed, since its definition has changed since its last refresh. A view or a function of an earlier
            deploy whose access point the model no longer has, or no longer has here, stays where it is, and is listed
            as left over; one of a data product the deployment no longer deploys stays too, and is not listed. Last, but
            on BigQuery, a line for each table in the deployment's schemas that none of its ingests has.
            A deployed data product only grows. Deploying again may change what an access point computes and add columns,
            wherever the model has them, and whoever reads it still can: on Postgres and Snowflake each deployed column
            keeps its place and a new one goes last, and on DuckDB they stand as the model gives them. A column taken away,
            renamed or of another type is refused by its name, before anything is changed, and so are other parameters of a
            function, and a view where a function was: such a change is a new access point. Or, where nobody uses it yet,
            its owner runs the DROP that the refusal gives and deploys again: whoever read it loses it, until they are given
            the right again. Anything of the same name that legend-lite did not deploy is refused, and left as it was. On
            DuckDB and Postgres a deploy happens whole or not at all, but for tables in a catalog, which are made
            before the rest; on Snowflake and BigQuery each table, view and function is made by itself, and running it
            again finishes one that broke.
            legend-lite gives nobody a right and takes none: legend-lite rights lists what each account needs, before the
            first deploy too. A reader needs a right on the schema and on the view or the function, and none on the
            tables behind it. Rights already given stay. Postgres lets everybody call a new
            function, so a deploy with one to make is refused there until an administrator turns that off, once, for the
            user that deploys: ALTER DEFAULT PRIVILEGES FOR ROLE deployer REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC. There a
            function has a type of its own name, which holds its columns: leave it.
            Exits with 0 where every access point is deployed, 1 where the deploy is refused or fails, 2 where this command
            line is wrong.
            It signs in as legend-lite load does (legend-lite load --help), and the user must be allowed to make schemas,
            tables, views and functions in the database. A schema that is there already is not asked for. A DuckDB file is
            one program's at a time, as it is for a load.""";

    private DeployCommand() {
    }

    /** Whether {@code args} ask for a deploy. */
    static boolean asked(String[] args) {
        return LoadCommand.word(args, "deploy") < args.length;
    }

    /** The command {@code args} name, run: its answer printed on {@code out}, why it deploys nothing on {@code err},
     *  and the code the program ends with answered. */
    static int run(String[] args, Map<String, String> environment, PrintStream out, PrintStream err) {
        int code = NOT_UNDERSTOOD;
        String why;
        try {
            Asked asked = read(args, "deploy", List.of("--model", "--deployment", "--duckdb-library"));
            if (asked == null) {
                out.println(USAGE);
                return DEPLOYED;
            }
            code = REFUSED;
            StringWriter answer = new StringWriter();
            Execution.command(Compiler.compileModel(LoadCommand.sources(asked.models())), asked.deployment(),
                    new DeploymentCommand.Deploy(), DataStores.none(), new SignIn.Environment(environment),
                    new Output.Csv(answer), new RunControl());
            out.print(answer);
            out.flush();
            return DEPLOYED;
        } catch (IOException | UncheckedIOException e) {
            why = e.toString();
        } catch (LegendCompileException | DataError | NotImplementedException | IllegalArgumentException e) {
            why = CommandRun.said(e);
        }
        err.println("ERROR: " + why + (code == NOT_UNDERSTOOD ? " (legend-lite deploy --help)" : ""));
        return code;
    }

    /** {@code args} read, those of {@code command}, which takes {@code options}, or null where they ask for help. */
    static @Nullable Asked read(String[] args, String command, List<String> options) {
        List<String> models = new ArrayList<>();
        Map<String, String> once = new LinkedHashMap<>();
        int word = LoadCommand.word(args, command);
        for (int i = 0; i < args.length; i++) {
            String option = args[i];
            if (i == word) {
                continue;
            }
            if (option.equals("--help") || option.equals("-h")) {
                return null;
            }
            if (!options.contains(option)) {
                throw new IllegalArgumentException(command + " takes no " + option);
            }
            if (++i == args.length) {
                throw new IllegalArgumentException(option + " names nothing");
            }
            if (option.equals("--model")) {
                models.add(args[i]);
            } else if (once.put(option, args[i]) != null) {
                throw new IllegalArgumentException(command + " takes one " + option);
            }
        }
        String library = once.get("--duckdb-library");
        if (library != null) {
            LegendHttpServer.useLibrary(library);
        }
        if (models.isEmpty()) {
            throw new IllegalArgumentException(command + " needs a --model");
        }
        String deployment = once.get("--deployment");
        if (deployment == null) {
            throw new IllegalArgumentException(command + " needs --deployment");
        }
        return new Asked(models, deployment);
    }

    /** A command line, read. */
    record Asked(List<String> models, String deployment) {
    }
}
