// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.Protocol.PStereotype;
import com.legend.protocol.Protocol.PTaggedValue;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Data spaces read back -- the mirror of {@link TailEmitter}'s {@code dataSpace},
 * {@code dataSpaceContext}, {@code dataSpaceExecutable}, {@code dataSpaceLink} and
 * {@code dataSpaceSupport} rules. Lists the wire omits when unspelled read back {@code null}, as the
 * parser leaves them.
 */
final class DataSpaceReader {

    private DataSpaceReader() {
    }

    static Protocol.Element dataSpace(Fields w) {
        Protocol.PDataSpaceOperationalMetadata om = null;
        Protocol.PDataSpaceSupport support = null;
        String pkg = null;
        String name = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        List<Protocol.PDataSpaceContext> contexts = null;
        String defaultContext = null;
        String title = null;
        String description = null;
        List<Protocol.PDataSpaceExecutable> executables = null;
        List<Protocol.PDataSpaceDiagram> diagrams = null;
        List<Protocol.PPointer> featured = null;
        List<Protocol.PDataSpaceElementRef> elements = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "operationalMetadata" -> om = w.obj(DataSpaceReader::operationalMetadata);
                case "supportInfo" -> support = support(w.value());
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "executionContexts" -> contexts = w.objects("data space execution context",
                        DataSpaceReader::context);
                case "defaultExecutionContext" -> defaultContext = w.str();
                case "title" -> title = w.str();
                case "description" -> description = w.str();
                case "executables" -> executables = w.objects("data space executable", DataSpaceReader::executable);
                case "diagrams" -> diagrams = w.objects("data space diagram", DataSpaceReader::diagram);
                case "featuredDiagrams" -> featured = w.list(DomainReader::pointer);
                case "elements" -> elements = w.objects("data space element", DataSpaceReader::elementRef);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDataSpace(w.need(pkg, "package"), w.need(name, "name"),
                DomainReader.orEmpty(stereotypes), DomainReader.orEmpty(taggedValues), contexts, defaultContext,
                title, description, executables, diagrams(diagrams, featured), support, om, elements, pos);
    }

    /** The coverage regions, written only when there are some. */
    private static Protocol.PDataSpaceOperationalMetadata operationalMetadata(Fields o) {
        List<String> regions = null;
        String frequency = null;
        SourceInfo pos = null;
        for (String k; (k = o.next()) != null; ) {
            switch (k) {
                case "coverageRegions" -> regions = o.nonEmpty(o.strings());
                case "updateFrequency" -> frequency = o.str();
                case "sourceInformation" -> pos = o.span();
                default -> throw o.unknown();
            }
        }
        return new Protocol.PDataSpaceOperationalMetadata(DomainReader.orEmpty(regions), frequency, pos);
    }

    /** A typed pointer, the cursor at it, whose {@code type} the emitter writes as a constant for its slot. */
    private static Protocol.PPointer typedPointer(JsonCursor c, String type) {
        Protocol.PPointer p = DomainReader.pointer(c);
        if (!type.equals(p.type())) {
            throw Fields.refuse("a data space pointer typed '" + p.type() + "' where the wire writes " + type);
        }
        return p;
    }

    private static Protocol.PDataSpaceContext context(Fields c) {
        String name = null;
        String title = null;
        String description = null;
        Protocol.PPointer mapping = null;
        Protocol.PDataSpaceMappingProvider provider = null;
        Protocol.PPointer runtime = null;
        Protocol.PDataSpaceTestData testData = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "name" -> name = c.str();
                case "title" -> title = c.str();
                case "description" -> description = c.str();
                case "mapping" -> mapping = typedPointer(c.value(), "MAPPING");
                case "mappingProvider" -> provider = c.obj(DataSpaceReader::mappingProvider);
                case "defaultRuntime" -> runtime = typedPointer(c.value(), "RUNTIME");
                case "testData" -> testData = c.obj(DataSpaceReader::testData);
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new Protocol.PDataSpaceContext(c.need(name, "name"), title, description,
                mapping == null ? null : mapping.path(), mapping == null ? null : mapping.sourceInformation(),
                provider, runtime == null ? null : runtime.path(), runtime == null ? null : runtime.sourceInformation(),
                testData, pos);
    }

    private static Protocol.PDataSpaceMappingProvider mappingProvider(Fields p) {
        Protocol.PElementRef element = null;
        List<String> keys = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "element" -> element = EmbeddedDataReader.elementRef(p.value());
                case "keys" -> keys = p.strings();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        Protocol.PElementRef e = p.need(element, "element");
        return new Protocol.PDataSpaceMappingProvider(e.path(), e.sourceInformation(), p.need(keys, "keys"), pos);
    }

