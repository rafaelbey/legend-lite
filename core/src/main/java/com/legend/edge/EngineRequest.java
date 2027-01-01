// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.edge;

import com.legend.json.Json;
import com.legend.json.JsonCursor;
import com.legend.protocol.ModelReader;
import com.legend.protocol.Protocol;
import com.legend.protocol.ProtocolReader;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.protocol.spec.ValueSpecification;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A LEGEND-ENGINE REQUEST'S BODY, READ ONCE (docs/designs/2026-12-16-pmcd-one-pass-reader.md, amended): the text read
 * front to back by one cursor ({@link JsonCursor}); its {@code model} read into records as the cursor meets it
 * ({@link ModelInput#of(JsonCursor)}), each other field passed and its place kept: a lambda read from its place when a
 * route asks ({@link ProtocolReader#lambda(String, int)}), the few small values left as a tree ({@link #json}). A
 * model of megabytes, as Studio sends with every compile and type request, is read once and is never a tree of JSON
 * nodes. The body is checked, and refused, as {@code LiteV1Api.request} checks it.
 */
final class EngineRequest {

    /** A request nests as deep as the model it carries: the protocol's limit ({@code LiteV1Api.request}'s). */
    private static final Json.Config DEPTH = new Json.Config(4096, Json.Config.EVERY_NAME);

    /** The field legend-engine's requests carry their model context in, read in the body's one pass. */
    private static final String MODEL = "model";
    /** A parameter value's fields ({@code ParameterValue}'s): the parameter's name and its value, a value spec. */
    private static final String NAME = "name";
    private static final String VALUE = "value";

    private final String text;
    /** The body's fields in the order written, each its value's place in the text: a key written twice at its first
     *  place with its last value, as {@code Json.parse} keeps it. */
    private final Map<String, Integer> fields;
    /** The {@code model}, read as the cursor met it: null when the body has none that is an object (refused when a
     *  route asks for it, {@link #getModel}). */
    private final @com.legend.base.Nullable ModelInput model;

    private EngineRequest(String text, Map<String, Integer> fields, @com.legend.base.Nullable ModelInput model) {
        this.text = text;
        this.fields = fields;
        this.model = model;
    }

    /** {@code body} read, a JSON object, else an {@code IllegalArgumentException} with the words of
     *  {@code LiteV1Api.request}. */
    static EngineRequest of(String body) {
        JsonCursor c = cursor(body);
        c.enterObject();
        Map<String, Integer> fields = new LinkedHashMap<>();
        ModelInput model = null;
        for (String k; (k = c.nextKey()) != null; ) {
            fields.put(k, c.offset());
            if (k.equals(MODEL)) {
                // the last model written is the request's, as Json.parse keeps it
                model = null;
                if (c.kind() == JsonCursor.OBJECT) {
                    model = ModelInput.of(c);
                    continue;
                }
            }
            c.skip();
        }
        c.end();
        return new EngineRequest(body, fields, model);
    }

    /** A body that is a model context itself ({@code compilation/compile}'s): read in one pass, a body that is no
     *  JSON object refused as {@link #of} refuses it. */
    static ModelInput modelContext(String body) {
        JsonCursor c = cursor(body);
        ModelInput model = ModelInput.of(c);
        c.end();
        return model;
    }

    /** A body that is a {@code PureModelContextData} itself ({@code jsonToGrammar/model}'s): its records, read in one
     *  pass. */
    static Protocol.PureModelContextData modelData(String body) {
        return ModelReader.read(body);
    }

    /** A cursor at the start of {@code body}, a JSON object; refused in {@code LiteV1Api.request}'s words when it is
     *  another value. */
    private static JsonCursor cursor(String body) {
        JsonCursor c = JsonCursor.of(body, DEPTH);
        if (c.kind() != JsonCursor.OBJECT) {
            throw new IllegalArgumentException("the request body is not a JSON object");
        }
        return c;
    }

    /** The request's fields but its {@code model} and those a route reads from their places ({@code read}: its
     *  lambda, its parameters' values), as a tree of the few small values left (built when asked: a route asks
     *  once). */
    Json.Obj json(String... read) {
        List<String> left = List.of(read);
        LinkedHashMap<String, Json.Node> out = new LinkedHashMap<>();
        fields.forEach((key, at) -> {
            if (!key.equals(MODEL) && !left.contains(key)) {
                out.put(key, JsonCursor.at(text, at, DEPTH).tree());
            }
        });
        return new Json.Obj(out);
    }

    /** The model context the request holds under {@code key} (its {@code model}, read in the body's one pass); named
     *  as {@code Json.Obj}'s getters are, a key each, as the server's surface guard reads a route's fields. */
    ModelInput getModel(String key) {
        int at = object(key);
        return key.equals(MODEL) ? Objects.requireNonNull(model, MODEL) : ModelInput.of(JsonCursor.at(text, at, DEPTH));
    }

    /** The lambda the request holds under {@code key}, read from its place, at the request's depth limit. */
    LambdaFunction getLambda(String key) {
        return ProtocolReader.lambda(text, object(key), DEPTH);
    }

    /**
     * The request's {@code parameterValues} under {@code key} ({@code [{name, value}]}; absent or null, none): each
     * name's let, read from its place when a parameter of the lambda takes it ({@code ExecuteInputs.boundParameters});
     * a name given twice, its last. Refused as a tree of them is ({@code ExecuteInputs.parameterValues}): a field
     * missing in its getter's words.
     */
    Map<String, Supplier<ValueSpecification>> getParameterValues(String key) {
        Map<String, Supplier<ValueSpecification>> byName = new LinkedHashMap<>();
        Integer f = fields.get(key);
        if (f == null) {
            return byName;
        }
        JsonCursor c = JsonCursor.at(text, f, DEPTH);
        int kind = c.kind();
        if (kind == JsonCursor.NULL) {
            return byName;
        }
        if (kind != JsonCursor.ARRAY) {
            throw new IllegalArgumentException("the request's '" + key + "' is not a JSON array" + at(f));
        }
        c.enterArray();
        while (c.nextItem()) {
            int item = c.offset();
            if (c.kind() != JsonCursor.OBJECT) {
                throw new IllegalArgumentException("a value of the request's '" + key + "' is not a JSON object"
                        + at(item));
            }
            String name = null;
            int value = -1;
            c.enterObject();
            for (String k; (k = c.nextKey()) != null; ) {
                if (k.equals(NAME)) {
                    int nameAt = c.offset();
                    if (c.kind() != JsonCursor.STRING) {
                        throw new IllegalArgumentException("a parameter value's 'name' is not a JSON string"
                                + at(nameAt));
                    }
                    name = c.string();
                } else {
                    if (k.equals(VALUE)) {
                        value = c.offset();
                    }
                    c.skip();
                }
            }
            if (name == null) {
                throw new IllegalArgumentException("Missing required field: " + NAME);
            }
            if (value < 0) {
                throw new IllegalArgumentException("Missing required field: " + VALUE);
            }
            String n = name;
            int v = value;
            byName.put(n, () -> ProtocolReader.let(n, text, v, DEPTH));
        }
        return byName;
    }

    /** {@code ", at line L, column C"}: where {@code offset} is in the request's text. */
    private String at(int offset) {
        String place = JsonCursor.at(text, 0, DEPTH).place(offset);
        return place == null ? "" : ", at " + place;
    }

    /** The request's field {@code key}, a JSON object: its place; refused, naming it, when missing or another
     *  value. */
    private int object(String key) {
        Integer f = fields.get(key);
        if (f == null) {
            // Json.Obj.get's words, which the routes answered with until the body was read in one pass
            throw new IllegalArgumentException("Missing required field: " + key);
        }
        if (text.charAt(f) != '{') {
            throw new IllegalArgumentException("the request's '" + key + "' is not a JSON object" + at(f));
        }
        return f;
    }
}
