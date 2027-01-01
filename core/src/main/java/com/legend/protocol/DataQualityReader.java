// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.Protocol.PStereotype;
import com.legend.protocol.Protocol.PTaggedValue;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;

/**
 * The DataQuality trio read back -- the mirror of {@link TailEmitter}'s {@code dataQualityValidation}
 * (context, validation tree, filter), {@code dataqualityRelationValidation},
 * {@code dataQualityRelationComparison} and their owner-prefixed test suites.
 */
final class DataQualityReader {

    private DataQualityReader() {
    }

    private static final String MAPPING_AND_RUNTIME = "mappingAndRuntimeDataQualityExecutionContext";
    private static final String DATA_SPACE = "dataSpaceDataQualityExecutionContext";

    /** The validation's context: its kind, its first pointer, and its second (a runtime's pointer, or a data
     *  space's context name, unspanned). */
    private record Context(String kind, String path, @com.legend.base.Nullable SourceInfo pathSpan, String second,
            @com.legend.base.Nullable SourceInfo secondSpan) {
    }

    static Protocol.Element validation(Fields w) {
        Context ctx = null;
        LambdaFunction filter = null;
        String pkg = null;
        String name = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        Protocol.PDqTreeNode tree = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "context" -> ctx = w.obj(DataQualityReader::context);
                case "filter" -> filter = ProtocolReader.lambda(w.value());
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "dataQualityRootGraphFetchTree" -> tree = tree(w.value(), true);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        Context c = w.need(ctx, "context");
        return new Protocol.PDataQualityValidation(w.need(pkg, "package"), w.need(name, "name"),
                w.need(stereotypes, "stereotypes"), w.need(taggedValues, "taggedValues"), c.kind(), c.path(),
                c.pathSpan(), c.second(), c.secondSpan(), w.need(tree, "dataQualityRootGraphFetchTree"), filter, pos);
    }

    private static Context context(Fields ctx) {
        String type = ctx.type();
        boolean mappingAndRuntime = MAPPING_AND_RUNTIME.equals(type);
        if (!mappingAndRuntime && !DATA_SPACE.equals(type)) {
            throw ctx.refuseHere("no reader rule for DataQuality context _type '" + type + "'");
        }
        Protocol.PPointer mapping = null;
        Protocol.PPointer runtime = null;
        Protocol.PPointer dataSpace = null;
        String context = null;
        for (String k; (k = ctx.next()) != null; ) {
            switch (k) {
                case "mapping" -> {
                    if (!mappingAndRuntime) {
                        throw ctx.unknown();
                    }
                    mapping = typedPointer(ctx.value(), "MAPPING");
                }
                case "runtime" -> {
                    if (!mappingAndRuntime) {
                        throw ctx.unknown();
                    }
                    runtime = typedPointer(ctx.value(), "RUNTIME");
                }
                case "dataSpace" -> {
                    if (mappingAndRuntime) {
                        throw ctx.unknown();
                    }
                    dataSpace = typedPointer(ctx.value(), "DATASPACE");
                }
                case "context" -> {
                    if (mappingAndRuntime) {
                        throw ctx.unknown();
                    }
                    context = ctx.str();
                }
                default -> throw ctx.unknown();
            }
        }
        if (mappingAndRuntime) {
            Protocol.PPointer m = ctx.need(mapping, "mapping");
            Protocol.PPointer r = ctx.need(runtime, "runtime");
            return new Context("fromMappingAndRuntime", m.path(), m.sourceInformation(), r.path(),
                    r.sourceInformation());
        }
        Protocol.PPointer ds = ctx.need(dataSpace, "dataSpace");
        return new Context("fromDataSpace", ds.path(), ds.sourceInformation(), ctx.need(context, "context"), null);
    }

    private static Protocol.PPointer typedPointer(JsonCursor c, String type) {
        Protocol.PPointer p = DomainReader.pointer(c);
        if (!type.equals(p.type())) {
            throw Fields.refuse("a DataQuality context pointer typed " + p.type() + ", expected " + type);
        }
        return p;
    }

    /**
     * A validation-tree node, the cursor at it: the root names its class, a property node its property, with the alias
     * and arguments the engine's {@code PropertyGraphFetchTree} carries.
     */
    private static Protocol.PDqTreeNode tree(JsonCursor c, boolean root) {
        return Fields.open(c, "DataQuality tree").read(n -> {
            n.type(root ? "dataQualityRootGraphFetchTree" : "dataQualityPropertyGraphFetchTree");
            boolean subTypeTrees = false;
            String className = null;
            String property = null;
            String alias = null;
            List<ValueSpecification> parameters = null;
            List<String> constraints = null;
            List<Protocol.PDqTreeNode> subTrees = null;
            String subType = null;
            SourceInfo pos = null;
            for (String k; (k = n.next()) != null; ) {
                switch (k) {
                    case "subTypeTrees" -> {
                        n.emptyArray();
                        subTypeTrees = true;
                    }
                    case "class" -> {
                        if (!root) {
                            throw n.unknown();
                        }
                        className = n.str();
                    }
                    case "property" -> {
                        if (root) {
                            throw n.unknown();
                        }
                        property = n.str();
                    }
                    case "alias" -> {
                        if (root) {
                            throw n.unknown();
                        }
                        alias = n.str();
                    }
                    case "parameters" -> {
                        if (root) {
                            throw n.unknown();
                        }
                        parameters = n.list(ProtocolReader::valueSpec);
                    }
                    case "constraints" -> constraints = n.strings();
                    case "subTrees" -> subTrees = n.list(t -> tree(t, false));
                    case "subType" -> subType = n.str();
                    case "sourceInformation" -> pos = n.span();
                    default -> throw n.unknown();
                }
            }
            n.need(subTypeTrees, "subTypeTrees");
            return new Protocol.PDqTreeNode(root ? n.need(className, "class") : null,
                    root ? null : n.need(property, "property"), n.need(constraints, "constraints"),
                    n.need(subTrees, "subTrees"), subType, pos, alias, DomainReader.orEmpty(parameters));
        });
    }

