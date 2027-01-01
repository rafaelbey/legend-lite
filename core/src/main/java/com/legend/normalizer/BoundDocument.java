// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.BodyBuilder;
import com.legend.compiler.ModelBuilder;
import com.legend.model.ClassDefinition;
import com.legend.protocol.Multiplicity;
import com.legend.protocol.TypeExpression;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The instance a JSON {@code Binding} reads out of one value, as Pure: {@code ^Body(ref = get(doc, 'ref')->to(@String),
 * dates = ^Dates(...))}, each property a key of the document. It reads its owner's row, as an embedded mapping does.
 *
 * <p>A property it does not read is left out, so a query of it is refused: one of many values, an enumeration, a class
 * inside itself, and a data type a document's value does not decide ({@code Date}, {@code Number}).
 */
final class BoundDocument {

    private static final Set<String> READ = Set.of("String", "Integer", "Float", "Decimal", "Boolean", "StrictDate",
            "DateTime");

    private static final String PLATFORM = "meta::pure::metamodel::type::";

    private BoundDocument() {
    }

    /** The instance read of a document: its class and, of the class's stored properties, those read. */
    record Shape(String className, List<Key> keys) {
    }

    /** One property read at its key: {@code inner}, the instance it holds, else {@code primitive}, the data type
     *  its value is read as. */
    record Key(ClassDefinition.PropertyDefinition property, @com.legend.base.Nullable Shape inner,
            @com.legend.base.Nullable String primitive) {
    }

    /** What is read of {@code owner}'s {@code property} through {@code binding}: null where its document is not
     *  read here, and for a binding that is no JSON one. */
    static @com.legend.base.Nullable Shape shape(String owner, String property,
            @com.legend.base.Nullable String binding, ModelBuilder model) {
        if (binding == null || !model.isJsonBinding(binding)) {
            return null;
        }
        return shape(model.knowledge().propertyDef(model.knowledge().lineage(owner).get(0), property), model);
    }

    /** The same of a property as its class stores it. */
    static @com.legend.base.Nullable Shape shape(ClassDefinition.@com.legend.base.Nullable PropertyDefinition p,
            ModelBuilder model) {
        if (p == null || !toOne(p) || !(p.type() instanceof TypeExpression.NameRef type)
                || model.findClass(type.name()).isEmpty()) {
            return null;
        }
        List<Key> keys = keys(type.name(), new HashSet<>(), model);
        return keys.isEmpty() ? null : new Shape(type.name(), keys);
    }

    /** The instance of {@code shape} in {@code value}, a column's text or its semi-structured value. */
    static TypedSpec instance(BodyBuilder b, Shape shape, TypedSpec value) {
        return made(b, shape, b.document(value));
    }

    private static TypedSpec made(BodyBuilder b, Shape shape, TypedSpec document) {
        List<BodyBuilder.Field> fields = new ArrayList<>(shape.keys().size());
        for (Key key : shape.keys()) {
            String name = key.property().name();
            fields.add(b.field(name, false, key.property(), () -> {
                TypedSpec at = b.call("get", document, b.text(name));
                return key.inner() != null ? made(b, key.inner(), at)
                        : b.to(at, java.util.Objects.requireNonNull(key.primitive()));
            }));
        }
        return b.instance(shape.className(), fields);
    }

    /** The properties of {@code classFqn} read here; {@code within}: the classes the walk is inside. */
    private static List<Key> keys(String classFqn, Set<String> within, ModelBuilder model) {
        within.add(classFqn);
        List<Key> keys = new ArrayList<>();
        for (ClassDefinition.PropertyDefinition p : model.knowledge().storedProperties(classFqn)) {
            if (!toOne(p) || !(p.type() instanceof TypeExpression.NameRef type)) {
                continue;
            }
            String primitive = type.name().startsWith(PLATFORM) ? type.name().substring(PLATFORM.length())
                    : type.name();
            if (model.findClass(type.name()).isPresent()) {
                List<Key> inner = within.contains(type.name()) ? List.of() : keys(type.name(), within, model);
                if (!inner.isEmpty()) {
                    keys.add(new Key(p, new Shape(type.name(), inner), null));
                }
            } else if (READ.contains(primitive)) {
                keys.add(new Key(p, null, primitive));
            }
        }
        within.remove(classFqn);
        return keys;
    }

    private static boolean toOne(ClassDefinition.PropertyDefinition p) {
        return p.multiplicity() instanceof Multiplicity.Concrete c && Integer.valueOf(1).equals(c.upperBound());
    }
}
