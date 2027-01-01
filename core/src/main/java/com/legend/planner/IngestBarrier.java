// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.Compiler;
import com.legend.TypedQuery;
import com.legend.base.Nullable;
import com.legend.compiler.element.ModelContext;
import com.legend.compiler.element.type.ExprType;
import com.legend.compiler.spec.IngestBarriers;
import com.legend.error.LakehouseFeature;
import com.legend.error.NotImplementedException;
import com.legend.lowering.EqSame;
import com.legend.model.IngestDefinition;
import com.legend.protocol.spec.LambdaFunction;
import com.legend.sql.OutputCol;
import com.legend.sql.RaiseKind;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlDdl;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.legend.protocol.spec.IngestBarrier.BATCH_ATTRIBUTES;
import static com.legend.protocol.spec.IngestBarrier.BATCH_ID;
import static com.legend.protocol.spec.IngestBarrier.COMPLETED;
import static com.legend.protocol.spec.IngestBarrier.INGEST_PATH;
import static com.legend.protocol.spec.IngestBarrier.IS_NEW;
import static com.legend.protocol.spec.IngestBarrier.LAST_BATCH_ID;

/**
 * WHAT A REFRESH ASKS BEFORE IT LANDS (docs/designs/2026-12-24-materialized-views-and-availability.md, step 4): its
 * ingest's barrier, planned as any query is, over a row for each other ingest its views read. {@code latest} answers
 * those rows, each ingest's newest batch the one the refresh holds; {@code condition}, whether the barrier holds, reads
 * them by {@link #LATEST}, or is null where the ingest has none: its refresh waits, in a run, while one of {@code first}
 * has landed nothing. {@code feeds}: those ingests, by name.
 */
