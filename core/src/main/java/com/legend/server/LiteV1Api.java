// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;


import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.ProtocolReader;
import com.legend.protocol.PureComposer;
import com.legend.protocol.spec.LambdaFunction;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Supplier;

/**
 * legend-lite's OWN API, v1 (lite's API v1 spec, docs/records/lite-api-v1-2026-11-17.md; the user's go of 2026-11-17):
 * the server binding's router, one POST per operation at {@code /api/lite/v1/<operation>} ({@link #route}) -- the
 * model's and the query's operations ({@link LiteV1Planning}), the model actions ({@link ModelChanges}: DataCube's
 * Create a Class…, an Association…, a Data Space…) and {@code #TS}'s two ({@link #tsItemOf}, {@link #tsStatement}),
 * every binding's one road ({@link #operate}) --
 * and lite's ONE error shape, {@code {kind, message, where?, raise?}} ({@link Kind}, {@link Refusal}, {@link #refusal}:
 * the classifier every binding reads). legend-engine's {@code pure/v1} routes and their envelope are the edge's
 * ({@code com.legend.edge.PureV1Routes}, {@code com.legend.edge.EngineEnvelope}), which depends on this kit -- its
 * {@link Answer}, {@link #request}, {@link Runner} and {@link Models} -- never the reverse (G5). Each call is a pure
 * function of its request -- text in, a status and JSON out -- so it is tested without HTTP.
 *
 * <p>THE PLAN SIDE ({@code //core:lite_v1}): no database and no driver; a query's run is the host's, handed in.
 */
public final class LiteV1Api {

    private LiteV1Api() {
    }

    /** An answer: HTTP status, a body, and its media type ({@code application/json} unless said). */
    public record Answer(int status, String json, String contentType, byte @com.legend.base.Nullable [] bytes,
            Map<String, String> headers) {
        public Answer {
            headers = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(headers));
        }

        public Answer(int status, String json) {
            this(status, json, "application/json");
        }

        public Answer(int status, String json, String contentType) {
            this(status, json, contentType, null, Map.of());
        }

        // (bytes(status, bytes, contentType, headers), a binary answer's factory: deleted 2026-12-07 with the held
        // Arrow answers it made, the Arrow data path's P0 -- a binary answer is the canonical constructor's, its json
        // empty)

        /** The answer of a route that wrote its body to its {@link Response}: a 200 with no body of its own (the Arrow
         *  data path's P0, 2026-12-07). */
        public static Answer written() {
            return new Answer(200, "", "", null, Map.of());
        }

        /** Whether this is {@link #written}'s answer: a 200 with no body, no media type and no headers of its own. */
        public boolean isWritten() {
            return status == 200 && json.isEmpty() && bytes == null && contentType.isEmpty() && headers.isEmpty();
        }

        /** The body as bytes: the binary body, else the text as UTF-8. */
        public byte[] body() {
            return bytes != null ? bytes : json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
    }

    /**
     * WHERE A STREAMED ANSWER IS WRITTEN (the Arrow data path's P0, docs/ARROW_DATA_PATH_PLAN_2026_12_06.md section 4,
     * 2026-12-07): a route whose answer is a stream ({@code query/run} and legend-engine's execute, in Arrow since P0
     * and in JSON since the serving path's step 5, 2026-12-14) opens its response once -- a 200, its media type and
     * headers -- writes its body as the run makes it, and answers {@link Answer#written}. What the client sees is the
     * host's: the server holds the body's first bytes, so a failure before they go is answered as any refusal and a
     * small body keeps its length; a failure after they go cuts the answer short, with no terminal chunk. A host that
     * holds whole answers ({@link Buffered}) hands the body back whole: a text body (a JSON answer, {@link #openText}:
     * the serving path's step 5, 2026-12-14) as its text, any other as its bytes. The stream is the host's: a route
     * never closes it. A host's response is a class of the product's (the server's, {@link Buffered}): one the
     * compatibility edge made would be a hook (AGENTS.md, the one-seam goal).
     */
    public abstract static class Response {

        /** The body, opened once, under a 200, {@code contentType} and {@code headers}. */
        public abstract java.io.OutputStream open(String contentType, Map<String, String> headers)
                throws java.io.IOException;

        /** The body opened as text, under a 200, {@code contentType} and {@code headers}: a JSON answer's, written as
         *  the run makes it (the serving path's step 5, the owner's ruling of 2026-12-09 on #165, one streaming mode
         *  for every answer). A stream's host encodes it in UTF-8 onto {@link #open}'s body; a host that holds whole
         *  answers keeps it as the text it is ({@link Buffered}). */
        public java.io.Writer openText(String contentType, Map<String, String> headers) throws java.io.IOException {
            return new java.io.OutputStreamWriter(open(contentType, headers), java.nio.charset.StandardCharsets.UTF_8);
        }

