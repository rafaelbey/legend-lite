// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.model;

import com.legend.protocol.Protocol;

/**
 * A {@code ###DataQualityValidation} rule as the model holds it (docs/designs/2026-12-24-data-quality-rules.md): the
 * protocol record the parser or the reader made, its names full paths once resolved. A compile checks it ({@code
 * compiler.spec.DataQualityChecks}); a query that does not ask for it never reads it.
 */
public record DataQualityDefinition(String qualifiedName, Protocol.PDataQuality rule) implements PackageableElement {
}
