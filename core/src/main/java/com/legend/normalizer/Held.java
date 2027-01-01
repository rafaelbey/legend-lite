// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.compiler.ModelBuilder;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.protocol.TypeExpression;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * What a property holds, as the model knows the type it is declared as: found once, with the type
 * ({@link Declared}). {@code cls}: the class it holds instances of, one of the platform's among them; null where it
 * holds values. {@code kind}: the platform type its values are read as, a primitive the model declares as the one it
 * is based on; null for a class of the model's, and for an enumeration. {@code primitive}: whether it is declared as
 * one of the platform's primitives; {@code enumeration}: as an enumeration.
 */
record Held(@Nullable String cls, @Nullable String kind, boolean primitive, boolean enumeration) {

    private static final String PLATFORM = "meta::pure::metamodel::type::";
    private static final Held NOTHING = new Held(null, null, false, false);
    private static final Held ENUMERATION = new Held(null, null, false, true);
    private static final Map<String, Held> PRIMITIVES = primitives();

    private static Map<String, Held> primitives() {
        Map<String, Held> held = new HashMap<>();
        for (String name : Type.Primitive.byFqn().keySet()) {
            held.put(name, new Held(null, platformName(name), true, false));
        }
        return Collections.unmodifiableMap(held);
    }

    static Held of(@Nullable TypeExpression type, ModelBuilder model) {
        String name = type == null ? null : TypeExpression.rawClassName(type);
        if (name == null) {
            return NOTHING;
        }
        boolean plain = type instanceof TypeExpression.NameRef;
        Held primitive = PRIMITIVES.get(name);
        if (primitive != null) {
            return plain ? primitive : NOTHING;
        }
        if (model.knowledge().hierarchyClass(name).isPresent()) {
            return new Held(name, plain && name.contains("::") ? platformName(name) : null, false, false);
        }
        if (!plain) {
            return NOTHING;
        }
        String kind = model.findPrimitiveExtension(name).map(Type.Primitive::typeName)
                .orElseGet(() -> platformName(name));
        boolean enumeration = model.findEnum(name).isPresent();
        return enumeration && kind == null ? ENUMERATION : new Held(null, kind, false, enumeration);
    }

    /** The platform type {@code name} names: a bare name, which is no class of the model's, or one of the platform's
     *  own package, told exactly; null for any other. */
    private static @Nullable String platformName(String name) {
        return !name.contains("::") ? name : name.startsWith(PLATFORM) ? name.substring(PLATFORM.length()) : null;
    }

    /** Whether it holds instances of a class a mapping can map: {@code Any} and the enumeration metaclass hold a
     *  column's value as a data type does (the platform's own mappings read them so), and are typed where a query
     *  reads the set. */
    boolean mappable() {
        return cls != null && !cls.equals(PlatformTypes.ANY)
                && !cls.equals(com.legend.compiler.spec.InferenceKernel.ENUM_METACLASS_FQN);
    }
}
