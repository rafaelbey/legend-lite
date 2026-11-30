// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

/** Planted: a dialect's root for a test's planted renderers outside this package (SqlFnSortedTest's), which name no
 *  dialect themselves (DatabaseOwners). Imported, never built. */
// (the Rust port, the merge of main at 8d6bc27c5, 2026-11-30: a SqlDialect, not an AnsiSqlRenderer subclass -- the
// port has no Java renderer, so no AnsiSqlRenderer)
public abstract class PlantedDialectBase implements SqlDialect {
}
