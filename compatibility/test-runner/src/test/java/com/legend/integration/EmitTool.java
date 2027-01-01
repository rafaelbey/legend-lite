// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.integration;

import com.legend.Compiler;
import com.legend.compat.ServiceTestRunner;
import com.legend.compiler.NameResolver;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.spec.edition.Edition;
import com.legend.model.LegacyMappingDefinition;
import com.legend.model.PackageableElement;
import com.legend.model.ParsedModel;
import com.legend.model.PersistenceDefinition;
import com.legend.model.ServiceDefinition;
import com.legend.testbackend.TestBackend;
import com.legend.testbackend.TestBackends;
import com.legend.testing.Programs;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * legend-engine's engine model integration tests (EMIT) through lite: each model compiled in legend-engine's edition,
 * and the tests of its own elements run by {@link ServiceTestRunner}, on DuckDB.
 * <pre>
 *   EmitTool MODELS.tsv OUT.tsv [--only PART-OF-A-MODEL'S-NAME]
 * </pre>
 * {@code MODELS.tsv} is {@code scripts/corpus/emit_models.py}'s list. {@code OUT.tsv} has a line for each model's
 * compile and each test: the model, {@code compile} or the test, {@code pass}, {@code fail}, {@code skipped} or
 * {@code notrun}, the reason, and the feature's id where the product refused it for one it names. No verdict fails
 * the run: {@code scripts/corpus/parity.py} makes them rows.
 */
public final class EmitTool {

    private final List<String> lines = new ArrayList<>();
    private final TestBackend backend = TestBackends.platform();

    private EmitTool() {}

    public static void main(String[] args) throws IOException {
        String only = Programs.option(args, "--only");
        EmitTool tool = new EmitTool();
        for (String line : Files.readAllLines(Programs.argument(args[0]))) {
            String[] cells = line.split("\t", -1);
            if (only == null || cells[0].contains(only)) {
                tool.model(cells[0], sources(cells[1]), sources(cells[2]));
            }
        }
        Files.write(Programs.argument(args[1]), tool.lines);
        System.out.println("[emit_tool] " + tool.lines.size() + " rows in " + args[1]);
    }

    private static List<Compiler.ModelSource> sources(String files) throws IOException {
        List<Compiler.ModelSource> out = new ArrayList<>();
        for (String f : files.isEmpty() ? new String[0] : files.split(",")) {
            out.add(new Compiler.ModelSource(f, Files.readString(Path.of(f))));
        }
        return out;
    }

    private void model(String name, List<Compiler.ModelSource> own, List<Compiler.ModelSource> dependencies) {
        List<Compiler.ModelSource> all = new ArrayList<>(own);
        all.addAll(dependencies);
        List<? extends PackageableElement> tested;
        ModelContext ctx;
        try {
            List<String> names = Compiler.parseSources(own).model().elements().stream()
                    .map(PackageableElement::qualifiedName).toList();
            StringBuilder text = new StringBuilder();
            all.forEach(s -> text.append(s.text()).append("\n\n"));
            List<RuntimeException> failures = Compiler.compileFailures(text.toString(), Edition.ENGINE);
            if (!failures.isEmpty()) {
                throw failures.get(0);
            }
            ParsedModel model = Compiler.parseSources(all).model();
            ctx = Compiler.buildModel(model);
            // the runner reads names as full ones: a model's own file may name an element by its import
            tested = NameResolver.resolve(model).elements().stream()
                    .filter(e -> names.contains(e.qualifiedName())).toList();
        } catch (RuntimeException e) {
            row(name, "compile", "fail", "compile: " + e.getClass().getSimpleName() + ": " + e.getMessage());
            return;
        }
        row(name, "compile", "pass", "");
        try (var runner = new ServiceTestRunner(ctx, () -> ServiceSessions.of(backend),
                ServiceTestRunner.Sessions.SHARED, backend.type(), null)) {
            for (PackageableElement element : tested) {
                tests(name, element, runner);
            }
        }
    }

    private void tests(String model, PackageableElement element, ServiceTestRunner runner) {
        String of = element.qualifiedName();
        for (ServiceTestRunner.Result r : runner.run(element)) {
            row(model, of + " / " + r.suiteId() + " / " + r.testId(), r.status().name().toLowerCase(java.util.Locale.ROOT),
                    r.pass() ? "" : r.reason(), r.feature() == null ? "" : r.feature().id());
        }
        switch (element) {
            case LegacyMappingDefinition m -> m.tests().legacy()
                    .forEach(t -> row(model, of + " / legacy / " + t.name(), "notrun", "a mapping's legacy test"));
            case ServiceDefinition s when s.test() != null ->
                    row(model, of + " / legacy", "notrun", "a service's legacy test");
            case PersistenceDefinition p when p.protocol() != null && p.protocol().tests() != null ->
                    p.protocol().tests()
                            .forEach(t -> row(model, of + " / " + t.id(), "notrun", "a persistence's test"));
            default -> { }
        }
    }

    private void row(String model, String test, String verdict, String reason) {
        row(model, test, verdict, reason, "");
    }

    private void row(String model, String test, String verdict, String reason, String feature) {
        lines.add(String.join("\t", model, test, verdict, reason.replaceAll("\\s+", " ").strip(), feature));
    }
}
