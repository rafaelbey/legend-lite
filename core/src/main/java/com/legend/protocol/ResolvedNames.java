package com.legend.protocol;

import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

/**
 * The protocol's records with the names they hold resolved (phase D, {@code compiler.NameResolver}): each rebuilt where
 * a path or a value it holds is one the resolver resolves. The resolver hands its two resolutions, a path's and a
 * value's, and builds no protocol record itself: the protocol's nodes are the parser's, the normalizer's and the
 * protocol's own to construct ({@code SystemArchitectureTest.protocolNodesAreConstructedOnlyByTheParserAndTheNormalizer}).
 * {@code names}: a path's resolution; {@code specs}: a value's.
 */
public final class ResolvedNames {

    private ResolvedNames() {
    }

    /** A data element with {@code body} its body. */
    public static Protocol.PDataElement dataElement(Protocol.PDataElement e, Protocol.PDataBody body) {
        return new Protocol.PDataElement(e.pkg(), e.name(), body, e.stereotypes(), e.taggedValues(),
                e.sourceInformation());
    }

    /** A data element's body: its embedded data's names (a model store's classes and instances, a reference's
     *  element) resolved; its resolvers as written. */
    public static Protocol.PDataBody dataBody(Protocol.PDataBody body, UnaryOperator<String> names,
            UnaryOperator<ValueSpecification> specs) {
        return new Protocol.PDataBody(body.value() == null ? null : embeddedData(body.value(), names, specs),
                body.resolvers());
    }

    /** Embedded data's names: a model store's classes and instances, a reference's element. */
    public static Protocol.PEmbeddedDataValue embeddedData(Protocol.PEmbeddedDataValue value,
            UnaryOperator<String> names, UnaryOperator<ValueSpecification> specs) {
        return switch (value) {
            case Protocol.PModelStoreData ms -> new Protocol.PModelStoreData(
                    ms.modelData().stream().map(md -> (Protocol.PModelData) switch (md) {
                        case Protocol.PModelEmbeddedData e -> new Protocol.PModelEmbeddedData(names.apply(e.model()),
                                embeddedData(e.data(), names, specs), e.sourceInformation());
                        case Protocol.PModelInstanceData i -> new Protocol.PModelInstanceData(names.apply(i.model()),
                                specs.apply(i.instances()), i.sourceInformation());
                    }).toList(), ms.sourceInformation());
            case Protocol.PDataReference r -> new Protocol.PDataReference(new Protocol.PPointer(r.dataElement().type(),
                    names.apply(r.dataElement().path()), r.dataElement().sourceInformation()), r.sourceInformation());
            default -> value;
        };
    }

    /** A persistence with {@code service} its service and its persister's pointers and model classes resolved. */
    public static Protocol.PPersistence persistence(Protocol.PPersistence p, @com.legend.base.Nullable String service,
            UnaryOperator<String> names) {
        return new Protocol.PPersistence(p.pkg(), p.name(), p.stereotypes(), p.taggedValues(), p.doc(), p.triggerKind(),
                service, p.serviceSpan(), p.persister() == null ? null : persistenceNode(p.persister(), names),
                p.notifier(), p.serviceOutputTargets(), p.tests(), p.sourceInformation());
    }

    /** A persistence node with each pointer ({@code binding:}, {@code database:}) and model class
     *  ({@code modelClass:}) resolved, through its child nodes. */
    public static Protocol.PPersistenceNode persistenceNode(Protocol.PPersistenceNode node,
            UnaryOperator<String> names) {
        List<Protocol.PPersistenceEntry> entries = new ArrayList<>();
        for (Protocol.PPersistenceEntry e : node.entries()) {
            entries.add(switch (e) {
                case Protocol.PPersistenceEntry.Pointer ptr ->
                        new Protocol.PPersistenceEntry.Pointer(ptr.key(), names.apply(ptr.path()),
                                ptr.sourceInformation());
                case Protocol.PPersistenceEntry.Scalar sc when "modelClass".equals(sc.key()) ->
                        new Protocol.PPersistenceEntry.Scalar(sc.key(), names.apply(sc.value()), sc.quoted());
                case Protocol.PPersistenceEntry.Node n ->
                        new Protocol.PPersistenceEntry.Node(n.key(), persistenceNode(n.node(), names));
                case Protocol.PPersistenceEntry.NodeList nl ->
                        new Protocol.PPersistenceEntry.NodeList(nl.key(),
                                nl.nodes().stream().map(c -> persistenceNode(c, names)).toList());
                default -> e;
            });
        }
        return new Protocol.PPersistenceNode(node.kind(), node.headPath(), entries, node.sourceInformation());
    }