    /** A reference to a data element or another data space's test data; its span is its pointer's. */
    private static Protocol.PDataSpaceTestData testData(Fields t) {
        t.type("reference");
        Protocol.PPointer de = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "dataElement" -> de = DomainReader.pointer(t.value());
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        Protocol.PPointer p = t.need(de, "dataElement");
        String kind;
        if ("DATA".equals(p.type())) {
            kind = "Reference";
        } else if ("DATASPACE".equals(p.type())) {
            kind = "DataspaceTestData";
        } else {
            throw t.refuseHere("no reader rule for a data space test data pointer typed '" + p.type() + "'");
        }
        StoreReader.sameSpan(p.sourceInformation(), pos, "data space test data");
        return new Protocol.PDataSpaceTestData(kind, p.path(), pos);
    }

    /**
     * An executable: the template form carries its query, the element form its pointer -- typed
     * {@code FUNCTION} exactly when the path is a signature.
     */
    private static Protocol.PDataSpaceExecutable executable(Fields e) {
        String type = e.type();
        boolean template = "dataSpaceTemplateExecutable".equals(type);
        if (!template && type != null && !"dataSpacePackageableElementExecutable".equals(type)) {
            throw e.refuseHere("no reader rule for data space executable _type '" + type + "'");
        }
        String id = null;
        String title = null;
        String description = null;
        String path = null;
        SourceInfo pathSpan = null;
        ValueSpecification query = null;
        String contextKey = null;
        Protocol.PRelationElement sample = null;
        SourceInfo pos = null;
        for (String k; (k = e.next()) != null; ) {
            switch (k) {
                case "query" -> {
                    if (!template) {
                        throw e.unknown();
                    }
                    query = ProtocolReader.valueSpec(e.value());
                }
                case "executable" -> {
                    if (template) {
                        throw e.unknown();
                    }
                    if (type == null && e.kind() == JsonCursor.STRING) {
                        // older JSON: no _type (the engine's default is this kind) and the executable a bare path
                        // (PackageableElementPointer's string creator)
                        int at = e.value().offset();
                        path = e.str();
                        pathSpan = null;
                        if (path.indexOf('(') >= 0) {
                            throw Fields.refuseAt("an untyped bare executable path with a signature: " + path,
                                    e.value(), at);
                        }
                    } else {
                        Protocol.PElementRef x = e.obj(DataSpaceReader::executablePointer);
                        path = x.path();
                        pathSpan = x.sourceInformation();
                    }
                }
                case "id" -> id = e.str();
                case "title" -> title = e.str();
                case "description" -> description = e.str();
                case "executionContextKey" -> contextKey = e.str();
                case "sampleValues" -> sample = EmbeddedDataReader.relationElement(e.value());
                case "sourceInformation" -> pos = e.span();
                default -> throw e.unknown();
            }
        }
        if (template) {
            e.need(query, "query");
        } else {
            e.need(path, "executable");
        }
        return new Protocol.PDataSpaceExecutable(id, e.need(title, "title"), description, path, pathSpan, query,
                contextKey, sample, pos);
    }

    /** The element form's pointer: typed {@code FUNCTION} exactly when its path is a signature, else untyped. */
    private static Protocol.PElementRef executablePointer(Fields x) {
        String path = null;
        String ptrType = null;
        SourceInfo pos = null;
        for (String k; (k = x.next()) != null; ) {
            switch (k) {
                case "path" -> path = x.str();
                case "type" -> ptrType = x.str();
                case "sourceInformation" -> pos = x.span();
                default -> throw x.unknown();
            }
        }
        String p = x.need(path, "path");
        boolean signature = p.indexOf('(') >= 0;
        if (signature != "FUNCTION".equals(ptrType) || (ptrType != null && !"FUNCTION".equals(ptrType))) {
            throw Fields.refuse("an executable pointer typed '" + ptrType + "' for path " + p);
        }
        return new Protocol.PElementRef(p, pos);
    }

    /**
     * The diagrams, and after them older JSON's {@code featuredDiagrams} (deprecated): each a diagram titled {@code ""},
     * spanned by its pointer, as the engine's compiler and printer make of it
     * ({@code DataSpaceCompilerExtension}, {@code DataSpaceGrammarComposerExtension.renderDataSpace}).
     */
    private static @com.legend.base.Nullable List<Protocol.PDataSpaceDiagram> diagrams(
            @com.legend.base.Nullable List<Protocol.PDataSpaceDiagram> diagrams,
            @com.legend.base.Nullable List<Protocol.PPointer> featured) {
        if (featured == null) {
            return diagrams;
        }
        List<Protocol.PDataSpaceDiagram> all = diagrams == null ? new ArrayList<>() : new ArrayList<>(diagrams);
        for (Protocol.PPointer p : featured) {
            all.add(new Protocol.PDataSpaceDiagram("", null, p.path(), p.sourceInformation(), p.sourceInformation()));
        }
        return all;
    }

    private static Protocol.PDataSpaceDiagram diagram(Fields d) {
        Protocol.PElementRef ref = null;
        String title = null;
        String description = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "diagram" -> ref = EmbeddedDataReader.elementRef(d.value());
                case "title" -> title = d.str();
                case "description" -> description = d.str();
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        Protocol.PElementRef r = d.need(ref, "diagram");
        return new Protocol.PDataSpaceDiagram(d.need(title, "title"), description, r.path(), r.sourceInformation(),
                pos);
    }

