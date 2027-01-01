// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.spec.AppliedProperty;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.Variable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The small tail-section elements read back -- the mirror of {@link TailEmitter}'s {@code text},
 * {@code generationSpecification}, {@code fileGeneration}, {@code deephavenStore},
 * {@code elasticsearch7Store}, {@code MongoDatabase}, {@code externalFormatSchemaSet}, {@code binding},
 * the ServiceStore {@code serviceStore} and the {@code diagram}. The engine serializer's DOUBLED keys
 * ({@code _type}, {@code _pure_protocol_type}) arrive once (a JSON object keeps one of each) and are
 * written twice again by the emitter. Each object is one switch over its fields ({@link Fields}).
 */
final class TailReader {

    private TailReader() {
    }

    static Protocol.Element text(Fields w) {
        String pkg = null;
        String name = null;
        String type = null;
        String content = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "type" -> type = w.str();
                case "content" -> content = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PText(w.need(pkg, "package"), w.need(name, "name"), type, w.need(content, "content"),
                pos);
    }

    static Protocol.Element generationSpecification(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PGenerationNode> nodes = null;
        List<Protocol.PPointer> files = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "generationNodes" -> nodes = w.objects("generation node", TailReader::generationNode);
                case "fileGenerations" -> files = w.objects("file generation pointer", TailReader::fileGenerationPtr);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PGenerationSpecification(w.need(pkg, "package"), w.need(name, "name"),
                w.need(nodes, "generationNodes"), w.need(files, "fileGenerations"), pos);
    }

    private static Protocol.PGenerationNode generationNode(Fields g) {
        String element = null;
        String id = null;
        SourceInfo pos = null;
        for (String k; (k = g.next()) != null; ) {
            switch (k) {
                case "generationElement" -> element = g.str();
                case "id" -> id = g.str();
                case "sourceInformation" -> pos = g.span();
                default -> throw g.unknown();
            }
        }
        // an id left out is the element, as the grammar defaults it; the engine's printer prints no id for either
        // (GenerationGrammarComposerExtension)
        String e = g.need(element, "generationElement");
        return new Protocol.PGenerationNode(e, id == null ? e : id, pos);
    }

    private static Protocol.PPointer fileGenerationPtr(Fields p) {
        boolean type = false;
        String path = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "type" -> {
                    p.constant("FILE_GENERATION");
                    type = true;
                }
                case "path" -> path = p.str();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        p.need(type, "type");
        return new Protocol.PPointer("FILE_GENERATION", p.need(path, "path"), pos);
    }

    static Protocol.Element fileGeneration(Fields w) {
        String pkg = null;
        String name = null;
        String type = null;
        SourceInfo typePos = null;
        String outputPath = null;
        List<String> scope = null;
        List<Protocol.PConfigProperty> properties = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "type" -> type = w.str();
                case "typeSourceInformation" -> typePos = w.span();
                case "generationOutputPath" -> outputPath = w.str();
                case "scopeElements" -> scope = w.strings();
                case "configurationProperties" -> properties = w.objects("configuration property",
                        TailReader::configProperty);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PFileGeneration(w.need(pkg, "package"), w.need(name, "name"), w.need(type, "type"),
                typePos, outputPath, w.need(scope, "scopeElements"), w.need(properties, "configurationProperties"),
                pos);
    }

    private static Protocol.PConfigProperty configProperty(Fields p) {
        String name = null;
        Protocol.PConfigValue value = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "name" -> name = p.str();
                case "value" -> value = configValue(p.value());
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PConfigProperty(p.need(name, "name"), p.need(value, "value"), pos);
    }

    /**
     * A config value as the engine's {@code ConfigurationProperty.ValueDeserializer} reads it, the cursor at it: an
     * integer, a boolean, a list of strings, a map of strings, and anything else as its text -- a string, and also a
     * decimal (its token as written). A {@code null} never reaches that deserializer: the value is Java null. A list
     * or map holding anything but strings the engine refuses.
     */
    private static Protocol.PConfigValue configValue(JsonCursor c) {
        switch (c.kind()) {
            case JsonCursor.STRING -> {
                return new Protocol.PConfigValue.PCString(c.string());
            }
            case JsonCursor.NULL -> {
                c.nul();
                return new Protocol.PConfigValue.PCNull();
            }
            case JsonCursor.NUMBER -> {
                Json.Num n = c.number();
                if (n.isInteger()) {
                    return new Protocol.PConfigValue.PCInteger(n.longValue());
                }
                // the token as written: the engine's getText (the parser keeps every number's token)
                return new Protocol.PConfigValue.PCString(n.token() != null ? n.token()
                        : Double.toString(n.doubleValue()));
            }
            case JsonCursor.TRUE, JsonCursor.FALSE -> {
                return new Protocol.PConfigValue.PCBoolean(c.bool());
            }
            case JsonCursor.ARRAY -> {
                List<String> out = new ArrayList<>();
                c.enterArray();
                while (c.nextItem()) {
                    if (c.kind() != JsonCursor.STRING) {
                        int at = c.offset();
                        throw Fields.refuseAt("a configuration list item that is not a string: " + Fields.abbreviate(c),
                                c, at);
                    }
                    out.add(c.string());
                }
                return new Protocol.PConfigValue.PCStrings(out);
            }
            default -> {
                LinkedHashMap<String, String> out = new LinkedHashMap<>();
                c.enterObject();
                for (String k; (k = c.nextKey()) != null; ) {
                    if (c.kind() != JsonCursor.STRING) {
                        throw Fields.refuseAt("a configuration map value that is not a string: " + k, c, c.offset());
                    }
                    out.put(k, c.string());
                }
                return new Protocol.PConfigValue.PCMap(out);
            }
        }
    }

    // ---------------------------------------------------------------------
    // Stores
    // ---------------------------------------------------------------------

    static Protocol.Element deephavenStore(Fields w) {
        boolean included = false;
        String pkg = null;
        String name = null;
        List<Protocol.PDeephavenDatabase.PDeephavenTable> tables = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "includedStores" -> {
                    w.emptyArray();
                    included = true;
                }
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "tables" -> tables = w.objects("Deephaven table", TailReader::deephavenTable);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(included, "includedStores");
        return new Protocol.PDeephavenDatabase(w.need(pkg, "package"), w.need(name, "name"), w.need(tables, "tables"),
                pos);
    }

