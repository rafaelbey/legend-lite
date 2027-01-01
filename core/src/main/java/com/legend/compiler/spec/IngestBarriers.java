// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedFrameRef;
import com.legend.compiler.spec.typed.TypedGetAll;
import com.legend.compiler.spec.typed.TypedLet;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.compiler.spec.typed.TypedTableReference;
import com.legend.error.TypeInferenceException;
import com.legend.sql.SqlQuery;

import java.util.ArrayList;
import java.util.List;

/**
 * AN INGEST'S BARRIER, typed (docs/designs/2026-12-24-materialized-views-and-availability.md, step 4): a function of the
 * newest batch each other ingest its views read has landed, a relation with a row for each, that says whether the views
 * are refreshed over exactly those batches. It is typed as any function is, its one parameter given that relation's type
 * ({@link com.legend.protocol.spec.IngestBarrier#typed}). The relation's rows are the planner's.
 */
public final class IngestBarriers {

    private IngestBarriers() {
    }

    /** {@code body}, a barrier's statements as typed, with its parameter {@code parameter} bound to the {@code rows} that
     *  {@code latest} answers, which the statement the body lowers to reads by {@code name}. */
    public static List<TypedSpec> over(List<TypedSpec> body, String parameter, ExprType rows, String name,
            SqlQuery latest) {
        List<TypedSpec> bound = new ArrayList<>(List.of(new TypedLet(parameter, new TypedFrameRef(name, rows, latest),
                rows)));
        bound.addAll(body);
        return bound;
    }

    /** {@code body}, the statements of {@code ingest}'s barrier as typed, held to what a barrier answers: one Boolean. */
    public static void answers(String ingest, List<TypedSpec> body) {
        ExprType answer = body.getLast().info();
        if (answer.type() != Type.Primitive.BOOLEAN || !answer.multiplicity().equals(Multiplicity.Bounded.ONE)) {
            throw new TypeInferenceException("the barrier of " + ingest + " answers " + answer.type().typeName()
                    + ", not one Boolean: true where its views are to be refreshed");
        }
    }

    /** {@code answer}, {@code ingest}'s barrier's with every call in it inlined, reads nothing but what it is given. */
    public static void reads(String ingest, TypedSpec answer) {
        answer.eachNode(n -> {
            String read = n instanceof TypedTableReference t ? "the table '" + t.table() + "' of " + t.store()
                    : n instanceof TypedGetAll c ? "the class " + c.classFqn() : null;
            if (read != null) {
                throw new TypeInferenceException("the barrier of " + ingest + " reads " + read + ": it reads the newest"
                        + " batch of each ingest its views read, which it is given, and nothing else");
            }
        });
    }
}
