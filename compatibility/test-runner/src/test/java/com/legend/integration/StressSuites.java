package com.legend.integration;

import com.legend.compat.ServiceTestRunner;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * THE STRESS CORPUS, EXECUTED, once: every {@code stress::} service's test suites run through
 * {@link ServiceTestRunner} — seed data provisioned from the corpus's own {@code ###Data} element, the query executed
 * through the platform, the answer judged against the referee's {@code EqualToJson} expectation. The gates
 * ({@code //compatibility/test-runner:stress_verdicts} on DuckDB, whose ledgers become the pinned rows;
 * {@link StressServiceSuitesH2Test} on H2) and the measuring tool
 * ({@code bazel run //compatibility/test-runner:stress_tool}, {@link StressTool}) each run it with their own
 * {@link Config}.
 */
final class StressSuites {

    private StressSuites() {}

    /**
     * One run's settings.
     *
     * @param h2 the session the test runtime is typed as: H2 (the engine-faithful reference) or DuckDB (the fast gate)
     * @param sessions the session policy, or null for the backend's default (H2 fresh per test, DuckDB shared)
     * @param only run only the services whose name contains this, or "" for all
     * @param overrides files whose elements replace the corpus elements of the same name (rebuild D23: a damaged
     *     {@code ###Data} element in place of a seed; the corpus files are never edited)
     * @param rowsDir every test's computed answer, one JSON file per test, whatever the verdict, or null
     * @param outDir where the pass, fail, skipped and progress ledgers go
     */
    record Config(TestBackend backend, ServiceTestRunner.Sessions sessions, String only, List<Path> overrides,
            Path rowsDir, Path outDir) {}

    /** The verdicts, one line per test ({@code service / suite / test :: reason}); {@code notRun} holds the tests of
     *  the corpus no runner here takes: a mapping's legacy ones, and those of the files lite leaves out. */
    record Result(List<String> pass, List<String> fail, List<String> skipped, List<String> notRun) {}

    static Result run(Config c) throws Exception {
        long t0 = System.nanoTime();
        StressCorpus.reportExclusions();
        List<Path> overrides = c.overrides();
        Path rowsDir = c.rowsDir();
        if (rowsDir != null) {
            Files.createDirectories(rowsDir);
        }
        var module = com.legend.Compiler.parseSources(StressCorpus.sources(overrides));
        for (String d : module.duplicateElements()) {
            System.out.println("[suites] " + (overrides.isEmpty() ? "DUPLICATE " : "REPLACED  ") + d);
        }
        var ctx = com.legend.Compiler.buildModel(module.model());
        long tModel = System.nanoTime();
        System.out.printf("[suites] model: %d elements, parse+build %d ms%n",
                module.model().elements().size(), (tModel - t0) / 1_000_000);

        var testables = module.model().elements().stream()
                .filter(el -> el.qualifiedName().startsWith("stress::")
                        && (el instanceof com.legend.model.ServiceDefinition svc && svc.testSuites() != null
                                || el instanceof com.legend.model.LegacyMappingDefinition m
                                        && !m.tests().suites().isEmpty()
                                || el instanceof com.legend.model.FunctionDefinition f && !f.testSuites().isEmpty()))
                .sorted(Comparator.comparing(com.legend.model.PackageableElement::qualifiedName))
                .toList();
        if (testables.isEmpty()) {
            throw new IllegalStateException("no stress:: services, mappings or functions with test suites");
        }

        String only = c.only();
        TestBackend backend = c.backend();
        // ONE SESSION POLICY, SHARED, on every database (the user, 2026-12-08: "We should turn on the shared loading for
        // the h2 corpus too"; it supersedes the ruling of 2026-09-16, under which H2, the referee's database, opened a
        // fresh, freshly seeded session per test, the engine's shape): one seeded session per distinct provisioning,
        // SHARED across the tests that declare it. Isolation is by the program's effects -- a body whose statements
        // have an effect runs on a private session of its own, seeded and then closed -- so a read-only corpus sees a
        // pristine seed every test and the pass count equals the fresh-per-test run's (measured 2026-09-16 on DuckDB: 2,765 both
        // ways; fresh took 27 min, shared ~30 s). //compatibility/test-runner:stress_tool --sessions fresh still runs
        // the engine's shape by hand.
        ServiceTestRunner.Sessions policy = c.sessions() != null ? c.sessions() : ServiceTestRunner.Sessions.SHARED;
        // each: a private in-memory database per session, the one legend-engine's style declares (ServiceSessions: a
        // service's test is a legend-engine project's, F09); H2's carries the engine's own session settings (its
        // session statement's NON_KEYWORDS incl VALUE/YEAR, and its database's MODE=LEGACY on the URL, its
        // connection's data since L6), as the engine's test connection does — a bare in-memory H2 refused
        // ESG_METRIC.VALUE
        var sessionType = backend.type();
        // the ledgers' names: the platform's lane bare, any other suffixed with its backend's name
        String suffix = backend == TestBackends.platform() ? "" : "-" + backend.name();
        System.out.println("[suites] sessions: " + policy + " on " + sessionType);
        List<String> pass = new ArrayList<>(), fail = new ArrayList<>(), skipped = new ArrayList<>();
        // a failed test the product refused for a feature it names: the test, a tab, the feature's id
        List<String> refused = new ArrayList<>();
        Map<String, Integer> failBuckets = new TreeMap<>();
        long execNs = 0;
        List<ServiceTestRunner.Result> slow = new ArrayList<>();
        Files.createDirectories(c.outDir());
        // per-test progress, flushed as it happens
        Path progressPath = c.outDir().resolve("stress-suites-progress" + suffix + ".txt");
        int done = 0;
        long lastReport = System.nanoTime();
        java.util.function.Consumer<ServiceTestRunner.Rows> sink = rowsDir == null ? null : rows -> {
            String base = (rows.suiteId() + " / " + rows.testId()).replaceAll("[^A-Za-z0-9_.-]", "_");
            try {
                Files.writeString(rowsDir.resolve(base + ".rows.json"),
                        com.legend.sql.Json.canonical(rows.actual()));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        };
        try (var runner = new ServiceTestRunner(ctx,
                () -> ServiceSessions.of(backend), policy, sessionType, sink);
             var progress = Files.newBufferedWriter(progressPath)) {
            for (var testable : testables) {
                if (!only.isEmpty() && !testable.qualifiedName().contains(only)) {
                    continue;
                }
                long s0 = System.nanoTime();
                for (var r : runner.run(testable)) {
                    progress.write(r.status() + "\t" + r.millis() + "ms\t" + r.testable()
                            + "\t" + r.testId() + "\n");
                    progress.flush();
                    done++;
                    if (done % 200 == 0) {
                        System.out.printf("[suites] progress %d tests, last 200 in %d ms"
                                + " (pass=%d fail=%d skipped=%d so far)%n", done,
                                (System.nanoTime() - lastReport) / 1_000_000,
                                pass.size(), fail.size(), skipped.size());
                        lastReport = System.nanoTime();
                    }
                    String line = r.testable() + " / " + r.suiteId() + " / " + r.testId()
                            + " :: " + r.reason();
                    switch (r.status()) {
                        case PASS -> pass.add(line);
                        case FAIL -> {
                            fail.add(line);
                            if (r.feature() != null) {
                                refused.add(r.testable() + " / " + r.suiteId() + " / " + r.testId() + "\t"
                                        + r.feature().id());
                            }
                            failBuckets.merge(bucket(r.reason()), 1, Integer::sum);
                        }
                        case SKIPPED -> skipped.add(line);
                    }
                    slow.add(r);
                }
                execNs += System.nanoTime() - s0;
            }
            System.out.printf("[suites] sessions opened: %d%n", runner.sessions().size());
        }
        Files.write(c.outDir().resolve("stress-suites-pass" + suffix + ".txt"), pass);
        Files.write(c.outDir().resolve("stress-suites-fail" + suffix + ".txt"), fail);
        Files.write(c.outDir().resolve("stress-suites-refused" + suffix + ".txt"), refused);
        Files.write(c.outDir().resolve("stress-suites-skipped" + suffix + ".txt"), skipped);
        List<String> notRun = notRun(module.model(), only);
        Files.write(c.outDir().resolve("stress-suites-notrun" + suffix + ".txt"), notRun);
        System.out.printf("[suites] not run: %d tests no runner here takes%n", notRun.size());
        System.out.printf("[suites] pass=%d fail=%d skipped=%d of %d tests in %d ms (execution)"
                + " — %d ms wall%n", pass.size(), fail.size(), skipped.size(),
                pass.size() + fail.size() + skipped.size(), execNs / 1_000_000,
                (System.nanoTime() - t0) / 1_000_000);
        failBuckets.entrySet().stream()
                .sorted((a, b) -> b.getValue() - a.getValue())
                .limit(40)
                .forEach(e -> System.out.printf("[suites] FAIL %5d  %s%n", e.getValue(), e.getKey()));
        slow.sort((a, b) -> Long.compare(b.millis(), a.millis()));
        slow.stream().limit(10).forEach(r -> System.out.printf("[suites] slow %d ms %s%n",
                r.millis(), r.testable()));
        skipped.stream().map(l -> l.substring(l.indexOf(" :: ") + 4))
                .collect(java.util.stream.Collectors.groupingBy(s -> s, TreeMap::new,
                        java.util.stream.Collectors.counting()))
                .forEach((k, v) -> System.out.printf("[suites] SKIP %5d  %s%n", v, k));
        return new Result(pass, fail, skipped, notRun);
    }

    /** The corpus's tests this run never starts, one line each as a verdict's: the {@code stress::} mappings' legacy
     *  ones in the model, and every test of the files left out, each parsed alone. */
    private static List<String> notRun(com.legend.model.ParsedModel model, String only) throws Exception {
        List<String> out = new ArrayList<>();
        tests(model.elements(), true, "", out);
        for (StressCorpus.File f : StressCorpus.excludedFiles()) {
            var parsed = com.legend.Compiler.parseSources(
                    List.of(new com.legend.Compiler.ModelSource(f.name(), f.text())));
            tests(parsed.model().elements(), false, " in " + f.name() + ", a file lite leaves out", out);
        }
        out.removeIf(line -> !only.isEmpty() && !line.substring(0, line.indexOf(" / ")).contains(only));
        out.sort(Comparator.naturalOrder());
        return out;
    }

    private static void tests(List<? extends com.legend.model.PackageableElement> elements, boolean suitesRan,
            String where, List<String> out) {
        for (var el : elements) {
            if (!el.qualifiedName().startsWith("stress::")) {
                continue;
            }
            if (el instanceof com.legend.model.ServiceDefinition svc && svc.testSuites() != null && !suitesRan) {
                for (var suite : svc.testSuites()) {
                    for (var test : suite.tests()) {
                        out.add(svc.qualifiedName() + " / " + suite.id() + " / " + test.id()
                                + " :: a service's test" + where);
                    }
                }
            } else if (el instanceof com.legend.model.LegacyMappingDefinition m) {
                for (var suite : suitesRan ? List.<com.legend.protocol.Protocol.PMappingTestSuite>of()
                        : m.tests().suites()) {
                    for (var test : suite.tests()) {
                        out.add(m.qualifiedName() + " / " + suite.id() + " / " + test.id()
                                + " :: a mapping's test" + where);
                    }
                }
                for (var test : m.tests().legacy()) {
                    out.add(m.qualifiedName() + " / legacy / " + test.name() + " :: a mapping's legacy test" + where);
                }
            } else if (el instanceof com.legend.model.FunctionDefinition f && !suitesRan) {
                for (var suite : f.testSuites()) {
                    for (var test : suite.tests()) {
                        out.add(f.qualifiedName() + " / " + (suite.id() == null ? "default" : suite.id()) + " / "
                                + test.id() + " :: a function's test" + where);
                    }
                }
            }
        }
    }

    /** A failure reason with its specifics elided, so alike failures count together. */
    private static String bucket(String reason) {
        String r = reason.replaceAll("'[^']*'", "'…'").replaceAll("\\$[^ ]*", "\\$…")
                .replaceAll("\\d+", "N");
        return r.length() > 140 ? r.substring(0, 140) : r;
    }
}
