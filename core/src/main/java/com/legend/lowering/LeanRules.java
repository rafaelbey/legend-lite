// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import com.legend.sql.SqlExpr;
import com.legend.sql.SqlQuery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * THE LEAN RULES, IN THE ORDER THEY RUN (docs/designs/2026-12-15-ts-lean-sql-three-homes.md, the simplify stage).
 * Lowering writes each value where its Pure step computes it; these rules then leave out what cannot matter -- a
 * check that can never fire, a guard SQL already makes, a test a condition already answered, a column no one reads.
 * Two kinds, each in one place:
 * <ul>
 *   <li>{@link #ofCase} and {@link #ofFlatCase}, of one CASE as its site writes it;</li>
 *   <li>{@link #of}, of a whole statement once it is lowered: a list, each rule reading the statement the one before
 *       left, so its place in the list is part of the rule. The reason for each place is written beside it.</li>
 * </ul>
 */
final class LeanRules {

    private LeanRules() {
    }

    /** {@code q}, a lowered statement, with each rule applied in the list's order; {@code tied} the aliases of the rows
     *  a mapping ties to the row around them, {@code tableKeys} the keys its stores declare, by table alias, and
     *  {@code alias} the statement's next alias. */
    static SqlQuery of(SqlQuery q, Set<String> tied, Map<String, List<String>> tableKeys, Supplier<String> alias) {
        List<UnaryOperator<SqlQuery>> rules = List.of(
                // First: a count of rows a declared key makes one is 1 (the time model's D2). The checks that count
                // decided are dropped with it and a QUALIFY left with no window is the WHERE it then is, which the
                // rules below read: a definition is non-negative only once its dead check's arm is gone, and the
                // answer's filter is read where this leaves it.
                s -> KeyedCounts.fold(s, tableKeys),
                // The check that a joined row is there left out where the value is NULL without it. Before the rules that
                // read a value's conditions, which these checks are among.
                PresenceChecks::lean,
                // A square root's check left out where its operand is non-negative by its definition below, and a
                // guard that such a check had kept judged again.
                NonNegative::roots,
                // A value its own condition makes known, read as it is. Before the not-null rule, and not after:
                // that rule writes a value's conditions into the filter, which this one would lean, and it reads a
                // condition this one has already leaned.
                KnownConditions::lean,
                // A computed value's not-null test read from the value's own conditions.
                NotNullColumns::lean,
                // A column the rules above left unread is dropped only here.
                s -> SubselectPrune.prune(s, tied),
                // A join's side that only renames a shared relation's columns is that relation: once each star above
                // it is the columns it is read for.
                SharedReads::direct,
                // An AND or an OR that the rules above left as a value is written in order: before the last rule,
                // which counts the copies of a guard this writes.
                SidesInOrder::of,
                // Last: a value's copies are counted once each rule above has dropped those it can. It drops the
                // columns it leaves unread itself.
                s -> OncePerRow.of(s, alias));
        SqlQuery out = q;
        for (UnaryOperator<SqlQuery> rule : rules) {
            out = rule.apply(out);
        }
        return out;
    }

    /** {@code built}, a CASE as its site built it, leaned: its guard left out where SQL already gives the NULL
     *  ({@link NullGuards#lean}), then the arms a constant condition decides ({@link ConstantArms#fold}). */
    static SqlExpr ofCase(SqlExpr built) {
        return ConstantArms.fold(NullGuards.lean(built));
    }

    /** {@link #ofCase}, with an if-chain's CASEs made one CASE between the two ({@link #flat}): a scalar position's,
     *  where a covered division check is then one of the CASE's own WHENs. */
    static SqlExpr ofFlatCase(SqlExpr built) {
        return ConstantArms.fold(flat(NullGuards.lean(built)));
    }

    /** A CASE whose ELSE is a CASE, as one CASE of both's WHENs: {@code CASE WHEN a THEN x ELSE CASE WHEN b THEN y
     *  ELSE z END END} is {@code CASE WHEN a THEN x WHEN b THEN y ELSE z END} in every SQL (2026-10-15). Not where the
     *  ELSE is an enum's decode the CASE around it is no part of (2026-10-16, the relational corpus's
     *  tdsWithEnumReturn: {@code if(c, |$p.e, |$p.e)} over an enum, flattened, read as no decode of one column, so its
     *  plan's column type went unspelled): the decode keeps its own CASE. */
    private static SqlExpr flat(SqlExpr e) {
        if (e instanceof SqlExpr.Case c && c.otherwise() instanceof SqlExpr.Case inner
                && (com.legend.sql.DecodeShapes.flattenDecode(inner).isEmpty()
                        || com.legend.sql.DecodeShapes.flattenDecode(e).isPresent())) {
            List<SqlExpr.Case.When> whens = new ArrayList<>(c.whens().size() + inner.whens().size());
            whens.addAll(c.whens());
            whens.addAll(inner.whens());
            return new SqlExpr.Case(whens, inner.otherwise(), c.reason());
        }
        return e;
    }
}
