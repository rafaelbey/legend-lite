// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.builtin.Pure;
import com.legend.compiler.element.TypedFunction;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedCInteger;
import com.legend.compiler.spec.typed.TypedFrom;
import com.legend.compiler.spec.typed.TypedLimit;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSlice;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedUserCall;
import com.legend.platform.ImplementationTable;

import java.util.List;

/**
 * THE MINT of a call node for a resolved overload — the resolved callee rides
 * the node, never a name. THE PICK (platform architecture untangle, step 4a):
 * the node's kind is the implementation table's answer, not the declaration's
 * kind. A declaration the platform runs by its own rule or form is minted a
 * NATIVE call whatever it is — a bodied declaration with a registered rule
 * lowers by the rule, never by its body. Only a Body row is minted a user call
 * and inlined.
 */
final class CallNodes {

    private CallNodes() {
    }

    /** {@code declared}, one of the platform's own functions ({@code Pure.java}), as the model compiles it. */
    static TypedFunction platformFunction(com.legend.compiler.element.ModelContext ctx,
            com.legend.model.NativeFunctionDefinition declared) {
        com.legend.model.FunctionId id = com.legend.model.FunctionId.of(declared);
        return ctx.findFunction(declared.qualifiedName()).stream().filter(f -> f.id().equals(id)).findFirst()
                .orElseThrow(() -> new IllegalStateException("the platform has no " + id + " (Pure.java)"));
    }

    static TypedSpec mint(ImplementationTable implementations, TypedFunction chosen,
            List<TypedSpec> args, ExprType out) {
        return mint(implementations, chosen, args, out, null);
    }

    /** The parsed-call form: the source span (the call-NAME token, the parser's
     * named-call convention) rides the native node — the raise-emission
     * provenance channel (leg 2). */
    static TypedSpec mint(ImplementationTable implementations, TypedFunction chosen,
            List<TypedSpec> args, ExprType out, com.legend.protocol.@com.legend.base.Nullable SourceInfo pos) {
        // A call is a NATIVE node when the platform runs the declaration by its
        // own rule or form (the table's row), or when there is no body to run;
        // a bodied declaration the platform REFUSES stays a user call — the
        // inliner reads the Refused row and raises the wall. (Minting a refused
        // body as a native node bypassed the wall: the corpus's SQL-printer
        // bodies were inlined through their switch arms, 1.2s -> 100s,
        // 2026-09-25.)
        boolean nativeNode = chosen.body().isEmpty()
                || implementations.runsByRule(chosen.definition());
        return nativeNode
                ? NormalizeFolds.foldReflection(new TypedNativeCall(chosen, args, out, pos))
                : new TypedUserCall(chosen, args, out, pos);
    }

    /** {@code n}, or, where it picks one value of a table or of its rows, what it picks. A table is one value, not its
     *  rows, so its {@code first()}, {@code head()}, {@code last()}, {@code at(0)} and {@code toOne()} are the table, and
     *  no other place of it is in range. Its rows are its {@code .rows} view, many: a pick of theirs is the cut to that row, written
     *  as the cut, so it stays a row's when the view is read as its table ({@link #rowsAsTheirTable}); their
     *  {@code toOne()} stays a call, which the database holds to one row, and the {@code toOne()} of that row is the
     *  row. Asked where the arguments are final, once the functions are inlined: only then has a call written in a generic function what it
     *  was handed, and a place held in a {@code let} its number. */
    static TypedSpec picked(TypedSpec n) {
        if (!(n instanceof TypedNativeCall call) || call.args().isEmpty()) {
            return n;
        }
        TypedSpec of = call.args().get(0);
        if (!Type.relationValued(of.info())) {
            return of.info().type() instanceof Type.RelationType && oneByItsType(of)
                    && Pure.AT_MULTIPLICITY_TO_ONE.contains(call.writtenId()) ? of : n;
        }
        boolean table = Type.isRelation(of.info().type());
        if (table && !Type.oneTable(of.info())) {
            return n;
        }
        com.legend.model.FunctionId id = call.writtenId();
        boolean first = call.args().size() == 1
                && (Pure.AT_COLLECTION_FIRST.contains(id) || Pure.AT_COLLECTION_HEAD.contains(id));
        if (first || table && call.args().size() == 1 && Pure.AT_COLLECTION_LAST.contains(id)) {
            return table ? of : new TypedLimit(of, number(1), call.info());
        }
        // a table that may be absent is still asked for: its toOne() stays a call
        if (table && Pure.AT_MULTIPLICITY_TO_ONE.contains(id) && oneByItsType(of)) {
            return of;
        }
        if (call.args().size() == 2 && Pure.AT_COLLECTION_AT.contains(id)
                && call.args().get(1) instanceof TypedCInteger at) {
            long place = at.value().longValue();
            if (!table) {
                return new TypedSlice(of, number(place), number(place + 1), call.info(), TypedSlice.OF_A_RELATION);
            }
            if (place != 0) {
                throw new com.legend.error.TypeInferenceException("at(" + place + ") of a table: a table is one value, so"
                        + " at(0) is the table and no other place is in range (its rows are its .rows, and slice(" + place
                        + ", " + (place + 1) + ") cuts to that row)");
            }
            return of;
        }
        return n;
    }

    private static boolean oneByItsType(TypedSpec n) {
        return n.info().multiplicity().equals(com.legend.compiler.element.type.Multiplicity.Bounded.ONE);
    }

    private static TypedSpec number(long n) {
        return new TypedCInteger(n, ExprType.one(Type.Primitive.INTEGER));
    }

    /** {@code n}, or its table where it is a table's {@code .rows} view: once each pick is what it picks
     *  ({@link #picked}), what reads the rows reads the table's. A {@code from()} of the rows is one of the table. */
    static TypedSpec rowsAsTheirTable(TypedSpec n) {
        if (n instanceof TypedFrom from && !Type.isRelation(from.info().type())
                && Type.relationValued(from.info()) && Type.isRelation(from.source().info().type())) {
            return from.withInfo(from.source().info());
        }
        return n instanceof TypedPropertyAccess view
                && view.property().equals(com.legend.compiler.element.type.PlatformTypes.ROWS_MARKER)
                && Type.isRelation(view.source().info().type()) ? view.source() : n;
    }
}
