// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.AppliedFunction;
import com.legend.protocol.spec.PureCollection;
import com.legend.protocol.spec.ValueSpecification;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * Services and execution environments read back -- the mirror of {@link TailEmitter}'s {@code service},
 * {@code serviceExecution}, {@code serviceFunc}, {@code serviceRuntime}, {@code legacyAssert},
 * {@code executionEnvironment} and {@code singleExecutionParameters} rules; the test suites read in
 * {@link ServiceTestReader}. Each object is one switch over its fields ({@link Fields}).
 *
 * <p>What the wire does not carry reads back as the parser's absent value: {@code autoActivateUpdates}
 * written {@code false} (unspelled), an empty
 * {@code postValidations} (unspelled). A query the grammar wrote bare rides the wire as a span-less
 * lambda and reads back as that lambda (the same bytes).
 */
final class ServiceReader {

    private ServiceReader() {
    }

    /** A service's ownership: its kind and its identifier or users. */
    private record Ownership(String kind, @com.legend.base.Nullable String id,
            @com.legend.base.Nullable List<String> users) {
    }

    /** Older JSON leaves out what the engine's {@code Service} starts with: no annotations, owners or post
     *  validations, and {@code autoActivateUpdates} true. */
    static Protocol.Element service(Fields w) {
        Boolean written = null;
        Ownership ownership = null;
        List<Protocol.PPostValidation> post = null;
        List<String> owners = null;
        String pkg = null;
        String name = null;
        List<Protocol.PStereotype> stereotypes = null;
        List<Protocol.PTaggedValue> taggedValues = null;
        String pattern = null;
        String title = null;
        String mcpServer = null;
        String documentation = null;
        Protocol.PServiceExecution execution = null;
        Protocol.PLegacyServiceTest test = null;
        List<Protocol.PServiceTestSuite> suites = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "autoActivateUpdates" -> written = w.bool();
                case "ownership" -> ownership = w.obj(ServiceReader::ownership);
                case "postValidations" -> post = w.objects("post validation", ServiceReader::postValidation);
                case "owners" -> owners = w.strings();
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "stereotypes" -> stereotypes = DomainReader.stereotypes(w);
                case "taggedValues" -> taggedValues = DomainReader.taggedValues(w);
                case "pattern" -> pattern = w.str();
                case "title" -> title = w.str();
                case "mcpServer" -> mcpServer = w.str();
                case "documentation" -> documentation = w.str();
                case "execution" -> execution = execution(w.value());
                case "test" -> test = legacyTest(w.value());
                case "testSuites" -> suites = w.list(ServiceTestReader::testSuite);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        boolean auto = written == null || written;
        return new Protocol.PService(w.need(pkg, "package"), w.need(name, "name"), orEmpty(stereotypes),
                orEmpty(taggedValues), pattern, title, orEmpty(owners), ownership == null ? null : ownership.kind(),
                ownership == null ? null : ownership.id(), ownership == null ? null : ownership.users(), mcpServer,
                documentation, auto, w.need(execution, "execution"), test, suites,
                post == null || post.isEmpty() ? null : post, pos);
    }

    private static Ownership ownership(Fields own) {
        String type = own.type();
        boolean users = "userListOwnership".equals(type);
        if (!users && !"deploymentOwnership".equals(type)) {
            throw own.refuseHere("no reader rule for service ownership _type '" + type + "'");
        }
        String key = users ? "users" : "identifier";
        List<String> list = null;
        String id = null;
        for (String k; (k = own.next()) != null; ) {
            if (!k.equals(key)) {
                throw own.unknown();
            }
            if (users) {
                list = own.strings();
            } else {
                id = own.str();
            }
        }
        return users ? new Ownership("UserList", null, own.need(list, key))
                : new Ownership("DID", own.need(id, key), null);
    }

    private static Protocol.PPostValidation postValidation(Fields p) {
        String description = null;
        List<ValueSpecification> parameters = null;
        List<Protocol.PPostValidationAssertion> assertions = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "description" -> description = p.str();
                case "parameters" -> parameters = p.list(ProtocolReader::valueSpec);
                case "assertions" -> assertions = p.objects("post validation assertion",
                        ServiceReader::postValidationAssertion);
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PPostValidation(p.need(description, "description"), p.need(parameters, "parameters"),
                p.need(assertions, "assertions"), pos);
    }

