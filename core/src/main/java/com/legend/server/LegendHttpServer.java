package com.legend.server;

import com.legend.queries.FileCubeRecords;
import com.legend.queries.FileRecords;
import com.legend.queries.SavedCubes;
import com.legend.queries.SavedQueries;
import com.legend.json.Json;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Legend Studio Lite HTTP Server.
 *
 * <p>Its routes speak a contract of the server's own ({@link Exchange}) and name no HTTP server (the serving path's
 * step 0, docs/designs/2026-12-11-serving-path.md, signed off by the user 2026-12-12); what carries them is a
 * {@link Transport}, which the core does not name: the shipped one is Jetty's core, in a module of its own that holds
 * the server's {@code main} (the design's step 2, 2026-12-12; the JDK's built-in server until then).
 *
 * Endpoints (lite's own; phase D's D1.0b, 2026-11-12: legend-engine's routes are the edge's, a {@link Mount} the
 * shipped server mounts only when configured -- {@code --engine legend-engine}, a {@link MountProvider} found by
 * ServiceLoader; K2's server half, the user's ruling of 2026-11-18: "Product root, edge opt-in"):
 * - POST /lsp - Handle LSP JSON-RPC messages (diagnostics, completions, etc.)
 * - POST /api/lite/v1/<operation> - lite's own API, v1 ({@link LiteV1Api#route}: the model's and the query's
 *   operations, the model actions, #TS's two; {@code user} from the store)
 * - /api/lite/v1/queries - the saved queries and DataCube's saved pages ({@link SavedQueries}, {@link SavedCubes})
 * - POST /engine/diagram - a class diagram from a Pure model
 * - GET /health - Health check
 *
 * <p>The server's doors (execution plan W0.1, 2026-09-29). It binds the LOOPBACK interface unless
 * {@code LEGEND_LITE_BIND} names another address, and it refuses every request whose {@code Origin}
 * header names a page outside the allow-list (loopback origins, plus {@code LEGEND_LITE_ALLOWED_ORIGINS}).
 * A browser always sends {@code Origin} on a cross-origin POST, including a "simple" text/plain one that
 * skips the CORS preflight, so a web page elsewhere cannot drive a model's connections through this
 * server; a request with no {@code Origin} comes from a local non-browser client. The CORS answer echoes
 * the allowed origin instead of {@code *}. The raw-SQL route {@code /engine/sql} is gone.
 */
public class LegendHttpServer {

    private static final System.Logger REQUESTS = System.getLogger(Transport.REQUESTS);

    /** What carries the requests to {@link #handle} ({@link Transport}). */
    private final Transport transport;
    /** The routes, each under its path's prefix: filled where the server is made, read by {@link #handle}. */
    private final List<Route> routes = new java.util.ArrayList<>();
    private final PureLspServer lspServer;
    private final Origins origins;
    /** The saved-query store {@code --query-store DIR} names, or null (its calls are then refused). */
    private final @com.legend.base.Nullable SavedQueries queryStore;
    /** DataCube's saved pages, beside the queries ({@code DIR/dataCube}; the program's B6), or null. */
    private final @com.legend.base.Nullable SavedCubes cubeStore;
    /** The folders the server's startup settings name, to which {@code query/run}'s file: sources are fenced, none
     *  when they name none ({@link #sources}; the user's ruling of 2026-11-10): each request's runner is made from them
     *  with the request's run control ({@link LiteV1Planning#queryRun}; the edge program's H7 and lite's API v1,
     *  2026-11-17; the serving path's step 3). */
    private final String liteSources;

    /** How long a request at lite's own door waits for a database other requests hold before it is answered busy. */
    private final java.time.Duration busyWait;
    /** The server's own Kerberos key, which reads who is asking, or null ({@code --kerberos-keytab}). */
    private final @com.legend.base.Nullable KerberosKey kerberos;
    /** What gives links to send a load's file to S3 by, or null ({@code --uploads}). */
    private final @com.legend.base.Nullable UploadLinks uploads;
    /** The files people sent for their loads ({@link #FILES}). */
    private final SentFiles sent = new SentFiles(java.time.Duration.ofHours(1));
    /**
     * A module of routes the server mounts beside lite's own (phase D's D1.0b, 2026-11-12): everything under its
     * {@link #prefix}, answered by {@link #answer}. Lite's own server mounts none; the shipped binary's root, the edge's
     * ({@code com.legend.edge.EdgeServer}), mounts legend-engine's API (G5: the product names no module of the edge's).
     */
    public interface Routes {
        /** The path prefix it answers under ({@code /api/pure/v1/}). */
        String prefix();

        /** Whether it reads the request's RAW path, decoding its own segments (the saved-query store: an encoded
         *  {@code ../} stays one segment, a refused id); every other module reads the decoded path, as pure/v1's
         *  handler always did (the D part 1 audit's nit, 2026-11-15). */
        default boolean rawPath() {
            return false;
        }

        /** The answer of one request: its method, path, raw query string (or null) and body; a streamed answer's body
         *  written to {@code response} ({@link LiteV1Api.Response}: the Arrow data path's P0, 2026-12-07). */
        LiteV1Api.Answer answer(String method, String path, @com.legend.base.Nullable String rawQuery, String body,
                LiteV1Api.Response response) throws IOException;
    }

    /** What the server hands a module it mounts: its file fence and its stores. */
    public record Context(String sources, @com.legend.base.Nullable SavedQueries queryStore,
            @com.legend.base.Nullable SavedCubes cubeStore) {
    }

    /**
     * What a mount hands the server, plain data: its {@code modules}, and {@code runs}, the paths under them whose
     * routes run a query on a database (a request's decoded path starts with one). The server hands the paths on to
     * its transport, which bounds how many such requests are inside at once ({@link Transport.Binder},
     * {@link Transport.Limits#queries}: the serving path's step 2, 2026-12-12); nothing else reads them, and no route
     * is chosen by them.
     */
    public record Mounted(List<Routes> modules, List<String> runs) {
        public Mounted {
            modules = List.copyOf(modules);
            runs = List.copyOf(runs);
        }
    }

    /** The modules a server mounts, made from its {@link Context}. */
    @FunctionalInterface
    public interface Mount {
        Mounted routes(Context context);
    }

    /** Lite's own server: no module beside its own routes. */
    public static final Mount LITE = context -> new Mounted(List.of(), List.of());

    /** Lite's own routes that run a query on a database ({@link Mounted#runs}'s meaning): {@code query/run}, and a
     *  deployment's command. */
    static final List<String> RUNS = List.of("/api/lite/v1/query/run", "/api/lite/v1/deployment/run");

    /** Where a person sends a file for a load, by the SHA-256 of its bytes after this. */
    static final String FILES = "/api/lite/v1/deployment/files/";

    /** The paths answered whatever is inside, under no limit of the transport's ({@link Transport.Binder}): health,
     *  which whoever watches the server asks while every turn is taken (the serving path's step 2, D4). */
    static final List<String> ALWAYS = List.of("/health");

