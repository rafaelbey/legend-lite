// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.compiler.spec;

/**
 * What the type-checker notes of a body as it types it: that it made a node one of the rules of a whole body is of. A
 * body is walked for a rule only where it was noted, so most are walked once, as they are typed. A note may be of a node
 * the body did not keep; each rule keeps its own test of a node and its own refusal.
 */
enum BodyNote {
    /** A comparison across types ({@link CrossTypeComparisons}). */
    ACROSS_TYPES,
    /** A quantified comparison over a relation ({@link RelationQuantifierChecks}). */
    QUANTIFIED,
    /** A class read through a property of a class ({@link MilestonedEndChecks}). */
    CLASS_READ
}
