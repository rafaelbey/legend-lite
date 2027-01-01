// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.Protocol.PServiceTestSuite;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * A service's {@code serviceTestSuite}s read back -- the mirror of {@link TailEmitter}'s
 * {@code serviceTestSuite} and {@code paramValue} rules: connection test data and the compact form's
 * resolver entries (whose element pointer carries no type), tests with their keys, parameters and
 * assertions. Each object is one switch over its fields ({@link Fields}).
 */
final class ServiceTestReader {

    private ServiceTestReader() {
    }

    /** A service test suite, the cursor at it. */
    static PServiceTestSuite testSuite(JsonCursor c) {
        return Fields.open(c, "service test suite").read(s -> {
            s.type("serviceTestSuite");
            PServiceTestSuite.PSuiteData data = null;
            String id = null;
            String doc = null;
            List<PServiceTestSuite.PSuiteTest> tests = null;
            SourceInfo pos = null;
            for (String k; (k = s.next()) != null; ) {
                switch (k) {
                    case "testData" -> data = s.obj(ServiceTestReader::suiteData);
                    case "id" -> id = s.str();
                    case "doc" -> doc = s.str();
                    case "tests" -> tests = s.objects("service test", ServiceTestReader::test);
                    case "sourceInformation" -> pos = s.span();
                    default -> throw s.unknown();
                }
            }
            return new PServiceTestSuite(s.need(id, "id"), doc, data, s.need(tests, "tests"), pos);
        });
    }

    private static PServiceTestSuite.PSuiteData suiteData(Fields d) {
        List<PServiceTestSuite.PSuiteConnData> conns = null;
        List<PServiceTestSuite.PResolverData> resolvers = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "connectionsTestData" -> conns = d.nonEmpty(d.objects("connection test data",
                        ServiceTestReader::connectionData));
                case "serviceTestData" -> resolvers = d.nonEmpty(d.objects("service test data resolver",
                        ServiceTestReader::resolver));
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        return new PServiceTestSuite.PSuiteData(orEmpty(conns), resolvers, pos);
    }

    private static PServiceTestSuite.PSuiteConnData connectionData(Fields c) {
        String id = null;
        Protocol.PEmbeddedDataValue data = null;
        SourceInfo pos = null;
        for (String k; (k = c.next()) != null; ) {
            switch (k) {
                case "id" -> id = c.str();
                case "data" -> data = EmbeddedDataReader.value(c.value());
                case "sourceInformation" -> pos = c.span();
                default -> throw c.unknown();
            }
        }
        return new PServiceTestSuite.PSuiteConnData(c.need(id, "id"), c.need(data, "data"), pos);
    }

    /** A compact-form entry: {@code path;} is a reference resolver, {@code path: Kind #{...}#;} a base one. */
    private static PServiceTestSuite.PResolverData resolver(Fields r) {
        String type = r.type();
        boolean base = "baseDataResolver".equals(type);
        if (!base && !"referenceDataResolver".equals(type)) {
            throw r.refuseHere("no reader rule for service test data _type '" + type + "'");
        }
        Protocol.PEmbeddedDataValue data = null;
        Protocol.PElementRef ptr = null;
        SourceInfo pos = null;
        for (String k; (k = r.next()) != null; ) {
            switch (k) {
                case "data" -> {
                    if (!base) {
                        throw r.unknown();
                    }
                    data = EmbeddedDataReader.value(r.value());
                }
                case "elementPointer" -> ptr = EmbeddedDataReader.elementRef(r.value());
                case "sourceInformation" -> pos = r.span();
                default -> throw r.unknown();
            }
        }
        Protocol.PElementRef p = r.need(ptr, "elementPointer");
        return new PServiceTestSuite.PResolverData(base ? r.need(data, "data") : null, p.path(),
                p.sourceInformation(), pos);
    }

    private static PServiceTestSuite.PSuiteTest test(Fields t) {
        t.type("serviceTest");
        String id = null;
        String doc = null;
        String format = null;
        List<String> keys = null;
        List<PServiceTestSuite.PSuiteParam> parameters = null;
        List<Protocol.PTestAssertion> assertions = null;
        SourceInfo pos = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "id" -> id = t.str();
                case "doc" -> doc = t.str();
                case "serializationFormat" -> format = t.str();
                // left out, the engine's ServiceTest starts them empty
                case "keys" -> keys = t.strings();
                case "parameters" -> parameters = t.objects("service test parameter", ServiceTestReader::parameter);
                case "assertions" -> assertions = t.list(EmbeddedDataReader::assertion);
                case "sourceInformation" -> pos = t.span();
                default -> throw t.unknown();
            }
        }
        return new PServiceTestSuite.PSuiteTest(t.need(id, "id"), doc, format, orEmpty(keys), parameters,
                t.need(assertions, "assertions"), pos);
    }

    private static PServiceTestSuite.PSuiteParam parameter(Fields p) {
        String name = null;
        ValueSpecification value = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "name" -> name = p.str();
                case "value" -> value = ProtocolReader.valueSpec(p.value());
                default -> throw p.unknown();
            }
        }
        return new PServiceTestSuite.PSuiteParam(p.need(name, "name"), p.need(value, "value"));
    }
}
