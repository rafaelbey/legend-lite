// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.protocol;

import com.legend.json.JsonCursor;
import com.legend.protocol.spec.ValueSpecification;

import java.util.List;

import static com.legend.protocol.DomainReader.orEmpty;

/**
 * A function's {@code functionTestSuite}s read back -- the mirror of {@link ProtocolEmitter}'s
 * {@code testSuite} rule; their data and assertions are {@link EmbeddedDataReader}'s, as every test's are. An
 * unnamed suite is written {@code "default"} and reads back unnamed; a test's single assertion is
 * always {@code "default"}. Each object is one switch over its fields ({@link Fields}).
 */
final class FunctionTestReader {

    private FunctionTestReader() {
    }

    /** A function test suite, the cursor at it. */
    static Protocol.PTestSuite testSuite(JsonCursor c) {
        return Fields.open(c, "function test suite").read(s -> {
            s.type("functionTestSuite");
            String id = null;
            SourceInfo pos = null;
            List<Protocol.PTestData> data = null;
            List<Protocol.PFunctionTest> tests = null;
            for (String k; (k = s.next()) != null; ) {
                switch (k) {
                    case "id" -> id = s.str();
                    case "sourceInformation" -> pos = s.span();
                    case "testData" -> data = s.objects("function test data", FunctionTestReader::testData);
                    case "tests" -> tests = s.objects("function test", FunctionTestReader::test);
                    default -> throw s.unknown();
                }
            }
            String name = s.need(id, "id");
            return new Protocol.PTestSuite("default".equals(name) ? null : name, pos, s.need(data, "testData"),
                    s.need(tests, "tests"));
        });
    }

    /** A store pointer as written: a bare path, or the pointer object's path, span and type. */
    private record Pointer(String path, boolean bare, @com.legend.base.Nullable SourceInfo span,
            @com.legend.base.Nullable String type) {
    }

    private static Pointer pointer(Fields d) {
        if (d.kind() == JsonCursor.STRING) {
            return new Pointer(d.str(), true, null, null);
        }
        return d.obj(p -> {
            String path = null;
            SourceInfo pos = null;
            String type = null;
            for (String k; (k = p.next()) != null; ) {
                switch (k) {
                    case "path" -> path = p.str();
                    case "sourceInformation" -> pos = p.span();
                    case "type" -> type = p.str();
                    default -> throw p.unknown();
                }
            }
            return new Pointer(p.need(path, "path"), false, pos, type);
        });
    }

    /**
     * A function test's data. Older JSON names the store in {@code store} ({@code StoreProviderPointer}: a bare path,
     * a STORE, or the pointer object), which the engine reads as the pointer and writes back as
     * {@code packageableElementPointer} ({@code Function.FunctionDeserializer}); it reads the newer key first, so
     * both at once is refused.
     */
    private static Protocol.PTestData testData(Fields d) {
        Pointer older = null;
        Pointer current = null;
        Protocol.PEmbeddedDataValue data = null;
        SourceInfo pos = null;
        for (String k; (k = d.next()) != null; ) {
            switch (k) {
                case "store" -> older = pointer(d);
                case "packageableElementPointer" -> current = pointer(d);
                case "data" -> data = EmbeddedDataReader.value(d.value());
                case "sourceInformation" -> pos = d.span();
                default -> throw d.unknown();
            }
        }
        if (older != null && current != null) {
            throw Fields.refuse("function test data with both 'packageableElementPointer' and the older 'store': the"
                    + " engine reads the first and drops the other");
        }
        // neither: refused, naming the current key
        Pointer p = d.need(current != null ? current : older, "packageableElementPointer");
        Protocol.PEmbeddedDataValue payload = d.need(data, "data");
        if (p.bare()) {
            // a bare path: under `store` a STORE (StoreProviderPointer's string creator), under
            // packageableElementPointer untyped (PackageableElementPointer's)
            return new Protocol.PTestData(p.path(), null, payload, current == null ? "STORE" : null, pos);
        }
        return new Protocol.PTestData(p.path(), p.span(), payload, p.type(), pos);
    }

    private static Protocol.PFunctionTest test(Fields t) {
        t.type("functionTest");
        boolean assertions = false;
        Protocol.PTestAssertion assertion = null;
        List<Protocol.PTestParam> params = null;
        String id = null;
        SourceInfo pos = null;
        String doc = null;
        for (String k; (k = t.next()) != null; ) {
            switch (k) {
                case "assertions" -> {
                    // none is read (the engine prints 'id | f() => ;'); more than one the engine's printer refuses
                    int n = t.count();
                    if (n > 1) {
                        throw Fields.refuse("a function test with " + n + " assertions (the grammar has one)");
                    }
                    JsonCursor a = t.array();
                    assertion = null;
                    if (a.nextItem()) {
                        assertion = assertion(a);
                        a.nextItem();
                    }
                    assertions = true;
                }
                case "parameters" -> {
                    params = t.objects("function test parameter", FunctionTestReader::param);
                    if (params.isEmpty()) {
                        throw Fields.refuse("a function test with an empty parameters array (the wire omits it)");
                    }
                }
                case "id" -> id = t.str();
                case "sourceInformation" -> pos = t.span();
                case "doc" -> doc = t.str();
                default -> throw t.unknown();
            }
        }
        t.need(assertions, "assertions");
        return new Protocol.PFunctionTest(t.need(id, "id"), pos, orEmpty(params), assertion, doc);
    }

    private static Protocol.PTestParam param(Fields p) {
        String name = null;
        ValueSpecification value = null;
        SourceInfo pos = null;
        for (String k; (k = p.next()) != null; ) {
            switch (k) {
                case "name" -> name = p.str();
                case "value" -> value = ProtocolReader.valueSpec(p.value());
                case "sourceInformation" -> pos = p.span();
                default -> throw p.unknown();
            }
        }
        return new Protocol.PTestParam(name, p.need(value, "value"), pos);
    }

    /** A function test's one assertion: its id is the grammar's own, so no other can be written back. */
    private static Protocol.PTestAssertion assertion(JsonCursor c) {
        Protocol.PTestAssertion a = EmbeddedDataReader.assertion(c);
        if (!"default".equals(a.id())) {
            throw Fields.refuse("a function test's assertion with the id '" + a.id() + "' (its only readable id is"
                    + " 'default')");
        }
        return a;
    }
}
