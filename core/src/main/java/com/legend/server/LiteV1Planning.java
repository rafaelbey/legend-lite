// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.protocol.PureComposer;
import com.legend.server.LiteV1Api.Answer;
import com.legend.server.LiteV1Api.Models;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * LITE'S OWN OPERATIONS ON THE MODEL AND THE QUERY (lite's API v1 spec §2, the user's go of 2026-11-17; the server
 * binding: {@code /api/lite/v1/<operation>}): {@code model/check}, {@code model/elements}, {@code query/parse},
 * {@code query/print}, {@code query/type}, {@code query/plan} and {@code query/run}; {@code deployment/plan}, a
 * command on a deployment planned; {@code deployment/rights}, the rights its accounts need; and {@code rule/query}, a data
 * quality rule as a query. Each operation is a product function
 * here -- text and trees in, JSON out -- which every binding is a thin layer over: the server's routes
 * ({@link LiteV1Api#route}), the browser's planner exports and Python's native entries call the same functions. A model travels as its text, a
 * query as its tree (the V1 protocol's lambda JSON); every refusal is lite's one error shape ({@link LiteV1Api#refusal}).
 *
 * <p>Each request is a closed JSON object: every key it names required, its optional ones read where given, any other
 * refused by name (kind {@code request}).
 */
public final class LiteV1Planning {
    private LiteV1Planning() {}

    /** The prefix of every lite operation's route: {@code /api/lite/v1/<operation>} ({@link LiteV1Api#route}). */
    public static final String API = "/api/lite/v1/";

    /** The media type of {@code query/run}'s Arrow answer. */
    public static final String ARROW = "application/vnd.apache.arrow.stream";

    /** The header {@code query/run} answers the run's id in ({@link #queryRun}): the id the run's door minted, which
     *  each of its statements binds (register S304). */
    public static final String EXECUTION_HEADER = "Legend-Execution-Id";

    /**
     * How the server runs a query with its run's parameter values: the product's door ({@code
     * Execution.runOnProjectDatabases}, its values-taking overload), handed in by the server's mount line
     * ({@code ConnectionResolver.liteRunner}). {@code values}: each declared parameter's value as its Pure type's Java
     * value ({@code exec.PlanParameters}), read by {@link #values}. A host with no database (the browser's and Python's
     * planners) has none: its run is its own runner's.
     */
    @FunctionalInterface
    public interface Runner {
        void run(com.legend.TypedQuery query, @com.legend.base.Nullable String runtime, Map<String, ?> values,
                com.legend.result.Output output) throws java.io.IOException;
    }

    // ---- the operations, each a product function every binding calls ------------------------------------------------

    /** {@code model/check}: {@code {errors: [{kind, message, where?}]}}, every error the model has, empty when it
     *  compiles ({@code Compiler.compileFailures} in lite's edition: the first element error alone, else every body's,
     *  each worded as lite's refusal record). */
    public static String modelCheck(String model) {
        List<Json.Node> errors = com.legend.Compiler.compileFailures(model, com.legend.compiler.spec.edition.Edition.LITE)
                .stream().map(e -> Json.parse(LiteV1Api.refusal(e).json())).toList();
        return Json.toCompact(Map.of("errors", errors));
    }

    /** {@code model/elements}: {@code {elements}}, the model's protocol elements, read through the parse door -- of the
     *  kinds in {@code kinds} alone (each an element's {@code _type}, any other refused by name), or every one where it is
     *  null: a project's data spaces asked for do not cost its classes written out. */
    public static String modelElements(String model, @com.legend.base.Nullable Set<String> kinds) {
        if (kinds != null) {
            for (String kind : kinds) {
                if (!com.legend.protocol.ProtocolEmitter.isKind(kind)) {
                    throw new LiteV1Api.MalformedRequest("a model has no elements of the kind '" + kind + "'");
                }
            }
        }
        return "{\"elements\":" + com.legend.door.Parse.elementsJson(model, kinds) + "}";
    }

    /** {@code query/parse}: {@code {query}}, the lambda's tree, its numbers as written. Text without a leading {@code |}
     *  reads as a lambda of no parameters. */
    public static String queryParse(String text) {
        // the product's grammar, its islands (#Cypher{...}#, #SQL, #TS ...) included, the level the compiler's to decide
        // (ParserBoundaryArchTest.dialectIsConfinedToTheNamedClasses); legend-engine's grammarToJson (the edge's) reads
        // legend-engine's
        return "{\"query\":" + com.legend.Compiler.parseQueryJson(text) + "}";
    }

    /** {@code query/print}'s style, {@code pretty} or {@code standard}; any other refused by name. */
    public static PureComposer.Style printStyle(String style) {
        return spelled(PureComposer.Style.class, style, "a query prints in the style pretty or standard");
    }

    /** {@code query/print}: {@code {text}}, the query in {@code style} ({@link #printStyle}). */
    public static String queryPrint(com.legend.protocol.spec.LambdaFunction query, PureComposer.Style style) {
        return Json.toCompact(Map.of("text", PureComposer.lambda(query, style)));
    }

    /** {@code query/run}'s formats (lite's API v1 spec §4), by their spec words: {@code json} and {@code arrow}. */
    private enum Format { JSON, ARROW }

    /**
     * The constant of {@code words} whose name in lower case is {@code word}: lite's API v1 spells each choice so
     * ({@code pretty}, {@code arrow}), one table per choice and no switch over words. Any other word is refused by name,
     * kind request: {@code what}, then the word given.
     */
    private static <E extends Enum<E>> E spelled(Class<E> words, String word, String what) {
        for (E e : words.getEnumConstants()) {
            if (e.name().toLowerCase(java.util.Locale.ROOT).equals(word)) {
                return e;
            }
        }
        throw new LiteV1Api.MalformedRequest(what + ", not '" + word + "'");
    }

    /** {@code query/type}: {@code {columns: [{name, type, enumeration?}]}}, the query's result typed by the compiler,
     *  each column's Pure type name; an enumeration's column says so ({@code enumeration: true}), its type the
     *  enumeration's path. */
    public static String queryType(com.legend.compiler.element.ModelContext ctx,
            com.legend.protocol.spec.LambdaFunction query) {
        List<Map<String, Object>> columns = new java.util.ArrayList<>();
        for (com.legend.compiler.element.type.Type.Column c : com.legend.plan.PureSpelling.relationColumns(
                com.legend.Compiler.query(ctx, query).resultType())) {
            Map<String, Object> column = new java.util.LinkedHashMap<>();
            column.put("name", c.name());
            column.put("type", com.legend.plan.PureSpelling.typePath(c.type()));
            if (c.type() instanceof com.legend.compiler.element.type.Type.EnumType) {
                column.put("enumeration", true);
            }
            columns.add(column);
        }
        return Json.toCompact(Map.of("columns", columns));
    }

    /** {@code query/plan}: {@code {plan}}, lite's plan of the query on {@code given}, or where the query says when none is
     *  ({@code TypedQuery.runtime}) -- data: its SQL, its parameters'
     *  slots and its columns ({@code PlanJson}) -- planned by {@code plans}, the plan the binding's run runs (the
     *  server's {@code query/run} its project plan), as a host that runs it itself takes it ({@code planner.HostPlans}). */
    public static String queryPlan(com.legend.compiler.element.ModelContext ctx,
            com.legend.protocol.spec.LambdaFunction query, @com.legend.base.Nullable String given, LiteV1Api.Plans plans) {
        com.legend.TypedQuery typed = com.legend.Compiler.query(ctx, query);
        String runtime = typed.runtime(given);
        return "{\"plan\":" + com.legend.executionplan.PlanJson.write(com.legend.planner.HostPlans.of(plans.plan(typed, runtime),
                typed, runtime)) + "}";
    }

    /** {@code deployment/plan}: {@code {plan, next}}, the plan that does {@code command} on {@code deployment}, the one the
     *  command line runs ({@code planner.DeploymentCommand#plan}), and what a run goes on to once it has landed. What the
     *  planner refuses of the command -- an ingest
     *  the deployment does not land, a dataset with no file, a model it cannot land as asked -- is the request's fault,
     *  in the planner's words. */
    public static String deploymentPlan(com.legend.compiler.element.ModelContext ctx, String deployment,
            com.legend.planner.DeploymentCommand command) {
        try {
            return "{\"plan\":" + com.legend.executionplan.PlanJson.write(
                    com.legend.planner.DeploymentCommand.plan(ctx, deployment, command)) + ",\"next\":"
                    + CommandRequest.write(com.legend.planner.DeploymentCommand.next(ctx, deployment, command),
                            com.legend.planner.DeploymentCommand.toldByRow(ctx, deployment, command)) + "}";
        } catch (IllegalArgumentException e) {
            throw new LiteV1Api.MalformedRequest(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@code deployment/rights}: {@code {says, accounts}}, what each account of {@code deployment} needs a right to, for
     *  whoever gives rights in its database ({@code planner.NeededRights}): text, of which nothing here or anywhere in lite is
     *  run. A deployment that no deploy would be made of is the request's fault. */
    public static String deploymentRights(com.legend.compiler.element.ModelContext ctx, String deployment) {
        try {
            com.legend.planner.NeededRights needed = com.legend.planner.NeededRights.of(ctx, deployment);
            List<Map<String, Object>> accounts = new java.util.ArrayList<>();
            for (com.legend.planner.NeededRights.Account a : needed.accounts()) {
                Map<String, Object> its = new java.util.LinkedHashMap<>();
                its.put("account", a.does());
                its.put("by", a.by());
                its.put("when", a.when());
                its.put("notes", a.notes());
                its.put("rights", a.rights().stream().map(r -> {
                    Map<String, Object> right = new java.util.LinkedHashMap<>();
                    right.put("object", r.object());
                    right.put("right", r.right());
                    right.put("why", r.why());
                    right.put("statement", r.statement());
                    return right;
                }).toList());
                accounts.add(its);
            }
            Map<String, Object> answer = new java.util.LinkedHashMap<>();
            answer.put("says", needed.says());
            answer.put("accounts", accounts);
            return Json.toCompact(answer);
        } catch (IllegalArgumentException e) {
            throw new LiteV1Api.MalformedRequest(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@code rule/query}: {@code {query, runtime, rules}}, the data quality rule {@code rule} as a query to plan and run
     *  as any other on {@code runtime}, the place its own query names or the {@code deployment} asked: a row for each of
     *  {@code rules} with the count of its breaks, or up to {@code rows} breaks of each, every one with the count of them
     *  all ({@code validation.DataQualityQuery}). A rule that names no place and is given none, or names one and is given
     *  another, is the request's fault. */
    public static String ruleQuery(com.legend.compiler.element.ModelContext ctx, String rule, long rows,
            @com.legend.base.Nullable String deployment) {
        try {
            com.legend.planner.RuleCheck check = com.legend.planner.RuleCheck.of(ctx, rule, rows, deployment);
            return "{\"query\":" + com.legend.Compiler.parseQueryJson(check.query()) + ",\"runtime\":"
                    + Json.toCompact(check.runtime()) + ",\"rules\":" + Json.toCompact(check.rules())
                    + (check.counts() == null ? "" : ",\"counts\":" + com.legend.Compiler.parseQueryJson(check.counts())) + "}";
        } catch (IllegalArgumentException e) {
            throw new LiteV1Api.MalformedRequest(String.valueOf(e.getMessage()), e);
        }
    }

    /**
     * {@code query/run}: {@code {model, query, runtime?, format, params?}}, the query planned and run by {@code runner}
     * on {@code runtime}, or where the query says when none is given, its parameters' values read by their declared types ({@link #values}) and bound at run. {@code format} is {@code
     * json} ({@code {shape, columns, rows}}, {@code result.TypedRowsWriter}) or {@code arrow} (one Arrow IPC stream of
     * typed columns, {@code result.ArrowWriter}): the caller's ask, never a guess -- required, a request without it
     * refused by name, kind {@code request} (spec §4; the orchestrator's ruling of 2026-11-17: until then it defaulted
     * to json, G7). Either format answers the run's id beside it, the header {@link #EXECUTION_HEADER}: the id each of
     * the run's statements binds, so the caller finds the run in the database's own log (the one-edition program's L7,
     * census C35, the user's ruling of 2026-12-03, "Yes on run id": the id a fact of every answer). Either answer is
     * written to {@code response} as the run makes it, its id the response's header ({@link TypedRows}, {@link
     * ShapedArrow}, {@link LiteV1Api.Response}: the Arrow answer since the Arrow data path's P0, 2026-12-07; the JSON
     * answer since the serving path's step 5, 2026-12-14, the owner's ruling of 2026-12-09 on #165, one streaming mode
     * for every answer -- until then each was held whole, the JSON built as a tree of every cell and printed once the
     * run ended).
     */
    public static Answer queryRun(String body, Runner runner, Models models, LiteV1Api.Response response) {
        var streamed = new java.util.concurrent.atomic.AtomicReference<Told>();
        Answer answered = LiteV1Api.answer(() -> {
            LiteV1Api.Request request = LiteV1Api.read(body, "a query/run request", Set.of("params", "runtime"),
                    "model", "query", "format");
            com.legend.protocol.spec.LambdaFunction query = LiteV1Api.lambda(request, "query");
            String given = request.has("runtime") ? LiteV1Api.text(request, "runtime") : null;
            Map<String, Object> values = values(query,
                    request.has("params") ? LiteV1Api.object(request, "params") : new Json.Obj(new java.util.LinkedHashMap<>()));
            Format format = spelled(Format.class, LiteV1Api.text(request, "format"),
                    "a query runs in the format json or arrow");
            return models.with(LiteV1Api.text(request, "model"), ctx -> {
                com.legend.TypedQuery typed = com.legend.Compiler.query(ctx, query);
                Told told = switch (format) {
                    case JSON -> new TypedRows(response);
                    case ARROW -> new ShapedArrow(response);
                };
                streamed.set(told);
                try {
                    runner.run(typed, typed.runtime(given), values, new com.legend.result.Output.Rows(told));
                    java.util.Objects.requireNonNull(told.execution(), "the run told its answer no execution");
                    // the run ended, every statement of it: the answer said whole (step 7)
                    told.whole();
                } catch (java.io.IOException e) {
                    throw response.unwritten(e);
                }
                return "";
            });
        });
        if (answered.status() != 200) {
            Told told = streamed.get();
            if (told != null) {
                // a run that failed once its answer began: the answer says so at its end, then is cut (step 7)
                told.failed(answered);
            }
            return answered;
        }
        return Answer.written();
    }

    /**
     * The run's parameter values ({@code params}, by name) read by the query's own declaration of each -- its type, the
     * declarations its plan carries -- as its Pure type's Java value, the form {@code exec.PlanParameters} checks and
     * binds: an Integer a {@code Long} (the 64-bit range), a Float a {@code Double}, a Decimal a {@code BigDecimal} (its
     * digits, as text or as a number), a Number any of those three, a Boolean a {@code Boolean}, a String a
     * {@code String}, a StrictDate a {@code LocalDate} (its text, {@code YYYY-MM-DD}), a DateTime a {@code LocalDateTime}
     * (its ISO 8601 text in UTC, {@code YYYY-MM-DD[T ]HH:MM[:SS[.fffffffff]][Z]}), a Date either, an enumeration's value
     * its name; a list its values; JSON null none. A value of a JSON kind its type is not is refused by name, kind
     * {@code parameters}; whether a value is one its parameter takes (an enumeration's names, a list's size) is the run's
     * ({@code PlanParameters.check}). A value for no declared parameter is ignored, as the run ignores one. Each
     * declaration is the query's as its reader read it (2026-12-16, the one-pass reader's follow-ups: until then its
     * JSON, read a second time here): a type its older JSON names by its {@code class} is that type.
     */
    static Map<String, Object> values(com.legend.protocol.spec.LambdaFunction query, Json.Obj params) {
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        for (com.legend.protocol.spec.Variable p : query.parameters()) {
            String name = p.name();
            Json.Node value = params.fields().get(name);
            if (value == null) {
                continue;
            }
            com.legend.protocol.TypeExpression declared = p.type();
            if (declared == null) {
                throw new com.legend.error.InvalidParameters(List.of("parameter '" + name + "' declares no type: a query's"
                        + " parameters are typed ({" + name + ": String[1]|...})"));
            }
            String type = declared instanceof com.legend.protocol.TypeExpression.NameRef n ? n.name()
                    : declared instanceof com.legend.protocol.TypeExpression.Generic g ? g.name() : null;
            if (type == null) {
                // a relation's type, or a function's: no value of a run's params is one
                throw new com.legend.error.InvalidParameters(List.of("parameter '" + name + "' is of a type no path"
                        + " names, and a run's params give values of named types"));
            }
            out.put(name, value instanceof Json.Arr list
                    ? list.items().stream().map(v -> value(name, type, v)).toList()
                    : value(name, type, value));
        }
        return out;
    }

    private static final java.util.regex.Pattern DATE_TIME = java.util.regex.Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})[T ](\\d{2}):(\\d{2})(?::(\\d{2})(?:\\.(\\d{1,9}))?)?Z?");

    /** One value of parameter {@code name}, of Pure type {@code type}, as its Java value ({@link #values}). */
    private static @com.legend.base.Nullable Object value(String name, String type, Json.Node v) {
        if (v instanceof Json.Null) {
            return null;
        }
        Object read = switch (type) {
            case "Integer" -> v instanceof Json.Num n ? integer(name, n) : null;
            case "Float" -> v instanceof Json.Num n ? (Object) n.doubleValue() : null;
            case "Decimal" -> decimal(v);
            case "Number" -> v instanceof Json.Num n ? (n.isInteger() ? (Object) n.longValue() : n.doubleValue()) : decimal(v);
            case "Boolean" -> v instanceof Json.Bool b ? (Object) b.value() : null;
            case "StrictDate" -> v instanceof Json.Str s ? date(name, s.value()) : null;
            case "DateTime" -> v instanceof Json.Str s ? dateTime(name, s.value()) : null;
            case "Date" -> v instanceof Json.Str s
                    ? (s.value().length() == 10 ? date(name, s.value()) : dateTime(name, s.value())) : null;
            // a String, and an enumeration's value by its name (its names are the plan's to check)
            default -> v instanceof Json.Str s ? s.value() : null;
        };
        if (read == null) {
            throw new com.legend.error.InvalidParameters(List.of("parameter '" + name + "' (" + type + "): given "
                    + Json.toCompact(v) + ", which is no " + type + "'s JSON value"));
        }
        return read;
    }

    /** An Integer's value, exact in the 64-bit range (a {@code Long}); a whole number beyond it refused by name (the
     *  JSON reader keeps one exact, {@code Json.Num.ofDecimal}), a fraction no Integer's value. */
    private static @com.legend.base.Nullable Object integer(String name, Json.Num n) {
        if (n.isInteger()) {
            return n.longValue();
        }
        java.math.BigDecimal exact = n.decimalValue();
        if (exact != null && n.token() == null && exact.scale() <= 0) {
            throw new com.legend.error.InvalidParameters(List.of("parameter '" + name + "' (Integer): given "
                    + exact.toPlainString() + ", which is beyond the 64-bit range an Integer holds"));
        }
        return null;
    }

    private static @com.legend.base.Nullable Object decimal(Json.Node v) {
        return switch (v) {
            case Json.Str s -> new java.math.BigDecimal(s.value());
            case Json.Num n -> n.decimalValue() != null ? n.decimalValue()
                    : new java.math.BigDecimal(n.token() != null ? n.token() : Json.toCompact(n));
            default -> null;
        };
    }

    private static java.time.LocalDate date(String name, String text) {
        try {
            return java.time.LocalDate.parse(text);
        } catch (java.time.format.DateTimeParseException e) {
            throw new com.legend.error.InvalidParameters(List.of("parameter '" + name + "': given \"" + text + "\", which is no"
                    + " StrictDate's text (YYYY-MM-DD)"));
        }
    }

    private static java.time.LocalDateTime dateTime(String name, String text) {
        java.util.regex.Matcher m = DATE_TIME.matcher(text);
        if (!m.matches()) {
            throw new com.legend.error.InvalidParameters(List.of("parameter '" + name + "': given \"" + text + "\", which is no"
                    + " DateTime's text (its ISO 8601 text in UTC, YYYY-MM-DD[T ]HH:MM[:SS[.fffffffff]][Z])"));
        }
        String fraction = m.group(7) == null ? "" : m.group(7);
        try {
            return java.time.LocalDateTime.of(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)), Integer.parseInt(m.group(4)), Integer.parseInt(m.group(5)),
                    m.group(6) == null ? 0 : Integer.parseInt(m.group(6)),
                    fraction.isEmpty() ? 0 : Integer.parseInt((fraction + "000000000").substring(0, 9)));
        } catch (java.time.DateTimeException e) {
            throw new com.legend.error.InvalidParameters(List.of("parameter '" + name + "': given \"" + text + "\", which is no"
                    + " DateTime: " + e.getMessage()));
        }
    }

    /** {@code query/run}'s answer, written to its response as the run tells it, which says at its end how the run
     *  ended (spec section 4). */
    private sealed interface Told extends com.legend.result.ResultSink permits ShapedArrow, TypedRows {
        /** The run the answer is of, once it is told. */
        java.util.@com.legend.base.Nullable UUID execution();

        /** The run ended: the answer ended as whole. */
        void whole() throws java.io.IOException;

        /** The run failed, {@code refusal} its error: where some of the answer has gone to its client, it ends with the
         *  status, failed. Where none has (the host still holds it, {@link LiteV1Api.Response#sent}), nothing is
         *  written: the host answers the refusal whole, and an ending written into the held bytes could push them out
         *  as a 200. Where the body cannot be written (its client left, or a write failed), nothing: the cut alone
         *  says it. */
        void failed(Answer refusal);
    }

    /** The status an answer ends with: {@code {end, rows, error?}}, {@code rows} those written before the end. */
    private static String status(String end, long rows, @com.legend.base.Nullable Answer refusal) {
        Map<String, Object> status = new java.util.LinkedHashMap<>();
        status.put("end", end);
        status.put("rows", rows);
        if (refusal != null) {
            status.put("error", Json.parse(refusal.json()));
        }
        return Json.toCompact(status);
    }

    /**
     * {@code query/run}'s ARROW ANSWER (spec §4): one IPC stream of typed columns ({@code result.ArrowWriter}, the plan's
     * facts as each field's metadata), the answer's shape in the stream's metadata ({@code legend.shape}) -- what the JSON
     * answer says as {@code shape}. Written to the response as the run makes it (the Arrow data path's P0, 2026-12-07):
     * the response opened once the run tells the answer, its id the response's header. A receiver of the run's; it
     * decides nothing.
     *
     * <p>EVERY ANSWER ENDS BY SAYING WHETHER IT IS WHOLE (the serving path's step 7, D15; issue #171's proposal): after
     * Arrow's own end marker, the answer's status, one JSON object in UTF-8 -- {@code {"end":"whole","rows":N}} once
     * the run has ended, {@code {"end":"failed","rows":N,"error":{kind, message, where?, raise?}}} for a run that failed
     * once its stream began (the rows written before it; the error lite's refusal) -- and nothing after it. Arrow's
     * readers stop at the end marker and never read it (measured, {@code HOMEWORK.md} 24), so a client that does not
     * look for it reads the answer as before; one that does finds it after the last {@code ffffffff00000000} of the
     * body (UTF-8 has no {@code ff} byte). A failed answer is still cut (no terminal chunk), so a client that reads no
     * status cannot take it for whole; one that fails while the server still holds its first bytes is answered as its
     * refusal, as before. The run's id stays the response's header, so a whole answer's bytes are the same from one
     * run to the next.
     */
    static final class ShapedArrow implements Told {
        /** The stream's metadata, its shape once the run tells it. */
        private final Map<String, String> told = new java.util.LinkedHashMap<>();
        private final LiteV1Api.Response response;
        /** The response's body and its writer, once the run tells the answer and the response is opened. */
        private @com.legend.base.Nullable Opened opened;
        /** The run the answer is of, once it is told. */
        private java.util.@com.legend.base.Nullable UUID execution;
        /** The rows written so far. */
        private long rows;
        /** How far the stream went. */
        private Stage stage = Stage.OPENED;

        /** The response's body, and the writer of the stream onto it. */
        private record Opened(java.io.OutputStream body, com.legend.result.ArrowWriter writer) {
        }

        /** How far the stream went: opened (or not yet), its schema written (an ending can follow it), Arrow's end
         *  marker written, the status written. */
        private enum Stage { OPENED, FRAMED, ENDED, SAID }

        ShapedArrow(LiteV1Api.Response response) {
            this.response = response;
        }

        @Override
        public void answers(com.legend.result.Answer answer) {
            execution = answer.execution();
            told.put("legend.shape", answer.shape().name());
            try {
                java.io.OutputStream body = response.open(ARROW, Map.of(EXECUTION_HEADER,
                        answer.execution().toString()));
                opened = new Opened(body, new com.legend.result.ArrowWriter(body, told));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        private Opened opened() {
            return java.util.Objects.requireNonNull(opened, "the run told its columns before its answer");
        }

        @Override
        public void columns(List<com.legend.executionplan.ExecutionPlan.Column> columns,
                List<com.legend.result.Batch.Unit> units) throws java.io.IOException {
            opened().writer().columns(columns, units);
            stage = Stage.FRAMED;
        }

        @Override
        public void batch(com.legend.result.Batch batch) throws java.io.IOException {
            opened().writer().batch(batch);
            rows += batch.size();
        }

        @Override
        public void end() throws java.io.IOException {
            opened().writer().end();
            stage = Stage.ENDED;
        }

        @Override
        public java.util.@com.legend.base.Nullable UUID execution() {
            return execution;
        }

        /** {@inheritDoc} The status after Arrow's end marker, whole. */
        @Override
        public void whole() throws java.io.IOException {
            if (stage != Stage.ENDED) {
                throw new IllegalStateException("the run ended and its answer did not (" + stage + ")");
            }
            say("whole", null);
        }

        /** {@inheritDoc} Arrow's end marker first, if it has not gone. */
        @Override
        public void failed(Answer refusal) {
            if (stage == Stage.OPENED || stage == Stage.SAID || !response.sent()) {
                // nothing of the stream was written or none of it has gone (the refusal is answered whole), or the
                // status went already
                return;
            }
            try {
                if (stage == Stage.FRAMED) {
                    opened().writer().end();
                    stage = Stage.ENDED;
                }
                say("failed", refusal);
            } catch (java.io.IOException e) {
                // the stream is broken: the answer is cut with nothing more written
            }
        }

        private void say(String end, @com.legend.base.Nullable Answer refusal) throws java.io.IOException {
            java.io.OutputStream body = opened().body();
            body.write(status(end, rows, refusal).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            body.flush();
            stage = Stage.SAID;
        }
    }

    /**
     * {@code query/run}'s JSON ANSWER, LITE'S TYPED ROWS (spec section 4): {@code {shape, columns: [{name, type}],
     * rows: [[cell]]}}, written to the response as the run makes it by {@code result.TypedRowsWriter} (the serving
     * path's step 5, 2026-12-14, the owner's ruling of 2026-12-09 on #165, one streaming mode for every answer: until
     * then a receiver here built a tree of every cell, held whole, and the route answered its text once the run ended).
     * The response is opened once the run tells the answer, its id the response's header, as {@link ShapedArrow}'s. A
     * receiver of the run's; it decides nothing.
     *
     * <p>A whole answer ends with the brace that closes it, written once the run has ended. A run that failed once some
     * of its answer had gone ends it with the field {@code status} instead, Arrow's own record ({@link ShapedArrow}),
     * its brace never written; the answer is then cut, as Arrow's is.
     */
    static final class TypedRows implements Told {
        private final LiteV1Api.Response response;
        /** The writer, once the run tells the answer and the response is opened. */
        private com.legend.result.@com.legend.base.Nullable TypedRowsWriter writer;
        /** The run the answer is of, once it is told. */
        private java.util.@com.legend.base.Nullable UUID execution;
        /** Whether the run told the answer's end: a run that returns without it is refused by name, as the answer built
         *  whole refused it until the serving path's step 5 (its words, "the run ended without telling its answer's
         *  rows"). */
        private boolean ended;
        /** The rows written so far. */
        private long rows;
        /** Whether the answer's last brace was written, or tried: nothing follows it. */
        private boolean said;

        TypedRows(LiteV1Api.Response response) {
            this.response = response;
        }

        @Override
        public void answers(com.legend.result.Answer answer) {
            execution = answer.execution();
            try {
                writer = new com.legend.result.TypedRowsWriter(response.openText("application/json",
                        Map.of(EXECUTION_HEADER, answer.execution().toString())), answer.shape());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }

        private com.legend.result.TypedRowsWriter writer() {
            return java.util.Objects.requireNonNull(writer, "the run told its columns before its answer");
        }

        @Override
        public void columns(List<com.legend.executionplan.ExecutionPlan.Column> columns,
                List<com.legend.result.Batch.Unit> units) throws java.io.IOException {
            writer().columns(columns, units);
        }

        @Override
        public void batch(com.legend.result.Batch batch) throws java.io.IOException {
            writer().batch(batch);
            rows += batch.size();
        }

        @Override
        public void end() throws java.io.IOException {
            writer().end();
            ended = true;
        }

        @Override
        public java.util.@com.legend.base.Nullable UUID execution() {
            return execution;
        }

        @Override
        public void whole() throws java.io.IOException {
            if (!ended) {
                throw new IllegalStateException("the run ended without telling its answer's rows");
            }
            said = true;
            writer().whole();
        }

        @Override
        public void failed(Answer refusal) {
            if (said || !response.sent()) {
                return;
            }
            try {
                writer().failed(status("failed", rows, refusal));
            } catch (java.io.IOException e) {
                // the body is broken: the answer is cut with nothing more written
            }
        }
    }
}
