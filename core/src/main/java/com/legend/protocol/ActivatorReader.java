// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * The function activators read back -- the mirror of {@link ProtocolEmitter}'s {@code functionActivator}
 * (SnowflakeApp, SnowflakeM2MUdf, MemSqlFunction, BigQueryFunction, HostedService, FunctionJar,
 * DeephavenApp): one alphabetical slot sequence, a FUNCTION pointer, ownership, and an optional
 * activation configuration. The NAMELESS deployment-configuration elements (hosted service, BigQuery and
 * MemSql configs) carry no name, package or function on the wire, so no activator record can be read from
 * them: they have no rule here and are refused by name.
 */
final class ActivatorReader {

    private ActivatorReader() {
    }

    /** Each activator's wire {@code _type} and the grammar keyword its record keeps. */
    static final Map<String, String> KINDS = Map.of(
            "snowflakeApp", "SnowflakeApp",
            "snowflakeM2MUdf", "SnowflakeM2MUdf",
            "memSqlFunction", "MemSqlFunction",
            "bigQueryFunction", "BigQueryFunction",
            "hostedService", "HostedService",
            "functionJar", "FunctionJar",
            "DeephavenApp", "DeephavenApp");

    /** The activation configuration's {@code _type} per kind (the kinds whose wire carries one). */
    private static final Map<String, String> CONFIGS = Map.of(
            "SnowflakeApp", "snowflakeDeploymentConfiguration",
            "SnowflakeM2MUdf", "snowflakeM2MUdfDeploymentConfiguration",
            "MemSqlFunction", "memSqlFunctionConfig",
            "BigQueryFunction", "bigQueryFunctionConfig");

    /** The optional string slots, by wire key. */
    private static final List<String> SCALARS = List.of("applicationName", "deploymentSchema", "deploymentStage",
            "description", "documentation", "functionName", "pattern", "permissionScheme", "udfName", "usageRole");

    /** The reader for one activator {@code _type}. */
    static Function<Fields, Protocol.Element> reader(String wireType) {
        String kind = java.util.Objects.requireNonNull(KINDS.get(wireType), wireType);
        return w -> activator(w, kind);
    }

    /** The activation configuration's connection pointer and its span. */
    private record Connection(String connection, @com.legend.base.Nullable SourceInfo span) {
    }

    /** The ownership: a deployment owner's id, or a user list. */
    private record Ownership(@com.legend.base.Nullable String ownerId, @com.legend.base.Nullable List<String> users) {
    }

    private static Protocol.Element activator(Fields w, String kind) {
        boolean hosted = "HostedService".equals(kind);
        boolean actions = false;
        boolean lineage = false;
        boolean storeModel = false;
        Connection connection = null;
        String[] scalars = new String[SCALARS.size()];
        Boolean auto = null;
        Protocol.PElementRef function = null;
        Ownership ownership = null;
        String pkg = null;
        String name = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "actions" -> {
                    w.emptyArray();
                    actions = true;
                }
                case "activationConfiguration" -> {
                    String cfgType = CONFIGS.get(kind);
                    if (cfgType == null) {
                        throw w.refuseValue("a " + kind + " activation configuration (the wire never writes one)");
                    }
                    connection = w.obj(cfg -> configuration(cfg, cfgType));
                }
                // the walker parses generateLineage/storeModel and discards them: the wire always spells false
                case "generateLineage" -> {
                    if (!hosted) {
                        throw w.unknown();
                    }
                    w.constant(false);
                    lineage = true;
                }
                case "storeModel" -> {
                    if (!hosted) {
                        throw w.unknown();
                    }
                    w.constant(false);
                    storeModel = true;
                }
                case "autoActivateUpdates" -> auto = w.bool();
                case "function" -> function = w.obj(ActivatorReader::function);
                case "ownership" -> ownership = w.obj(ActivatorReader::ownership);
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "sourceInformation" -> pos = w.span();
                default -> {
                    int i = SCALARS.indexOf(k);
                    if (i < 0) {
                        throw w.unknown();
                    }
                    scalars[i] = w.str();
                }
            }
        }
        w.need(actions, "actions");
        if (hosted) {
            w.need(lineage, "generateLineage");
            w.need(storeModel, "storeModel");
        }
        // the optional strings in their slots' order
        Map<String, String> written = new LinkedHashMap<>();
        for (int i = 0; i < scalars.length; i++) {
            if (scalars[i] != null) {
                written.put(SCALARS.get(i), scalars[i]);
            }
        }
        Map<String, Boolean> booleans = new LinkedHashMap<>();
        if (auto != null) {
            booleans.put("autoActivateUpdates", auto);
        }
        Protocol.PElementRef fn = w.need(function, "function");
        return new Protocol.PFunctionActivator(w.need(pkg, "package"), w.need(name, "name"), kind,
                w.need(stereotypes, "stereotypes"), w.need(taggedValues, "taggedValues"), written, booleans,
                fn.path(), fn.sourceInformation(), ownership == null ? null : ownership.ownerId(),
                ownership == null ? null : ownership.users(), connection == null ? null : connection.connection(),
                connection == null ? null : connection.span(), pos);
    }

    /** The activation configuration: its kind's {@code _type}, and a connection pointer. */
    private static Connection configuration(Fields cfg, String cfgType) {
        cfg.type(cfgType);
        Connection out = null;
        for (String k; (k = cfg.next()) != null; ) {
            if (!k.equals("activationConnection")) {
                throw cfg.unknown();
            }
            out = cfg.obj(ptr -> {
                ptr.type("connectionPointer");
                String connection = null;
                SourceInfo pos = null;
                for (String f; (f = ptr.next()) != null; ) {
                    switch (f) {
                        case "connection" -> connection = ptr.str();
                        case "sourceInformation" -> pos = ptr.span();
                        default -> throw ptr.unknown();
                    }
                }
                return new Connection(ptr.need(connection, "connection"), pos);
            });
        }
        return cfg.need(out, "activationConnection");
    }

    /** The activated function: a pointer whose {@code type} is always {@code FUNCTION}. */
    private static Protocol.PElementRef function(Fields fn) {
        boolean typed = false;
        String path = null;
        SourceInfo pos = null;
        for (String k; (k = fn.next()) != null; ) {
            switch (k) {
                case "type" -> {
                    fn.constant("FUNCTION");
                    typed = true;
                }
                case "path" -> path = fn.str();
                case "sourceInformation" -> pos = fn.span();
                default -> throw fn.unknown();
            }
        }
        fn.need(typed, "type");
        return new Protocol.PElementRef(fn.need(path, "path"), pos);
    }

    private static Ownership ownership(Fields own) {
        String type = own.type();
        boolean deployment = "DeploymentOwner".equals(type);
        if (!deployment && !"userList".equals(type)) {
            throw own.refuseHere("no reader rule for activator ownership _type '" + type + "'");
        }
        String id = null;
        List<String> users = null;
        for (String k; (k = own.next()) != null; ) {
            if (deployment && k.equals("id")) {
                id = own.str();
            } else if (!deployment && k.equals("users")) {
                users = own.strings();
            } else {
                throw own.unknown();
            }
        }
        // left out, the engine's UserList starts its users empty
        return deployment ? new Ownership(own.need(id, "id"), null)
                : new Ownership(null, users == null ? List.of() : users);
    }
}