    /** An element reference: {@code exclude} is written only when true. */
    private static Protocol.PDataSpaceElementRef elementRef(Fields r) {
        String path = null;
        boolean exclude = false;
        SourceInfo pos = null;
        for (String k; (k = r.next()) != null; ) {
            switch (k) {
                case "path" -> path = r.str();
                case "exclude" -> {
                    int at = r.value().offset();
                    if (!r.bool()) {
                        throw Fields.refuseAt("a data space element with exclude:false (the wire omits it)",
                                r.value(), at);
                    }
                    exclude = true;
                }
                case "sourceInformation" -> pos = r.span();
                default -> throw r.unknown();
            }
        }
        return new Protocol.PDataSpaceElementRef(r.need(path, "path"), exclude, pos);
    }

    // ---------------------------------------------------------------------
    // Support information
    // ---------------------------------------------------------------------

    private static final Map<String, Function<Fields, Protocol.PDataSpaceSupport>> SUPPORT = Map.of(
            "email", DataSpaceReader::supportEmail,
            "combined", DataSpaceReader::supportCombined,
            "full", DataSpaceReader::supportFull);

    /** The support information, the cursor at it, read by the rule its {@code _type} names. */
    private static Protocol.PDataSpaceSupport support(JsonCursor c) {
        Fields s = Fields.open(c, "data space support");
        return s.read(SUPPORT, s.type(), "data space support");
    }

    private static Protocol.PDataSpaceSupport supportEmail(Fields s) {
        String address = null;
        String documentationUrl = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "address" -> address = s.str();
                case "documentationUrl" -> documentationUrl = s.str();
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PDataSpaceSupport.PSupportEmail(s.need(address, "address"), documentationUrl, pos);
    }

    private static Protocol.PDataSpaceSupport supportCombined(Fields s) {
        String documentationUrl = null;
        String website = null;
        String faqUrl = null;
        String supportUrl = null;
        List<String> emails = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "documentationUrl" -> documentationUrl = s.str();
                case "website" -> website = s.str();
                case "faqUrl" -> faqUrl = s.str();
                case "supportUrl" -> supportUrl = s.str();
                case "emails" -> emails = s.strings();
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PDataSpaceSupport.PSupportCombined(documentationUrl, website, faqUrl, supportUrl, emails,
                pos);
    }

    private static Protocol.PDataSpaceSupport supportFull(Fields s) {
        Protocol.PDataSpaceLink documentation = null;
        Protocol.PDataSpaceLink website = null;
        Protocol.PDataSpaceLink faqUrl = null;
        Protocol.PDataSpaceLink supportUrl = null;
        List<Protocol.PDataSpaceEmail> emails = null;
        List<Protocol.PDataSpaceExpertise> expertise = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "documentation" -> documentation = s.obj(DataSpaceReader::link);
                case "website" -> website = s.obj(DataSpaceReader::link);
                case "faqUrl" -> faqUrl = s.obj(DataSpaceReader::link);
                case "supportUrl" -> supportUrl = s.obj(DataSpaceReader::link);
                case "emails" -> emails = s.objects("data space support email", DataSpaceReader::email);
                case "expertise" -> expertise = s.objects("data space expertise", DataSpaceReader::expertise);
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PDataSpaceSupport.PSupportFull(documentation, website, faqUrl, supportUrl, emails,
                expertise, pos);
    }

    private static Protocol.PDataSpaceLink link(Fields l) {
        String label = null;
        String url = null;
        SourceInfo pos = null;
        for (String k; (k = l.next()) != null; ) {
            switch (k) {
                case "label" -> label = l.str();
                case "url" -> url = l.str();
                case "sourceInformation" -> pos = l.span();
                default -> throw l.unknown();
            }
        }
        return new Protocol.PDataSpaceLink(label, l.need(url, "url"), pos);
    }

    private static Protocol.PDataSpaceEmail email(Fields e) {
        String title = null;
        String address = null;
        SourceInfo pos = null;
        for (String k; (k = e.next()) != null; ) {
            switch (k) {
                case "title" -> title = e.str();
                case "address" -> address = e.str();
                case "sourceInformation" -> pos = e.span();
                default -> throw e.unknown();
            }
        }
        return new Protocol.PDataSpaceEmail(e.need(title, "title"), e.need(address, "address"), pos);
    }

    private static Protocol.PDataSpaceExpertise expertise(Fields e) {
        String description = null;
        List<String> expertIds = null;
        SourceInfo pos = null;
        for (String k; (k = e.next()) != null; ) {
            switch (k) {
                case "description" -> description = e.str();
                case "expertIds" -> expertIds = e.strings();
                case "sourceInformation" -> pos = e.span();
                default -> throw e.unknown();
            }
        }
        return new Protocol.PDataSpaceExpertise(description, expertIds, pos);
    }
}