    /** A persistence context with {@code persistence} its persistence, and its connection pointers resolved. */
    public static Protocol.PPersistenceContext persistenceContext(Protocol.PPersistenceContext pc, String persistence,
            UnaryOperator<String> names) {
        return new Protocol.PPersistenceContext(pc.pkg(), pc.name(), pc.stereotypes(), pc.taggedValues(), persistence,
                pc.persistenceSpan(), pc.platform(),
                pc.serviceParameters().stream().map(param ->
                        param.value() instanceof Protocol.PCtxParamValue.ConnectionPtr ptr
                                ? new Protocol.PCtxParam(param.name(), new Protocol.PCtxParamValue.ConnectionPtr(
                                        names.apply(ptr.path()), ptr.sourceInformation()), param.sourceInformation())
                                : param).toList(),
                pc.sinkConnection() instanceof Protocol.PConnectionPointer sink
                        ? new Protocol.PConnectionPointer(names.apply(sink.connection()), sink.sourceInformation())
                        : pc.sinkConnection(),
                pc.sourceInformation());
    }

    /** A function's test suites, each test's parameter values resolved. */
    public static List<Protocol.PTestSuite> functionTestSuites(List<Protocol.PTestSuite> suites,
            UnaryOperator<ValueSpecification> specs) {
        return suites.stream().map(suite -> new Protocol.PTestSuite(suite.id(), suite.sourceInformation(),
                suite.testData(), suite.tests().stream().map(t -> new Protocol.PFunctionTest(t.id(),
                        t.sourceInformation(), t.parameters().stream().map(param -> new Protocol.PTestParam(
                                param.name(), specs.apply(param.value()), param.sourceInformation())).toList(),
                        t.assertion(), t.doc())).toList())).toList();
    }

    /** A mapping's test suites, each suite's query resolved. */
    public static List<Protocol.PMappingTestSuite> mappingTestSuites(List<Protocol.PMappingTestSuite> suites,
            UnaryOperator<ValueSpecification> specs) {
        return suites.stream().map(suite -> new Protocol.PMappingTestSuite(suite.id(), suite.doc(),
                specs.apply(suite.func()), suite.tests(), suite.sourceInformation())).toList();
    }

    /** A mapping's legacy tests, each query and object input data's class resolved. */
    public static List<Protocol.PLegacyMappingTest> legacyMappingTests(List<Protocol.PLegacyMappingTest> tests,
            UnaryOperator<String> names, UnaryOperator<ValueSpecification> specs) {
        return tests.stream().map(t -> new Protocol.PLegacyMappingTest(t.name(), specs.apply(t.query()),
                t.inputData().stream().map(d -> d.relational() ? d : new Protocol.PLegacyInputData(false,
                        names.apply(d.targetPath()), d.inputType(), d.data(), d.sourceInformation())).toList(),
                t.expectedOutput(), t.assertSourceInformation(), t.sourceInformation())).toList();
    }

    /** A data quality rule's names: the class and the place of a rule on a class, the classes its tree casts to, and
     *  what its filter, its queries and its assertions name. A constraint, a key and a column are names of their own. */
    public static Protocol.PDataQuality dataQuality(Protocol.PDataQuality rule, UnaryOperator<String> names,
            UnaryOperator<ValueSpecification> specs) {
        return switch (rule) {
            case Protocol.PDataQualityValidation v -> new Protocol.PDataQualityValidation(v.pkg(), v.name(),
                    v.stereotypes(), v.taggedValues(), v.contextKind(), names.apply(v.contextPath()), v.contextPathSpan(),
                    // a runtime is an element's name; a data space's context is a key
                    v.onMappingAndRuntime() ? names.apply(v.contextSecond()) : v.contextSecond(), v.contextSecondSpan(),
                    dataQualityTree(v.validationTree(), names, specs), v.filter() == null ? null
                            : resolved(v.filter(), specs), v.sourceInformation());
            case Protocol.PDataQualityRelationValidation v -> new Protocol.PDataQualityRelationValidation(v.pkg(),
                    v.name(), v.stereotypes(), v.taggedValues(), resolved(v.query(), specs), v.validations().stream()
                            .map(c -> new Protocol.PDqRelationCheck(c.name(), c.description(), resolved(c.assertion(),
                                    specs), c.type())).toList(), dataQualityTests(v.testSuites(), names, specs),
                    v.sourceInformation());
            case Protocol.PDataQualityRelationComparison c -> new Protocol.PDataQualityRelationComparison(c.pkg(),
                    c.name(), resolved(c.source(), specs), resolved(c.target(), specs), c.keys(), c.columnsToCompare(),
                    c.expectedMatch(), c.strategy(), dataQualityTests(c.testSuites(), names, specs),
                    c.sourceInformation());
        };
    }