    /**
     * The server's routes, carried by the transport {@code transport} binds for them: the one constructor, and it
     * names no HTTP server (the serving path's step 0; since step 2, 2026-12-12, the core holds no transport at all,
     * and the constructors that took a port are gone with the JDK's server). {@code queryStore}: the directory
     * {@code --query-store DIR} names -- the saved queries in it, DataCube's saved pages in its {@code dataCube} --
     * or null, every call of the store's then refused. {@code sources}: the folders a model's file: sources may read
     * ({@link #sources}: {@code any}, {@code none}, or folders separated by the platform's path separator).
     * {@code mount}'s modules are served beside lite's own routes.
     *
     * <p>The settings are checked first, so a folder that is none refuses the start before anything is made. The
     * transport is bound last, once the routes and the mount's modules are made, because it is handed the paths that
     * run a query ({@link Mounted#runs}); until step 2 it was bound before the stores were opened.
     *
     * <p>{@code busyWait}: how long a request at lite's own door waits for a database other requests hold before it
     * is answered busy ({@code --busy-wait}, {@link #busyWait}; the serving path's D13). The wait is this door's
     * alone: a mounted module's door names none, so legend-engine's requests wait their turn (the user's ruling of
     * 2026-12-15).
     *
     * <p>{@code keytab}: the file of the server's own Kerberos key ({@code --kerberos-keytab}), or null: a connection
     * that opens as the person asking is then refused. {@code principal}: the account that key signs in as
     * ({@code --kerberos-principal}), or null: only a ticket handed on is then used. {@code uploads}: the file that says where
     * a page sends a load's files ({@code --uploads}, {@link UploadLinks}), or null: no link is then given.
     */
    public LegendHttpServer(Origins origins, java.nio.file.@com.legend.base.Nullable Path queryStore, String sources,
            Mount mount, Transport.Binder transport, java.time.Duration busyWait,
            @com.legend.base.Nullable String keytab, @com.legend.base.Nullable String principal,
            @com.legend.base.Nullable String uploads) throws IOException {
        // the folders validated once, where the server starts: a folder that is none refuses the start, never every
        // query after it (the A delta audit's 5, 2026-11-11)
        validateSources(sources);
        if (busyWait.isNegative() || busyWait.compareTo(LONGEST_BUSY_WAIT) > 0) {
            throw new IllegalArgumentException("--busy-wait must be from 0 to " + LONGEST_BUSY_WAIT.toSeconds()
                    + ", not " + busyWait);
        }
        this.busyWait = busyWait;
        this.kerberos = KerberosKey.in(keytab, principal);
        this.uploads = UploadLinks.in(uploads, java.time.Clock.systemUTC());
        this.liteSources = sources;
        this.lspServer = new PureLspServer();
        this.origins = origins;
        this.queryStore = queryStore == null ? null
                : new SavedQueries(new FileRecords(queryStore), System::currentTimeMillis);
        this.cubeStore = queryStore == null ? null
                : new SavedCubes(new FileCubeRecords(queryStore.resolve("dataCube")), System::currentTimeMillis);
        setupRoutes();
        Mounted mounted = mount.routes(new Context(sources, this.queryStore, this.cubeStore));
        for (Routes module : mounted.modules()) {
            route(module.prefix(), new ModuleHandler(module));
        }
        List<String> runs = new java.util.ArrayList<>(RUNS);
        runs.addAll(mounted.runs());
        this.transport = transport.bind(new Entry(), List.copyOf(runs), ALWAYS);
    }

    /** The wait before busy where the settings name none: 30 seconds, as long as legend-engine waits
     *  for a connection. */
    public static final java.time.Duration BUSY_WAIT = java.time.Duration.ofSeconds(30);

    /** No wait before busy is longer than this. */
    static final java.time.Duration LONGEST_BUSY_WAIT = java.time.Duration.ofHours(1);

    /** {@code --busy-wait SECONDS} as written on the command line, or {@link #BUSY_WAIT} where the settings name
     *  none (null): a whole number of seconds from 0, a request for a database in use refused at once, to 3600; any
     *  other is refused by name, where the server is made. */
    static java.time.Duration busyWait(@com.legend.base.Nullable String named) {
        if (named == null) {
            return BUSY_WAIT;
        }
        String text = named.strip();
        if (!text.matches("[+]?[0-9]{1,4}") || Long.parseLong(text) > LONGEST_BUSY_WAIT.toSeconds()) {
            throw new IllegalArgumentException("--busy-wait takes a whole number of seconds from 0 to "
                    + LONGEST_BUSY_WAIT.toSeconds() + ", not " + named);
        }
        return java.time.Duration.ofSeconds(Long.parseLong(text));
    }

    /**
     * The pages allowed to call this server: any loopback origin ({@code http[s]://localhost},
     * {@code 127.0.0.1} or {@code [::1]}, any port), plus the exact origins listed.
     */
    public static final class Origins {

        public static final Origins LOOPBACK = new Origins(java.util.Set.of());

        private static final Pattern LOOPBACK_ORIGIN = Pattern.compile(
                "https?://(localhost|127\\.0\\.0\\.1|\\[::1\\])(:[0-9]{1,5})?");

        private final java.util.Set<String> extra;

        private Origins(java.util.Set<String> extra) {
            this.extra = java.util.Collections.unmodifiableSet(new java.util.LinkedHashSet<>(extra));
        }

        /** {@code LEGEND_LITE_ALLOWED_ORIGINS}: comma-separated exact origins, e.g. {@code https://studio.example}. */
        public static Origins fromEnv(@com.legend.base.Nullable String list) {
            if (list == null || list.strip().isEmpty()) {
                return LOOPBACK;
            }
            java.util.Set<String> out = new java.util.LinkedHashSet<>();
            for (String o : list.split(",")) {
                if (!o.strip().isEmpty()) {
                    out.add(o.strip());
                }
            }
            return new Origins(out);
        }

        public boolean allows(String origin) {
            return LOOPBACK_ORIGIN.matcher(origin).matches() || extra.contains(origin);
        }
    }

    /** What answers the requests under one path. The server's own type and not {@link Transport.Handler}: a
     *  transport knows one handler, the server's ({@link #handle}), and which route answers is none of its business. */
    @FunctionalInterface
    private interface RouteHandler {
        void handle(Exchange exchange) throws IOException;
    }

    /** A handler and the prefix of the paths it answers. */
    private record Route(String prefix, RouteHandler handler) {
    }

    /** {@code handler} answers every path that starts with {@code path}, unless a longer route's prefix does too
     *  ({@link #handle}). A path that does not start with {@code /}, or one a route already has, is refused by name,
     *  the server not made (as the JDK's server refused a context: an {@link IllegalArgumentException}). */
    private void route(String path, RouteHandler handler) {
        if (!path.startsWith("/")) {
            throw new IllegalArgumentException("a route's path starts with '/', and this one does not: " + path);
        }
        for (Route r : routes) {
            if (r.prefix().equals(path)) {
                throw new IllegalArgumentException("two routes at one path: " + path);
            }
        }
        routes.add(new Route(path, handler));
    }

    /**
     * THE DOOR'S ENTRY FOR A REQUEST: what the transport is handed, and calls with each exchange. A class and not a
     * method reference, so the one-seam scoreboard reads the transport's call (a method reference's later calls it
     * cannot follow) and holds it against the door's named entries, {@code OneSeamScoreboardTest.DOOR_ENTRIES} (the
     * user, 2026-12-12, of the serving path's one-seam question: "1 - option a").
     */
    private final class Entry implements Transport.Handler {
        @Override
        public void handle(Exchange exchange) throws IOException {
            LegendHttpServer.this.handle(exchange);
        }
    }

    /**
     * ONE REQUEST ANSWERED: what a transport calls ({@link Transport.Handler}), and what a test calls with no socket.
     * The route is the one with the longest prefix the request's decoded path starts with, by its characters and not
     * its segments ({@code /healthz} is health's): the rule the JDK's server chose a context by, and the routes' own
     * since the serving path's step 0. Every route passes the origin check first; a refused origin never reaches a
     * handler. A path under no route is not found; with {@code /} always a route ({@link #setupRoutes}), that is a
     * path that does not start with {@code /}, which the JDK's server answers itself and never hands over.
     */
    void handle(Exchange exchange) throws IOException {
        String path = exchange.path();
        Route chosen = null;
        for (Route r : routes) {
            if (path.startsWith(r.prefix()) && (chosen == null || r.prefix().length() > chosen.prefix().length())) {
                chosen = r;
            }
        }
        if (chosen == null) {
            exchange.none(404);
            return;
        }
        String origin = exchange.header("Origin");
        if (origin != null && !origins.allows(origin)) {
            sendResponse(exchange, 403,
                    "{\"error\":\"origin not allowed: " + Json.escape(origin) + "\"}");
            return;
        }
        chosen.handler().handle(exchange);
    }

    private void setupRoutes() {
        // LSP Protocol - diagnostics, completions, etc.
        route("/lsp", new LspHandler());

        // lite's own API, v1 (lite's API v1 spec §2, 2026-11-17): one POST per operation, /api/lite/v1/<operation>
        // (LiteV1Api.route); legend-engine's pure/v1 routes are the edge's module, mounted by the shipped binary's root
        // (phase D's D1.0b, 2026-11-12; spec §6)
        route("/api/lite/v1/", new LiteHandler(liteSources, busyWait, kerberos));
        // a command on a deployment run as the person asking, and the files they send for one
        // (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md, step 10)
        route("/api/lite/v1/deployment/run", new CommandHandler());
        route("/api/lite/v1/deployment/files/", new FileHandler());
        route("/api/lite/v1/deployment/link", new LinkHandler());
        // the saved queries and DataCube's saved pages at lite's own route, queries/ (spec §2 and §7: the same store and
        // the same records; the orchestrator's ruling of 2026-11-12: the store is the product's, legend-engine's
        // /api/pure/v1/query the edge's adapter over it)
        route("/api/lite/v1/queries",
                new ModuleHandler(storeRoutes("/api/lite/v1/queries", queryStore, cubeStore)));
        // the current user, the store's (spec §2's user; the orchestrator's Q-b ruling of 2026-11-17)
        route("/api/lite/v1/user", new ModuleHandler(USER));
        route("/engine/diagram", new DiagramHandler());

        // Health check
        route("/health", exchange -> {
            addCorsHeaders(exchange);
            sendResponse(exchange, 200, "{\"status\":\"ok\"}");
        });

        // CORS preflight for all routes
        route("/", exchange -> {
            if ("OPTIONS".equals(exchange.method())) {
                addCorsHeaders(exchange);
                exchange.none(204);
            } else {
                exchange.none(404);
            }
        });
    }

