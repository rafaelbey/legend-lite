// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.cache.Hash;
import com.legend.executionplan.ExecutionPlan;

/**
 * THE SESSIONS A PLAN'S TARGET NAMES (execution plan step 3, 2026-10-09, docs/EXECUTION_PLAN_BOUNDARY_2026_10_05.md
 * §9): where the plan runner gets a session for a target -- the caller's own session ({@link #of}), or one opened
 * for the target and kept by it ({@link #shared}: a database the user names or a URL reaches is opened fresh per use,
 * an in-memory one is kept by the target's content so its tables persist across plans), its setup run once
 * ({@link #setUp}). Since D70 (2026-10-30, the seam's step A) this class holds sessions, never a connection: a
 * session is made by {@link Sessions} alone, and the handle stores here keep owned sessions and hand out views.
 */
public final class PlanSessions {
    private PlanSessions() {
    }

    /** Where the runner gets the session for a plan's target: the caller's own, or one opened and kept for the
     *  target. {@link #openToChange}: a session for a plan that WRITES (docs/WRITES_DESIGN_2026_10_18.md, decision A:
     *  a write runs on a database of its own, a database the user names or a URL reaches keeps it). A closed set of
     *  exec's own (2026-11-09, the user's question "why do we have any callbacks?"): a caller names one, exec decides by
     *  its rule; until then a caller's function decided, inside the run, which session a statement went to. */
    public sealed interface Source permits Marked, Admitting, Shared, Asking, Given, Acquired, Refusing, Lane,
            OnCatalog {
        Sessions.Session open(ExecutionPlan.Target target);

        default Sessions.Session openToChange(ExecutionPlan.Target target) {
            return open(target);
        }

        /** The statement origin the statements opened from these sessions are counted under (explicit since slice 5,
         *  2026-11-09: a thread-scoped mark until then). */
        default StatementOrigin mark() {
            return StatementOrigin.OTHER;
        }

        /** The files a plan's live sources may read on these sessions ({@link SourceAdmission}; L6, 2026-11-10): any
         *  file unless the caller fences them ({@link #admitting}; the user's ruling, A5: any file by default). */
        default SourceAdmission admitted() {
            return SourceAdmission.any();
        }
    }

    /** {@code sessions} on which a plan's live sources may read under {@code admitted}'s directories (L6, 2026-11-10:
     *  a test admits its resource roots; a server only what it is configured with). */
    public static Source admitting(Source sessions, SourceAdmission admitted) {
        return new Admitting(sessions, admitted);
    }

    private record Admitting(Source inner, SourceAdmission admitted) implements Source {
        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            return inner.open(target);
        }

        @Override
        public Sessions.Session openToChange(ExecutionPlan.Target target) {
            return inner.openToChange(target);
        }

