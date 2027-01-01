// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.builtin.Pure;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.element.type.Multiplicity;
import com.legend.compiler.element.type.Type;
import com.legend.compiler.spec.typed.TypedNativeCall;
import com.legend.compiler.spec.typed.TypedPropertyAccess;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.model.FunctionId;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;

import java.util.List;

/**
 * The engine's NULL-COMPENSATION emissions for negated predicates
 * (dbExtension.pure processNotEqual/processNotIn): pure equality is
 * TOTAL over collections (eq over empty is false, so {@code x != v}
 * MATCHES null x) while SQL three-valued {@code <>} silently drops null
 * rows — the corpus's null-consistency family pins the difference
 * (task #62). Split from {@link Scalars} (file-size seam).
 */
final class NullSemantics {

    /** The comparisons whose rule guards each optional operand ({@link #optionalOperandGuards}). */
    static final List<FunctionId> GUARDED = FunctionId.all(Pure.AT_BOOLEAN_LESS_THAN,
            Pure.AT_LEGEND_LITE_LESS_THAN, Pure.AT_BOOLEAN_LESS_THAN_EQUAL, Pure.AT_LEGEND_LITE_LESS_THAN_EQUAL,
            Pure.AT_BOOLEAN_GREATER_THAN, Pure.AT_LEGEND_LITE_GREATER_THAN, Pure.AT_BOOLEAN_GREATER_THAN_EQUAL,
            Pure.AT_LEGEND_LITE_GREATER_THAN_EQUAL, Pure.AT_BOOLEAN_BETWEEN, Pure.AT_STRING_STARTS_WITH,
            Pure.AT_STRING_ENDS_WITH, Pure.AT_STRING_CONTAINS);

    private NullSemantics() {
    }

    /** {@code comparison}, a positive condition, with each operand that only its navigation makes optional as its own
     *  row holds it: a row that is not there and a comparison that is false are one answer there, so no guard is
     *  written for it. */
    static TypedNativeCall asTheirRowsHold(TypedNativeCall comparison) {
        List<TypedSpec> sides = comparison.args().stream().map(NullSemantics::asItsRowHolds).toList();
        return sides.equals(comparison.args()) ? comparison
                : new TypedNativeCall(comparison.callee(), sides, comparison.info());
    }

    private static TypedSpec asItsRowHolds(TypedSpec side) {
        Multiplicity own = switch (side) {
            case TypedPropertyAccess read when Type.relationSchema(read.source().info().type())
                    instanceof Type.RelationType row -> row.columns().stream()
                            .filter(c -> c.name().equals(read.property())).findFirst()
                            .map(Type.Column::multiplicity).orElse(side.info().multiplicity());
            case TypedNativeCall value -> value.callee().returnMultiplicity();
            default -> side.info().multiplicity();
        };
        return isOptional(side.info().multiplicity()) && Multiplicity.Bounded.ONE.equals(own)
                ? side.withInfo(new ExprType(side.info().type(), own)) : side;
    }

    /**
     * The pure {@code [0..1]} comparison overloads' bodies, inlined at the
     * COMPARISON SITE (audit 20a H2 — real mechanism, not a not()-side
     * wrap): {@code greaterThan(left:Number[0..1], right:Number[1]) =
     * $left->isNotEmpty() && greaterThan($left->toOne(), $right)}
     * (legend-pure inequality/greaterThan.pure; engine stringExtension.pure
     * for startsWith/endsWith). Each OPTIONAL non-literal operand
     * contributes an {@code IS NOT NULL} conjunct — active in EVERY
     * context (negated, value position, composed), exactly like the
     * inlined overload body reaching SQL as
     * {@code X is not null and X > 30} (engine testFilters golden).
     */
    static SqlExpr optionalOperandGuards(
            com.legend.compiler.spec.typed.TypedNativeCall n,
            List<SqlExpr> loweredArgs, SqlExpr cmp) {
        List<SqlExpr> conj = new java.util.ArrayList<>();
        for (int i = 0; i < loweredArgs.size(); i++) {
            if (isOptional(n.args().get(i).info().multiplicity())
                    && !EqNot.isSqlLiteral(loweredArgs.get(i))) {
                conj.add(SqlExpr.Call.of(SqlFn.IS_NOT_NULL, loweredArgs.get(i)));
            }
        }
        if (conj.isEmpty()) {
            return cmp;
        }
        conj.add(cmp);
        // the engine carries guard+comparison as a GROUP (its
        // moveExtraFilterToFilter wrap): standalone it renders
        // parenthesized; merged into a larger and-chain the group
        // flattens away (Conditions.allOf)
        return new SqlExpr.Group(new SqlExpr.Call(SqlFn.AND, conj));
    }

    static boolean isOptional(
            com.legend.compiler.element.type.Multiplicity m) {
        return m instanceof com.legend.compiler.element.type.Multiplicity.Bounded b
                && b.lower() == 0 && Integer.valueOf(1).equals(b.upper());
    }

}