record IngestBarrier(String ingest, DeploymentCommand.AtItsBarrier atItsBarrier, List<String> feeds, List<First> first,
        SqlQuery latest, @Nullable SqlQuery condition) {

    /** The last column of a waiting refresh's answer: a batch its barrier was given. */
    static final String WAITS_FOR = "waits_for";

    private static final String NOTHING = ", which has landed nothing";

    /** What a barrier's statement reads the rows it is given by. */
    private static final String LATEST = "__latest";

    /** An ingest the views read: its record of batches, and the statement that answers its last batch as the refresh
     *  holds it, 0 where it has landed none. */
    record Feed(String ingest, SqlDdl.CreateTable metadata, SqlSelect batch) {
    }

    /** A view of an ingest that may itself wait, which the ingest's own read: its name, the one it is recorded by, and
     *  its ingest. A load of that ingest's own files lands a batch, and none of its views. */
    record First(String view, String recorded, Feed of) {

        /** By the batch the refresh holds, as its rows are read: another run may land the view meanwhile. */
        SqlExpr landed() {
            return new SqlExpr.Exists(HistoryPlanner.Batch.select(HistoryPlanner.Batch.read(of.metadata(), "m"),
                    HistoryPlanner.Batch.and(EqSame.ofThePlansOwn(HistoryPlanner.Batch.column("m", "table_name"), text(
                            recorded)), SqlExpr.Call.of(SqlFn.LESS_EQUAL, HistoryPlanner.Batch.column("m",
                                    "table_batch_id"), new SqlExpr.ScalarSubquery(of.batch()))), List.of(
                                            HistoryPlanner.Batch.one())));
        }
    }

    /** {@code declared}'s barrier over {@code feeds}. {@code recorded}: the record of the ingest's own batches, in which
     *  its views are named {@code views}. */
    static IngestBarrier of(ModelContext ctx, String deployment, IngestDefinition declared,
            DeploymentCommand.AtItsBarrier atItsBarrier, List<Feed> feeds, List<First> first, SqlDdl.CreateTable recorded,
            List<String> views) {
        String ingest = declared.qualifiedName();
        if (feeds.isEmpty()) {
            throw new IllegalArgumentException("the barrier of " + ingest + " waits for no ingest: its views read none but"
                    + " their own");
        }
        List<SqlQuery> rows = feeds.stream().map(f -> row(f, recorded, views)).toList();
        SqlQuery latest = rows.size() == 1 ? rows.getFirst() : new SqlUnion(rows, true, rows.getFirst().outputs());
        LambdaFunction barrier = declared.ingest().barrier();
        return new IngestBarrier(ingest, atItsBarrier, feeds.stream().map(Feed::ingest).toList(), first, latest, barrier == null ? null : condition(ctx, deployment, ingest,
                        barrier, latest));
    }

    /** The statement that answers whether {@code barrier}, {@code ingest}'s, holds, reading {@code latest} by its name. */
    private static SqlQuery condition(ModelContext ctx, String deployment, String ingest, LambdaFunction barrier,
            SqlQuery latest) {
        TypedQuery written = Compiler.queryResolved(ctx, com.legend.protocol.spec.IngestBarrier.typed(barrier));
        IngestBarriers.answers(ingest, written.body());
        QueryParameters.Declared given = written.parameters().getFirst();
        TypedQuery query = Compiler.queryResolved(ctx, com.legend.protocol.spec.IngestBarrier.unbound(barrier)).withBody(
                IngestBarriers.over(written.body(), given.name(), new ExprType(given.type(), given.multiplicity()), LATEST,
                        latest));
        IngestBarriers.reads(ingest, PlanMaker.inlined(query).getLast());
        SqlQuery condition = PlanMaker.read(query, deployment, Set.of(), false).statement();
        if (condition == null) {
            throw new NotImplementedException(LakehouseFeature.MATERIALIZED_VIEWS, "the barrier of " + ingest + " is not"
                    + " asked by one statement of the batches it is given, so a refresh does not ask it so far");
        }
        HistoryPlanner.asksNothingElse(condition, asks -> "the barrier of " + ingest + " " + asks.asks + ": it is asked of the"
                + " batches alone, and answers the same whenever it is asked of the same ones. A day it waits for is one"
                + " they say (attributes)");
        return condition;
    }

    /** {@code feed}'s newest batch, and the one the ingest's last refresh read. */
    private static SqlQuery row(Feed feed, SqlDdl.CreateTable recorded, List<String> views) {
        SqlExpr batch = new SqlExpr.ScalarSubquery(feed.batch());
        SqlExpr its = HistoryPlanner.Batch.and(EqSame.ofThePlansOwn(HistoryPlanner.Batch.member("additional_metadata",
                IngestDefinition.RECORDED_INGEST), text(feed.ingest())), EqSame.ofThePlansOwn(HistoryPlanner.Batch.column("m",
                        "table_batch_id"), batch));
        SqlExpr document = SqlExpr.Call.of(SqlFn.VARIANT_GET, SqlExpr.Column.of("m", "additional_metadata",
                SqlType.Scalar.JSON, false, OutputCol.Origin.PHYSICAL), text(IngestDefinition.RECORDED_ATTRIBUTES));
        SqlSelect facts = HistoryPlanner.Batch.select(new SqlSource.Dual(), null, List.of(
                maybe(BATCH_ID, SqlType.Scalar.BIGINT, new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                        SqlExpr.Call.of(SqlFn.GREATER, batch, new SqlExpr.IntLit(0)), batch)), null,
                        SqlExpr.Reason.OPERATOR)),
                maybe(BATCH_ATTRIBUTES, SqlType.Scalar.JSON, one(feed, its, SqlType.Scalar.JSON, document)),
                maybe(COMPLETED, SqlType.Scalar.TIMESTAMP, one(feed, its, SqlType.Scalar.TIMESTAMP,
                        HistoryPlanner.Batch.column("m", "batch_end_ts_utc"))),
                maybe(LAST_BATCH_ID, SqlType.Scalar.BIGINT, lastRead(feed.ingest(), recorded, views))));
        SqlExpr now = inner("b", BATCH_ID);
        SqlExpr last = inner("b", LAST_BATCH_ID);
        SqlExpr isNew = new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.IS_NULL, now),
                new SqlExpr.BoolLit(false)), new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.IS_NULL, last),
                        new SqlExpr.BoolLit(true))), SqlExpr.Call.of(SqlFn.GREATER, now, last), SqlExpr.Reason.OPERATOR);
        return HistoryPlanner.Batch.select(new SqlSource.Subselect(facts, "b", null), null, List.of(
                HistoryPlanner.Batch.value(INGEST_PATH, SqlType.Scalar.VARCHAR, text(feed.ingest())),
                maybe(BATCH_ID, SqlType.Scalar.BIGINT, now),
                maybe(BATCH_ATTRIBUTES, SqlType.Scalar.JSON, inner("b", BATCH_ATTRIBUTES)),
                maybe(COMPLETED, SqlType.Scalar.TIMESTAMP, inner("b", COMPLETED)),
                maybe(LAST_BATCH_ID, SqlType.Scalar.BIGINT, last),
                HistoryPlanner.Batch.value(IS_NEW, SqlType.Scalar.BOOLEAN, isNew)));
    }

    /** What a row {@code its} of {@code feed}'s record says, the same in each of the batch's rows. */
    private static SqlExpr one(Feed feed, SqlExpr its, SqlType type, SqlExpr value) {
        return new SqlExpr.ScalarSubquery(HistoryPlanner.Batch.select(HistoryPlanner.Batch.read(feed.metadata(), "m"), its,
                List.of(maybe("said", type, value))).withLimit(1L));
    }

    /** The batch of {@code of} that the last refresh recorded in {@code recorded} of any of {@code views} read. */
    private static SqlExpr lastRead(String of, SqlDdl.CreateTable recorded, List<String> views) {
        SqlSelect last = HistoryPlanner.Batch.select(HistoryPlanner.Batch.read(recorded, "x"), among("x", views), List.of(
                maybe("last", SqlType.Scalar.BIGINT, max(HistoryPlanner.Batch.column("x", "table_batch_id")))));
        return new SqlExpr.ScalarSubquery(HistoryPlanner.Batch.select(HistoryPlanner.Batch.read(recorded, "m"),
                HistoryPlanner.Batch.and(among("m", views), EqSame.ofThePlansOwn(HistoryPlanner.Batch.column("m",
                        "table_batch_id"), new SqlExpr.ScalarSubquery(last))), List.of(maybe("read",
                                SqlType.Scalar.BIGINT, max(HistoryPlanner.Batch.recordedRead(of))))));
    }

    private static SqlExpr max(SqlExpr of) {
        return new SqlAgg.Reducer(SqlAgg.Fn.MAX, List.of(of), false, List.of());
    }

    private static SqlExpr among(String alias, List<String> views) {
        return views.stream().map(v -> EqSame.ofThePlansOwn(HistoryPlanner.Batch.column(alias, "table_name"), text(v)))
                .reduce((a, b) -> SqlExpr.Call.of(SqlFn.OR, a, b)).orElseThrow();
    }

    /** The refresh need not wait. {@code asked}: a number of the row this is asked beside, which the batches are read by,
     *  so that nothing is asked where there is no such row, whatever the database works out ahead; or null where the
     *  statement stands alone. */
    SqlExpr holds(@Nullable SqlExpr asked) {
        List<SqlExpr> all = new ArrayList<>(first.stream().map(First::landed).toList());
        if (condition != null) {
            SqlQuery given = asked == null ? latest : SqlSelect.starOf(new SqlSource.Subselect(latest, "g", null)).withWhere(
                    SqlExpr.Call.of(SqlFn.GREATER, asked, new SqlExpr.IntLit(0)));
            all.add(SqlExpr.Call.of(SqlFn.COALESCE, new SqlExpr.ScalarSubquery(SqlWith.prepend(List.of(new SqlWith.Cte(
                    LATEST, given)), condition)), new SqlExpr.BoolLit(false)));
        }
        return all.stream().reduce(HistoryPlanner.Batch::and).orElseThrow();
    }

    /** The refusal of a refresh where {@code waits}. */
    SqlExpr.Case.When refused(SqlExpr waits) {
        return new SqlExpr.Case.When(waits, SqlExpr.Call.of(SqlFn.ERROR, new SqlExpr.RaiseText(
                RaiseKind.BARRIER_DOES_NOT_HOLD, List.of(text(ingest), text(String.join(" and ", feeds))))));
    }

    /** {@code landed}, a refresh's answer, with {@link #WAITS_FOR} after its columns; or, where the refresh {@code waits},
     *  a row for each batch its barrier was given, and one for each of {@link #first} that has not landed, which says
     *  that alone. */
    SqlSelect answer(SqlSelect landed, SqlExpr waits) {
        List<OutputCol> columns = landed.outputs();
        SqlSelect did = HistoryPlanner.Batch.select(new SqlSource.Subselect(landed, "d", null), HistoryPlanner.Batch.not(waits),
                withWaitsFor(columns.stream().map(c -> maybe(c.name(), c.type(), inner("d", c.name()))).toList(),
                        new SqlExpr.Cast(new SqlExpr.NullLit(), SqlType.Scalar.VARCHAR, SqlExpr.Reason.CARRIER)));
        List<SqlSelect.Projection> nothing = columns.stream().map(c -> maybe(c.name(), c.type(), new SqlExpr.Cast(
                new SqlExpr.NullLit(), c.type(), SqlExpr.Reason.CARRIER))).toList();
        List<SqlQuery> all = new ArrayList<>(List.of(did));
        if (condition != null) {
            all.add(HistoryPlanner.Batch.select(new SqlSource.Subselect(latest, "l", null), waits, withWaitsFor(nothing,
                    said())));
        }
        for (First f : first) {
            all.add(HistoryPlanner.Batch.select(new SqlSource.Dual(), HistoryPlanner.Batch.and(waits,
                    HistoryPlanner.Batch.not(f.landed())), withWaitsFor(nothing, text(f.view() + NOTHING))));
        }
        SqlQuery both = new SqlUnion(all, true, did.outputs());
        return HistoryPlanner.Batch.select(new SqlSource.Subselect(both, "a", null), null, did.outputs().stream().map(c ->
                maybe(c.name(), c.type(), inner("a", c.name()))).toList()).withOrderBy(List.of(SqlSelect.SortKey.asc(
                        inner("a", columns.getFirst().name())), SqlSelect.SortKey.asc(inner("a", WAITS_FOR))));
    }

    private static List<SqlSelect.Projection> withWaitsFor(List<SqlSelect.Projection> columns, SqlExpr waitsFor) {
        List<SqlSelect.Projection> all = new ArrayList<>(columns);
        all.add(maybe(WAITS_FOR, SqlType.Scalar.VARCHAR, waitsFor));
        return all;
    }

    /** The row {@code l} of {@link #latest} as one text: {@code md::Ticks 3, new, saying {"businessDate":"2026-12-24"}}. */
    private static SqlExpr said() {
        SqlExpr path = inner("l", INGEST_PATH);
        SqlExpr attributes = SqlExpr.Column.of("l", BATCH_ATTRIBUTES, SqlType.Scalar.JSON, true,
                OutputCol.Origin.DERIVED);
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.IS_NULL, inner("l",
                BATCH_ID)), SqlExpr.Call.of(SqlFn.CONCAT, path, text(NOTHING)))),
                SqlExpr.Call.of(SqlFn.CONCAT, path, text(" "), new SqlExpr.Cast(inner("l", BATCH_ID),
                        SqlType.Scalar.VARCHAR, SqlExpr.Reason.OPERATOR), new SqlExpr.Case(List.of(new SqlExpr.Case.When(
                                inner("l", IS_NEW), text(", new"))), text(", read already"),
                                SqlExpr.Reason.OPERATOR), new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(
                                        SqlFn.IS_NULL, attributes), text(""))), SqlExpr.Call.of(SqlFn.CONCAT, text(
                                                ", saying "), new SqlExpr.Cast(attributes, SqlType.Scalar.VARCHAR,
                                                        SqlExpr.Reason.CARRIER)), SqlExpr.Reason.OPERATOR)),
                SqlExpr.Reason.OPERATOR);
    }

    private static SqlSelect.Projection maybe(String name, SqlType type, SqlExpr value) {
        return new SqlSelect.Projection(value, name, new OutputCol(name, type, true));
    }

    private static SqlExpr inner(String alias, String name) {
        return HistoryPlanner.Batch.inner(alias, name);
    }

    private static SqlExpr text(String text) {
        return HistoryPlanner.Batch.text(text);
    }
}
