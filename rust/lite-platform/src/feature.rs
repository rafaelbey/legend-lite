// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

//! `Feature`: the engine's execution feature flags -- `meta::pure::executionPlan::features::Feature`
//! (executionPlanFeature.pure), one closed enum, mirrored member for member. A flag is a compile-time fact of one
//! query's code: the planner reads it as a fact of the program and settles a flagged statement's calls into the
//! functions the flag makes of them (L4 of main's one-edition program, 2026-12-03, #148): no flag reaches the lowering.
//!
//! Ported from core's `com.legend.platform.Feature` (2026-11-12, docs/rust-port/PHASE3.md slice 1b; its consumers as
//! main's #148 states them, the merge of main at 2a35b99442, stage D, 2026-12-08). Java's `answered(flags)` (a flag
//! with no consumer refused by name) is not ported: its one caller is the planner's.

/// One flag (Java's constant names).
#[allow(non_camel_case_types)]
#[derive(Clone, Copy, Debug, PartialEq, Eq, Hash, PartialOrd, Ord)]
pub enum Feature {
    /// The engine transforms enum values in SQL (on) or in Java after the query (off); execution only ever transforms
    /// in SQL, which is the flag on: answered, a no-op for every answer (its off state shaped only legend-engine's plan
    /// text for tests, no longer written).
    PUSH_DOWN_ENUM_TRANSFORM,
    /// Variant-typed inputs to externalize / internalize. No consumer: loud when set.
    VARIANT_TYPE_AS_INPUT,
    /// Pre-#4900 equality: plain `=` where the platform emits IS NOT DISTINCT FROM. Consumer: the planner, which
    /// settles legend-engine's equality inside a store query into the database's plain `=` (`equalOfTheDatabase`).
    LEGACY_SQL_NULL_UNSAFE_EQUALS,
    /// Pure's 0-based, end-exclusive substring indexes become SQL's 1-based start and length. Consumer: the planner,
    /// which settles legend-engine's substring inside a store query into its substr, always corrected.
    CORRECT_SQL_SUBSTRING_INDEXING,
    /// Implicit sorts drop the NULLS clause. No claim: loud when set.
    USE_DB_NATIVE_IMPLICIT_NULL_ORDERING,
}

impl Feature {
    /// Java's `values()`.
    pub const VALUES: [Feature; 5] = [
        Feature::PUSH_DOWN_ENUM_TRANSFORM,
        Feature::VARIANT_TYPE_AS_INPUT,
        Feature::LEGACY_SQL_NULL_UNSAFE_EQUALS,
        Feature::CORRECT_SQL_SUBSTRING_INDEXING,
        Feature::USE_DB_NATIVE_IMPLICIT_NULL_ORDERING,
    ];

    /// The engine enum's fully qualified name.
    pub const FQN: &str = "meta::pure::executionPlan::features::Feature";

    /// Java's `name()`.
    pub fn name(self) -> &'static str {
        match self {
            Feature::PUSH_DOWN_ENUM_TRANSFORM => "PUSH_DOWN_ENUM_TRANSFORM",
            Feature::VARIANT_TYPE_AS_INPUT => "VARIANT_TYPE_AS_INPUT",
            Feature::LEGACY_SQL_NULL_UNSAFE_EQUALS => "LEGACY_SQL_NULL_UNSAFE_EQUALS",
            Feature::CORRECT_SQL_SUBSTRING_INDEXING => "CORRECT_SQL_SUBSTRING_INDEXING",
            Feature::USE_DB_NATIVE_IMPLICIT_NULL_ORDERING => "USE_DB_NATIVE_IMPLICIT_NULL_ORDERING",
        }
    }
}