        /** The control of the run this request starts, asked once its body is read and when its run starts, the same
         *  however often it is asked: the server's request's ({@code Exchange#runControl}: the transport stops the run
         *  at its deadline, when its client leaves, or when the server stops), or, for a host with no transport, one
         *  nobody holds. Both doors ask it here, lite's and a mounted module's, legend-engine's, which is handed no
         *  exchange, only its answer's response (the serving path's D29, ruled 2026-12-13). */
        public abstract com.legend.base.RunControl control();

        /** What a route throws where a write of its answer failed: the run's stop, where its control was stopped (its
         *  client gone, its deadline passed), else the failure itself. */
        public final RuntimeException unwritten(java.io.IOException failed) {
            com.legend.base.RunControl.Stopped stopped = control().stoppedBy(failed);
            return stopped != null ? stopped : new java.io.UncheckedIOException(failed);
        }

        /** Whether any of the opened body has gone to the client. Until some has, the host still answers a failure
         *  as its refusal, so a stream that failed writes no ending into what is held (the serving path's step 7;
         *  the audit of PR #300, S1, 2026-12-15: the ending, written into the held bytes, could push them out as a
         *  200 where the refusal was owed). No, for a host that holds whole answers. */
        boolean sent() {
            return false;
        }
    }

    /** A response held whole in memory: the answer of a host with no stream of its own (HTTP/1.0's client, the
     *  browser's edge, the in-process hosts and the tests), the same writer writing into a buffer (the serving path's
     *  step 5): its body handed back as the answer's text, where the route opened it as text, or as its bytes. */
    public static final class Buffered extends Response {
        private final java.io.ByteArrayOutputStream body = new java.io.ByteArrayOutputStream();
        /** A text body, held as the text the route wrote: no encoding into bytes and back. */
        private final java.io.StringWriter text = new java.io.StringWriter();
        /** How the body was opened, once it is. */
        private @com.legend.base.Nullable Opened opened;
        /** The run's control, made at the first {@link #control} and held, so every ask is answered the same. */
        private final java.util.concurrent.atomic.AtomicReference<com.legend.base.RunControl> control =
                new java.util.concurrent.atomic.AtomicReference<>();

        /** A body's media type and headers, and whether it is text. */
        private record Opened(String contentType, Map<String, String> headers, boolean text) {
        }

        /** {@inheritDoc} One nobody holds: this host has no transport to stop a run (the browser's edge, the tests). The
         *  server holds an HTTP/1.0 client's answer whole in one of these, and answers the exchange's control itself
         *  ({@code LegendHttpServer.HeldWhole}). */
        @Override
        public com.legend.base.RunControl control() {
            return control.updateAndGet(held -> held != null ? held : new com.legend.base.RunControl());
        }

        @Override
        public java.io.OutputStream open(String contentType, Map<String, String> headers) {
            opened(new Opened(contentType, headers, false));
            return body;
        }

        @Override
        public java.io.Writer openText(String contentType, Map<String, String> headers) {
            opened(new Opened(contentType, headers, true));
            return text;
        }

        private void opened(Opened how) {
            if (opened != null) {
                throw new IllegalStateException("an answer's body is opened once");
            }
            opened = how;
        }

        /** {@code routed}, the route's answer, with the body written to this response where the route wrote one: a
         *  refusal stands (the held body dropped); a route that answered {@link Answer#written} with no body opened, or
         *  opened one and answered a body of its own too, is refused by name (G7: neither is guessed at). */
        public Answer answer(Answer routed) {
            Opened how = opened;
            if (how == null) {
                if (routed.isWritten()) {
                    throw new IllegalStateException("a route answered that it wrote its body, and opened none");
                }
                return routed;
            }
            if (routed.status() != 200) {
                return routed;
            }
            if (!routed.isWritten()) {
                throw new IllegalStateException("a route wrote a body and answered a body of its own too");
            }
            return how.text() ? new Answer(200, text.toString(), how.contentType(), null, how.headers())
                    : new Answer(200, "", how.contentType(), body.toByteArray(), how.headers());
        }
    }

    /**
     * A request body's JSON. A query built as protocol JSON nests a few levels per chained
     * function, so the default limit (64, sized for configuration files) would refuse a long
     * cube query; and a request may carry a whole model as data (legend-engine's {@code PureModelContextData}, read at
     * the edge by {@code com.legend.edge.ModelInput}: J40.ModelInput, moved 2026-11-18), which nests as deep as a
     * model's own JSON -- the bound {@code ModelReader} reads a model's text at (4096; 2026-10-21, the independent
     * audit: at 1024 a model compiled as text and was refused as data). It still bounds a hostile body.
     */
    static final Json.Config REQUEST = new Json.Config(4096);

    /**
     * How a host runs an execute: the query this API compiled, planned and run by the host's door (legend-lite's
     * server hands in its product door, {@code Execution.runOnProjectDatabases} under its file fence:
     * {@code ConnectionResolver.runner(sources)}, its startup settings' folders; {@code ConnectionResolver.RUNNER} is the
     * library's, any file),
     * its rows written in the output this API names ({@code Output.Rows} with the edge's receiver, {@code edge.EngineAnswers}: the engine's
     * formats, their envelope's facts read from the query before the run; the writer is made by the result library from
     * the plan before any statement runs, so an answer the engine's API has no form for is refused before a program's
     * writes land; until 2026-11-09 a factory the run called back). This API compiles and writes; it plans
     * and runs nothing of an execute itself (slice 5, 2026-11-09: its own plan-then-run is gone -- the user's question,
     * "why can't v1 call the same door directly?"; this library ships in the WebAssembly and native planners too, which
     * have no database, so the door is handed in).
     */
    @FunctionalInterface
    public interface Runner {
        void run(com.legend.TypedQuery query, String runtime, com.legend.result.Output output)
                throws java.io.IOException;
    }

