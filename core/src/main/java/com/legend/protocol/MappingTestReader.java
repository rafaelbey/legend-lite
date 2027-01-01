// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;

/**
 * A mapping's tests read back -- the mirror of {@link MappingEmitter#testSuite} (the
 * {@code mappingTestSuite}s, their tests and store test data) and of the legacy {@code tests} array. Each object is
 * one switch over its fields ({@link Fields}).
 *
 * <p>Store test data has four record forms with three wire shapes: a {@code relationAccessor} is the
 * relation-elements form, a {@code reference} whose span is its pointer's the data-element form, a
 * {@code modelStore} the model-data form, and anything else an embedded value (which writes the same
 * bytes as the form that would otherwise take it).
 */
final class MappingTestReader {

    private MappingTestReader() {
    }

    /** A mapping test suite, the cursor at it. */
    static Protocol.PMappingTestSuite suite(JsonCursor c) {
        return Fields.open(c, "mapping test suite").read(w -> {
            w.type("mappingTestSuite");
            String id = null;
            String doc = null;
            ValueSpecification func = null;
            List<Protocol.PMappingTest> tests = null;
            SourceInfo pos = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "id" -> id = w.str();
                    case "doc" -> doc = w.str();
                    case "func" -> func = ProtocolReader.valueSpec(w.value());
                    case "tests" -> tests = w.objects("mapping test", MappingTestReader::test);
                    case "sourceInformation" -> pos = w.span();
                    default -> throw w.unknown();
                }
            }
            return new Protocol.PMappingTestSuite(w.need(id, "id"), doc, w.need(func, "func"),
                    w.need(tests, "tests"), pos);
        });
    }

    private static Protocol.PMappingTest test(Fields w) {
        w.type("mappingTest");
        String id = null;
        String doc = null;
        List<Protocol.PStoreTestData> data = null;
        List<Protocol.PTestAssertion> assertions = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "id" -> id = w.str();
                case "doc" -> doc = w.str();
                case "storeTestData" -> data = w.objects("store test data", MappingTestReader::storeTestData);
                case "assertions" -> assertions = w.list(EmbeddedDataReader::assertion);
                case "sourceInformation" -> pos = w.span();
                default -> throw w.unknown();
            }
        }
        return new Protocol.PMappingTest(w.need(id, "id"), doc, w.need(data, "storeTestData"),
                w.need(assertions, "assertions"), pos);
    }

    /** A {@code relationAccessor}'s relation elements and span. */
    private record Accessor(List<Protocol.PRelationElement> elements, @com.legend.base.Nullable SourceInfo span) {
    }

    private static Protocol.PStoreTestData storeTestData(Fields w) {
        Protocol.PPointer store = null;
        SourceInfo span = null;
        Accessor accessor = null;
        Protocol.PEmbeddedDataValue value = null;
        for (String k; (k = w.next()) != null; ) {
            switch (k) {
                case "store" -> store = DomainReader.pointer(w.value());
                case "sourceInformation" -> span = w.span();
                case "data" -> {
                    if ("relationAccessor".equals(Fields.peekType(w.value()))) {
                        accessor = w.obj(MappingTestReader::accessor);
                        value = null;
                    } else {
                        value = EmbeddedDataReader.value(w.value());
                        accessor = null;
                    }
                }
                default -> throw w.unknown();
            }
        }
        Protocol.PPointer s = w.need(store, "store");
        if (accessor != null) {
            return new Protocol.PStoreTestData(s, null, null, null, accessor.elements(), accessor.span(), null, span);
        }
        Protocol.PEmbeddedDataValue v = w.need(value, "data");
        if (v instanceof Protocol.PModelStoreData ms) {
            return new Protocol.PStoreTestData(s, ms.modelData(), ms.sourceInformation(), null, null, null, null,
                    span);
        }
        if (v instanceof Protocol.PDataReference ref
                && java.util.Objects.equals(ref.sourceInformation(), ref.dataElement().sourceInformation())) {
            return new Protocol.PStoreTestData(s, null, null, ref.dataElement(), null, null, null, span);
        }
        return new Protocol.PStoreTestData(s, null, null, null, null, null, v, span);
    }

    private static Accessor accessor(Fields d) {
        d.type();
        List<Protocol.PRelationElement> elements = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "relationElements" -> elements = d.list(EmbeddedDataReader::relationElement);
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        return new Accessor(d.need(elements, "relationElements"), pos);
    }

    // ---------------------------------------------------------------------
    // Legacy tests
    // ---------------------------------------------------------------------

    /** An expected-output assertion: its text and span. */
    private record Expected(String output, @com.legend.base.Nullable SourceInfo span) {
    }

    /** A legacy mapping test, the cursor at it. */
    static Protocol.PLegacyMappingTest legacyTest(JsonCursor c) {
        return Fields.open(c, "legacy mapping test").read(w -> {
            Expected expected = null;
            String name = null;
            ValueSpecification query = null;
            List<Protocol.PLegacyInputData> input = null;
            SourceInfo pos = null;
            for (String k; (k = w.next()) != null; ) {
                switch (k) {
                    case "assert" -> expected = w.obj(MappingTestReader::expected);
                    case "name" -> name = w.str();
                    case "query" -> query = ProtocolReader.valueSpec(w.value());
                    case "inputData" -> input = w.objects("legacy input data", MappingTestReader::inputData);
                    case "sourceInformation" -> pos = w.span();
                    default -> throw w.unknown();
                }
            }
            Expected e = w.need(expected, "assert");
            return new Protocol.PLegacyMappingTest(w.need(name, "name"), w.need(query, "query"),
                    w.need(input, "inputData"), e.output(), e.span(), pos);
        });
    }

    private static Expected expected(Fields a) {
        a.type("expectedOutputMappingTestAssert");
        String output = null;
        SourceInfo pos = null;
        for (String k; (k = a.next()) != null; ) {
            switch (k) {
                case "expectedOutput" -> output = a.str();
                case "sourceInformation" -> pos = a.span();
                default -> throw a.unknown();
            }
        }
        return new Expected(a.need(output, "expectedOutput"), pos);
    }

    /** {@code <Object, JSON, cls, 'data'>} or {@code <Relational, CSV, db, 'data'>}. */
    private static Protocol.PLegacyInputData inputData(Fields w) {
        String type = w.type();
        boolean relational = "relational".equals(type);
        if (!relational && !"object".equals(type)) {
            throw w.refuseHere("no reader rule for legacy input data _type '" + type + "'");
        }
        String targetKey = relational ? "database" : "sourceClass";
        String target = null;
        String inputType = null;
        String data = null;
        SourceInfo pos = null;
        for (String k; (k = w.next()) != null; ) {
            if (k.equals(targetKey)) {
                target = w.str();
            } else {
                switch (k) {
                    case "inputType" -> inputType = w.str();
                    case "data" -> data = w.str();
                    case "sourceInformation" -> pos = w.span();
                    default -> throw w.unknown();
                }
            }
        }
        // an object input older JSON gives no inputType is JSON, as the engine's ObjectInputData starts it
        String input = relational ? w.need(inputType, "inputType") : inputType == null ? "JSON" : inputType;
        return new Protocol.PLegacyInputData(relational, w.need(target, targetKey), input, w.need(data, "data"), pos);
    }
}
