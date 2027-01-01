// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.Compiler;
import com.legend.TypedQuery;
import com.legend.base.RunControl;
import com.legend.caller.Caller;
import com.legend.caller.SignIn;
import com.legend.error.DataError;
import com.legend.executionplan.DataRef;
import com.legend.executionplan.DataStores;
import com.legend.executionplan.ExecutionPlan;
import com.legend.executionplan.PlanJson;
import com.legend.json.Json;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.planner.DeploymentCommand;
import com.legend.result.Output;
import com.legend.server.CommandRun;
import com.legend.server.ConnectionResolver;
import com.legend.server.LiteV1Api;
import com.legend.testbackend.Fixture;
import com.legend.testing.Runfile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * THE RUNNERS' SHARED CASES, by Java's runner on one database (docs/designs/2026-12-25-load-and-refresh-from-anywhere.md,
 * step 2): each command of engine-client/test/fixtures/deployment-cases.json planned by {@code deployment/plan}, as every
 * host asks for it, its plan read back from its JSON and run, and then what it goes on to ({@link CommandRun}). The page's
 * runner and Python's are held to the same file by their own readers.
 */
abstract class DeploymentCases {

    private static final Json.Config DEEP = new Json.Config(4096);

    @TempDir
    Path dir;

    private int files;

    abstract DatabaseType type();

    /** An empty database of a case's own: its type, its specification and its auth, as a connection says them. */
    abstract String database();

    @Test
    void javasRunnerAnswersEachCase() throws Exception {
        Json.Obj fixture = Json.parseObject(Files.readString(Runfile.property("lite.deployment.cases"),
                StandardCharsets.UTF_8));
        List<Json.Node> cases = fixture.getArr("cases").items();
        assertTrue(!cases.isEmpty(), "the file holds cases");
        List<Executable> each = new ArrayList<>();
        for (Json.Node n : cases) {
            Json.Obj one = (Json.Obj) n;
            if (!one.has("notOn") || !texts(one.getArr("notOn")).contains(type().name())) {
                each.add(() -> answers(fixture, one));
            }
        }
        assertAll(each);
    }

    /** What lite's server refuses: a command on a database that does not open as the person who asks. */
    @Test
    void aDatabaseThatOpensAsNobodyInParticularIsNotOpenedForWhoeverAsks() throws IOException {
        Json.Obj fixture = Json.parseObject(Files.readString(Runfile.property("lite.deployment.cases"),
                StandardCharsets.UTF_8));
        ExecutionPlan plan = DeploymentCommand.plan(Compiler.compileModel(fixture.getString("model").replace("{CONNECTION}",
                database())), fixture.getString("deployment"), new DeploymentCommand.Deploy());
        assertTrue(assertThrows(IllegalArgumentException.class, () -> ProductRun.run(plan, DataStores.none(),
                new SignIn.Asking(Caller.unproven("alice@LITE.TEST", "it was not handed on")), new Output.Csv(
                        new StringWriter()), UUID.randomUUID(), new RunControl())).getMessage().startsWith("the server runs a"
                                + " command as the person asking, and connection 'feed::History' does not open as them: "));
    }

    /** {@code one}'s steps, in order, on a database of its own. */
    private void answers(Json.Obj fixture, Json.Obj one) throws Exception {
        String model = fixture.getString("model").replace("{CONNECTION}", database());
        String deployment = (one.has("deployment") ? one : fixture).getString("deployment");
        String deployed = DeploymentCasesCheck.deployed(one, deployment);
        if (deployed != null) {
            answer(model, deployed, Json.parseObject("{\"deploy\": {}}"));
        }
        for (Json.Node n : one.getArr("steps").items()) {
            Json.Obj step = (Json.Obj) n;
            String says = one.getString("name") + " -- " + step.getString("says");
            if (step.has("check")) {
                DeploymentCasesCheck.answers(step, model, deployment, says, DeploymentCases::asked);
            } else if (step.has("refused")) {
                RuntimeException refused = assertThrows(RuntimeException.class, () -> answer(model, deployment,
                        step.getObj("command")), says);
                String words = step.has("refusedOn") && step.getObj("refusedOn").has(type().name())
                        ? step.getObj("refusedOn").getString(type().name()) : step.getString("refused");
                assertTrue(String.valueOf(refused.getMessage()).contains(words), says + ": " + refused.getMessage());
            } else {
                Answer answer = answer(model, deployment, step.getObj("command"));
                assertEquals(answered(step.getArr("answer")), answer.rows(), says);
                goesOn(model, deployment, answer.next(), step, says);
            }
            for (Json.Node t : step.getArr("tables").items()) {
                Json.Obj table = (Json.Obj) t;
                assertEquals(rows(table.getArr("rows")), held(model, deployment, table.getString("sql")), says);
            }
        }
    }