    /**
     * How a host compiles a request's model given as text, for one use: by default compiled for it alone (a server holds
     * nothing: a request has no holder); a host that holds models answers over the one it holds for that text, compiled
     * no more ({@code HeldModels.withText}). The answer is the same either way -- a held model is a function of its
     * text alone -- only its time differs.
     */
    public interface Models {
        <T> T with(String text, java.util.function.Function<com.legend.compiler.element.ModelContext, T> use);

        /** Each use compiles its text. */
        Models COMPILED = new Models() {
            @Override
            public <T> T with(String text, java.util.function.Function<com.legend.compiler.element.ModelContext, T> use) {
                return use.apply(com.legend.Compiler.compileModel(text));
            }
        };
    }

    /** How a binding plans a query on a runtime: the plan its own run runs -- the server's
     *  {@code TypedQuery::projectPlan} (its project databases), the tab's {@code TypedQuery::executionPlan}. */
    @FunctionalInterface
    public interface Plans {
        com.legend.executionplan.ExecutionPlan plan(com.legend.TypedQuery query, @com.legend.base.Nullable String runtime);
    }

    /**
     * ONE OPERATION OF LITE'S API BY ITS PATH ({@code /api/lite/v1/<operation>}, lite's API v1 spec §2; the user's go of
     * 2026-11-17), as the server routes it: {@code query/run} through {@code runner} ({@link LiteV1Planning#queryRun}),
     * every other operation through {@link #operate}, its failure answered as lite's refusal ({@link #answer}). The
     * server compiles a model by {@code models} and plans on its project databases ({@code TypedQuery::projectPlan}). A
     * streamed answer's body is written to {@code response} as the run makes it (the Arrow data path's P0, 2026-12-07:
     * the server's {@code LegendHttpServer.Streamed}; a host that holds whole answers passes a {@link Buffered}).
     */
    public static Answer route(String path, String body, LiteV1Planning.Runner runner, Models models,
            Response response) {
        return switch (path) {
            case "/api/lite/v1/query/run" -> LiteV1Planning.queryRun(body, runner, models, response);
            default -> answer(() -> operate(path, body, models, com.legend.TypedQuery::projectPlan));
        };
    }

    /**
     * THE ONE ROAD OF EVERY BINDING (spec §5: each binding a thin layer over the same product operation): an operation
     * by its path, its request's JSON in, its answer's JSON out, or the failure {@link #refusal} classifies -- the
     * server's route ({@link #route}) and the browser's exports (planner.Boundary, with its held models and
     * {@code TypedQuery::executionPlan}) call this one method. Each request is closed ({@link #read}); a model given as
     * text is compiled by {@code models}; a query is planned by {@code plans}. A path that names no operation is refused
     * by name, kind {@code request}; {@code query/run} is a host's (it runs), never this. The paths are written out, one
     * case each, as the server's surface census reads them ({@code PlannerSurfaceTest}).
     */
    public static String operate(String path, String request, Models models, Plans plans) {
        return switch (asked(path, request, plans)) {
            case Asked.Answered a -> a.json();
            case Asked.OnModel m -> models.with(m.text(), m.use());
        };
    }

    /** An operation, its request read: answered already, or what it does with the model its request gives as text. */
    private sealed interface Asked {

        record Answered(String json) implements Asked {
        }

        record OnModel(String text, java.util.function.Function<com.legend.compiler.element.ModelContext, String> use)
                implements Asked {
        }
    }

    private static Asked onModel(Request in,
            java.util.function.Function<com.legend.compiler.element.ModelContext, String> use) {
        return new Asked.OnModel(text(in, "model"), use);
    }

