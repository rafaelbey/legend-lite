// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.base.Nullable;
import com.legend.json.Json;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A shared case's step that checks a data quality rule, as any caller of lite's API does: it asks for the rule's query,
 *  then for that query's rows. */
public final class DeploymentCasesCheck {

    /** Lite's API: an operation's answer to a request, as JSON. */
    public interface Api {
        String ask(String operation, Map<String, Object> request) throws Exception;
    }

    private DeploymentCasesCheck() {
    }

    /** The deployment that {@code one}, a case on {@code deployment}, is to have deployed before its first step, or null. */
    public static @Nullable String deployed(Json.Obj one, String deployment) {
        return !one.has("deployed") ? deployment : one.get("deployed") instanceof Json.Str said ? said.value() : null;
    }

    /** What breaks the rule that {@code step} checks is what it says: rows, a comparison's by its source's ID, or a class's
     *  objects. */
    public static void answers(Json.Obj step, String model, String deployment, String says, Api api) throws Exception {
        Json.Obj check = step.getObj("check");
        boolean ofAClass = step.has("broken");
        Map<String, Object> request = new LinkedHashMap<>(check.fields());
        request.put("model", model);
        if (!ofAClass) {
            request.put("deployment", deployment);
        }
        Json.Obj rule = ask(api, "rule/query", request);
        Json.Obj answer = run(rule.get(rule.has("counts") ? "counts" : "query"), rule, model, api);
        List<Json.Obj> objects = !rule.has("counts") ? List.of() : run(rule.get("query"), rule, model, api).getArr("rows")
                .items().stream().map(r -> Json.parseObject(((Json.Str) ((Json.Arr) r).items().get(0)).value())).toList();
        List<String> columns = answer.getArr("columns").items().stream().map(c -> ((Json.Obj) c).getString("name"))
                .toList();
        int id = Math.max(columns.indexOf("ID"), columns.indexOf("ID_SOURCE"));
        List<String> breaks = new ArrayList<>();
        for (Json.Node name : rule.getArr("rules").items()) {
            List<List<Json.Node>> its = answer.getArr("rows").items().stream().map(r -> ((Json.Arr) r).items()).filter(r ->
                    r.get(columns.indexOf("DQ_RULE_NAME")).equals(name)).toList();
            List<String> shown = ofAClass ? objects.stream().filter(o -> broken(o).contains(name)).map(o -> Json.toCompact(
                    List.of(o.getObj("value").get("id"), broken(o)))).sorted().toList()
                    : !check.has("rows") ? List.of() : its.stream().map(r -> Json.toCompact(List.of(
                    r.get(id), r.get(columns.indexOf("DQ_LOGICAL_DEFECT_ID"))))).sorted().toList();
            breaks.add("[" + Json.toCompact(name) + "," + (its.isEmpty() ? "0" : Json.toCompact(its.get(0).get(
                    columns.indexOf("DEFECT_COUNT")))) + ",[" + String.join(",", shown) + "]]");
        }
        assertEquals(step.getArr(ofAClass ? "broken" : "breaks").items().stream().map(Json::toCompact).toList(), breaks, says);
    }

    private static Json.Obj run(Json.Node query, Json.Obj rule, String model, Api api) throws Exception {
        return ask(api, "query/run", Map.of("model", model, "query", query, "runtime", rule.get("runtime"), "format", "json"));
    }

    /** A query's JSON is as deep as the query is long. */
    private static Json.Obj ask(Api api, String operation, Map<String, Object> request) throws Exception {
        return (Json.Obj) Json.parse(api.ask(operation, request), new Json.Config(4096));
    }

    /** The names of the constraints {@code object} breaks. */
    private static List<Json.Node> broken(Json.Obj object) {
        return object.getArr("defects").items().stream().map(d -> ((Json.Obj) d).get("id")).toList();
    }
}
