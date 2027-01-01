// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.PackageableElementPtr;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * A mapping's CLASS mappings read back -- the mirror of {@link MappingEmitter}'s class-mapping arms:
 * relational, pureInstance, operation, mergeOperation, relation, aggregationAware, functionInstance,
 * serviceStore and MongoDB, with their property mappings ({@link PropertyMappingReader}). What the wire
 * does not carry comes back as the record's absent value: an operation's or an aggregation-aware
 * mapping's {@code extends} id, an aggregation-aware property mapping's transform. Each object is one switch over
 * its fields ({@link Fields}).
 */
final class ClassMappingReader {

    private ClassMappingReader() {
    }

    /** The reader rule for each class-mapping {@code _type}. */
    private static final Map<String, Function<Fields, Protocol.PClassMapping>> CLASS_MAPPINGS = Map.of(
            "relational", ClassMappingReader::relational,
            "pureInstance", ClassMappingReader::pure,
            "operation", ClassMappingReader::operation,
            "mergeOperation", ClassMappingReader::merge,
            "relation", RelationMappingReader::relation,
            "aggregationAware", ClassMappingReader::aggregationAware,
            "functionInstance", ClassMappingReader::function,
            "serviceStore", ServiceStoreMappingReader::serviceStore,
            "MongoDB", ClassMappingReader::mongo);

    /** An aggregation-aware mapping's set implementations: relational, pure or function only. */
    private static final Map<String, Function<Fields, Protocol.PClassMapping>> NESTED = Map.of(
            "relational", ClassMappingReader::relational,
            "pureInstance", ClassMappingReader::pure,
            "functionInstance", ClassMappingReader::function);

    /** A class mapping, the cursor at it. */
    static Protocol.PClassMapping classMapping(JsonCursor c) {
        Fields w = Fields.open(c, "class mapping");
        return w.read(CLASS_MAPPINGS, w.type(), "class mapping");
    }

    private static Protocol.PClassMapping nested(JsonCursor c) {
        Fields w = Fields.open(c, "nested class mapping");
        String type = w.type();
        if (type == null || !NESTED.containsKey(type)) {
            throw w.refuseHere("no reader rule for a nested class mapping of _type '" + type + "'");
        }
        return w.read(NESTED, type, "nested class mapping");
    }

    private static Protocol.PClassMapping relational(Fields w) {
        String cls = null;
        SourceInfo classPos = null;
        String id = null;
        Boolean root = null;
        Boolean distinct = null;
        String extendsId = null;
        Protocol.PFilterMapping filter = null;
        List<Protocol.PRelOp> groupBy = null;
        Protocol.PTablePtr main = null;
        List<Protocol.PRelOp> primaryKey = null;
        List<Protocol.PPropertyMapping> lines = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "class" -> cls = w.str();
                case "classSourceInformation" -> classPos = w.span();
                case "id" -> id = w.str();
                case "root" -> root = w.bool();
                case "distinct" -> distinct = w.bool();
                case "extendsClassMappingId" -> extendsId = w.str();
                case "filter" -> filter = w.obj(ClassMappingReader::filterMapping);
                case "groupBy" -> groupBy = w.list(StoreReader::relOp);
                case "mainTable" -> main = StoreReader.tablePtr(w.value());
                case "primaryKey" -> primaryKey = w.list(StoreReader::relOp);
                case "propertyMappings" -> lines = w.list(PropertyMappingReader::relational);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        // each list empty when older JSON leaves it out, as the engine's relational class mappings start it
        return new Protocol.PClassMappingRel(w.need(cls, "class"), classPos, id, w.need(root, "root"),
                w.need(distinct, "distinct"), extendsId, filter, orEmpty(groupBy), main, orEmpty(primaryKey),
                orEmpty(lines), pos);
    }