    /** The operation at {@code path}, its request read. */
    private static Asked asked(String path, String request, Plans plans) {
        String body = request;
        return switch (path) {
            case "/api/lite/v1/model/check" -> {
                Request in = read(body, "a model/check request", java.util.Set.of(), "model");
                yield new Asked.Answered(LiteV1Planning.modelCheck(text(in, "model")));
            }
            case "/api/lite/v1/model/elements" -> {
                Request in = read(body, "a model/elements request", java.util.Set.of("kinds"), "model");
                yield new Asked.Answered(LiteV1Planning.modelElements(text(in, "model"), in.has("kinds") ? texts(in,
                        "kinds") : null));
            }
            case "/api/lite/v1/query/parse" -> {
                Request in = read(body, "a query/parse request", java.util.Set.of(), "text");
                yield new Asked.Answered(LiteV1Planning.queryParse(text(in, "text")));
            }
            case "/api/lite/v1/query/print" -> {
                Request in = read(body, "a query/print request", java.util.Set.of("style"), "query");
                // refused in the order it was when the query was a tree (PR #324's audit, S1): a query that is no JSON
                // object, then the style, and only then the query read
                int query = objectAt(in, "query");
                PureComposer.Style style = LiteV1Planning.printStyle(in.has("style") ? text(in, "style") : "pretty");
                yield new Asked.Answered(LiteV1Planning.queryPrint(ProtocolReader.lambda(in.body, query, REQUEST), style));
            }
            case "/api/lite/v1/query/type" -> {
                Request in = read(body, "a query/type request", java.util.Set.of(), "model", "query");
                LambdaFunction query = lambda(in, "query");
                yield onModel(in, ctx -> LiteV1Planning.queryType(ctx, query));
            }
            case "/api/lite/v1/query/plan" -> {
                Request in = read(body, "a query/plan request", java.util.Set.of("runtime"), "model", "query");
                LambdaFunction query = lambda(in, "query");
                String runtime = in.has("runtime") ? text(in, "runtime") : null;
                yield onModel(in, ctx -> LiteV1Planning.queryPlan(ctx, query, runtime, plans));
            }
            case "/api/lite/v1/deployment/plan" -> {
                Request in = read(body, "a deployment/plan request", java.util.Set.of(), "model", "deployment", "command");
                String deployment = text(in, "deployment");
                com.legend.planner.DeploymentCommand command = CommandRequest.read(object(in, "command"));
                yield onModel(in, ctx -> LiteV1Planning.deploymentPlan(ctx, deployment, command));
            }
            case "/api/lite/v1/deployment/rights" -> {
                Request in = read(body, "a deployment/rights request", java.util.Set.of(), "model", "deployment");
                String deployment = text(in, "deployment");
                yield onModel(in, ctx -> LiteV1Planning.deploymentRights(ctx, deployment));
            }
            case "/api/lite/v1/rule/query" -> {
                Request in = read(body, "a rule/query request", java.util.Set.of("rows", "deployment"), "model", "rule");
                String rule = text(in, "rule");
                long rows = in.has("rows") ? whole(in, "rows") : 0;
                String deployment = in.has("deployment") ? text(in, "deployment") : null;
                yield onModel(in, ctx -> LiteV1Planning.ruleQuery(ctx, rule, rows, deployment));
            }
            case "/api/lite/v1/model/createClass" -> new Asked.Answered(
                    Json.toCompact(ModelChanges.createClass(requestObject(body, "a model action's request"))));
            case "/api/lite/v1/model/createAssociation" -> new Asked.Answered(
                    Json.toCompact(ModelChanges.createAssociation(requestObject(body, "a model action's request"))));
            case "/api/lite/v1/model/createDataSpace" -> new Asked.Answered(
                    Json.toCompact(ModelChanges.createDataSpace(requestObject(body, "a model action's request"))));
            case "/api/lite/v1/ts/item" -> {
                Request in = read(body, "a ts/item request", java.util.Set.of(), "text");
                yield new Asked.Answered(tsItemOf(text(in, "text")));
            }
            case "/api/lite/v1/ts/statement" -> {
                Request in = read(body, "a ts/statement request", java.util.Set.of(), "model", "query");
                LambdaFunction query = lambda(in, "query");
                yield onModel(in, ctx -> tsStatement(ctx, query));
            }
            // every other path, in lite's own words (B7, the orchestrator's ruling (3) of 2026-11-17: the product names
            // nothing engine-shaped, not even its paths' prefix; with the edge mounted, the edge serves legend-engine's)
            default -> throw new MalformedRequest("no such legend-lite API: " + path);
        };
    }

    /** A request body's JSON object, else an {@code IllegalArgumentException}: the edge's reading of legend-engine's
     *  requests (its envelope names the exception, byte for byte); lite's own read through {@link #read}. */
    public static Json.Obj request(String body) {
        Json.Node n = Json.parse(body, REQUEST);
        if (n instanceof Json.Obj o) {
            return o;
        }
        throw new IllegalArgumentException("the request body is not a JSON object");
    }

    /** {@code body} as lite's request, a JSON object, else refused by name, kind {@code request}. */
    static Json.Obj requestObject(String body, String what) {
        try {
            return request(body);
        } catch (IllegalArgumentException e) {
            throw new MalformedRequest(what + " is not a JSON object: " + e.getMessage(), e);
        }
    }

