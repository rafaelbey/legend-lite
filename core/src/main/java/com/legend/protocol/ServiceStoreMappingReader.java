// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.List;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * A {@code _type:"serviceStore"} class mapping read back -- the mirror of {@link MappingEmitter}'s
 * {@code serviceStoreClassMapping}, {@code servicePtr}, {@code groupPtr} and {@code transformLambda}:
 * local mapping properties, and per service its path offset, request build info and the dotted service
 * pointer (parent groups nested outermost-last on the wire). Each object is one switch over its fields
 * ({@link Fields}).
 */
final class ServiceStoreMappingReader {

    private ServiceStoreMappingReader() {
    }

    static Protocol.PClassMapping serviceStore(Fields w) {
        String cls = null;
        SourceInfo classPos = null;
        String id = null;
        Boolean root = null;
        List<Protocol.PServiceStoreLocalProp> locals = null;
        List<Protocol.PServiceMapping> services = null;
        String extendsId = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "class" -> cls = w.str();
                case "classSourceInformation" -> classPos = w.span();
                case "id" -> id = w.str();
                case "root" -> root = w.bool();
                case "localMappingProperties" -> locals = w.objects("service store local property",
                        ServiceStoreMappingReader::localProp);
                case "servicesMapping" -> services = w.objects("service mapping",
                        ServiceStoreMappingReader::serviceMapping);
                case "extendsClassMappingId" -> extendsId = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PServiceStoreClassMapping(w.need(cls, "class"), classPos, id, w.need(root, "root"),
                w.need(locals, "localMappingProperties"), w.need(services, "servicesMapping"), pos, extendsId);
    }

    /** A local property's multiplicity: its lower bound, and its upper bound when it has one. */
    private record Bounds(int lower, @com.legend.base.Nullable Integer upper) {
    }

    private static Protocol.PServiceStoreLocalProp localProp(Fields p) {
        Bounds bounds = null;
        String name = null;
        String type = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "multiplicity" -> bounds = p.obj(ServiceStoreMappingReader::bounds);
                case "name" -> name = p.str();
                case "type" -> type = p.str();
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        Bounds b = p.need(bounds, "multiplicity");
        return new Protocol.PServiceStoreLocalProp(p.need(name, "name"), p.need(type, "type"), b.lower(), b.upper(),
                pos);
    }

    private static Bounds bounds(Fields m) {
        Integer lower = null;
        Integer upper = null;
        for (String k; (k = m.next()) != null; ) {
            switch (k) {
                case "lowerBound" -> lower = m.integer();
                case "upperBound" -> upper = m.integer();
                default -> throw m.unknown();
            }
        }
        return new Bounds(m.need(lower, "lowerBound"), upper);
    }

    private static Protocol.PServiceMapping serviceMapping(Fields s) {
        Protocol.PPathOffset offset = null;
        Protocol.PRequestBuildInfo request = null;
        Protocol.PServicePtr service = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "pathOffset" -> offset = s.obj(ServiceStoreMappingReader::pathOffset);
                case "requestBuildInfo" -> request = s.obj(ServiceStoreMappingReader::request);
                case "service" -> service = servicePtr(s);
                case "sourceInformation" -> pos = s.span();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PServiceMapping(s.need(service, "service"), offset, request, pos);
    }

    /** A path offset: each segment, its property, and the arguments the engine's PropertyPathElement carries. */
    private static Protocol.PPathOffset pathOffset(Fields po) {
        List<String> path = null;
        List<List<ValueSpecification>> arguments = null;
        String startType = null;
        for (String k; (k = po.next()) != null; ) {
            switch (k) {
                case "path" -> {
                    List<String> properties = new ArrayList<>();
                    List<List<ValueSpecification>> args = new ArrayList<>();
                    JsonCursor a = po.array();
                    while (a.nextItem()) {
                        Fields.open(a, "path offset segment").read(seg -> {
                            seg.type("propertyPath");
                            String property = null;
                            List<ValueSpecification> parameters = null;
                            for (String f; (f = seg.next()) != null; ) {
                                switch (f) {
                                    case "property" -> property = seg.str();
                                    case "parameters" -> parameters = seg.list(ProtocolReader::valueSpec);
                                    default -> throw seg.unknown();
                                }
                            }
                            properties.add(seg.need(property, "property"));
                            args.add(orEmpty(parameters));
                            return properties;
                        });
                    }
                    path = properties;
                    arguments = args;
                }
                case "startType" -> startType = po.str();
                default -> throw po.unknown();
            }
        }
        return new Protocol.PPathOffset(po.need(startType, "startType"), po.need(path, "path"),
                po.need(arguments, "path"));
    }

