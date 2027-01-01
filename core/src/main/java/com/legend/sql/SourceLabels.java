// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * THE DEFINITION OWNS THE SPELLING: a statement with each column read, and each {@code SELECT *}'s list of its columns,
 * stamped with the {@link OutputCol.Origin} its source's own label has. A database that folds bare names spells a
 * table's column and a select's label ({@code AS "id"}) apart, so a read built from a table's columns and addressed at a
 * derived table, or one over a star a pass has since written out as a list, names a column that is not there.
 *
 * <p>Aliases are unique in one lowered statement, so one map from an alias to its columns holds, a correlated read's
 * included. A name its source does not declare keeps its stamp; a read keeps its own type, nullable on an outer join's
 * padded side where the label is not.
 */
public final class SourceLabels {

    private SourceLabels() {
    }

    /** {@code q}, one lowered statement, so stamped; {@code q} itself where every stamp is right. */
    public static SqlQuery of(SqlQuery q) {
        Frames frames = new Frames();
        SqlQuery framed = frames.rewrite(q);
        return new SqlRewriter() {
            @Override
            protected SqlExpr expr(SqlExpr e) {
                if (!(e instanceof SqlExpr.Column c) || c.table() == null) {
                    return e;
                }
                OutputCol label = frames.columns.getOrDefault(c.table(), Map.of()).get(c.name());
                if (label == null || label.origin() == c.origin()) {
                    return e;
                }
                return c.type() instanceof TypeFact.Typed t
                        ? SqlExpr.Column.of(c.table(), c.name(), t.type(), t.nullable(), label.origin())
                        : SqlExpr.Column.of(c.table(), label);
            }
        }.rewrite(framed);
    }

    /** Each source's columns by its alias, read from the innermost out; a frame that states its columns itself (a
     *  {@code SELECT *}, a read of a common table expression) is given its source's labels on the way. */
    private static final class Frames extends SqlRewriter {
        private final Map<String, Map<String, OutputCol>> columns = new HashMap<>();
        /** The common table expressions in scope, the innermost first. */
        private final Deque<SqlWith.Cte> ctes = new ArrayDeque<>();

        @Override
        protected SqlWith.Cte cte(SqlWith.Cte c) {
            ctes.push(c);
            return c;
        }

        @Override
        protected SqlQuery with(SqlWith w) {
            w.ctes().forEach(c -> ctes.pop());
            return w;
        }

        @Override
        protected SqlQuery select(SqlSelect s) {
            if (!s.projections().isEmpty()) {
                return s;   // its projections are its labels
            }
            List<OutputCol> labels = labelled(s.outputs(), s.from().outputs());
            return labels == s.outputs() ? s : s.withOutputs(labels);
        }

        @Override
        protected SqlSource source(SqlSource s) {
            if (s instanceof SqlSource.Join || s instanceof SqlSource.Dual) {
                return s;
            }
            SqlSource at = s instanceof SqlSource.Cte c ? cteRead(c) : s;
            Map<String, OutputCol> byName = new HashMap<>();
            at.outputs().forEach(o -> byName.putIfAbsent(o.name(), o));
            columns.put(at.alias(), byName);
            return at;
        }

        private SqlSource.Cte cteRead(SqlSource.Cte read) {
            for (SqlWith.Cte c : ctes) {
                if (c.name().equals(read.name())) {
                    List<OutputCol> labels = labelled(read.outputs(), c.query().outputs());
                    return labels == read.outputs() ? read : new SqlSource.Cte(read.name(), read.alias(), labels);
                }
            }
            return read;   // a recursion's own name, or an expression the statement does not hold
        }

        /** {@code own}, a frame's columns, each with the origin of the source's column it passes on; as they are where
         *  the frame does not pass its source's columns on one for one. */
        private static List<OutputCol> labelled(List<OutputCol> own, List<OutputCol> source) {
            if (own.size() != source.size()) {
                return own;
            }
            List<OutputCol> out = new ArrayList<>(own.size());
            boolean same = true;
            for (int i = 0; i < own.size(); i++) {
                OutputCol o = own.get(i);
                OutputCol from = source.get(i);
                if (!o.name().equals(from.name())) {
                    return own;
                }
                same &= o.origin() == from.origin();
                out.add(new OutputCol(o.name(), o.type(), o.nullable(), from.origin()));
            }
            return same ? own : out;
        }
    }
}
