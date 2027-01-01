// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.EnumValue;
import com.legend.protocol.spec.NewInstance;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * Embedded data read back -- the mirror of {@link MappingEmitter#embeddedDataValue} (external format,
 * model store, relation accessor, relational CSV, data reference, service-store stubs) and of
 * {@link ProtocolEmitter}'s data-walker rules for ModelStore instances, and the {@code ###Data} element
 * built on them ({@code dataElement}, its resolvers). Each object is one switch over its fields ({@link Fields}).
 */
final class EmbeddedDataReader {

    private EmbeddedDataReader() {
    }

    /** {@code _type:"dataElement"}: an optional value and optional resolvers (written only when non-empty). */
    static Protocol.Element dataElement(Fields w) {
        Protocol.PEmbeddedDataValue data = null;
        List<Protocol.PDataResolver> resolvers = null;
        String pkg = null;
        String name = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "data" -> data = value(w.value());
                case "dataResolvers" -> resolvers = w.nonEmpty(w.objects("data resolver",
                        EmbeddedDataReader::resolver));
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDataElement(w.need(pkg, "package"), w.need(name, "name"),
                new Protocol.PDataBody(data, orEmpty(resolvers)), w.need(stereotypes, "stereotypes"),
                w.need(taggedValues, "taggedValues"), pos);
    }

    /** {@code store::S: <value>;} is a {@code baseDataResolver}; a bare {@code fqn;} a {@code referenceDataResolver}. */
    private static Protocol.PDataResolver resolver(Fields r) {
        String type = r.type();
        boolean base = "baseDataResolver".equals(type);
        if (!base && !"referenceDataResolver".equals(type)) {
            throw r.refuseHere("no reader rule for data resolver _type '" + type + "'");
        }
        Protocol.PEmbeddedDataValue data = null;
        Protocol.PElementRef pointer = null;
        SourceInfo pos = null;
        for (String k; (k = r.next()) != null; ) {
            switch (k) {
                case "data" -> {
                    if (!base) {
                        throw r.unknown();
                    }
                    data = value(r.value());
                }
                case "elementPointer" -> pointer = elementRef(r.value());
                case "sourceInformation" -> pos = r.span();
                default -> throw r.unknown();
            }
        }
        return new Protocol.PDataResolver(r.need(pointer, "elementPointer"), base ? r.need(data, "data") : null, pos);
    }

    /** A typeless element pointer, the cursor at it: path and span only. */
    static Protocol.PElementRef elementRef(JsonCursor c) {
        return Fields.open(c, "element pointer").read(p -> {
            String path = null;
            SourceInfo pos = null;
            for (String k; (k = p.next()) != null; ) {
                switch (k) {
                    case "path" -> path = p.str();
                    case "sourceInformation" -> pos = p.span();
                    default -> throw p.unknown();
                }
            }
            return new Protocol.PElementRef(p.need(path, "path"), pos);
        });
    }

    /** The reader rule for each embedded-data {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PEmbeddedDataValue>> VALUES = Map.of(
            "externalFormat", EmbeddedDataReader::externalFormatBody,
            "modelStore", EmbeddedDataReader::modelStore,
            "relationAccessor", EmbeddedDataReader::relationAccessor,
            "relationalCSVData", EmbeddedDataReader::relationalCsv,
            "reference", EmbeddedDataReader::reference,
            "serviceStore", EmbeddedDataReader::serviceStore);

    /** An embedded data value, the cursor at it. */
    static Protocol.PEmbeddedDataValue value(JsonCursor c) {
        Fields w = Fields.open(c, "embedded data");
        return w.read(VALUES, w.type(), "embedded data");
    }

    /** {@code ExternalFormat #{ contentType; data; }#}, the cursor at it -- also an assertion's expected value. */
    static Protocol.PExternalFormatData externalFormat(JsonCursor c) {
        return Fields.open(c, "external format data").read(w -> {
            w.type("externalFormat");
            return externalFormatBody(w);
        });
    }

