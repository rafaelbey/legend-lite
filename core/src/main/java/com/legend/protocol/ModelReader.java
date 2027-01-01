// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.Protocol.Element;
import com.legend.protocol.Protocol.PureModelContextData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * THE MODEL READER: protocol JSON &rarr; the typed protocol records (the protocol program's read leg,
 * docs/PROTOCOL_PROGRAM_2026_10_05.md). The exact inverse of {@link ProtocolEmitter}: for every JSON
 * the emitter writes, {@code ProtocolEmitter.emit(read(json))} is the same bytes. Structured like the
 * emitter it mirrors, one reader per emitter family, each pair read side by side
 * ({@link DomainReader} for the domain rules, {@link ProtocolReader} for every value specification,
 * and so on through the families registered in {@link #ELEMENTS}).
 *
 * <p>The JSON is read in one pass over its text, front to back, by a cursor ({@link JsonCursor}): each object by the
 * rule for it, its fields in the order written ({@link Fields}), each record built when its object ends; older wire
 * forms are read as upstream's converters bring them current, by the rules that meet them
 * ({@link ProtocolReader#varType}, {@link OlderSpecReader#converted}). An element {@code _type} with no rule, a
 * field no rule takes, and a value no record can carry are REFUSED by name ({@link IllegalArgumentException}), with
 * the line and column of what is refused when the JSON is a text; nothing is dropped or defaulted. Positions are read
 * from {@code sourceInformation} when present and are absent ({@code null}) otherwise. Numbers stay exact. The reader
 * is pure: no I/O, no regex.
 */
public final class ModelReader {

    private ModelReader() {
    }

    /**
     * A whole {@code PureModelContextData}: its elements, and the {@code serializer} and {@code origin} a model from an
     * SDLC or Depot carries. Older JSON spreads the elements over sections ({@code domain}'s classes, associations,
     * enums, profiles, functions and measures; then {@code sectionIndices}, {@code stores}, {@code mappings}, ...),
     * merged after {@code elements} in the engine's order ({@code PureModelContextData.newPureModelContextData}). The
     * engine drops any other field of the model context; lite refuses it, naming it.
     */
    public static PureModelContextData read(String json) {
        JsonCursor c = JsonCursor.of(json, DEEP);
        PureModelContextData model = read(c);
        c.end();
        return model;
    }

    /**
     * {@link #read(String)} of the model the cursor is at: a request's model read as the request's one pass meets it
     * (the edge's routes); the cursor past it.
     */
    public static PureModelContextData read(JsonCursor c) {
        return Fields.open(c, "PureModelContextData").read(ModelReader::document);
    }

    /** {@link #read(String)} of JSON a caller holds as a tree: written and read again (its places are no text's). */
    public static PureModelContextData read(Json.Node json) {
        return read(JsonCursor.of(json));
    }

    /**
     * The element objects of a {@code PureModelContextData}, as the engine gathers them -- {@code elements}, then the
     * older sections, in its order -- each still JSON, as written (one read at a time: the parity harness's
     * granularity; {@link #readElement(Json.Node)} reads one).
     */
    public static List<Json.Node> elementNodes(Json.Node json) {
        if (!(json instanceof Json.Obj o)) {
            throw Fields.refuseTree("PureModelContextData is not a JSON object");
        }
        List<Json.Node> out = new ArrayList<>(items(o, "elements"));
        Json.Node domain = o.fields().get("domain");
        if (domain != null) {
            if (!(domain instanceof Json.Obj d)) {
                throw Fields.refuseTree("PureModelContextData.domain is not a JSON object");
            }
            for (String key : d.fields().keySet()) {
                if (!DOMAIN.contains(key)) {
                    throw Fields.refuseTree("PureModelContextData.domain has a field no reader rule takes: '" + key
                            + "'");
                }
            }
            for (String list : DOMAIN) {
                out.addAll(items(d, list));
            }
        }
        for (String section : SECTIONS) {
            out.addAll(items(o, section));
        }
        return out;
    }

    /** The items of the array {@code o} holds under {@code key}; none when it holds none. */
    private static List<Json.Node> items(Json.Obj o, String key) {
        Json.Node v = o.fields().get(key);
        if (v == null) {
            return List.of();
        }
        if (!(v instanceof Json.Arr a)) {
            throw Fields.refuseTree("PureModelContextData." + key + " is not an array");
        }
        return a.items();
    }

    /**
     * The model's fields: {@code elements}, the {@code domain}'s lists and the sections, each read where it is written
     * and merged in the engine's order when the model ends.
     */
    private static PureModelContextData document(Fields w) {
        w.type("data");
        Protocol.PSerializer serializer = null;
        Protocol.POrigin origin = null;
        List<Element> elements = null;
        Map<String, List<Element>> domain = null;
        Map<String, List<Element>> sections = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "elements" -> elements = w.list(ModelReader::element);
                case "serializer" -> serializer = w.obj(ModelReader::serializer);
                case "origin" -> origin = w.obj(ModelReader::origin);
                case "domain" -> domain = w.obj(ModelReader::domain);
                default -> {
                    if (!SECTIONS.contains(k)) {
                        throw w.unknown();
                    }
                    if (sections == null) {
                        sections = new HashMap<>();
                    }
                    sections.put(k, w.list(ModelReader::element));
                }
            }
        }
        List<Element> all = elements == null ? new ArrayList<>() : elements;
        if (domain != null) {
            for (String list : DOMAIN) {
                addAll(all, domain.get(list));
            }
        }
        if (sections != null) {
            for (String section : SECTIONS) {
                addAll(all, sections.get(section));
            }
        }
        return new PureModelContextData(all, serializer, origin);
    }

    private static void addAll(List<Element> all, @com.legend.base.Nullable List<Element> more) {
        if (more != null) {
            all.addAll(more);
        }
    }

    /** The engine's order: elements, the domain's six lists, then each section. */
    private static final List<String> DOMAIN = List.of("classes", "associations", "enums", "profiles", "functions",
            "measures");
    private static final List<String> SECTIONS = List.of("sectionIndices", "stores", "mappings", "services",
            "cacheables", "caches", "pipelines", "flattenSpecifications", "diagrams", "dataStoreSpecifications", "texts",
            "runtimes", "connections", "fileGenerations", "generationSpecifications", "relationalMapper",
            "serializableModelSpecifications");

    /** Older JSON's {@code domain}: its six lists, each read where it is written. */
    private static Map<String, List<Element>> domain(Fields d) {
        Map<String, List<Element>> out = new HashMap<>();
        for (String k; (k = d.next()) != null; ) {
            if (!DOMAIN.contains(k)) {
                throw d.unknown();
            }
            out.put(k, d.list(ModelReader::element));
        }
        return out;
    }

    private static Protocol.PSerializer serializer(Fields s) {
        String name = null;
        String version = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "name" -> name = s.str();
                case "version" -> version = s.str();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PSerializer(name, version);
    }

    /** {@code PureModelContextPointer}: the SDLC coordinates the engine starts as a pure one when left out. */
    private static Protocol.POrigin origin(Fields o) {
        String kind = o.type();
        if (kind != null && !kind.equals("pointer")) {
            throw o.refuseHere("an origin of _type '" + kind + "': a model's origin is a pointer");
        }
        Protocol.PSerializer serializer = null;
        Protocol.PSdlc sdlc = null;
        for (String k; (k = o.next()) != null; ) {
            switch (k) {
                case "serializer" -> serializer = o.obj(ModelReader::serializer);
                case "sdlcInfo" -> sdlc = o.obj(ModelReader::sdlc);
                default -> throw o.unknown();
            }
        }
        return new Protocol.POrigin(serializer,
                sdlc == null ? new Protocol.PSdlc("pure", null, "none", List.of(), null, null, null, null, false) : sdlc);
    }

    /** The SDLC coordinates: each kind's own fields, and no other kind's. */
    private static Protocol.PSdlc sdlc(Fields s) {
        String kind = s.type();
        boolean pure = "pure".equals(kind);
        boolean alloy = "alloy".equals(kind);
        boolean workspace = "workspace".equals(kind);
        if (kind == null || !pure && !alloy && !workspace) {
            throw s.refuseHere("no reader rule for sdlcInfo _type '" + kind + "'");
        }
        String baseVersion = null;
        String version = null;
        List<Protocol.PPointer> pointers = null;
        String overrideUrl = null;
        String project = null;
        String groupId = null;
        String artifactId = null;
        boolean group = false;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "baseVersion" -> baseVersion = s.str();
                case "version" -> version = s.str();
                case "packageableElementPointers" -> pointers = s.list(DomainReader::pointer);
                case "overrideUrl" -> {
                    if (!pure) {
                        throw s.unknown();
                    }
                    overrideUrl = s.str();
                }
                case "project" -> {
                    if (pure) {
                        throw s.unknown();
                    }
                    project = s.str();
                }
                case "groupId" -> {
                    if (!alloy) {
                        throw s.unknown();
                    }
                    groupId = s.str();
                }
                case "artifactId" -> {
                    if (!alloy) {
                        throw s.unknown();
                    }
                    artifactId = s.str();
                }
                case "isGroupWorkspace" -> {
                    if (!workspace) {
                        throw s.unknown();
                    }
                    group = s.bool();
                }
                default -> throw s.unknown();
            }
        }
        return new Protocol.PSdlc(kind, baseVersion, version == null ? "none" : version,
                DomainReader.orEmpty(pointers), overrideUrl, project, groupId, artifactId, group);
    }

    /** One element, as text. */
    public static Element readElement(String json) {
        JsonCursor c = JsonCursor.of(json, DEEP);
        Element e = element(c);
        c.end();
        return e;
    }

    /** One element a caller holds as a tree: written and read again (its places are no text's). */
    public static Element readElement(Json.Node json) {
        return element(JsonCursor.of(json));
    }

    /** A whole model nests far deeper than one request's default limit. */
    private static final Json.Config DEEP = new Json.Config(4096, Json.Config.EVERY_NAME);

    /** The reader rule for each element {@code _type} the emitter writes. */
    private static final Map<String, Function<Fields, Element>> ELEMENTS = Map.ofEntries(
            Map.entry("class", DomainReader::pclass),
            Map.entry("association", DomainReader::association),
            Map.entry("profile", DomainReader::profile),
            Map.entry("Enumeration", DomainReader::enumeration),
            Map.entry("function", DomainReader::function),
            Map.entry("measure", DomainReader::measure),
            Map.entry("relational", StoreReader::database),
            Map.entry("relationalMapper", StoreReader::relationalMapper),
            Map.entry("connection", ConnectionReader::connection),
            Map.entry("runtime", ConnectionReader::runtime),
            Map.entry("dataElement", EmbeddedDataReader::dataElement),
            Map.entry("mapping", MappingReader::mapping),
            Map.entry("service", ServiceReader::service),
            Map.entry("executionEnvironmentInstance", ServiceReader::executionEnvironment),
            Map.entry("dataSpace", DataSpaceReader::dataSpace),
            Map.entry("persistence", PersistenceReader::persistence),
            Map.entry("persistenceContext", PersistenceReader::persistenceContext),
            Map.entry("text", TailReader::text),
            Map.entry("generationSpecification", TailReader::generationSpecification),
            Map.entry("fileGeneration", TailReader::fileGeneration),
            Map.entry("deephavenStore", TailReader::deephavenStore),
            Map.entry("elasticsearch7Store", TailReader::elasticsearchStore),
            Map.entry("MongoDatabase", TailReader::mongoDatabase),
            Map.entry("ingestDefinition", TailReader::ingest),
            Map.entry("lakehouseDeployment", TailReader::deployment),
            Map.entry("dataProduct", TailReader::dataProduct),
            Map.entry("externalFormatSchemaSet", TailReader::schemaSet),
            Map.entry("binding", TailReader::binding),
            Map.entry("serviceStore", TailReader::serviceStore),
            Map.entry("diagram", TailReader::diagram),
            Map.entry("dataQualityValidation", DataQualityReader::validation),
            Map.entry("dataqualityRelationValidation", DataQualityReader::relationValidation),
            Map.entry("dataQualityRelationComparison", DataQualityReader::relationComparison),
            Map.entry("snowflakeApp", ActivatorReader.reader("snowflakeApp")),
            Map.entry("snowflakeM2MUdf", ActivatorReader.reader("snowflakeM2MUdf")),
            Map.entry("memSqlFunction", ActivatorReader.reader("memSqlFunction")),
            Map.entry("bigQueryFunction", ActivatorReader.reader("bigQueryFunction")),
            Map.entry("hostedService", ActivatorReader.reader("hostedService")),
            Map.entry("functionJar", ActivatorReader.reader("functionJar")),
            Map.entry("DeephavenApp", ActivatorReader.reader("DeephavenApp")),
            Map.entry("sectionIndex", ModelReader::sectionIndex));

    /** One element, the cursor at it, read by the rule its {@code _type} names; the cursor past it. */
    private static Element element(JsonCursor c) {
        String type = Fields.peekType(c);
        Fields w = Fields.open(c, type == null ? "element" : "element '" + type + "'");
        return w.read(ELEMENTS, w.type(), "element");
    }

    /** {@code _type:"sectionIndex"}: each section lists its element paths (a literal {@code null} kept). */
    private static Element sectionIndex(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PSection> sections = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "sections" -> sections = w.objects("section", ModelReader::section);
                default -> throw w.unknown();
            }
        }
        return new Protocol.PSectionIndex(w.need(pkg, "package"), w.need(name, "name"), w.need(sections, "sections"));
    }

    private static Protocol.PSection section(Fields s) {
        String type = s.type();
        boolean importAware = "importAware".equals(type);
        if (!importAware && !"default".equals(type)) {
            throw s.refuseHere("no reader rule for section _type '" + type + "'");
        }
        List<String> elements = null;
        List<String> imports = null;
        String parserName = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "elements" -> elements = sectionElements(s);
                case "imports" -> {
                    if (!importAware) {
                        throw s.unknown();
                    }
                    imports = s.strings();
                }
                case "parserName" -> parserName = s.str();
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        // left out, the engine's Section starts its elements empty, and ImportAwareCodeSection its imports
        return new Protocol.PSection(importAware, s.need(parserName, "parserName"),
                Collections.unmodifiableList(elements == null ? new ArrayList<>() : elements),
                imports == null ? List.of() : imports, pos);
    }

    /** A section's element paths: strings, a literal {@code null} kept. */
    private static List<String> sectionElements(Fields s) {
        JsonCursor c = s.array();
        List<String> out = new ArrayList<>();
        while (c.nextItem()) {
            int kind = c.kind();
            if (kind == JsonCursor.NULL) {
                c.nul();
                out.add(null);
            } else if (kind == JsonCursor.STRING) {
                out.add(c.string());
            } else {
                int at = c.offset();
                throw Fields.refuseAt(s.where() + ".elements[] is not a string: " + Fields.abbreviate(c), c, at);
            }
        }
        return out;
    }
}