    /** {@code ts/statement}'s answer over a model compiled ({@code {"statement": text}} or {@code {"refused": why}}; D12,
     *  Show #TS; upstream has no #TS): a query of {@code #TS} over grids -- the lambda's protocol JSON, each grid bound
     *  by {@code let} and the island reading it -- as the one statement a person would write, each grid a flat source
     *  named by WITH ({@link com.legend.protocol.ts.TsShow}), refused where a grid's relation has no flat form yet. The
     *  model's compiler answers the type a calculated column's {@code +} reads (A6, 2026-11-03). The route's own Java,
     *  which the tab's export asks too (planner.Boundary.jsonToTs; the edge audit's H2, 2026-11-17). */
    public static String tsStatement(com.legend.compiler.element.ModelContext ctx, LambdaFunction lambda) {
        // the island's text read through the parse door, which asks the run's wall (C5-J's last round, 2026-11-15)
        com.legend.protocol.ts.TsShow.Shown shown = com.legend.protocol.ts.TsShow.of(
                lambda, tsTypes(ctx), com.legend.door.Parse::tsIsland);
        return Json.toCompact(shown.statement() != null ? Map.of("statement", shown.statement())
                : Map.of("refused", java.util.Objects.requireNonNull(shown.refused())));
    }

    /** {@code ts/item}'s answer for one item's {@code text} (A3 step 2, docs/TS_A3_ONE_READER_PLAN_2026_11_03.md;
     *  upstream has no #TS): one #TS item as a formula box holds a series, read by core's parser -- the one reader
     *  ({@link com.legend.protocol.ts.TsParser#item}, through the parse door {@code door.Parse.tsItem}):
     *  {@code {"text": canonical, "item": {alias, expr}}}, the item's tree as data ({@link TsTree}), or
     *  {@code {"error": {message, line, column}}} where the text is no item -- the box's answer, never a failed
     *  request. The route's own Java, which the tab's export asks too (planner.Boundary.tsItem; the edge audit's H2). */
    public static String tsItemOf(String text) {
        Map<String, Object> out = new LinkedHashMap<>();
        try {
            // read through the parse door, which asks the run's wall (C5-J's last round, 2026-11-15)
            com.legend.protocol.ts.TsAst.Line line = com.legend.door.Parse.tsItem(text);
            // both made before either is answered: an item whose tree is refused (a parameter, $A) is an error alone,
            // never a text with no tree (item 11b, 2026-11-07: the tile read the text and found no tree)
            String printed = com.legend.protocol.ts.TsPrinter.print(line);
            Map<String, Object> tree = TsTree.of(line);
            out.put("text", printed);
            out.put("item", tree);
        } catch (com.legend.protocol.sql.SqlTranslationException e) {
            Map<String, Object> error = new LinkedHashMap<>();
            error.put("message", e.getMessage());
            error.put("line", e.line());
            error.put("column", e.column());
            out.put("error", error);
        }
        return Json.toCompact(out);
    }

    /**
     * Show #TS's types over {@code ctx} ({@link com.legend.protocol.ts.TsShow.Types}): a column of a query's relation
     * typed as the compiler types it, read off the query's result -- the compiler's answer, never the printer's.
     */
    public static com.legend.protocol.ts.TsShow.Types tsTypes(com.legend.compiler.element.ModelContext ctx) {
        return (query, column) -> {
            for (com.legend.compiler.element.type.Type.Column c : com.legend.plan.PureSpelling.relationColumns(com.legend.Compiler
                    .query(ctx, query).resultType())) {
                if (c.name().equals(column)) {
                    return com.legend.plan.PureSpelling.typePath(c.type());
                }
            }
            throw new IllegalStateException("the relation has no column " + column);
        };
    }

    // ---------------------------------------------------------------------
    // Plumbing
    // ---------------------------------------------------------------------

    /** A {@code PureModelContextText}'s code, for the routes that read a model's text itself (the host and the
     *  model-change routes); any other model context is refused there. legend-engine's routes that compile a model read
     *  its data too ({@code com.legend.edge.ModelInput}, the edge's since 2026-11-18, J40.ModelInput; 2026-10-21, the
     *  independent audit: this said no reader was built). */
    public static String modelText(Json.Obj model) {
        String type = model.getStringOr("_type", "");
        if (!"text".equals(type)) {
            throw new IllegalArgumentException("a model of _type '" + type + "': this route reads a model's text "
                    + "(PureModelContextText, {\"_type\":\"text\",\"code\":...})");
        }
        return model.getString("code");
    }


