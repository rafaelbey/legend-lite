// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testplan;

import com.legend.base.Nullable;
import com.legend.compiler.spec.OrderView;
import com.legend.compiler.spec.UnorderedArrays;
import com.legend.compiler.spec.typed.TypedSpec;
import com.legend.error.NotImplementedException;
import com.legend.sql.Json;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlType;
import com.legend.sql.SqlWith;
import com.legend.testexecutionplan.JsonOrder;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The verdict plan's JSON arrays that have no order of their own ({@link JsonOrder}), each in the order of its
 * elements' texts: the golden's at planning, the document's in the statement that builds it. The database compares two
 * documents as texts, and two such arrays then have one text only where they hold the same elements the same times,
 * whatever order the rows came in. A statement built in a shape this does not know is refused by name.
 */
final class JsonArrayOrder {

    private JsonArrayOrder() {
    }

    /** The order of a document's root, {@code order} what the program gives its rows. */
    static JsonOrder root(OrderView order) {
        return JsonOrder.of(order == OrderView.INCIDENTAL, List.of());
    }

    /** {@code root}, with the arrays below it of the document that {@code side}, a planned side's root, answers. */
    static JsonOrder below(JsonOrder root, @Nullable TypedSpec side) {
        return side == null ? root : JsonOrder.of(root.free(), UnorderedArrays.of(side));
    }

    /** {@code document}, the statement planned of {@code side}, as a verdict compares it: each object's keys sorted,
     *  each array below its root that has no order of its own in its elements' texts'. */
    static SqlQuery canonical(SqlQuery document, TypedSpec side) {
        return fixed(JsonKeyOrder.sort(document), below(JsonOrder.WRITTEN, side));
    }

    /** {@code golden}, a document read, with each array of {@code at} below its root in that order. */
    static @Nullable Object fixed(@Nullable Object golden, JsonOrder at) {
        if (at.written()) {
            return golden;
        }
        if (golden instanceof Map<?, ?> object) {
            Map<String, Object> out = new LinkedHashMap<>();
            object.forEach((k, v) -> out.put((String) k, fixed(v, at.at((String) k))));
            return out;
        }
        if (golden instanceof List<?> array) {
            List<Object> out = new ArrayList<>();
            array.forEach(e -> out.add(fixed(e, at.elements())));
            if (at.free()) {
                // UTF-8 bytes compare as code points do, the database's binary order
                out.sort(Comparator.comparing(e -> text(e).getBytes(StandardCharsets.UTF_8), Arrays::compareUnsigned));
            }
            return out;
        }
        return golden;
    }

    /** {@code document}, the statement that builds one, with each array of {@code at} in that order. */
    private static SqlQuery fixed(SqlQuery document, JsonOrder at) {
        if (at.written()) {
            return document;
        }
        return switch (document) {
            case SqlWith w -> w.with(w.ctes(), fixed(w.body(), at));
            case SqlSelect s when s.projections().size() == 1 -> {
                SqlSelect.Projection p = s.projections().get(0);
                yield s.withProjections(List.of(new SqlSelect.Projection(fixed(p.expr(), at), p.alias(), p.out())));
            }
            default -> throw unknown(document);
        };
    }

    private static SqlExpr fixed(SqlExpr e, JsonOrder at) {
        if (at.written()) {
            return e;
        }
        return switch (e) {
            case SqlExpr.JsonArrayAgg a -> {
                SqlExpr element = fixed(a.value(), at.elements());
                yield new SqlExpr.JsonArrayAgg(element, at.free()
                        ? List.of(SqlSelect.SortKey.asc(text(element))) : a.orderKeys());
            }
            case SqlExpr.JsonObject o -> {
                List<SqlExpr> kv = new ArrayList<>(o.kv());
                for (int i = 0; i + 1 < kv.size(); i += 2) {
                    if (!(kv.get(i) instanceof SqlExpr.StringLit key)) {
                        throw unknown(kv.get(i));
                    }
                    kv.set(i + 1, fixed(kv.get(i + 1), at.at(key.value())));
                }
                yield new SqlExpr.JsonObject(kv);
            }
            case SqlExpr.ScalarSubquery q -> new SqlExpr.ScalarSubquery(fixed(q.subquery(), at));
            // one object by its subtype
            case SqlExpr.Case c -> new SqlExpr.Case(c.whens().stream()
                    .map(w -> new SqlExpr.Case.When(w.condition(), fixed(w.then(), at))).toList(),
                    c.otherwise() == null ? null : fixed(c.otherwise(), at), c.reason());
            case SqlExpr.Cast c -> new SqlExpr.Cast(fixed(c.value(), at), c.target(), c.reason());
            // an object merged of its parts, and an embedded child as its array of one
            case SqlExpr.Call c when c.fn() == SqlFn.JSON_MERGE_PATCH || c.fn() == SqlFn.TO_VARIANT ->
                    e.mapChildren(x -> fixed(x, at));
            case SqlExpr.ArrayLit one -> e.mapChildren(x -> fixed(x, at.elements()));
            case SqlExpr.StringLit t -> t;
            case SqlExpr.NullLit none -> none;
            default -> throw unknown(e);
        };
    }

    /** An element's text, in an array of its own: there every database quotes a text. */
    private static String text(@Nullable Object element) {
        return "[" + Json.canonical(element) + "]";
    }

    private static SqlExpr text(SqlExpr element) {
        return SqlExpr.Call.of(SqlFn.BINARY_COLLATE, new SqlExpr.Cast(new SqlExpr.JsonArray(List.of(element)),
                SqlType.Scalar.VARCHAR, SqlExpr.Reason.JUDGE));
    }

    private static NotImplementedException unknown(Object shape) {
        return new NotImplementedException("the database judge compares an array the program does not order in any"
                + " order, and cannot sort one inside a " + shape.getClass().getSimpleName());
    }
}