    private static Protocol.PPostValidationAssertion postValidationAssertion(Fields a) {
        String id = null;
        ValueSpecification assertion = null;
        SourceInfo pos = null;
        for (String k; (k = a.next()) != null; ) {
            switch (k) {
                case "id" -> id = a.str();
                case "assertion" -> assertion = ProtocolReader.valueSpec(a.value());
                case "sourceInformation" -> pos = a.span();
                default -> throw a.unknown();
            }
        }
        return new Protocol.PPostValidationAssertion(a.need(id, "id"), a.need(assertion, "assertion"), pos);
    }

    // ---------------------------------------------------------------------
    // Executions
    // ---------------------------------------------------------------------

    private static Protocol.PServiceExecution execution(JsonCursor c) {
        Fields e = Fields.open(c, "service execution");
        String type = e.type();
        boolean single = "pureSingleExecution".equals(type);
        if (!single && !"pureMultiExecution".equals(type)) {
            throw e.refuseHere("no reader rule for service execution _type '" + type + "'");
        }
        return e.read(x -> {
            ValueSpecification query = null;
            String mapping = null;
            SourceInfo mappingSpan = null;
            Runtime runtime = null;
            String executionKey = null;
            List<Protocol.PKeyedExecution> parameters = null;
            SourceInfo pos = null;
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("func")) {
                    query = ProtocolReader.lambda(x.value());
                } else if (k.equals("sourceInformation")) {
                    pos = x.span();
                } else if (single && k.equals("mapping")) {
                    mapping = x.str();
                } else if (single && k.equals("mappingSourceInformation")) {
                    mappingSpan = x.span();
                } else if (single && k.equals("runtime")) {
                    runtime = x.obj(ServiceReader::runtime);
                } else if (!single && k.equals("executionKey")) {
                    executionKey = x.str();
                } else if (!single && k.equals("executionParameters")) {
                    parameters = x.objects("multi execution parameter", ServiceReader::multiParameter);
                } else {
                    throw x.unknown();
                }
            }
            ValueSpecification q = x.need(query, "func");
            if (!single) {
                return new Protocol.PMultiExecution(q, executionKey, parameters, pos);
            }
            return new Protocol.PSingleExecution(q, mapping, mappingSpan, runtime == null ? null : runtime.pointer(),
                    runtime == null ? null : runtime.pointerSpan(), runtime == null ? null : runtime.embedded(), pos);
        });
    }

    private static Protocol.PKeyedExecution multiParameter(Fields p) {
        String key = null;
        String mapping = null;
        SourceInfo mappingSpan = null;
        Runtime runtime = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "key" -> key = p.str();
                case "mapping" -> mapping = p.str();
                case "mappingSourceInformation" -> mappingSpan = p.span();
                case "runtime" -> runtime = p.obj(ServiceReader::runtime);
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PKeyedExecution(p.need(key, "key"), mapping, mappingSpan,
                runtime == null ? null : runtime.pointer(), runtime == null ? null : runtime.pointerSpan(),
                runtime == null ? null : runtime.embedded(), null, pos);
    }

    /** An execution's runtime slot: a pointer to a runtime (its path and span), or one written in full. */
    private record Runtime(@com.legend.base.Nullable String pointer, @com.legend.base.Nullable SourceInfo pointerSpan,
            Protocol.@com.legend.base.Nullable PEmbeddedRuntime embedded) {
    }

    /** An execution's runtime: a pointer, today's {@code engineRuntime}, or an older {@code legacyRuntime}. */
    private static Runtime runtime(Fields r) {
        String type = r.type();
        if ("runtimePointer".equals(type)) {
            String runtime = null;
            SourceInfo pos = null;
            for (String k; (k = r.next()) != null; ) {
                switch (k) {
                    case "runtime" -> runtime = r.str();
                    case "sourceInformation" -> pos = r.span();
                    default -> throw r.unknown();
                }
            }
            return new Runtime(r.need(runtime, "runtime"), pos, null);
        }
        if ("engineRuntime".equals(type)) {
            List<Protocol.PConnectionStores> connectionStores = null;
            List<Protocol.PStoreConnections> connections = null;
            List<Protocol.PPointer> mappings = null;
            SourceInfo pos = null;
            for (String k; (k = r.next()) != null; ) {
                switch (k) {
                    case "connectionStores" -> connectionStores = ConnectionReader.connectionStores(r);
                    case "connections" -> connections = ConnectionReader.connections(r);
                    case "mappings" -> mappings = ConnectionReader.mappings(r);
                    case "sourceInformation" -> pos = r.span();
                    default -> throw r.unknown();
                }
            }
            return new Runtime(null, null, new Protocol.PEmbeddedRuntime(orEmpty(mappings), orEmpty(connections),
                    orEmpty(connectionStores), pos));
        }
        if ("legacyRuntime".equals(type) || type == null) {
            // no _type: the engine's default Runtime subtype is the legacy one (CorePureProtocolExtension)
            return new Runtime(null, null, legacyRuntime(r));
        }
        throw r.refuseHere("no reader rule for an execution runtime _type '" + type + "'");
    }

    /**
     * An older {@code legacyRuntime}: the runtime legend-engine itself turns it into
     * ({@code LegacyRuntime.toEngineRuntime}, which its service grammar composer and test runner use): its mappings,
     * and its connections grouped under each one's store, in order, identified {@code connection_1}, {@code _2}, ...
     */
    private static Protocol.PEmbeddedRuntime legacyRuntime(Fields r) {
        List<Protocol.PPointer> mappings = null;
        List<Protocol.PConnectionValue> values = null;
        SourceInfo pos = null;
        for (String k; (k = r.next()) != null; ) {
            switch (k) {
                case "mappings" -> mappings = r.list(c -> DomainReader.pointer(c, "MAPPING"));
                case "connections" -> values = r.list(ConnectionReader::connectionValue);
                case "sourceInformation" -> pos = r.span();
                default -> throw r.unknown();
            }
        }
        Map<String, List<Protocol.PIdentifiedConnection>> byStore = new LinkedHashMap<>();
        int n = 1;
        for (Protocol.PConnectionValue value : orEmpty(values)) {
            byStore.computeIfAbsent(element(value), k -> new ArrayList<>())
                    .add(new Protocol.PIdentifiedConnection("connection_" + n++, value, null));
        }
        List<Protocol.PStoreConnections> connections = new ArrayList<>(byStore.size());
        byStore.forEach((store, cs) -> connections.add(new Protocol.PStoreConnections(
                new Protocol.PPointer("STORE", store, null), cs, null)));
        return new Protocol.PEmbeddedRuntime(orEmpty(mappings), connections, List.of(), pos);
    }

    /** The store a legacy runtime's connection names; a pointer names none, so no store can group it. */
    private static String element(Protocol.PConnectionValue value) {
        String element = switch (value) {
            case Protocol.PConnectionPointer p -> null;
            case Protocol.PJsonModelConnection c -> c.element();
            case Protocol.PXmlModelConnection c -> c.element();
            case Protocol.PModelChainConnection c -> c.element();
            case Protocol.PRelationalDatabaseConnection c -> c.element();
            case Protocol.PServiceStoreConnection c -> c.element();
            case Protocol.PDeephavenConnection c -> c.element();
            case Protocol.PMongoDbConnection c -> c.element();
            case Protocol.PElasticsearchConnection c -> c.element();
        };
        if (element == null) {
            throw Fields.refuse("a legacyRuntime connection that names no store (element): it has none to be grouped"
                    + " under");
        }
        return element;
    }

    // ---------------------------------------------------------------------
    // Execution environments
    // ---------------------------------------------------------------------

    static Protocol.Element executionEnvironment(Fields w) {
        String pkg = null;
        String name = null;
        List<Protocol.PExecutionParameters> parameters = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "package" -> pkg = w.str();
                case "name" -> name = w.str();
                case "executionParameters" -> parameters = w.list(ServiceReader::executionParameters);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PExecutionEnvironment(w.need(pkg, "package"), w.need(name, "name"),
                w.need(parameters, "executionParameters"), pos);
    }

    private static Protocol.PExecutionParameters executionParameters(JsonCursor c) {
        Fields p = Fields.open(c, "execution parameters");
        String type = p.type();
        if ("singleExecutionParameters".equals(type)) {
            return p.read(ServiceReader::singleParameters);
        }
        if ("multiExecutionParameters".equals(type)) {
            return p.read(ServiceReader::multiParameters);
        }
        throw p.refuseHere("no reader rule for execution parameters _type '" + type + "'");
    }

    private static Protocol.PExecutionParameters multiParameters(Fields p) {
        String masterKey = null;
        List<Protocol.PKeyedExecution> singles = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "masterKey" -> masterKey = p.str();
                case "singleExecutionParameters" -> singles = p.objects("single execution parameters", s -> {
                    s.type("singleExecutionParameters");
                    return singleParameters(s);
                });
                default -> throw p.unknown();
            }
        }
        return new Protocol.PMultiKeyedExecution(p.need(masterKey, "masterKey"),
                p.need(singles, "singleExecutionParameters"));
    }

    private static Protocol.PKeyedExecution singleParameters(Fields p) {
        String key = null;
        String mapping = null;
        SourceInfo mappingSpan = null;
        Runtime runtime = null;
        Protocol.PRuntimeComponents components = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "key" -> key = p.str();
                case "mapping" -> mapping = p.str();
                case "mappingSourceInformation" -> mappingSpan = p.span();
                case "runtime" -> runtime = p.obj(ServiceReader::runtime);
                case "runtimeComponents" -> components = p.obj(ServiceReader::runtimeComponents);
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PKeyedExecution(p.need(key, "key"), mapping, mappingSpan,
                runtime == null ? null : runtime.pointer(), runtime == null ? null : runtime.pointerSpan(),
                runtime == null ? null : runtime.embedded(), components, pos);
    }

    /** A runtime pointer's path and span. */
    private record RuntimePointer(String runtime, @com.legend.base.Nullable SourceInfo span) {
    }

    private static Protocol.PRuntimeComponents runtimeComponents(Fields c) {
        Protocol.PPointer binding = null;
        Protocol.PPointer clazz = null;
        RuntimePointer runtime = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "binding" -> binding = DomainReader.pointer(c.value());
                case "clazz" -> clazz = DomainReader.pointer(c.value());
                case "runtime" -> runtime = c.obj(ServiceReader::runtimePointer);
                default -> throw c.unknown();
            }
        }
        RuntimePointer r = c.need(runtime, "runtime");
        return new Protocol.PRuntimeComponents(c.need(binding, "binding"), c.need(clazz, "clazz"), r.runtime(),
                r.span());
    }

    private static RuntimePointer runtimePointer(Fields rt) {
        rt.type("runtimePointer");
        String runtime = null;
        SourceInfo pos = null;
        for (String k; (k = rt.next()) != null; ) {
            switch (k) {
                case "runtime" -> runtime = rt.str();
                case "sourceInformation" -> pos = rt.span();
                default -> throw rt.unknown();
            }
        }
        return new RuntimePointer(rt.need(runtime, "runtime"), pos);
    }

    // ---------------------------------------------------------------------
    // Legacy tests
    // ---------------------------------------------------------------------

    private static Protocol.PLegacyServiceTest legacyTest(JsonCursor c) {
        Fields t = Fields.open(c, "legacy service test");
        String type = t.type();
        boolean single = "singleExecutionTest".equals(type);
        if (!single && !"multiExecutionTest".equals(type)) {
            throw t.refuseHere("no reader rule for legacy service test _type '" + type + "'");
        }
        return t.read(x -> {
            String data = null;
            List<Protocol.PLegacyServiceTest.PLegacyAssert> asserts = null;
            List<Protocol.PLegacyServiceTest.PKeyedLegacyTest> tests = null;
            SourceInfo pos = null;
            for (String k; (k = x.next()) != null; ) {
                if (k.equals("sourceInformation")) {
                    pos = x.span();
                } else if (single && k.equals("data")) {
                    data = x.str();
                } else if (single && k.equals("asserts")) {
                    asserts = x.objects("legacy assert", ServiceReader::legacyAssert);
                } else if (!single && k.equals("tests")) {
                    tests = x.objects("keyed legacy test", ServiceReader::keyedTest);
                } else {
                    throw x.unknown();
                }
            }
            if (single) {
                return new Protocol.PLegacyServiceTest("Single", x.need(data, "data"), x.need(asserts, "asserts"),
                        List.of(), pos);
            }
            return new Protocol.PLegacyServiceTest("Multi", null, List.of(), x.need(tests, "tests"), pos);
        });
    }

    private static Protocol.PLegacyServiceTest.PKeyedLegacyTest keyedTest(Fields k) {
        String key = null;
        String data = null;
        List<Protocol.PLegacyServiceTest.PLegacyAssert> asserts = null;
        SourceInfo pos = null;
        for (String f; (f = k.next()) != null; ) {
            switch (f) {
                case "key" -> key = k.str();
                case "data" -> data = k.str();
                case "asserts" -> asserts = k.objects("legacy assert", ServiceReader::legacyAssert);
                case "sourceInformation" -> pos = k.span();
                default -> throw k.unknown();
            }
        }
        return new Protocol.PLegacyServiceTest.PKeyedLegacyTest(k.need(key, "key"), k.need(data, "data"),
                k.need(asserts, "asserts"), pos);
    }

    /** {@code {assert: lambda, parametersValues: [...]}}: a {@code list([...])} parameter rides a
     *  {@code listInstance} class instance whose outer and inner spans are the call's. */
    private static Protocol.PLegacyServiceTest.PLegacyAssert legacyAssert(Fields a) {
        List<ValueSpecification> parameters = null;
        ValueSpecification assertion = null;
        SourceInfo pos = null;
        for (String k; (k = a.next()) != null; ) {
            switch (k) {
                case "parametersValues" -> parameters = a.list(ServiceReader::legacyParameter);
                case "assert" -> assertion = ProtocolReader.lambda(a.value());
                case "sourceInformation" -> pos = a.span();
                default -> throw a.unknown();
            }
        }
        return new Protocol.PLegacyServiceTest.PLegacyAssert(orEmpty(parameters), a.need(assertion, "assert"), pos);
    }

    private static ValueSpecification legacyParameter(JsonCursor c) {
        if (!"classInstance".equals(Fields.peekType(c)) || !"listInstance".equals(Fields.peek(c, "type"))) {
            return ProtocolReader.valueSpec(c);
        }
        return Fields.open(c, "list instance").read(l -> {
            l.type();
            boolean type = false;
            SourceInfo outer = null;
            ListValue value = null;
            for (String k; (k = l.next()) != null; ) {
                switch (k) {
                    case "type" -> {
                        l.str();
                        type = true;
                    }
                    case "sourceInformation" -> outer = l.span();
                    case "value" -> value = l.obj(ServiceReader::listValue);
                    default -> throw l.unknown();
                }
            }
            l.need(type, "type");
            ListValue v = l.need(value, "value");
            StoreReader.sameSpan(outer, v.span(), "list instance");
            return AppliedFunction.list(new PureCollection(v.values()), outer);
        });
    }

    /** A list instance's value: its values and span. */
    private record ListValue(List<ValueSpecification> values, @com.legend.base.Nullable SourceInfo span) {
    }

    private static ListValue listValue(Fields v) {
        List<ValueSpecification> values = null;
        SourceInfo pos = null;
        for (String k; (k = v.next()) != null; ) {
            switch (k) {
                case "values" -> values = v.list(ProtocolReader::valueSpec);
                case "sourceInformation" -> pos = v.span();
                default -> throw v.unknown();
            }
        }
        return new ListValue(v.need(values, "values"), pos);
    }
}
