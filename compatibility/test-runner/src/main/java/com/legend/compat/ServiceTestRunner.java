// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compat;

import com.legend.edge.PureMessages;
import com.legend.edge.PureV1Writer;


import com.legend.Compiler;
import com.legend.testdoor.TestExecution;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.PureModelContext;
import com.legend.model.AuthenticationSpec;
import com.legend.model.ConnectionDefinition;
import com.legend.model.ConnectionSpecification;
import com.legend.model.DataDefinition;
import com.legend.model.DatabaseDefinition;
import com.legend.model.FunctionDefinition;
import com.legend.model.ImportScope;
import com.legend.model.JsonModelConnection;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PackageableElement;
import com.legend.model.RuntimeDefinition;
import com.legend.model.ServiceDefinition;
import com.legend.protocol.Protocol;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.CBoolean;
import com.legend.protocol.spec.CFloat;
import com.legend.protocol.spec.CInteger;
import com.legend.protocol.spec.CString;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;
import com.legend.protocol.spec.Variable;
import com.legend.test.PureTestRunner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * THE TEST-SUITE RUNNER — runs a {@code Service}'s, a {@code Mapping}'s or a function's {@code testSuites}
 * through the platform and returns one {@link Result} per atomic test. The
 * rules are the engine's testable framework's ({@code ServiceTestRunner} /
 * {@code TestRuntimeBuilder} / {@code TestAssertionEvaluator}, 4.145.0),
 * implemented here from the spec; docs/DEFERRED_TEST_EXECUTION.md is the
 * charter. The product surface: a user with test suites on services is the
 * caller; the stress corpus is one.
 *
 * <p>The engine's design, followed exactly: a suite runs against a TEST
 * RUNTIME — the service's mappings with every store bound to a connection
 * that CARRIES the suite's data — and the platform loads that data when it
 * establishes the connection. Here (since 2026-12-08) the data is a FIXTURE: a
 * seeding runtime, the platform's execution overlay ({@link
 * PureModelContext#withExecutionOverlay}) whose one {@code LocalH2}-shaped
 * connection carries the suite's provisioned CSV as {@code testDataSetupCsv},
 * runs a body that computes nothing on a session when it opens, and the bodies
 * plan over a twin runtime whose connection carries no data. This
 * runner opens and closes sessions and hands them to the platform; it
 * executes no SQL of its own (tenet #1), like {@link PureTestRunner}.
 *
 * <ul>
 *   <li><b>provisioning</b>: {@code data: [ connections: [ id: ... ] ]}
 *       addresses the runtime's connection by its id ({@code store: [ id:
 *       conn ]}); the compact form's resolvers address the STORE. A
 *       {@code Reference} resolves to the {@code ###Data} element's body;
 *       {@code Relational} CSV becomes the test connection's data. Any other
 *       data kind is SKIPPED, loudly;</li>
 *   <li><b>sessions</b> ({@link Sessions}): {@code FRESH_PER_TEST} opens a
 *       new session for every test — the engine's shape, a fresh database per
 *       run, the fixture run on it first; {@code SHARED} (both stress lanes'
 *       since 2026-12-08) keeps one session per distinct provisioning, the
 *       fixture run on it once when it opens, for every test whose program has
 *       no statement effects; an effectful body gets a private session,
 *       seeded by the fixture, and closed after it;</li>
 *   <li><b>execution</b>: parameters bind as query VARIABLES ({@code let}
 *       statements ahead of the body — never text substitution); the body
 *       executes through the ONE production entry
 *       ({@link Execution#runProgram}) against the test runtime;</li>
 *   <li><b>serialization</b>: {@code PURE_TDSOBJECT} (and {@code RAW})
 *       render a tabular result as one object per row keyed by column; a
 *       graph result is the JSON envelope the platform produced
 *       ({@code {"builder":{"_type":"json"},"values":[...]}}, the engine's
 *       DEFAULT for a serialize root); a scalar or collection renders as
 *       its value(s); DEFAULT on a tabular result is SKIPPED, loudly;</li>
 *   <li><b>judgment</b>: {@code EqualToJson} through {@link EqualToJson}
 *       (null ≡ missing, unordered arrays, exact decimals), and {@code EqualTo}
 *       on the text the service writes, and a Relation's rows ({@link ExpectedRelation}). Other assertion kinds FAIL, refused by name (census F14, 2026-12-06: until then SKIPPED, a test no verdict was given counted
 *       apart from the failures) — never a silent pass.</li>
 * </ul>
  *
 * <p>At the compatibility edge (phase D's D1.4, 2026-11-15): a Legend service's test is legend-engine's, its expected
 * data in legend-engine's serialization formats ({@code PURE_TDSOBJECT}, {@link TdsObjectsWriter}; a graph fetch's
 * JSON envelope), so the runner and its writer moved here from {@code com.legend.test} and {@code com.legend.result}
 * (the edge depends on the product, never the reverse: G5).
 */
public final class ServiceTestRunner implements AutoCloseable {

    public enum Status { PASS, FAIL, SKIPPED }

    /** How sessions are handed out. */
    public enum Sessions {
        /** A new session per test, seeded by the platform on establishment —
         *  the engine's own shape (a fresh test database per run). */
        FRESH_PER_TEST,
        /** One seeded session per distinct provisioning, shared by every
         *  read-only test; a body with statement effects gets its own. */
        SHARED
    }

    /** One atomic test's outcome, of the service or mapping {@code testable}. {@code reason} names the first failed
     *  assertion's difference, the skip's cause, or the phase that raised; {@code feature}, what lite does not have where
     *  the product refused the test and names it. */
    public record Result(String testable, String suiteId, String testId, Status status,
                         String reason, long millis,
                         com.legend.error.@com.legend.base.Nullable CatalogFeature feature) {
        public boolean pass() {
            return status == Status.PASS;
        }
    }

    /** A test the runner cannot run (its provisioning, its runtime): the reason travels as the result. */
    private static final class Skip extends RuntimeException {
        Skip(String why) {
            super(why);
        }
    }

    /** An assertion the runner does not judge: the test FAILS, refused by name (census F14, 2026-12-06; AGENTS.md
     *  invariant 4) -- an assertion is the test's verdict, and a test whose verdict no judge gave is no skip. */
    private static final class Refused extends RuntimeException {
        Refused(String why) {
            super(why);
        }
    }

    /** The one door a project's tests run at: legend-engine's edition, its options and its hook. */
    private static final EngineProjectAudience DOOR = EngineProjectAudience.INSTANCE;

    private final PureModelContext ctx;
    private final PureTestRunner.Sessions opener;
    private final Sessions policy;
    /** The database the opener's sessions are: the test connection declares
     *  it, so the platform picks that dialect (an H2 session refuses a
     *  runtime whose connections declare anything else). */
    private final ConnectionDefinition.DatabaseType sessionType;
    /** The data a session is seeded with → the shared session (SHARED policy). One database per distinct data set,
     *  whichever runtimes read it (2026-11-07: keyed by runtime, the stress lane held 46 seeded databases, 26 of them
     *  the same stress::TestData, ~340 MB each); held only once its fixture ran, so a second runtime over the same data
     *  seeds nothing. */
    private final Map<List<ProvisionKey>, com.legend.exec.Sessions.Session> shared = new LinkedHashMap<>();
    /** the runtime and its provisioning, BY VALUE → the test runtime (an
     *  overlay context + its runtime name). Value records, never a hash of
     *  the data: two suites whose CSVs differ but hash alike ("Aa"/"BB")
     *  used to share one runtime and the second ran on the first's rows
     *  (rebuild W0.6 push 8). */
    private final Map<RuntimeKey, TestRuntime> runtimes = new LinkedHashMap<>();

    /** One CSV table of a provisioning, by value (no source position: the
     *  same data declared twice, inline or through a {@code ###Data}
     *  reference, is the same provisioning). */
    private record CsvTableKey(String schema, String table, String values) {
    }

    /** A provisioning unit by value: the store and its tables. */
    private record ProvisionKey(List<String> stores, List<CsvTableKey> tables) {
    }

    /** A test runtime's identity: the service runtime, the mappings queried on it, its documents and every
     *  provisioning. */
    private record RuntimeKey(String runtimeFqn, List<String> mappings, List<JsonModelConnection> documents,
            List<ProvisionKey> provisions) {
    }

    /** A suite's test runtime: the overlay context that resolves it, by name, and the data it is seeded with (the
     *  shared session's key). */
    private record TestRuntime(PureModelContext ctx, String runtimeFqn, List<ProvisionKey> data,
            @com.legend.base.Nullable PureModelContext seedCtx, @com.legend.base.Nullable String seedRuntimeFqn) {
        TestRuntime(PureModelContext ctx, String runtimeFqn, List<ProvisionKey> data) {
            this(ctx, runtimeFqn, data, null, null);
        }
    }

    // A SUITE'S DATA, LOADED AS A FIXTURE WHEN A SESSION OPENS (the CI clean sheet, 2026-12-08; the user: "load once
    // upfront", as the corpus runner runs a package's setups as a fixture; legend-engine seeds a test connection when
    // it ESTABLISHES it): the data is a fixture over a seeding runtime, whose connection carries the suite's CSV, run
    // when a session opens -- once per shared session, and before the body on a private one (a body with statement
    // effects) -- through the same admit as a body (admit) and the same door's hooks (runOn); it is planned each time it
    // seeds a session, once a shared session, and its statements are counted as seeding (runFixture). The bodies plan over
    // a runtime whose
    // connection carries no data, so a body's plan carries no seed: until then every test planned the 575 KB seed again
    // (rendering and hashing its rows) and round-tripped it in its plan's JSON. Measured on the stress corpus, uncached
    // and with every session shared: DuckDB 399 s -> 37 s, H2 639 s -> 27 s, every verdict the same (a body's refusal
    // lists no 'declares-test-data' kind: its runtime declares none).
    private static void seedOn(com.legend.test.Audience door, TestRuntime rt, com.legend.exec.Sessions.Session conn,
            boolean sharedSession) {
        PureModelContext seed = rt.seedCtx();
        if (seed == null) {
            return;
        }
        runOn(door, admit(door, seed, fixtureBody(seed)), java.util.Objects.requireNonNull(rt.seedRuntimeFqn()), conn,
                sharedSession, null, true);
    }

    /** The fixture's program: a body that computes nothing, so its plan is the seeding runtime's load and no more. */
    private static ValueSpecification fixtureBody(PureModelContext seed) {
        return Compiler.resolveQuery(((LambdaFunction) Compiler.parseQuery("{|true}")).body(),
                new ImportScope(List.of()), seed);
    }

    /** A program, resolved over {@code ctx}, admitted at {@code door}: the one admit of a body and of a fixture. */
    private static com.legend.TypedQuery admit(com.legend.test.Audience door, PureModelContext ctx,
            ValueSpecification resolved) {
        return door.admitted(Compiler.queryResolved(ctx, resolved));
    }

    /** {@code admitted} run on {@code conn} at {@code door}: the one run of a body and of a fixture, the door's options
     *  and referee asked here alone. A fixture ({@code seeding}) runs by the test door's runFixture, its statements
     *  counted as seeding (the census's SEED), as the corpus runner's package setups are (the landing audit, 2026-12-08:
     *  through runProgram they were counted as a body's). */
    private static void runOn(com.legend.test.Audience door, com.legend.TypedQuery admitted, String runtimeFqn,
            com.legend.exec.Sessions.Session conn, boolean sharedSession,
            com.legend.result.@com.legend.base.Nullable Output answer, boolean seeding) {
        com.legend.testdoor.ExecuteOptions options = door.options(sharedSession);
        com.legend.testexec.EdgeRun referee = door.edgeRun();
        if (seeding) {
            TestExecution.runFixture(TestExecution.planBody(admitted, runtimeFqn, options), conn, referee, options);
        } else {
            TestExecution.runProgram(admitted, runtimeFqn, com.legend.exec.SessionSource.given(conn), null, referee,
                    options, answer);
        }
    }

    /** Whether {@code program} answers a Relation; a legacy TDS is none. */
    private static boolean answersRelation(com.legend.TypedQuery program) {
        return program.body().get(program.body().size() - 1).info().type()
                instanceof com.legend.compiler.element.type.Type.GenericType g
                && com.legend.compiler.element.type.PlatformTypes.RELATION_CARRIERS.contains(g.rawFqn());
    }

    /** The program {@code statements}, {@code admitted}, as legend-engine's runner plans it: one that answers a Relation
     *  has Pure's substring indexes, the flag written in it as its own code would; any other (a legacy TDS among them) has
     *  the database's ({@code TestExecutionContextHelper}). */
    private static com.legend.TypedQuery asRun(com.legend.test.Audience door, PureModelContext ctx,
            List<ValueSpecification> statements, com.legend.TypedQuery admitted) {
        if (!answersRelation(admitted)) {
            return admitted;
        }
        List<ValueSpecification> flagged = new ArrayList<>(statements);
        flagged.add(new AppliedFunction("meta::pure::executionPlan::featureFlag::withFeatureFlags",
                List.of(flagged.remove(flagged.size() - 1), ((LambdaFunction) Compiler.parseQuery(
                        "{|meta::pure::executionPlan::features::Feature.CORRECT_SQL_SUBSTRING_INDEXING}")).body().get(0))));
        return admit(door, ctx, Compiler.resolveQuery(flagged, new ImportScope(List.of()), ctx));
    }

    /** One test's computed answer, as its serialization format spells it,
     *  before any assertion judges it (rebuild D23: the rows a second engine
     *  is compared with). */
    public record Rows(String testable, String suiteId, String testId,
                       @com.legend.base.Nullable Object actual) {
    }

    /** Where every test's computed answer is offered before judging; null
     *  when nobody asked. */
    private final java.util.function.@com.legend.base.Nullable Consumer<Rows> rowsSink;

    public ServiceTestRunner(ModelContext ctx, PureTestRunner.Sessions opener, Sessions policy,
            ConnectionDefinition.DatabaseType sessionType) {
        this(ctx, opener, policy, sessionType, null);
    }

    public ServiceTestRunner(ModelContext ctx, PureTestRunner.Sessions opener, Sessions policy,
            ConnectionDefinition.DatabaseType sessionType,
            java.util.function.@com.legend.base.Nullable Consumer<Rows> rowsSink) {
        this.rowsSink = rowsSink;
        if (!(ctx instanceof PureModelContext pmc)) {
            throw new IllegalArgumentException("a service test runtime is an execution overlay"
                    + " on the compiled model; got " + ctx.getClass().getSimpleName());
        }
        this.ctx = pmc;
        this.opener = opener;
        this.policy = policy;
        this.sessionType = sessionType;
    }

    /** What a test's data gives: the stores' rows, and the one JSON document a class of the model store is read from, as
     *  the connection that reads it. */
    private static final class Given {
        private final List<Provision> tables = new ArrayList<>();
        /** None, or the one. */
        private final List<JsonModelConnection> document = new ArrayList<>();

        void read(JsonModelConnection given) {
            if (!document.isEmpty()) {
                throw new Refused("the test gives the model store several documents, and legend-engine reads one alone");
            }
            document.add(given);
        }

        boolean isEmpty() {
            return tables.isEmpty() && document.isEmpty();
        }
    }

    /** One provisioning unit: the store and the CSV data that seeds it. */
    private record Provision(List<String> stores, Protocol.PRelationalCsvData data) {
        ProvisionKey key() {
            List<CsvTableKey> tables = new java.util.ArrayList<>(data.tables().size());
            for (Protocol.PRelationalCsvTable t : data.tables()) {
                // every provisioned table has values (addProvision)
                tables.add(new CsvTableKey(t.schema(), t.table(), java.util.Objects.requireNonNull(t.values())));
            }
            return new ProvisionKey(stores, List.copyOf(tables));
        }
    }

    // ---- RUN -----------------------------------------------------------------

    /** Every atomic test of every suite of {@code testable}, a service, a mapping or a function, in declaration order.
     *  An element that carries no suite yields no result. Its names are read as full ones: a model that writes simple
     *  names under an import is resolved first ({@code NameResolver.resolve}). */
    public List<Result> run(PackageableElement testable) {
        List<Result> out = new ArrayList<>();
        if (testable instanceof ServiceDefinition svc && svc.testSuites() != null) {
            for (Protocol.PServiceTestSuite suite : svc.testSuites()) {
                for (Protocol.PServiceTestSuite.PSuiteTest test : suite.tests()) {
                    out.add(run(new Id(svc.qualifiedName(), suite.id(), test.id()), () -> tests(svc, suite, test)));
                }
            }
        } else if (testable instanceof LegacyMappingDefinition mapping) {
            for (Protocol.PMappingTestSuite suite : mapping.tests().suites()) {
                for (Protocol.PMappingTest test : suite.tests()) {
                    out.add(run(new Id(testable.qualifiedName(), suite.id(), test.id()),
                            () -> List.of(test(testable.qualifiedName(), suite, test))));
                }
            }
        } else if (testable instanceof FunctionDefinition function) {
            for (Protocol.PTestSuite suite : function.testSuites()) {
                String suiteId = suite.id() == null ? "default" : suite.id();
                for (Protocol.PFunctionTest test : suite.tests()) {
                    out.add(run(new Id(function.qualifiedName(), suiteId, test.id()),
                            () -> List.of(test(function, suite, test))));
                }
            }
        }
        return out;
    }

    /** The test's one result: {@code tests}, a run each, the first that does not pass its outcome. */
    private Result run(Id id, Supplier<List<Test>> tests) {
        long t0 = System.nanoTime();
        Result r;
        try {
            r = null;
            for (Test test : tests.get()) {
                r = runOne(id, test);
                if (!r.pass()) {
                    r = test.key() == null ? r : new Result(r.testable(), r.suiteId(), r.testId(), r.status(),
                            "key '" + test.key() + "': " + r.reason(), r.millis(), r.feature());
                    break;
                }
            }
            java.util.Objects.requireNonNull(r, "a test runs at least once");
        } catch (Skip s) {
            r = id.result(Status.SKIPPED, String.valueOf(s.getMessage()));
        } catch (Refused refused) {
            r = id.result(Status.FAIL, "refused by name: " + refused.getMessage());
        } catch (RuntimeException e) {
            r = id.raised("harness: " + e.getClass().getSimpleName(), e);
        }
        return new Result(r.testable(), r.suiteId(), r.testId(), r.status(), r.reason(),
                (System.nanoTime() - t0) / 1_000_000L, r.feature());
    }

    /** Which test it is. */
    private record Id(String testable, String suiteId, String testId) {
        Result result(Status status, String reason) {
            return new Result(testable, suiteId, testId, status, reason, 0, null);
        }

        /** The test failed in {@code phase} by {@code raised}. */
        Result raised(String phase, RuntimeException raised) {
            return new Result(testable, suiteId, testId, Status.FAIL,
                    phase + ": " + PureTestRunner.whole(PureMessages.compile(raised)), 0,
                    com.legend.error.NotImplementedException.featureOf(raised));
        }

        Result fail(String reason) {
            return result(Status.FAIL, reason);
        }
    }

    /** One test, ready to run: the runtime its data is on, the program it runs, the format its answer is written in and
     *  what it expects of it; {@code key}, which of the service's executions it runs, where they have keys. */
    private record Test(TestRuntime rt, List<ValueSpecification> statements, @com.legend.base.Nullable String format,
            List<Protocol.PTestAssertion> assertions, boolean readsStore, @com.legend.base.Nullable String key) {
        Test(TestRuntime rt, List<ValueSpecification> statements, @com.legend.base.Nullable String format,
                List<Protocol.PTestAssertion> assertions) {
            this(rt, statements, format, assertions, true, null);
        }
    }

    /** A service's test, a run for each execution it is of: the service's body, the parameters let-bound variables ahead
     *  of it, over the execution's mapping and runtime. */
    private List<Test> tests(ServiceDefinition svc, Protocol.PServiceTestSuite suite,
            Protocol.PServiceTestSuite.PSuiteTest test) {
        if (svc.multiExecution() == null ? svc.runtimeRef() == null : svc.multiExecution().executions() == null) {
            return List.of(overItsOwnRuntime(svc, suite, test));
        }
        List<Test> out = new ArrayList<>();
        for (Execution e : executions(svc, test)) {
            RuntimeDefinition named = ctx.findRuntime(e.runtime()).orElseThrow(
                    () -> new Skip("runtime '" + e.runtime() + "' is not in the model"));
            // the query is over the mapping the service names, whichever others its runtime lists
            RuntimeDefinition runtime = e.mapping() == null ? named
                    : new RuntimeDefinition(named.qualifiedName(), List.of(e.mapping()), named.connectionBindings(),
                            named.jsonConnections(), named.inlineConnections(), named.connectionIds());
            out.add(new Test(testRuntime(runtime, provisions(suite, runtime)), bound(svc.functionBody(), test),
                    test.serializationFormat(), test.assertions(), true, e.key()));
        }
        return out;
    }

    /** A test of a service that leaves its runtime to its query ({@code ->from(mapping, runtime)}, or an execution
     *  environment's by key): the suite's data in place of that runtime's connections. */
    private Test overItsOwnRuntime(ServiceDefinition svc, Protocol.PServiceTestSuite suite,
            Protocol.PServiceTestSuite.PSuiteTest test) {
        List<ValueSpecification> statements = bound(svc.functionBody(), test);
        String named = runtimeNamed(statements);
        if (named == null) {
            throw new Skip("service names no runtime");
        }
        RuntimeDefinition runtime = ctx.findRuntime(named).orElseThrow(
                () -> new Skip("runtime '" + named + "' is not in the model"));
        return new Test(dataInPlace(runtime, provisions(suite, runtime), "service"), statements,
                test.serializationFormat(), test.assertions(), true, null);
    }

    /** One of a service's executions: its key, where the service has several, its mapping and its runtime. */
    private record Execution(@com.legend.base.Nullable String key, @com.legend.base.Nullable String mapping,
            String runtime) {
    }

    /** The executions {@code test} is of: a single service's one; of several by key, those whose keys the test names, and
     *  every one where it names none (legend-engine's {@code MultiExecutionParametersTestSuiteSession}). */
    private static List<Execution> executions(ServiceDefinition svc, Protocol.PServiceTestSuite.PSuiteTest test) {
        ServiceDefinition.MultiExecution multi = svc.multiExecution();
        if (multi == null) {
            return List.of(new Execution(null, svc.mappingRef(),
                    java.util.Objects.requireNonNull(svc.runtimeRef())));
        }
        List<ServiceDefinition.KeyedExecution> keyed = java.util.Objects.requireNonNull(multi.executions());
        List<Execution> out = new ArrayList<>();
        for (ServiceDefinition.KeyedExecution e : keyed) {
            if (test.keys().isEmpty() || test.keys().contains(e.keyValue())) {
                if (e.runtime() == null) {
                    throw new Skip("the service's execution '" + e.keyValue() + "' names no runtime");
                }
                out.add(new Execution(e.keyValue(), e.mapping(), e.runtime()));
            }
        }
        if (out.isEmpty()) {
            throw new Refused("the test's keys " + test.keys() + " name none of the service's executions");
        }
        return out;
    }

    /** A mapping's test: the suite's query over the mapping and the stores the test gives data, answered {@code RAW}
     *  (legend-engine's {@code MappingTestRunner}). */
    private Test test(String mapping, Protocol.PMappingTestSuite suite, Protocol.PMappingTest test) {
        Given provisions = new Given();
        Set<String> given = new HashSet<>();
        for (Protocol.PStoreTestData d : test.storeTestData()) {
            Protocol.PEmbeddedDataValue data = d.data();
            if (data != null) {
                once(given, d.store().path());
                addProvision(provisions, List.of(d.store().path()), data);
            }
        }
        if (provisions.isEmpty()) {
            throw new Refused("the test gives no store any data");
        }
        RuntimeDefinition runtime = new RuntimeDefinition(mapping, List.of(mapping), Map.of(), List.of(), List.of(),
                Map.of());
        return new Test(testRuntime(runtime, provisions), statements(suite.func(), Map.of()), "RAW",
                test.assertions());
    }

    /** Refuses the data of a store {@code given} some already: legend-engine makes a connection of each, and a store has
     *  one. */
    private static void once(Set<String> given, String store) {
        if (!given.add(store)) {
            throw new Refused("the test gives the store " + store + " data twice");
        }
    }

    /** A function's test: the function's body, the test's values bound, answered {@code RAW}, the suite's data in place
     *  of the connections of the one runtime the function names (legend-engine's {@code FunctionTestRunner}). */
    private Test test(FunctionDefinition function, Protocol.PTestSuite suite, Protocol.PFunctionTest test) {
        Map<String, ValueSpecification> values = new LinkedHashMap<>();
        for (Protocol.PTestParam p : test.parameters()) {
            values.put(java.util.Objects.requireNonNull(p.name()), p.value());   // the model's checks refuse one unnamed
        }
        List<ValueSpecification> statements = statements(com.legend.edge.ExecuteInputs.lambda(function), values);
        String named = runtimeNamed(statements);
        Protocol.PTestAssertion assertion = java.util.Objects.requireNonNull(test.assertion());   // and a test with none
        return new Test(functionRuntime(function.qualifiedName(), named, suite), statements, "RAW", List.of(assertion),
                named != null, null);
    }

    /** The one runtime {@code statements} name themselves, or null. */
    private @com.legend.base.Nullable String runtimeNamed(List<ValueSpecification> statements) {
        return admit(DOOR, ctx, Compiler.resolveQuery(statements, new ImportScope(List.of()), ctx)).runtime(null);
    }

    /** The runtime a function's tests run on: the one it names, {@code named}, with the suite's data; where it names
     *  none, one that binds no store, the data given to nothing, as legend-engine gives it. */
    private TestRuntime functionRuntime(String function, @com.legend.base.Nullable String named,
            Protocol.PTestSuite suite) {
        if (named == null) {
            return storeless(function);
        }
        RuntimeDefinition runtime = ctx.findRuntime(named).orElseThrow(
                () -> new Skip("runtime '" + named + "' is not in the model"));
        Given provisions = new Given();
        Set<String> given = new HashSet<>();
        for (Protocol.PTestData d : suite.testData()) {
            once(given, d.storePath());
            if (!runtime.connectionBindings().containsKey(d.storePath())
                    && !(MODEL_STORE.equals(d.storePath()) && !runtime.jsonConnections().isEmpty())) {
                throw new Refused("the suite gives data to " + d.storePath() + ", which the function's runtime " + named
                        + " does not bind");
            }
            addProvision(provisions, List.of(d.storePath()), d.data());
        }
        return dataInPlace(runtime, provisions, "function");
    }

    /** {@code runtime}, the one a {@code testable}'s own query names, with {@code given} in place of its data. */
    private TestRuntime dataInPlace(RuntimeDefinition runtime, Given given, String testable) {
        if (!given.document.isEmpty()) {
            // the query's own from() names the runtime whose documents its classes are read from
            throw new Refused("the suite gives the model store a document, and the " + testable + " reads its runtime "
                    + runtime.qualifiedName() + "'s own");
        }
        if (!given.isEmpty() && declaresData(runtime)) {
            throw new Refused("the suite gives data, and a connection of the " + testable + "'s runtime "
                    + runtime.qualifiedName() + " declares test data of its own, which would be loaded beside it");
        }
        return testRuntime(runtime, given);
    }

    private boolean declaresData(RuntimeDefinition runtime) {
        return runtime.connectionBindings().values().stream().flatMap(List::stream)
                .flatMap(c -> ctx.findConnection(c).stream()).map(c -> c.specification().testData())
                .anyMatch(d -> d != null && (d.csv() != null || d.sqls() != null && !d.sqls().isEmpty()));
    }

    private TestRuntime storeless(String function) {
        return runtimes.computeIfAbsent(new RuntimeKey(function, List.of(), List.of(), List.of()), key -> {
            String name = function + "$test$" + runtimes.size();
            String conn = name + "$conn";
            return new TestRuntime(ctx.withExecutionOverlay(
                    new RuntimeDefinition(name, List.of(), Map.of(name, List.of(conn)), List.of(), List.of(), Map.of()),
                    new ConnectionDefinition(conn, name, sessionType, ConnectionSpecification.carryingTestData(null),
                            new AuthenticationSpec.TestAuth())), name, List.of());
        });
    }

    /** The service's body with the test's values bound, as the edge binds an execute's: each parameter the query
     *  declares a let of its value, ahead of the body's statements. */
    public static List<ValueSpecification> bound(ValueSpecification query,
            Protocol.PServiceTestSuite.PSuiteTest test) {
        Map<String, ValueSpecification> values = new LinkedHashMap<>();
        if (test.parameters() != null) {
            for (Protocol.PServiceTestSuite.PSuiteParam p : test.parameters()) {
                values.put(p.name(), p.value());
            }
        }
        return statements(query, values);
    }

    /** {@code let name = {name: Type[m]|$name}->eval(value);}: a test's value is of its parameter's declared type and
     *  multiplicity, as legend-engine checks it; they choose the overloads the body calls, never the value's own. */
    private static ValueSpecification let(Variable parameter, ValueSpecification value) {
        ValueSpecification typed = parameter.type() == null || parameter.multiplicity() == null ? value
                : new AppliedFunction("eval", List.of(new LambdaFunction(List.of(parameter),
                        List.of(new Variable(parameter.name()))), value));
        return new AppliedFunction("letFunction", List.of(new CString(parameter.name()), typed));
    }

    private static List<ValueSpecification> statements(ValueSpecification query,
            Map<String, ValueSpecification> values) {
        if (!(query instanceof LambdaFunction lambda)) {
            return List.of(query);
        }
        Map<String, Supplier<ValueSpecification>> lets = new LinkedHashMap<>();
        for (Variable parameter : lambda.parameters()) {
            ValueSpecification value = values.get(parameter.name());
            if (value != null) {
                lets.put(parameter.name(), () -> let(parameter, value));
            }
        }
        return com.legend.edge.ExecuteInputs.boundParameters(lambda, lets).body();
    }

    /** The TEST PLAN {@code svc}'s test {@code testId} of suite {@code suiteId} runs, as JSON, planned and never run
     *  (the data-in-the-plan design's M4 guard, 2026-11-09: a suite's data reaches the plan only as a load): the body
     *  admitted and planned as the run admits and plans it, at legend-engine's door for a project's tests
     *  ({@link EngineProjectAudience}, its options and its admit). */
    public String planJson(ServiceDefinition svc, String suiteId, String testId) {
        return planJson(svc, suiteId, testId, DOOR.options(true));
    }

    /** {@link #planJson(ServiceDefinition, String, String)} planned under {@code options} (a recording edge's, for one),
     *  the body admitted as the run admits it, legend-engine's ({@link EngineProjectAudience#admitted}). Build 4 of the
     *  one-edition program, 2026-12-04 (its audit's fix 5): until then the body was typed in lite's edition and planned
     *  under the caller's options, which a door's planning check refused for an edge's style until build 4 deleted it. */
    public String planJson(ServiceDefinition svc, String suiteId, String testId, com.legend.testdoor.ExecuteOptions options) {
        return java.util.Objects.requireNonNull(planned(svc, suiteId, testId, options, false));
    }

    /** The FIXTURE's plan the suite of {@code svc}'s test {@code testId} runs on, as JSON, planned under {@code options}
     *  and never run (the M4 guard's other half, 2026-12-08: a suite's data reaches the fixture's plan only as a load,
     *  and a body's plan not at all); null when the suite provisions no data. */
    public @com.legend.base.Nullable String fixtureJson(ServiceDefinition svc, String suiteId,
            String testId, com.legend.testdoor.ExecuteOptions options) {
        return planned(svc, suiteId, testId, options, true);
    }

    private @com.legend.base.Nullable String planned(ServiceDefinition svc, String suiteId, String testId,
            com.legend.testdoor.ExecuteOptions options, boolean fixture) {
        for (Protocol.PServiceTestSuite suite : java.util.Objects.requireNonNull(svc.testSuites())) {
            for (Protocol.PServiceTestSuite.PSuiteTest test : suite.tests()) {
                if (suite.id().equals(suiteId) && test.id().equals(testId)) {
                    List<Test> runs = tests(svc, suite, test);
                    if (runs.size() != 1) {
                        throw new IllegalArgumentException("test " + suiteId + "." + testId + " in "
                                + svc.qualifiedName() + " runs over several executions: it has no one plan");
                    }
                    Test p = runs.get(0);
                    PureModelContext ctx = fixture ? p.rt().seedCtx() : p.rt().ctx();
                    String runtimeFqn = fixture ? p.rt().seedRuntimeFqn() : p.rt().runtimeFqn();
                    if (ctx == null || runtimeFqn == null) {
                        return null;
                    }
                    ValueSpecification resolved = fixture ? fixtureBody(ctx)
                            : Compiler.resolveQuery(p.statements(), new ImportScope(List.of()), ctx);
                    com.legend.test.Audience door = DOOR;
                    com.legend.TypedQuery admitted = admit(door, ctx, resolved);
                    return com.legend.testexecutionplan.TestPlanJson.write(TestExecution.planBody(
                            fixture ? admitted : asRun(door, ctx, p.statements(), admitted), runtimeFqn, options));
                }
            }
        }
        throw new IllegalArgumentException("no test " + suiteId + "." + testId + " in " + svc.qualifiedName());
    }

    private Result runOne(Id id, Test test) {
        TestRuntime rt = test.rt();
        ValueSpecification resolved;
        try {
            resolved = Compiler.resolveQuery(test.statements(), new ImportScope(List.of()), rt.ctx());
        } catch (RuntimeException e) {
            return id.raised("resolve", e);
        }
        // a legend-engine project's code means what legend-engine says (defect F09 of the one-edition program's census,
        // fixed in its L4, 2026-12-03; meaning follows the code, the plan of record's item 22 (5)): the service's query
        // typed in legend-engine's edition and run at legend-engine's door for a project's tests, its options and its
        // hook one choice ({@link EngineProjectAudience}; census C1, 2026-11-17: one choice per run). Until then the
        // product's style and lite's edition. Admitted before its session is chosen, so its effects are read in its
        // code's edition (B1a of the one-edition program, 2026-12-06: until then with no edition's reading); a failure
        // to type it is worded as the run's, as before (B1a's audit, N6)
        com.legend.test.Audience door = DOOR;
        boolean privateSession = false;
        com.legend.exec.Sessions.Session conn = null;
        try {
            java.io.StringWriter out = new java.io.StringWriter();
            // legend-engine reads a Relation assertion's answer raw, whatever format the test names
            boolean raw = test.assertions().stream().allMatch(a -> a.expected() instanceof Protocol.PRelationElement);
            ServiceAnswer answer = new ServiceAnswer(out, raw ? "RAW" : test.format());
            com.legend.compiler.element.type.ExprType type;
            boolean relation;
            try {
                com.legend.TypedQuery admitted = asRun(door, rt.ctx(), test.statements(),
                        admit(door, rt.ctx(), resolved));
                type = admitted.resultType();
                relation = answersRelation(admitted);
                privateSession = policy == Sessions.FRESH_PER_TEST
                        || com.legend.testdoor.TestExecution.statementEffects(admitted);
                conn = privateSession ? opener.open() : shared(door, rt);
                if (privateSession) {
                    seedOn(door, rt, conn, false);
                }
                // the one entry for a program (track C, 2026-10-29): the test's body typed once, run on the
                // session; its last statement's answer streams through the boundary's writer for the test's format
                // (the doors, 2026-10-29) -- what the service would serve, read back below as the tree the
                // assertions compare
                runOn(door, admitted, rt.runtimeFqn(), conn, !privateSession,
                        new com.legend.result.Output.Rows(answer), false);
            } catch (Skip s) {
                throw s;
            } catch (RuntimeException e) {
                if (System.getenv("LEGEND_LITE_STACKS") != null) {
                    e.printStackTrace();   // the same diagnostic switch the resolver walls honor
                }
                return id.raised("execute", e);
            }
            if (out.getBuffer().length() == 0) {
                return id.fail("execute: the platform produced no result");
            }
            String text = out.toString();
            Object actual = com.legend.sql.Json.parse(text);
            if (rowsSink != null) {
                rowsSink.accept(new Rows(id.testable(), id.suiteId(), id.testId(), actual));
            }
            for (Protocol.PTestAssertion a : test.assertions()) {
                if (test.readsStore() && isValue(type.type()) && a.expected() instanceof Protocol.PRelationElement) {
                    // legend-engine fails one on a graph fetch, its objects the same or not
                    return id.fail(a.id() + ": the answer is no table");
                }
                String diff = !test.readsStore() && isValue(type.type())
                        ? judge(a, text, actual, type.type(), type.multiplicity().isMany())
                        : judge(a, text, actual, null, relation ? answer.types : null);
                if (diff != null) {
                    return id.fail(a.id() + ": " + diff);
                }
            }
            return id.result(Status.PASS, test.assertions().size() + " assertion(s)");
        } finally {
            if (privateSession && conn != null) {
                conn.close();
            }
        }
    }

    // ---- PROVISIONING → THE TEST RUNTIME -----------------------------------------

    /** The store of a runtime's model connections, by the name a model writes it. */
    private static final String MODEL_STORE = "ModelStore";

    private Given provisions(Protocol.PServiceTestSuite suite, RuntimeDefinition runtime) {
        Given out = new Given();
        Protocol.PServiceTestSuite.PSuiteData data = suite.testData();
        if (data == null) {
            return out;
        }
        if (!data.connectionsTestData().isEmpty()) {
            Map<String, List<String>> connections = connections(runtime);
            Set<String> given = new HashSet<>();
            for (Protocol.PServiceTestSuite.PSuiteConnData cd : data.connectionsTestData()) {
                // data for a connection the runtime does not have is another execution's
                List<String> stores = connections.get(cd.id());
                if (stores != null) {
                    given.add(cd.id());
                    if (stores.contains(MODEL_STORE)) {
                        out.read(document(cd, connections, runtime));
                    } else {
                        addProvision(out, stores, cd.data());
                    }
                }
            }
            connections.forEach((id, stores) -> {
                if (!given.contains(id) && stores.stream().anyMatch(store -> ctx.findDatabase(store).isPresent())) {
                    throw new Refused("the suite gives data, and none to the connection '" + id + "' of runtime '"
                            + runtime.qualifiedName() + "'");
                }
            });
            if (out.document.isEmpty()
                    && modelConnections(connections) > ctx.modelChains(runtime.qualifiedName()).size()) {
                throw new Refused("the suite gives data, and none to the JSON or XML connection of runtime '"
                        + runtime.qualifiedName() + "'");
            }
        }
        if (data.serviceTestData() != null) {
            boolean byConnection = !out.document.isEmpty();
            for (Protocol.PServiceTestSuite.PResolverData rd : data.serviceTestData()) {
                if (rd.data() != null) {
                    addProvision(out, List.of(rd.elementPath()), rd.data());
                } else {
                    // referenceDataResolver: the element's own resolvers name the stores
                    DataDefinition dd = ctx.findData(rd.elementPath()).orElseThrow(
                            () -> new Skip("data element '" + rd.elementPath()
                                    + "' is not in the model"));
                    addResolvers(out, dd);
                }
            }
            if (!byConnection && !out.document.isEmpty()) {
                throw new Refused("the suite gives the model store data by the store, not by the connection of runtime '"
                        + runtime.qualifiedName() + "' that reads it");
            }
        }
        return out;
    }

    /** {@code runtime}'s connections, each the stores read through it, by what a suite's data names it: the id the
     *  runtime gives it, or its own name where the runtime lists its stores under it ({@code connectionStores}), which
     *  gives it none. */
    private static Map<String, List<String>> connections(RuntimeDefinition runtime) {
        Map<String, List<String>> out = new LinkedHashMap<>();
        runtime.connectionIds().forEach((id, store) -> out.put(id, List.of(store)));
        runtime.connectionBindings().forEach((store, names) -> {
            if (!runtime.connectionIds().containsValue(store)) {
                names.forEach(name -> out.computeIfAbsent(name, n -> new ArrayList<>()).add(store));
            }
        });
        return out;
    }

    private void addResolvers(Given out, DataDefinition dd) {
        if (dd.body().resolvers().isEmpty()) {
            throw new Skip("data element '" + dd.qualifiedName()
                    + "' names no store to provision (no resolvers)");
        }
        for (Protocol.PDataResolver r : dd.body().resolvers()) {
            if (r.data() == null) {
                DataDefinition inner = ctx.findData(r.elementPointer().path()).orElseThrow(
                        () -> new Skip("data element '" + r.elementPointer().path()
                                + "' is not in the model"));
                addResolvers(out, inner);
            } else {
                addProvision(out, List.of(r.elementPointer().path()), r.data());
            }
        }
    }

    /** Resolves references down to a concrete value and records it. */
    private void addProvision(Given out, List<String> stores, Protocol.PEmbeddedDataValue v) {
        Protocol.PEmbeddedDataValue value = v;
        while (value instanceof Protocol.PDataReference ref) {
            String path = ref.dataElement().path();
            DataDefinition dd = ctx.findData(path).orElseThrow(
                    () -> new Skip("data element '" + path + "' is not in the model"));
            if (dd.body().value() == null) {
                // a resolver-form element: its own store keys apply
                addResolvers(out, dd);
                return;
            }
            value = dd.body().value();
        }
        // every kind a suite's data may be, classified (B2e, 2026-11-11, census M17: until then a kind but relational CSV
        // was a skip): a store's relational rows and the model store's documents are provisioned; the rest is a feature
        // not implemented yet, by name
        String feature = "a service test's data for the store " + String.join(", ", stores);
        if (stores.contains(MODEL_STORE) && value instanceof Protocol.PModelStoreData models) {
            for (Protocol.PModelData m : models.modelData()) {
                if (!(m instanceof Protocol.PModelEmbeddedData e)) {
                    throw new com.legend.error.NotImplementedException(notImplemented(models, feature));
                }
                out.read(read(m.model(), document(e.data(), feature), feature));
            }
            return;
        }
        Protocol.PRelationalCsvData csv = switch (value) {
            case Protocol.PRelationalCsvData r -> r;
            case Protocol.PDataReference r -> throw new IllegalStateException("a reference resolved above: " + r);
            case Protocol.PModelStoreData m -> throw new com.legend.error.NotImplementedException(
                    notImplemented(m, feature));
            case Protocol.PExternalFormatData e -> throw new com.legend.error.NotImplementedException(
                    notImplemented(e, feature));
            case Protocol.PServiceStoreData st -> throw new com.legend.error.NotImplementedException(
                    notImplemented(st, feature));
            case Protocol.PRelationData r -> csv(r);
        };
        for (Protocol.PRelationalCsvTable t : csv.tables()) {
            if (t.values() == null) {
                // JSON may leave a table's values out; with no header line there are no columns to seed
                throw new Skip("CSV table " + t.schema() + "." + t.table() + " has no values to seed");
            }
        }
        out.tables.add(new Provision(stores, csv));
    }

    /** Data given as relations' rows, as the CSV tables they are: each relation's path a schema and a table, its columns
     *  the header (legend-engine's {@code RelationalConnectionFactory}). */
    private static Protocol.PRelationalCsvData csv(Protocol.PRelationData data) {
        return new Protocol.PRelationalCsvData(data.relationElements().stream().map(e -> {
            if (e.paths().size() < 2) {
                throw new Refused("the test data's relation " + String.join(".", e.paths()) + " is no schema and table");
            }
            List<String> lines = new ArrayList<>(List.of(String.join(",", e.columns())));
            for (List<String> row : e.rows()) {
                if (row.size() == 1 && row.get(0).isEmpty()) {
                    continue;   // a blank line, which is no row, here as in a table's CSV
                }
                if (row.size() < e.columns().size()) {
                    throw new Refused("the test data's relation " + String.join(".", e.paths()) + " has a row of "
                            + row.size() + " cells under " + e.columns().size() + " columns");
                }
                lines.add(String.join(",", row));
            }
            return new Protocol.PRelationalCsvTable(e.paths().get(0), e.paths().get(1), String.join("\n", lines), null);
        }).toList(), data.sourceInformation());
    }

    private static long modelConnections(Map<String, List<String>> connections) {
        return connections.values().stream().filter(stores -> stores.contains(MODEL_STORE)).count();
    }

    /** The document {@code given} is, for the class {@code runtime}'s JSON connection reads: the one connection of the
     *  model store the runtime has, since an id does not tell which of several it is. */
    private JsonModelConnection document(Protocol.PServiceTestSuite.PSuiteConnData given,
            Map<String, List<String>> connections, RuntimeDefinition runtime) {
        List<JsonModelConnection> bound = ctx.jsonConnections(runtime.qualifiedName());
        if (bound.size() != 1 || modelConnections(connections) != 1) {
            throw new Refused("the suite's document is for a runtime of one JSON connection and no other of the model"
                    + " store, which " + runtime.qualifiedName() + " is not");
        }
        String feature = "a service test's data for the store " + MODEL_STORE;
        return read(bound.get(0).className(), document(given.data(), feature), feature);
    }

    /** {@code value}, or the data element it refers to, as the one document it is. */
    private Protocol.PExternalFormatData document(Protocol.PEmbeddedDataValue value, String feature) {
        Protocol.PEmbeddedDataValue v = value;
        while (v instanceof Protocol.PDataReference ref) {
            String path = ref.dataElement().path();
            v = ctx.findData(path).map(d -> d.body().value()).orElseThrow(
                    () -> new Skip("data element '" + path + "' is not in the model, or gives no data of its own"));
        }
        if (!(v instanceof Protocol.PExternalFormatData document)) {
            throw new com.legend.error.NotImplementedException(notImplemented(v, feature));
        }
        return document;
    }

    /** The connection that reads {@code document}'s objects of {@code classFqn}. */
    private static JsonModelConnection read(String classFqn, Protocol.PExternalFormatData document, String feature) {
        if (!"application/json".equals(document.contentType())) {
            throw new com.legend.error.NotImplementedException(notImplemented(document, feature));
        }
        return new JsonModelConnection(classFqn, "data:application/json," + document.data());
    }

    /** Refuses {@code table}, given data as {@code store}'s, where another of {@code stores} declares one of its name:
     *  legend-engine gives each store a database of its own, and here one database holds them all, where a schema's
     *  {@code PERSON} and another's {@code Person} may be one table (names have no case there, and the default schema
     *  has a name of its own). Two tables of different names never are. Stores of one connection share its database in
     *  both, and declare one table alike. */
    private void apart(List<String> stores, List<String> own, String table) {
        Set<List<DatabaseDefinition.ColumnDefinition>> first = Set.of();
        for (String store : own) {
            Set<List<DatabaseDefinition.ColumnDefinition>> here = declared(store, table, new HashSet<>());
            if (!first.isEmpty() && !here.isEmpty() && !first.equals(here)) {
                throw new Refused("the test data of " + String.join(", ", own) + " holds the table " + table
                        + ", which they declare with different columns");
            }
            first = first.isEmpty() ? here : first;
        }
        for (String other : stores) {
            if (!own.contains(other) && !declared(other, table, new HashSet<>()).isEmpty()) {
                throw new Refused("the test data of " + String.join(", ", own) + " holds the table " + table + ", and "
                        + other + " declares one of that name: the test runtime keeps both stores in one database");
            }
        }
    }

    /** The columns of each table of the name {@code table}, in any schema and case, that {@code store} or one it includes
     *  declares. */
    private Set<List<DatabaseDefinition.ColumnDefinition>> declared(String store, String table, Set<String> seen) {
        Set<List<DatabaseDefinition.ColumnDefinition>> out = new HashSet<>();
        DatabaseDefinition db = seen.add(store) ? ctx.findDatabase(store).orElse(null) : null;
        if (db != null) {
            Stream.concat(db.tables().stream(), db.schemas().stream().flatMap(s -> s.tables().stream()))
                    .filter(t -> t.name().equalsIgnoreCase(table)).forEach(t -> out.add(t.columns()));
            db.includes().forEach(i -> out.addAll(declared(i, table, seen)));
        }
        return out;
    }

    /** The suite's TEST RUNTIME: the service runtime's mappings, its
     *  provisioned stores bound to one connection that carries no data (the
     *  bodies'), and its seeding twin, bound to one carrying the CSV as
     *  declared test data (the {@code LocalH2 { testDataSetupCSV }} shape;
     *  the fixture's). One per distinct provisioning; overlays are
     *  allocation-cheap views of the compiled model. */
    private TestRuntime testRuntime(RuntimeDefinition runtime, Given given) {
        List<Provision> provisions = given.tables;
        List<JsonModelConnection> documents = given.document.isEmpty() ? runtime.jsonConnections()
                : List.copyOf(given.document);
        RuntimeKey key = new RuntimeKey(runtime.qualifiedName(), runtime.mappings(), documents,
                provisions.stream().map(Provision::key).toList());
        TestRuntime cached = runtimes.get(key);
        if (cached != null) {
            return cached;
        }
        if (given.isEmpty()) {
            TestRuntime plain = ctx.findRuntime(runtime.qualifiedName())
                    .filter(r -> r.mappings().equals(runtime.mappings())).isPresent()
                    ? new TestRuntime(ctx, runtime.qualifiedName(), List.of()) : overMapping(runtime);
            runtimes.put(key, plain);
            return plain;
        }
        List<String> stores = provisions.stream().flatMap(p -> p.stores().stream()).distinct().toList();
        for (String store : stores) {
            if (ctx.findDatabase(store).isEmpty()) {
                throw new Skip("store '" + store + "' is not a database in the model");
            }
        }
        Set<String> filled = new HashSet<>();
        for (Provision p : provisions) {
            for (Protocol.PRelationalCsvTable t : p.data().tables()) {
                if (!filled.add((t.schema() + "." + t.table()).toLowerCase(java.util.Locale.ROOT))) {
                    throw new Refused("the test gives the table " + t.schema() + "." + t.table() + " rows twice");
                }
                apart(stores, p.stores(), t.table());
            }
        }
        StringBuilder csv = new StringBuilder();
        for (Provision p : provisions) {
            for (Protocol.PRelationalCsvTable t : p.data().tables()) {
                if (csv.length() > 0) {
                    csv.append("\n-\n");
                }
                csv.append(t.schema()).append('\n').append(t.table()).append('\n')
                        .append(java.util.Objects.requireNonNull(t.values()));
            }
        }
        // the '$' sigil: a name no user can write, so the overlay shadows
        // nothing; the ordinal is unique within this runner (a hash of the
        // key was not: colliding keys shared a name and, under SHARED, a
        // session)
        String rtName = runtime.qualifiedName() + "$test$" + runtimes.size();
        String connName = rtName + "$conn";
        Map<String, String> ids = new LinkedHashMap<>();
        runtime.connectionIds().forEach((id, s) -> ids.put(id, s));
        // legend-engine's test runtime keeps every store's connections (TestRuntimeBuilder); here, beside the
        // provisioned database, the model store's: a ModelChainConnection is the layer the mappings' sources are read
        // through. Another database's stays out: nothing provisions it
        Map<String, List<String>> kept = new LinkedHashMap<>();
        runtime.connectionBindings().forEach((s, connections) -> {
            if (ctx.findDatabase(s).isEmpty()) {
                kept.put(s, connections);
            }
        });
        Map<String, List<String>> bodies = new LinkedHashMap<>(kept);
        stores.forEach(store -> bodies.put(store, List.of(connName)));
        if (stores.isEmpty()) {
            // documents alone are read on the session all the same: a store of no table stands for it
            bodies.put(rtName, List.of(connName));
        }
        String of = stores.isEmpty() ? rtName : stores.get(0);
        RuntimeDefinition rt = new RuntimeDefinition(rtName, runtime.mappings(), bodies, documents, List.of(), ids);
        // the bodies' runtime: the same stores on a connection that carries no data; the fixture's (its seeding
        // runtime): the data, as the connection's declared test data (the fixture section above)
        ConnectionDefinition bare = new ConnectionDefinition(connName, of, sessionType,
                ConnectionSpecification.carryingTestData(null), new AuthenticationSpec.TestAuth());
        if (stores.isEmpty()) {
            TestRuntime unseeded = new TestRuntime(ctx.withExecutionOverlay(rt, bare), rtName, List.of());
            runtimes.put(key, unseeded);
            return unseeded;
        }
        String seedName = rtName + "$seed";
        Map<String, List<String>> seeds = new LinkedHashMap<>(kept);
        stores.forEach(store -> seeds.put(store, List.of(connName + "$seed")));
        RuntimeDefinition seedRt = new RuntimeDefinition(seedName, runtime.mappings(), seeds, List.of(), List.of(), ids);
        ConnectionDefinition seedConn = new ConnectionDefinition(connName + "$seed", of, sessionType,
                ConnectionSpecification.carryingTestData(csv.toString()), new AuthenticationSpec.TestAuth());
        TestRuntime built = new TestRuntime(ctx.withExecutionOverlay(rt, bare), rtName, key.provisions(),
                ctx.withExecutionOverlay(seedRt, seedConn), seedName);
        runtimes.put(key, built);
        return built;
    }

    /** {@code runtime}, a runtime of the model over a mapping of its execution's, on its own connections. */
    private TestRuntime overMapping(RuntimeDefinition runtime) {
        String name = runtime.qualifiedName() + "$test$" + runtimes.size();
        return new TestRuntime(ctx.withExecutionOverlay(
                new RuntimeDefinition(name, runtime.mappings(), runtime.connectionBindings(), runtime.jsonConnections(),
                        runtime.inlineConnections(), runtime.connectionIds()),
                new ConnectionDefinition(name + "$conn", name, sessionType, ConnectionSpecification.carryingTestData(null),
                        new AuthenticationSpec.TestAuth())), name, List.of());
    }

    private com.legend.exec.Sessions.Session shared(com.legend.test.Audience door, TestRuntime rt) {
        com.legend.exec.Sessions.Session conn = shared.get(rt.data());
        if (conn == null) {
            // held only once seeded: a fixture that fails (test data the CSV reader refuses) closes its session, and
            // the next test opens and seeds again, reporting the same failure -- never a held session left unseeded
            // (the spike's first measurement: 13 tests then failed later, on the empty session, for another reason)
            // (A close that fails after a failed seeding replaces the seeding's error: the landing audit's nit, left as
            // is, 2026-12-08 -- keeping it needs a broad catch or a mutable field, and both guards are shrink-only.)
            conn = opener.open();
            boolean seeded = false;
            try {
                seedOn(door, rt, conn, true);
                seeded = true;
            } finally {
                if (!seeded) {
                    conn.close();
                }
            }
            shared.put(rt.data(), conn);
        }
        return conn;
    }

    // ---- SERIALIZE + JUDGE ----------------------------------------------------

    /** The writer the test's serialization format names, for the answer's shape (the doors, 2026-10-29: the body's
     *  last statement streams through the boundary's writers as the service's answer would; until then this runner
     *  assembled the tree in Java from a materialized side -- its own cell rules until track Z, the boundary's
     *  {@code CellText.engine} after). A graph fetch's objects as legend-engine's JSON envelope
     *  ({@link PureV1Writer#objects}); a relation or a value as {@code PURE_TDSOBJECT}
     *  ({@link com.legend.compat.TdsObjectsWriter}: objects keyed by column, legend-engine's cell tokens); another
     *  format of a relation is not rendered by this runner. The text is read back as the plain tree the assertions
     *  compare. */
    /** The service's answer as the test reads it back: told the answer's shape before its columns, it writes in the
     *  test's serialization format -- a graph fetch's objects as the engine's JSON, a relation as TDS objects where the
     *  format is one this runner renders (else the test is skipped by name). A receiver, deciding nothing the run does
     *  (2026-11-09: the run called a factory of the runner's until then). */
    private static final class ServiceAnswer implements com.legend.result.ResultSink {
        private final java.io.Writer out;
        private final String format;
        private com.legend.result.@com.legend.base.Nullable ResultSink writer;
        /** The answer's columns' types by name, as its plan states them. */
        private final Map<String, String> types = new LinkedHashMap<>();

        ServiceAnswer(java.io.Writer out, @com.legend.base.Nullable String format) {
            this.out = out;
            this.format = format == null ? "DEFAULT" : format;
        }

        @Override
        public void answers(com.legend.result.Answer answer) {
            com.legend.executionplan.ExecutionPlan.TdsResult.Shape shape = answer.shape();
            if (shape == com.legend.executionplan.ExecutionPlan.TdsResult.Shape.OBJECTS) {
                writer = format.equals("RAW") || format.equals("PURE") ? PureV1Writer.rawObjects(out)
                        : PureV1Writer.objects(out);
                return;
            }
            if (shape == com.legend.executionplan.ExecutionPlan.TdsResult.Shape.RELATION
                    && !format.equals("PURE_TDSOBJECT") && !format.equals("RAW")) {
                throw new Skip("serialization format " + format + " of a tabular result is not rendered by this runner");
            }
            writer = new com.legend.compat.TdsObjectsWriter(out, shape);
        }

        private com.legend.result.ResultSink writer() {
            com.legend.result.ResultSink w = writer;
            if (w == null) {
                throw new IllegalStateException("the service's answer was not told its shape before its rows");
            }
            return w;
        }

        @Override
        public void columns(java.util.List<com.legend.executionplan.ExecutionPlan.Column> columns,
                java.util.List<com.legend.result.Batch.Unit> units)
                throws java.io.IOException {
            columns.forEach(c -> types.put(c.name(), c.type()));
            writer().columns(columns, units);
        }

        @Override
        public void batch(com.legend.result.Batch batch) throws java.io.IOException {
            writer().batch(batch);
        }

        @Override
        public void end() throws java.io.IOException {
            writer().end();
        }
    }

    /** What {@code a} finds different, or null: {@code text} is the answer as the service writes it in the test's
     *  format, {@code actual} the tree it reads back to, {@code held} the JSON the answer holds as its text, if it does,
     *  {@code types} its columns' types where it is a Relation. */
    private static @com.legend.base.Nullable String judge(Protocol.PTestAssertion a, String text,
            @com.legend.base.Nullable Object actual, @com.legend.base.Nullable String held,
            @com.legend.base.Nullable Map<String, String> types) {
        return switch (a.expected()) {
            case Protocol.PExternalFormatData ef -> {
                if (!"application/json".equalsIgnoreCase(ef.contentType())) {
                    throw new Refused("assertion '" + a.id() + "': content type '"
                            + ef.contentType() + "' is not judged by this runner");
                }
                yield treesDiffer(() -> com.legend.sql.Json.parse(ef.data()), actual, held);
            }
            // legend-engine compares the text the service writes, or the one value of a query that answers one
            case Protocol.PEqualToValue eq when eq.value() instanceof CString expected -> {
                String found = actual instanceof String value ? value : text;
                yield expected.value().equals(found) ? null
                        : "expected:" + expected.value() + ", Found : " + found;
            }
            case Protocol.PEqualToValue eq -> throw new Refused("assertion '" + a.id()
                    + "': EqualTo a value that is no text is not judged by this runner");
            case Protocol.PRelationElement rel -> {
                List<Map<String, Object>> rows;
                try {
                    rows = ExpectedRelation.rows(rel, types);
                } catch (IllegalArgumentException e) {
                    throw new Refused("assertion '" + a.id() + "': " + e.getMessage());
                }
                yield treesDiffer(() -> rows, actual, held);
            }
        };
    }

    /** What the answer's tree, or the JSON it holds as its text, finds different from the expected one, or null. */
    private static @com.legend.base.Nullable String treesDiffer(Supplier<@com.legend.base.Nullable Object> expected,
            @com.legend.base.Nullable Object actual, @com.legend.base.Nullable String held) {
        String reading = "expected JSON";
        String different;
        try {
            Object due = expected.get();
            reading = "the function's String, read as JSON,";
            different = EqualToJson.diff(due, held == null ? actual : com.legend.sql.Json.parse(held));
        } catch (RuntimeException e) {
            different = reading + " does not parse: " + e.getMessage();
        }
        return different;
    }

    /** Whether an answer of {@code type} is a value or values, not objects or rows. */
    private static boolean isValue(com.legend.compiler.element.type.Type type) {
        return type instanceof com.legend.compiler.element.type.Type.Primitive
                || type instanceof com.legend.compiler.element.type.Type.PrecisionDecimal
                || type instanceof com.legend.compiler.element.type.Type.EnumType;
    }

    /** What {@code a} finds different in an answer no store gave, or null. It is the value itself, of {@code type},
     *  several where {@code many}: a value equals one of its own type alone, and a JSON is what a String holds. */
    private static @com.legend.base.Nullable String judge(Protocol.PTestAssertion a, String text,
            @com.legend.base.Nullable Object actual, com.legend.compiler.element.type.Type type, boolean many) {
        if (a.expected() instanceof Protocol.PExternalFormatData || a.expected() instanceof Protocol.PRelationElement) {
            if (type != com.legend.compiler.element.type.Type.Primitive.STRING || many || actual == null) {
                return "the function answers no String of JSON, but " + text;
            }
            return judge(a, text, actual, actual instanceof String content ? content : null, null);
        }
        Object expected;
        com.legend.compiler.element.type.Type.Primitive of;
        switch (a.expected() instanceof Protocol.PEqualToValue eq ? eq.value() : null) {
            case CString c -> {
                expected = c.value();
                of = com.legend.compiler.element.type.Type.Primitive.STRING;
            }
            case CInteger c -> {
                expected = c.value();
                of = com.legend.compiler.element.type.Type.Primitive.INTEGER;
            }
            case CFloat c -> {
                expected = c.value();
                of = com.legend.compiler.element.type.Type.Primitive.FLOAT;
            }
            case CBoolean c -> {
                expected = c.value();
                of = com.legend.compiler.element.type.Type.Primitive.BOOLEAN;
            }
            case null, default -> {
                return judge(a, text, actual, null, null);
            }
        }
        if (type == com.legend.compiler.element.type.Type.Primitive.NUMBER) {
            throw new Refused("assertion '" + a.id() + "': the function answers a Number, whose kind is not judged by"
                    + " this runner");
        }
        return of == type && EqualToJson.diff(expected, actual) == null ? null
                : "expected:" + expected + ", Found : " + (actual instanceof String value ? value : text);
    }

    // ---- SESSIONS -------------------------------------------------------------

    /** The shared sessions opened so far: one per distinct data set. */
    public java.util.Collection<com.legend.exec.Sessions.Session> sessions() {
        return Collections.unmodifiableCollection(shared.values());
    }

    @Override
    public void close() {
        for (com.legend.exec.Sessions.Session c : shared.values()) {
            try {
                c.close();
            } catch (com.legend.error.DataError ignored) {
                // a session that fails to close cannot poison the next
            }
        }
        shared.clear();
    }

    /** What a service test says of data of a kind it does not load: {@code feature}, the kind, not implemented yet
     *  (composed here from the product's {@code EmbeddedDataKinds.name}: the edge audit's J40 delete, 2026-11-18). */
    private static String notImplemented(Protocol.PEmbeddedDataValue value, String feature) {
        return feature + ": " + com.legend.protocol.EmbeddedDataKinds.name(value) + " data is not implemented yet"
                + " (legend-lite loads a relational store's rows and a model store's JSON alone; census M17)";
    }
}
