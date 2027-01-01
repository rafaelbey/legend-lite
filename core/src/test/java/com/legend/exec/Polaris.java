// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.json.Json;
import com.legend.testing.EmbeddedPolaris;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.util.Map;
import java.util.UUID;

/** This test program's own Polaris, whose catalogs keep their tables in folders of the test's. */
public final class Polaris {

    /** Who signs in to it. */
    public static final String ID = EmbeddedPolaris.ID;
    public static final String SECRET = EmbeddedPolaris.SECRET;

    private static final HttpClient HTTP = HttpClient.newHttpClient();

    private Polaris() {
    }

    private static String at() {
        return EmbeddedPolaris.shared().api();
    }

    /** The address of its catalogs. */
    public static String uri() {
        return at() + "/catalog";
    }

    /** The connection {@code name} of a model, to {@code warehouse}: signed in to by who the environment's {@code LAKE_ID}
     *  and {@code LAKE_SECRET} say. */
    static String connection(String name, String warehouse) {
        return connection(name, warehouse, uri());
    }

    /** {@link #connection(String, String)}, by another address of its catalogs. */
    static String connection(String name, String warehouse, String uri) {
        return "RelationalDatabaseConnection " + name + " { store: t::DB; type: Iceberg; specification: Iceberg { uri: '" + uri
                + "'; warehouse: '" + warehouse + "'; }; auth: UserNamePassword { userNameVaultReference: 'LAKE_ID';"
                + " passwordVaultReference: 'LAKE_SECRET'; }; }\n";
    }

    /** What such a model's environment holds. */
    static Map<String, String> environment() {
        return Map.of("LAKE_ID", ID, "LAKE_SECRET", SECRET);
    }

    /** A token of who signs in to it. */
    static String token() throws Exception {
        return Json.parseObject(sent("POST", "/catalog/v1/oauth/tokens", "application/x-www-form-urlencoded",
                "grant_type=client_credentials&client_id=" + ID + "&client_secret=" + SECRET + "&scope=PRINCIPAL_ROLE:ALL", null))
                .getString("access_token");
    }

    /** A new, empty catalog of its own, its tables in {@code folder}: its name. */
    public static String warehouse(Path folder) throws Exception {
        String name = "w" + UUID.randomUUID().toString().substring(0, 8);
        String token = token();
        String root = folder.toUri().toString().replaceAll("/+$", "");
        sent("POST", "/management/v1/catalogs", "application/json", ("{\"catalog\": {\"name\": \"%s\", \"type\": \"INTERNAL\","
                + " \"properties\": {\"default-base-location\": \"%s\"}, \"storageConfigInfo\": {\"storageType\": \"FILE\","
                + " \"allowedLocations\": [\"%s\"]}}}").formatted(name, root, root), token);
        sent("PUT", "/management/v1/catalogs/" + name + "/catalog-roles/catalog_admin/grants", "application/json",
                "{\"grant\": {\"type\": \"catalog\", \"privilege\": \"CATALOG_MANAGE_CONTENT\"}}", token);
        return name;
    }

    private static String sent(String method, String path, String kind, String body,
            @com.legend.base.Nullable String token) throws Exception {
        HttpRequest.Builder asked = HttpRequest.newBuilder(URI.create(at() + path)).header("Content-Type", kind).method(method,
                HttpRequest.BodyPublishers.ofString(body));
        if (token != null) {
            asked.header("Authorization", "Bearer " + token);
        }
        HttpResponse<String> said = HTTP.send(asked.build(), HttpResponse.BodyHandlers.ofString());
        if (said.statusCode() >= 300) {
            throw new IOException(method + " " + path + ": " + said.statusCode() + " " + said.body());
        }
        return said.body();
    }
}