    private class LspHandler implements RouteHandler {
        @Override
        public void handle(Exchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equals(exchange.method())) {
                exchange.none(204);
                return;
            }
            if (!"POST".equals(exchange.method())) {
                sendResponse(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }
            try {
                String body = readBody(exchange);
                // one message at a time: the LSP server's documents are one map, its handling not made for two threads
                // (the handlers' pool, the Arrow data path's P0, 2026-12-07: an audit of the server's shared state
                // found this map the one race)
                List<String> responses;
                synchronized (lspServer) {
                    responses = lspServer.handleMessage(body);
                }
                if (responses.isEmpty()) {
                    sendResponse(exchange, 204, "");
                } else if (responses.size() == 1) {
                    sendResponse(exchange, 200, responses.get(0));
                } else {
                    sendResponse(exchange, 200, "[" + String.join(",", responses) + "]");
                }
            } catch (Exception e) {
                sendResponse(exchange, 500, "{\"error\":\"" + Json.escape(e.getMessage()) + "\"}");
            }
        }
    }

    /** The store's refusals of a record that does not exist, as the store writes their kind (lower case,
     *  {@code SavedQueries.refused}): lite's {@code notFound}, 404 (the user, 2026-11-17 ~23:31) -- a batch with
     *  missing IDs too, naming them (the orchestrator's ruling, the same night: upstream's 500 is the edge's alone). A
     *  path the store does not serve ({@code NO_SUCH_ROUTE}) is no such record: a malformed request,
     *  {@link #MALFORMED_REQUEST}. */
    private static final java.util.Set<String> MISSING = java.util.Set.of(
            SavedQueries.Refusal.Kind.QUERY_NOT_FOUND.name().toLowerCase(java.util.Locale.ROOT),
            SavedQueries.Refusal.Kind.QUERIES_NOT_FOUND.name().toLowerCase(java.util.Locale.ROOT),
            SavedQueries.Refusal.Kind.VERSION_NOT_FOUND.name().toLowerCase(java.util.Locale.ROOT));

    /** The store's refusals of a malformed request whatever the store's status (upstream's 500 or 404, the edge's
     *  alone): lite's {@code request}, 400 (spec §3; PR #118 fix round, 2026-11-18) -- a path the store does not serve,
     *  a body's field it cannot read, a body it cannot read, a search with no search term. */
    private static final java.util.Set<String> MALFORMED_REQUEST = java.util.Set.of(
            SavedQueries.Refusal.Kind.NO_SUCH_ROUTE.name().toLowerCase(java.util.Locale.ROOT),
            SavedQueries.Refusal.Kind.FIELD_UNREAD.name().toLowerCase(java.util.Locale.ROOT),
            SavedQueries.Refusal.Kind.UNREADABLE.name().toLowerCase(java.util.Locale.ROOT),
            SavedQueries.Refusal.Kind.NO_SEARCH_TERM.name().toLowerCase(java.util.Locale.ROOT));

    /**
     * The saved queries and DataCube's saved pages under {@code prefix} ({@code /dataCube...} the pages, anything else
     * the queries), answered by the stores' own operations ({@link SavedQueries#answer}, {@link SavedCubes#answer}) for
     * the anonymous user, a refusal in lite's one error shape ({@code {kind, message}}, spec §3: {@code internal} for
     * the store's failure, {@code notFound} for a saved query, a version or a saved page that does not exist (the user,
     * 2026-11-17 ~23:31: 404), {@code request} for any other request it refuses -- a malformed request (a path it does
     * not serve, a body or a parameter it cannot read, a search with no term) at 400 whatever the store's status, the
     * kind read from the store's own, never from the status (PR #118 fix round, 2026-11-18): lite's own route. The edge's adapter at legend-engine's path wraps the store in legend-engine's shape
     * from the same typed answers ({@link #storeAnswer}).
     */
    public static Routes storeRoutes(String prefix, @com.legend.base.Nullable SavedQueries queryStore,
            @com.legend.base.Nullable SavedCubes cubeStore) {
        return new Routes() {
            @Override
            public String prefix() {
                return prefix;
            }

            @Override
            public boolean rawPath() {
                return true;
            }

            @Override
            public LiteV1Api.Answer answer(String method, String path, @com.legend.base.Nullable String rawQuery,
                    String body, LiteV1Api.Response response) throws IOException {
                SavedQueries.Answer a = storeAnswer(prefix, queryStore, cubeStore, method, path, rawQuery, body);
                SavedQueries.Refusal refusal = a.refusal();
                if (refusal == null) {
                    return new LiteV1Api.Answer(a.status(), a.json());
                }
                // the store's refusal, its words its own message, its kind the store's own (read from the typed
                // refusal since the one-edition program's L7, C39, 2026-12-03: until then from the JSON the store
                // wrote): lite's shape, the store's status
                String message = String.valueOf(refusal.getMessage());
                String storeKind = refusal.kind() == null ? "" : refusal.kind().name().toLowerCase(java.util.Locale.ROOT);
                // a record missing first, whatever the store's status (a batch's is upstream's 500), answered with its
                // kind's 404; any other refusal its store's status
                if (MISSING.contains(storeKind)) {
                    return new LiteV1Api.Answer(LiteV1Api.Kind.NOT_FOUND.status(),
                            new LiteV1Api.Refusal(LiteV1Api.Kind.NOT_FOUND, message, null, null).json());
                }
                if (MALFORMED_REQUEST.contains(storeKind)) {
                    return new LiteV1Api.Answer(LiteV1Api.Kind.REQUEST.status(),
                            new LiteV1Api.Refusal(LiteV1Api.Kind.REQUEST, message, null, null).json());
                }
                LiteV1Api.Kind kind = a.status() >= 500 ? LiteV1Api.Kind.INTERNAL : LiteV1Api.Kind.REQUEST;
                return new LiteV1Api.Answer(a.status(), new LiteV1Api.Refusal(kind, message, null, null).json());
            }
        };
    }

    /** A store request under {@code prefix} answered by the stores' own operations ({@code /dataCube...} the pages,
     *  anything else the queries) for the anonymous user: their typed answer, which each mount presents -- lite's route
     *  in lite's one error shape ({@link #storeRoutes}), the edge's at legend-engine's path in legend-engine's shape and
     *  words (D1.8; the one-edition program's L7, C39, 2026-12-03: until then the mount handed the store its words). */
    public static SavedQueries.Answer storeAnswer(String prefix, @com.legend.base.Nullable SavedQueries queryStore,
            @com.legend.base.Nullable SavedCubes cubeStore, String method, String path,
            @com.legend.base.Nullable String rawQuery, String body) {
        String rest = path.substring(prefix.length());
        return rest.equals("/dataCube") || rest.startsWith("/dataCube/")
                ? SavedCubes.answer(cubeStore, method, rest.substring("/dataCube".length()), rawQuery, body,
                        SavedQueries.ANONYMOUS)
                : SavedQueries.answer(queryStore, method, rest, rawQuery, body, SavedQueries.ANONYMOUS);
    }

    /** A mounted module's route ({@link Routes}): the CORS preflight answered, the body read RAW, the module's answer
     *  sent with its headers (none for a 204). */
    private static final class ModuleHandler implements RouteHandler {
        private final Routes module;

        ModuleHandler(Routes module) {
            this.module = module;
        }

        @Override
        public void handle(Exchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equals(exchange.method())) {
                exchange.none(204);
                return;
            }
            String body;
            try (InputStream in = exchange.body()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            // the RAW path for the query store, as its route read it before the modules (main's LegendHttpServer): it
            // decodes its own segments (SavedQueries' and SavedCubes' ids), so an encoded "../" stays one segment, a
            // refused id (#81's saved-pages test); the DECODED path for every other module, as pure/v1's handler read it
            // (the D part 1 audit's nit, 2026-11-15: a percent-encoded pure/v1 path 404ed)
            LiteV1Api.Response response = Streamed.of(exchange);
            LiteV1Api.Answer answer = module.answer(exchange.method(), module.rawPath()
                    ? exchange.rawPath() : exchange.path(), exchange.rawQuery(), body, response);
            if (answer.status() == 204 && !(response instanceof Streamed s && s.opened())) {
                answer.headers().forEach(exchange::header);
                exchange.none(204);
                return;
            }
            respond(exchange, answer, response);
        }
    }

