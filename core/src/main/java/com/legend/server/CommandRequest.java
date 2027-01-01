// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.base.Nullable;
import com.legend.executionplan.DataRef;
import com.legend.json.Json;
import com.legend.planner.DeploymentCommand;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * A COMMAND ON A DEPLOYMENT, as {@code deployment/plan} is asked for it: an object of one key, the command's name, over
 * what the command says ({@link DeploymentCommand}), each object closed. A load's file is said by its name, its size and
 * the SHA-256 of its bytes, which its caller has: nothing here reads one; or by its address, where the deployment's
 * database reads it by itself, with its SHA-256 where its caller has read it, and whether its caller sent it there for
 * this load alone. One that its caller sends as a statement's text names the {@code folder} it is written into. How its
 * bytes are laid out is its ingest's to say, so the request says nothing of it.
 */
final class CommandRequest {

    private CommandRequest() {
    }

    /** The command {@code asked} names, else refused by name, kind {@code request}. */
    static DeploymentCommand read(Json.Obj asked) {
        only(asked, "a command", "load", "refresh", "deploy");
        if (asked.fields().size() != 1) {
            throw new LiteV1Api.MalformedRequest("a command is one of load, refresh and deploy, and this one names "
                    + (asked.fields().isEmpty() ? "none" : String.join(" and ", asked.fields().keySet())));
        }
        if (asked.has("load")) {
            return load(object(asked.get("load"), "a load"));
        }
        if (asked.has("refresh")) {
            Json.Obj refresh = object(asked.get("refresh"), "a refresh");
            only(refresh, "a refresh", "ingest", "mayBeEmpty", "attributes", "barrier");
            return new DeploymentCommand.Refresh(text(refresh, "a refresh", "ingest"), mayBeEmpty(refresh, "a refresh"),
                    attributes(refresh, "a refresh"), !refresh.has("barrier") ? DeploymentCommand.AtItsBarrier.REFUSED
                            : atItsBarrier(text(refresh, "a refresh", "barrier")));
        }
        only(object(asked.get("deploy"), "a deploy"), "a deploy");
        return new DeploymentCommand.Deploy();
    }

    /** What follows a command, as {@code deployment/plan} answers it: {@code {commands}}, each its name, the command a
     *  runner sends back as it stands ({@link #read}) and the names it is after; or {@code {refused}}, why none does. Beside
     *  either is {@code byRow} where it is not empty, the refusals {@code toldByRow}: a load refused by one of these, or in the
     *  database's own words of a file, is asked again with {@code "byRow": true}, and what that says tells the row. */
    static String write(DeploymentCommand.Next next, Set<String> toldByRow) {
        Map<String, Object> all = new TreeMap<>();
        if (!toldByRow.isEmpty()) {
            all.put("byRow", List.copyOf(toldByRow));
        }
        String refused = next.refused();
        if (refused != null) {
            all.put("refused", refused);
            return Json.toCompact(all);
        }
        List<Object> commands = new ArrayList<>();
        for (DeploymentCommand.Follower f : next.commands()) {
            Map<String, Object> follower = new LinkedHashMap<>();
            follower.put("name", f.name());
            Map<String, Object> refresh = new LinkedHashMap<>();
            refresh.put("ingest", f.command().ingest());
            if (f.command().attributes() != null) {
                refresh.put("attributes", f.command().attributes());
            }
            if (f.command().barrier() == DeploymentCommand.AtItsBarrier.WAITS) {
                refresh.put("barrier", WAIT);
            }
            follower.put("command", Map.of("refresh", refresh));
            follower.put("after", f.after());
            commands.add(follower);
        }
        all.put("commands", commands);
        return Json.toCompact(all);
    }

    private static DeploymentCommand load(Json.Obj load) {
        only(load, "a load", "ingest", "files", "rows", "mayBeEmpty", "mayBeMissing", "request",
                "attributes", "byRow");
        Map<String, List<DeploymentCommand.DatasetFile>> files = new LinkedHashMap<>();
        for (Json.Node each : list(load, "a load", "files")) {
            Json.Obj file = object(each, "a load's file");
            files.computeIfAbsent(text(file, "a load's file", "dataset"), dataset -> new ArrayList<>()).add(file.has("address")
                    ? located(file) : handed(file));
        }
        return new DeploymentCommand.Load(text(load, "a load", "ingest"), files, rows(load), mayBeEmpty(load, "a load"),
                named(load, "a load", "mayBeMissing", "columns'"),
                load.has("request") ? text(load, "a load", "request") : null, attributes(load, "a load"), byRow(load));
    }

    private static boolean byRow(Json.Obj load) {
        if (load.has("byRow") && !(load.get("byRow") instanceof Json.Bool)) {
            throw new LiteV1Api.MalformedRequest("a load says whether it is read by its rows by true or false");
        }
        return load.getOr("byRow", null) instanceof Json.Bool said && said.value();
    }

