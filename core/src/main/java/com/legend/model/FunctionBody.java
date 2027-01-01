// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.model;

import com.legend.protocol.spec.ValueSpecification;

import java.util.List;

/**
 * What a function's body is held as: the statements it was written as, or, of a function lite writes itself, what
 * writes it. A reader that needs Pure asks for the statements and meets none in a body lite writes.
 */
public sealed interface FunctionBody permits FunctionBody.Statements, FunctionBody.Generated {

    /** A body written as Pure: its statements in order, none for a {@code {}} body. */
    record Statements(List<ValueSpecification> statements) implements FunctionBody {
        public Statements {
            statements = List.copyOf(statements);
        }
    }

    /** The body of a function lite writes itself: the type-checker writes it where it compiles the function
     *  ({@code compiler.spec.BodyWriter}). */
    non-sealed interface Generated extends FunctionBody {
    }

    /** The body of {@code statements}. */
    static FunctionBody of(List<ValueSpecification> statements) {
        return new Statements(statements);
    }
}
