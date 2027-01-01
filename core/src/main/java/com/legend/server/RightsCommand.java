// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.Compiler;
import com.legend.error.LegendCompileException;
import com.legend.error.NotImplementedException;
import com.legend.planner.NeededRights;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.List;

/**
 * The server program's {@code rights}: the rights that each account of a deployment needs, printed for whoever gives rights in
 * its database ({@link NeededRights}). It opens no connection: it runs nothing of what it prints, and needs nothing deployed.
 */
final class RightsCommand {

    static final int LISTED = 0;
    static final int REFUSED = 1;
    static final int NOT_UNDERSTOOD = 2;

    static final String USAGE = """
            legend-lite rights --model PATH... --deployment NAME [--help]
              --model PATH         the model: a .pure file, or a folder with every .pure file under it; repeatable
              --deployment NAME    the deployment whose accounts' rights are listed, on Postgres or Snowflake
            Prints the rights that each account of the deployment needs in its database, as a script of the statements that
            give them, for whoever gives rights there. legend-lite runs none of them, here or in a deploy, a load or a
            refresh, and asks no database: they are worked out from the model, so they can be read before anything is
            deployed.
            A list for each account, in the order in which they are given: the one that gives rights; the one that deploys;
            one for each ingest, whose account loads its files and refreshes its materialized views and can make, drop and
            give nothing; and one for each data product, whose reader can read what the product publishes and no table behind
            it. Each list says who runs it and when: a right on a table, a view or a function can be given once a deploy has
            made it. Each statement is followed by why the account needs it.
            Where an account's name goes, a statement says what the account does, between < and >, such as
            <loads trades::Trades>. Put its name in the place of that. One account may do several of these things.
            After a change to the model run this again: a list that has a new line is given again, and what was given before
            stays, each deploy after the first too.
            DuckDB has no accounts, and says so. BigQuery and Databricks are not listed yet.
            Exits with 0 where the rights are listed, 1 where the deployment is refused, 2 where this command line is
            wrong.""";

    private RightsCommand() {
    }

    /** Whether {@code args} ask for the rights a deployment needs. */
    static boolean asked(String[] args) {
        return LoadCommand.word(args, "rights") < args.length;
    }

    /** The command {@code args} name, run: the lists printed on {@code out}, why there are none on {@code err}, and the code
     *  the program ends with answered. */
    static int run(String[] args, PrintStream out, PrintStream err) {
        int code = NOT_UNDERSTOOD;
        String why;
        try {
            DeployCommand.Asked asked = DeployCommand.read(args, "rights", List.of("--model", "--deployment"));
            if (asked == null) {
                out.println(USAGE);
                return LISTED;
            }
            code = REFUSED;
            out.print(NeededRights.of(Compiler.compileModel(LoadCommand.sources(asked.models())), asked.deployment()).script());
            out.flush();
            return LISTED;
        } catch (IOException | UncheckedIOException e) {
            why = e.toString();
        } catch (LegendCompileException | NotImplementedException | IllegalArgumentException e) {
            why = String.valueOf(e.getMessage());
        }
        err.println("ERROR: " + why + (code == NOT_UNDERSTOOD ? " (legend-lite rights --help)" : ""));
        return code;
    }
}