    /**
     * LITE'S ERROR KINDS (lite's API v1 spec §3, the audit's J18, 2026-11-17): every refusal, on every binding, is one of
     * these, written {@code {kind, message, where?, raise?}} ({@link Refusal}). Over HTTP the status follows the kind:
     * 400 for parse, compile, unsupported, request and parameters; 422 for data; 500 for internal. There is no
     * {@code PARSER}/{@code COMPILATION}, no {@code code: -1}, no {@code status: "error"} and no {@code errorType} in the
     * product: legend-engine's envelope is the edge's ({@code com.legend.edge.EngineEnvelope}).
     */
    public enum Kind {
        /** The text does not parse. */
        PARSE(400, "parse"),
        /** The model or the query does not type or compile. */
        COMPILE(400, "compile"),
        /** A construct lite refuses by name (not yet, or by a ruling). */
        UNSUPPORTED(400, "unsupported"),
        /** A run's raise: division by zero, an index out of bounds, ... (its kind in {@link Refusal#raise}). */
        DATA(422, "data"),
        /** A run's parameter values: one missing, or one its declared type does not take (the caller's values). */
        PARAMETERS(400, "parameters"),
        /** The request itself is malformed: a key it does not read or lacks, a value of the wrong kind. */
        REQUEST(400, "request"),
        /** A saved query or saved page the request names does not exist (the user, 2026-11-17 ~23:31; spec §3). */
        NOT_FOUND(404, "notFound"),
        /** A run stopped at its deadline before its answer began (the serving path's step 3, 2026-12-12; D9 of its
         *  plan, ruled 2026-12-13): {@code --run-deadline}. A 504, as gRPC's {@code DEADLINE_EXCEEDED} is mapped. */
        DEADLINE(504, "deadline"),
        /** A run stopped because the server is stopping (step 3, D9): a 503, as {@code UNAVAILABLE} is. */
        STOPPING(503, "stopping"),
        /** A run stopped because its client is gone (step 3, D9): no client reads it; a 499, the status servers log for
         *  a client that closed its request, so the request's log line says so. */
        GONE(499, "gone"),
        /** The kept database the run needs was in another request's use past the server's wait (the serving path's
         *  step 6, D13): nothing ran; a 503 with {@code Retry-After: 1}, so a client asks again after a second. */
        BUSY(503, "busy"),
        /** The database opens as the person asking, and the request did not show who that is: nothing ran. */
        SIGN_IN(401, "signIn"),
        /** Anything else: a defect, said as one. */
        INTERNAL(500, "internal");

        private final int status;
        private final String wire;

        // each kind's word explicit (2026-11-17, notFound: lower camel, which no spelling of the constant's name gives)
        Kind(int status, String wire) {
            this.status = status;
            this.wire = wire;
        }

        /** The kind as every binding writes it: {@code parse}, {@code compile}, ..., {@code notFound}. */
        public String wire() {
            return wire;
        }

        /** The HTTP status a refusal of this kind is answered with. */
        public int status() {
            return status;
        }
    }

    /**
     * A refusal in lite's one error shape: its {@link Kind}, lite's own words, where it happened (a position, or a site)
     * where there is one, and for a {@code data} refusal alone the raise's kind, in lower camel as every wire name is
     * ({@code divideByZero}, {@code indexOutOfBounds}, ...).
     */
    public record Refusal(Kind kind, String message, @com.legend.base.Nullable String where,
            @com.legend.base.Nullable String raise) {

        /** {@code {kind, message, where?, raise?}}. */
        public String json() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("kind", kind.wire());
            out.put("message", message);
            if (where != null) {
                out.put("where", where);
            }
            if (raise != null) {
                out.put("raise", raise);
            }
            return Json.toCompact(out);
        }

        /** The refusal answered over HTTP: the kind's status, its JSON. */
        public Answer answer() {
            return new Answer(kind.status(), json());
        }

        /** {@link #answer}, telling the client to ask again after a second ({@code Retry-After: 1}): a {@code busy}
         *  refusal's, whatever the wait the request was given. */
        public Answer busyAnswer() {
            return new Answer(kind.status(), json(), "application/json", null, Map.of("Retry-After", "1"));
        }

        /** {@link #answer}, telling the client how to say who is asking: with a Kerberos ticket. */
        public Answer signInAnswer() {
            return new Answer(kind.status(), json(), "application/json", null, Map.of("WWW-Authenticate", "Negotiate"));
        }

