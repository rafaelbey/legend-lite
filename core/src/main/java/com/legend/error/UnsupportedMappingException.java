// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.error;

/**
 * What a mapping or a view states and lite cannot write: raised where a function is written from it, so that the
 * function, or the line of it, is told apart from one that is written and that the type-checker refuses.
 */
public final class UnsupportedMappingException extends NotImplementedException {

    public UnsupportedMappingException(String message) {
        super(message);
    }

    public UnsupportedMappingException(CatalogFeature feature, String message) {
        super(feature, message);
    }
}