    private static Protocol.PDeephavenDatabase.PDeephavenTable deephavenTable(Fields t) {
        String name = null;
        List<Protocol.PDeephavenColumn> columns = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "name" -> name = t.str();
                case "columns" -> columns = t.objects("Deephaven column", TailReader::deephavenColumn);
                default -> throw t.unknown();
            }
        }
        return new Protocol.PDeephavenDatabase.PDeephavenTable(t.need(name, "name"), t.need(columns, "columns"));
    }

    /** A Deephaven column type: its kind, and precision and scale (both or neither). */
    private record DeephavenType(String kind, @com.legend.base.Nullable Integer precision,
            @com.legend.base.Nullable Integer scale) {
    }

    /** A column's type: its {@code _type} (written twice) is the kind; precision and scale come together. */
    private static Protocol.PDeephavenColumn deephavenColumn(Fields c) {
        c.type("column");
        DeephavenType type = null;
        String name = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "type" -> type = c.obj(TailReader::deephavenType);
                case "name" -> name = c.str();
                default -> throw c.unknown();
            }
        }
        DeephavenType t = c.need(type, "type");
        return new Protocol.PDeephavenColumn(c.need(name, "name"), t.kind(), t.precision(), t.scale());
    }

    private static DeephavenType deephavenType(Fields t) {
        String kind = t.type();
        if (kind == null) {
            throw t.refuseHere("a Deephaven column type without its _type");
        }
        Integer precision = null;
        Integer scale = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "precision" -> precision = t.integer();
                case "scale" -> scale = t.integer();
                default -> throw t.unknown();
            }
        }
        if ((precision == null) != (scale == null)) {
            throw Fields.refuse("a Deephaven column with one of precision/scale (the wire writes both or neither)");
        }
        return new DeephavenType(kind, precision, scale);
    }

    static Protocol.Element elasticsearchStore(Fields w) {
        boolean included = false;
        String pkg = null;
        String name = null;
        List<Protocol.PElasticsearch7Cluster.PEsIndex> indices = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "includedStores" -> {
                    w.emptyArray();
                    included = true;
                }
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "indices" -> indices = w.objects("Elasticsearch index", TailReader::esIndex);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(included, "includedStores");
        return new Protocol.PElasticsearch7Cluster(w.need(pkg, "package"), w.need(name, "name"),
                w.need(indices, "indices"), pos);
    }

    private static Protocol.PElasticsearch7Cluster.PEsIndex esIndex(Fields i) {
        String name = null;
        List<Protocol.PElasticsearch7Cluster.PEsProperty> properties = null;
        for (String k; (k = i.next()) != null; ) {
            switch (k) {
                case "indexName" -> name = i.str();
                case "properties" -> properties = i.objects("Elasticsearch index property",
                        TailReader::esIndexProperty);
                default -> throw i.unknown();
            }
        }
        return new Protocol.PElasticsearch7Cluster.PEsIndex(i.need(name, "indexName"),
                i.need(properties, "properties"));
    }

    /** A property and its name: the name ({@code propertyName}) written after it is read first ({@link Fields#hold}). */
    private static Protocol.PElasticsearch7Cluster.PEsProperty esIndexProperty(Fields p) {
        String name = null;
        long held = Fields.NONE;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "propertyName" -> name = p.str();
                case "property" -> held = p.hold();
                default -> throw p.unknown();
            }
        }
        String n = p.need(name, "propertyName");
        if (held == Fields.NONE) {
            throw p.refuseHere(p.where() + " has no 'property'");
        }
        return p.at(held, "property", c -> esProperty(n, c));
    }

    /**
     * {@code {"<wireKey>":{"_pure_protocol_type":..,"fields"?:{..},"properties"?:{..},"type":..}}}, the cursor at it:
     * the one key is the property's wire key; the child maps are keyed by property name (written sorted).
     */
    private static Protocol.PElasticsearch7Cluster.PEsProperty esProperty(String name, JsonCursor c) {
        return Fields.open(c, "Elasticsearch property " + name).read(holder -> {
            String wireKey = holder.next();
            if (wireKey == null) {
                throw holder.refuseHere("an Elasticsearch property holder with 0 keys");
            }
            Protocol.PElasticsearch7Cluster.PEsProperty out = holder.obj(body -> esBody(name, wireKey, body));
            if (holder.next() != null) {
                throw holder.refuseHere("an Elasticsearch property holder with more than one key");
            }
            return out;
        });
    }

    private static Protocol.PElasticsearch7Cluster.PEsProperty esBody(String name, String wireKey, Fields body) {
        String protocolType = null;
        List<Protocol.PElasticsearch7Cluster.PEsProperty> fields = null;
        List<Protocol.PElasticsearch7Cluster.PEsProperty> children = null;
        String type = null;
        for (String k; (k = body.next()) != null; ) {
            switch (k) {
                case "_pure_protocol_type" -> protocolType = body.str();
                case "fields" -> fields = body.obj(TailReader::esChildren);
                case "properties" -> children = body.obj(TailReader::esChildren);
                case "type" -> type = body.str();
                default -> throw body.unknown();
            }
        }
        return new Protocol.PElasticsearch7Cluster.PEsProperty(name, wireKey,
                body.need(protocolType, "_pure_protocol_type"), body.need(type, "type"), fields, children);
    }

    private static List<Protocol.PElasticsearch7Cluster.PEsProperty> esChildren(Fields m) {
        Map<String, Protocol.PElasticsearch7Cluster.PEsProperty> out = new LinkedHashMap<>();
        for (String child; (child = m.next()) != null; ) {
            out.put(child, esProperty(child, m.value()));
        }
        return new ArrayList<>(out.values());
    }

    /**
     * {@code _type:"ingestDefinition"}: the writer's inverse, and Legend's own JSON as legend-studio's round-trip
     * fixtures hold it (LITE-DESIGN-lakehouse). Legend's older owner spelling, a bare {@code appDirDeployment}, and test
     * suites are refused by name: lite writes neither yet.
     */
    static Protocol.Element ingest(Fields w) {
        Protocol.PIngestOwner owner = null;
        String group = null;
        Protocol.PIngestReadMode readMode = null;
        Protocol.PIngestSchedule schedule = null;
        WriteMode writeMode = WriteMode.UNSAID;
        Boolean autoTrigger = null;
        com.legend.protocol.spec.LambdaFunction barrier = null;
        String batchAttributesType = null;
        String pkg = null;
        String name = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        List<Protocol.PIngestDataset> datasets = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "appDirDeployment" ->
                        throw Fields.refuse("an ingest's older owner, 'appDirDeployment': lite reads 'owner'");
                case "testSuites" -> throw Fields.refuse("an ingest's test suites: lite does not read them yet");
                case "owner" -> owner = w.obj(TailReader::ingestOwner);
                case "datasetGroup" -> group = w.str();
                case "readMode" -> readMode = w.obj(TailReader::ingestReadMode);
                case "schedule" -> schedule = w.obj(TailReader::ingestSchedule);
                case "writeMode" -> writeMode = w.obj(TailReader::ingestWriteMode);
                case "autoTrigger" -> autoTrigger = w.bool();
                case "barrier" -> barrier = ProtocolReader.lambda(w.value());
                case "batchAttributesType" -> batchAttributesType = w.str();
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "datasets" -> datasets = w.objects("ingest dataset", TailReader::ingestDataset);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        // what the text refuses of an ingest's shape, the JSON refuses too (parser.section.LakehouseSectionGrammar): a
        // schedule is a pull's, a Snapshot; an ingest declares a dataset, each once
        if (schedule != null && (readMode == null || !readMode.kind().equals("Snapshot"))) {
            throw Fields.refuse("an ingest's schedule on " + (readMode == null ? "no read mode" : "a " + readMode.kind()
                    + " read mode") + ": a pull's schedule runs a query for the whole set each time (Snapshot)");
        }
        List<Protocol.PIngestDataset> all = w.need(datasets, "datasets");
        if (all.isEmpty()) {
            throw Fields.refuse("an ingest that declares no dataset");
        }
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Protocol.PIngestDataset d : all) {
            if (!names.add(d.name())) {
                throw Fields.refuse("an ingest's dataset '" + d.name() + "' declared twice");
            }
        }
        return new Protocol.PIngest(w.need(pkg, "package"), w.need(name, "name"), DomainReader.orEmpty(stereotypes),
                DomainReader.orEmpty(taggedValues), readMode, schedule, owner, group, writeMode.word(),
                writeMode.time(), autoTrigger,
                barrier, batchAttributesType, all, pos);
    }

    private static Protocol.PIngestOwner ingestOwner(Fields o) {
        o.type("appDir");
        String production = null;
        String prodParallel = null;
        for (String k; (k = o.next()) != null; ) {
            switch (k) {
                case "production" -> production = o.obj(TailReader::appDirNode);
                case "prodParallel" -> prodParallel = o.obj(TailReader::appDirNode);
                default -> throw o.unknown();
            }
        }
        return new Protocol.PIngestOwner(o.need(production, "production"), prodParallel);
    }

    /** {@code _type:"lakehouseDeployment"}: the writer's inverse (lite's own). */
    static Protocol.Element deployment(Fields w) {
        List<Protocol.PDeploymentSource> sources = null;
        Protocol.PDeploymentTarget live = null;
        Protocol.PDeploymentTarget history = null;
        String pkg = null;
        String name = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        List<String> deploys = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "sources" -> sources = w.objects("deployment source", TailReader::deploymentSource);
                case "live" -> live = w.obj(TailReader::deploymentTarget);
                case "history" -> history = w.obj(TailReader::deploymentTarget);
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "deploys" -> deploys = w.strings();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        // what the text refuses, the JSON refuses too: a deployment says what it deploys, on a target
        List<String> deployed = w.need(deploys, "deploys");
        if (live == null && history == null) {
            throw Fields.refuse("a deployment that names no target ('live', 'history')");
        }
        return new Protocol.PDeployment(w.need(pkg, "package"), w.need(name, "name"),
                DomainReader.orEmpty(stereotypes), DomainReader.orEmpty(taggedValues), deployed,
                w.need(sources, "sources"), live, history, pos);
    }

    private static Protocol.PDeploymentSource deploymentSource(Fields s) {
        String connection = null;
        List<String> stores = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "connection" -> connection = s.str();
                case "stores" -> stores = s.strings();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PDeploymentSource(s.need(connection, "connection"), s.need(stores, "stores"));
    }

    /** Upstream's data product fields lite does not carry yet, refused by name. */
    private static final java.util.Set<String> DATA_PRODUCT_NOT_CARRIED = java.util.Set.of("icon", "nativeModelAccess",
            "supportInfo", "type", "sampleValues", "operationalMetadata", "owner", "testSuites",
            "prodDataProductOverride");

    /** {@code _type:"dataProduct"}: upstream's (legend-studio {@code V1_DataProductSerializationHelper.ts}), the part
     *  lite carries; a list upstream leaves out when empty is read as empty. */
    static Protocol.Element dataProduct(Fields w) {
        List<Protocol.PAccessPointGroup> groups = null;
        String pkg = null;
        String name = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        String title = null;
        String description = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "accessPointGroups" -> groups = w.objects("access point group", TailReader::accessPointGroup);
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "title" -> title = w.str();
                case "description" -> description = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> {
                    if (DATA_PRODUCT_NOT_CARRIED.contains(k)) {
                        throw Fields.refuse("a data product's '" + k + "': lite does not carry it yet");
                    }
                    throw w.unknown();
                }
            }
        }
        return new Protocol.PDataProduct(w.need(pkg, "package"), w.need(name, "name"),
                DomainReader.orEmpty(stereotypes), DomainReader.orEmpty(taggedValues), title, description,
                w.need(groups, "accessPointGroups"), pos);
    }

    private static Protocol.PAccessPointGroup accessPointGroup(Fields g) {
        String type = g.type();
        boolean model = "modelAccessPointGroup".equals(type);
        if (!model && !"defaultAccessPointGroup".equals(type)) {
            throw Fields.refuse("an access point group '" + type + "' (defaultAccessPointGroup,"
                    + " modelAccessPointGroup)");
        }
        String mapping = null;
        List<Protocol.PLakehouseAccessPoint> points = null;
        String id = null;
        String description = null;
        List<Protocol.PStereotype> stereotypes = null;
        for (String k; (k = g.next()) != null; ) {
            switch (k) {
                case "featuredElements", "diagrams", "secureViews", "targets", "title" -> {
                    // upstream's lists lite does not carry: read when written empty, refused by name otherwise
                    if (g.kind() != JsonCursor.ARRAY || g.count() > 0) {
                        throw Fields.refuse("an access point group's '" + k + "': lite does not carry it yet");
                    }
                    g.skip();
                }
                case "mapping" -> mapping = g.obj(TailReader::mappingPath);
                case "accessPoints" -> points = g.objects("access point", TailReader::lakehouseAccessPoint);
                case "id" -> id = g.str();
                case "description" -> description = g.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(g);
                default -> throw g.unknown();
            }
        }
        if (model) {
            g.need(mapping, "mapping");
        } else if (mapping != null) {
            throw Fields.refuse("access point group has a field no reader rule takes: 'mapping'");
        }
        return new Protocol.PAccessPointGroup(g.need(id, "id"), description, DomainReader.orEmpty(stereotypes),
                mapping, g.need(points, "accessPoints"));
    }

    /** A model access point group's mapping, {@code {path}}: its path. */
    private static String mappingPath(Fields m) {
        String path = null;
        for (String k; (k = m.next()) != null; ) {
            if (k.equals("path")) {
                path = m.str();
            } else {
                throw m.unknown();
            }
        }
        return m.need(path, "path");
    }

    private static Protocol.PLakehouseAccessPoint lakehouseAccessPoint(Fields a) {
        String type = a.type();
        if (!"lakehouseAccessPoint".equals(type)) {
            throw Fields.refuse("an access point '" + type + "': lite carries lakehouse access points");
        }
        String id = null;
        String description = null;
        String targetEnvironment = null;
        String classification = null;
        com.legend.protocol.spec.LambdaFunction func = null;
        boolean reproducible = false;
        for (String k; (k = a.next()) != null; ) {
            switch (k) {
                case "title" -> throw Fields.refuse("an access point's 'title': lite does not carry it yet");
                case "stereotypes" -> {
                    if (a.kind() != JsonCursor.ARRAY || a.count() > 0) {
                        throw Fields.refuse("an access point's stereotypes: lite does not carry them yet");
                    }
                    a.skip();
                }
                case "reproducible" -> reproducible = a.bool();
                case "id" -> id = a.str();
                case "description" -> description = a.str();
                case "targetEnvironment" -> targetEnvironment = a.str();
                case "classification" -> classification = a.str();
                case "func" -> func = ProtocolReader.lambda(a.value());
                default -> throw a.unknown();
            }
        }
        return new Protocol.PLakehouseAccessPoint(a.need(id, "id"), description, targetEnvironment, classification,
                a.need(func, "func"), reproducible);
    }

    private static Protocol.PDeploymentTarget deploymentTarget(Fields t) {
        String connection = null;
        Protocol.PTableFormat format = null;
        Protocol.PTableCatalog catalog = null;
        List<Protocol.PKeep> keep = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "catalog" -> catalog = t.obj(TailReader::tableCatalog);
                case "connection" -> connection = t.str();
                case "format" -> {
                    String word = t.str();
                    format = Protocol.PTableFormat.of(word);
                    if (format == null) {
                        throw Fields.refuse("a table format '" + word + "' (Iceberg)");
                    }
                }
                case "keep" -> keep = t.objects("keep", TailReader::keep);
                default -> throw t.unknown();
            }
        }
        if (catalog != null && format == null) {
            throw Fields.refuse("a target's catalog without the format of its tables");
        }
        return new Protocol.PDeploymentTarget(t.need(connection, "connection"), format, catalog, t.need(keep, "keep"));
    }

    private static Protocol.PTableCatalog tableCatalog(Fields c) {
        String connection = null;
        String namespace = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "connection" -> connection = c.str();
                case "namespace" -> namespace = c.str();
                default -> throw c.unknown();
            }
        }
        return new Protocol.PTableCatalog(c.need(connection, "connection"), c.need(namespace, "namespace"));
    }

    private static Protocol.PKeep keep(Fields k) {
        String scope = null;
        Protocol.PKeepRule rule = null;
        for (String f; (f = k.next()) != null; ) {
            switch (f) {
                case "scope" -> scope = k.str();
                case "rule" -> rule = k.obj(TailReader::keepRule);
                default -> throw k.unknown();
            }
        }
        return new Protocol.PKeep(k.need(scope, "scope"), k.need(rule, "rule"));
    }

    private static Protocol.PKeepRule keepRule(Fields r) {
        String type = r.type();
        Long rows = null;
        String duration = null;
        for (String k; (k = r.next()) != null; ) {
            switch (type == null ? "" : type + "." + k) {
                case "LastRows.rows" -> rows = r.lng();
                case "Last.duration" -> duration = r.str();
                default -> {
                    if (type == null || !java.util.Set.of("LastRows", "Last", "All", "Current", "Versions").contains(type)) {
                        throw Fields.refuse("a keep rule '" + type + "' (LastRows, Last, All, Current, Versions)");
                    }
                    throw r.unknown();
                }
            }
        }
        return switch (type == null ? "" : type) {
            case "LastRows" -> new Protocol.PKeepRows(r.need(rows, "rows"));
            case "Last" -> new Protocol.PKeepFor(r.need(duration, "duration"));
            case "All" -> new Protocol.PKeepAll();
            case "Current" -> new Protocol.PKeepCurrent();
            case "Versions" -> new Protocol.PKeepVersions();
            default -> throw Fields.refuse("a keep rule '" + type + "' (LastRows, Last, All, Current, Versions)");
        };
    }

    private static String appDirNode(Fields n) {
        boolean level = false;
        Long appDirId = null;
        for (String k; (k = n.next()) != null; ) {
            switch (k) {
                case "level" -> {
                    n.constant("DEPLOYMENT");
                    level = true;
                }
                case "appDirId" -> appDirId = n.lng();
                default -> throw n.unknown();
            }
        }
        n.need(level, "level");
        String id = String.valueOf(n.need(appDirId, "appDirId"));
        if (!IngestWords.isAppDirId(id)) {
            throw Fields.refuse("an application directory id is a positive number, not " + id);
        }
        return id;
    }

    private static Protocol.PIngestReadMode ingestReadMode(Fields r) {
        String written = r.type();
        String type = written == null ? "" : written;
        String retired = IngestWords.RETIRED_READ_MODES.get(type);
        if (retired != null) {
            throw Fields.refuse(retired);
        }
        if (!IngestWords.READ_MODES.contains(type)) {
            throw Fields.refuse("an ingest's read mode '" + type + "' (Snapshot, Delta)");
        }
        Protocol.PIngestFormat format = null;
        Protocol.PIngestDeleteIndicator delete = null;
        for (String k; (k = r.next()) != null; ) {
            switch (k) {
                case "format" -> format = r.obj(TailReader::ingestFormat);
                case "deleteIndicator" -> {
                    if (!type.equals("Delta")) {
                        throw Fields.refuse("a delete indicator on a " + type
                                + " read mode: it marks a delta's deletes");
                    }
                    delete = r.obj(TailReader::deleteIndicator);
                }
                default -> throw r.unknown();
            }
        }
        return new Protocol.PIngestReadMode(type, format, delete);
    }

    /** A read mode's format: its word, of a CSV file how it is laid out and how it writes its dates and times, and of a
     *  Parquet file how it is scanned. A setting lite does not read yet is refused by name where it is said: left out,
     *  or null, it says nothing. */
    private static Protocol.PIngestFormat ingestFormat(Fields f) {
        String written = f.type();
        if (written == null || !IngestWords.FORMATS.contains(written)) {
            throw Fields.refuse("an ingest's format '" + written + "' (CSV, Parquet, JSON, Avro)");
        }
        String date = null;
        String timestamp = null;
        String zone = null;
        String field = null;
        String record = null;
        Long header = null;
        Boolean parse = null;
        String quote = null;
        String escape = null;
        Boolean replace = null;
        Boolean vectorized = null;
        List<Protocol.PIngestColumnOverride> overrides = List.of();
        for (String k; (k = f.next()) != null; ) {
            if (written.equals("Parquet")) {
                switch (k) {
                    case "useVectorizedScanner" -> vectorized = said(f) ? (Boolean) f.bool() : null;
                    case "replaceInvalidCharacters" -> replace = said(f) ? (Boolean) f.bool() : null;
                    default -> throw f.unknown();
                }
                continue;
            }
            if (!written.equals("CSV")) {
                throw f.unknown();
            }
            switch (k) {
                case "dateFormat" -> date = f.strOrNull();
                case "timestampFormat" -> timestamp = f.strOrNull();
                case "timeZone" -> zone = f.strOrNull();
                case "fieldDelimiter" -> field = f.strOrNull();
                case "recordDelimiter" -> record = f.strOrNull();
                case "quoteCharacter" -> quote = f.strOrNull();
                case "escapeCharacter" -> escape = f.strOrNull();
                case "headerRowsToSkipCount" -> header = said(f) ? (Long) f.lng() : null;
                case "parseHeader" -> parse = said(f) ? (Boolean) f.bool() : null;
                case "replaceInvalidCharacters" -> replace = said(f) ? (Boolean) f.bool() : null;
                case "columnOverrides" -> overrides = f.objects("an ingest's column override", TailReader::columnOverride);
                default -> {
                    if (!IngestWords.CSV_SETTINGS_UNREAD.contains(k)) {
                        throw f.unknown();
                    }
                    if (said(f)) {
                        throw Fields.refuse("the CSV setting " + k + ": lite does not read it yet");
                    }
                }
            }
        }
        if (header != null && header < 0) {
            throw Fields.refuse("a CSV format's headerRowsToSkipCount of " + header + ": a file has 0 or more");
        }
        if (written.equals("Parquet")) {
            return new Protocol.PIngestFormat(written, Protocol.PIngestLayout.UNSAID, new Protocol.PIngestTimes(null, null,
                    null), List.of(), new Protocol.PIngestScan(vectorized, replace));
        }
        return new Protocol.PIngestFormat(written, new Protocol.PIngestLayout(field, record, header, parse, quote, escape,
                replace), new Protocol.PIngestTimes(date, timestamp, zone), overrides);
    }

    /** Whether the field at hand says something: a null, which says nothing, is read past. */
    private static boolean said(Fields f) {
        if (f.isNull()) {
            f.strOrNull();
            return false;
        }
        return true;
    }

    private static Protocol.PIngestColumnOverride columnOverride(Fields o) {
        String column = null;
        String date = null;
        String timestamp = null;
        String zone = null;
        for (String k; (k = o.next()) != null; ) {
            switch (k) {
                case "column" -> column = o.str();
                case "dateFormat" -> date = o.strOrNull();
                case "timestampFormat" -> timestamp = o.strOrNull();
                case "timeZone" -> zone = o.strOrNull();
                default -> throw o.unknown();
            }
        }
        return new Protocol.PIngestColumnOverride(o.need(column, "column"),
                new Protocol.PIngestTimes(date, timestamp, zone));
    }

    private static Protocol.PIngestDeleteIndicator deleteIndicator(Fields d) {
        String field = null;
        List<String> values = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "deleteField" -> field = d.str();
                case "deleteValues" -> values = d.strings();
                default -> throw d.unknown();
            }
        }
        List<String> deletes = d.need(values, "deleteValues");
        if (deletes.isEmpty()) {
            throw Fields.refuse("a delete indicator with no value");
        }
        return new Protocol.PIngestDeleteIndicator(d.need(field, "deleteField"), deletes);
    }

    private static Protocol.PIngestSchedule ingestSchedule(Fields s) {
        String kind = s.type();
        String time = null;
        String zone = null;
        String period = null;
        for (String k; (k = s.next()) != null; ) {
            switch (kind == null ? "" : kind + "." + k) {
                case "Daily.time" -> time = s.str();
                case "Daily.timeZone" -> zone = s.str();
                case "Every.period" -> period = s.str();
                default -> {
                    if (!"Daily".equals(kind) && !"Every".equals(kind)) {
                        throw Fields.refuse("an ingest's pull schedule '" + kind + "' (Daily, Every)");
                    }
                    throw s.unknown();
                }
            }
        }
        return switch (kind == null ? "" : kind) {
            case "Daily" -> {
                String at = s.need(time, "time");
                String in = s.need(zone, "timeZone");
                if (!IngestWords.isTimeOfDay(at) || !IngestWords.isZone(in)) {
                    throw Fields.refuse("a daily pull at '" + at + "' in '" + in + "' (HH:MM in a named zone)");
                }
                yield new Protocol.PIngestDaily(at, in);
            }
            case "Every" -> {
                String every = s.need(period, "period");
                if (!IngestWords.isDuration(every)) {
                    throw Fields.refuse("a pull every '" + every + "' (an ISO 8601 duration)");
                }
                yield new Protocol.PIngestEvery(every);
            }
            default -> throw Fields.refuse("an ingest's pull schedule '" + kind + "' (Daily, Every)");
        };
    }

    /** A write mode: its word, and what it says of the dates a row holds for. */
    private record WriteMode(@com.legend.base.Nullable String word,
            Protocol.@com.legend.base.Nullable PIngestBusinessTime time) {
        private static final WriteMode UNSAID = new WriteMode(null, null);

        /** What a dataset says of those dates that names {@code field} beside this write mode. */
        Protocol.@com.legend.base.Nullable PIngestBusinessTime with(@com.legend.base.Nullable String field) {
            if (field == null || time == null) {
                return field == null ? time : new Protocol.PIngestBusinessTime(field, null, null);
            }
            if (time.field() != null && !time.field().equals(field)) {
                throw Fields.refuse("a dataset with two business temporal fields, '" + field + "' and its write mode's '"
                        + time.field() + "'");
            }
            return new Protocol.PIngestBusinessTime(field, time.passThrough(), time.coalesceTimelineMode());
        }
    }

    private static WriteMode ingestWriteMode(Fields m) {
        String type = m.type();
        if ("latest_by_key".equals(type)) {
            throw Fields.refuse(IngestWords.RETIRED_LATEST_BY_KEY);
        }
        if (type == null || IngestWords.writeModeWord(type) == null) {
            throw Fields.refuse("an ingest's write mode '" + type
                    + "' (append_only, batch_milestoned, batch_milestoned_business_temporal)");
        }
        String field = null;
        Protocol.PIngestPassThrough passThrough = null;
        String coalesce = null;
        for (String k; (k = m.next()) != null; ) {
            if (!type.equals(IngestWords.BUSINESS_TEMPORAL)) {
                throw m.unknown();
            }
            switch (k) {
                case "businessTemporalField" -> field = m.str();
                case "temporalPassThrough" -> passThrough = m.obj(TailReader::passThrough);
                case "coalesceTimelineMode" -> {
                    coalesce = m.str();
                    if (!IngestWords.COALESCE_MODES.contains(coalesce)) {
                        throw Fields.refuse("an ingest's coalesceTimelineMode '" + coalesce + "' ("
                                + String.join(", ", IngestWords.COALESCE_MODES) + ")");
                    }
                }
                default -> throw m.unknown();
            }
        }
        return new WriteMode(type, field == null && passThrough == null && coalesce == null ? null
                : new Protocol.PIngestBusinessTime(field, passThrough, coalesce));
    }

    private static Protocol.PIngestPassThrough passThrough(Fields p) {
        String from = null;
        String thru = null;
        boolean unchecked = false;
        com.legend.protocol.spec.ValueSpecification infinity = null;
        String cutoff = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "lakeFrom" -> from = p.str();
                case "lakeThru" -> thru = p.str();
                case "disableBusinessTimelineValidation" -> unchecked = p.bool();
                case "infinityDate" -> infinity = ProtocolReader.valueSpec(p.value());
                case "lakeThruInfinityCutoff" -> cutoff = p.str();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PIngestPassThrough(p.need(from, "lakeFrom"), p.need(thru, "lakeThru"), unchecked, infinity,
                cutoff);
    }

    private static Protocol.PIngestDataset ingestDataset(Fields d) {
        String privacy = null;
        Protocol.PIngestRetention retention = null;
        Protocol.PIngestSource source = null;
        String name = null;
        List<String> primaryKey = null;
        WriteMode writeMode = WriteMode.UNSAID;
        String businessTemporalField = null;
        List<String> ingestPartition = null;
        List<String> layoutPartition = null;
        List<String> layoutCluster = null;
        List<Protocol.PIngestPreprocessor> preprocessors = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "preprocessors" -> preprocessors = d.objects("ingest preprocessor", TailReader::ingestPreprocessor);
                case "privacyClassification" -> privacy = d.obj(TailReader::sensitivity);
                case "retention" -> retention = d.obj(TailReader::ingestRetention);
                case "source" -> source = d.obj(TailReader::ingestSource);
                case "name" -> name = d.str();
                case "primaryKey" -> primaryKey = d.strings();
                case "writeMode" -> writeMode = d.obj(TailReader::ingestWriteMode);
                case "businessTemporalField" -> businessTemporalField = d.str();
                case "ingestPartitionColumns" -> ingestPartition = columns(d);
                case "storageLayoutPartitionColumns" -> layoutPartition = columns(d);
                case "storageLayoutClusterColumns" -> layoutCluster = columns(d);
                default -> throw d.unknown();
            }
        }
        return new Protocol.PIngestDataset(d.need(name, "name"), d.need(primaryKey, "primaryKey"),
                d.need(source, "source"), writeMode.word(), writeMode.with(businessTemporalField), retention, privacy, DomainReader.orEmpty(ingestPartition),
                DomainReader.orEmpty(layoutPartition), DomainReader.orEmpty(layoutCluster),
                DomainReader.orEmpty(preprocessors), null);
    }

    /** A dataset's columns, each by the function that reads it, {@code x|$x.NAME}, or by its name alone, as the spec first
     *  had them. */
    private static List<String> columns(Fields d) {
        return d.list(c -> c.kind() == JsonCursor.STRING ? c.string() : columnRead(ProtocolReader.lambda(c)));
    }

    private static String columnRead(LambdaFunction f) {
        if (f.parameters().size() == 1 && f.body().size() == 1 && f.body().getFirst() instanceof AppliedProperty p
                && p.receiver() instanceof Variable v && v.name().equals(f.parameters().getFirst().name())) {
            return p.property();
        }
        throw Fields.refuse("a dataset's partition by a function that does more than read a column (x|$x.DAY): lite does"
                + " not read it yet");
    }

    /** What is done to a delivery as it lands, {@code {_type}}; of the one that takes the highest version,
     *  {@code {versionField, requireIncreasingVersion}}, each of which may be left out or null. */
    private static Protocol.PIngestPreprocessor ingestPreprocessor(Fields p) {
        String type = p.type();
        if (type == null || !IngestWords.PREPROCESSORS.contains(type)) {
            throw Fields.refuse("the ingest preprocessor " + type + ": lite does not read it yet");
        }
        String field = null;
        boolean increasing = false;
        for (String k; (k = p.next()) != null; ) {
            if (!type.equals(IngestWords.TAKE_MAX_VERSION_FIELD_RECORD)) {
                throw p.unknown();
            }
            switch (k) {
                case "versionField" -> field = p.strOrNull();
                case "requireIncreasingVersion" -> increasing = said(p) && p.bool();
                default -> throw p.unknown();
            }
        }
        return switch (type) {
            case IngestWords.OVERWRITE_ON_SNAPSHOT -> new Protocol.PIngestOverwriteOnSnapshot();
            case IngestWords.FILTER_OUT_EXACT_DUPLICATE_RECORDS -> new Protocol.PIngestFilterOutExactDuplicateRecords();
            case IngestWords.TAKE_MAX_VERSION_FIELD_RECORD -> new Protocol.PIngestTakeMaxVersionFieldRecord(field, increasing);
            case IngestWords.TRIM_LEADING_WHITESPACE -> new Protocol.PIngestTrimLeadingWhitespace();
            case IngestWords.TRIM_TRAILING_WHITESPACE -> new Protocol.PIngestTrimTrailingWhitespace();
            default -> throw new IllegalStateException("a preprocessor lite reads has no record: " + type);
        };
    }

    /** A dataset's privacy classification, {@code {sensitivity}}: its word. */
    private static String sensitivity(Fields p) {
        String sensitivity = null;
        for (String k; (k = p.next()) != null; ) {
            if (k.equals("sensitivity")) {
                sensitivity = p.str();
            } else {
                throw p.unknown();
            }
        }
        return p.need(sensitivity, "sensitivity");
    }

    private static Protocol.PIngestRetention ingestRetention(Fields r) {
        String type = r.type();
        String duration = null;
        Long rows = null;
        for (String k; (k = r.next()) != null; ) {
            switch (type == null ? "" : type + "." + k) {
                case "Last.duration" -> duration = r.str();
                case "LastRows.rows" -> rows = r.lng();
                default -> {
                    if (!"Last".equals(type) && !"LastRows".equals(type)) {
                        throw Fields.refuse("an ingest dataset's retention '" + type + "' (Last, LastRows)");
                    }
                    throw r.unknown();
                }
            }
        }
        return switch (type == null ? "" : type) {
            case "Last" -> {
                String last = r.need(duration, "duration");
                if (!IngestWords.isDuration(last)) {
                    throw Fields.refuse("a retention of '" + last + "' (an ISO 8601 duration)");
                }
                yield new Protocol.PIngestLast(last);
            }
            case "LastRows" -> {
                long n = r.need(rows, "rows");
                if (n <= 0) {
                    throw Fields.refuse("a retention of " + n + " rows");
                }
                yield new Protocol.PIngestLastRows(n);
            }
            default -> throw Fields.refuse("an ingest dataset's retention '" + type + "' (Last, LastRows)");
        };
    }

    private static Protocol.PIngestSource ingestSource(Fields s) {
        String type = s.type();
        List<TypeExpression.Column> columns = null;
        com.legend.protocol.spec.LambdaFunction function = null;
        for (String k; (k = s.next()) != null; ) {
            switch (type == null ? "" : type + "." + k) {
                case "serializedSource.schema" -> columns = s.obj(TailReader::ingestSchema);
                case "FunctionSource.function" -> function = ProtocolReader.lambda(s.value());
                default -> {
                    if (!"serializedSource".equals(type) && !"FunctionSource".equals(type)) {
                        throw Fields.refuse("an ingest dataset's source '" + type
                                + "' (serializedSource, FunctionSource)");
                    }
                    throw s.unknown();
                }
            }
        }
        return switch (type == null ? "" : type) {
            case "serializedSource" -> new Protocol.PIngestColumns(s.need(columns, "schema"));
            case "FunctionSource" -> new Protocol.PIngestFunction(s.need(function, "function"));
            default -> throw Fields.refuse("an ingest dataset's source '" + type
                    + "' (serializedSource, FunctionSource)");
        };
    }

    /** A serialized source's schema, {@code {_type: relationType, columns}}: its columns. */
    private static List<TypeExpression.Column> ingestSchema(Fields schema) {
        schema.type("relationType");
        List<TypeExpression.Column> columns = null;
        for (String k; (k = schema.next()) != null; ) {
            if (k.equals("columns")) {
                columns = schema.objects("ingest column", TailReader::ingestColumn);
            } else {
                throw schema.unknown();
            }
        }
        return schema.need(columns, "columns");
    }

    private static TypeExpression.Column ingestColumn(Fields c) {
        String name = null;
        TypeExpression type = null;
        Multiplicity multiplicity = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "name" -> name = c.str();
                case "genericType" -> type = ProtocolReader.genericType(c.value());
                case "multiplicity" -> multiplicity = ProtocolReader.multiplicity(c.value());
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new TypeExpression.Column(c.need(name, "name"), c.need(type, "genericType"),
                c.need(multiplicity, "multiplicity"), pos);
    }

    static Protocol.Element mongoDatabase(Fields w) {
        boolean included = false;
        boolean views = false;
        String pkg = null;
        String name = null;
        List<Protocol.PMongoDatabase.PMongoCollection> collections = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "includedStores" -> {
                    w.emptyArray();
                    included = true;
                }
                case "views" -> {
                    w.emptyArray();
                    views = true;
                }
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "collections" -> collections = w.objects("MongoDB collection", TailReader::mongoCollection);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(included, "includedStores");
        w.need(views, "views");
        return new Protocol.PMongoDatabase(w.need(pkg, "package"), w.need(name, "name"),
                w.need(collections, "collections"), pos);
    }

    /** A collection's validator: its action, level and schema. */
    private record Validator(String action, String level, Protocol.PBsonSchema schema) {
    }

    private static Protocol.PMongoDatabase.PMongoCollection mongoCollection(Fields c) {
        Validator validator = null;
        String name = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "validator" -> validator = c.obj(TailReader::validator);
                case "name" -> name = c.str();
                default -> throw c.unknown();
            }
        }
        Validator v = c.need(validator, "validator");
        return new Protocol.PMongoDatabase.PMongoCollection(c.need(name, "name"), v.level(), v.action(), v.schema());
    }

    private static Validator validator(Fields v) {
        String action = null;
        String level = null;
        Protocol.PBsonSchema schema = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "validationAction" -> action = v.str();
                case "validationLevel" -> level = v.str();
                case "validatorExpression" -> schema = v.obj(TailReader::validatorExpression);
                default -> throw v.unknown();
            }
        }
        return new Validator(v.need(action, "validationAction"), v.need(level, "validationLevel"),
                v.need(schema, "validatorExpression"));
    }

    private static Protocol.PBsonSchema validatorExpression(Fields e) {
        e.type("jsonSchemaExpression");
        Protocol.PBsonSchema schema = null;
        for (String k; (k = e.next()) != null; ) {
            if (k.equals("schemaExpression")) {
                schema = bson(e.value());
            } else {
                throw e.unknown();
            }
        }
        return e.need(schema, "schemaExpression");
    }

    /** The fields every BSON schema node writes empty ({@code _enum} .. {@code oneOf}), and an array's two
     *  constants, each a bit of what was seen. */
    private static final int ENUM = 1;
    private static final int ALL_OF = 2;
    private static final int ANY_OF = 4;
    private static final int ONE_OF = 8;
    private static final int ADDITIONAL_ITEMS = 16;
    private static final int UNIQUE_ITEMS = 32;

    /** A BSON schema node, the cursor at it: object kinds carry properties/required/title; arrays carry their
     *  defaults. */
    private static Protocol.PBsonSchema bson(JsonCursor c) {
        Fields s = Fields.open(c, "BSON schema");
        String type = s.type();
        if (type == null) {
            throw s.refuseHere("a BSON schema node without its _type");
        }
        boolean object = "schema".equals(type) || "objectType".equals(type);
        boolean array = "arrayType".equals(type);
        return s.read(x -> {
            int seen = 0;
            Boolean additional = null;
            List<Map.Entry<String, Protocol.PBsonSchema>> properties = null;
            List<String> required = null;
            String title = null;
            String description = null;
            Long minLength = null;
            Long maxLength = null;
            List<Protocol.PBsonSchema> items = null;
            for (String k; (k = x.next()) != null; ) {
                switch (k) {
                    case "_enum" -> seen |= empty(x, ENUM);
                    case "allOf" -> seen |= empty(x, ALL_OF);
                    case "anyOf" -> seen |= empty(x, ANY_OF);
                    case "oneOf" -> seen |= empty(x, ONE_OF);
                    case "additionalItemsAllowed" -> seen |= constantFalse(x, array, ADDITIONAL_ITEMS);
                    case "uniqueItems" -> seen |= constantFalse(x, array, UNIQUE_ITEMS);
                    case "additionalPropertiesAllowed" -> {
                        if (!object) {
                            throw x.unknown();
                        }
                        additional = x.bool();
                    }
                    case "properties" -> {
                        if (!object) {
                            throw x.unknown();
                        }
                        properties = x.objects("BSON property", TailReader::bsonProperty);
                    }
                    case "required" -> {
                        if (!object) {
                            throw x.unknown();
                        }
                        required = x.strings();
                    }
                    case "title" -> {
                        if (!object) {
                            throw x.unknown();
                        }
                        title = x.str();
                    }
                    case "description" -> description = x.str();
                    case "minLength" -> minLength = x.lng();
                    case "maxLength" -> maxLength = x.lng();
                    case "items" -> {
                        // read here, not through Fields.list and a method reference: two stack frames fewer a level
                        // of nesting (PR #322's second audit, S1)
                        JsonCursor a = x.array();
                        items = new ArrayList<>(4);
                        while (a.nextItem()) {
                            items.add(bson(a));
                        }
                    }
                    default -> throw x.unknown();
                }
            }
            x.need((seen & ENUM) != 0, "_enum");
            x.need((seen & ALL_OF) != 0, "allOf");
            x.need((seen & ANY_OF) != 0, "anyOf");
            x.need((seen & ONE_OF) != 0, "oneOf");
            if (array) {
                x.need((seen & ADDITIONAL_ITEMS) != 0, "additionalItemsAllowed");
                x.need((seen & UNIQUE_ITEMS) != 0, "uniqueItems");
            }
            boolean additionalAllowed = false;
            List<Map.Entry<String, Protocol.PBsonSchema>> props = new ArrayList<>();
            List<String> req = List.of();
            if (object) {
                additionalAllowed = x.need(additional, "additionalPropertiesAllowed");
                props = x.need(properties, "properties");
                req = x.need(required, "required");
            }
            return new Protocol.PBsonSchema(type, additionalAllowed, props, req, title, description, minLength,
                    maxLength, items);
        });
    }

    private static int empty(Fields x, int bit) {
        x.emptyArray();
        return bit;
    }

    private static int constantFalse(Fields x, boolean array, int bit) {
        if (!array) {
            throw x.unknown();
        }
        x.constant(false);
        return bit;
    }

    private static Map.Entry<String, Protocol.PBsonSchema> bsonProperty(Fields e) {
        String key = null;
        Protocol.PBsonSchema value = null;
        for (String k; (k = e.next()) != null; ) {
            switch (k) {
                case "key" -> key = e.str();
                case "value" -> value = bson(e.value());
                default -> throw e.unknown();
            }
        }
        return Map.entry(e.need(key, "key"), e.need(value, "value"));
    }

    static Protocol.Element schemaSet(Fields w) {
        String pkg = null;
        String name = null;
        String format = null;
        List<Protocol.PSchema> schemas = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "format" -> format = w.str();
                case "schemas" -> schemas = w.objects("schema", TailReader::schema);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PSchemaSet(w.need(pkg, "package"), w.need(name, "name"), w.need(format, "format"),
                w.need(schemas, "schemas"), pos);
    }

    private static Protocol.PSchema schema(Fields s) {
        String id = null;
        String location = null;
        String content = null;
        SourceInfo contentPos = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "id" -> id = s.str();
                case "location" -> location = s.str();
                case "content" -> content = s.str();
                case "contentSourceInformation" -> contentPos = s.span();
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PSchema(id, location, s.need(content, "content"), contentPos, pos);
    }

    /** A binding's model unit: the elements it includes and excludes. */
    private record ModelUnit(List<String> includes, List<String> excludes) {
    }

    static Protocol.Element binding(Fields w) {
        ModelUnit unit = null;
        String pkg = null;
        String name = null;
        String schemaSet = null;
        String schemaId = null;
        String contentType = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "modelUnit" -> unit = w.obj(TailReader::modelUnit);
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "schemaSet" -> schemaSet = w.str();
                case "schemaId" -> schemaId = w.str();
                case "contentType" -> contentType = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        ModelUnit u = w.need(unit, "modelUnit");
        return new Protocol.PBinding(w.need(pkg, "package"), w.need(name, "name"), schemaSet, schemaId,
                w.need(contentType, "contentType"), u.includes(), u.excludes(), pos);
    }

    private static ModelUnit modelUnit(Fields unit) {
        List<String> excludes = null;
        List<String> includes = null;
        for (String k; (k = unit.next()) != null; ) {
            switch (k) {
                case "packageableElementExcludes" -> excludes = unit.strings();
                case "packageableElementIncludes" -> includes = unit.strings();
                default -> throw unit.unknown();
            }
        }
        return new ModelUnit(unit.need(includes, "packageableElementIncludes"),
                unit.need(excludes, "packageableElementExcludes"));
    }

    // ---------------------------------------------------------------------
    // ###ServiceStore
    // ---------------------------------------------------------------------

    static Protocol.Element serviceStore(Fields w) {
        boolean included = false;
        String pkg = null;
        String name = null;
        String description = null;
        List<Protocol.PServiceStoreElement> elements = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "includedStores" -> {
                    w.emptyArray();
                    included = true;
                }
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                // a description: the engine's parser writes none; lite's dialect does (S89), into the engine's own
                // field
                case "description" -> description = w.str();
                case "elements" -> elements = w.list(TailReader::serviceStoreElement);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(included, "includedStores");
        return new Protocol.PServiceStoreDefinition(w.need(pkg, "package"), w.need(name, "name"), description,
                w.need(elements, "elements"), pos);
    }

    private static Protocol.PServiceStoreElement serviceStoreElement(JsonCursor c) {
        Fields e = Fields.open(c, "service store element");
        String type = e.type();
        if ("serviceGroup".equals(type)) {
            return e.read(TailReader::serviceGroup);
        }
        if (!"service".equals(type)) {
            throw e.refuseHere("no reader rule for service store element _type '" + type + "'");
        }
        return e.read(TailReader::service);
    }

    private static Protocol.PServiceStoreElement serviceGroup(Fields e) {
        String id = null;
        String path = null;
        List<Protocol.PServiceStoreElement> elements = null;
        SourceInfo pos = null;
        for (String k; (k = e.next()) != null; ) {
            switch (k) {
                case "id" -> id = e.str();
                case "path" -> path = e.str();
                case "elements" -> elements = e.list(TailReader::serviceStoreElement);
                case "sourceInformation" -> pos = e.span();
                default -> throw e.unknown();
            }
        }
        return new Protocol.PSsServiceGroup(e.need(id, "id"), e.need(path, "path"), e.need(elements, "elements"), pos);
    }

    private static Protocol.PServiceStoreElement service(Fields e) {
        boolean security = false;
        Protocol.PSsTypeRef body = null;
        String id = null;
        String path = null;
        String method = null;
        List<Protocol.PSsParam> parameters = null;
        Protocol.PSsTypeRef response = null;
        SourceInfo pos = null;
        for (String k; (k = e.next()) != null; ) {
            switch (k) {
                case "security" -> {
                    e.emptyArray();
                    security = true;
                }
                case "requestBody" -> body = typeRef(e.value());
                case "id" -> id = e.str();
                case "path" -> path = e.str();
                case "method" -> method = e.str();
                case "parameters" -> parameters = e.objects("service store parameter", TailReader::ssParam);
                case "response" -> response = typeRef(e.value());
                case "sourceInformation" -> pos = e.span();
                default -> throw e.unknown();
            }
        }
        e.need(security, "security");
        return new Protocol.PSsService(e.need(id, "id"), e.need(path, "path"), body, e.need(method, "method"),
                parameters, e.need(response, "response"), List.of(), pos);
    }

    /** A parameter's serialization format: explode and style, each with its span. */
    private record Format(@com.legend.base.Nullable Boolean explode, @com.legend.base.Nullable SourceInfo explodeSpan,
            @com.legend.base.Nullable String style, @com.legend.base.Nullable SourceInfo styleSpan) {
    }

    private static Protocol.PSsParam ssParam(Fields p) {
        Format format = null;
        String name = null;
        Protocol.PSsTypeRef type = null;
        Boolean allowReserved = null;
        Boolean required = null;
        String location = null;
        String enumeration = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "serializationFormat" -> format = p.obj(TailReader::format);
                case "name" -> name = p.str();
                case "type" -> type = typeRef(p.value());
                case "allowReserved" -> allowReserved = p.bool();
                case "required" -> required = p.bool();
                case "location" -> location = p.str();
                case "enumeration" -> enumeration = p.str();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        Format f = p.need(format, "serializationFormat");
        return new Protocol.PSsParam(p.need(name, "name"), p.need(type, "type"), allowReserved, required,
                p.need(location, "location"), f.style(), f.styleSpan(), f.explode(), f.explodeSpan(), enumeration, pos);
    }

    private static Format format(Fields f) {
        Boolean explode = null;
        SourceInfo explodeSpan = null;
        String style = null;
        SourceInfo styleSpan = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "explode" -> explode = f.bool();
                case "explodeSourceInformation" -> explodeSpan = f.span();
                case "style" -> style = f.str();
                case "styleSourceInformation" -> styleSpan = f.span();
                default -> throw f.unknown();
            }
        }
        return new Format(explode, explodeSpan, style, styleSpan);
    }

    /**
     * A type reference, the cursor at it: {@code complex} (a class through a binding), or a primitive whose wire
     * {@code _type} is its name in lower case (read back with the grammar's initial capital).
     */
    private static Protocol.PSsTypeRef typeRef(JsonCursor c) {
        Fields t = Fields.open(c, "service store type");
        String type = t.type();
        if (type == null || type.isEmpty()) {
            throw t.refuseHere("a service store type without its _type");
        }
        boolean complex = "complex".equals(type);
        return t.read(x -> {
            String cls = null;
            String binding = null;
            Boolean list = null;
            SourceInfo pos = null;
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("list")) {
                    list = x.bool();
                } else if (k.equals("sourceInformation")) {
                    pos = x.span();
                } else if (complex && k.equals("type")) {
                    cls = x.str();
                } else if (complex && k.equals("binding")) {
                    binding = x.str();
                } else {
                    throw x.unknown();
                }
            }
            boolean l = x.need(list, "list");
            if (complex) {
                return new Protocol.PSsTypeRef(null, x.need(cls, "type"), x.need(binding, "binding"), l, pos);
            }
            String primitive = Character.toUpperCase(type.charAt(0)) + type.substring(1);
            return new Protocol.PSsTypeRef(primitive, null, null, l, pos);
        });
    }

    // ---------------------------------------------------------------------
    // ###Diagram
    // ---------------------------------------------------------------------

    static Protocol.Element diagram(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PClassView> classViews = null;
        List<Protocol.PPropertyView> propertyViews = null;
        List<Protocol.PGeneralizationView> generalizationViews = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "classViews" -> classViews = w.objects("class view", TailReader::classView);
                case "propertyViews" -> propertyViews = w.objects("property view", TailReader::propertyView);
                case "generalizationViews" -> generalizationViews = w.objects("generalization view",
                        TailReader::generalizationView);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDiagram(w.need(pkg, "package"), w.need(name, "name"), w.need(classViews, "classViews"),
                w.need(propertyViews, "propertyViews"), w.need(generalizationViews, "generalizationViews"), pos);
    }

    /** Two numbers of a diagram: a position's x and y, a rectangle's width and height, a point. */
    private record Pair(double a, double b) {
    }

    private static Pair pair(Fields p, String a, String b) {
        Double first = null;
        Double second = null;
        for (String k; (k = p.next()) != null; ) {
            if (k.equals(a)) {
                first = p.dbl();
            } else if (k.equals(b)) {
                second = p.dbl();
            } else {
                throw p.unknown();
            }
        }
        return new Pair(p.need(first, a), p.need(second, b));
    }

    private static Protocol.PClassView classView(Fields v) {
        Pair position = null;
        Pair rectangle = null;
        String id = null;
        String cls = null;
        SourceInfo classPos = null;
        Boolean hideProperties = null;
        Boolean hideStereotypes = null;
        Boolean hideTaggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "position" -> position = v.obj(p -> pair(p, "x", "y"));
                case "rectangle" -> rectangle = v.obj(r -> pair(r, "width", "height"));
                case "id" -> id = v.str();
                case "class" -> cls = v.str();
                case "classSourceInformation" -> classPos = v.span();
                case "hideProperties" -> hideProperties = v.bool();
                case "hideStereotypes" -> hideStereotypes = v.bool();
                case "hideTaggedValues" -> hideTaggedValues = v.bool();
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        Pair xy = v.need(position, "position");
        Pair size = v.need(rectangle, "rectangle");
        return new Protocol.PClassView(v.need(id, "id"), v.need(cls, "class"), classPos, hideProperties,
                hideStereotypes, hideTaggedValues, xy.a(), xy.b(), size.a(), size.b(), pos);
    }

    /** A property view's property: its class, name and span. */
    private record ViewProperty(String cls, String property, @com.legend.base.Nullable SourceInfo span) {
    }

    private static Protocol.PPropertyView propertyView(Fields v) {
        ViewProperty property = null;
        String source = null;
        SourceInfo sourcePos = null;
        String target = null;
        SourceInfo targetPos = null;
        List<Protocol.PDiagramPoint> points = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "property" -> property = v.obj(TailReader::viewProperty);
                case "sourceView" -> source = v.str();
                case "sourceViewSourceInformation" -> sourcePos = v.span();
                case "targetView" -> target = v.str();
                case "targetViewSourceInformation" -> targetPos = v.span();
                case "line" -> points = v.obj(TailReader::points);
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        ViewProperty p = v.need(property, "property");
        return new Protocol.PPropertyView(p.cls(), p.property(), p.span(), v.need(source, "sourceView"), sourcePos,
                v.need(target, "targetView"), targetPos, v.need(points, "line"), pos);
    }

    private static ViewProperty viewProperty(Fields p) {
        String cls = null;
        String property = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "class" -> cls = p.str();
                case "property" -> property = p.str();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new ViewProperty(p.need(cls, "class"), p.need(property, "property"), pos);
    }

    private static Protocol.PGeneralizationView generalizationView(Fields v) {
        String source = null;
        SourceInfo sourcePos = null;
        String target = null;
        SourceInfo targetPos = null;
        List<Protocol.PDiagramPoint> points = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "sourceView" -> source = v.str();
                case "sourceViewSourceInformation" -> sourcePos = v.span();
                case "targetView" -> target = v.str();
                case "targetViewSourceInformation" -> targetPos = v.span();
                case "line" -> points = v.obj(TailReader::points);
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        return new Protocol.PGeneralizationView(v.need(source, "sourceView"), sourcePos, v.need(target, "targetView"),
                targetPos, v.need(points, "line"), pos);
    }

    private static List<Protocol.PDiagramPoint> points(Fields line) {
        List<Protocol.PDiagramPoint> points = null;
        for (String k; (k = line.next()) != null; ) {
            if (k.equals("points")) {
                points = line.objects("point", p -> {
                    Pair xy = pair(p, "x", "y");
                    return new Protocol.PDiagramPoint(xy.a(), xy.b());
                });
            } else {
                throw line.unknown();
            }
        }
        return line.need(points, "points");
    }
}