    /** How many rows each dataset's files were sent with, where {@code load} says it. */
    private static Map<String, Long> rows(Json.Obj load) {
        Map<String, Long> rows = new LinkedHashMap<>();
        if (load.has("rows")) {
            Json.Obj said = object(load.get("rows"), "a load's rows");
            for (String dataset : said.fields().keySet()) {
                if (!(said.get(dataset) instanceof Json.Num n) || !n.isInteger() || n.longValue() < 0) {
                    throw new LiteV1Api.MalformedRequest("a load's rows of " + dataset + " are no whole number of rows");
                }
                rows.put(dataset, n.longValue());
            }
        }
        return rows;
    }

    private static DeploymentCommand.DatasetFile located(Json.Obj file) {
        only(file, "a load's file at its address", "dataset", "address", "digest", "sent", "firstLine");
        if (file.has("sent") && !(file.get("sent") instanceof Json.Bool)) {
            throw new LiteV1Api.MalformedRequest("a load's file says whether it was sent for this load alone by true or false");
        }
        try {
            return DeploymentCommand.DatasetFile.Located.of(text(file, "a load's file", "address"), file.has("digest")
                    ? text(file, "a load's file", "digest") : null, file.getOr("sent", null) instanceof Json.Bool sent
                            && sent.value(), firstLine(file));
        } catch (IllegalArgumentException e) {
            throw new LiteV1Api.MalformedRequest(String.valueOf(e.getMessage()), e);
        }
    }

    /** {@code file} as a plan names it. Its format is the one that says nothing: its ingest's stands. */
    private static DeploymentCommand.DatasetFile handed(Json.Obj file) {
        only(file, "a load's file", "dataset", "name", "size", "digest", "folder", "firstLine");
        String name = text(file, "a load's file", "name");
        String digest = text(file, "a load's file", "digest");
        if (!(file.getOr("size", null) instanceof Json.Num size) || !size.isInteger()) {
            throw new LiteV1Api.MalformedRequest("a load's file names its size, a whole number of bytes: " + name);
        }
        try {
            DataRef ref = new DataRef(DataRef.Namespace.HOST, name, digest, size.longValue(), DataRef.Csv.DEFAULT);
            return file.has("folder") ? new DeploymentCommand.DatasetFile.AsText(ref, text(file, "a load's file", "folder"),
                    firstLine(file))
                    : new DeploymentCommand.DatasetFile.Handed(ref, firstLine(file));
        } catch (IllegalArgumentException e) {
            throw new LiteV1Api.MalformedRequest(String.valueOf(e.getMessage()), e);
        }
    }

    private static @Nullable String firstLine(Json.Obj file) {
        return file.has("firstLine") ? text(file, "a load's file", "firstLine") : null;
    }

    /** What a refresh does at a barrier that does not hold, where it is not refused. */
    private static final String WAIT = "wait";
    private static final String IGNORE = "ignore";

    private static DeploymentCommand.AtItsBarrier atItsBarrier(String said) {
        return switch (said) {
            case WAIT -> DeploymentCommand.AtItsBarrier.WAITS;
            case IGNORE -> DeploymentCommand.AtItsBarrier.IGNORES;
            default -> throw new LiteV1Api.MalformedRequest("a refresh's barrier is " + WAIT + " or " + IGNORE + ", not "
                    + said);
        };
    }

    private static Json.@Nullable Obj attributes(Json.Obj command, String what) {
        return command.has("attributes") ? object(command.get("attributes"), what + "'s attributes") : null;
    }

    private static Set<String> mayBeEmpty(Json.Obj command, String what) {
        return named(command, what, "mayBeEmpty", "datasets'");
    }

    private static Set<String> named(Json.Obj command, String what, String key, String whose) {
        Set<String> names = new LinkedHashSet<>();
        if (command.has(key)) {
            for (Json.Node each : list(command, what, key)) {
                if (!(each instanceof Json.Str name)) {
                    throw new LiteV1Api.MalformedRequest(what + "'s " + key + " is not a list of " + whose + " names");
                }
                names.add(name.value());
            }
        }
        return names;
    }

    private static Json.Obj object(Json.Node value, String what) {
        if (value instanceof Json.Obj o) {
            return o;
        }
        throw new LiteV1Api.MalformedRequest(what + " is not a JSON object");
    }

    private static List<Json.Node> list(Json.Obj o, String what, String key) {
        if (o.getOr(key, null) instanceof Json.Arr list) {
            return list.items();
        }
        throw new LiteV1Api.MalformedRequest(what + " names no list of " + key);
    }

    private static String text(Json.Obj o, String what, String key) {
        if (o.getOr(key, null) instanceof Json.Str text) {
            return text.value();
        }
        throw new LiteV1Api.MalformedRequest(what + " names no " + key + ", a text");
    }

    /** {@code o}'s keys are among {@code keys}, any other refused by name. */
    private static void only(Json.Obj o, String what, String... keys) {
        Set<String> allowed = Set.of(keys);
        for (String key : o.fields().keySet()) {
            if (!allowed.contains(key)) {
                throw new LiteV1Api.MalformedRequest(what + " has no key " + key + " (it holds "
                        + (keys.length == 0 ? "none" : String.join(", ", keys)) + ")");
            }
        }
    }
}