    /** Lite's server's answer. */
    private static String asked(String operation, Map<String, Object> request) {
        LiteV1Api.Buffered whole = new LiteV1Api.Buffered();
        LiteV1Api.Answer answer = whole.answer(LiteV1Api.route("/api/lite/v1/" + operation, Json.toCompact(request),
                ConnectionResolver.liteRunner(null), LiteV1Api.Models.COMPILED, whole));
        assertEquals(200, answer.status(), answer.json());
        return answer.json();
    }

    /** What the run of a command's plan answers, each row its cells between commas, and what the plan's answer says it
     *  goes on to. */
    private record Answer(List<String> rows, Json.Obj next) {
    }

    /** The run goes on to {@code next}, each command sent back as it stands, as {@code step} says it does: what each
     *  answers, or why it failed. */
    private void goesOn(String model, String deployment, Json.Obj next, Json.Obj step, String says) {
        Map<String, Object> said = new LinkedHashMap<>();
        boolean landed = !next.has("refused");
        if (landed) {
            landed = CommandRun.goOn(next.getArr("commands").items().stream().map(n -> (Json.Obj) n).map(each ->
                    new CommandRun.Follower(each.getString("name"), each.getArr("after").items().stream().map(a ->
                            ((Json.Str) a).value()).toList(), () -> said.put(each.getString("name"), answer(model,
                                    deployment, each.getObj("command")).rows()))).toList(), (name, why) -> said.put(name, why.message()));
        } else {
            said.put("", next.getString("refused"));
        }
        Map<String, Json.Obj> expected = new LinkedHashMap<>();
        for (Json.Node n : step.has("next") ? step.getArr("next").items() : List.<Json.Node>of()) {
            Json.Obj each = (Json.Obj) n;
            expected.put(each.has("name") ? each.getString("name") : "", each);
        }
        assertEquals(List.copyOf(expected.keySet()), List.copyOf(said.keySet()), says);
        expected.forEach((name, each) -> {
            if (each.has("refused")) {
                assertTrue(said.get(name) instanceof String why && why.contains(each.getString("refused")), says + ": "
                        + name + ": " + said.get(name));
            } else {
                assertEquals(answered(each.getArr("answer")), said.get(name), says + ": " + name);
            }
        });
        assertEquals(step.has("failed"), !landed, says);
    }

    private Answer answer(String model, String deployment, Json.Obj command) throws IOException {
        Map<String, Path> handed = new HashMap<>();
        if (!command.has("load")) {
            return run(planned(model, deployment, command), handed);
        }
        Map<String, Object> load = named(command.getObj("load"), handed);
        Json.Obj planned = planned(model, deployment, Map.of("load", load));
        try {
            return run(planned, handed);
        } catch (DataError refused) {
            // as every host does: a load refused for what its files hold is asked for again, and says the row
            Json.Obj next = planned.getObj("next");
            List<String> byRow = next.has("byRow") ? texts(next.getArr("byRow")) : List.of();
            if (byRow.isEmpty() || !byRow.contains(kind(refused)) && (refused.kind() != null
                    || !String.valueOf(refused.getMessage()).startsWith("the file '"))) {
                throw refused;
            }
            load.put("byRow", true);
            try {
                return run(planned(model, deployment, Map.of("load", load)), handed);
            } catch (DataError told) {
                throw byRow.contains(kind(told)) ? told : refused;
            }
        }
    }

