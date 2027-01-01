// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.Compiler;
import com.legend.Execution;
import com.legend.base.Nullable;
import com.legend.base.RunControl;
import com.legend.caller.SignIn;
import com.legend.compiler.element.ModelContext;
import com.legend.error.DataError;
import com.legend.error.LegendCompileException;
import com.legend.error.NotImplementedException;
import com.legend.executionplan.ExecutionPlan;
import com.legend.json.Json;
import com.legend.planner.RuleCheck;
import com.legend.result.Batch;
import com.legend.result.Batcher;
import com.legend.result.CsvWriter;
import com.legend.result.Output;
import com.legend.result.ResultSink;

import java.io.IOException;
import java.io.PrintStream;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The server program's {@code check}: a data quality rule asked of the database it runs on, a query as any other ({@link
 * RuleCheck}), its counts printed and as many of the rows that break it as are asked for. A command and no route of the
 * server's, as {@link LoadCommand} is: whoever runs it is the caller. Its code says whether anything breaks the rule, for
 * what runs it after a load.
 */
final class CheckCommand {

    static final int CLEAN = 0;
    static final int BROKEN = 1;
    static final int NOT_UNDERSTOOD = 2;

    static final String USAGE = """
            legend-lite check --model PATH... --rule NAME [--deployment NAME] [--rows N]
                              [--duckdb-library FILE] [--help]
              --model PATH         the model: a .pure file, or a folder with every .pure file under it; repeatable
              --rule NAME          the data quality rule to check: every validation of a DataQualityRelationValidation, every
                                   constraint that a DataQualityValidation names of its class, or the two relations of a
                                   DataQualityRelationComparison
              --deployment NAME    the deployment that holds what the rule's query reads, datasets or access points of it
                                   (#I{...}#, #P{...}#). A rule that says where it runs is given none
              --rows N             prints up to N of the rows that break each validation too, or up to N of the objects that
                                   break a rule on a class: none unless said
              --duckdb-library FILE  as the server's
            Asks the rule's query, as any query is asked: it changes nothing. Where a row's rule cannot be told, for a value
            that is missing, the row breaks it.
            Prints, as CSV, a line for each validation: its name, and how many rows break it, or 1 for one that asks for rows
            and finds none. With --rows, then a blank line and the rows, as CSV too: the columns of each, the validation it
            breaks (DQ_RULE_NAME), and an id of the row and the validation, the same whenever this is run
            (DQ_LOGICAL_DEFECT_ID). Of a rule on a class, a line for each constraint and how many objects break it, then the
            objects, one a line as JSON: its value, and every constraint it breaks (defects), those of the objects it holds
            too. Of a comparison, one line by its own name, how many of its rows the two sides do not hold as often, and then
            those: what either side holds of a row (..._SOURCE, ..._TARGET) and how often (ROWS_SOURCE, ROWS_TARGET). Which are
            printed, where more break it, is the database's choice.
            Exits with 0 where nothing breaks the rule, 1 where anything does, and where the rule is refused or its query
            fails, which prints nothing but why, 2 where this command line is wrong.
            It signs in as legend-lite load does (legend-lite load --help), and what a deployment's rule reads must have been
            loaded by it. A DuckDB file is one program's at a time, as it is for a load.""";

    private CheckCommand() {
    }

    /** Whether {@code args} ask for a check. */
    static boolean asked(String[] args) {
        return LoadCommand.word(args, "check") < args.length;
    }

    /** The command {@code args} name, run: its answer printed on {@code out}, why it has none on {@code err}, and the
     *  code the program ends with answered. */
    static int run(String[] args, Map<String, String> environment, PrintStream out, PrintStream err) {
        int code = NOT_UNDERSTOOD;
        String why;
        try {
            Asked asked = read(args);
            if (asked == null) {
                out.println(USAGE);
                return CLEAN;
            }
            code = BROKEN;
            ModelContext model = Compiler.compileModel(LoadCommand.sources(asked.models()));
            RuleCheck check = RuleCheck.of(model, asked.rule(), asked.rows(), asked.deployment());
            if (check.rules().isEmpty()) {
                throw new IllegalArgumentException("the data quality rule '" + asked.rule() + "' names no constraint, so"
                        + " nothing breaks it");
            }
            Breaks breaks = new Breaks(check.rules());
            Broken objects = new Broken();
            if (check.counts() != null) {
                run(model, check.counts(), check, environment, breaks);
                run(model, check.query(), check, environment, objects);
            } else {
                run(model, check.query(), check, environment, breaks);
            }
            out.print(check.counts() != null ? breaks.written(false) + "\r\n" + String.join("", objects.lines)
                    : breaks.written(asked.rows() > 0));
            out.flush();
            return breaks.any() ? BROKEN : CLEAN;
        } catch (IOException | UncheckedIOException e) {
            why = e.toString();
        } catch (LegendCompileException | DataError | NotImplementedException | IllegalArgumentException e) {
            why = String.valueOf(e.getMessage());
        }
        err.println("ERROR: " + why + (code == NOT_UNDERSTOOD ? " (legend-lite check --help)" : ""));
        return code;
    }

