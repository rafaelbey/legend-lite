// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.ArrayList;
import java.util.List;

/**
 * A SET'S PROPERTY THAT IS REFUSED (register relational-mapping-type-at-compile): in the constructor a set's function
 * builds, the value of one property lite cannot write or type, left in the value's place and typed as the property is
 * declared. The set's other properties stand, so a query that does not read this one answers; one that reads it is
 * refused with its error where the query is resolved ({@code resolver.StoreEscapees}, the store-only nodes'
 * post-condition), before anything is planned: the refusal lands on its property, at use.
 *
 * <p>The typer writes one ({@code compiler.spec.NewChecker} under {@code Env#leaves}) in any set's constructor for a
 * line lite does not support, and in a relational set's for any other error of a line too: a value of another type than
 * the property's, a multiplicity it cannot fill, a call lite does not know. An error in a set the user wrote as Pure
 * refuses the set's function whole. A relational set's function is typed when a query first reads its set, in every
 * edition, and on the compile route in lite's edition alone, which reports there each refusal that is the model's error
 * ({@code SpecCompiler.checkEveryBody}). A call lite does not know ({@link #unsupported}) is refused as not supported,
 * since it may be a function lite lacks. The resolver writes one for an M2M set's property whose transform types and it
 * cannot compose over the source's rows, or that the set maps by more than one line ({@code resolver.ClassSources}):
 * refused at use too, as not supported.
 *
 * @param property the property
 * @param owner    the class the constructor builds
 * @param error    the refusal of the value: the typer's, in its function's frame once its function is typed, or the
 *                 resolver's
 * @param info     the property's declared type and multiplicity
 */
public record TypedRefusal(String property, String owner, RuntimeException error, ExprType info)
        implements TypedSpec {

    public TypedRefusal {
        java.util.Objects.requireNonNull(property, "property");
        java.util.Objects.requireNonNull(owner, "owner");
        java.util.Objects.requireNonNull(error, "error");
        java.util.Objects.requireNonNull(info, "info");
    }

    /** Whether the refusal is a gap of lite's: a line lite does not support yet, and no mistake of the model's. */
    public boolean gap() {
        return error instanceof com.legend.error.NotImplementedException;
    }

    /** Whether the refusal is worded as not supported: a {@link #gap}, or a call to a function nothing defines, which
     *  may be one lite lacks. */
    public boolean unsupported() {
        return gap() || com.legend.error.UnknownFunctionException.in(error);
    }

    /** The refusal a query that reads the property gets: the typer's error, or, for {@link #unsupported}, the
     *  property named as not supported. */
    public RuntimeException atUse() {
        if (unsupported()) {
            return new com.legend.error.NotImplementedException("property '" + property + "' of '" + owner
                    + "' is not supported: " + error.getMessage(), error);
        }
        return error;
    }

    /** This refusal with its error in {@code framed}: the error as its function's frame words it. */
    public TypedRefusal framed(RuntimeException framed) {
        return new TypedRefusal(property, owner, framed, info);
    }

    /** Every refusal in {@code body}, in order. */
    public static List<TypedRefusal> in(List<? extends TypedSpec> body) {
        List<TypedRefusal> out = new ArrayList<>();
        for (TypedSpec statement : body) {
            collect(statement, out);
        }
        return out;
    }

    /** {@code body} with each refusal's error passed through {@code frame}; the same list when it holds none. */
    public static List<TypedSpec> reframed(List<TypedSpec> body,
            java.util.function.UnaryOperator<RuntimeException> frame) {
        if (in(body).isEmpty()) {
            return body;
        }
        List<TypedSpec> out = new ArrayList<>(body.size());
        for (TypedSpec statement : body) {
            out.add(reframed(statement, frame));
        }
        return out;
    }

    private static TypedSpec reframed(TypedSpec n, java.util.function.UnaryOperator<RuntimeException> frame) {
        if (n instanceof TypedRefusal r) {
            return r.framed(frame.apply(r.error()));
        }
        return n.mapChildren(c -> reframed(c, frame));
    }

    private static void collect(TypedSpec n, List<TypedRefusal> out) {
        if (n instanceof TypedRefusal r) {
            out.add(r);
            return;
        }
        for (TypedSpec c : n.children()) {
            collect(c, out);
        }
    }

    @Override
    public List<TypedSpec> children() {
        return List.of();
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, 0, "TypedRefusal");
        return this;
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedRefusal(property, owner, error, info);
    }
}