    private static String kind(DataError refused) {
        return refused.kind() == null ? "" : refused.kind().name();
    }

    private static Json.Obj planned(String model, String deployment, Object command) {
        return (Json.Obj) Json.parse(LiteV1Api.operate("/api/lite/v1/deployment/plan", Json.toCompact(Map.of("model", model,
                "deployment", deployment, "command", command)), LiteV1Api.Models.COMPILED, TypedQuery::projectPlan), DEEP);
    }

    private static Answer run(Json.Obj planned, Map<String, Path> handed) throws IOException {
        ExecutionPlan plan = PlanJson.read(Json.toCompact(planned.get("plan")), Map.of());
        StringWriter out = new StringWriter();
        ProductRun.run(plan, DataStores.files(handed), new SignIn.Environment(Map.of()), new Output.Csv(out),
                UUID.randomUUID(), new RunControl());
        return new Answer(out.toString().lines().skip(1).toList(), planned.getObj("next"));
    }

    /** {@code load}, each of its files said by its name, its size and its digest, and {@code handed} by that digest. */
    private Map<String, Object> named(Json.Obj load, Map<String, Path> handed) throws IOException {
        Map<String, Object> said = new LinkedHashMap<>(load.fields());
        List<Object> all = new ArrayList<>();
        for (Json.Node n : load.getArr("files").items()) {
            Json.Obj file = (Json.Obj) n;
            Path in = Files.createDirectory(dir.resolve("delivery" + ++files));
            DataRef ref = DataStores.reference(Files.write(in.resolve(file.getString("name")), file.has("text")
                    ? file.getString("text").getBytes(StandardCharsets.UTF_8)
                    : Base64.getDecoder().decode(file.getString("base64"))), DataRef.Csv.DEFAULT);
            handed.put(ref.digest(), !file.has("handed") ? in.resolve(ref.name())
                    : Files.writeString(in.resolve("handed"), file.getString("handed")));
            Map<String, Object> its = new LinkedHashMap<>(Map.of("dataset", file.getString("dataset"), "name", ref.name(), "size",
                    ref.size(), "digest", ref.digest()));
            String line = DataStores.firstLine(in.resolve(ref.name()));
            if (line != null) {
                its.put("firstLine", line);
            }
            all.add(its);
        }
        said.put("files", all);
        return said;
    }

    /** The rows {@code sql} answers on the deployment's database, each its cells between commas. */
    private List<String> held(String model, String deployment, String sql) {
        ExecutionPlan.Target target = ((ExecutionPlan.TdsResult) Compiler.query(Compiler.compileModel(model), "|1 + 1")
                .executionPlan(deployment).root()).sql().target();
        try (Sessions.Session session = PlanSessions.shared().open(target)) {
            return Fixture.on(session, type()).texts(sql).stream().map(row -> String.join(",", row.stream()
                    .map(String::valueOf).toList())).toList();
        }
    }

    /** {@code rows} as a run's CSV answer writes them: nothing for a null, quotes round a text that holds a comma or one. */
    private static List<String> answered(Json.Arr rows) {
        return rows.items().stream().map(row -> String.join(",", ((Json.Arr) row).items().stream().map(cell ->
                cell instanceof Json.Null ? "" : !(cell instanceof Json.Str s) ? Json.toCompact(cell)
                        : s.value().contains(",") || s.value().contains("\"") ? '"' + s.value().replace("\"", "\"\"") + '"'
                                : s.value()).toList())).toList();
    }

    private static List<String> rows(Json.Arr rows) {
        return rows.items().stream().map(row -> String.join(",", texts((Json.Arr) row))).toList();
    }

    private static List<String> texts(Json.Arr cells) {
        return cells.items().stream().map(cell -> cell instanceof Json.Str s ? s.value() : Json.toCompact(cell)).toList();
    }
}
