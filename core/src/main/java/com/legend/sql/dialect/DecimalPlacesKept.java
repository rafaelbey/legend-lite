// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.DeclaredKind;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.sql.TypeFact;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * A DECIMAL KEEPS ITS PLACES BESIDE ONE OF MORE WHOLE DIGITS, on DuckDB. Where one column holds two decimals (a CASE, a
 * COALESCE, the greater or the lesser of two, a list, a union), and where one is looked for in a list or among a query's
 * rows, DuckDB finds one type for both, and where that needs more than 38 digits it gives up places and says nothing. A total
 * is always so: the sum of a DECIMAL(10,2) is a DECIMAL(38,2), beside which 2.2525 is 2.25. So the one of more whole digits is
 * read with the places of both:
 *
 * <pre>
 *   CASE WHEN t.k = 'a' THEN 1.5004 ELSE CAST(SUM(t.x) AS DECIMAL(38, 4)) END
 * </pre>
 *
 * A value too large for that is DuckDB's own refusal.
 */
final class DecimalPlacesKept extends SqlRewriter {

    /** The most digits of a decimal, and the places of one whose digits are not said, as one that a run hands over. */
    private static final int DIGITS = 38;
    private static final int UNSAID = 18;

    /** The functions that DuckDB finds one type for the arguments of. */
    private static final Set<SqlFn> OF_ONE_TYPE = Set.of(SqlFn.COALESCE, SqlFn.GREATEST, SqlFn.LEAST, SqlFn.LIST_CONCAT,
            SqlFn.LIST_APPEND, SqlFn.LIST_POSITION);

    @Override
    protected SqlExpr expr(SqlExpr e) {
        return switch (e) {
            case SqlExpr.Case c -> {
                List<SqlExpr> values = new ArrayList<>(c.whens().stream().map(SqlExpr.Case.When::then).toList());
                if (c.otherwise() != null) {
                    values.add(c.otherwise());
                }
                List<SqlExpr> kept = kept(values);
                yield kept == values ? c : new SqlExpr.Case(IntStream.range(0, c.whens().size()).mapToObj(i ->
                        new SqlExpr.Case.When(c.whens().get(i).condition(), kept.get(i))).toList(),
                        c.otherwise() == null ? null : kept.getLast(), c.reason());
            }
            case SqlExpr.Call c when OF_ONE_TYPE.contains(c.fn()) -> ofOneType(c);
            case SqlExpr.ArrayLit a -> ofOneType(a);
            case SqlExpr.Membership m -> ofOneType(m);
            case SqlExpr.InSubquery i -> amongRows(i, i.subquery());
            case SqlExpr.Quantified q -> amongRows(q, q.subquery());
            default -> e;
        };
    }

    /** {@code e}, for whose parts DuckDB finds one type. */
    private static SqlExpr ofOneType(SqlExpr e) {
        List<SqlExpr> parts = e.children();
        List<SqlExpr> kept = kept(parts);
        return kept == parts ? e : e.withChildren(kept);
    }

    /** Values that DuckDB finds one type for, and lists of them. */
    private static List<SqlExpr> kept(List<SqlExpr> values) {
        int places = values.stream().mapToInt(DecimalPlacesKept::places).max().orElse(0);
        return mapList(values, v -> with(places, v));
    }

    /** {@code e}, whose one child is looked for among {@code rows}, or compared with them. */
    private static SqlExpr amongRows(SqlExpr e, SqlQuery rows) {
        SqlExpr value = e.children().get(0);
        SqlExpr kept = rows instanceof SqlSelect s && s.projections().size() == 1
                ? with(places(s.projections().get(0).expr()), value) : value;
        return kept == value ? e : e.withChildren(List.of(kept));
    }

    @Override
    protected SqlQuery among(SqlExpr value, SqlQuery rows) {
        if (!(rows instanceof SqlSelect s) || s.projections().size() != 1) {
            return rows;
        }
        SqlSelect.Projection its = s.projections().get(0);
        SqlExpr kept = with(places(value), its.expr());
        return kept == its.expr() ? s : s.withColumnsAs(List.of(new SqlSelect.Projection(kept, its.alias(), its.out())));
    }

