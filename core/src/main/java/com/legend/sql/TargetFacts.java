// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

/**
 * WHAT THE LOWERING IS TOLD OF THE DATABASE IT WRITES FOR: facts the database's dialect states
 * ({@code SqlDialect.facts}), which the planner passes on as data, since the lowering imports no dialect.
 *
 * @param floatLiteral how the database computes with a Float literal (register S20)
 * @param erf whether the dialect writes {@code erf} itself; where it does not, the lowering writes a formula in its
 *            place ({@code lowering.ErfFormula})
 */
public record TargetFacts(SqlExpr.FloatLit.Kind floatLiteral, boolean erf) {
}