        /** {@link #answer} to someone who said who they are, and whose ticket cannot be used: a 403, since a client told to
         *  sign in would send the same ticket again, or ask its person for a password. */
        public Answer knownAnswer() {
            return new Answer(403, json());
        }
    }

    /** A request lite cannot read: not a JSON object, a key it does not read or one it lacks, a value of the wrong kind
     *  (kind {@code request}). */
    public static final class MalformedRequest extends IllegalArgumentException {
        public MalformedRequest(String message) {
            super(message);
        }

        public MalformedRequest(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** A call's JSON, 200, or its failure as lite's refusal ({@link #refusal}); a defect is logged whole and answered as
     *  one, never a dropped connection. */
    public static Answer answer(Supplier<String> call) {
        try {
            return new Answer(200, call.get());
        } catch (RuntimeException | StackOverflowError e) {
            Refusal r = refusal(e);
            if (r.kind() == Kind.INTERNAL) {
                e.printStackTrace();
            }
            return switch (e) {
                case com.legend.error.Busy b -> r.busyAnswer();
                case com.legend.error.NotSignedIn n -> n.known() ? r.knownAnswer() : r.signInAnswer();
                default -> r.answer();
            };
        }
    }

    /** A refusal of {@code kind} in {@code message}'s words, answered. */
    public static Answer refuse(Kind kind, String message) {
        return new Refusal(kind, message, null, null).answer();
    }

    /**
     * {@code e} as lite's refusal -- THE one classifier, which every binding reads (the server's routes, and the browser
     * and Python bindings' folds): the text does not parse ({@code parse}); the model or the query does not compile
     * ({@code compile}, where its position is known); a construct refused by name ({@code unsupported}); a run's raise
     * ({@code data}, its kind in {@code raise}); a run's parameter values ({@code parameters}); a malformed request
     * ({@code request}); a run stopped by its control, by its reason ({@code deadline}, {@code stopping}, {@code gone};
     * the serving path's step 3); a kept database in another request's use past the wait its door named ({@code busy},
     * step 6: lite's own door names the server's {@code --busy-wait}); a request that did not show who is asking
     * ({@code signIn}); anything else a defect ({@code internal}, its
     * class named).
     */
    public static Refusal refusal(Throwable e) {
        if (e instanceof com.legend.parser.ParseException p) {
            return new Refusal(Kind.PARSE, String.valueOf(p.getMessage()), p.position(), null);
        }
        if (e instanceof com.legend.error.LegendCompileException c) {
            return new Refusal(c.phase() == com.legend.error.LegendCompileException.Phase.PARSE ? Kind.PARSE
                    : Kind.COMPILE, String.valueOf(c.getMessage()), c.position(), null);
        }
        if (e instanceof com.legend.error.NotImplementedException || e instanceof com.legend.sql.DialectCapability) {
            return new Refusal(Kind.UNSUPPORTED, String.valueOf(e.getMessage()), null, null);
        }
        if (e instanceof com.legend.error.DataError d) {
            return dataRefusal(d);
        }
        if (e instanceof com.legend.error.MissingParameters || e instanceof com.legend.error.InvalidParameters) {
            return new Refusal(Kind.PARAMETERS, String.valueOf(e.getMessage()), null, null);
        }
        if (e instanceof com.legend.error.NotSignedIn) {
            return new Refusal(Kind.SIGN_IN, String.valueOf(e.getMessage()), null, null);
        }
        if (e instanceof MalformedRequest) {
            return new Refusal(Kind.REQUEST, String.valueOf(e.getMessage()), null, null);
        }
        if (e instanceof com.legend.base.RunControl.Stopped stopped) {
            // why the run stopped is its control's, never the failure it met (the serving path's step 3)
            return new Refusal(switch (stopped.reason()) {
                case DEADLINE -> Kind.DEADLINE;
                case STOPPING -> Kind.STOPPING;
                case GONE -> Kind.GONE;
            }, String.valueOf(stopped.getMessage()), null, null);
        }
        if (e instanceof com.legend.error.Busy) {
            return new Refusal(Kind.BUSY, String.valueOf(e.getMessage()), null, null);
        }
        return new Refusal(Kind.INTERNAL, e.getClass().getSimpleName() + ": " + e.getMessage(), null, null);
    }

    /**
     * A run's failure as lite's refusal (spec §3; PR #118 fix round, 2026-11-18, N3, ruled by the user that day, "N3
     * okay"): a raise ({@link com.legend.error.ErrorKind#isRaise}) is {@code data}, its kind in {@code raise} and its
     * position in the query in {@code where} where it has one (amended 2026-11-21, spec section 3); the database refusing the work in its own words ({@code DATABASE_ERROR}), a load's
     * file larger than it admits ({@code FILE_TOO_LARGE}, its path in the message) and an error of no kind are
     * {@code data} with no {@code raise}; a connection that could not open or was lost ({@code CONNECTION_ERROR}) is
     * the environment, not the caller's query: {@code internal}.
     */
    private static Refusal dataRefusal(com.legend.error.DataError d) {
        String message = String.valueOf(d.getMessage());
        com.legend.error.ErrorKind kind = d.kind();
        if (kind == com.legend.error.ErrorKind.CONNECTION_ERROR) {
            return new Refusal(Kind.INTERNAL, message, null, null);
        }
        if (kind != null && kind.isRaise()) {
            // its where the raise's position in the query, as a compile refusal's is (the user's ruling of
            // 2026-11-15, "its kind and where it happened in the query"; stage B's BE, 2026-11-21: until then a site's
            // fixed text, which repeated its facts)
            return new Refusal(Kind.DATA, message, d.position(), lowerCamel(kind.name()));
        }
        return new Refusal(Kind.DATA, message, null, null);
    }

    /** {@code DIVIDE_BY_ZERO} as {@code divideByZero}: a wire name. */
    private static String lowerCamel(String constant) {
        StringBuilder out = new StringBuilder();
        boolean up = false;
        for (char c : constant.toCharArray()) {
            if (c == '_') {
                up = true;
            } else {
                out.append(up ? c : Character.toLowerCase(c));
                up = false;
            }
        }
        return out.toString();
    }

    /**
     * LITE'S REQUEST, READ ONCE (2026-12-16, the one-pass reader's follow-ups; the user: "Let's do the fixes now too";
     * docs/designs/2026-12-16-pmcd-one-pass-reader.md, amended): the body's fields, each its value's place in the text,
     * read front to back by one cursor and checked as {@code Json.parse} checks a body; each field read from its place
     * when a route asks for it ({@link LiteV1Api#text}, {@link LiteV1Api#object}, {@link LiteV1Api#lambda}). A query
     * is read once, by the lambda's reader, and is never a tree of JSON nodes, as legend-engine's routes read theirs
     * ({@code com.legend.edge.EngineRequest}).
     */
    public static final class Request {

        private final String body;
        /** The fields in the order written, each its value's place: a key written twice at its first place with its
         *  last value, as {@code Json.parse} keeps it. */
        private final Map<String, Integer> fields;
        /** Each field whose value is a string, that string: read as the fields were found, so a model's text is
         *  gone through once. */
        private final Map<String, String> strings;

        private Request(String body, Map<String, Integer> fields, Map<String, String> strings) {
            this.body = body;
            this.fields = fields;
            this.strings = strings;
        }

        /** Whether the request holds the field {@code key}. */
        public boolean has(String key) {
            return fields.containsKey(key);
        }

        /** The field {@code key}'s value: a cursor at its place; null when the request holds none. */
        private @com.legend.base.Nullable JsonCursor at(String key) {
            Integer at = fields.get(key);
            return at == null ? null : JsonCursor.at(body, at, REQUEST);
        }
    }

    /**
     * {@code body} as lite's CLOSED request: a JSON object holding every one of {@code keys} and, where given,
     * {@code optional}'s, and no other key -- anything else refused by name ({@link MalformedRequest}).
     */
    public static Request read(String body, String what, java.util.Set<String> optional, String... keys) {
        Map<String, Integer> fields = new LinkedHashMap<>();
        Map<String, String> strings = new java.util.HashMap<>();
        try {
            JsonCursor c = JsonCursor.of(body, REQUEST);
            if (c.kind() != JsonCursor.OBJECT) {
                throw new IllegalArgumentException("the request body is not a JSON object");
            }
            c.enterObject();
            for (String k; (k = c.nextKey()) != null; ) {
                fields.put(k, c.offset());
                if (c.kind() == JsonCursor.STRING) {
                    strings.put(k, c.string());
                } else {
                    strings.remove(k);
                    c.skip();
                }
            }
            c.end();
        } catch (IllegalArgumentException e) {
            // requestObject's words
            throw new MalformedRequest(what + " is not a JSON object: " + e.getMessage(), e);
        }
        java.util.Set<String> wanted = java.util.Set.of(keys);
        String holds = keys.length == 0 && optional.isEmpty() ? "none" : String.join(", ", keys) + (optional.isEmpty()
                ? "" : "; optional " + String.join(", ", new java.util.TreeSet<>(optional)));
        for (String key : fields.keySet()) {
            if (!wanted.contains(key) && !optional.contains(key)) {
                throw new MalformedRequest(what + " has no key " + key + " (it holds " + holds + ")");
            }
        }
        for (String key : keys) {
            if (!fields.containsKey(key)) {
                throw new MalformedRequest(what + " names no " + key + " (it holds " + holds + ")");
            }
        }
        return new Request(body, fields, strings);
    }

    /** {@code request}'s {@code key}, a string, else refused by name. */
    public static String text(Request request, String key) {
        String value = request.strings.get(key);
        if (value != null) {
            return value;
        }
        throw new MalformedRequest("the request's " + key + " is not a string");
    }

    /** {@code request}'s {@code key}, a whole number, else refused by name. */
    static long whole(Request request, String key) {
        JsonCursor c = request.at(key);
        if (c != null && c.kind() == JsonCursor.NUMBER && c.tree() instanceof Json.Num n && n.isInteger()) {
            return n.longValue();
        }
        throw new MalformedRequest("the request's " + key + " is not a whole number");
    }

    /** {@code request}'s {@code key}, an array of strings, else refused by name. */
    public static java.util.Set<String> texts(Request request, String key) {
        JsonCursor c = request.at(key);
        if (c != null && c.kind() == JsonCursor.ARRAY && c.tree() instanceof Json.Arr a
                && a.items().stream().allMatch(Json.Str.class::isInstance)) {
            return a.items().stream().map(s -> ((Json.Str) s).value()).collect(java.util.stream.Collectors.toSet());
        }
        throw new MalformedRequest("the request's " + key + " is not a list of strings");
    }

    /** {@code request}'s {@code key}, a JSON object, made a tree of that field alone; else refused by name. */
    public static Json.Obj object(Request request, String key) {
        JsonCursor c = request.at(key);
        if (c != null && c.kind() == JsonCursor.OBJECT) {
            return (Json.Obj) c.tree();
        }
        throw new MalformedRequest("the request's " + key + " is not a JSON object");
    }

    /** {@code request}'s {@code key}, a query: its lambda read from its place, at the request's depth limit
     *  ({@link ProtocolReader#lambda(String, int, Json.Config)}); refused by name, as {@link #object} refuses it, when
     *  it is no JSON object. */
    public static LambdaFunction lambda(Request request, String key) {
        return ProtocolReader.lambda(request.body, objectAt(request, key), REQUEST);
    }

    /** The place of {@code request}'s {@code key}, a JSON object, else refused by name, as {@link #object} refuses it. */
    private static int objectAt(Request request, String key) {
        Integer at = request.fields.get(key);
        if (at == null || request.body.charAt(at) != '{') {
            throw new MalformedRequest("the request's " + key + " is not a JSON object");
        }
        return at;
    }
}