    private static Protocol.PExternalFormatData externalFormatBody(Fields w) {
        String contentType = null;
        String data = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "contentType" -> contentType = w.str();
                case "data" -> data = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PExternalFormatData(w.need(contentType, "contentType"), w.need(data, "data"), pos);
    }

    private static Protocol.PEmbeddedDataValue modelStore(Fields w) {
        List<Protocol.PModelData> data = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "modelData" -> data = w.list(EmbeddedDataReader::modelData);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PModelStoreData(w.need(data, "modelData"), pos);
    }

    private static Protocol.PEmbeddedDataValue relationAccessor(Fields w) {
        List<Protocol.PRelationElement> elements = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "relationElements" -> elements = w.list(EmbeddedDataReader::relationElement);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRelationData(w.need(elements, "relationElements"), pos);
    }

    private static Protocol.PEmbeddedDataValue relationalCsv(Fields w) {
        List<Protocol.PRelationalCsvTable> tables = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "tables" -> tables = w.objects("relational CSV table", EmbeddedDataReader::csvTable);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PRelationalCsvData(w.need(tables, "tables"), pos);
    }

    private static Protocol.PEmbeddedDataValue reference(Fields w) {
        Protocol.PPointer element = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                // older JSON writes the bare path (PackageableElementPointer's string creator): a DATA pointer, no span
                case "dataElement" -> element = w.kind() == JsonCursor.STRING
                        ? new Protocol.PPointer("DATA", w.str(), null) : DomainReader.pointer(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDataReference(w.need(element, "dataElement"), pos);
    }

    private static Protocol.PEmbeddedDataValue serviceStore(Fields w) {
        List<Protocol.PServiceStub> stubs = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "serviceStubMappings" -> stubs = w.objects("service stub", EmbeddedDataReader::stub);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PServiceStoreData(w.need(stubs, "serviceStubMappings"), pos);
    }

    /** One ModelStore entry: an embedded value, or a {@code [ ^X(...) ]} instance collection. */
    private static Protocol.PModelData modelData(JsonCursor c) {
        Fields m = Fields.open(c, "model data");
        String type = m.type();
        boolean embedded = "modelEmbeddedData".equals(type);
        if (!embedded && !"modelInstanceData".equals(type)) {
            throw m.refuseHere("no reader rule for model data _type '" + type + "'");
        }
        return m.read(x -> {
            String model = null;
            Protocol.PEmbeddedDataValue data = null;
            ValueSpecification instances = null;
            SourceInfo pos = null;
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("model")) {
                    model = x.str();
                } else if (k.equals("sourceInformation")) {
                    pos = x.span();
                } else if (embedded && k.equals("data")) {
                    data = value(x.value());
                } else if (!embedded && k.equals("instances")) {
                    instances = instances(x.value());
                } else {
                    throw x.unknown();
                }
            }
            String mod = x.need(model, "model");
            return embedded ? new Protocol.PModelEmbeddedData(mod, x.need(data, "data"), pos)
                    : new Protocol.PModelInstanceData(mod, x.need(instances, "instances"), pos);
        });
    }

    private static Protocol.PRelationalCsvTable csvTable(Fields t) {
        String schema = null;
        String table = null;
        String values = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "schema" -> schema = t.str();
                case "table" -> table = t.str();
                // values left out: none (the engine prints the table's line alone)
                case "values" -> values = t.str();
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        return new Protocol.PRelationalCsvTable(t.need(schema, "schema"), t.need(table, "table"), values, pos);
    }

    /** The bare columns/paths/rows shape -- every cell a string -- the cursor at it. */
    static Protocol.PRelationElement relationElement(JsonCursor c) {
        return Fields.open(c, "relation element").read(r -> {
            List<List<String>> rows = null;
            List<String> columns = null;
            List<String> paths = null;
            SourceInfo pos = null;
            for (String k; (k = r.next()) != null; ) {
                switch (k) {
                    case "rows" -> rows = r.objects("relation row", EmbeddedDataReader::row);
                    case "columns" -> columns = r.strings();
                    case "paths" -> paths = r.strings();
                    case "sourceInformation" -> pos = r.span();
                    default -> throw r.unknown();
                }
            }
            return new Protocol.PRelationElement(r.need(columns, "columns"), r.need(paths, "paths"),
                    r.need(rows, "rows"), pos);
        });
    }

    private static List<String> row(Fields rw) {
        List<String> values = null;
        for (String k; (k = rw.next()) != null; ) {
            if (k.equals("values")) {
                values = rw.strings();
            } else {
                throw rw.unknown();
            }
        }
        return rw.need(values, "values");
    }

    /**
     * One named test assertion (mapping, service, function and data-quality tests alike), the cursor at it: {@code equalToJson}
     * over external format, {@code equalToRelation} over a relation element, {@code equalTo} over a value.
     */
    static Protocol.PTestAssertion assertion(JsonCursor c) {
        Fields a = Fields.open(c, "test assertion");
        String type = a.type();
        boolean json = "equalToJson".equals(type);
        boolean relation = "equalToRelation".equals(type);
        if (!json && !relation && !"equalTo".equals(type)) {
            throw a.refuseHere("no reader rule for test assertion _type '" + type + "'");
        }
        return a.read(x -> {
            Protocol.PAssertionValue value = null;
            String id = null;
            SourceInfo pos = null;
            for (String k; (k = x.next()) != null; ) {
                switch (k) {
                    case "expected" -> value = json ? externalFormat(x.value())
                            : relation ? relationElement(x.value())
                            : new Protocol.PEqualToValue(ProtocolReader.valueSpec(x.value()));
                    case "id" -> id = x.str();
                    case "sourceInformation" -> pos = x.span();
                    default -> throw x.unknown();
                }
            }
            return new Protocol.PTestAssertion(x.need(id, "id"), x.need(value, "expected"), pos);
        });
    }

    // ---------------------------------------------------------------------
    // Service-store stubs
    // ---------------------------------------------------------------------

    /** A stub's request pattern. */
    private record Request(String method, @com.legend.base.Nullable String url,
            @com.legend.base.Nullable String urlPath, @com.legend.base.Nullable List<Protocol.PStubParam> query,
            @com.legend.base.Nullable List<Protocol.PStubParam> headers,
            @com.legend.base.Nullable List<Protocol.PStringValuePattern> body, @com.legend.base.Nullable SourceInfo span) {
    }

    /** A stub's response definition. */
    private record Response(Protocol.PExternalFormatData body, @com.legend.base.Nullable SourceInfo span) {
    }

    private static Protocol.PServiceStub stub(Fields s) {
        Request req = null;
        Response resp = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "requestPattern" -> req = s.obj(EmbeddedDataReader::request);
                case "responseDefinition" -> resp = s.obj(EmbeddedDataReader::response);
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        Request q = s.need(req, "requestPattern");
        Response r = s.need(resp, "responseDefinition");
        return new Protocol.PServiceStub(q.method(), q.url(), q.urlPath(), q.query(), q.headers(), q.body(), q.span(),
                r.body(), r.span(), pos);
    }

    private static Request request(Fields req) {
        List<Protocol.PStringValuePattern> body = null;
        List<Protocol.PStubParam> headers = null;
        List<Protocol.PStubParam> query = null;
        String method = null;
        String url = null;
        String urlPath = null;
        SourceInfo pos = null;
        for (String k; (k = req.next()) != null; ) {
            switch (k) {
                case "bodyPatterns" -> body = req.list(EmbeddedDataReader::pattern);
                case "headerParams" -> headers = req.obj(EmbeddedDataReader::stubParams);
                case "queryParams" -> query = req.obj(EmbeddedDataReader::stubParams);
                case "method" -> method = req.str();
                case "url" -> url = req.str();
                case "urlPath" -> urlPath = req.str();
                case "sourceInformation" -> pos = req.span();
                default -> throw req.unknown();
            }
        }
        return new Request(req.need(method, "method"), url, urlPath, query, headers, body, pos);
    }

    private static Response response(Fields resp) {
        Protocol.PExternalFormatData body = null;
        SourceInfo pos = null;
        for (String k; (k = resp.next()) != null; ) {
            switch (k) {
                case "body" -> body = externalFormat(resp.value());
                case "sourceInformation" -> pos = resp.span();
                default -> throw resp.unknown();
            }
        }
        return new Response(resp.need(body, "body"), pos);
    }

    /** A stub's parameter map, written sorted by name (the engine's map order): kept in that order. */
    private static List<Protocol.PStubParam> stubParams(Fields m) {
        Map<String, Protocol.PStringValuePattern> params = new LinkedHashMap<>();
        for (String k; (k = m.next()) != null; ) {
            params.put(k, pattern(m.value()));
        }
        List<Protocol.PStubParam> out = new ArrayList<>(params.size());
        params.forEach((name, pattern) -> out.add(new Protocol.PStubParam(name, pattern)));
        return out;
    }

    private static Protocol.PStringValuePattern pattern(JsonCursor c) {
        Fields p = Fields.open(c, "string value pattern");
        String type = p.type();
        if (type == null) {
            throw p.refuseHere("a string value pattern without its _type");
        }
        return p.read(x -> {
            String expected = null;
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("expectedValue")) {
                    expected = x.str();
                } else {
                    throw x.unknown();
                }
            }
            return new Protocol.PStringValuePattern(type, x.need(expected, "expectedValue"));
        });
    }

    // ---------------------------------------------------------------------
    // ModelStore instances (the engine's DATA walker shapes)
    // ---------------------------------------------------------------------

    /**
     * A ModelStore {@code instances} value, the cursor at it: the data walker's span-less collection of instances, or
     * one value. A spanned collection is the ###Pure collection, read as any value.
     */
    static ValueSpecification instances(JsonCursor c) {
        if ("collection".equals(Fields.peekType(c)) && !Fields.has(c, "sourceInformation")) {
            return Fields.open(c, "instances collection").read(w -> {
                w.type();
                List<ValueSpecification> values = null;
                Multiplicity m = null;
                for (String k; (k = w.next()) != null; ) {
                    switch (k) {
                        case "values" -> values = w.list(EmbeddedDataReader::instance);
                        case "multiplicity" -> m = ProtocolReader.multiplicity(w.value());
                        default -> throw w.unknown();
                    }
                }
                List<ValueSpecification> v = w.need(values, "values");
                ProtocolReader.multiplicityOfSize(w.need(m, "multiplicity"), v.size(), "instances collection");
                return new PureCollection(v);
            });
        }
        return instance(c);
    }

    /**
     * One instance, the cursor at it: {@code func new} over [a span-less class pointer, the literal {@code "dummy"}, a
     * span-less collection of {@code keyExpression}s each wrapping its value in a span-less collection],
     * read back to the parser's {@code new(X, NewInstance)}; anything else is a data leaf.
     */
    private static ValueSpecification instance(JsonCursor c) {
        if (!"func".equals(Fields.peekType(c)) || !AppliedFunction.NEW.equals(Fields.peek(c, "function"))) {
            return leaf(c);
        }
        if (OlderSpecReader.isConverted(c)) {
            // a new of a class the engine's converter makes a call of: that call, read as any value
            return ProtocolReader.valueSpec(c);
        }
        return Fields.open(c, "data instance").read(f -> {
            f.type();
            boolean function = false;
            ValueSpecification out = null;
            for (String k; (k = f.next()) != null; ) {
                switch (k) {
                    case "function" -> {
                        f.str();
                        function = true;
                    }
                    case "parameters" -> {
                        int n = f.count();
                        if (n != 3) {
                            throw Fields.refuse("a data instance with " + n + " parameters");
                        }
                        JsonCursor a = f.array();
                        a.nextItem();
                        String className = Fields.open(a, "data instance class").read(EmbeddedDataReader::className);
                        a.nextItem();
                        SpecIslandReader.emptyName(a, "dummy");
                        a.nextItem();
                        List<NewInstance.KeyBinding> bindings = Fields.open(a, "data instance keys")
                                .read(EmbeddedDataReader::keys);
                        a.nextItem();
                        out = new AppliedFunction(AppliedFunction.NEW, List.of(new PackageableElementPtr(className),
                                new NewInstance(className, List.of(), List.of(), bindings)));
                    }
                    default -> throw f.unknown();
                }
            }
            f.need(function, "function");
            return f.need(out, "parameters");
        });
    }

    private static String className(Fields cls) {
        cls.type("packageableElementPtr");
        String path = null;
        for (String k; (k = cls.next()) != null; ) {
            if (k.equals("fullPath")) {
                path = cls.str();
            } else {
                throw cls.unknown();
            }
        }
        return cls.need(path, "fullPath");
    }

    private static List<NewInstance.KeyBinding> keys(Fields keys) {
        keys.type("collection");
        List<NewInstance.KeyBinding> bindings = null;
        Multiplicity m = null;
        for (String k; (k = keys.next()) != null; ) {
            switch (k) {
                case "values" -> bindings = keys.objects("data instance key", EmbeddedDataReader::keyBinding);
                case "multiplicity" -> m = ProtocolReader.multiplicity(keys.value());
                default -> throw keys.unknown();
            }
        }
        List<NewInstance.KeyBinding> b = keys.need(bindings, "values");
        ProtocolReader.multiplicityOfSize(keys.need(m, "multiplicity"), b.size(), "data instance keys");
        return b;
    }

    /** A key's value rides a span-less collection: one element is the value itself. */
    private static NewInstance.KeyBinding keyBinding(Fields k) {
        k.type("keyExpression");
        boolean add = false;
        String name = null;
        ValueSpecification value = null;
        for (String f; (f = k.next()) != null; ) {
            switch (f) {
                case "add" -> {
                    k.constant(false);
                    add = true;
                }
                case "key" -> name = k.obj(EmbeddedDataReader::keyName);
                case "expression" -> value = instances(k.value());
                default -> throw k.unknown();
            }
        }
        k.need(add, "add");
        ValueSpecification v = k.need(value, "expression");
        if (v instanceof PureCollection c && c.pos() == null && c.values().size() == 1) {
            v = c.values().get(0);
        }
        return new NewInstance.KeyBinding(k.need(name, "key"),
                new com.legend.protocol.spec.KeyExpression(v, false, false));
    }

    private static String keyName(Fields key) {
        key.type("string");
        String value = null;
        for (String k; (k = key.next()) != null; ) {
            if (k.equals("value")) {
                value = key.str();
            } else {
                throw key.unknown();
            }
        }
        return key.need(value, "value");
    }

    /**
     * A data leaf: the data walker's real {@code enumValue} node spans the enumeration path through the
     * value (split back into the two spans the record holds); every other leaf is an ordinary value (a
     * negative number arrives folded, as the walker writes it).
     */
    private static ValueSpecification leaf(JsonCursor c) {
        if (!"enumValue".equals(Fields.peekType(c))) {
            return ProtocolReader.valueSpec(c);
        }
        return spannedEnum(c, "data enum value");
    }

    /**
     * An {@code enumValue} node the DATA and TEST walkers write, the cursor at it: one span over the whole dotted
     * text, split back into the enumeration's and the value's spans.
     */
    static EnumValue spannedEnum(JsonCursor c, String where) {
        return Fields.open(c, where).read(w -> {
            w.type();
            String fullPath = null;
            String value = null;
            SourceInfo at = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "fullPath" -> fullPath = w.str();
                    case "value" -> value = w.str();
                    case "sourceInformation" -> at = w.span();
                    default -> throw w.unknown();
                }
            }
            String path = w.need(fullPath, "fullPath");
            String v = w.need(value, "value");
            return at == null ? new EnumValue(path, v, null, null, false)
                    : new EnumValue(path, v,
                            new SourceInfo(at.sourceId(), at.startLine(), at.startColumn(), at.startLine(),
                                    at.startColumn() + path.length() - 1),
                            new SourceInfo(at.sourceId(), at.endLine(), at.endColumn() - v.length() + 1,
                                    at.endLine(), at.endColumn()), false);
        });
    }
}
