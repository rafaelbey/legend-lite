// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec.typed;

import com.legend.compiler.element.type.ExprType;

import java.util.List;
import java.util.Objects;

/**
 * A PRINT A COMPATIBILITY DOOR TOOK OFF A TEST BODY'S SIDE (AGENTS.md, "the print rule"; the edition program's step 8,
 * part A, 2026-11-30: until then a call of one of four marker functions whose second argument was the edge's own note,
 * a text, which the user ruled a shortcut: "Have to fix this properly in A"). {@code operand} is what is planned and
 * fetched as any side is; {@code print} is the door's typed record of the print, which the compiler and the planner
 * carry and never read; {@code within}, of a print that writes a JSON document, is the properties that lead in it to the
 * document {@code operand} answers (none where it is that document); {@code info} is what the print answers: a String,
 * its lines (String[*]), or the Integer or Boolean the string functions after the print answer. Only a compatibility
 * door writes one; nothing lowers it.
 */
public record TypedPrinted(TypedSpec operand, Print print, List<String> within, ExprType info) implements TypedSpec {

    /** The door's record of a print: the edge's, opaque to everything between the door and the edge's printer. */
    public interface Print {
    }

    public TypedPrinted {
        Objects.requireNonNull(operand, "operand");
        Objects.requireNonNull(print, "print");
        within = List.copyOf(within);
        Objects.requireNonNull(info, "info");
    }

    @Override
    public List<TypedSpec> children() {
        return List.of(operand);
    }

    @Override
    public TypedSpec withChildren(List<TypedSpec> kids) {
        TypedSpec.expectChildren(kids, 1, "TypedPrinted");
        return new TypedPrinted(kids.get(0), print, within, info);
    }

    @Override
    public TypedSpec withInfo(ExprType info) {
        return new TypedPrinted(operand, print, within, info);
    }
}
