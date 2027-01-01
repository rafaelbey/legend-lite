// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.normalizer;

/**
 * What the load step resolved of one set of a mapping, by the set's kind. The set's function is written from this,
 * and looks nothing of it up again.
 */
sealed interface Resolved permits ResolvedSet, ResolvedPure, ResolvedRelation, UnionSynthesis.Members {
}