        @Override
        public StatementOrigin mark() {
            return inner.mark();
        }
    }

    /** {@code sessions} whose statements are counted under {@code mark}. */
    public static Source marked(Source sessions, StatementOrigin mark) {
        Source inner = sessions instanceof Marked m ? m.inner() : sessions;
        return new Marked(inner, mark);
    }

    private record Marked(Source inner, StatementOrigin mark) implements Source {
        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            return inner.open(target);
        }

        @Override
        public Sessions.Session openToChange(ExecutionPlan.Target target) {
            return inner.openToChange(target);
        }

        @Override
        public SourceAdmission admitted() {
            return inner.admitted();
        }
    }

    /** The sessions kept by a target's content: a platform database or a held in-memory one, set up once, kept by the
     *  process's pool ({@link ConnectionPool}), closed when idle and made again. */
    private static final ConnectionPool.Kind<Sessions.Session> SHARED = Sessions.keptDatabases(
            "a plan's kept database");

    /** The named in-memory databases kept alive by a keeper session (the session that opened them): closing it lets
     *  the database go once no session joined to it is open. Kept in the process's pool, one a key,
     *  borrowed only to make or join it: each request's session is a connection of its own joined to it by its name, so
     *  requests on it run at once. One the pool closes stays alive while a joined session is open, and the next request
     *  makes another, under a name of its own ({@link #ATTEMPTS}). */
    private static final ConnectionPool.Kind<Named> NAMED = new ConnectionPool.Kind<>("named in-memory database",
            ConnectionPool.Shape.DATABASE, held -> !Sessions.closed(held.keeper()), held -> held.keeper().close());

    private record Named(Sessions.Session keeper, String name) {
    }

    private static final java.util.concurrent.atomic.AtomicLong ATTEMPTS = new java.util.concurrent.atomic.AtomicLong();

    /** The sessions a target opens for itself and keeps: the plan path's own (the server's, the readers'). */
    public static Source shared() {
        return shared(null);
    }

    /** {@link #shared()} of a run that signs in as {@code signIn} says, null where nobody does. */
    static Source shared(com.legend.caller.@com.legend.base.Nullable SignIn signIn) {
        return new Shared(signIn);
    }

    private record Shared(com.legend.caller.@com.legend.base.Nullable SignIn signIn) implements Source {
        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            Sessions.Session theirs = signedIn(target, signIn);
            return theirs != null ? theirs : openShared(target, signIn);
        }

        @Override
        public Sessions.Session openToChange(ExecutionPlan.Target target) {
            Sessions.Session theirs = signedIn(target, signIn);
            return theirs != null ? theirs : openOwn(target, signIn);
        }
    }

    /** The session of a connection that signs in, as {@code signIn} says, for this use alone; null for any other. */
    private static Sessions.@com.legend.base.Nullable Session signedIn(ExecutionPlan.Target target,
            com.legend.caller.@com.legend.base.Nullable SignIn signIn) {
        return switch (signIn) {
            case null -> asCaller(target, null);
            case com.legend.caller.SignIn.Asking a -> asCaller(target, a.who());
            case com.legend.caller.SignIn.Environment e -> byItsSecrets(target, e.values());
        };
    }

    /** The session of a connection that signs in as the person asking ({@code auth: DelegatedKerberos}, or a database
     *  that takes a token of theirs: {@link #byToken}), opened as {@code caller} with their ticket, for this use alone:
     *  never pooled, so nothing signed in outlives it. Null for any other connection, and on a database lite does not
     *  open so; refused where nobody signed in or there is no ticket for it, before anything is opened. */
    private static Sessions.@com.legend.base.Nullable Session asCaller(ExecutionPlan.Target target,
            com.legend.caller.@com.legend.base.Nullable Caller caller) {
        if (!(target.database() instanceof ExecutionPlan.Database.Declared d)) {
            return null;
        }
        DatabaseConnector connector = Connectors.of(d.connection().databaseType());
        if (!connector.tokenKinds().isEmpty()) {
            return byToken(target, d, connector, caller == null ? null : caller.token(connector.type().name()));
        }
        if (!(d.connection().authentication() instanceof com.legend.executionplan.AuthenticationSpec.DelegatedKerberos)) {
            return null;
        }
        java.util.Properties access = connector.callerAccess();
        if (access == null || !(connector.opening(d.connection()) instanceof Sessions.Opening.Url server)) {
            return null;
        }
        String opens = "connection '" + d.connection().qualifiedName() + "' opens as the person asking (auth:"
                + " DelegatedKerberos), and ";
        if (caller == null) {
            throw new com.legend.error.NotSignedIn(opens + "this request carried no Kerberos ticket that was read: send"
                    + " one (Authorization: Negotiate) to lite's own API, on a server started with --kerberos-keytab", false);
        }
        String unproven = caller.unproven();
        if (unproven != null) {
            throw new com.legend.error.NotSignedIn(opens + unproven, caller.known());
        }
        refuseFill(target, d, "a database reached by a URL");
        String refused;
        try {
            refused = caller.refusedAt(connector.callerService(d.connection()));
        } catch (java.io.IOException e) {
            String said = opens + e.getMessage();
            throw com.legend.error.DataError.database(com.legend.error.ErrorKind.CONNECTION_ERROR, null, said, said, e);
        }
        if (refused != null) {
            throw new com.legend.error.NotSignedIn(opens + refused, true);
        }
        return Sessions.asCaller(server, connector, access, caller, target.settings());
    }

    /** A session opened with {@code token}, its caller's own: never by the key or the password its connection names, which is
     *  for whoever runs a command by hand. */
    private static Sessions.Session byToken(ExecutionPlan.Target target, ExecutionPlan.Database.Declared d,
            DatabaseConnector connector, com.legend.caller.@com.legend.base.Nullable DatabaseToken token) {
        String opens = "connection '" + d.connection().qualifiedName() + "' opens as the person asking, and ";
        String database = connector.type().name();
        if (token == null) {
            throw new com.legend.error.NotSignedIn(opens + "this request carried no " + database + " token of theirs: send"
                    + " one (" + com.legend.caller.DatabaseToken.header(database) + ", and its kind in "
                    + com.legend.caller.DatabaseToken.kindHeader(database) + ") to lite's own API", true);
        }
        if (!connector.tokenKinds().contains(token.kind())) {
            throw new com.legend.error.NotSignedIn(opens + "a person signs in to " + database + " with a token of the kind "
                    + String.join(" or ", connector.tokenKinds()) + ", not " + token.kind(), true);
        }
        if (!(connector.opening(d.connection()) instanceof Sessions.Opening.Url server)) {
            throw new IllegalStateException(database + " is opened with a token at no address");
        }
        refuseFill(target, d, "a database reached by a URL");
        return Sessions.withToken(server, connector, connector.tokenAccess(token), token, opens, target.settings());
    }

    /** The sessions of a plan that writes, a command's: each opened as {@code signIn} says. */
    static Source signedIn(com.legend.caller.SignIn signIn) {
        return switch (signIn) {
            case com.legend.caller.SignIn.Environment e -> shared(e);
            case com.legend.caller.SignIn.Asking a -> new Asking(a.who());
        };
    }

    /** The session of a connection whose model names its secrets by reference and whose database is signed in to so
     *  ({@link DatabaseConnector#signsIn}), signed in with the values {@code environment} holds under those names, as
     *  legend-engine's environment vault reads them; null for any other connection. */
    private static Sessions.@com.legend.base.Nullable Session byItsSecrets(ExecutionPlan.Target target,
            java.util.Map<String, String> environment) {
        if (!(target.database() instanceof ExecutionPlan.Database.Declared d)) {
            return null;
        }
        DatabaseConnector connector = Connectors.of(d.connection().databaseType());
        java.util.Properties credentials = connector.signsIn(d.connection().authentication(), secrets(
                d.connection().qualifiedName(), environment));
        if (credentials == null || !(connector.opening(d.connection()) instanceof Sessions.Opening.Url server)) {
            return null;
        }
        refuseLoads(target, d, "a database reached by a URL");
        return Sessions.signedIn(server, connector, credentials, target.settings());
    }

    /** The value {@code environment} holds under each name {@code connection} signs in with. */
    private static java.util.function.UnaryOperator<String> secrets(String connection,
            java.util.Map<String, String> environment) {
        return variable -> {
            String value = environment.get(variable);
            if (value == null || value.strip().isEmpty()) {
                throw new IllegalArgumentException("connection '" + connection + "' signs in with the environment variable "
                        + variable + ", which is not set");
            }
            return value;
        };
    }

    /** The catalogs {@code d}'s statements name tables of, each signed in to with the values its environment holds. Refused
     *  where whoever runs the plan has none: what a file is told of, every session on it reads. */
    private static java.util.List<DatabaseConnector.Catalog> catalogs(ExecutionPlan.Database.Declared d,
            com.legend.caller.@com.legend.base.Nullable SignIn signIn) {
        return d.connection().catalogs().stream().map(c -> {
            if (!(signIn instanceof com.legend.caller.SignIn.Environment e)) {
                throw new com.legend.error.NotImplementedException("connection '" + d.connection().qualifiedName() + "' has its"
                        + " tables in the catalog " + c.connection() + ", which is signed in to by whoever runs a command"
                        + " by hand: lite's server does not yet, for one who asks it");
            }
            if (!(c.authentication() instanceof com.legend.executionplan.AuthenticationSpec.VaultUserNamePassword names)) {
                throw new IllegalStateException("the catalog " + c.connection() + " is signed in to by no id and secret: a"
                        + " planner defect");
            }
            var secret = secrets(c.connection(), e.values());
            String base = names.baseVaultReference() == null ? "" : names.baseVaultReference();
            com.legend.executionplan.Connection.SignIn way = c.signsIn().stream().filter(s -> !s.values().contains(
                    com.legend.executionplan.Connection.SignIn.Value.token)).findFirst().orElseThrow(() ->
                            new IllegalStateException("the catalog " + c.connection() + " has no statement that signs in by an id"
                                    + " and a secret: a planner defect"));
            return new DatabaseConnector.Catalog(c, way, way.values().stream().map(v -> secret.apply(base + switch (v) {
                case id -> names.userNameVaultReference();
                case secret -> names.passwordVaultReference();
                case token -> throw new IllegalStateException("a token is not asked of the environment");
            })).toList());
        }).toList();
    }

    /** Opened as {@code caller}, for this run alone: a connection that opens as anybody else is refused by name. */
    private record Asking(com.legend.caller.Caller caller) implements Source {
        /** {@inheritDoc} None: a database that is opened as a person is a server's, which reads no file here. */
        @Override
        public SourceAdmission admitted() {
            return new SourceAdmission(java.util.List.of(), " (a command run as the person asking reads no file of the"
                    + " server's machine)");
        }

        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            Sessions.Session theirs = asCaller(target, caller);
            if (theirs == null) {
                throw new IllegalArgumentException("the server runs a command as the person asking, and "
                        + (target.database() instanceof ExecutionPlan.Database.Declared d ? "connection '"
                                + d.connection().qualifiedName() + "'" : "this database") + " does not open as them: that"
                        + " is a Postgres connection with auth: DelegatedKerberos, or a Snowflake one. On any other, run the"
                        + " command as yourself: the server program's load, refresh and deploy, Python or a page");
            }
            return theirs;
        }
    }

    /** A source that opens nothing, refusing by name ({@code why}): a plan that sends no statement (a constant answer)
     *  runs on it. */
    public static Source refusing(String why) {
        return new Refusing(why);
    }

    /** A source whose every target names the graph's SYSTEM database, opened through {@code system}'s leases (the
     *  process's catalog, its run's turn taken; L4's product half, 2026-11-10: a product query reading the metamodel
     *  alone); any other target refused by name. */
    public static Source system(SystemDatabase.Leases system) {
        return new OnCatalog(system);
    }

    private record OnCatalog(SystemDatabase.Leases system) implements Source {
        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            if (!(target.database() instanceof ExecutionPlan.Database.System)) {
                throw new IllegalStateException("a plan answered on the system catalog names another database: "
                        + target.database());
            }
            return Sessions.view(system.sessionFor(target));
        }
    }

    private record Refusing(String why) implements Source {
        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            throw new IllegalStateException(why);
        }
    }

    /**
     * A SERVER LANE'S SESSIONS (the PCT's, moved here from its harness as data, 2026-11-09): a target with setup on the
     * plan's own sessions ({@link #shared}: a server's database is the user's, so its own source refuses it by name);
     * any other on {@code held}, the lane's held session, where it holds one, else on a new owned session from
     * {@code fresh}, closed with the plan's use of it. (A target whose session statements were more than the dialect's
     * options -- the system metamodel store's session tables, round 14 -- took a new session even beside a held one,
     * until B4, 2026-11-11: the store is the process's in-process catalog.)
     */
    public static Source lane(Sessions.@com.legend.base.Nullable Session held, Sessions.Opener fresh) {
        return new Lane(held, java.util.Objects.requireNonNull(fresh, "fresh"));
    }

    private record Lane(Sessions.@com.legend.base.Nullable Session held, Sessions.Opener fresh) implements Source {
        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            if (!target.loads().isEmpty()) {
                return openShared(target, null);
            }
            Sessions.Session h = held;
            return h != null ? Sessions.view(h) : Sessions.open(fresh);
        }
    }

    /** The caller's own session for every target: a non-closing view of it ({@link Sessions#view}). The one way a
     *  held session reaches the runner (D70): a connection enters through {@link Sessions#owned} or
     *  {@link Sessions#borrowed} first. */
    public static Source of(Sessions.Session session) {
        return of(session, null);
    }

    /** {@link #of(Sessions.Session)} where a target naming the graph's SYSTEM database
     *  ({@link ExecutionPlan.Database.System}) opens {@code system}'s session for it instead -- a non-closing view, as
     *  the caller's own (the test-is-the-product plan's M10a: the body driver holds the graph's system database,
     *  opened once per graph -- its store written by the plan's own seed step -- and hands it here; the runner knows
     *  no database). Null {@code system}: every target the caller's session. */
    public static Source of(Sessions.Session session, SystemDatabase.@com.legend.base.Nullable Leases system) {
        return new Given(session, system);
    }

    private record Given(Sessions.Session session, SystemDatabase.@com.legend.base.Nullable Leases system)
            implements Source {
        @Override
        public Sessions.Session open(ExecutionPlan.Target target) {
            var sys = system;
            if (target.database() instanceof ExecutionPlan.Database.System && sys != null) {
                // the system database's leases make and establish what its target loads (the catalog, L4b)
                return Sessions.view(sys.sessionFor(target));
            }
            // the caller's session as it set it up: a target that loads data would run without it, refused by name,
            // never skipped (the re-audit's A-3, 2026-11-09: until then this source ran none and said nothing)
            refuseUnrun(target, "a session the caller holds, as it set it up", false);
            return Sessions.view(session);
        }
    }

    /** {@code target}'s loads and its project's refusal, refused by name where {@code what} runs them not: every load,
     *  or (where {@code acquires}) every one but its acquisition's ({@code PER_ACQUISITION}). A source runs the loads its
     *  target names or refuses the target: never a plan run with less data than it names (the re-audit's A-3). */
    static void refuseUnrun(ExecutionPlan.Target target, String what, boolean acquires) {
        java.util.List<ExecutionPlan.Load> unrun = target.loads().stream()
                .filter(l -> !(acquires && l.cadence() == ExecutionPlan.Load.Cadence.PER_ACQUISITION)).toList();
        ExecutionPlan.Project project = switch (target.database()) {
            case ExecutionPlan.Database.Declared d -> d.project();
            case ExecutionPlan.Database.Platform p -> p.project();
            case ExecutionPlan.Database.System s -> null;
        };
        if (!unrun.isEmpty()) {
            throw new IllegalStateException("the plan's target names " + unrun.size() + " load(s) "
                    + unrun.stream().map(ExecutionPlan.Load::cadence).collect(java.util.stream.Collectors.toCollection(
                            () -> java.util.EnumSet.noneOf(ExecutionPlan.Load.Cadence.class))) + " that " + what
                    + " does not run: a database the platform makes runs them (the project's databases), never skipped");
        }
        if (project != null && project.refused() != null) {
            throw new IllegalArgumentException(project.refused().sentence());
        }
    }

    /** {@link #of(Sessions.Session)} with {@code target}'s loads established on the session first, once
     *  ({@link ExecutionPlan.Load.Cadence#PER_ACQUISITION}: the session is acquired for the target): run INSIDE the
     *  plan's run, when the runner first opens a session of this source (THE WALL's rule 3, 2026-11-06), each through
     *  the one deliverer ({@link PlanRunner#establishOn}). Until L2 (2026-11-09) the target's {@code setup}. */
    public static Source acquired(Sessions.Session session, ExecutionPlan.Target target) {
        // its ONCE loads and its project's refusal are the made database's: refused by name on a session the caller
        // holds (the re-audit's A-3, 2026-11-09: until then skipped silently)
        refuseUnrun(target, "a session acquired for it", true);
        return new Acquired(session, target);
    }

    /** {@link #acquired} on a session of a database made for the target -- a project's own ({@link #projectDatabase}),
     *  its ONCE loads run and its refusal raised where it was made: what each acquisition establishes, run here. */
    public static Source acquiredOnMade(Sessions.Session session, ExecutionPlan.Target target) {
        return new Acquired(session, target);
    }

    private static final class Acquired implements Source {
        private final Sessions.Session session;
        private final ExecutionPlan.Target target;
        // [0] established, [1] an establishing that failed: never run again on the same source (some of its steps ran)
        private final boolean[] state = {false, false};

        Acquired(Sessions.Session session, ExecutionPlan.Target target) {
            this.session = session;
            this.target = target;
        }

        @Override
        public Sessions.Session open(ExecutionPlan.Target t) {
            synchronized (state) {
                if (state[1]) {
                    throw new IllegalStateException("the session's loads failed on its first open, and are not run"
                            + " again (some of their steps ran)");
                }
                if (!state[0]) {
                    state[1] = true;
                    boolean loaded = false;
                    try {
                        loads(session, target);
                        loaded = true;
                    } finally {
                        if (!loaded) {
                            // a kept database its loads left part-way is never lent again: made anew by the next
                            // request that needs it
                            Sessions.spoil(session);
                        }
                    }
                    state[1] = false;
                    state[0] = true;
                }
            }
            // the loads established above: a view of the session for every target (the caller's own, never the
            // source that refuses a target's loads)
            return Sessions.view(session);
        }
    }

    /** {@code target}'s loads established on {@code session} now, inside the run that acquired it. */
    private static void loads(Sessions.Session session, ExecutionPlan.Target target) {
        loads(session, target, ExecutionPlan.Load.Cadence.PER_ACQUISITION);
    }

    /** {@code target}'s loads of {@code cadence} established on {@code session}: its acquisition's, or the project's
     *  Data where the platform makes its database ({@link #made}). */
    private static void loads(Sessions.Session session, ExecutionPlan.Target target,
            ExecutionPlan.Load.Cadence cadence) {
        java.util.List<ExecutionPlan.Load> loads = target.loads().stream().filter(l -> l.cadence() == cadence)
                .toList();
        for (ExecutionPlan.Load load : loads) {
            PlanRunner.establishOn(load, session);
        }
    }

    /** A session on the target's database kept by the target's content (its setup run once when opened): a view of a
     *  stored owned session, or an owned session of the target's own where the database keeps itself (the user's
     *  named in-memory database, a URL). */
    private static Sessions.Session openShared(ExecutionPlan.Target target,
            com.legend.caller.@com.legend.base.Nullable SignIn signIn) {
        // a kept database is reached without its loads running: each verified against its content where the key that
        // finds it is made (the re-audit's A-7, 2026-11-09)
        target.loads().forEach(PlanRunner::verifyIdentity);
        Hash key = Hash.ofUtf8(com.legend.executionplan.PlanJson.writeTarget(target));
        return switch (target.database()) {
            // the graph's system database is the body driver's (opened once per graph, its store the plan's seed step):
            // it reaches the runner through a caller's source with a system opener (M10a), never the shared one
            case ExecutionPlan.Database.System s -> throw new IllegalStateException("a target naming the graph's system"
                    + " database on " + s.type() + " opens through its holder's sessions source, not the shared one");
            case ExecutionPlan.Database.Platform p -> Sessions.lent(SHARED, key,
                            () -> setUpOpened(Sessions.openPrivate(p.type(), target.settings()), target));
            case ExecutionPlan.Database.Declared d -> {
                DatabaseConnector connector = Connectors.of(d.connection().databaseType());
                if (connector.ownSessions()) {
                    refuseLoads(target, d, "a database its connector opens");
                    yield connector.open(d.connection());
                }
                yield switch (Sessions.openingFor(d.connection())) {
                    case Sessions.Opening.Held h -> Sessions.lent(SHARED, key,
                                    () -> setUpOpened(Sessions.openHeld(h, target.settings()), target));
                    case Sessions.Opening.Named n -> {
                        String usersName = n.name();
                        if (usersName != null) {
                            refuseLoads(target, d, "an in-memory database the user named ('" + usersName + "')");
                            yield Sessions.openNamed(n, usersName, target.settings());
                        }
                        ConnectionPool.Lent<Named> named = ConnectionPool.inUse().borrow(NAMED,
                                new ConnectionPool.Key(java.util.List.of(key.hex())), () -> {
                                    String name = "plan_" + key.hex().substring(0, 16) + "_"
                                            + ATTEMPTS.incrementAndGet();
                                    return new Named(setUpOpened(Sessions.openKept(n, name, target.settings()),
                                            target), name);
                                }, com.legend.base.RunScope.waitControl());
                        try {
                            // joined, then given back at once: the joined session keeps the database alive
                            yield Sessions.joinKept(n, named.held().name(), target.settings());
                        } finally {
                            named.giveBack(true);
                        }
                    }
                    // a kept file (D27): no load reaches it here, and a read makes no file
                    case Sessions.Opening.Url u -> {
                        refuseLoads(target, d, "a database reached by a URL");
                        yield Sessions.open(u, connector, target.settings(), false, target.plannedSession(),
                                catalogs(d, signIn));
                    }
                };
            }
        };
    }

    /** A session of the target's own for a plan that writes: a private database set up for it, or the database the
     *  user names or the URL reaches (shared: those keep themselves). */
    private static Sessions.Session openOwn(ExecutionPlan.Target target,
            com.legend.caller.@com.legend.base.Nullable SignIn signIn) {
        return switch (target.database()) {
            case ExecutionPlan.Database.System s -> throw new IllegalStateException("a target naming the graph's system"
                    + " database on " + s.type() + " is read-only: no plan writes it");
            case ExecutionPlan.Database.Platform p -> setUpOpened(Sessions.openPrivate(p.type(), target.settings()), target);
            case ExecutionPlan.Database.Declared d -> switch (Sessions.openingFor(d.connection())) {
                case Sessions.Opening.Held h -> setUpOpened(Sessions.openHeld(h, target.settings()), target);
                case Sessions.Opening.Named n -> {
                    if (n.name() != null) {
                        yield openShared(target, signIn);
                    }
                    String name = "plan_own_" + ATTEMPTS.incrementAndGet();
                    yield setUpOpened(Sessions.openKept(n, name, target.settings()), target);
                }
                // the database the URL reaches, taken to write (made where it is not there): a kept file (the serving
                // path's D27), read-write as every kept file is
                case Sessions.Opening.Url u -> {
                    refuseLoads(target, d, "a database reached by a URL");
                    yield Sessions.open(u, Connectors.of(d.connection().databaseType()), target.settings(), true,
                            target.plannedSession(), catalogs(d, signIn));
                }
            };
        };
    }

    private static void refuseLoads(ExecutionPlan.Target target, ExecutionPlan.Database.Declared d, String what) {
        if (!target.loads().isEmpty()) {
            throw new IllegalStateException("connection '" + d.connection().qualifiedName() + "' is " + what
                    + ", and the plan loads data into it: never run on it");
        }
    }

    /** The projects' own databases (C5), kept by their identity: made once, then reused, closed when idle and made
     *  again by the process's pool ({@link ConnectionPool}). */
    private static final ConnectionPool.Kind<Sessions.Session> PROJECTS = Sessions.keptDatabases(
            "a project's database");

    /** The server's session source: each plan's target opened as a project's own database ({@link #projectDatabase})
     *  -- a declared connection by {@code Sessions}' opening, the platform's engine for a runtime binding only model
     *  data. {@code ConnectionResolver.SOURCE} until slice 5 (2026-11-09): the source is the runtime's, named here, so
     *  the server names no runtime class. */
    public static final SessionSource PROJECT_DATABASES = new SessionSource.ProjectDatabases(null);

    /**
     * A PROJECT'S OWN DATABASE for {@code target} (docs/ONE_PLATFORM_PROGRAM_2026_10_12.md C5; the plan-as-data design's
     * hole 7, the user's go of 2026-11-08): found or made from the plan's target alone, never the model -- kept by the
     * database's identity (its connection and its project: named by what it holds, so an edited row is a fresh database
     * and two models whose stores differ never share one, type audit D100), made ONCE with the project's
     * {@code made} steps where this makes the database itself (a held in-memory one), kept for the process. An
     * unnamed in-memory database and the platform's are keyed apart by the project and filled with nothing (as the
     * server kept them); a URL's or a user-named database is the user's own and opens as it is. The per-query setup
     * is not run here: the door runs the target's setup on each query ({@code com.legend.exec.ProductRun.Establish}), as legend-engine
     * establishes a connection on every acquisition.
     */
    public static Sessions.Session projectDatabase(ExecutionPlan.Target target) {
        return projectDatabase(target, null);
    }

    /** {@link #projectDatabase(ExecutionPlan.Target)} of a run that signs in as {@code signIn} says, null where nobody
     *  does. */
    static Sessions.Session projectDatabase(ExecutionPlan.Target target,
            com.legend.caller.@com.legend.base.Nullable SignIn signIn) {
        // a plan the server did not plan names no project: refused by name, never an empty database shared by every
        // model (the follow-up audit, 2026-11-09: since the project is the server's road's alone, TypedQuery.projectPlan)
        ExecutionPlan.Project project = switch (target.database()) {
            case ExecutionPlan.Database.Platform p -> p.project();
            case ExecutionPlan.Database.Declared d -> d.project();
            case ExecutionPlan.Database.System s -> null;
        };
        if (project == null && !(target.database() instanceof ExecutionPlan.Database.System)) {
            throw new IllegalArgumentException("the server's project databases run a plan the server planned "
                    + "(TypedQuery.projectPlan); this plan's target names no project: " + target.database());
        }
        Sessions.Session theirs = signedIn(target, signIn);
        if (theirs != null) {
            return theirs;
        }
        Hash key = projectKey(target);
        return switch (target.database()) {
            case ExecutionPlan.Database.System s -> throw new IllegalStateException("a target naming the graph's system"
                    + " database on " + s.type() + " opens through its holder's sessions source, not a project's");
            // a kept session serves one request at a time (§3 rule 4, A4): the view holds its lock until closed
            case ExecutionPlan.Database.Platform p -> Sessions.lent(PROJECTS, key,
                    () -> made(Sessions.openPrivate(p.type(), target.settings()), target));
            case ExecutionPlan.Database.Declared d -> {
                DatabaseConnector connector = Connectors.of(d.connection().databaseType());
                if (connector.ownSessions()) {
                    refuseFill(target, d, "a database its connector opens");
                    yield connector.open(d.connection());
                }
                yield switch (Sessions.openingFor(d.connection())) {
                    // a kept file (D27), read-write as every kept file is: the target's acquisition loads may
                    // write it (a connection's declared test data, run on each query)
                    case Sessions.Opening.Url u -> {
                        refuseFill(target, d, "a database reached by a URL");
                        yield Sessions.open(u, connector, target.settings(), !target.loads().isEmpty(),
                                target.plannedSession(), catalogs(d, signIn));
                    }
                    // a named in-memory database is kept alive by its name: the user's, else one per project and
                    // connection (D5), made once with the project's Data; its maker is the kept session, served one
                    // request at a time as every kept store's is (§3 rule 4; the correctness audit's C2, 2026-11-10:
                    // until then each use opened a new, unlocked connection to it, so two requests' drops, makes and
                    // inserts interleaved)
                    case Sessions.Opening.Named n -> {
                        if (n.name() != null) {
                            refuseFill(target, d, "an in-memory database the user named ('" + n.name() + "')");
                            yield Sessions.openNamed(n, n.name(), target.settings());
                        }
                        // made with openKept, so closing it lets the database go (PR #217's ask 5: with openNamed
                        // it outlived its session, so a keeper that closed it freed nothing), and a name of its own
                        // each make, so one made again starts empty
                        yield Sessions.lent(PROJECTS, key, () -> made(Sessions.openKept(n, "c_"
                                + key.hex().substring(0, 16) + "_" + ATTEMPTS.incrementAndGet(), target.settings()),
                                target));
                    }
                    case Sessions.Opening.Held h -> Sessions.lent(PROJECTS, key,
                            () -> made(Sessions.openHeld(h, target.settings()), target));
                };
            }
        };
    }

    /**
     * A project's database's KEEPING KEY: what the database holds -- its connection and its project (whose key names the
     * stores, the Data rows and the declared test data: the planner's) -- and the ONCE loads it is made with, BY
     * IDENTITY, each verified against its content first (the re-audit's A-7, 2026-11-09: a kept database is reached
     * without its loads running, so a load claiming another fill's identity is refused here). A query's own
     * per-acquisition loads and session statements are not what the database holds, so they name none (the re-audit's
     * A-4: until then the whole target was hashed, and a query reading the metamodel's tables kept a database of its
     * own, with the whole fill; the M1 correctness audit's C1 is kept by the project's key).
     */
    public static Hash projectKey(ExecutionPlan.Target target) {
        // the database and the settings it is made with: no session statement, no load and no read-back is what it
        // holds (the plan's writer's, J2: exec builds no plan record)
        StringBuilder key = new StringBuilder(com.legend.executionplan.PlanJson.writeHeldDatabase(target));
        for (ExecutionPlan.Load load : target.loads()) {
            if (load.cadence() == ExecutionPlan.Load.Cadence.ONCE) {
                PlanRunner.verifyIdentity(load);
                key.append('\u0001').append(load.identity());
            }
        }
        return Hash.ofUtf8(key.toString());
    }

    /** {@code session} made into the project's database: the project's refusal raised, then the target's ONCE loads
     *  (the project's Data rows, S171) run on it once, as a run of their own (THE WALL: a statement is sent only inside a
     *  plan's run), under the SEED mark; a failure closes it. Kept by the caller for the process; each query's
     *  PER_ACQUISITION loads run on the session it acquires ({@link #acquired}). */
    private static Sessions.Session made(Sessions.Session session, ExecutionPlan.Target target) {
        return closedOnFailure(session, () -> {
            refuseRefused(target);
            try (var run = com.legend.base.RunScope.enter()) {
                loads(session, target, ExecutionPlan.Load.Cadence.ONCE);
            }
        });
    }

    /** The project's refusal, raised where its database would be made (the model's Data rows cannot make it). */
    private static void refuseRefused(ExecutionPlan.Target target) {
        ExecutionPlan.Project project = switch (target.database()) {
            case ExecutionPlan.Database.Declared d -> d.project();
            case ExecutionPlan.Database.Platform p -> p.project();
            case ExecutionPlan.Database.System s -> null;
        };
        if (project != null && project.refused() != null) {
            throw new IllegalArgumentException(project.refused().sentence());
        }
    }

    /** A project's Data (a ONCE load), or its refusal, for a database the platform does not make: refused by name, never
     *  loaded into the user's own database nor skipped (the planner plans neither there: ConnectionSpecification's
     *  platformMakes, the one rule). */
    private static void refuseFill(ExecutionPlan.Target target, ExecutionPlan.Database.Declared d, String what) {
        boolean fills = target.loads().stream().anyMatch(l -> l.cadence() == ExecutionPlan.Load.Cadence.ONCE);
        if (fills || (d.project() != null && d.project().refused() != null)) {
            throw new IllegalStateException("connection '" + d.connection().qualifiedName() + "' is " + what
                    + ", and the plan fills it with its project's Data: never run on it");
        }
    }

    /** {@code session} with {@code target}'s loads established on it, as a run of their own; a load that fails closes
     *  the session it was opened for, the load's failure the one told. */
    private static Sessions.Session setUpOpened(Sessions.Session session, ExecutionPlan.Target target) {
        // a database the platform made for the target: the project's refusal, its Data (ONCE), then what each
        // acquisition establishes (the M1 tenets audit's finding 1: until then the ONCE loads were skipped here)
        return closedOnFailure(session, () -> {
            refuseRefused(target);
            loads(session, target, ExecutionPlan.Load.Cadence.ONCE);
            loads(session, target);
        });
    }

    /** {@code session} after {@code work} ran on it; closed, and the failure raised, where {@code work} fails. */
    private static Sessions.Session closedOnFailure(Sessions.Session session, Runnable work) {
        try {
            work.run();
            return session;
        } catch (RuntimeException | Error e) {
            try {
                session.close();
            } catch (com.legend.error.DataError closing) {
                e.addSuppressed(closing);
            }
            throw e;
        }
    }
}