    @Override
    protected SqlQuery union(SqlUnion u) {
        List<List<OutputCol>> each = new ArrayList<>();
        columns(u, each);
        int width = each.get(0).size();
        if (each.stream().anyMatch(columns -> columns.size() != width)) {
            return u;   // DuckDB's own refusal
        }
        int[] places = IntStream.range(0, width).map(i -> each.stream().mapToInt(columns -> places(columns.get(i).type())).max()
                .orElse(0)).toArray();
        List<SqlQuery> branches = mapList(u.branches(), b -> with(places, b));
        return branches == u.branches() ? u : new SqlUnion(branches, u.all(), u.outputs());
    }

    /** The columns of each select that {@code q} puts together. */
    private static void columns(SqlQuery q, List<List<OutputCol>> into) {
        switch (q) {
            case SqlSelect s -> into.add(s.outputs());
            case SqlUnion u -> u.branches().forEach(b -> columns(b, into));
            case SqlWith w -> columns(w.body(), into);
        }
    }

    /** {@code q}, each of its columns beside others of so many {@code places}. */
    private static SqlQuery with(int[] places, SqlQuery q) {
        return switch (q) {
            case SqlSelect s -> {
                List<OutputCol> its = s.outputs();
                if (IntStream.range(0, its.size()).noneMatch(i -> cut(places[i], its.get(i).type()))) {
                    yield s;
                }
                SqlSelect spelled = s.withProjections(Stars.spelled(s));
                yield spelled.withColumnsAs(IntStream.range(0, its.size()).mapToObj(i -> new SqlSelect.Projection(
                        with(places[i], spelled.projections().get(i).expr()), its.get(i).name(), its.get(i))).toList());
            }
            case SqlUnion u -> {
                List<SqlQuery> branches = mapList(u.branches(), b -> with(places, b));
                yield branches == u.branches() ? u : new SqlUnion(branches, u.all(), u.outputs());
            }
            case SqlWith w -> {
                SqlQuery body = with(places, w.body());
                yield body == w.body() ? w : w.with(w.ctes(), body);
            }
        };
    }

    /** {@code e}, a decimal or a list of them, beside others of so many {@code places}. */
    private static SqlExpr with(int places, SqlExpr e) {
        return e.type() instanceof TypeFact.Typed t && cut(places, t.type())
                ? new SqlExpr.Cast(e, with(places, t.type()), SqlExpr.Reason.DIALECT) : e;
    }

    private static SqlType with(int places, SqlType type) {
        return type instanceof SqlType.Array a ? new SqlType.Array(with(places, a.element()))
                : new SqlType.Decimal(DIGITS, places);
    }

    /** Whether a value of {@code type} has too many whole digits to leave others beside it their {@code places}. */
    private static boolean cut(int places, SqlType type) {
        return type instanceof SqlType.Array a ? cut(places, a.element())
                : type instanceof SqlType.Decimal d && d.precision() - d.scale() + places > DIGITS;
    }

    private static int places(SqlType type) {
        return type instanceof SqlType.Array a ? places(a.element()) : type instanceof SqlType.Decimal d ? d.scale() : 0;
    }

    private static int places(SqlExpr e) {
        return e.type() instanceof TypeFact.Typed t ? places(t.type()) : isHanded(e) ? UNSAID : 0;
    }

    /** Whether {@code e} is a number that the run hands over, or is worked out from one. */
    private static boolean isHanded(SqlExpr e) {
        return e instanceof SqlExpr.PlanParam p ? p.declared() == DeclaredKind.DECIMAL || p.declared() == DeclaredKind.NUMBER
                || p.declared() == DeclaredKind.FLOAT : e.children().stream().anyMatch(DecimalPlacesKept::isHanded);
    }
}
