// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.Protocol.PPersistenceEntry;
import com.legend.protocol.Protocol.PPersistenceNode;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Persistence and persistence contexts read back -- the mirror of {@link TailEmitter}'s
 * {@code persistence}, {@code persistenceNode}, {@code persistenceTest} and {@code persistenceContext}
 * rules. The sub-DSL is one generic node walk on both sides: a node's {@code _type} is its kind through
 * the {@link TailEmitter#PERSISTENCE_TYPES} table (read in reverse for the node's slot and context), and
 * its fields are its entries, each entry's kind told by its JSON shape (a string, boolean or number is a
 * scalar; a typed object a node; a {@code path} string a pointer, a {@code path} array a path value; an
 * array of strings, of path values or of nodes a list). A field written twice is one entry, its last value
 * (as the engine's reader takes it).
 *
 * <p>What the wire does not carry reads back as the parser's absent value: annotations (never written),
 * an unspelled notifier, output targets or tests ({@code null}), an unspelled target ({@code __empty__}).
 * A flat target's defaults ({@code noDeduplicationStrategy} and empty {@code partitionFields}) read as
 * entries, as the parser holds them where they are not written (leg 8 step 2).
 */
final class PersistenceReader {

    private PersistenceReader() {
    }

    static Protocol.Element persistence(Fields w) {
        Protocol.PPersistenceNotifier notifier = null;
        boolean notifierSeen = false;
        PPersistenceNode persister = null;
        Protocol.PPointer service = null;
        List<Protocol.PServiceOutputTarget> targets = null;
        String triggerKind = null;
        String pkg = null;
        String name = null;
        String documentation = null;
        List<Protocol.PPersistenceTest> tests = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "notifier" -> {
                    notifier = notifier(w.obj());
                    notifierSeen = true;
                }
                case "persister" -> persister = node(w.value(), "persister", false, false);
                case "service" -> service = typedPointer(w.value(), "SERVICE");
                case "serviceOutputTargets" -> targets = w.objects("service output target",
                        PersistenceReader::outputTarget);
                case "trigger" -> triggerKind = w.obj(t -> {
                    String kind = kindOf("trigger", t.type(), false, false);
                    if (t.next() != null) {
                        throw t.unknown();
                    }
                    return kind;
                });
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "documentation" -> documentation = w.str();
                case "tests" -> tests = w.objects("persistence test", PersistenceReader::test);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(notifierSeen, "notifier");
        // targets left out: none, as the engine's printer reads its null
        return new Protocol.PPersistence(w.need(pkg, "package"), w.need(name, "name"), List.of(), List.of(),
                documentation, w.need(triggerKind, "trigger"), service == null ? null : service.path(),
                service == null ? null : service.sourceInformation(), persister, notifier,
                targets == null || targets.isEmpty() ? null : targets, tests, pos);
    }

    /** The notifier, its object opened: none when it has no notifyees and no span (each refusal placed where it is
     *  raised). */
    private static Protocol.@com.legend.base.Nullable PPersistenceNotifier notifier(Fields nf) {
        List<PPersistenceNode> notifyees = null;
        SourceInfo pos = null;
        for (String k; (k = nf.next()) != null; ) {
            switch (k) {
                case "notifyees" -> notifyees = nf.list(c -> node(c, "notifyee", false, false));
                case "sourceInformation" -> pos = nf.span();
                default -> throw nf.unknown();
            }
        }
        List<PPersistenceNode> n = nf.need(notifyees, "notifyees");
        return n.isEmpty() && pos == null ? null : new Protocol.PPersistenceNotifier(n, pos);
    }

    private static Protocol.PPointer typedPointer(JsonCursor c, String type) {
        Protocol.PPointer p = DomainReader.pointer(c);
        if (!type.equals(p.type())) {
            throw Fields.refuse("a persistence pointer typed '" + p.type() + "' where the wire writes " + type);
        }
        return p;
    }

    /** {@code ServiceOutput -> Target}: an unspelled ({@code { }}) target omits its slot. */
    private static Protocol.PServiceOutputTarget outputTarget(Fields t) {
        PPersistenceNode output = null;
        PPersistenceNode target = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "serviceOutput" -> output = node(t.value(), "serviceOutput", false, false);
                case "persistenceTarget" -> target = node(t.value(), "persistenceTarget", false, true);
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        return new Protocol.PServiceOutputTarget(t.need(output, "serviceOutput"),
                target == null ? new PPersistenceNode("__empty__", List.of(), null) : target, pos);
    }

    // ---------------------------------------------------------------------
    // The generic node walk
    // ---------------------------------------------------------------------

    /**
     * One sub-DSL node in {@code slot}, the cursor at it: {@code gf} inside a graphFetch service output, {@code tgt}
     * inside a persistence target -- both decide the {@code _type}s and key spellings, as on the way out.
     */
    static PPersistenceNode node(JsonCursor c, String slot, boolean gfIn, boolean tgt) {
        // a PATH-HEADED node (#/Class/prop# {...}): its head rides the "path" slot
        boolean pathHead = "serviceOutput".equals(slot) && "graphFetchServiceOutput".equals(Fields.peekType(c))
                && Fields.fieldKind(c, "path") == JsonCursor.OBJECT;
        boolean gf = gfIn || pathHead;
        return Fields.open(c, "persistence node '" + slot + "'").read(x -> {
            String wireType = x.type();
            String kind = wireType == null ? "__part__" : pathHead ? "#path" : kindOf(slot, wireType, gf, tgt);
            boolean gfPartition = gf && "fieldBasedForGraphFetch".equals(wireType);
            ValueSpecification headPath = null;
            SourceInfo span = null;
            Map<String, PPersistenceEntry> entries = new LinkedHashMap<>();
            for (String key; (key = x.next()) != null; ) {
                if (key.equals("sourceInformation")) {
                    span = x.span();
                } else if (pathHead && key.equals("path")) {
                    headPath = SpecIslandReader.pathValue(x.value());
                } else {
                    entries.put(key, entry(x, key, gf, tgt, gfPartition));
                }
            }
            return new PPersistenceNode(kind, headPath, new ArrayList<>(entries.values()), span);
        });
    }

    /** One entry, the field's value, its kind told by its JSON shape, its key spelled back as the grammar spells
     *  it. */
    private static PPersistenceEntry entry(Fields w, String wireKey, boolean gf, boolean tgt, boolean gfPartition) {
        JsonCursor v = w.value();
        switch (v.kind()) {
            case JsonCursor.STRING -> {
                return new PPersistenceEntry.Scalar(scalarKey(wireKey, tgt, gfPartition), v.string(), true);
            }
            case JsonCursor.TRUE, JsonCursor.FALSE -> {
                return new PPersistenceEntry.Scalar(scalarKey(wireKey, tgt, gfPartition), v.bool() ? "true" : "false",
                        false);
            }
            case JsonCursor.NUMBER -> {
                int at = v.offset();
                Json.Num n = v.number();
                if (n.isInteger() && n.longValue() >= 0) {
                    return new PPersistenceEntry.Scalar(scalarKey(wireKey, tgt, gfPartition),
                            Long.toString(n.longValue()), false);
                }
                throw Fields.refuseAt("no reader rule for persistence entry '" + wireKey + "': " + Json.toCompact(n),
                        v, at);
            }
            case JsonCursor.OBJECT -> {
                if (Fields.has(v, "_type")) {
                    String key = nodeKey(wireKey, tgt);
                    return new PPersistenceEntry.Node(key, node(v, key, gf, tgt));
                }
                if (Fields.fieldKind(v, "path") == JsonCursor.ARRAY) {
                    return new PPersistenceEntry.PathValue(pathKey(wireKey), SpecIslandReader.pathValue(v));
                }
                return pointer(wireKey, v);
            }
            case JsonCursor.ARRAY -> {
                return list(wireKey, v, gf, tgt, gfPartition);
            }
            default -> {
                int at = v.offset();
                throw Fields.refuseAt("no reader rule for persistence entry '" + wireKey + "': "
                        + Fields.abbreviate(v), v, at);
            }
        }
    }

    /** {@code database} wires a STORE pointer; {@code binding} a typeless one. */
    private static PPersistenceEntry pointer(String key, JsonCursor c) {
        return Fields.open(c, "persistence pointer '" + key + "'").read(p -> {
            String path = null;
            SourceInfo span = null;
            String type = null;
            for (String k; (k = p.next()) != null; ) {
                switch (k) {
                    case "path" -> path = p.str();
                    case "sourceInformation" -> span = p.span();
                    case "type" -> type = p.str();
                    default -> throw p.unknown();
                }
            }
            String t = type;
            if ("binding".equals(key) ? t != null : !"STORE".equals(t)) {
                throw Fields.refuse("a persistence pointer '" + key + "' typed '" + t + "'");
            }
            return new PPersistenceEntry.Pointer(key, p.need(path, "path"), span);
        });
    }

    /** A list entry, the cursor at its array: of strings, of path values, or of nodes, as its first item is. */
    private static PPersistenceEntry list(String wireKey, JsonCursor c, boolean gf, boolean tgt, boolean gfPartition) {
        c.enterArray();
        boolean any = c.nextItem();
        if (!any || c.kind() == JsonCursor.STRING) {
            List<String> values = new ArrayList<>();
            for (boolean more = any; more; more = c.nextItem()) {
                if (c.kind() != JsonCursor.STRING) {
                    int at = c.offset();
                    throw Fields.refuseAt("a mixed persistence list '" + wireKey + "'", c, at);
                }
                values.add(c.string());
            }
            return new PPersistenceEntry.Strings(scalarKey(wireKey, tgt, gfPartition), values);
        }
        if (Fields.fieldKind(c, "path") == JsonCursor.ARRAY) {
            // the graphFetch partition's paths: partitionFieldPaths, the grammar's partitionFields
            List<ValueSpecification> paths = new ArrayList<>();
            do {
                paths.add(SpecIslandReader.pathValue(c));
            } while (c.nextItem());
            return new PPersistenceEntry.PathList(gfPartition && "partitionFieldPaths".equals(wireKey)
                    ? "partitionFields" : wireKey, paths);
        }
        List<PPersistenceNode> nodes = new ArrayList<>();
        do {
            nodes.add(node(c, wireKey, gf, tgt));
        } while (c.nextItem());
        return new PPersistenceEntry.NodeList(wireKey, nodes);
    }

    // ---------------------------------------------------------------------
    // Spellings, in reverse
    // ---------------------------------------------------------------------

    /** The V2 target's scalar renames and the graphFetch partition list, back to the grammar's keys. */
    private static String scalarKey(String wireKey, boolean tgt, boolean gfPartition) {
        if (gfPartition && "partitionFieldPaths".equals(wireKey)) {
            return "partitionFields";
        }
        if (!tgt) {
            return wireKey;
        }
        String k = TARGET_SCALARS.get(wireKey);
        return k == null ? wireKey : k;
    }

    /** {@code auditingDateTimeName} is the one wire key of two grammar keys: the auditing node's is read. */
    private static final Map<String, String> TARGET_SCALARS = Map.of(
            "auditingDateTimeName", "dateTimeName",
            "timeIn", "dateTimeIn",
            "timeOut", "dateTimeOut",
            "timeStart", "dateTimeStart",
            "timeEnd", "dateTimeEnd");

    private static String nodeKey(String wireKey, boolean tgt) {
        return tgt && "sourceTimeFields".equals(wireKey) ? "sourceFields" : wireKey;
    }

    private static String pathKey(String wireKey) {
        if ("deleteFieldPath".equals(wireKey)) {
            return "deleteField";
        }
        return "versionFieldPath".equals(wireKey) ? "versionField" : wireKey;
    }

    /** The kind whose {@code _type} in {@code slot} (and this context) is {@code wireType}. */
    private static String kindOf(String slot, @com.legend.base.Nullable String wireType, boolean gf, boolean tgt) {
        String found = null;
        for (String k : TailEmitter.PERSISTENCE_TYPES.keySet()) {
            int colon = k.indexOf(':');
            String s = k.substring(0, colon);
            int at = s.indexOf('@');
            if (!(at < 0 ? s : s.substring(0, at)).equals(slot)) {
                continue;
            }
            String kind = k.substring(colon + 1);
            if (wireType != null && wireType.equals(forward(slot, kind, gf, tgt))) {
                if (found != null && !found.equals(kind)) {
                    throw Fields.refuse("persistence " + slot + " _type '" + wireType + "' is two kinds: " + found
                            + ", " + kind);
                }
                found = kind;
            }
        }
        if (found == null) {
            throw Fields.refuse("no reader rule for persistence " + slot + " _type '" + wireType + "'");
        }
        return found;
    }

    /** The emitter's lookup order: the target spelling, then the graphFetch one, then the plain one. */
    private static @com.legend.base.Nullable String forward(String slot, String kind, boolean gf, boolean tgt) {
        Map<String, String> t = TailEmitter.PERSISTENCE_TYPES;
        String w = tgt ? t.get(slot + "@tgt:" + kind) : null;
        if (w == null && gf) {
            w = t.get(slot + "@gf:" + kind);
        }
        return w == null ? t.get(slot + ":" + kind) : w;
    }

    // ---------------------------------------------------------------------
    // Tests
    // ---------------------------------------------------------------------

    private static Protocol.PPersistenceTest test(Fields t) {
        t.type("test");
        ValueSpecification graphFetchPath = null;
        List<Protocol.PPersistenceTestBatch> batches = null;
        boolean fromOutputSeen = false;
        Boolean fromOutput = null;
        String id = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "graphFetchPath" -> graphFetchPath = SpecIslandReader.pathValue(t.value());
                case "testBatches" -> {
                    List<Protocol.PPersistenceTestBatch> read = new ArrayList<>();
                    JsonCursor a = t.array();
                    while (a.nextItem()) {
                        int index = read.size();
                        read.add(Fields.open(a, "persistence test batch").read(b -> batch(b, index)));
                    }
                    batches = read;
                }
                case "isTestDataFromServiceOutput" -> {
                    // written null it is none (not printed)
                    fromOutput = t.nullValue() ? null : t.bool();
                    fromOutputSeen = true;
                }
                case "id" -> id = t.str();
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        // left out: no batches (the engine's printer prints no block for its null); left out, isTestDataFrom...
        // is true, the engine's Boolean field's start
        return new Protocol.PPersistenceTest(t.need(id, "id"), batches, fromOutputSeen ? fromOutput : Boolean.TRUE,
                graphFetchPath, pos);
    }

    /** A batch's test data: its connection's data and span, and its own span. */
    private record TestData(@com.legend.base.Nullable PPersistenceNode connectionData,
            @com.legend.base.Nullable SourceInfo connectionSpan, @com.legend.base.Nullable SourceInfo span) {
    }

    /**
     * One batch: its {@code batchId} is its index, written by the emitter. Its test data, the data's connection and
     * its assertions may each be left out, as the engine's printer reads each null.
     */
    private static Protocol.PPersistenceTestBatch batch(Fields b, int index) {
        Long batchId = null;
        TestData data = null;
        String id = null;
        List<Protocol.PPersistenceAssert> assertions = null;
        SourceInfo pos = null;
        for (String k; (k = b.next()) != null; ) {
            switch (k) {
                case "batchId" -> batchId = b.lng();
                case "testData" -> data = b.obj(PersistenceReader::testData);
                case "id" -> id = b.str();
                case "assertions" -> assertions = b.list(PersistenceReader::assertion);
                case "sourceInformation" -> pos = b.span();
                default -> throw b.unknown();
            }
        }
        long n = b.need(batchId, "batchId");
        if (n != index) {
            throw Fields.refuse("a persistence test batch numbered " + n + " at position " + index);
        }
        return new Protocol.PPersistenceTestBatch(b.need(id, "id"), data == null ? null : data.connectionData(),
                data == null ? null : data.connectionSpan(), data == null ? null : data.span(), assertions, pos,
                data != null);
    }

    private static TestData testData(Fields data) {
        PPersistenceNode connection = null;
        SourceInfo connectionSpan = null;
        SourceInfo pos = null;
        for (String k; (k = data.next()) != null; ) {
            switch (k) {
                case "connection" -> {
                    TestData c = data.obj(PersistenceReader::connection);
                    connection = c.connectionData();
                    connectionSpan = c.connectionSpan();
                }
                case "sourceInformation" -> pos = data.span();
                default -> throw data.unknown();
            }
        }
        return new TestData(connection, connectionSpan, pos);
    }

    private static TestData connection(Fields conn) {
        PPersistenceNode data = null;
        SourceInfo pos = null;
        for (String k; (k = conn.next()) != null; ) {
            switch (k) {
                case "data" -> data = node(conn.value(), "connectionData", false, false);
                case "sourceInformation" -> pos = conn.span();
                default -> throw conn.unknown();
            }
        }
        return new TestData(conn.need(data, "data"), pos, null);
    }

    /** {@code id: Kind #{...}#}, the cursor at it: the entries ride in record order between {@code _type} and
     *  {@code id}. */
    private static Protocol.PPersistenceAssert assertion(JsonCursor c) {
        return Fields.open(c, "persistence assertion").read(x -> {
            String kind = kindOf("assertion", x.type(), false, false);
            Map<String, PPersistenceEntry> entries = new LinkedHashMap<>();
            String id = null;
            SourceInfo pos = null;
            for (String key; (key = x.next()) != null; ) {
                if (key.equals("id")) {
                    id = x.str();
                } else if (key.equals("sourceInformation")) {
                    pos = x.span();
                } else if (x.kind() == JsonCursor.STRING) {
                    entries.put(key, new PPersistenceEntry.Scalar(key, x.str(), true));
                } else if (x.kind() == JsonCursor.OBJECT) {
                    entries.put(key, new PPersistenceEntry.Node(key, node(x.value(), "connectionData", false, false)));
                } else {
                    throw x.refuseValue("no reader rule for persistence assertion entry '" + key + "'");
                }
            }
            return new Protocol.PPersistenceAssert(x.need(id, "id"),
                    new PPersistenceNode(kind, new ArrayList<>(entries.values()), null), pos);
        });
    }

    // ---------------------------------------------------------------------
    // Persistence contexts
    // ---------------------------------------------------------------------

    static Protocol.Element persistenceContext(Fields w) {
        Protocol.PPointer persistence = null;
        Protocol.PConnectionValue sink = null;
        String pkg = null;
        String name = null;
        boolean platformSeen = false;
        PPersistenceNode platform = null;
        List<Protocol.PCtxParam> parameters = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "persistence" -> persistence = typedPointer(w.value(), "PERSISTENCE");
                case "sinkConnection" -> sink = ConnectionReader.connectionValue(w.value());
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "platform" -> {
                    platform = platform(w.value());
                    platformSeen = true;
                }
                case "serviceParameters" -> parameters = w.objects("persistence context service parameter",
                        PersistenceReader::serviceParameter);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        Protocol.PPointer p = w.need(persistence, "persistence");
        w.need(platformSeen, "platform");
        return new Protocol.PPersistenceContext(w.need(pkg, "package"), w.need(name, "name"), List.of(), List.of(),
                p.path(), p.sourceInformation(), platform, w.need(parameters, "serviceParameters"), sink, pos);
    }

    /**
     * The platform, the cursor at it, always on the wire: {@code {_type:"default"}} unspelled; a bare kind its
     * lower-first {@code _type} with the statement's span; a node with entries the generic walk.
     */
    private static @com.legend.base.Nullable PPersistenceNode platform(JsonCursor c) {
        if (!bare(c)) {
            return node(c, "platform", false, false);
        }
        Fields p = Fields.open(c, "platform");
        String type = p.type();
        if (type == null || type.isEmpty()) {
            throw p.refuseHere("a platform without its _type");
        }
        SourceInfo span = null;
        for (String k; (k = p.next()) != null; ) {
            if (!k.equals("sourceInformation")) {
                throw p.unknown();
            }
            span = p.span();
        }
        if ("default".equals(type) && span == null) {
            return null;
        }
        return new PPersistenceNode(Character.toUpperCase(type.charAt(0)) + type.substring(1), List.of(), span);
    }

    /** Whether the object the cursor is at has no field but its {@code _type} and span; the cursor back. */
    private static boolean bare(JsonCursor c) {
        if (c.kind() != JsonCursor.OBJECT) {
            return true;
        }
        long here = c.mark();
        boolean bare = true;
        c.enterObject();
        for (String k; (k = c.nextKey()) != null; c.skip()) {
            if (!k.equals("_type") && !k.equals("sourceInformation")) {
                bare = false;
                break;
            }
        }
        c.reset(here);
        return bare;
    }

    private static Protocol.PCtxParam serviceParameter(Fields p) {
        Protocol.PCtxParamValue value = null;
        String name = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "value" -> value = p.obj(PersistenceReader::parameterValue);
                case "name" -> name = p.str();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PCtxParam(p.need(name, "name"), p.need(value, "value"), pos);
    }

    private static Protocol.PCtxParamValue parameterValue(Fields v) {
        String type = v.type();
        boolean primitive = "primitiveTypeValue".equals(type);
        if (!primitive && !"connectionValue".equals(type)) {
            throw v.refuseHere("no reader rule for a context service parameter value _type '" + type + "'");
        }
        String key = primitive ? "primitiveType" : "connection";
        Protocol.PCtxParamValue out = null;
        for (String k; (k = v.next()) != null; ) {
            if (!k.equals(key)) {
                throw v.unknown();
            }
            if (primitive) {
                out = new Protocol.PCtxParamValue.Primitive(ProtocolReader.valueSpec(v.value()));
            } else {
                Protocol.PConnectionValue c = ConnectionReader.connectionValue(v.value());
                out = c instanceof Protocol.PConnectionPointer cp
                        ? new Protocol.PCtxParamValue.ConnectionPtr(cp.connection(), cp.sourceInformation())
                        : new Protocol.PCtxParamValue.ConnectionVal(c);
            }
        }
        return v.need(out, key);
    }
}
