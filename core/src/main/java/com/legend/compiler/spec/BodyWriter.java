// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

import com.legend.base.Nullable;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.model.FunctionBody;

/**
 * The body of a function lite writes itself: what writes it. The type-checker runs it where it compiles the function
 * ({@link SpecCompiler#compile}), with its own rules to write with, so the body is written and typed in one walk, and a
 * function nothing compiles is not written.
 */
@FunctionalInterface
public interface BodyWriter extends FunctionBody.Generated {

    /** The body, written with {@code b}. Raises what lite cannot write
     *  ({@link com.legend.error.UnsupportedMappingException}), and what the load met where the body reads it. */
    TypedSpec write(BodyBuilder b);

    /** The function whose body is written first, for this one to take what the two make alike of
     *  ({@link BodyBuilder#before}); null for one written by itself. */
    default @Nullable String after() {
        return null;
    }
}