    /**
     * An answer sent: a streamed one's body finished ({@link Streamed}), a held one ({@link HeldWhole}: an HTTP/1.0
     * client's) and any other in one piece. A streamed answer that failed is answered as its refusal while
     * none of its body has gone, and cut short once some has: the handler throws with its body's stream open, which the
     * transport answers by ending the connection with no end of the body sent ({@link Exchange}; the JDK's server: no
     * terminal chunk, sun.net.httpserver.ServerImpl.Exchange#run), so no HTTP/1.1 client takes the part for the whole.
     * A route that answered {@link LiteV1Api.Answer#written} with no body opened, or opened one and answered a body of
     * its own, is refused by name.
     */
    static void respond(Exchange exchange, LiteV1Api.Answer answer, LiteV1Api.Response response)
            throws IOException {
        if (response instanceof HeldWhole whole) {
            sendWhole(exchange, whole.answer(answer));
            return;
        }
        Streamed streamed = (Streamed) response;
        if (!streamed.opened()) {
            if (answer.isWritten()) {
                throw new IllegalStateException("a route answered that it wrote its body, and opened none");
            }
            sendWhole(exchange, answer);
        } else if (answer.status() == 200) {
            if (!answer.isWritten()) {
                throw new IllegalStateException("a route wrote a body and answered a body of its own too");
            }
            streamed.finish();
        } else if (!streamed.committed()) {
            sendWhole(exchange, answer);
        } else {
            if (response.control().reason() != com.legend.base.RunControl.Reason.GONE) {
                // the transport's line for this request says 200, the status that went. The error's own words can
                // quote data, so they are said only where the logger is asked for them
                REQUESTS.log(System.Logger.Level.WARNING, exchange.method() + " " + exchange.rawPath()
                        + " cut short: its answer failed (" + answer.status() + ") after its first bytes were sent");
                REQUESTS.log(System.Logger.Level.DEBUG, answer.json());
            }
            throw new IOException("the answer failed after its first bytes were sent, cut short (" + answer.status()
                    + "): " + answer.json());
        }
    }

    /** An answer sent in one piece, its headers with it. */
    private static void sendWhole(Exchange exchange, LiteV1Api.Answer answer) throws IOException {
        answer.headers().forEach(exchange::header);
        sendResponse(exchange, answer.status(), answer.body(), answer.contentType());
    }

    /** An HTTP/1.0 client's answer, held whole ({@link Streamed#of}): its body a {@link LiteV1Api.Buffered}'s, sent
     *  with its length; its run's control the exchange's, as a streamed answer's (the serving path's D29: both doors
     *  ask a run's control of the response they are handed). */
    static final class HeldWhole extends LiteV1Api.Response {
        private final Exchange exchange;
        private final LiteV1Api.Buffered whole = new LiteV1Api.Buffered();

        HeldWhole(Exchange exchange) {
            this.exchange = exchange;
        }

        /** {@inheritDoc} The exchange's ({@link Exchange#runControl}), begun at the first ask. */
        @Override
        public com.legend.base.RunControl control() {
            return exchange.runControl();
        }

        @Override
        public OutputStream open(String contentType, java.util.Map<String, String> headers) {
            return whole.open(contentType, headers);
        }

        /** {@inheritDoc} The held text's own writer ({@link LiteV1Api.Buffered#openText}): the text kept as the route
         *  writes it, whole however the route left the writer (the serving path's step 5; until it was handed on here,
         *  2026-12-16, a text body the route never flushed was lost in the default's encoder). */
        @Override
        public java.io.Writer openText(String contentType, java.util.Map<String, String> headers) {
            return whole.openText(contentType, headers);
        }

        /** {@code routed} with the body held here, as {@link LiteV1Api.Buffered#answer} answers it. */
        LiteV1Api.Answer answer(LiteV1Api.Answer routed) {
            return whole.answer(routed);
        }
    }

    /**
     * THE SERVER'S STREAMED RESPONSE (the Arrow data path's P0, docs/ARROW_DATA_PATH_PLAN_2026_12_06.md section 4,
     * 2026-12-07): the body held until {@link #HELD} bytes are written, then sent as the route writes it, chunked. A body
     * that ends held is sent whole, its length stated, as any answer is; one whose route fails while it is held is
     * dropped for the refusal ({@link #respond}). The route never closes it: {@link #finish} ends it.
     */
    static final class Streamed extends LiteV1Api.Response {
        /** The bytes held before the answer goes: a failure before them is still answered as a refusal. */
        static final int HELD = 64 * 1024;

        private final Exchange exchange;
        private @com.legend.base.Nullable Body body;
        /** The text writer {@link #openText} handed out, flushed by {@link #finish} before the body ends (the serving
         *  path's step 5: a route that never flushed it would otherwise end its answer short). */
        private java.io.@com.legend.base.Nullable Writer text;

        Streamed(Exchange exchange) {
            this.exchange = exchange;
        }

        /**
         * The response {@code exchange}'s answer is written to: streamed, or held whole for an HTTP/1.0 client. HTTP/1.0
         * has no chunked body, so a streamed body there is ended by closing the connection, and an answer cut short
         * would read as whole (the P0 audit's MUST-FIX 1, 2026-12-07: a proxy speaking HTTP/1.0 to its upstream, nginx's
         * default, would hand its own client the part as the whole). Held whole, it goes with its length, as every
         * answer went before P0. The rule is the routes', whatever carries them ({@link Exchange#protocol}).
         */
        static LiteV1Api.Response of(Exchange exchange) {
            return "HTTP/1.0".equalsIgnoreCase(exchange.protocol()) ? new HeldWhole(exchange) : new Streamed(exchange);
        }

        /** {@inheritDoc} The exchange's ({@link Exchange#runControl}), begun at the first ask. */
        @Override
        public com.legend.base.RunControl control() {
            return exchange.runControl();
        }

        @Override
        public OutputStream open(String contentType, java.util.Map<String, String> headers) {
            if (body != null) {
                throw new IllegalStateException("an answer's body is opened once");
            }
            body = new Body(exchange, contentType, headers);
            return body;
        }

        @Override
        public java.io.Writer openText(String contentType, java.util.Map<String, String> headers) {
            // each write to the body is a chunk of its own, and the encoder's buffer stays at 512 bytes for small texts
            java.io.Writer w = new java.io.OutputStreamWriter(
                    new java.io.BufferedOutputStream(open(contentType, headers), HELD), StandardCharsets.UTF_8);
            text = w;
            return w;
        }

        boolean opened() {
            return body != null;
        }

        boolean committed() {
            return body != null && body.raw != null;
        }

        /** {@inheritDoc} Once the held bytes have gone ({@link #committed}). */
        @Override
        boolean sent() {
            return committed();
        }

        /** The body ended: a text writer's last characters flushed into it, then what is held sent with its length,
         *  or the chunked body's last chunk. */
        void finish() throws IOException {
            Body b = java.util.Objects.requireNonNull(body, "no body was opened");
            java.io.Writer w = text;
            if (w != null) {
                w.flush();
            }
            b.finish();
        }
    }

    /** {@link Streamed}'s body: held, then sent. */
    private static final class Body extends OutputStream {
        private final Exchange exchange;
        private final String contentType;
        private final java.util.Map<String, String> headers;
        private final byte[] held = new byte[Streamed.HELD];
        private int count;
        /** The exchange's body, once the answer has gone. */
        private @com.legend.base.Nullable OutputStream raw;

        Body(Exchange exchange, String contentType, java.util.Map<String, String> headers) {
            this.exchange = exchange;
            this.contentType = contentType;
            this.headers = headers;
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] b, int off, int len) throws IOException {
            if (raw == null && count + len <= held.length) {
                System.arraycopy(b, off, held, count, len);
                count += len;
                return;
            }
            try {
                OutputStream out = raw;
                if (out == null) {
                    // the answer goes: its headers, its length not stated, then what was held
                    head();
                    raw = exchange.stream(200);
                    out = raw;
                    out.write(held, 0, count);
                    count = 0;
                }
                out.write(b, off, len);
            } catch (IOException failed) {
                throw gone(failed);
            }
        }

        @Override
        public void flush() throws IOException {
            OutputStream out = raw;
            if (out != null) {
                try {
                    out.flush();
                } catch (IOException failed) {
                    throw gone(failed);
                }
            }
        }