    /** A relational class mapping's {@code ~filter}: its pointer, and its joins (none when left out, as the engine's
     *  FilterMapping starts them). */
    private static Protocol.PFilterMapping filterMapping(Fields f) {
        String[] ptr = null;
        List<Protocol.PJoinPtr> joins = null;
        SourceInfo pos = null;
        for (String k; (k = f.next()) != null; ) {
            switch (k) {
                case "filter" -> ptr = f.obj(ClassMappingReader::filterPointer);
                case "joins" -> joins = f.list(StoreReader::joinPtr);
                case "sourceInformation" -> pos = f.span();
                default -> throw f.unknown();
            }
        }
        String[] p = f.need(ptr, "filter");
        return new Protocol.PFilterMapping(p[0], p[1], orEmpty(joins), pos);
    }

    private static String[] filterPointer(Fields p) {
        String db = null;
        String name = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "db" -> db = p.str();
                case "name" -> name = p.str();
                default -> throw p.unknown();
            }
        }
        return new String[] {p.need(db, "db"), p.need(name, "name")};
    }

    private static Protocol.PClassMapping pure(Fields w) {
        String cls = null;
        SourceInfo classPos = null;
        String extendsId = null;
        String id = null;
        Boolean root = null;
        String srcClass = null;
        SourceInfo srcPos = null;
        List<ValueSpecification> filter = null;
        List<Protocol.PPurePropertyMapping> lines = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "class" -> cls = w.str();
                case "classSourceInformation" -> classPos = w.span();
                case "extendsClassMappingId" -> extendsId = w.str();
                case "id" -> id = w.str();
                case "root" -> root = w.bool();
                case "srcClass" -> srcClass = w.str();
                case "sourceClassSourceInformation" -> srcPos = w.span();
                case "filter" -> filter = bareLambda(w.value(), "pure filter");
                case "propertyMappings" -> lines = w.list(PropertyMappingReader::pure);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        if (srcClass == null && srcPos != null) {
            throw Fields.refuse("a sourceClassSourceInformation without its srcClass");
        }
        return new Protocol.PClassMappingPure(w.need(cls, "class"), classPos, extendsId, id, w.need(root, "root"),
                srcClass, srcPos, filter, w.need(lines, "propertyMappings"), pos);
    }

    /** {@code {"_type":"lambda","body":[..],"parameters":[]}} with NO span, the cursor at it: its body. */
    static List<ValueSpecification> bareLambda(JsonCursor c, String what) {
        return Fields.open(c, what + " lambda").read(l -> {
            l.type("lambda");
            boolean parameters = false;
            List<ValueSpecification> body = null;
            for (String k; (k = l.next()) != null; ) {
                switch (k) {
                    case "parameters" -> {
                        l.emptyArray();
                        parameters = true;
                    }
                    case "body" -> body = l.list(ProtocolReader::valueSpec);
                    default -> throw l.unknown();
                }
            }
            l.need(parameters, "parameters");
            return l.need(body, "body");
        });
    }

    /**
     * A bare lambda that older JSON (the engine's Pure-side serializer) writes with the one parameter the engine
     * binds itself, {@code bound}: the same lambda. {@code typeIgnored} says whether the engine ignores a declared
     * type there too (a model-to-model transform's {@code src}: {@code HelperMappingBuilder
     * .processPurePropertyMappingTransform} reads the body alone) or would use it (an untyped {@code this} only:
     * {@code ValueSpecificationBuilder.visit(Variable)} declares a typed one).
     */
    static List<ValueSpecification> bareLambda(JsonCursor c, String what, String bound, boolean typeIgnored) {
        return Fields.open(c, what + " lambda").read(l -> {
            l.type("lambda");
            List<ValueSpecification> body = null;
            for (String k; (k = l.next()) != null; ) {
                switch (k) {
                    case "parameters" -> {
                        int n = l.count();
                        if (n > 1) {
                            throw Fields.refuse(what + " lambda with " + n + " parameters");
                        }
                        JsonCursor a = l.array();
                        while (a.nextItem()) {
                            DomainReader.engineBound(a, what + " lambda", bound, typeIgnored);
                        }
                    }
                    case "body" -> body = l.list(ProtocolReader::valueSpec);
                    default -> throw l.unknown();
                }
            }
            return l.need(body, "body");
        });
    }

    /** A span-less lambda wrapping exactly one statement, the cursor at it. */
    static ValueSpecification bareLambdaOne(JsonCursor c, String what) {
        return one(bareLambda(c, what), what);
    }

    /** {@link #bareLambdaOne}, older JSON's untyped {@code $this} declared (the engine binds it from the class). */
    private static ValueSpecification bareLambdaOneOverThis(JsonCursor c, String what) {
        return one(bareLambda(c, what, "this", false), what);
    }

    private static ValueSpecification one(List<ValueSpecification> body, String what) {
        if (body.size() != 1) {
            throw Fields.refuse(what + " lambda with " + body.size() + " statements (the record holds one)");
        }
        return body.get(0);
    }

    private static Protocol.PClassMapping operation(Fields w) {
        String cls = null;
        SourceInfo classPos = null;
        String id = null;
        String extendsId = null;
        Boolean root = null;
        String operation = null;
        List<String> parameters = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "class" -> cls = w.str();
                case "classSourceInformation" -> classPos = w.span();
                case "id" -> id = w.str();
                case "extendsClassMappingId" -> extendsId = w.str();
                case "root" -> root = w.bool();
                case "operation" -> operation = w.str();
                case "parameters" -> parameters = w.strings();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PClassMappingOperation(w.need(cls, "class"), classPos, id, extendsId, w.need(root, "root"),
                operation, w.need(parameters, "parameters"), pos);
    }

    /** {@code merge_...([p1,p2], {lambda})}: operation MERGE and the typed lambda wrapped in a bare one. */
    private static Protocol.PClassMapping merge(Fields w) {
        boolean operation = false;
        String cls = null;
        SourceInfo classPos = null;
        String id = null;
        Boolean root = null;
        List<String> parameters = null;
        ValueSpecification validation = null;
        String extendsId = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "operation" -> {
                    w.constant("MERGE");
                    operation = true;
                }
                case "class" -> cls = w.str();
                case "classSourceInformation" -> classPos = w.span();
                case "id" -> id = w.str();
                case "root" -> root = w.bool();
                case "parameters" -> parameters = w.strings();
                case "validationFunction" -> validation = bareLambdaOne(w.value(), "merge validation");
                case "extendsClassMappingId" -> extendsId = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        w.need(operation, "operation");
        return new Protocol.PClassMappingMergeOperation(w.need(cls, "class"), classPos, id, w.need(root, "root"),
                w.need(parameters, "parameters"), w.need(validation, "validationFunction"), pos, extendsId);
    }

    private static Protocol.PClassMapping function(Fields w) {
        String cls = null;
        SourceInfo classPos = null;
        String id = null;
        String extendsId = null;
        Boolean root = null;
        String kind = null;
        PackageableElementPtr ptr = null;
        LambdaFunction lambda = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "class" -> cls = w.str();
                case "classSourceInformation" -> classPos = w.span();
                case "id" -> id = w.str();
                case "extendsClassMappingId" -> extendsId = w.str();
                case "root" -> root = w.bool();
                case "kind" -> kind = w.str();
                case "function" -> ptr = MappingReader.elementPointer(w, "a functionInstance class mapping");
                case "bodyLambda" -> lambda = ProtocolReader.lambda(w.value());
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        if ((ptr == null) == (lambda == null)) {
            throw Fields.refuse("a functionInstance class mapping is EITHER a function or a body lambda");
        }
        return new Protocol.PClassMappingFunction(w.need(cls, "class"), classPos, id, extendsId, w.need(root, "root"),
                w.need(kind, "kind"), ptr, lambda, pos);
    }

    /** The main collection may be left out, as the grammar's {@code ~mainCollection} may. */
    private static Protocol.PClassMapping mongo(Fields w) {
        String cls = null;
        String id = null;
        Boolean root = null;
        String storePath = null;
        String mainCollection = null;
        String bindingPath = null;
        String extendsId = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "class" -> cls = w.str();
                case "id" -> id = w.str();
                case "root" -> root = w.bool();
                case "storePath" -> storePath = w.str();
                case "mainCollectionName" -> mainCollection = w.str();
                case "bindingPath" -> bindingPath = w.str();
                case "extendsClassMappingId" -> extendsId = w.str();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PClassMappingMongoDb(w.need(cls, "class"), id, w.need(root, "root"), storePath,
                mainCollection, bindingPath, extendsId);
    }

    // ---------------------------------------------------------------------
    // Aggregation aware
    // ---------------------------------------------------------------------

    private static Protocol.PClassMapping aggregationAware(Fields w) {
        List<Protocol.PPurePropertyMapping> lines = null;
        String cls = null;
        String id = null;
        List<Protocol.PAggregateSetImplementation> sets = null;
        Protocol.PClassMapping main = null;
        Boolean root = null;
        String extendsId = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "propertyMappings" -> lines = w.nonEmpty(w.list(PropertyMappingReader::aggregationAware));
                case "class" -> cls = w.str();
                case "id" -> id = w.str();
                case "aggregateSetImplementations" -> sets = w.objects("aggregate set implementation",
                        ClassMappingReader::aggregateSet);
                case "mainSetImplementation" -> main = nested(w.value());
                case "root" -> root = w.bool();
                case "extendsClassMappingId" -> extendsId = w.str();
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PClassMappingAggregationAware(w.need(cls, "class"), w.need(id, "id"),
                w.need(sets, "aggregateSetImplementations"), w.need(main, "mainSetImplementation"), orEmpty(lines),
                w.need(root, "root"), pos, extendsId);
    }

    /** An aggregate specification: whether it can aggregate, its values and its group-by functions. */
    private record AggregateSpec(boolean canAggregate, List<Protocol.PAggregateValue> values,
            List<ValueSpecification> groupBy) {
    }

    private static Protocol.PAggregateSetImplementation aggregateSet(Fields a) {
        AggregateSpec spec = null;
        Integer index = null;
        Protocol.PClassMapping set = null;
        for (String k; (k = a.next()) != null; ) {
            switch (k) {
                case "aggregateSpecification" -> spec = a.obj(ClassMappingReader::aggregateSpec);
                case "index" -> index = a.integer();
                case "setImplementation" -> set = nested(a.value());
                default -> throw a.unknown();
            }
        }
        AggregateSpec s = a.need(spec, "aggregateSpecification");
        return new Protocol.PAggregateSetImplementation(s.canAggregate(), s.groupBy(), s.values(), a.need(index, "index"),
                a.need(set, "setImplementation"));
    }

    private static AggregateSpec aggregateSpec(Fields spec) {
        List<Protocol.PAggregateValue> values = null;
        Boolean canAggregate = null;
        List<ValueSpecification> groupBy = null;
        for (String k; (k = spec.next()) != null; ) {
            switch (k) {
                case "aggregateValues" -> values = spec.objects("aggregate value", ClassMappingReader::aggregateValue);
                case "canAggregate" -> canAggregate = spec.bool();
                case "groupByFunctions" -> groupBy = spec.objects("group by function", ClassMappingReader::groupBy);
                default -> throw spec.unknown();
            }
        }
        return new AggregateSpec(spec.need(canAggregate, "canAggregate"), spec.need(values, "aggregateValues"),
                spec.need(groupBy, "groupByFunctions"));
    }

    private static Protocol.PAggregateValue aggregateValue(Fields v) {
        ValueSpecification map = null;
        ValueSpecification aggregate = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "mapFn" -> map = bareLambdaOneOverThis(v.value(), "aggregate map");
                case "aggregateFn" -> aggregate = bareLambdaOne(v.value(), "aggregate function");
                default -> throw v.unknown();
            }
        }
        return new Protocol.PAggregateValue(v.need(map, "mapFn"), v.need(aggregate, "aggregateFn"));
    }

    private static ValueSpecification groupBy(Fields g) {
        ValueSpecification fn = null;
        for (String k; (k = g.next()) != null; ) {
            if (k.equals("groupByFn")) {
                fn = bareLambdaOneOverThis(g.value(), "group by");
            } else {
                throw g.unknown();
            }
        }
        return g.need(fn, "groupByFn");
    }
}