    /** A lambda resolved is a lambda. */
    private static LambdaFunction resolved(LambdaFunction lambda, UnaryOperator<ValueSpecification> specs) {
        return (LambdaFunction) specs.apply(lambda);
    }

    private static Protocol.PDqTreeNode dataQualityTree(Protocol.PDqTreeNode node, UnaryOperator<String> names,
            UnaryOperator<ValueSpecification> specs) {
        return new Protocol.PDqTreeNode(node.className() == null ? null : names.apply(node.className()), node.property(),
                node.constraints(), node.subTrees().stream().map(t -> dataQualityTree(t, names, specs)).toList(),
                node.subType() == null ? null : names.apply(node.subType()), node.sourceInformation(), node.alias(),
                node.parameters().stream().map(specs).toList());
    }

    private static @com.legend.base.Nullable List<Protocol.PDqTestSuite> dataQualityTests(
            @com.legend.base.Nullable List<Protocol.PDqTestSuite> suites, UnaryOperator<String> names,
            UnaryOperator<ValueSpecification> specs) {
        return suites == null ? null : suites.stream().map(s -> new Protocol.PDqTestSuite(s.id(), s.testData() == null
                ? null : new Protocol.PDqTestData(s.testData().testData().stream().map(d -> new Protocol.PDqStoreData(
                        names.apply(d.store()), d.storeSpan(), embeddedData(d.data(), names, specs),
                        d.sourceInformation())).toList(), s.testData().sourceInformation()), s.tests(),
                s.sourceInformation())).toList();
    }

    /** A service's post validations, each parameter and assertion resolved. */
    public static List<Protocol.PPostValidation> postValidations(List<Protocol.PPostValidation> validations,
            UnaryOperator<ValueSpecification> specs) {
        return validations.stream().map(v -> new Protocol.PPostValidation(v.description(),
                v.parameters().stream().map(specs).toList(),
                v.assertions().stream().map(a -> new Protocol.PPostValidationAssertion(a.id(),
                        specs.apply(a.assertion()), a.sourceInformation())).toList(),
                v.sourceInformation())).toList();
    }

    /** A service's test suites, each test's parameter values resolved; none where it writes none. */
    public static @com.legend.base.Nullable List<Protocol.PServiceTestSuite> serviceTestSuites(
            @com.legend.base.Nullable List<Protocol.PServiceTestSuite> suites, UnaryOperator<ValueSpecification> specs) {
        return suites == null ? null : suites.stream().map(suite -> new Protocol.PServiceTestSuite(suite.id(),
                suite.doc(), suite.testData(), suite.tests().stream().map(t -> new Protocol.PServiceTestSuite.PSuiteTest(
                        t.id(), t.doc(), t.serializationFormat(), t.keys(), t.parameters() == null ? null
                                : t.parameters().stream().map(param -> new Protocol.PServiceTestSuite.PSuiteParam(
                                        param.name(), specs.apply(param.value()))).toList(),
                        t.assertions(), t.sourceInformation())).toList(),
                suite.sourceInformation())).toList();
    }

    /** A service's legacy test, each assert's parameter values and lambda resolved; none where it writes none. */
    public static Protocol.@com.legend.base.Nullable PLegacyServiceTest legacyServiceTest(
            Protocol.@com.legend.base.Nullable PLegacyServiceTest test, UnaryOperator<ValueSpecification> specs) {
        return test == null ? null : new Protocol.PLegacyServiceTest(test.kind(), test.data(),
                legacyAsserts(test.asserts(), specs),
                test.keyedTests().stream().map(k -> new Protocol.PLegacyServiceTest.PKeyedLegacyTest(k.key(), k.data(),
                        legacyAsserts(k.asserts(), specs), k.sourceInformation())).toList(),
                test.sourceInformation());
    }

    private static List<Protocol.PLegacyServiceTest.PLegacyAssert> legacyAsserts(
            List<Protocol.PLegacyServiceTest.PLegacyAssert> asserts, UnaryOperator<ValueSpecification> specs) {
        return asserts.stream().map(a -> new Protocol.PLegacyServiceTest.PLegacyAssert(
                a.parametersValues().stream().map(specs).toList(), specs.apply(a.assertion()),
                a.sourceInformation())).toList();
    }
}