    private static Protocol.PRequestBuildInfo request(Fields r) {
        Protocol.PBodyBuildInfo body = null;
        Protocol.PParametersBuildInfo params = null;
        SourceInfo pos = null;
        for (String k; (k = r.next()) != null; ) {
            switch (k) {
                case "requestBodyBuildInfo" -> body = r.obj(ServiceStoreMappingReader::body);
                case "requestParametersBuildInfo" -> params = r.obj(ServiceStoreMappingReader::parameters);
                case "sourceInformation" -> pos = r.span();
                default -> throw r.unknown();
            }
        }
        if (body == null && params == null) {
            throw Fields.refuse("a request build info with neither body nor parameters");
        }
        return new Protocol.PRequestBuildInfo(params, body, pos);
    }

    private static Protocol.PBodyBuildInfo body(Fields b) {
        Transform t = null;
        SourceInfo pos = null;
        for (String k; (k = b.next()) != null; ) {
            switch (k) {
                case "transform" -> t = transform(b.value());
                case "sourceInformation" -> pos = b.span();
                default -> throw b.unknown();
            }
        }
        Transform transform = b.need(t, "transform");
        return new Protocol.PBodyBuildInfo(transform.expr(), transform.span(), pos);
    }

    private static Protocol.PParametersBuildInfo parameters(Fields p) {
        List<Protocol.PParameterBuildInfo> entries = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "parameterBuildInfoList" -> entries = p.objects("parameter build info",
                        ServiceStoreMappingReader::parameter);
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PParametersBuildInfo(p.need(entries, "parameterBuildInfoList"), pos);
    }

    private static Protocol.PParameterBuildInfo parameter(Fields e) {
        Transform t = null;
        String parameter = null;
        SourceInfo pos = null;
        for (String k; (k = e.next()) != null; ) {
            switch (k) {
                case "transform" -> t = transform(e.value());
                case "serviceParameter" -> parameter = e.str();
                case "sourceInformation" -> pos = e.span();
                default -> throw e.unknown();
            }
        }
        Transform transform = e.need(t, "transform");
        return new Protocol.PParameterBuildInfo(e.need(parameter, "serviceParameter"), transform.expr(),
                transform.span(), pos);
    }

    /** A transform: a parameterless lambda over one expression, spanning that expression. */
    private record Transform(ValueSpecification expr, @com.legend.base.Nullable SourceInfo span) {
    }

    private static Transform transform(JsonCursor c) {
        return Fields.open(c, "transform lambda").read(l -> {
            l.type("lambda");
            boolean parameters = false;
            List<ValueSpecification> body = null;
            SourceInfo pos = null;
            for (String k; (k = l.next()) != null; ) {
                switch (k) {
                    case "parameters" -> {
                        l.emptyArray();
                        parameters = true;
                    }
                    case "body" -> body = l.list(ProtocolReader::valueSpec);
                    case "sourceInformation" -> pos = l.span();
                    default -> throw l.unknown();
                }
            }
            l.need(parameters, "parameters");
            List<ValueSpecification> b = l.need(body, "body");
            if (b.size() != 1) {
                throw Fields.refuse("a transform lambda with " + b.size() + " statements");
            }
            return new Transform(b.get(0), pos);
        });
    }

    /** A service pointer level read: its store, and its segments from the outermost group to it. */
    private record Chain(String store, List<Protocol.PServiceSegment> segments) {
    }

    /** The dotted service pointer, the field's value: groups nest as {@code parent}s, the service store named at
     *  every level. */
    private static Protocol.PServicePtr servicePtr(Fields s) {
        Chain chain = s.obj(p -> level(p, "service"));
        return new Protocol.PServicePtr(chain.store(), chain.segments());
    }

    private static Chain level(Fields s, String nameKey) {
        Chain parent = null;
        String store = null;
        String name = null;
        SourceInfo pos = null;
        for (String k; (k = s.next()) != null; ) {
            if (k.equals(nameKey)) {
                name = s.str();
            } else {
                switch (k) {
                    case "parent" -> parent = s.obj(g -> level(g, "serviceGroup"));
                    case "serviceStore" -> store = s.str();
                    case "sourceInformation" -> pos = s.span();
                    default -> throw s.unknown();
                }
            }
        }
        String st = s.need(store, "serviceStore");
        List<Protocol.PServiceSegment> segments = new ArrayList<>(4);
        if (parent != null) {
            if (!st.equals(parent.store())) {
                throw Fields.refuse("a service group pointer naming another service store");
            }
            segments.addAll(parent.segments());
        }
        segments.add(new Protocol.PServiceSegment(s.need(name, nameKey), pos));
        return new Chain(st, segments);
    }
}
