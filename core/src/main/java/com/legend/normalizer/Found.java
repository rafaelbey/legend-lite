// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

import com.legend.base.Nullable;
import com.legend.error.LegendCompileException;
import com.legend.error.UnsupportedMappingException;

/**
 * What the load step found of something only the writing of a set's function reads, or the failure it met finding
 * it: the model's error or a gap of lite's. The failure is raised where the value is read, so the load step raises
 * nothing the writing alone raised: a class above a broken one is the model's error at its own check, never the
 * mapping's at load.
 */
record Found<T>(@Nullable T value, @Nullable RuntimeException failure) {

    /** A lookup of the model, which may answer nothing. */
    interface Lookup<T> {
        @Nullable T find();
    }

    static <T> Found<T> of(Lookup<T> lookup) {
        try {
            return new Found<>(lookup.find(), null);
        } catch (LegendCompileException | UnsupportedMappingException e) {
            return new Found<>(null, e);
        }
    }

    static <T> Found<T> failed(RuntimeException failure) {
        return new Found<>(null, failure);
    }

    static <T> Found<T> is(@Nullable T value) {
        return new Found<>(value, null);
    }

    /** What was found, null where the model has none; the failure of finding it, raised. */
    @Nullable T get() {
        if (failure != null) {
            throw failure;
        }
        return value;
    }

    /** What was found, of a thing the model has or the finding refuses; its refusal, raised. */
    T found() {
        return java.util.Objects.requireNonNull(get(), "a thing the model has, or its refusal");
    }
}
