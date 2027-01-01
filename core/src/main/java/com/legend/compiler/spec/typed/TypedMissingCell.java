// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.List;

/**
 * The cell of a row that holds no value: what an object of one of a union's sets has for a property that its set leaves
 * out and another of them maps. It is read as a table's cell is and never as the literal {@code []}: {@code toOne()} of
 * it raises nothing, and a comparison with it is false.
 *
 * @param info the property's type, and one value or none
 */
public record TypedMissingCell(ExprType info) implements TypedSpec {
    @Override
    public List<TypedSpec> children() {
        return List.of();
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, 0, "TypedMissingCell");
        return this;
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedMissingCell(info);
    }
}
