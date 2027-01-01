// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;
import com.legend.sql.OutputCol;

import java.util.List;

/**
 * A READ OF A TABLE THE SESSION HOLDS, made by an earlier step of the plan (phase 5 of the Deephaven landing, its first
 * unit, docs/designs/2026-12-18-deephaven-landing-phase-5.md): a relation {@code let} a database that keeps a made table
 * current planned as a statement of its own ({@code SqlDialect.keepsRelationLets}), and each reader of the let reading
 * that statement's table by its identity instead of the let's value spliced in. The {@link TypedFrameRef} precedent: a
 * typed leaf carrying a statement planned already, never a Pure node in the IR.
 *
 * @param identity the identity of the statement that makes the table (its request's)
 * @param columns  that statement's outputs, in order: the columns the table holds
 * @param info     the let's type (a relation)
 */
public record TypedHeldTable(String identity, List<OutputCol> columns, ExprType info) implements TypedSpec {

    public TypedHeldTable {
        columns = List.copyOf(columns);
    }

    @Override
    public List<TypedSpec> children() {
        return List.of();
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, 0, "TypedHeldTable");
        return this;
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedHeldTable(identity, columns, info);
    }
}