        /** The run stopped, its client gone, its open statements cancelled here: a run's control alone says why it
         *  stopped, and the transport's watch never sees a client that only stalls, and stops nothing after this. */
        private IOException gone(IOException failed) {
            exchange.runControl().stop(com.legend.base.RunControl.Reason.GONE);
            return failed;
        }

        @Override
        public void close() {
            // the route never closes the body: the server ends it (finish)
        }

        void finish() throws IOException {
            OutputStream out = raw;
            if (out == null) {
                // the body ended while it was held: it goes with its length, as any answer does
                head();
                raw = exchange.stream(200, count);
                out = raw;
                out.write(held, 0, count);
            }
            out.close();
        }

        /** The answer's headers given, before its status and body go ({@link Exchange#stream}; the transport times
         *  each write of the body, so a client that stops reading is cut and the run lets its database go). */
        private void head() {
            exchange.header("Content-Type", contentType);
            headers.forEach(exchange::header);
        }
    }

    /**
     * {@code /api/lite/v1/<operation>}: lite's own API, one POST per operation ({@link LiteV1Api#route}; spec §5), the
     * body read RAW -- a grammar text's line endings are part of its source positions. Any other method is refused in
     * lite's shape, kind {@code request}.
     */
    private static final class LiteHandler implements RouteHandler {
        private final String sources;
        private final java.time.Duration busyWait;
        private final @com.legend.base.Nullable KerberosKey kerberos;

        LiteHandler(String sources, java.time.Duration busyWait, @com.legend.base.Nullable KerberosKey kerberos) {
            this.sources = sources;
            this.busyWait = busyWait;
            this.kerberos = kerberos;
        }

        @Override
        public void handle(Exchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equals(exchange.method())) {
                exchange.none(204);
                return;
            }
            String body;
            try (InputStream in = exchange.body()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            String path = exchange.path();
            // a streamed answer (query/run's, in Arrow and, since the serving path's step 5, in JSON) written to the
            // response as the run makes it
            LiteV1Api.Response response = Streamed.of(exchange);
            // the request's run under the control its transport stops it by (the serving path's step 3), asked of
            // its response when the run starts, after the body was read above: as legend-engine's door asks it (D29).
            // This door also says how long its run waits for a database other requests hold before it is answered
            // busy (D13, the user's ruling of 2026-12-15: the wait is the door's; legend-engine's names none)
            LiteV1Planning.Runner runner = ConnectionResolver.liteRunner(sources,
                    () -> response.control().busyAfter(busyWait), () -> asking(kerberos, exchange));
            LiteV1Api.Answer answer = "POST".equals(exchange.method())
                    ? LiteV1Api.route(path, body, runner, LiteV1Api.Models.COMPILED, response)
                    : LiteV1Api.refuse(LiteV1Api.Kind.REQUEST, "lite's operations take POST, not "
                            + exchange.method() + ": " + path);
            respond(exchange, answer, response);
        }
    }

    /** Who sent {@code exchange}'s request, by their Kerberos ticket, and their token for a database: null where it carries
     *  neither. The server reads no ticket without a key to read one with. */
    private static com.legend.caller.@com.legend.base.Nullable Caller asking(
            @com.legend.base.Nullable KerberosKey kerberos, Exchange exchange) {
        com.legend.caller.DatabaseToken token = token(exchange);
        com.legend.caller.Caller who = kerberos == null ? null : kerberos.caller(exchange.header("Authorization"),
                proof -> exchange.header("WWW-Authenticate", proof));
        if (token == null) {
            return who;
        }
        return (who != null ? who : com.legend.caller.Caller.unproven("", NO_TICKET)).with(token);
    }

    private static final String NO_TICKET = "this request carried no Kerberos ticket that was read: send one (Authorization:"
            + " Negotiate), on a server started with --kerberos-keytab";

    /** The person's own token for a database, in a header of its own beside its kind, or null. It is read here, handed to
     *  the session it opens, which says whether that database takes one, and kept, logged and answered nowhere. */
    private static com.legend.caller.@com.legend.base.Nullable DatabaseToken token(Exchange exchange) {
        for (com.legend.executionplan.DatabaseType type : com.legend.executionplan.DatabaseType.values()) {
            String database = type.name();
            String token = exchange.header(com.legend.caller.DatabaseToken.header(database));
            String kind = exchange.header(com.legend.caller.DatabaseToken.kindHeader(database));
            if (token == null && kind == null) {
                continue;
            }
            if (token == null || token.strip().isEmpty() || kind == null) {
                throw new LiteV1Api.MalformedRequest("a " + database + " token is sent in "
                        + com.legend.caller.DatabaseToken.header(database) + ", and its kind in "
                        + com.legend.caller.DatabaseToken.kindHeader(database) + ": one of them alone is no sign-in");
            }
            return new com.legend.caller.DatabaseToken(database, kind, token.strip());
        }
        return null;
    }

    /** {@code POST /api/lite/v1/deployment/run} ({@link CommandRun#answer}). */
    private final class CommandHandler implements RouteHandler {
        @Override
        public void handle(Exchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equals(exchange.method())) {
                exchange.none(204);
                return;
            }
            String body;
            try (InputStream in = exchange.body()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            LiteV1Api.Response response = Streamed.of(exchange);
            respond(exchange, LiteV1Api.answer(() -> {
                if (!"POST".equals(exchange.method()) || !exchange.path().equals("/api/lite/v1/deployment/run")) {
                    throw new LiteV1Api.MalformedRequest("a deployment's command is run by POST /api/lite/v1/deployment/run, not "
                            + exchange.method() + " " + exchange.path());
                }
                try (com.legend.caller.Caller who = asking(kerberos, exchange)) {
                    return CommandRun.answer(body, somebody(who, "a command is run as the person who asks for it"), sent,
                            response.control());
                }
            }), response);
        }
    }

    /** {@code PUT /api/lite/v1/deployment/files/<sha256>}: a file sent for a load, its bytes the body, kept for its sender
     *  alone until the run that names it ({@link SentFiles}). */
    private final class FileHandler implements RouteHandler {
        @Override
        public void handle(Exchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equals(exchange.method())) {
                exchange.none(204);
                return;
            }
            String digest = exchange.path().substring(FILES.length());
            LiteV1Api.Answer answer;
            try (com.legend.caller.Caller who = asking(kerberos, exchange)) {
                answer = LiteV1Api.answer(() -> {
                    if (!"PUT".equals(exchange.method()) || !digest.matches("[0-9a-f]{64}")) {
                        throw new LiteV1Api.MalformedRequest("a load's file is sent by PUT " + FILES + "<the SHA-256 of its"
                                + " bytes, in lowercase hex>, not " + exchange.method() + " " + exchange.path());
                    }
                    somebody(who, "a file is kept for the person who sends it");
                    return "{}";
                });
                if (answer.status() == 200 && who != null) {
                    // read once it is known whose it is, and here: a body that stops coming, or is over the transport's
                    // limit, is the transport's to answer
                    try (InputStream bytes = exchange.body()) {
                        if (!sent.keep(who, digest, bytes)) {
                            answer = LiteV1Api.refuse(LiteV1Api.Kind.REQUEST, "the bytes sent are not those of the SHA-256 "
                                    + digest);
                        }
                    }
                }
            } catch (LiteV1Api.MalformedRequest e) {
                // who asks could not be read
                answer = LiteV1Api.refusal(e).answer();
            }
            respond(exchange, answer, Streamed.of(exchange));
        }
    }

    /** {@code POST /api/lite/v1/deployment/link}: a link by which a page sends a load's file to S3 ({@link UploadLinks}). */
    private final class LinkHandler implements RouteHandler {
        @Override
        public void handle(Exchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equals(exchange.method())) {
                exchange.none(204);
                return;
            }
            String body;
            try (InputStream in = exchange.body()) {
                body = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            respond(exchange, LiteV1Api.answer(() -> {
                if (!"POST".equals(exchange.method()) || !exchange.path().equals("/api/lite/v1/deployment/link")) {
                    throw new LiteV1Api.MalformedRequest("a link to send a load's file by is asked for by POST"
                            + " /api/lite/v1/deployment/link, not " + exchange.method() + " " + exchange.path());
                }
                if (uploads == null) {
                    throw new LiteV1Api.MalformedRequest("this server gives no link to send a file by: it was started without"
                            + " --uploads");
                }
                try (com.legend.caller.Caller who = asking(kerberos, exchange)) {
                    return uploads.answer(body, known(who, "a link is given to a person the server knows"));
                }
            }), Streamed.of(exchange));
        }
    }

    /** {@code who}, whose request showed who they are or carried their token for a database, which judges it as it is
     *  opened; else refused, {@code why} said first. */
    private static com.legend.caller.Caller somebody(com.legend.caller.@com.legend.base.Nullable Caller who, String why) {
        return who != null && who.sender() != null ? who : known(who, why);
    }

    /** {@code who}, whose request showed who they are; else refused, {@code why} said first. */
    private static com.legend.caller.Caller known(com.legend.caller.@com.legend.base.Nullable Caller who, String why) {
        if (who == null || !who.known()) {
            throw new com.legend.error.NotSignedIn(why + ", and " + (who == null
                    ? NO_TICKET : who.unproven()), false);
        }
        return who;
    }

    /** Lite's {@code user} operation: {@code {user}}, who the store keeps saved queries for -- its user, the owner of
     *  what is saved (the orchestrator's Q-b ruling of 2026-11-17; spec §2; legend-engine's
     *  {@code /api/server/v1/currentUser} is the edge's). POST, its request none: an empty body, or an empty object. */
    static final Routes USER = new Routes() {
        @Override
        public String prefix() {
            return "/api/lite/v1/user";
        }

        @Override
        public LiteV1Api.Answer answer(String method, String path, @com.legend.base.Nullable String rawQuery,
                String body, LiteV1Api.Response response) {
            if (!"POST".equals(method) || !path.equals(prefix())) {
                return LiteV1Api.refuse(LiteV1Api.Kind.REQUEST, "lite's user operation is POST " + prefix() + ", not "
                        + method + " " + path);
            }
            return LiteV1Api.answer(() -> {
                // strip().isEmpty(), not isBlank(): text the tab writes alike (ArchitectureTest's portable-text rule)
                if (!body.strip().isEmpty()) {
                    LiteV1Api.read(body, "a user request", java.util.Set.of());
                }
                return Json.toCompact(java.util.Map.of("user", SavedQueries.ANONYMOUS));
            });
        }
    };

    /** The CORS answer for an ALLOWED origin (the route's check ran first): it names that origin, never {@code *}. */
    private static void addCorsHeaders(Exchange exchange) {
        String origin = exchange.header("Origin");
        if (origin == null) {
            return;
        }
        exchange.header("Access-Control-Allow-Origin", origin);
        exchange.header("Vary", "Origin");
        exchange.header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        exchange.header("Access-Control-Allow-Headers", "Content-Type" + tokenHeadersAsked(exchange));
    }

    /** The headers of a person's token for a database that a page asks to send: on a route that opens one, or keeps a file
     *  for its sender, and on no other. */
    private static String tokenHeadersAsked(Exchange exchange) {
        String asked = exchange.header("Access-Control-Request-Headers");
        if (asked == null || !exchange.path().startsWith(FILES) && !RUNS.contains(exchange.path())) {
            return "";
        }
        List<String> names = List.of(asked.toLowerCase(java.util.Locale.ROOT).split("[ ,]+"));
        StringBuilder may = new StringBuilder();
        for (com.legend.executionplan.DatabaseType type : com.legend.executionplan.DatabaseType.values()) {
            for (String header : List.of(com.legend.caller.DatabaseToken.header(type.name()),
                    com.legend.caller.DatabaseToken.kindHeader(type.name()))) {
                if (names.contains(header.toLowerCase(java.util.Locale.ROOT))) {
                    may.append(", ").append(header);
                }
            }
        }
        return may.toString();
    }

    /** The request's body as text, each line ended by a line feed (the LSP's and the diagram's routes: lite's own
     *  API and the mounted modules read the body's bytes as they came). */
    private static String readBody(Exchange exchange) throws IOException {
        try (InputStream is = exchange.body();
                BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line).append("\n");
            }
            return sb.toString();
        }
    }

    private static void sendResponse(Exchange exchange, int status, String body) throws IOException {
        sendResponse(exchange, status, body.getBytes(StandardCharsets.UTF_8), "application/json");
    }

    /** {@code bytes} sent in one piece under {@code status} and {@code contentType} ({@link Exchange#whole}). */
    private static void sendResponse(Exchange exchange, int status, byte[] bytes, String contentType)
            throws IOException {
        exchange.header("Content-Type", contentType);
        exchange.whole(status, bytes);
    }


    /**
     * HTTP handler for /engine/diagram — delegates to DiagramService.
     */
    private class DiagramHandler implements RouteHandler {
        private final DiagramService diagramService = new DiagramService();

        @Override
        public void handle(Exchange exchange) throws IOException {
            addCorsHeaders(exchange);
            if ("OPTIONS".equals(exchange.method())) {
                exchange.none(204);
                return;
            }
            if (!"POST".equals(exchange.method())) {
                sendResponse(exchange, 405, "{\"error\":\"Method not allowed\"}");
                return;
            }

            try {
                String body = readBody(exchange);
                Json.Obj request = Json.parseObject(body);
                String pureSource = request.getStringOr("code", null);

                if (pureSource == null || pureSource.strip().isEmpty()) {
                    sendResponse(exchange, 400, "{\"error\":\"Missing 'code' field\"}");
                    return;
                }

                DiagramService.DiagramData data = diagramService.extract(pureSource);
                String json = diagramService.toJson(data);
                sendResponse(exchange, 200, json);

            } catch (Throwable e) {
                System.err.println("DiagramHandler error: " + e);
                e.printStackTrace(System.err);
                System.err.flush();
                try {
                    sendResponse(exchange, 500, "{\"error\":\"" + Json.escape(e.getMessage()) + "\"}");
                } catch (Throwable ignore) {
                    // response already committed
                }
            }
        }
    }

    /** The fence of a server whose startup settings name no folder: none (the user's ruling of 2026-11-10). */
    public static final String NO_SOURCES = "none";

    /** The server's command line, its {@code --help}. */
    static final String USAGE = """
            legend-lite server: [PORT] [--query-store DIR] [--sources DIR]... [--engine NAME] [--query-log FILE]
                                [--write-stall SECONDS] [--keep-alive SECONDS] [--max-queries N] [--max-control N]
                                [--max-body MIB] [--stop-wait SECONDS] [--run-deadline SECONDS]
                                [--busy-wait SECONDS] [--kerberos-keytab FILE] [--kerberos-principal NAME]
                                [--uploads FILE] [--duckdb-library FILE] [--help]
              PORT                the port to listen on (or $PORT; 8080 by default)
              --query-store DIR   the saved queries' directory (DataCube's saved pages in DIR/dataCube)
              --sources DIR       a folder a model's file: sources may read, repeatable (or $LEGEND_LITE_SOURCE_DIRS,
                                  folders separated by the path separator); 'any' reads every file. With none given the
                                  server reads no file: source: each is refused by name
              --engine NAME       mount the module NAME beside lite's own API: legend-engine
                                  serves legend-engine's /api/pure/v1; none by default, an unknown name refused
              --query-log FILE    append one JSON line per query the server plans from text to FILE: its model, its
                                  query and its runtime's name, as written (a secret written into a model's text is
                                  in the file: a file the server makes is its owner's alone); none by default
              --write-stall SECONDS  cut a streamed answer whose client has accepted no bytes for SECONDS, so its run
                                  lets its database go (20 by default; more than 0 and less than 30; a stalled
                                  client holds its database for about that long, and the requests behind it wait);
                                  a request whose body stops coming is failed after as long
              --keep-alive SECONDS  close a connection that has had no request on it for SECONDS (75 by default,
                                  more than a load balancer's usual 60, so the balancer closes it first; 1 to 3600);
                                  a request whose first line or headers stop coming is closed after as long
              --max-queries N     the most requests that run a query inside at once; one over it waits for a turn
                                  (the machine's processors by default, 4 at least; on a database in this process
                                  more than the processors finish no sooner and each holds memory; raise it where
                                  queries run on another machine; 1 to 10000)
              --max-control N     the most requests of every other route inside at once (compile, plan, the LSP,
                                  the stores; the processors by default, 4 at least; 1 to 10000); /health is under
                                  neither limit and always answers
              --max-body MIB      the most a request's body may be, in MiB; one over it is refused, a 413 (64 by
                                  default; 1 to 2047)
              --stop-wait SECONDS how long a stop waits for the requests inside; after it (at once at 0) the runs
                                  among them are stopped, their connections closed and a thread
                                  still inside half a second later sent an interrupt; a wait that ran out is said
                                  on standard error
                                  (10 by default; 0 to 3600; a wait that ends early, every request done, leaves
                                  nothing to stop)
              --run-deadline SECONDS
                                  how long a query's run may take, to its answer's last byte; after it the run is
                                  stopped (on lite's door an answer not begun is a 504, on legend-engine's door its
                                  500; one begun is cut). Such a run is also stopped when its client leaves, and
                                  sooner where a connection it reaches declares a queryTimeOutInSeconds (from the
                                  run's start, for the whole run). (600 by default; 1 to 86400)
              --busy-wait SECONDS how long a request of lite's own API waits for a database kept open that other
                                  requests hold (an in-memory database, or every connection of a server's pool)
                                  before it is refused: a 503, kind busy, with Retry-After: 1 (30 by default; 0
                                  to 3600, 0 refusing at once). A request at legend-engine's door is never refused so:
                                  it waits its turn, until its run is stopped
              --kerberos-keytab FILE
                                  the server's own Kerberos key (HTTP/<its name>), alone in FILE: with it a query on a
                                  Postgres connection that says auth: DelegatedKerberos runs as the person who sent it,
                                  signed in with the ticket their request hands on (Authorization: Negotiate). Without
                                  one such a query is refused
              --kerberos-principal NAME
                                  the account that key signs in as at the company's login server
                                  (HTTP/lite.example.com@EXAMPLE.COM): a person who hands no ticket on is then served
                                  too, on the databases the login server lists for this account (postgres/<its host>;
                                  Windows: "Trust this user for delegation to specified services only"). Without it
                                  the server signs in nowhere
              --uploads FILE      where a page sends a load's files for Snowflake to read: FILE says the S3 bucket, its
                                  region, the folder in it, the address Snowflake reads that folder at (address =
                                  @db.schema.stage) and a key (keyId, secretKey, and sessionToken where it has one) that
                                  may put files there and do nothing else, each a line name = value: a secret, for the
                                  server's own user alone to read. A person signed in by Kerberos is then given a link
                                  for one file at a time (POST /api/lite/v1/deployment/link); without FILE nobody is
              --duckdb-library FILE
                                  DuckDB's C library, through which the server reads every DuckDB database: the
                                  native library DuckDB's JDBC jar carries for this platform
                                  (libduckdb_java.so_linux_amd64 and its kin; `bazel run //core:server` names it).
                                  None given, the file of that name beside the server's jar; with neither, a query on
                                  DuckDB is refused by name
            legend-lite load --help says how to land a delivery's files on a deployment's history target,
            legend-lite refresh --help how to land an ingest's materialized views there, legend-lite rights --help how to
            print the rights that each account of a deployment needs, and legend-lite check --help how to count what breaks
            a data quality rule: none of them starts a server.
            A DuckDB database file a connection names is kept open between requests, to read and write, until no
            request has used it for 10 minutes, more than 64 databases are kept (the one unused longest is let go
            first) or the process ends: while it is kept no other program can open it, and a file replaced on disk
            is read as it was until it is let go. Requests use the file at the same time; a write that another's
            clashed with (both changed one row) is run again, 6 times at the most, and refused after that. A file the
            server may not write is opened to read only, and other programs may read it too. A file kept open has
            DuckDB's own memory limit, not the share an in-memory database is given.
            Snowflake is opened as the person asking, by a token of theirs that the request carries (X-Snowflake-Token,
            and its kind, OAUTH or PROGRAMMATIC_ACCESS_TOKEN, in X-Snowflake-Token-Type), and never by a key the model
            names. It is kept and logged nowhere. Put https in front of a server that other machines reach. The server
            needs Snowflake's JDBC driver beside its jar, and a Java started with
            --add-opens=java.base/java.nio=ALL-UNNAMED.

            Environment: LEGEND_LITE_BIND (the listen address, loopback by default), LEGEND_LITE_ALLOWED_ORIGINS (the
            pages beside loopback that may call it), LEGEND_LITE_SOURCE_DIRS (as
            --sources).""";

    /**
     * The folders a model's {@code file:} sources may read, from the server's startup settings (the user's ruling of
     * 2026-11-10: the library reads any file by default, the SERVER fences them to the folders its settings name): each
     * {@code --sources DIR} of {@code args}, else {@code env} ({@code LEGEND_LITE_SOURCE_DIRS}), else none -- every
     * {@code file:} source refused by name until a folder is named. {@code any} widens it to every file.
     */
    static String sources(String[] args, @com.legend.base.Nullable String env) {
        java.util.List<String> dirs = new java.util.ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            if ("--sources".equals(args[i]) && i + 1 < args.length) {
                dirs.add(args[++i]);
            }
        }
        if (!dirs.isEmpty()) {
            return dirs.contains("any") ? "any" : String.join(java.io.File.pathSeparator, dirs);
        }
        return env == null || env.strip().isEmpty() ? NO_SOURCES : env.strip();
    }

    /** {@code sources} ({@link #sources}) refused by name where a folder it names is no directory: the server does not
     *  start (the A delta audit's 5, 2026-11-11). */
    static void validateSources(String sources) {
        if (sources.equals("any") || sources.equals(NO_SOURCES)) {
            return;
        }
        for (String d : sources.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
            if (!d.strip().isEmpty() && !java.nio.file.Files.isDirectory(java.nio.file.Path.of(d.strip()))) {
                throw new IllegalArgumentException("the server's sources folder '" + d.strip() + "' (--sources DIR or"
                        + " LEGEND_LITE_SOURCE_DIRS) is no directory: the server does not start");
            }
        }
    }

    public void start() {
        transport.start();
        if (kerberos != null) {
            kerberos.start();
        }
        System.out.println("Legend HTTP server started on port " + transport.port());
    }

    /** Stopped: its connections closed, its handlers interrupted and waited for ({@link Transport#stop}). */
    public void stop() {
        try {
            transport.stop();
        } finally {
            sent.close();
            if (kerberos != null) {
                kerberos.close();
            }
        }
    }

    public int getPort() {
        return transport.port();
    }

    /** THE SHIPPED SERVER'S ROOT, BUT ITS TRANSPORT (K2's server half, the user's ruling of 2026-11-18: "Product root,
     *  edge opt-in"): lite's own server, started as {@link #serve} starts one, mounting beside lite's routes only the
     *  module its configuration names ({@link #configured}): none by default. The shipped binary's {@code main} is
     *  the transport module's ({@code com.legend.server.jetty.Main}, the serving path's step 2, 2026-12-12), which
     *  calls this with its own {@code transport}: the core names none. */
    public static void launch(String[] args, Transport.Maker transport) throws IOException {
        if (GenerateJavaCommand.asked(args)) {
            System.exit(GenerateJavaCommand.run(args, System.out, System.err));
            return;
        }
        if (LoadCommand.asked(args)) {
            System.exit(LoadCommand.run(args, System.getenv(), System.out, System.err));
            return;
        }
        if (DeployCommand.asked(args)) {
            System.exit(DeployCommand.run(args, System.getenv(), System.out, System.err));
            return;
        }
        if (RefreshCommand.asked(args)) {
            System.exit(RefreshCommand.run(args, System.getenv(), System.out, System.err));
            return;
        }
        if (RightsCommand.asked(args)) {
            System.exit(RightsCommand.run(args, System.out, System.err));
            return;
        }
        if (CheckCommand.asked(args)) {
            System.exit(CheckCommand.run(args, System.getenv(), System.out, System.err));
            return;
        }
        Mount mount;
        try {
            mount = configured(engineOf(args));
        } catch (IllegalArgumentException refused) {
            // an engine no module answers: refused by name, the server not started
            System.err.println("ERROR: " + refused.getMessage());
            System.exit(2);
            return;
        }
        serve(args, mount, transport);
    }

    /** DuckDB's C library read from {@code library}, refused by name where there is no such file. */
    static void useLibrary(String library) {
        java.nio.file.Path file = java.nio.file.Path.of(library).toAbsolutePath();
        if (!java.nio.file.Files.isRegularFile(file)) {
            throw new IllegalArgumentException("--duckdb-library " + library + ": no such file");
        }
        System.setProperty("legend.duckdb.library", file.toString());
    }

    /** The engine the startup settings name: {@code --engine NAME} of {@code args}, else none. */
    static @com.legend.base.Nullable String engineOf(String[] args) {
        for (int i = 0; i < args.length; i++) {
            if ("--engine".equals(args[i])) {
                if (i + 1 >= args.length) {
                    throw new IllegalArgumentException("--engine names no engine");
                }
                return args[i + 1];
            }
        }
        return null;
    }

    /** The module {@code engine} names: none ({@link #LITE}) where it names none; else the {@link MountProvider} on the
     *  class path whose {@link MountProvider#engine} it is, found by {@link java.util.ServiceLoader} -- the product
     *  names no module of its own -- an engine none answers refused by name, never served without it. */
    public static Mount configured(@com.legend.base.Nullable String engine) {
        if (engine == null) {
            return LITE;
        }
        List<String> known = new java.util.ArrayList<>();
        for (MountProvider p : java.util.ServiceLoader.load(MountProvider.class)) {
            if (p.engine().equals(engine)) {
                return p.mount();
            }
            known.add(p.engine());
        }
        throw new IllegalArgumentException("no module answers the engine '" + engine + "' (--engine);"
                + " this server carries " + (known.isEmpty() ? "none" : String.join(", ", known)));
    }

    /** A server started from the command line's {@code args} and the environment (the port, {@code --query-store DIR},
     *  {@code --sources DIR}..., {@code LEGEND_LITE_BIND}, {@code LEGEND_LITE_ALLOWED_ORIGINS},
     *  {@code LEGEND_LITE_SOURCE_DIRS}), {@code mount}'s modules beside lite's own routes, carried by the transport
     *  {@code transport} makes for the address, the port, the write stall and the limits the settings name
     *  ({@link Transport.Limits}: each a flag, each default read from the machine). */
    public static void serve(String[] args, Mount mount, Transport.Maker transport) throws IOException {
        int port = 8080;
        String envPort = System.getenv("PORT");
        if (envPort != null && !envPort.strip().isEmpty()) {
            try {
                port = Integer.parseInt(envPort);
            } catch (NumberFormatException e) {
                System.err.println("Invalid PORT env var: " + envPort);
            }
        }
        // arguments: [port] [--query-store DIR] (the saved-query store's directory) [--sources DIR]... (the folders
        // a model's file: sources may read) [--help]
        java.nio.file.Path queryStore = null;
        String writeStall = null;
        String keepAlive = null;
        String maxQueries = null;
        String maxControl = null;
        String maxBody = null;
        String stopWait = null;
        String runDeadline = null;
        String busyWait = null;
        String library = null;
        String keytab = null;
        String principal = null;
        String uploads = null;
        for (int i = 0; i < args.length; i++) {
            if ("--help".equals(args[i]) || "-h".equals(args[i])) {
                System.out.println(USAGE);
                return;
            }
            if ("--query-store".equals(args[i]) && i + 1 < args.length) {
                queryStore = java.nio.file.Path.of(args[++i]);
            } else if ("--engine".equals(args[i]) && i + 1 < args.length) {
                i++;   // read by main (engineOf), which chose the module to mount
            } else if ("--sources".equals(args[i]) && i + 1 < args.length) {
                i++;   // read by sources(args, ...) below
            } else if ("--write-stall".equals(args[i]) && i + 1 < args.length) {
                // how long a streamed answer's client may accept no bytes before it is cut (Transport.Listen; decision
                // 10, accepted by the owner 2026-12-09); read where the server is made, a value that is no whole
                // number of seconds from 1 to 29 refusing the start by name
                writeStall = args[++i];
            } else if ("--keep-alive".equals(args[i]) && i + 1 < args.length) {
                // how long a connection with no request on it is kept (Transport.Listen; the serving path's step 6),
                // read as --write-stall is
                keepAlive = args[++i];
            } else if ("--max-queries".equals(args[i]) && i + 1 < args.length) {
                // how much the transport takes in at once (Transport.Limits; the serving path's step 2, D4): read
                // where the server is made, as --write-stall is, a value out of its range refusing the start by name
                maxQueries = args[++i];
            } else if ("--max-control".equals(args[i]) && i + 1 < args.length) {
                maxControl = args[++i];
            } else if ("--max-body".equals(args[i]) && i + 1 < args.length) {
                maxBody = args[++i];
            } else if ("--stop-wait".equals(args[i]) && i + 1 < args.length) {
                stopWait = args[++i];
            } else if ("--run-deadline".equals(args[i]) && i + 1 < args.length) {
                // a run's deadline (Transport.Limits; the serving path's step 3, D6), read as the other limits are
                runDeadline = args[++i];
            } else if ("--busy-wait".equals(args[i]) && i + 1 < args.length) {
                // how long a request at lite's own door waits for a kept database in use before it is answered busy
                // (the serving path's D13; a setting since the user's ruling of 2026-12-15), read as the limits are
                busyWait = args[++i];
            } else if ("--duckdb-library".equals(args[i]) && i + 1 < args.length) {
                // the in-process database's C library (the serving path's step 8f, 2026-12-14): its connector loads it
                // on the first session that needs it, from the file the property names
                library = args[++i];
            } else if ("--kerberos-keytab".equals(args[i]) && i + 1 < args.length) {
                keytab = args[++i];
            } else if ("--kerberos-principal".equals(args[i]) && i + 1 < args.length) {
                principal = args[++i];
            } else if ("--uploads".equals(args[i]) && i + 1 < args.length) {
                uploads = args[++i];
            } else if ("--query-log".equals(args[i]) && i + 1 < args.length) {
                // the query log (step 9's S11, 2026-11-30): the planner's typed observer heard by the server, which
                // owns the file; off unless named
                QueryLog log = new QueryLog(java.nio.file.Path.of(args[++i]));
                com.legend.planner.PlanningObserver.install(log);
                // every line handed over is written before the process ends (the audit of step 9's S11, 2026-11-30: the
                // log's writer is a thread of its own)
                Runtime.getRuntime().addShutdownHook(new Thread(log::close));
            } else {
                try {
                    port = Integer.parseInt(args[i]);
                } catch (NumberFormatException e) {
                    System.err.println("Invalid port: " + args[i]);
                }
            }
        }

        if (library != null) {
            useLibrary(library);
        }
        String bind = System.getenv("LEGEND_LITE_BIND");
        java.net.InetAddress address = bind == null || bind.strip().isEmpty()
                ? java.net.InetAddress.getLoopbackAddress()
                : java.net.InetAddress.getByName(bind);
        if (!address.isLoopbackAddress()) {
            System.err.println("WARNING: LEGEND_LITE_BIND=" + bind + " exposes this server beyond this machine;"
                    + " a caller's model runs its connections' setup SQL on this host.");
        }
        String sources = sources(args, System.getenv("LEGEND_LITE_SOURCE_DIRS"));
        if (sources.equals(NO_SOURCES)) {
            System.err.println("NOTE: no --sources DIR given: a model's file: sources are refused (any widens to every"
                    + " file).");
        }
        LegendHttpServer server;
        Transport.Limits limits;
        java.time.Duration busy;
        try {
            limits = Transport.Limits.named(maxQueries, maxControl, maxBody, stopWait, runDeadline);
            busy = busyWait(busyWait);
            server = new LegendHttpServer(Origins.fromEnv(System.getenv("LEGEND_LITE_ALLOWED_ORIGINS")), queryStore,
                    sources, mount,
                    transport.at(new Transport.Listen(address, port, Transport.Listen.stall(writeStall),
                            Transport.Listen.keepAlive(keepAlive), limits)), busy, keytab, principal, uploads);
        } catch (IllegalArgumentException refused) {
            // a startup setting that names no folder, a --write-stall that is no whole number of seconds from 1 to
            // 29, a --keep-alive out of its range, a limit out of its range, or a --busy-wait out of its: refused by
            // name, the server not started
            System.err.println("ERROR: " + refused.getMessage());
            System.exit(2);
            return;
        }
        // the in-process databases' memory shared as many ways as queries run at once (a budget per engine, step 6)
        com.legend.base.EngineShare.set(limits.queries());
        server.start();
        // what is in force, said once: each default is read from this machine (Transport.Limits)
        // (a DuckDB file kept open is opened with its access mode alone, so its engine keeps DuckDB's own limit: the
        // audit of layer 4, 2026-12-15; a bound on what kept databases hold together is a named follow-up)
        System.out.println("Limits: " + limits.said() + "; each in-memory database 1/" + limits.queries()
                + " of the memory one would take alone (a DuckDB file kept open keeps DuckDB's own limit); lite's"
                + " API answers busy after " + busy.toSeconds() + " s of waiting for a kept database in use"
                + " (--busy-wait)");

        System.out.println();
        System.out.println("======================================");
        System.out.println("  Legend Studio Lite - Backend Ready");
        System.out.println("======================================");
        System.out.println();
        System.out.println("Endpoints:");
        System.out.println("  POST http://localhost:" + port + "/lsp         - LSP Protocol");
        System.out.println("  POST http://localhost:" + port + "/api/lite/v1/<operation> - legend-lite's own API");
        System.out.println("  POST http://localhost:" + port + "/api/lite/v1/model/check - every compile error");
        System.out.println("  GET  http://localhost:" + port + "/health         - Health check");
        System.out.println();
        System.out.println("Press Ctrl+C to stop");

        Runtime.getRuntime().addShutdownHook(new Thread(server::stop));
    }
}
