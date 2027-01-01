// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.compiler.spec.typed.TypedFuncCol;
import com.legend.compiler.spec.typed.TypedSerializeGraph;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;

import java.util.ArrayList;
import java.util.List;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import java.util.function.Function;

/**
 * The CHECKED serialize envelope ({@code graphFetchChecked}): each object
 * wraps as {@code {defects: [...], value: obj}} where the defects array
 * collects one engine-shaped defect object per class constraint that does
 * NOT hold. A predicate that evaluates to SQL NULL (a required property
 * absent on the wire) is the SQL analog of the engine's generated
 * checker THROWING mid-evaluation, and produces the engine's
 * catch-branch defect — {@code Unable to evaluate constraint [id]:
 * data not available - check your mappings} (reference:
 * legendJavaPlatformBinding shared/constraints.pure
 * generateConstraintMethod, the NullPointerException catch). Before
 * this arm a NULL predicate produced NO defect — an object violating
 * every constraint reported clean (type audit D102). The engine's
 * defect shape is the dataQuality {@code Defect} serialization —
 * id/externalId/message/enforcementLevel/ruleType/ruleDefinerPath/path.
 */
final class CheckedEnvelope {

    private CheckedEnvelope() {
    }

    /** A checked child's envelope, a column of the live frame {@code fr[0]}: the {defects, value} of a to-one, NULL for
     *  none, or an array of one for each of a to-many. Worked out once, in a lateral join of one row: its value and its
     *  defects both read it. Several of a to-one are an error, as they are to a fetch that is not checked. */
    static SqlExpr.CheckedDefects.Hoist attach(SqlSelect[] fr, SqlSelect childSelect, List<String> path,
            boolean toMany, String alias) {
        OutputCol result = childSelect.outputs().get(0);
        SqlSelect one = toMany ? childSelect : childSelect.withProjections(List.of(new SqlSelect.Projection(
                theOnly(childSelect.projections().get(0).expr()), result.name(), result)));
        fr[0] = fr[0].withFrom(new SqlSource.Join(fr[0].from(), new SqlSource.Subselect(one, alias, null),
                SqlSource.Join.Kind.CROSS_LATERAL, null));
        return new SqlExpr.CheckedDefects.Hoist(path, SqlExpr.Column.of(alias, one.outputs(), result.name()), toMany);
    }

