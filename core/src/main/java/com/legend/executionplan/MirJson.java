// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0
package com.legend.executionplan;

import com.legend.json.Json;
import com.legend.sql.DateFmt;
import com.legend.sql.DatePart;
import com.legend.sql.JsonKind;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import com.legend.sql.TypeFact;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * THE TYPED SQL TREE AS JSON (docs/PLAN_PATH_PROGRAM_2026_10_17.md §3, step 1b): the MIR -- every {@link SqlQuery},
 * {@link SqlSource}, {@link SqlExpr}, {@link SqlAgg}, {@link SqlType}, {@link TypeFact}, {@link DateFmt} and the
 * declared column types a stored read carries -- written as JSON and read back, so a plan read from its JSON is as
 * typed as the one the planner made. The statements a dialect renders beside its queries, {@link SqlDdl} and
 * {@link SqlDml}, travel the same way ({@link #ddl}, {@link #dml}): the Rust port's back seam hands a dialect every
 * statement it renders as this JSON (docs/rust-port/ROADMAP.md, "The seams"). Every variant is its own {@code _type}, an enum constant the writer spells and
 * the reader switches over exhaustively; the writer's switches run over the sealed interfaces, so a new MIR variant
 * fails to compile here until it has its tag. Numbers travel losslessly: a long as a JSON integer, a double and a
 * BigDecimal as their own text. An unknown tag is refused by name.
 *
 * <p>THE DIALECT SEAM'S FORM (a port extension beside the DDL/DML codec, 2026-11-30, the merge of main at
 * {@code 8d6bc27c5}, stage B's tagged helper): a {@link SqlExpr.Tagged} or {@link SqlExpr.TaggedList} -- a mixed
 * selection or list that reaches a dialect, where main's renderers refuse it by name ({@code AnsiSqlRenderer.tagged},
 * MongoDb's arms) or carry it through a pass ({@code SharedRelationsInPlace}, {@code FoldToListReduce}) -- crosses the
 * Rust port's back seam as its own tag ({@link SeamTag}: {@code tagged}, {@code taggedList}) with every component, so the
 * Rust dialect answers it at the point main's Java does. It is written and read ONLY through the seam's entries
 * ({@link #seamQuery}, {@link #seamSource}, {@link #seamDml}, {@link #readSeamQuery}, {@link #readSeamSource},
 * {@link #readSeamExpr}: {@code com.legend.ffi.RustDialect}'s); every other entry is main's: a plan's writer refuses a
 * tagged node with main's words, and its reader refuses the seam's tags as unknown, so a plan never holds one.
 */
public final class MirJson {
    private MirJson() {
    }

    enum QueryTag { select, union, with }

    enum SourceTag { table, subselect, cte, join, pivot, values, dual, sourceUrl, rawSql, catalog, gridReport, listElements }

    enum ExprTag {
        rowOrder, storedRead, reduceCollection, membership, column, starExcept, star, stringLit, intLit, floatLit,
        decimalLit, boolLit, nullLit, dateLit, group, planParam, formatLit, datePartLit, jsonKindLit, typeNameLit,
        timestampLit, timeLit, orderedListAgg, arrayLit, structLit, structGet, call, caseExpr, exists, inSubquery,
        checkedDefects, checkedChildValue, quantified, scalarSubquery, checkedOne, compactList,
        jsonObject, jsonArray, jsonArrayAgg, windowCall, lambda, cast, foldCall, reducer, keyCell,
        raiseText
    }

    // the dialect seam's own tags (the port's, 2026-11-30: the class doc), never an ExprTag: a plan never holds one
    enum SeamTag { tagged, taggedList }

    enum AggTag { reducer, rankingFn, valueFn }

    enum TypeTag { scalar, decimal, array, map, struct, tagged }

    enum FactTag { typed, bottom, raises, unknown }

    enum BoundTag { unboundedPreceding, preceding, currentRow, following, unboundedFollowing, intervalPreceding,
        intervalFollowing, computedPreceding, computedFollowing }

    enum FmtTag { part, text }

    enum ColumnTypeTag { plain, sized, scaled }

    enum DdlTag { createTable, dropTable, createSchema, dropSchema }

    // createTableAs: main's SqlDml.CreateTableAs (2026-11-12, merged into the port 2026-11-23 at 4dfbb5b76)
    enum DmlTag { insertValues, insertFromTable, deleteAll, createTempTableAs, createTableAs, insertSelect, update,
        deleteWhere, merge, loadCsv }

    // ---------------------------------------------------------------- writing

    public static Map<String, Object> query(SqlQuery q) {
        return query(q, false);
    }

    /** {@link #query} on the dialect seam: a tagged node in its seam form (the class doc). */
    public static Map<String, Object> seamQuery(SqlQuery q) {
        return query(q, true);
    }

    private static Map<String, Object> query(SqlQuery q, boolean seam) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (q) {
            case SqlSelect s -> {
                o.put("_type", QueryTag.select.name());
                List<Object> projections = new ArrayList<>();
                for (SqlSelect.Projection p : s.projections()) {
                    projections.add(projection(p, seam));
                }
                o.put("projections", projections);
                o.put("distinct", s.distinct());
                o.put("from", source(s.from(), seam));
                o.put("where", s.where() == null ? null : expr(s.where(), seam));
                o.put("groupBy", exprs(s.groupBy(), seam));
                // a HAVING, QUALIFY or OFFSET a select does not have is not written (the waste review of 2026-11-16: the
                // clauses almost no select has were a null each in every select of a plan's tree); read back as none
                if (s.having() != null) {
                    o.put("having", expr(s.having(), seam));
                }
                if (s.qualify() != null) {
                    o.put("qualify", expr(s.qualify(), seam));
                }
                o.put("orderBy", sortKeys(s.orderBy(), seam));
                o.put("limit", s.limit());
                if (s.offset() != null) {
                    o.put("offset", s.offset());
                }
                o.put("outputs", outputCols(s.outputs()));
            }
            case SqlUnion u -> {
                o.put("_type", QueryTag.union.name());
                List<Object> branches = new ArrayList<>();
                for (SqlQuery b : u.branches()) {
                    branches.add(query(b, seam));
                }
                o.put("branches", branches);
                o.put("all", u.all());
                o.put("outputs", outputCols(u.outputs()));
            }
            case SqlWith w -> {
                o.put("_type", QueryTag.with.name());
                List<Object> ctes = new ArrayList<>();
                for (SqlWith.Cte c : w.ctes()) {
                    Map<String, Object> co = new LinkedHashMap<>();
                    co.put("name", c.name());
                    co.put("query", query(c.query(), seam));
                    co.put("materialized", c.materialized());
                    ctes.add(co);
                }
                o.put("ctes", ctes);
                o.put("body", query(w.body(), seam));
                o.put("recursive", w.recursive());
            }
        }
        return o;
    }

    private static Map<String, Object> projection(SqlSelect.Projection p, boolean seam) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("expr", expr(p.expr(), seam));
        o.put("alias", p.alias());
        o.put("out", p.out() == null ? null : outputCol(p.out()));
        return o;
    }

    private static List<Object> sortKeys(List<SqlSelect.SortKey> keys, boolean seam) {
        List<Object> out = new ArrayList<>();
        for (SqlSelect.SortKey k : keys) {
            Map<String, Object> o = new LinkedHashMap<>();
            o.put("expr", expr(k.expr(), seam));
            o.put("ascending", k.ascending());
            o.put("nullOrder", k.nullOrder() == null ? null : k.nullOrder().name());
            o.put("outputName", k.outputName());
            out.add(o);
        }
        return out;
    }

    private static List<Object> outputCols(List<OutputCol> cols) {
        List<Object> out = new ArrayList<>();
        for (OutputCol c : cols) {
            out.add(outputCol(c));
        }
        return out;
    }

    private static Map<String, Object> outputCol(OutputCol c) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("name", c.name());
        o.put("type", type(c.type()));
        o.put("nullable", c.nullable());
        o.put("origin", c.origin() == null ? null : c.origin().name());
        return o;
    }

    public static Map<String, Object> source(SqlSource src) {
        return source(src, false);
    }

    /** {@link #source} on the dialect seam: a tagged node in its seam form (the class doc). */
    public static Map<String, Object> seamSource(SqlSource src) {
        return source(src, true);
    }

    private static Map<String, Object> source(SqlSource src, boolean seam) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (src) {
            case SqlSource.Table t -> {
                o.put("_type", SourceTag.table.name());
                o.put("name", t.name());
                o.put("alias", t.alias());
                o.put("outputs", outputCols(t.outputs()));
                o.put("call", t.call());
                Map<String, Object> stored = new LinkedHashMap<>();
                for (Map.Entry<String, SqlDdl.ColumnType> e : t.storedTypes().entrySet()) {
                    stored.put(e.getKey(), columnType(e.getValue()));
                }
                o.put("storedTypes", stored);
                o.put("quoting", quoting(t.quoting()));
            }
            case SqlSource.Subselect s -> {
                o.put("_type", SourceTag.subselect.name());
                o.put("inner", query(s.inner(), seam));
                o.put("alias", s.alias());
                o.put("frameName", s.frameName());
            }
            case SqlSource.Cte c -> {
                o.put("_type", SourceTag.cte.name());
                o.put("name", c.name());
                o.put("alias", c.alias());
                o.put("outputs", outputCols(c.outputs()));
            }
            case SqlSource.Join j -> {
                o.put("_type", SourceTag.join.name());
                o.put("left", source(j.left(), seam));
                o.put("right", source(j.right(), seam));
                o.put("kind", j.kind().name());
                o.put("on", j.on() == null ? null : expr(j.on(), seam));
                o.put("outputs", outputCols(j.outputs()));
            }
            case SqlSource.Pivot p -> {
                o.put("_type", SourceTag.pivot.name());
                o.put("source", source(p.source(), seam));
                o.put("on", exprs(p.on(), seam));
                o.put("in", exprs(p.in(), seam));
                o.put("named", exprs(p.named(), seam));
                List<Object> usings = new ArrayList<>();
                for (SqlSource.Pivot.Using u : p.usings()) {
                    Map<String, Object> uo = new LinkedHashMap<>();
                    uo.put("agg", agg(u.agg(), seam));
                    uo.put("alias", u.alias());
                    uo.put("type", u.type() == null ? null : type(u.type()));
                    usings.add(uo);
                }
                o.put("usings", usings);
                o.put("alias", p.alias());
                o.put("outputs", outputCols(p.outputs()));
            }
            case SqlSource.Values v -> {
                o.put("_type", SourceTag.values.name());
                List<Object> rows = new ArrayList<>();
                for (List<SqlExpr> row : v.rows()) {
                    rows.add(exprs(row, seam));
                }
                o.put("rows", rows);
                o.put("columns", new ArrayList<Object>(v.columns()));
                o.put("alias", v.alias());
                o.put("outputs", outputCols(v.outputs()));
                SqlSource.SourceUrl named = v.payload();
                if (named != null) {
                    o.put("payload", source(named, seam));
                }
            }
            case SqlSource.ListElements le -> {
                o.put("_type", SourceTag.listElements.name());
                o.put("list", expr(le.list(), seam));
                o.put("alias", le.alias());
                o.put("element", outputCol(le.element()));
                o.put("ordinal", outputCol(le.ordinal()));
            }
            case SqlSource.Dual d -> o.put("_type", SourceTag.dual.name());
            case SqlSource.SourceUrl u -> {
                o.put("_type", SourceTag.sourceUrl.name());
                o.put("url", u.url());
                o.put("alias", u.alias());
                o.put("outputs", outputCols(u.outputs()));
                o.put("form", u.form().name());
            }
            case SqlSource.RawSql r -> {
                o.put("_type", SourceTag.rawSql.name());
                o.put("sql", r.sql());
                o.put("alias", r.alias());
                o.put("outputs", outputCols(r.outputs()));
                o.put("writtenFor", r.writtenFor());
            }
            case SqlSource.GridReport g -> {
                o.put("_type", SourceTag.gridReport.name());
                o.put("grid", query(g.grid(), seam));
                o.put("part", g.part().name());
                o.put("alias", g.alias());
                o.put("outputs", outputCols(g.outputs()));
            }
            case SqlSource.Catalog c -> {
                o.put("_type", SourceTag.catalog.name());
                o.put("grid", c.grid().name());
                o.put("schemaPattern", c.schemaPattern());
                o.put("tablePattern", c.tablePattern());
                o.put("columnPattern", c.columnPattern());
                o.put("alias", c.alias());
                o.put("outputs", outputCols(c.outputs()));
            }
        }
        return o;
    }

    private static Map<String, Object> quoting(NameQuoting q) {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("schema", q.schema());
        o.put("table", q.table());
        return o;
    }

    private static List<Object> exprs(List<SqlExpr> es, boolean seam) {
        List<Object> out = new ArrayList<>();
        for (SqlExpr e : es) {
            out.add(expr(e, seam));
        }
        return out;
    }

    public static Map<String, Object> expr(SqlExpr e) {
        return expr(e, false);
    }

    private static Map<String, Object> expr(SqlExpr e, boolean seam) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (e) {
            case SqlExpr.RowOrder r -> {
                tag(o, ExprTag.rowOrder, r.type());
                o.put("table", r.table());
            }
            case SqlExpr.StoredRead r -> {
                tag(o, ExprTag.storedRead, r.type());
                o.put("column", expr(r.column(), seam));
                o.put("stored", columnType(r.stored()));
            }
            case SqlExpr.ReduceCollection r -> {
                tag(o, ExprTag.reduceCollection, r.type());
                o.put("reducer", r.reducer().name());
                o.put("collection", expr(r.collection(), seam));
                o.put("extras", exprs(r.extras(), seam));
            }
            case SqlExpr.Membership m -> {
                tag(o, ExprTag.membership, m.type());
                o.put("needle", expr(m.needle(), seam));
                o.put("collection", expr(m.collection(), seam));
                if (m.rows() != null) {
                    o.put("rows", expr(m.rows(), seam));
                }
            }
            case SqlExpr.Column c -> {
                tag(o, ExprTag.column, c.type());
                o.put("table", c.table());
                o.put("name", c.name());
                o.put("origin", c.origin() == null ? null : c.origin().name());
            }
            case SqlExpr.StarExcept s -> {
                tag(o, ExprTag.starExcept, s.type());
                o.put("table", s.table());
                o.put("except", new ArrayList<Object>(s.except()));
            }
            case SqlExpr.Star s -> {
                tag(o, ExprTag.star, s.type());
                o.put("table", s.table());
            }
            case SqlExpr.StringLit l -> {
                tag(o, ExprTag.stringLit, l.type());
                o.put("value", l.value());
            }
            case SqlExpr.IntLit l -> {
                tag(o, ExprTag.intLit, l.type());
                o.put("value", l.value());
            }
            case SqlExpr.FloatLit l -> {
                tag(o, ExprTag.floatLit, l.type());
                o.put("value", Double.toString(l.value()));
            }
            case SqlExpr.DecimalLit l -> {
                tag(o, ExprTag.decimalLit, l.type());
                o.put("value", l.value().toString());
            }
            case SqlExpr.BoolLit l -> {
                tag(o, ExprTag.boolLit, l.type());
                o.put("value", l.value());
            }
            case SqlExpr.NullLit l -> tag(o, ExprTag.nullLit, l.type());
            case SqlExpr.DateLit l -> {
                tag(o, ExprTag.dateLit, l.type());
                o.put("iso", l.iso());
            }
            case SqlExpr.Group g -> {
                tag(o, ExprTag.group, g.type());
                o.put("inner", expr(g.inner(), seam));
            }
            case SqlExpr.PlanParam p -> planParam(o, p);
            case SqlExpr.KeyCell k -> {
                tag(o, ExprTag.keyCell, k.type());
                o.put("cell", k.cell());
            }
            case SqlExpr.FormatLit f -> formatLit(o, f);
            case SqlExpr.DatePartLit d -> {
                tag(o, ExprTag.datePartLit, d.type());
                o.put("part", d.part().name());
            }
            case SqlExpr.JsonKindLit j -> {
                tag(o, ExprTag.jsonKindLit, j.type());
                o.put("kind", j.kind().name());
            }
            case SqlExpr.TypeNameLit t -> {
                tag(o, ExprTag.typeNameLit, t.type());
                o.put("scalar", t.scalar().name());
            }
            case SqlExpr.TimestampLit l -> {
                tag(o, ExprTag.timestampLit, l.type());
                o.put("iso", l.iso());
            }
            case SqlExpr.TimeLit l -> {
                tag(o, ExprTag.timeLit, l.type());
                o.put("iso", l.iso());
            }
            case SqlExpr.OrderedListAgg a -> {
                tag(o, ExprTag.orderedListAgg, a.type());
                o.put("value", expr(a.value(), seam));
                o.put("orderBy", expr(a.orderBy(), seam));
            }
            case SqlExpr.RaiseText r -> {
                tag(o, ExprTag.raiseText, r.type());
                o.put("kind", r.kind().name());
                o.put("operands", exprs(r.operands(), seam));
            }
            case SqlExpr.ArrayLit a -> {
                tag(o, ExprTag.arrayLit, a.type());
                o.put("elements", exprs(a.elements(), seam));
            }
            case SqlExpr.StructLit s -> structLit(o, s, seam);
            case SqlExpr.StructGet g -> {
                tag(o, ExprTag.structGet, g.type());
                o.put("source", expr(g.source(), seam));
                o.put("field", g.field());
            }
            case SqlExpr.Call c -> {
                tag(o, ExprTag.call, c.type());
                o.put("fn", c.fn().name());
                o.put("args", exprs(c.args(), seam));
            }
            case SqlExpr.Case c -> caseExpr(o, c, seam);
            case SqlExpr.Exists x -> {
                tag(o, ExprTag.exists, x.type());
                o.put("subquery", query(x.subquery(), seam));
            }
            case SqlExpr.InSubquery i -> {
                tag(o, ExprTag.inSubquery, i.type());
                o.put("value", expr(i.value(), seam));
                o.put("subquery", query(i.subquery(), seam));
            }
            case SqlExpr.CheckedDefects d -> checkedDefects(o, d, seam);
            case SqlExpr.CheckedChildValue v -> {
                tag(o, ExprTag.checkedChildValue, v.type());
                o.put("envelope", expr(v.envelope(), seam));
                o.put("toMany", v.toMany());
            }
            case SqlExpr.Quantified q -> {
                tag(o, ExprTag.quantified, q.type());
                o.put("value", expr(q.value(), seam));
                o.put("comparison", q.comparison().name());
                o.put("quantifier", q.quantifier().name());
                o.put("subquery", query(q.subquery(), seam));
            }
            case SqlExpr.ScalarSubquery s -> {
                tag(o, ExprTag.scalarSubquery, s.type());
                o.put("subquery", query(s.subquery(), seam));
            }
            case SqlExpr.CheckedOne c -> {
                tag(o, ExprTag.checkedOne, c.type());
                o.put("list", expr(c.list(), seam));
                o.put("scalarCarrier", c.scalarCarrier());
                o.put("atLeastOnly", c.atLeastOnly());
                if (c.statedSize() != null) {
                    o.put("statedSize", c.statedSize());
                }
            }
            case SqlExpr.CompactList c -> {
                tag(o, ExprTag.compactList, c.type());
                o.put("list", expr(c.list(), seam));
            }
            case SqlExpr.Tagged t when !seam -> throw new IllegalStateException("a tagged value (SqlExpr.Tagged) is"
                    + " resolved at its query's root before a plan is written: its tag and slots are the plan's columns");
            case SqlExpr.TaggedList tl when !seam -> throw new IllegalStateException("a tagged list (SqlExpr.TaggedList)"
                    + " is resolved at its query's root before a plan is written: its rows' tag and slots are the plan's"
                    + " columns");
            // the dialect seam's form (the port's, 2026-11-30: the class doc): every component, as a dialect reads it
            case SqlExpr.Tagged t -> tagged(o, t);
            case SqlExpr.TaggedList tl -> taggedList(o, tl);
            case SqlExpr.JsonObject j -> {
                tag(o, ExprTag.jsonObject, j.type());
                o.put("kv", exprs(j.kv(), seam));
            }
            case SqlExpr.JsonArray j -> {
                tag(o, ExprTag.jsonArray, j.type());
                o.put("elements", exprs(j.elements(), seam));
            }
            case SqlExpr.JsonArrayAgg j -> jsonArrayAgg(o, j, seam);
            case SqlExpr.WindowCall w -> windowCall(o, w, seam);
            case SqlExpr.Lambda l -> {
                tag(o, ExprTag.lambda, l.type());
                o.put("params", new ArrayList<Object>(l.params()));
                o.put("body", expr(l.body(), seam));
            }
            case SqlExpr.Cast c -> {
                tag(o, ExprTag.cast, c.type());
                o.put("value", expr(c.value(), seam));
                o.put("target", type(c.target()));
                o.put("reason", c.reason().code());
            }
            case SqlExpr.FoldCall f -> {
                tag(o, ExprTag.foldCall, f.type());
                o.put("source", expr(f.source(), seam));
                o.put("lambda", expr(f.lambda(), seam));
                o.put("init", expr(f.init(), seam));
                o.put("accIsList", f.accIsList());
                o.put("homogeneous", f.homogeneous());
            }
            case SqlAgg.Reducer r -> {
                tag(o, ExprTag.reducer, r.type());
                reducerFields(o, r, seam);
            }
        }
        return o;
    }

    private static void planParam(Map<String, Object> o, SqlExpr.PlanParam p) {
        tag(o, ExprTag.planParam, p.type());
        o.put("name", p.name());
        // the key "kind" carries the parameter's value type (L-B.PlanParam, 2026-11-18: the wire word kept, no version bump)
        o.put("kind", p.valueType().name());
        o.put("optional", p.optional());
        o.put("declared", p.declared() == null ? null : p.declared().name());
    }

    private static void formatLit(Map<String, Object> o, SqlExpr.FormatLit f) {
        tag(o, ExprTag.formatLit, f.type());
        List<Object> parts = new ArrayList<>();
        for (DateFmt part : f.parts()) {
            parts.add(fmt(part));
        }
        o.put("parts", parts);
    }

    private static void structLit(Map<String, Object> o, SqlExpr.StructLit s, boolean seam) {
        tag(o, ExprTag.structLit, s.type());
        List<Object> fields = new ArrayList<>();
        for (SqlExpr.StructLit.Field f : s.fields()) {
            Map<String, Object> fo = new LinkedHashMap<>();
            fo.put("name", f.name());
            fo.put("value", expr(f.value(), seam));
            fo.put("declared", f.declared() == null ? null : type(f.declared()));
            fields.add(fo);
        }
        o.put("fields", fields);
    }

    private static void caseExpr(Map<String, Object> o, SqlExpr.Case c, boolean seam) {
        tag(o, ExprTag.caseExpr, c.type());
        List<Object> whens = new ArrayList<>();
        for (SqlExpr.Case.When w : c.whens()) {
            Map<String, Object> wo = new LinkedHashMap<>();
            wo.put("condition", expr(w.condition(), seam));
            wo.put("then", expr(w.then(), seam));
            whens.add(wo);
        }
        o.put("whens", whens);
        o.put("otherwise", c.otherwise() == null ? null : expr(c.otherwise(), seam));
        o.put("reason", c.reason().code());
    }

    private static void checkedDefects(Map<String, Object> o, SqlExpr.CheckedDefects d, boolean seam) {
        tag(o, ExprTag.checkedDefects, d.type());
        o.put("own", expr(d.own(), seam));
        List<Object> hoists = new ArrayList<>();
        for (SqlExpr.CheckedDefects.Hoist h : d.hoists()) {
            Map<String, Object> ho = new LinkedHashMap<>();
            ho.put("path", new ArrayList<Object>(h.path()));
            ho.put("envelope", expr(h.envelope(), seam));
            ho.put("toMany", h.toMany());
            hoists.add(ho);
        }
        o.put("hoists", hoists);
    }

    private static void jsonArrayAgg(Map<String, Object> o, SqlExpr.JsonArrayAgg j, boolean seam) {
        tag(o, ExprTag.jsonArrayAgg, j.type());
        o.put("value", expr(j.value(), seam));
        List<Object> keys = new ArrayList<>();
        for (SqlExpr.JsonArrayAgg.Key k : j.orderKeys()) {
            Map<String, Object> ko = new LinkedHashMap<>();
            ko.put("expr", expr(k.expr(), seam));
            ko.put("desc", k.desc());
            keys.add(ko);
        }
        o.put("orderKeys", keys);
    }

    private static void windowCall(Map<String, Object> o, SqlExpr.WindowCall w, boolean seam) {
        tag(o, ExprTag.windowCall, w.type());
        o.put("fn", agg(w.fn(), seam));
        o.put("partitionBy", exprs(w.partitionBy(), seam));
        o.put("orderBy", sortKeys(w.orderBy(), seam));
        if (w.frame() == null) {
            o.put("frame", null);
        } else {
            Map<String, Object> fo = new LinkedHashMap<>();
            fo.put("kind", w.frame().kind().name());
            fo.put("from", bound(w.frame().from(), seam));
            fo.put("to", bound(w.frame().to(), seam));
            if (w.frame().checked()) {
                fo.put("checked", true);   // a renderer's (FrameGuard): never a lowered plan's, kept if met
            }
            o.put("frame", fo);
        }
    }

    /** A tagged value in the dialect seam's form (the class doc): its tag, its comparable and each candidate's kind,
     *  slot and value, in their order. */
    private static void tagged(Map<String, Object> o, SqlExpr.Tagged t) {
        o.put("_type", SeamTag.tagged.name());
        o.put("type", fact(t.type()));
        o.put("tag", expr(t.tag(), true));
        o.put("comparable", expr(t.comparable(), true));
        List<Object> candidates = new ArrayList<>();
        for (SqlExpr.Tagged.Candidate c : t.candidates()) {
            Map<String, Object> co = new LinkedHashMap<>();
            co.put("kind", c.kind());
            co.put("slot", type(c.slot()));
            co.put("value", expr(c.value(), true));
            candidates.add(co);
        }
        o.put("candidates", candidates);
    }

    /** A tagged list in the dialect seam's form (the class doc): its positions, tags and comparable, each channel's
     *  kind, slot and values in their order, its rows (null where it has none) and its order. */
    private static void taggedList(Map<String, Object> o, SqlExpr.TaggedList tl) {
        o.put("_type", SeamTag.taggedList.name());
        o.put("type", fact(tl.type()));
        o.put("positions", expr(tl.positions(), true));
        o.put("tags", expr(tl.tags(), true));
        o.put("comparable", expr(tl.comparable(), true));
        List<Object> channels = new ArrayList<>();
        for (SqlExpr.TaggedList.Channel ch : tl.channels()) {
            Map<String, Object> co = new LinkedHashMap<>();
            co.put("kind", ch.kind());
            co.put("slot", type(ch.slot()));
            co.put("values", expr(ch.values(), true));
            channels.add(co);
        }
        o.put("channels", channels);
        o.put("rows", tl.rows() == null ? null : expr(tl.rows(), true));
        o.put("order", tl.order().name());
    }

    private static void tag(Map<String, Object> o, ExprTag t, TypeFact type) {
        o.put("_type", t.name());
        o.put("type", fact(type));
    }

    private static void reducerFields(Map<String, Object> o, SqlAgg.Reducer r, boolean seam) {
        o.put("fn", r.fn().name());
        o.put("args", exprs(r.args(), seam));
        o.put("distinct", r.distinct());
        o.put("orderBy", sortKeys(r.orderBy(), seam));
    }

    public static Map<String, Object> agg(SqlAgg a) {
        return agg(a, false);
    }

    private static Map<String, Object> agg(SqlAgg a, boolean seam) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (a) {
            case SqlAgg.Reducer r -> {
                o.put("_type", AggTag.reducer.name());
                o.put("type", fact(r.type()));
                reducerFields(o, r, seam);
            }
            case SqlAgg.RankingFn r -> {
                o.put("_type", AggTag.rankingFn.name());
                o.put("fn", r.fn().name());
                o.put("args", exprs(r.args(), seam));
            }
            case SqlAgg.ValueFn v -> {
                o.put("_type", AggTag.valueFn.name());
                o.put("fn", v.fn().name());
                o.put("args", exprs(v.args(), seam));
            }
        }
        return o;
    }

    private static Map<String, Object> bound(SqlExpr.WindowCall.Frame.Bound b, boolean seam) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (b) {
            case SqlExpr.WindowCall.Frame.Bound.UnboundedPreceding u -> o.put("_type", BoundTag.unboundedPreceding.name());
            case SqlExpr.WindowCall.Frame.Bound.Preceding p -> {
                o.put("_type", BoundTag.preceding.name());
                number(o, p.n());
            }
            case SqlExpr.WindowCall.Frame.Bound.CurrentRow c -> o.put("_type", BoundTag.currentRow.name());
            case SqlExpr.WindowCall.Frame.Bound.Following f -> {
                o.put("_type", BoundTag.following.name());
                number(o, f.n());
            }
            case SqlExpr.WindowCall.Frame.Bound.UnboundedFollowing u -> o.put("_type", BoundTag.unboundedFollowing.name());
            case SqlExpr.WindowCall.Frame.Bound.IntervalPreceding p -> {
                o.put("_type", BoundTag.intervalPreceding.name());
                o.put("n", p.n());
                o.put("unit", p.unit());
            }
            case SqlExpr.WindowCall.Frame.Bound.IntervalFollowing f -> {
                o.put("_type", BoundTag.intervalFollowing.name());
                o.put("n", f.n());
                o.put("unit", f.unit());
            }
            case SqlExpr.WindowCall.Frame.Bound.ComputedPreceding c -> {
                o.put("_type", BoundTag.computedPreceding.name());
                o.put("offset", expr(c.offset(), seam));
            }
            case SqlExpr.WindowCall.Frame.Bound.ComputedFollowing c -> {
                o.put("_type", BoundTag.computedFollowing.name());
                o.put("offset", expr(c.offset(), seam));
            }
        }
        return o;
    }

    /** A bound's {@link Number}, kept as the Java number it is: its text and its class, so the round trip is exact. */
    private static void number(Map<String, Object> o, Number n) {
        String kind = switch (n) {
            case Long l -> "Long";
            case Integer i -> "Integer";
            case Double d -> "Double";
            case BigDecimal b -> "BigDecimal";
            default -> throw new IllegalArgumentException("a window bound's number of class "
                    + n.getClass().getName() + " has no JSON form");
        };
        o.put("n", n.toString());
        o.put("numberClass", kind);
    }

    private static Number readNumber(Json.Obj o) {
        String n = o.getString("n");
        return switch (o.getString("numberClass")) {
            case "Long" -> Long.valueOf(n);
            case "Integer" -> Integer.valueOf(n);
            case "Double" -> Double.valueOf(n);
            case "BigDecimal" -> new BigDecimal(n);
            default -> throw new IllegalArgumentException("unknown window bound number class '"
                    + o.getString("numberClass") + "'");
        };
    }

    public static Map<String, Object> type(SqlType t) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (t) {
            case SqlType.Scalar s -> {
                o.put("_type", TypeTag.scalar.name());
                o.put("name", s.name());
            }
            case SqlType.Decimal d -> {
                o.put("_type", TypeTag.decimal.name());
                o.put("precision", d.precision());
                o.put("scale", d.scale());
            }
            case SqlType.Array a -> {
                o.put("_type", TypeTag.array.name());
                o.put("element", type(a.element()));
            }
            case SqlType.Map m -> {
                o.put("_type", TypeTag.map.name());
                o.put("key", type(m.key()));
                o.put("value", type(m.value()));
            }
            case SqlType.Struct s -> {
                o.put("_type", TypeTag.struct.name());
                List<Object> fields = new ArrayList<>();
                for (SqlType.Struct.Field f : s.fields()) {
                    Map<String, Object> fo = new LinkedHashMap<>();
                    fo.put("name", f.name());
                    fo.put("type", type(f.type()));
                    fields.add(fo);
                }
                o.put("fields", fields);
            }
            case SqlType.Tagged tg -> {
                o.put("_type", TypeTag.tagged.name());
                List<Object> slots = new ArrayList<>();
                for (SqlType.Tagged.Slot s : tg.slots()) {
                    Map<String, Object> so = new LinkedHashMap<>();
                    so.put("kind", s.kind());
                    so.put("type", type(s.type()));
                    slots.add(so);
                }
                o.put("slots", slots);
            }
        }
        return o;
    }

    public static Map<String, Object> fact(TypeFact f) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (f) {
            case TypeFact.Typed t -> {
                o.put("_type", FactTag.typed.name());
                o.put("sqlType", type(t.type()));
                o.put("nullable", t.nullable());
            }
            case TypeFact.Bottom b -> o.put("_type", FactTag.bottom.name());
            case TypeFact.Raises r -> o.put("_type", FactTag.raises.name());
            case TypeFact.Unknown u -> o.put("_type", FactTag.unknown.name());
        }
        return o;
    }

    private static Map<String, Object> fmt(DateFmt f) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (f) {
            case DateFmt.Part p -> {
                o.put("_type", FmtTag.part.name());
                o.put("part", p.name());
            }
            case DateFmt.Text t -> {
                o.put("_type", FmtTag.text.name());
                o.put("s", t.s());
            }
        }
        return o;
    }

    public static Map<String, Object> columnType(SqlDdl.ColumnType t) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (t) {
            case SqlDdl.ColumnType.Plain p -> {
                o.put("_type", ColumnTypeTag.plain.name());
                o.put("kind", p.kind().name());
            }
            case SqlDdl.ColumnType.Sized s -> {
                o.put("_type", ColumnTypeTag.sized.name());
                o.put("kind", s.kind());
                o.put("size", s.size());
            }
            case SqlDdl.ColumnType.Scaled s -> {
                o.put("_type", ColumnTypeTag.scaled.name());
                o.put("kind", s.kind());
                o.put("precision", s.precision());
                o.put("scale", s.scale());
            }
        }
        return o;
    }

    public static Map<String, Object> ddl(SqlDdl d) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (d) {
            case SqlDdl.CreateTable t -> {
                o.put("_type", DdlTag.createTable.name());
                o.put("schema", t.schema());
                o.put("table", t.table());
                o.put("quoting", quoting(t.quoting()));
                List<Object> columns = new ArrayList<>();
                for (SqlDdl.Column c : t.columns()) {
                    Map<String, Object> col = new LinkedHashMap<>();
                    col.put("name", c.name());
                    col.put("declaredQuoted", c.declaredQuoted());
                    col.put("type", columnType(c.type()));
                    col.put("notNull", c.notNull());
                    col.put("primaryKey", c.primaryKey());
                    columns.add(col);
                }
                o.put("columns", columns);
                o.put("temporary", t.temporary());
            }
            case SqlDdl.DropTable t -> {
                o.put("_type", DdlTag.dropTable.name());
                o.put("schema", t.schema());
                o.put("table", t.table());
                o.put("quoting", quoting(t.quoting()));
                if (t.temporary()) {
                    // main's DropTable.temporary (b820ed841, merged 2026-11-23): written only when set, a frame's
                    // `checked` as main writes it; the three-argument form's false otherwise
                    o.put("temporary", true);
                }
            }
            case SqlDdl.CreateSchema s -> {
                o.put("_type", DdlTag.createSchema.name());
                o.put("schema", s.schema());
                o.put("quoted", s.quoted());
                if (!s.ifNotExists()) {
                    // main's CreateSchema.ifNotExists (94bae0851c, a test's raw SQL read, stage D): written only when
                    // false, so the platform's own creation keeps its id
                    o.put("ifNotExists", false);
                }
            }
            case SqlDdl.DropSchema s -> {
                o.put("_type", DdlTag.dropSchema.name());
                o.put("schema", s.schema());
                o.put("quoted", s.quoted());
            }
        }
        return o;
    }

    public static Map<String, Object> dml(SqlDml d) {
        return dml(d, false);
    }

    /** {@link #dml} on the dialect seam: a tagged node in its seam form (the class doc). */
    public static Map<String, Object> seamDml(SqlDml d) {
        return dml(d, true);
    }

    private static Map<String, Object> dml(SqlDml d, boolean seam) {
        Map<String, Object> o = new LinkedHashMap<>();
        switch (d) {
            case SqlDml.InsertValues iv -> {
                target(o, DmlTag.insertValues, iv.schema(), iv.table(), iv.quoting());
                o.put("columns", iv.columns());
                o.put("quotedColumns", List.copyOf(iv.quotedColumns()));
                List<Object> rows = new ArrayList<>();
                for (List<SqlExpr> row : iv.rows()) {
                    rows.add(exprs(row, seam));
                }
                o.put("rows", rows);
            }
            case SqlDml.InsertFromTable it -> {
                target(o, DmlTag.insertFromTable, it.schema(), it.table(), it.quoting());
                o.put("columns", it.columns());
                o.put("quotedColumns", List.copyOf(it.quotedColumns()));
                o.put("source", it.source());
            }
            case SqlDml.DeleteAll da -> target(o, DmlTag.deleteAll, da.schema(), da.table(), da.quoting());
            case SqlDml.CreateTempTableAs ct -> {
                o.put("_type", DmlTag.createTempTableAs.name());
                o.put("table", ct.table());
                o.put("query", query(ct.query(), seam));
                o.put("columns", ct.columns());
                o.put("staged", ct.staged());
            }
            case SqlDml.CreateTableAs ca -> {
                o.put("_type", DmlTag.createTableAs.name());
                o.put("schema", ca.schema());
                o.put("table", ca.table());
                o.put("query", query(ca.query(), seam));
            }
            case SqlDml.InsertSelect is -> {
                target(o, DmlTag.insertSelect, is.schema(), is.table(), is.quoting());
                o.put("columns", is.columns());
                o.put("quotedColumns", List.copyOf(is.quotedColumns()));
                o.put("query", query(is.query(), seam));
            }
            case SqlDml.Update u -> {
                target(o, DmlTag.update, u.schema(), u.table(), u.quoting());
                o.put("alias", u.alias());
                o.put("storedTypes", storedTypes(u.storedTypes()));
                List<Object> assignments = new ArrayList<>();
                for (SqlDml.Update.Assignment a : u.assignments()) {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("column", a.column());
                    m.put("quoted", a.quoted());
                    m.put("value", expr(a.value(), seam));
                    assignments.add(m);
                }
                o.put("assignments", assignments);
                o.put("where", u.where() == null ? null : expr(u.where(), seam));
            }
            case SqlDml.DeleteWhere dw -> {
                target(o, DmlTag.deleteWhere, dw.schema(), dw.table(), dw.quoting());
                o.put("alias", dw.alias());
                o.put("storedTypes", storedTypes(dw.storedTypes()));
                o.put("where", dw.where() == null ? null : expr(dw.where(), seam));
            }
            case SqlDml.Merge m -> {
                target(o, DmlTag.merge, m.schema(), m.table(), m.quoting());
                o.put("columns", m.columns());
                o.put("quotedColumns", List.copyOf(m.quotedColumns()));
                o.put("keys", m.keys());
                o.put("query", query(m.query(), seam));
                o.put("alias", m.alias());
                o.put("sourceAlias", m.sourceAlias());
            }
            // main's CSV file load (2026-11-09; merged 2026-11-10): its table and columns, no file and no row
            case SqlDml.LoadCsv lc -> {
                target(o, DmlTag.loadCsv, lc.schema(), lc.table(), lc.quoting());
                o.put("columns", lc.columns());
                o.put("quotedColumns", List.copyOf(lc.quotedColumns()));
                // main's declared types and format (merged 2026-11-23 at 4dfbb5b76): each column's type, the file's
                // delimiter and quote, its size limit
                List<Object> types = new ArrayList<>();
                for (SqlDdl.ColumnType t : lc.types()) {
                    types.add(columnType(t));
                }
                o.put("types", types);
                o.put("delimiter", String.valueOf(lc.delimiter()));
                o.put("quote", String.valueOf(lc.quote()));
                o.put("sizeLimitMegabytes", lc.sizeLimitMegabytes());
            }
        }
        return o;
    }

    /** A DML statement's tag and the table it writes. */
    private static void target(Map<String, Object> o, DmlTag tag, @com.legend.base.Nullable String schema, String table,
            NameQuoting quoting) {
        o.put("_type", tag.name());
        o.put("schema", schema);
        o.put("table", table);
        o.put("quoting", quoting(quoting));
    }

    private static Map<String, Object> storedTypes(Map<String, SqlDdl.ColumnType> types) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, SqlDdl.ColumnType> e : types.entrySet()) {
            out.put(e.getKey(), columnType(e.getValue()));
        }
        return out;
    }

    // ---------------------------------------------------------------- reading

    private static <E extends Enum<E>> E named(Class<E> family, String name, String what) {
        for (E e : family.getEnumConstants()) {
            if (e.name().equals(name)) {
                return e;
            }
        }
        throw new IllegalArgumentException("unknown " + what + " '" + name + "'");
    }

    private static <E extends Enum<E>> E tagOf(Class<E> family, Json.Obj o, String what) {
        return named(family, o.getString("_type"), what + " tag");
    }

    private static @com.legend.base.Nullable Json.Obj objOrNull(Json.Obj o, String key) {
        Json.Node n = o.getOr(key, null);
        return n == null ? null : (Json.Obj) n;
    }

    private static List<String> strings(Json.Arr a) {
        List<String> out = new ArrayList<>();
        for (Json.Node n : a.items()) {
            out.add(((Json.Str) n).value());
        }
        return out;
    }

    public static SqlQuery readQuery(Json.Obj o) {
        return readQuery(o, false);
    }

    /** {@link #readQuery} on the dialect seam: a tagged node in its seam form (the class doc). */
    public static SqlQuery readSeamQuery(Json.Obj o) {
        return readQuery(o, true);
    }

    private static SqlQuery readQuery(Json.Obj o, boolean seam) {
        return switch (tagOf(QueryTag.class, o, "query")) {
            case select -> {
                List<SqlSelect.Projection> projections = new ArrayList<>();
                for (Json.Node n : o.getArr("projections").items()) {
                    projections.add(readProjection((Json.Obj) n, seam));
                }
                Json.Obj where = objOrNull(o, "where");
                Json.Obj having = objOrNull(o, "having");
                Json.Obj qualify = objOrNull(o, "qualify");
                Json.Node limit = o.getOr("limit", null);
                Json.Node offset = o.getOr("offset", null);
                yield new SqlSelect(projections, o.getBool("distinct"), readSource(o.getObj("from"), seam),
                        where == null ? null : readExpr(where, seam), readExprs(o.getArr("groupBy"), seam),
                        having == null ? null : readExpr(having, seam),
                        qualify == null ? null : readExpr(qualify, seam),
                        readSortKeys(o.getArr("orderBy"), seam), limit == null ? null : ((Json.Num) limit).longValue(),
                        offset == null ? null : ((Json.Num) offset).longValue(), readOutputCols(o.getArr("outputs")));
            }
            case union -> {
                List<SqlQuery> branches = new ArrayList<>();
                for (Json.Node n : o.getArr("branches").items()) {
                    branches.add(readQuery((Json.Obj) n, seam));
                }
                yield new SqlUnion(branches, o.getBool("all"), readOutputCols(o.getArr("outputs")));
            }
            case with -> {
                List<SqlWith.Cte> ctes = new ArrayList<>();
                for (Json.Node n : o.getArr("ctes").items()) {
                    Json.Obj c = (Json.Obj) n;
                    ctes.add(new SqlWith.Cte(c.getString("name"), readQuery(c.getObj("query"), seam),
                            c.getBool("materialized")));
                }
                yield new SqlWith(ctes, readQuery(o.getObj("body"), seam), o.getBool("recursive"));
            }
        };
    }

    private static SqlSelect.Projection readProjection(Json.Obj o, boolean seam) {
        Json.Obj out = objOrNull(o, "out");
        return new SqlSelect.Projection(readExpr(o.getObj("expr"), seam), o.getStringOr("alias", null),
                out == null ? null : readOutputCol(out));
    }

    private static List<SqlSelect.SortKey> readSortKeys(Json.Arr a, boolean seam) {
        List<SqlSelect.SortKey> out = new ArrayList<>();
        for (Json.Node n : a.items()) {
            Json.Obj k = (Json.Obj) n;
            String nullOrder = k.getStringOr("nullOrder", null);
            out.add(new SqlSelect.SortKey(readExpr(k.getObj("expr"), seam), k.getBool("ascending"),
                    nullOrder == null ? null : named(SqlSelect.SortKey.NullOrder.class, nullOrder, "null order"),
                    k.getStringOr("outputName", null)));
        }
        return out;
    }

    private static List<OutputCol> readOutputCols(Json.Arr a) {
        List<OutputCol> out = new ArrayList<>();
        for (Json.Node n : a.items()) {
            out.add(readOutputCol((Json.Obj) n));
        }
        return out;
    }

    private static OutputCol readOutputCol(Json.Obj o) {
        return new OutputCol(o.getString("name"), readType(o.getObj("type")), o.getBool("nullable"),
                named(OutputCol.Origin.class, o.getString("origin"), "output origin"));
    }

    public static SqlSource readSource(Json.Obj o) {
        return readSource(o, false);
    }

    /** {@link #readSource} on the dialect seam: a tagged node in its seam form (the class doc). */
    public static SqlSource readSeamSource(Json.Obj o) {
        return readSource(o, true);
    }

    private static SqlSource readSource(Json.Obj o, boolean seam) {
        return switch (tagOf(SourceTag.class, o, "source")) {
            case table -> {
                Map<String, SqlDdl.ColumnType> stored = new LinkedHashMap<>();
                for (Map.Entry<String, Json.Node> e : o.getObj("storedTypes").fields().entrySet()) {
                    stored.put(e.getKey(), readColumnType((Json.Obj) e.getValue()));
                }
                Json.Obj q = o.getObj("quoting");
                yield new SqlSource.Table(o.getString("name"), o.getString("alias"),
                        readOutputCols(o.getArr("outputs")), o.getBool("call"), stored,
                        new NameQuoting(q.getBool("schema"), q.getBool("table")));
            }
            case subselect -> new SqlSource.Subselect(readQuery(o.getObj("inner"), seam), o.getString("alias"),
                    o.getStringOr("frameName", null));
            case cte -> new SqlSource.Cte(o.getString("name"), o.getString("alias"),
                    readOutputCols(o.getArr("outputs")));
            case join -> {
                Json.Obj on = objOrNull(o, "on");
                yield new SqlSource.Join(readSource(o.getObj("left"), seam), readSource(o.getObj("right"), seam),
                        named(SqlSource.Join.Kind.class, o.getString("kind"), "join kind"),
                        on == null ? null : readExpr(on, seam), readOutputCols(o.getArr("outputs")));
            }
            case pivot -> {
                List<SqlSource.Pivot.Using> usings = new ArrayList<>();
                for (Json.Node n : o.getArr("usings").items()) {
                    Json.Obj u = (Json.Obj) n;
                    Json.Obj t = objOrNull(u, "type");
                    usings.add(new SqlSource.Pivot.Using((SqlAgg.Reducer) readAgg(u.getObj("agg"), seam),
                            u.getString("alias"), t == null ? null : readType(t)));
                }
                yield new SqlSource.Pivot(readSource(o.getObj("source"), seam), readExprs(o.getArr("on"), seam),
                        readExprs(o.getArr("in"), seam), readExprs(o.getArr("named"), seam), usings,
                        o.getString("alias"), readOutputCols(o.getArr("outputs")));
            }
            case values -> {
                List<List<SqlExpr>> rows = new ArrayList<>();
                for (Json.Node n : o.getArr("rows").items()) {
                    rows.add(readExprs((Json.Arr) n, seam));
                }
                Json.Obj named = o.getObjOr("payload", null);
                yield new SqlSource.Values(rows, strings(o.getArr("columns")), o.getString("alias"),
                        readOutputCols(o.getArr("outputs")),
                        named == null ? null : (SqlSource.SourceUrl) readSource(named, seam));
            }
            case dual -> new SqlSource.Dual();
            case listElements -> new SqlSource.ListElements(readExpr(o.getObj("list"), seam), o.getString("alias"),
                    readOutputCol(o.getObj("element")), readOutputCol(o.getObj("ordinal")));
            case sourceUrl -> new SqlSource.SourceUrl(o.getString("url"), o.getString("alias"),
                    readOutputCols(o.getArr("outputs")), named(SqlSource.SourceUrl.Form.class, o.getString("form"),
                            "form"));
            case rawSql -> new SqlSource.RawSql(o.getString("sql"), o.getString("alias"),
                    readOutputCols(o.getArr("outputs")), o.getString("writtenFor"));
            case gridReport -> new SqlSource.GridReport(readQuery(o.getObj("grid"), seam),
                    named(SqlSource.GridReport.Part.class, o.getString("part"), "part"), o.getString("alias"),
                    readOutputCols(o.getArr("outputs")));
            case catalog -> new SqlSource.Catalog(named(SqlSource.Catalog.Grid.class, o.getString("grid"), "grid"),
                    o.getStringOr("schemaPattern", null), o.getStringOr("tablePattern", null),
                    o.getStringOr("columnPattern", null), o.getString("alias"), readOutputCols(o.getArr("outputs")));
        };
    }

    private static List<SqlExpr> readExprs(Json.Arr a, boolean seam) {
        List<SqlExpr> out = new ArrayList<>();
        for (Json.Node n : a.items()) {
            out.add(readExpr((Json.Obj) n, seam));
        }
        return out;
    }

    public static SqlExpr readExpr(Json.Obj o) {
        return readExpr(o, false);
    }

    /** {@link #readExpr} on the dialect seam: a tagged node in its seam form (the class doc). */
    public static SqlExpr readSeamExpr(Json.Obj o) {
        return readExpr(o, true);
    }

    private static SqlExpr readExpr(Json.Obj o, boolean seam) {
        SeamTag st = seam ? seamTag(o) : null;
        if (st != null) {
            return readSeamForm(o, st);
        }
        ExprTag t = tagOf(ExprTag.class, o, "expression");
        TypeFact type = readFact(o.getObj("type"));
        return switch (t) {
            case rowOrder -> new SqlExpr.RowOrder(o.getStringOr("table", null), type);
            case storedRead -> new SqlExpr.StoredRead((SqlExpr.Column) readExpr(o.getObj("column"), seam),
                    readColumnType(o.getObj("stored")), type);
            case reduceCollection -> new SqlExpr.ReduceCollection(
                    named(SqlAgg.Fn.class, o.getString("reducer"), "aggregate"), readExpr(o.getObj("collection"), seam),
                    readExprs(o.getArr("extras"), seam), type);
            case membership -> new SqlExpr.Membership(readExpr(o.getObj("needle"), seam),
                    readExpr(o.getObj("collection"), seam), o.has("rows") ? readExpr(o.getObj("rows"), seam) : null,
                    type);
            case column -> {
                String origin = o.getStringOr("origin", null);
                yield new SqlExpr.Column(o.getStringOr("table", null), o.getString("name"), type,
                        origin == null ? null : named(OutputCol.Origin.class, origin, "output origin"));
            }
            case starExcept -> new SqlExpr.StarExcept(o.getStringOr("table", null), strings(o.getArr("except")),
                    type);
            case star -> new SqlExpr.Star(o.getStringOr("table", null), type);
            case stringLit -> new SqlExpr.StringLit(o.getString("value"), type);
            case intLit -> new SqlExpr.IntLit(o.getLong("value"), type);
            case floatLit -> new SqlExpr.FloatLit(Double.parseDouble(o.getString("value")), type);
            case decimalLit -> new SqlExpr.DecimalLit(new BigDecimal(o.getString("value")), type);
            case boolLit -> new SqlExpr.BoolLit(o.getBool("value"), type);
            case nullLit -> new SqlExpr.NullLit(type);
            case dateLit -> new SqlExpr.DateLit(o.getString("iso"), type);
            case group -> new SqlExpr.Group(readExpr(o.getObj("inner"), seam), type);
            case keyCell -> new SqlExpr.KeyCell(o.getInt("cell"), type);
            case planParam -> {
                String declared = o.getStringOr("declared", null);
                yield new SqlExpr.PlanParam(o.getString("name"),
                        named(SqlExpr.PlanParam.ValueType.class, o.getString("kind"), "parameter kind"),
                        o.getBool("optional"), type,
                        declared == null ? null : named(com.legend.sql.DeclaredKind.class, declared, "declared kind"));
            }
            case formatLit -> {
                List<DateFmt> parts = new ArrayList<>();
                for (Json.Node n : o.getArr("parts").items()) {
                    parts.add(readFmt((Json.Obj) n));
                }
                yield new SqlExpr.FormatLit(parts, type);
            }
            case datePartLit -> new SqlExpr.DatePartLit(named(DatePart.class, o.getString("part"), "date part"), type);
            case jsonKindLit -> new SqlExpr.JsonKindLit(named(JsonKind.class, o.getString("kind"), "JSON kind"), type);
            case typeNameLit -> new SqlExpr.TypeNameLit(named(SqlType.Scalar.class, o.getString("scalar"),
                    "scalar type"), type);
            case timestampLit -> new SqlExpr.TimestampLit(o.getString("iso"), type);
            case timeLit -> new SqlExpr.TimeLit(o.getString("iso"), type);
            case orderedListAgg -> new SqlExpr.OrderedListAgg(readExpr(o.getObj("value"), seam),
                    readExpr(o.getObj("orderBy"), seam), type);
            case arrayLit -> new SqlExpr.ArrayLit(readExprs(o.getArr("elements"), seam), type);
            case raiseText -> new SqlExpr.RaiseText(named(com.legend.sql.RaiseKind.class, o.getString("kind"),
                    "raise kind"), readExprs(o.getArr("operands"), seam));
            case structLit -> {
                List<SqlExpr.StructLit.Field> fields = new ArrayList<>();
                for (Json.Node n : o.getArr("fields").items()) {
                    Json.Obj f = (Json.Obj) n;
                    Json.Obj declared = objOrNull(f, "declared");
                    fields.add(new SqlExpr.StructLit.Field(f.getString("name"), readExpr(f.getObj("value"), seam),
                            declared == null ? null : readType(declared)));
                }
                yield new SqlExpr.StructLit(fields, type);
            }
            case structGet -> new SqlExpr.StructGet(readExpr(o.getObj("source"), seam), o.getString("field"), type);
            case call -> new SqlExpr.Call(named(SqlFn.class, o.getString("fn"), "function"),
                    readExprs(o.getArr("args"), seam), type);
            case caseExpr -> {
                List<SqlExpr.Case.When> whens = new ArrayList<>();
                for (Json.Node n : o.getArr("whens").items()) {
                    Json.Obj w = (Json.Obj) n;
                    whens.add(new SqlExpr.Case.When(readExpr(w.getObj("condition"), seam),
                            readExpr(w.getObj("then"), seam)));
                }
                Json.Obj otherwise = objOrNull(o, "otherwise");
                yield new SqlExpr.Case(whens, otherwise == null ? null : readExpr(otherwise, seam),
                        SqlExpr.Reason.of(o.getString("reason")), type);
            }
            case exists -> new SqlExpr.Exists(readQuery(o.getObj("subquery"), seam), type);
            case inSubquery -> new SqlExpr.InSubquery(readExpr(o.getObj("value"), seam),
                    readQuery(o.getObj("subquery"), seam), type);
            case checkedDefects -> {
                List<SqlExpr.CheckedDefects.Hoist> hoists = new ArrayList<>();
                for (Json.Node n : o.getArr("hoists").items()) {
                    Json.Obj h = (Json.Obj) n;
                    hoists.add(new SqlExpr.CheckedDefects.Hoist(strings(h.getArr("path")),
                            readExpr(h.getObj("envelope"), seam), h.getBool("toMany")));
                }
                yield new SqlExpr.CheckedDefects(readExpr(o.getObj("own"), seam), hoists, type);
            }
            case checkedChildValue -> new SqlExpr.CheckedChildValue(readExpr(o.getObj("envelope"), seam),
                    o.getBool("toMany"), type);
            case quantified -> new SqlExpr.Quantified(readExpr(o.getObj("value"), seam),
                    named(SqlFn.class, o.getString("comparison"), "function"),
                    named(SqlExpr.Quantifier.class, o.getString("quantifier"), "quantifier"),
                    readQuery(o.getObj("subquery"), seam), type);
            case scalarSubquery -> new SqlExpr.ScalarSubquery(readQuery(o.getObj("subquery"), seam), type);
            case checkedOne -> new SqlExpr.CheckedOne(readExpr(o.getObj("list"), seam), o.getBool("scalarCarrier"),
                    o.getBool("atLeastOnly"), o.getOr("statedSize", null) instanceof Json.Num n
                            ? Integer.valueOf(Math.toIntExact(n.longValue())) : null, type);
            case compactList -> new SqlExpr.CompactList(readExpr(o.getObj("list"), seam), type);
            case jsonObject -> new SqlExpr.JsonObject(readExprs(o.getArr("kv"), seam), type);
            case jsonArray -> new SqlExpr.JsonArray(readExprs(o.getArr("elements"), seam), type);
            case jsonArrayAgg -> {
                List<SqlExpr.JsonArrayAgg.Key> keys = new ArrayList<>();
                for (Json.Node n : o.getArr("orderKeys").items()) {
                    Json.Obj k = (Json.Obj) n;
                    keys.add(new SqlExpr.JsonArrayAgg.Key(readExpr(k.getObj("expr"), seam), k.getBool("desc")));
                }
                yield new SqlExpr.JsonArrayAgg(readExpr(o.getObj("value"), seam), keys, type);
            }
            case windowCall -> {
                Json.Obj f = objOrNull(o, "frame");
                SqlExpr.WindowCall.Frame frame = f == null ? null : new SqlExpr.WindowCall.Frame(
                        named(SqlExpr.WindowCall.Frame.Kind.class, f.getString("kind"), "frame kind"),
                        readBound(f.getObj("from"), seam), readBound(f.getObj("to"), seam),
                        f.getBoolOr("checked", false));
                yield new SqlExpr.WindowCall(readAgg(o.getObj("fn"), seam), readExprs(o.getArr("partitionBy"), seam),
                        readSortKeys(o.getArr("orderBy"), seam), frame, type);
            }
            case lambda -> new SqlExpr.Lambda(strings(o.getArr("params")), readExpr(o.getObj("body"), seam), type);
            case cast -> new SqlExpr.Cast(readExpr(o.getObj("value"), seam), readType(o.getObj("target")),
                    SqlExpr.Reason.of(o.getString("reason")), type);
            case foldCall -> new SqlExpr.FoldCall(readExpr(o.getObj("source"), seam),
                    (SqlExpr.Lambda) readExpr(o.getObj("lambda"), seam), readExpr(o.getObj("init"), seam),
                    o.getBool("accIsList"), o.getBool("homogeneous"), type);
            case reducer -> readReducer(o, type, seam);
        };
    }

    /** The seam's tag {@code o} carries, or null: every other tag is an {@link ExprTag}, or refused by its name. */
    private static @com.legend.base.Nullable SeamTag seamTag(Json.Obj o) {
        String name = o.getString("_type");
        for (SeamTag t : SeamTag.values()) {
            if (t.name().equals(name)) {
                return t;
            }
        }
        return null;
    }

    /** A tagged value or list in the dialect seam's form (the class doc), made by its constructor: its type is the
     *  one the constructor computes from its candidates or channels, as when it was written. */
    private static SqlExpr readSeamForm(Json.Obj o, SeamTag t) {
        return switch (t) {
            case tagged -> {
                List<SqlExpr.Tagged.Candidate> candidates = new ArrayList<>();
                for (Json.Node n : o.getArr("candidates").items()) {
                    Json.Obj c = (Json.Obj) n;
                    candidates.add(new SqlExpr.Tagged.Candidate(c.getString("kind"), readType(c.getObj("slot")),
                            readExpr(c.getObj("value"), true)));
                }
                yield new SqlExpr.Tagged(readExpr(o.getObj("tag"), true), readExpr(o.getObj("comparable"), true),
                        candidates);
            }
            case taggedList -> {
                List<SqlExpr.TaggedList.Channel> channels = new ArrayList<>();
                for (Json.Node n : o.getArr("channels").items()) {
                    Json.Obj c = (Json.Obj) n;
                    channels.add(new SqlExpr.TaggedList.Channel(c.getString("kind"), readType(c.getObj("slot")),
                            readExpr(c.getObj("values"), true)));
                }
                Json.Obj rows = objOrNull(o, "rows");
                yield new SqlExpr.TaggedList(readExpr(o.getObj("positions"), true), readExpr(o.getObj("tags"), true),
                        readExpr(o.getObj("comparable"), true), channels, rows == null ? null : readExpr(rows, true),
                        named(SqlExpr.TaggedList.Order.class, o.getString("order"), "tagged list order"),
                        com.legend.sql.SqlTyping.UNKNOWN);
            }
        };
    }

    private static SqlAgg.Reducer readReducer(Json.Obj o, TypeFact type, boolean seam) {
        return new SqlAgg.Reducer(named(SqlAgg.Fn.class, o.getString("fn"), "aggregate"),
                readExprs(o.getArr("args"), seam), o.getBool("distinct"), readSortKeys(o.getArr("orderBy"), seam),
                type);
    }

    public static SqlAgg readAgg(Json.Obj o) {
        return readAgg(o, false);
    }

    private static SqlAgg readAgg(Json.Obj o, boolean seam) {
        return switch (tagOf(AggTag.class, o, "aggregate")) {
            case reducer -> readReducer(o, readFact(o.getObj("type")), seam);
            case rankingFn -> new SqlAgg.RankingFn(named(SqlAgg.Fn.class, o.getString("fn"), "aggregate"),
                    readExprs(o.getArr("args"), seam));
            case valueFn -> new SqlAgg.ValueFn(named(SqlAgg.Fn.class, o.getString("fn"), "aggregate"),
                    readExprs(o.getArr("args"), seam));
        };
    }

    private static SqlExpr.WindowCall.Frame.Bound readBound(Json.Obj o, boolean seam) {
        return switch (tagOf(BoundTag.class, o, "window bound")) {
            case unboundedPreceding -> new SqlExpr.WindowCall.Frame.Bound.UnboundedPreceding();
            case preceding -> SqlExpr.WindowCall.Frame.Bound.Preceding.of(readNumber(o));
            case currentRow -> new SqlExpr.WindowCall.Frame.Bound.CurrentRow();
            case following -> SqlExpr.WindowCall.Frame.Bound.Following.of(readNumber(o));
            case unboundedFollowing -> new SqlExpr.WindowCall.Frame.Bound.UnboundedFollowing();
            case intervalPreceding -> new SqlExpr.WindowCall.Frame.Bound.IntervalPreceding(o.getLong("n"),
                    o.getString("unit"));
            case intervalFollowing -> new SqlExpr.WindowCall.Frame.Bound.IntervalFollowing(o.getLong("n"),
                    o.getString("unit"));
            case computedPreceding -> new SqlExpr.WindowCall.Frame.Bound.ComputedPreceding(
                    readExpr(o.getObj("offset"), seam));
            case computedFollowing -> new SqlExpr.WindowCall.Frame.Bound.ComputedFollowing(
                    readExpr(o.getObj("offset"), seam));
        };
    }

    public static SqlType readType(Json.Obj o) {
        return switch (tagOf(TypeTag.class, o, "SQL type")) {
            case scalar -> named(SqlType.Scalar.class, o.getString("name"), "scalar type");
            case decimal -> new SqlType.Decimal(o.getInt("precision"), o.getInt("scale"));
            case array -> new SqlType.Array(readType(o.getObj("element")));
            case map -> new SqlType.Map(readType(o.getObj("key")), readType(o.getObj("value")));
            case struct -> {
                List<SqlType.Struct.Field> fields = new ArrayList<>();
                for (Json.Node n : o.getArr("fields").items()) {
                    Json.Obj f = (Json.Obj) n;
                    fields.add(new SqlType.Struct.Field(f.getString("name"), readType(f.getObj("type"))));
                }
                yield new SqlType.Struct(fields);
            }
            case tagged -> {
                List<SqlType.Tagged.Slot> slots = new ArrayList<>();
                for (Json.Node n : o.getArr("slots").items()) {
                    Json.Obj s = (Json.Obj) n;
                    slots.add(new SqlType.Tagged.Slot(s.getString("kind"), readType(s.getObj("type"))));
                }
                yield new SqlType.Tagged(slots);
            }
        };
    }

    public static TypeFact readFact(Json.Obj o) {
        return switch (tagOf(FactTag.class, o, "type fact")) {
            case typed -> new TypeFact.Typed(readType(o.getObj("sqlType")), o.getBool("nullable"));
            case bottom -> new TypeFact.Bottom();
            case raises -> new TypeFact.Raises();
            case unknown -> new TypeFact.Unknown();
        };
    }

    private static DateFmt readFmt(Json.Obj o) {
        return switch (tagOf(FmtTag.class, o, "date format")) {
            case part -> named(DateFmt.Part.class, o.getString("part"), "date format part");
            case text -> new DateFmt.Text(o.getString("s"));
        };
    }

    public static SqlDdl.ColumnType readColumnType(Json.Obj o) {
        return switch (tagOf(ColumnTypeTag.class, o, "column type")) {
            case plain -> new SqlDdl.ColumnType.Plain(named(SqlDdl.ColumnType.Kind.class, o.getString("kind"),
                    "column kind"));
            case sized -> new SqlDdl.ColumnType.Sized(o.getString("kind"), o.getInt("size"));
            case scaled -> new SqlDdl.ColumnType.Scaled(o.getString("kind"), o.getInt("precision"), o.getInt("scale"));
        };
    }

    public static SqlDdl readDdl(Json.Obj o) {
        return switch (tagOf(DdlTag.class, o, "DDL statement")) {
            case createTable -> {
                List<SqlDdl.Column> columns = new ArrayList<>();
                for (Json.Node n : o.getArr("columns").items()) {
                    Json.Obj c = (Json.Obj) n;
                    columns.add(new SqlDdl.Column(c.getString("name"), c.getBool("declaredQuoted"),
                            readColumnType(c.getObj("type")), c.getBool("notNull"), c.getBool("primaryKey")));
                }
                yield new SqlDdl.CreateTable(o.getStringOr("schema", null), o.getString("table"),
                        readQuoting(o.getObj("quoting")), columns, o.getBool("temporary"));
            }
            case dropTable -> new SqlDdl.DropTable(o.getStringOr("schema", null), o.getString("table"),
                    readQuoting(o.getObj("quoting")), o.getBoolOr("temporary", false));
            case createSchema -> new SqlDdl.CreateSchema(o.getString("schema"), o.getBool("quoted"),
                    o.getBoolOr("ifNotExists", true));
            case dropSchema -> new SqlDdl.DropSchema(o.getString("schema"), o.getBool("quoted"));
        };
    }

    public static SqlDml readDml(Json.Obj o) {
        return readDml(o, false);
    }

    private static SqlDml readDml(Json.Obj o, boolean seam) {
        return switch (tagOf(DmlTag.class, o, "DML statement")) {
            case insertValues -> {
                List<List<SqlExpr>> rows = new ArrayList<>();
                for (Json.Node n : o.getArr("rows").items()) {
                    rows.add(readExprs((Json.Arr) n, seam));
                }
                yield new SqlDml.InsertValues(o.getStringOr("schema", null), o.getString("table"),
                        readQuoting(o.getObj("quoting")), strings(o.getArr("columns")), quotedColumns(o), rows);
            }
            case insertFromTable -> new SqlDml.InsertFromTable(o.getStringOr("schema", null), o.getString("table"),
                    readQuoting(o.getObj("quoting")), strings(o.getArr("columns")), quotedColumns(o),
                    o.getString("source"));
            case deleteAll -> new SqlDml.DeleteAll(o.getStringOr("schema", null), o.getString("table"),
                    readQuoting(o.getObj("quoting")));
            case createTempTableAs -> new SqlDml.CreateTempTableAs(o.getString("table"),
                    readQuery(o.getObj("query"), seam), strings(o.getArr("columns")), o.getBool("staged"));
            case createTableAs -> new SqlDml.CreateTableAs(o.getStringOr("schema", null), o.getString("table"),
                    readQuery(o.getObj("query"), seam));
            case insertSelect -> new SqlDml.InsertSelect(o.getStringOr("schema", null), o.getString("table"),
                    readQuoting(o.getObj("quoting")), strings(o.getArr("columns")), quotedColumns(o),
                    readQuery(o.getObj("query"), seam));
            case update -> {
                List<SqlDml.Update.Assignment> assignments = new ArrayList<>();
                for (Json.Node n : o.getArr("assignments").items()) {
                    Json.Obj a = (Json.Obj) n;
                    assignments.add(new SqlDml.Update.Assignment(a.getString("column"), a.getBool("quoted"),
                            readExpr(a.getObj("value"), seam)));
                }
                Json.Obj where = objOrNull(o, "where");
                yield new SqlDml.Update(o.getStringOr("schema", null), o.getString("table"),
                        readQuoting(o.getObj("quoting")), o.getString("alias"),
                        readStoredTypes(o.getObj("storedTypes")), assignments,
                        where == null ? null : readExpr(where, seam));
            }
            case deleteWhere -> {
                Json.Obj where = objOrNull(o, "where");
                yield new SqlDml.DeleteWhere(o.getStringOr("schema", null), o.getString("table"),
                        readQuoting(o.getObj("quoting")), o.getString("alias"),
                        readStoredTypes(o.getObj("storedTypes")), where == null ? null : readExpr(where, seam));
            }
            case merge -> new SqlDml.Merge(o.getStringOr("schema", null), o.getString("table"),
                    readQuoting(o.getObj("quoting")), strings(o.getArr("columns")), quotedColumns(o),
                    strings(o.getArr("keys")), readQuery(o.getObj("query"), seam), o.getString("alias"),
                    o.getString("sourceAlias"));
            case loadCsv -> {
                List<SqlDdl.ColumnType> types = new ArrayList<>();
                for (Json.Node n : o.getArr("types").items()) {
                    types.add(readColumnType((Json.Obj) n));
                }
                yield new SqlDml.LoadCsv(o.getStringOr("schema", null), o.getString("table"),
                        readQuoting(o.getObj("quoting")), strings(o.getArr("columns")), quotedColumns(o), types,
                        oneChar(o.getString("delimiter")), oneChar(o.getString("quote")), o.getInt("sizeLimitMegabytes"));
            }
        };
    }

    /** A format character written as a one-character string. */
    private static char oneChar(String s) {
        if (s.length() != 1) {
            throw new IllegalArgumentException("not one character: '" + s + "'");
        }
        return s.charAt(0);
    }

    private static java.util.Set<String> quotedColumns(Json.Obj o) {
        return new java.util.LinkedHashSet<>(strings(o.getArr("quotedColumns")));
    }

    private static NameQuoting readQuoting(Json.Obj q) {
        return new NameQuoting(q.getBool("schema"), q.getBool("table"));
    }

    private static Map<String, SqlDdl.ColumnType> readStoredTypes(Json.Obj o) {
        Map<String, SqlDdl.ColumnType> out = new LinkedHashMap<>();
        for (Map.Entry<String, Json.Node> e : o.fields().entrySet()) {
            out.put(e.getKey(), readColumnType((Json.Obj) e.getValue()));
        }
        return out;
    }
}