    private static void run(ModelContext model, String query, RuleCheck check, Map<String, String> environment,
            ResultSink answer) throws IOException {
        Execution.runOnProjectDatabases(Compiler.query(model, query), check.runtime(), null, Map.of(),
                new SignIn.Environment(environment), new Output.Rows(answer), new RunControl());
    }

    /** {@code args} read, or null where they ask for help. */
    private static @Nullable Asked read(String[] args) {
        List<String> models = new ArrayList<>();
        Map<String, String> once = new LinkedHashMap<>();
        int word = LoadCommand.word(args, "check");
        for (int i = 0; i < args.length; i++) {
            String option = args[i];
            if (i == word) {
                continue;
            }
            if (option.equals("--help") || option.equals("-h")) {
                return null;
            }
            if (!List.of("--model", "--rule", "--deployment", "--rows", "--duckdb-library").contains(option)) {
                throw new IllegalArgumentException("check takes no " + option);
            }
            if (++i == args.length) {
                throw new IllegalArgumentException(option + " names nothing");
            }
            if (option.equals("--model")) {
                models.add(args[i]);
            } else if (once.put(option, args[i]) != null) {
                throw new IllegalArgumentException("check takes one " + option);
            }
        }
        String library = once.get("--duckdb-library");
        if (library != null) {
            LegendHttpServer.useLibrary(library);
        }
        if (models.isEmpty()) {
            throw new IllegalArgumentException("check needs a --model");
        }
        String rule = once.get("--rule");
        if (rule == null) {
            throw new IllegalArgumentException("check needs --rule");
        }
        return new Asked(models, rule, once.get("--deployment"), rows(once.get("--rows")));
    }

    private static long rows(@Nullable String said) {
        if (said == null) {
            return 0;
        }
        try {
            long rows = Long.parseLong(said);
            if (rows > 0) {
                return rows;
            }
        } catch (NumberFormatException e) {
            // no number: refused with a number that is none of rows
        }
        throw new IllegalArgumentException("--rows " + said + " is no number of rows");
    }

    /** A command line, read. */
    private record Asked(List<String> models, String rule, @Nullable String deployment, long rows) {
    }

    /** The objects that break a rule on a class, as they come: each on a line, as JSON. */
    private static final class Broken implements ResultSink {

        private final List<String> lines = new ArrayList<>();

        @Override
        public void columns(List<ExecutionPlan.Column> answered, List<Batch.Unit> units) {
        }

        @Override
        public void batch(Batch batch) {
            for (int i = 0; i < batch.size(); i++) {
                lines.add(Json.toCompact(Json.parse(Objects.requireNonNull((String) batch.get(i, 0), "an object is JSON")))
                        + "\r\n");
            }
        }

        @Override
        public void end() {
        }
    }

    /** The rule's answer as it comes: how many break each validation, and the rows that say so. */
    private static final class Breaks implements ResultSink {

        private final Map<String, Long> counts = new LinkedHashMap<>();
        private final List<ExecutionPlan.Column> columns = new ArrayList<>();
        private final List<List<Object>> rows = new ArrayList<>();

        /** Every one of {@code rules}: an answer of rows has none for a validation that nothing breaks. */
        Breaks(List<String> rules) {
            rules.forEach(r -> counts.put(r, 0L));
        }

        @Override
        public void columns(List<ExecutionPlan.Column> answered, List<Batch.Unit> units) {
            columns.addAll(answered);
        }

        private int place(String column) {
            return columns.stream().map(ExecutionPlan.Column::name).toList().indexOf(column);
        }

        @Override
        public void batch(Batch batch) {
            int rule = place(RuleCheck.RULE);
            int count = place(RuleCheck.COUNT);
            for (int i = 0; i < batch.size(); i++) {
                List<Object> row = batch.row(i);
                counts.put((String) row.get(rule), ((Number) row.get(count)).longValue());
                rows.add(row);
            }
        }

        @Override
        public void end() {
        }

        boolean any() {
            return counts.values().stream().anyMatch(n -> n > 0);
        }

        /** The counts, and with {@code shown} the rows after them, without the count each says again. */
        String written(boolean shown) throws IOException {
            StringWriter out = new StringWriter();
            write(List.of(column("rule", "String"), column("breaks", "Integer")),
                    counts.entrySet().stream().map(c -> List.of(c.getKey(), c.getValue())).toList(), out);
            if (shown) {
                out.write("\r\n");
                int count = place(RuleCheck.COUNT);
                write(without(count, columns), rows.stream().map(r -> without(count, r)).toList(), out);
            }
            return out.toString();
        }

        private static <T> List<T> without(int place, List<T> cells) {
            List<T> out = new ArrayList<>(cells);
            out.remove(place);
            return out;
        }

        private static ExecutionPlan.Column column(String name, String type) {
            return new ExecutionPlan.Column(name, type, new ExecutionPlan.Multiplicity(1, 1), null, null, null);
        }

        private static void write(List<ExecutionPlan.Column> columns, List<? extends List<?>> rows, StringWriter out)
                throws IOException {
            CsvWriter csv = new CsvWriter(out, ExecutionPlan.TdsResult.Shape.RELATION);
            csv.columns(columns, Batch.carried(columns.size()));
            for (Batch batch : Batch.of(columns, rows, Batcher.DEFAULT_CAPACITY)) {
                csv.batch(batch);
            }
            csv.end();
        }
    }
}