    /** {@code value} of the one row there may be, NULL for none. */
    private static SqlExpr theOnly(SqlExpr value) {
        SqlExpr rows = new SqlAgg.Reducer(SqlAgg.Fn.COUNT, List.of(), false, List.of());
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.GREATER, rows, new SqlExpr.IntLit(1)),
                SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(RaiseKind.SIZE_NOT_MULTIPLICITY, List.of(
                        new SqlExpr.StringLit("[1]"), rows))))), new SqlAgg.Reducer(SqlAgg.Fn.ANY_VALUE, List.of(value), false,
                                List.of()), SqlExpr.Reason.RAISE);
    }

    /** A nested child's term in the parent object: a plain scalar subquery,
     * or — for a CHECKED child — its lateral envelope's value, the hoist
     * recorded for {@link #wrap}. */
    static SqlExpr childTerm(SqlSelect[] fr, SqlSelect childSelect,
            TypedSerializeGraph.Child child, List<SqlExpr.CheckedDefects.Hoist> hoists,
            java.util.function.Supplier<String> alias, List<String> prefix) {
        if (child.node().checkedConstraints() == null) {
            return new SqlExpr.ScalarSubquery(childSelect);
        }
        List<String> path = new ArrayList<>(prefix);
        path.add(child.property());
        SqlExpr.CheckedDefects.Hoist h = attach(fr, childSelect, path, child.node().arrayWrap(), alias.get());
        hoists.add(h);
        return new SqlExpr.CheckedChildValue(h.envelope(), h.toMany());
    }

    /** The checked object of {@code obj}: its defects, {@code source}, what it was made of, where it is not null, and
     *  its value. */
    static SqlExpr wrap(TypedSerializeGraph g, SqlExpr obj,
            Function<TypedFuncCol, SqlExpr> render, List<SqlExpr.CheckedDefects.Hoist> hoists,
            @com.legend.base.Nullable SqlExpr source) {
        List<SqlExpr> cases = new ArrayList<>();
        for (var cc : java.util.Objects.requireNonNull(
                g.checkedConstraints(), "wrap() requires checked constraints")) {
            SqlExpr pred = render.apply(cc.predicate());
            TypedFuncCol own = cc.message();
            // a constraint with no ~message: the one catalog's sentence over its id and its class's simple name,
            // legend-pure's (DefaultConstraintHandler.java:90; legend-engine's alike) -- DATA in the answer, worded at
            // planning, the class's name a fact of the model (stage B's B2b S3, 2026-11-24, Q6: until then the
            // resolver wrote legend-engine's sentence as a literal). A plain literal, as the resolver's was: no
            // audience rewords it, so no record rides in the plan, whose JSON stays as lean as it was (G3; the
            // lean-SQL baseline measured the record's +2,398 characters on DuckDB's checked graph fetches)
            String simple = cc.definerFqn().substring(cc.definerFqn().lastIndexOf(':') + 1);
            SqlExpr msg = own != null ? render.apply(own)
                    : new SqlExpr.StringLit(com.legend.error.ErrorKind.CONSTRAINT_VIOLATED.sentence(
                            List.of(cc.id(), simple)));
            List<SqlExpr.Case.When> whens = new ArrayList<>();
            if (!told(pred)) {
                // data in a successful answer: legend-engine's sentence over the constraint's id, a literal worded at
                // planning, as a broken constraint's is
                whens.add(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.IS_NULL, pred), defect(cc, new SqlExpr.StringLit(
                        com.legend.error.ErrorKind.CONSTRAINT_UNEVALUABLE.sentence(List.of(cc.id()))))));
            }
            whens.add(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.NOT, pred), defect(cc, msg)));
            cases.add(new SqlExpr.Case(whens, new SqlExpr.NullLit(), SqlExpr.Reason.CARRIER));
        }
        SqlExpr own = cases.isEmpty() ? new SqlExpr.ArrayLit(List.of())
                : new SqlExpr.CompactList(new SqlExpr.ArrayLit(cases));
        // legend-engine goes on to an object's children by their property names' order
        // checked CHILDREN hoist through the semantic node — spelled by the
        // dialect strategy (CheckedDefectsToLists); absent, the own list stands
        SqlExpr defects = SqlExpr.Call.of(SqlFn.TO_VARIANT,
                hoists.isEmpty() ? own : new SqlExpr.CheckedDefects(own, hoists.stream()
                        .sorted(java.util.Comparator.comparing(h -> String.join("\0", h.path()))).toList()));
        List<SqlExpr> parts = new ArrayList<>(List.of(new SqlExpr.StringLit("defects"), defects));
        if (source != null) {
            parts.addAll(List.of(new SqlExpr.StringLit("source"), source));
        }
        parts.addAll(List.of(new SqlExpr.StringLit("value"), obj));
        return new SqlExpr.JsonObject(parts);
    }

    /** Whether {@code e} is true or false of any row, as a test of whether a value is there is: never missing. */
    private static boolean told(SqlExpr e) {
        return switch (e) {
            case SqlExpr.BoolLit b -> true;
            case SqlExpr.Exists x -> true;
            case SqlExpr.Group g -> told(g.inner());
            case SqlExpr.Call c -> switch (c.fn()) {
                case IS_NULL, IS_NOT_NULL, IS_DISTINCT_FROM, NULL_SAFE_EQUAL, NULL_SAFE_NOT_EQUAL -> true;
                case AND, OR, NOT -> c.args().stream().allMatch(CheckedEnvelope::told);
                default -> false;
            };
            default -> false;
        };
    }

    /** One engine-shaped defect object with the given message term. */
    private static SqlExpr defect(
            TypedSerializeGraph.CheckedConstraint cc, SqlExpr msg) {
        return new SqlExpr.JsonObject(List.of(
                new SqlExpr.StringLit("id"),
                new SqlExpr.StringLit(cc.id()),
                new SqlExpr.StringLit("externalId"),
                cc.externalId() == null ? new SqlExpr.NullLit() : new SqlExpr.StringLit(cc.externalId()),
                new SqlExpr.StringLit("message"), msg,
                new SqlExpr.StringLit("enforcementLevel"),
                new SqlExpr.StringLit(cc.level()),
                new SqlExpr.StringLit("ruleType"),
                new SqlExpr.StringLit("ClassConstraint"),
                new SqlExpr.StringLit("ruleDefinerPath"),
                new SqlExpr.StringLit(cc.definerFqn()),
                new SqlExpr.StringLit("path"),
                SqlExpr.Call.of(SqlFn.TO_VARIANT,
                        new SqlExpr.ArrayLit(List.of()))));
    }
}