    static Protocol.Element relationValidation(Fields w) {
        String pkg = null;
        String name = null;
        List<PStereotype> stereotypes = null;
        List<PTaggedValue> taggedValues = null;
        LambdaFunction query = null;
        List<Protocol.PDqRelationCheck> validations = null;
        List<Protocol.PDqTestSuite> suites = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "query" -> query = ProtocolReader.lambda(w.value());
                case "validations" -> validations = w.objects("relation validation", DataQualityReader::check);
                case "testSuites" -> suites = testSuites(w, "dataQualityRelationValidation");
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDataQualityRelationValidation(w.need(pkg, "package"), w.need(name, "name"),
                w.need(stereotypes, "stereotypes"), w.need(taggedValues, "taggedValues"), w.need(query, "query"),
                w.need(validations, "validations"), suites, pos);
    }

    private static Protocol.PDqRelationCheck check(Fields c) {
        String name = null;
        String description = null;
        LambdaFunction assertion = null;
        String type = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "name" -> name = c.str();
                case "description" -> description = c.str();
                case "assertion" -> assertion = ProtocolReader.lambda(c.value());
                case "type" -> type = c.str();
                default -> throw c.unknown();
            }
        }
        return new Protocol.PDqRelationCheck(c.need(name, "name"), description, c.need(assertion, "assertion"),
                type);
    }

    /** The comparison's strategy: {@code md5Hash} on the wire is the grammar's {@code MD5Hash}. */
    static Protocol.Element relationComparison(Fields w) {
        Protocol.PReconStrategy strategy = null;
        Double expected = null;
        String pkg = null;
        String name = null;
        LambdaFunction source = null;
        LambdaFunction target = null;
        List<String> keys = null;
        List<String> columns = null;
        List<Protocol.PDqTestSuite> suites = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "strategy" -> strategy = w.obj(DataQualityReader::strategy);
                case "expectedMatch" -> expected = w.dbl();
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "source" -> source = ProtocolReader.lambda(w.value());
                case "target" -> target = ProtocolReader.lambda(w.value());
                case "keys" -> keys = w.strings();
                case "columnsToCompare" -> columns = w.strings();
                case "testSuites" -> suites = testSuites(w, "dataQualityRelationComparison");
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PDataQualityRelationComparison(w.need(pkg, "package"), w.need(name, "name"),
                w.need(source, "source"), w.need(target, "target"), w.need(keys, "keys"),
                w.need(columns, "columnsToCompare"), expected, w.need(strategy, "strategy"), suites, pos);
    }

    private static Protocol.PReconStrategy strategy(Fields s) {
        s.type("md5Hash");
        String sourceHash = null;
        String targetHash = null;
        Boolean aggregated = null;
        for (String k; (k = s.next()) != null; ) {
            switch (k) {
                case "sourceHashColumn" -> sourceHash = s.str();
                case "targetHashColumn" -> targetHash = s.str();
                case "aggregatedHash" -> aggregated = s.bool();
                default -> throw s.unknown();
            }
        }
        return new Protocol.PReconStrategy("MD5Hash", sourceHash, targetHash, aggregated);
    }

    /** The Testable block, the field's value: suites and tests carry the OWNER's type name as their {@code _type}
     *  prefix. */
    private static List<Protocol.PDqTestSuite> testSuites(Fields w, String owner) {
        return w.objects(owner + " test suite", s -> {
            s.type(owner + "TestSuite");
            Protocol.PDqTestData data = null;
            String id = null;
            List<Protocol.PDqTest> tests = null;
            SourceInfo pos = null;
            for (String k; (k = s.next()) != null; ) {
                switch (k) {
                    case "testData" -> data = s.obj(DataQualityReader::testData);
                    case "id" -> id = s.str();
                    case "tests" -> tests = s.objects(owner + " test", t -> test(t, owner));
                    case "sourceInformation" -> pos = s.span();
                    default -> throw s.unknown();
                }
            }
            return new Protocol.PDqTestSuite(s.need(id, "id"), data, s.need(tests, "tests"), pos);
        });
    }

    private static Protocol.PDqTestData testData(Fields d) {
        List<Protocol.PDqStoreData> data = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "testData" -> data = d.objects("DataQuality test data", DataQualityReader::storeData);
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        return new Protocol.PDqTestData(d.need(data, "testData"), pos);
    }

    private static Protocol.PDqTest test(Fields t, String owner) {
        t.type(owner + "Test");
        String id = null;
        List<Protocol.PTestAssertion> assertions = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "id" -> id = t.str();
                case "assertions" -> assertions = t.list(EmbeddedDataReader::assertion);
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        return new Protocol.PDqTest(t.need(id, "id"), t.need(assertions, "assertions"), pos);
    }

    /** One {@code store: EmbeddedData} entry: a STORE pointer and the data. */
    private static Protocol.PDqStoreData storeData(Fields d) {
        Protocol.PPointer store = null;
        Protocol.PEmbeddedDataValue data = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "packageableElementPointer" -> store = typedPointer(d.value(), "STORE");
                case "data" -> data = EmbeddedDataReader.value(d.value());
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        Protocol.PPointer s = d.need(store, "packageableElementPointer");
        return new Protocol.PDqStoreData(s.path(), s.sourceInformation(), d.need(data, "data"), pos);
    }
}
