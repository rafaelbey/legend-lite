// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.resolver;

import com.legend.builtin.NativeFn;
import com.legend.builtin.Pure;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.PlatformTypes;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCast;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedNewInstance;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.CatalogFeature;
import com.legend.error.NotImplementedException;

/**
 * An instance a JSON {@code Binding} reads out of a column (the normalizer's {@code BoundDocument}). An embedded
 * mapping's instance is there on every row; this one is absent where its document is, which its constructor does not
 * say. So a property of it is read as an embedded one's, and what asks whether it is there is refused.
 */
final class DocumentInstance {

    private DocumentInstance() {
    }

    /** Whether {@code instance} is one: a set's own, or a union's, whose constructor is written as an optional one. */
    static boolean is(TypedNewInstance instance) {
        return instance.info().multiplicity().equals(Multiplicity.Bounded.ZERO_ONE) || document(instance) != null;
    }

    /** {@code read}, unless it is such an instance used whole. */
    static TypedSpec notWhole(TypedSpec read, String property) {
        if (folded(read) instanceof TypedNewInstance instance && is(instance)) {
            throw new NotImplementedException(CatalogFeature.BINDING,
                    "'" + SyntheticHeads.realHead(property) + "' used as a whole value is read through a Binding:"
                    + " that, or whether it is there, is not supported yet -- read one of its properties");
        }
        return read;
    }

    /** {@code composed}, a value a model-to-model line's expression uses: refused where it is such an instance whole. */
    static TypedSpec usedIn(TypedSpec expression, TypedSpec composed) {
        // toOne hands its value on: what uses that is asked in its turn
        return expression instanceof TypedNativeCall c && Pure.isToOneCall(c.callee().qualifiedName()) ? composed
                : notWhole(composed, composed instanceof TypedPropertyAccess pa ? pa.property()
                        : composed.info().type().typeName());
    }

    /** {@code read} with its reads of a constructor's properties made: the value itself. */
    private static TypedSpec folded(TypedSpec read) {
        TypedSpec value = Pipelines.unwrapToOne(read);
        return value instanceof TypedPropertyAccess pa && folded(pa.source()) instanceof TypedNewInstance of
                && of.properties().get(pa.property()) instanceof TypedSpec at ? folded(at) : value;
    }

    /** The document whose keys {@code instance}'s properties are, or null for any other instance. */
    static @com.legend.base.Nullable TypedSpec document(TypedNewInstance instance) {
        for (TypedSpec value : instance.properties().values()) {
            TypedSpec v = Pipelines.unwrapToOne(value);
            TypedSpec key = v instanceof TypedNewInstance inner ? document(inner)
                    : v instanceof TypedCast to ? to.source() : null;
            if (key instanceof TypedNativeCall get && isGet(get) && isDocument(get.args().get(0))) {
                return get.args().get(0);
            }
        }
        return null;
    }

    private static boolean isDocument(TypedSpec v) {
        return v instanceof TypedCast c ? c.wire() && c.target() instanceof Type.ClassType t && PlatformTypes.isVariant(t)
                : v instanceof TypedNativeCall get && isGet(get) && isDocument(get.args().get(0));
    }

    private static boolean isGet(TypedNativeCall c) {
        return NativeFn.ResolverForm.of(c.callee().id()).orElse(null) == NativeFn.ResolverForm.VARIANT_GET;
    }
}
