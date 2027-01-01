// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.base.Nullable;
import com.legend.lowering.EqSame;
import com.legend.model.IngestDefinition;
import com.legend.protocol.IngestWords;
import com.legend.protocol.Protocol;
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

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Stream;

import static com.legend.planner.HistoryPlanner.Batch.and;
import static com.legend.planner.HistoryPlanner.Batch.cross;
import static com.legend.planner.HistoryPlanner.Batch.inner;
import static com.legend.planner.HistoryPlanner.Batch.not;
import static com.legend.planner.HistoryPlanner.Batch.one;
import static com.legend.planner.HistoryPlanner.Batch.oneWhere;
import static com.legend.planner.HistoryPlanner.Batch.or;
import static com.legend.planner.HistoryPlanner.Batch.read;
import static com.legend.planner.HistoryPlanner.Batch.select;
import static com.legend.planner.HistoryPlanner.Batch.staged;
import static com.legend.planner.HistoryPlanner.Batch.text;
import static com.legend.planner.HistoryPlanner.Batch.value;

/**
 * WHAT A BATCH DOES TO THE PERIODS A TABLE KEEPS, each key's rows from one date to the next
 * (docs/designs/2026-12-26-bitemporal-milestoning.md, "How it is built"). What changes is worked out once, into a table of
 * the session's own ({@link #changes}): the periods to add, and the kept ones each closes. A period is never written over:
 * one that is cut short is closed, and added again with its new end.
 *
 * <p>{@code kept}: the dataset's table; {@code file}: its file's rows, as {@code s}; {@code own}: the dataset's columns,
 * {@code key} those that tell one timeline from another; {@code day}: the day the delivery says it is of, where its rows
 * say none; {@code said}: the days something was said for that no row may show ({@link #SAID}), of this table by {@code
 * name}, or null where every one is some row's. {@code says}: what the file is of its table, within the columns {@code
 * scope} of each of its rows. {@code began}: its earliest date, where the batch holds it.
 */
record Timeline(SqlDdl.CreateTable kept, String name, SqlSource file, List<SqlDdl.Column> own, List<SqlDdl.Column> key,
        IngestDefinition.BusinessDates holds, @Nullable String day, Protocol.@Nullable PIngestDeleteIndicator deletes,
        SqlDdl.@Nullable CreateTable said, Says says, List<SqlDdl.Column> scope, @Nullable SqlExpr began) {

    /** What a file says: what changed; everything that holds on each of its days; or everything, on every day. */
    enum Says {
        CHANGES, DAYS, EVERYTHING
    }

    /** The days that something was said for and that no row may show: each file's of a day, a delete's, and a change's
     *  where changes are joined. A row that comes in after one of the last two still ends there, and a file for an old day
     *  changes nothing from the next one on. It is only ever added to. */
    static final String SAID = "batch_dates";

    private static final String TABLE = "table_name";
    /** Of whom something was said: the digest of a key, or of the partition a file of a day is of. */
    private static final String ABOUT = "said_of";
    private static final String DAY = "said_for";
    private static final String BATCH = "table_batch_id";

    /** How its files say their dates, as one text. What a table keeps was worked out by it, and is what it needs alone: a
     *  day told while days were joined may show in no row, and an end that was given is no other row's start. */
    String way() {
        String files = switch (says) {
            case CHANGES -> "changes";
            case DAYS -> "days" + scope.stream().map(c -> " by " + c.name()).collect(java.util.stream.Collectors.joining());
            case EVERYTHING -> "everything";
        };
        return files + (holds.thru() != null ? ", both dates given" : holds.joined() ? ", joined" : "");
    }

    static List<SqlDdl.Column> saidColumns() {
        return List.of(HistoryPlanner.Batch.declared(TABLE, new SqlDdl.ColumnType.Sized("VARCHAR", 255), true),
                HistoryPlanner.Batch.declared(ABOUT, new SqlDdl.ColumnType.Sized("VARCHAR", 64), true),
                HistoryPlanner.Batch.declared(DAY, plain(SqlDdl.ColumnType.Kind.TIMESTAMP), true),
                new SqlDdl.Column(BATCH, false, plain(SqlDdl.ColumnType.Kind.BIGINT), true, false));
    }

    /** In {@link #changes}: one where the row is a period to add, and one where it takes the place of the kept period of
     *  its key that starts when it does. */
    private static final String ADDS = "__adds";
    private static final String CLOSES = "__closes";

    static SqlExpr adds(String alias) {
        return is(inner(alias, ADDS));
    }

    static SqlExpr closes(String alias) {
        return is(inner(alias, CLOSES));
    }

    /** The table of the session's own that {@link #changes} are put in. */
    SqlDdl.CreateTable changed(String as) {
        List<SqlDdl.Column> columns = new ArrayList<>(own.stream().map(c -> new SqlDdl.Column(c.name(), true, c.type(), false,
                false)).toList());
        columns.add(new SqlDdl.Column(IngestWords.LAKE_DIGEST, true, new SqlDdl.ColumnType.Sized("VARCHAR", 64), false, false));
        for (String at : IngestWords.HOLDS) {
            columns.add(new SqlDdl.Column(at, true, plain(SqlDdl.ColumnType.Kind.TIMESTAMP), false, false));
        }
        for (String flag : List.of(ADDS, CLOSES)) {
            columns.add(new SqlDdl.Column(flag, true, plain(SqlDdl.ColumnType.Kind.INTEGER), false, false));
        }
        return HistoryPlanner.Batch.temporary(as, columns);
    }

    /** What the batch changes, put in {@code into}: nothing where {@code lands} is false. */
    SqlDml changes(SqlDdl.CreateTable into, SqlExpr lands) {
        SqlQuery rows = switch (says) {
            case CHANGES -> holds.thru() != null ? asWritten(lands) : holds.joined() ? joined(lands) : each(lands);
            case DAYS -> ofDays(lands);
            case EVERYTHING -> everything(lands);
        };
        return new SqlDml.InsertSelect(null, into.table(), NameQuoting.BARE, into.columns().stream().map(SqlDdl.Column::name)
                .toList(), quoted(into), rows);
    }

    /** The kept periods that {@code changed} closes, at the batch {@code before} this one. */
    SqlDml close(SqlDdl.CreateTable changed, SqlExpr before) {
        SqlExpr its = and(closes("c"), and(same(key, "c", "t"), EqSame.ofThePlansOwn(changes("c", IngestWords.LAKE_FROM),
                kept(IngestWords.LAKE_FROM))));
        return new SqlDml.Update(kept.schema(), kept.table(), kept.quoting(), "t", Map.of(), List.of(new SqlDml.Update.Assignment(
                IngestWords.LAKE_OUT_ID, false, before)), and(open(), and(reaches(),
                        new SqlExpr.Exists(select(read(changed, "c"), its, List.of(one()))))));
    }

    /** The periods {@code changed} adds, each this batch's, whose number is {@code number} beside {@code rows}. */
    SqlDml add(SqlSource rows, SqlExpr number) {
        List<SqlSelect.Projection> values = new ArrayList<>();
        for (SqlDdl.Column c : own) {
            values.add(new SqlSelect.Projection(changes("c", c.name()), c.name(), null));
        }
        values.add(new SqlSelect.Projection(changes("c", IngestWords.LAKE_DIGEST), IngestWords.LAKE_DIGEST, null));
        values.add(new SqlSelect.Projection(number, IngestWords.LAKE_IN_ID, null));
        values.add(new SqlSelect.Projection(new SqlExpr.IntLit(IngestWords.OPEN_BATCH_ID), IngestWords.LAKE_OUT_ID, null));
        for (String at : IngestWords.HOLDS) {
            values.add(new SqlSelect.Projection(changes("c", at), at, null));
        }
        return new SqlDml.InsertSelect(kept.schema(), kept.table(), kept.quoting(), values.stream().map(
                SqlSelect.Projection::outputName).toList(), quoted(own), select(rows, adds("c"), values));
    }

    /** Whether two rows of a key that {@code changed} adds a period of now hold on one day. */
    SqlExpr overlap(SqlDdl.CreateTable changed) {
        SqlExpr next = new SqlExpr.WindowCall(new SqlAgg.ValueFn(SqlAgg.Fn.LEAD, List.of(kept(IngestWords.LAKE_FROM))),
                key.stream().map(k -> column("t", k)).toList(), List.of(SqlSelect.SortKey.asc(kept(IngestWords.LAKE_FROM))), null);
        SqlSelect periods = select(read(kept, "t"), and(and(open(), reaches()),
                new SqlExpr.Exists(select(read(changed, "c"), and(adds("c"), same(key, "c", "t")), List.of(one())))), List.of(
                        plain("until", kept(IngestWords.LAKE_THRU)), plain("next", next)));
        return new SqlExpr.Exists(select(new SqlSource.Subselect(periods, "p", null), SqlExpr.Call.of(SqlFn.LESS, inner("p",
                "next"), inner("p", "until")), List.of(one())));
    }

    /** Whether a row of the file ends no later than it starts. */
    SqlExpr backwards() {
        return new SqlExpr.Exists(select(file, SqlExpr.Call.of(SqlFn.LESS_EQUAL, until(), at()), List.of(one())));
    }

    /** Whether what the file says of a day is not what is known of it now: its row there, or that there is none. */
    SqlExpr saysOtherwise() {
        if (says == Says.EVERYTHING) {
            return new SqlExpr.Exists(everything(null));
        }
        if (says == Says.DAYS) {
            SqlExpr there = and(EqSame.ofThePlansOwn(at(), inner("d", "at")), and(same(key, "s", "t"), digests("t")));
            SqlExpr stands = new SqlExpr.Exists(select(read(kept, "t"), and(and(open(), same(key, "s", "t")), and(covers(at()),
                    digests("t"))), List.of(one())));
            return or(new SqlExpr.Exists(select(file, not(stands), List.of(one()))), new SqlExpr.Exists(select(holding(),
                    not(new SqlExpr.Exists(select(file, there, List.of(one())))), List.of(one()))));
        }
        boolean asWritten = holds.thru() != null;
        SqlExpr its = and(and(open(), same(key, "s", "t")), !asWritten ? covers(at()) : EqSame.ofThePlansOwn(kept(
                IngestWords.LAKE_FROM), at()));
        SqlExpr asItSays = !asWritten ? digests("t") : isJust(staged(IngestWords.LAKE_DIGEST), until());
        SqlExpr stands = new SqlExpr.Exists(select(read(kept, "t"), and(its, asItSays), List.of(one())));
        SqlExpr some = new SqlExpr.Exists(select(read(kept, "t"), its, List.of(one())));
        return new SqlExpr.Exists(select(file, deletes == null ? not(stands) : or(and(gone(), some), and(not(gone()),
                not(stands))), List.of(one())));
    }

    /** The days the file says something for that no row may show, added to {@link #SAID}; null where there are none. */
    @Nullable SqlDml.InsertSelect says(java.util.function.UnaryOperator<SqlSource> beside, SqlExpr number) {
        SqlDdl.CreateTable said = this.said;
        if (said == null || says == Says.CHANGES && deletes == null && !holds.joined()) {
            return null;
        }
        return says == Says.DAYS ? said(said, beside.apply(new SqlSource.Subselect(days(null), "d", null)), inner("d",
                "about"), inner("d", "at"), null, number) : said(said, beside.apply(file), about("s"), at(), holds.joined()
                        ? null : gone(), number);
    }

    /** The day {@code on} of {@code whom} each of {@code rows} is about, where {@code where}, added to {@code said} where it
     *  is not there. */
    private SqlDml.InsertSelect said(SqlDdl.CreateTable said, SqlSource rows, SqlExpr whom, SqlExpr on, @Nullable SqlExpr where,
            SqlExpr number) {
        SqlExpr there = new SqlExpr.Exists(select(read(said, "k"), and(ofThis(), and(EqSame.ofThePlansOwn(column("k", ABOUT),
                whom), EqSame.ofThePlansOwn(column("k", DAY), on))), List.of(one())));
        List<SqlSelect.Projection> values = List.of(plain(TABLE, text(name)), plain(ABOUT, whom), plain(DAY, on),
                plain(BATCH, number));
        return new SqlDml.InsertSelect(said.schema(), said.table(), said.quoting(), values.stream().map(
                SqlSelect.Projection::outputName).toList(), Set.of(), select(rows, where == null ? not(there)
                        : and(where, not(there)), values));
    }

    // ---- each row its own period

    /** News of one date, each row its own period. A row takes the place of what is kept on its date up to the next date
     *  known, which is where the kept one ends; where none is kept there, the next start or day said of its key. What was
     *  kept before its date goes on up to it, once, however many of the file's dates fall in it. */
    private SqlQuery each(SqlExpr lands) {
        SqlWith.Cte news = new SqlWith.Cte("news", news(lands), true);
        SqlExpr alone = SqlExpr.Call.of(SqlFn.IS_NULL, inner("n", "kept_from"));
        SqlSelect starts = select(read(kept, "t"), and(open(), after(kept(IngestWords.LAKE_FROM), earliest())), Stream.concat(
                keptKeys().stream(), Stream.of(plain("day", kept(IngestWords.LAKE_FROM)))).toList());
        SqlQuery known = starts;
        if (said != null) {
            known = SqlUnion.ofBranches(List.of(starts, saidOf(select(cte("news", "n"), alone, keys("n")))), true);
        }
        List<SqlExpr> each = Stream.concat(keyNames().map(k -> inner("n", k)), Stream.of(inner("n", "at"))).toList();
        SqlSelect next = select(new SqlSource.Join(cte("news", "n"), new SqlSource.Subselect(known, "k", null),
                SqlSource.Join.Kind.INNER, and(sameKeys("n", "k"), after(inner("k", "day"), inner("n", "at")))), alone,
                Stream.concat(Stream.concat(keyNames().map(k -> plain(k, inner("n", k))), Stream.of(plain("at", inner("n",
                        "at")))), Stream.of(plain("day", new SqlAgg.Reducer(SqlAgg.Fn.MIN, List.of(inner("k", "day")), false,
                                List.of())))).toList()).withGroupBy(each);
        SqlExpr until = SqlExpr.Call.of(SqlFn.LEAST, inner("n", "next"), SqlExpr.Call.of(SqlFn.COALESCE, inner("n",
                "kept_until"), inner("g", "day"), never()));
        SqlExpr changes = or(or(alone, SqlExpr.Call.of(SqlFn.LESS, inner("n", "kept_from"), inner("n", "at"))), or(
                not(EqSame.ofThePlansOwn(inner("n", "kept_digest"), inner("n", "digest"))), after(inner("n", "kept_until"),
                        inner("n", "next"))));
        SqlExpr starting = EqSame.ofThePlansOwn(inner("n", "kept_from"), inner("n", "at"));
        // a row marked deleted adds none, and closes the one that starts when it does
        SqlExpr landing = deletes == null ? changes : or(and(is(inner("n", "gone")), starting), and(not(is(inner("n",
                "gone"))), changes));
        SqlSelect told = select(new SqlSource.Join(cte("news", "n"), new SqlSource.Subselect(next, "g", null),
                SqlSource.Join.Kind.LEFT, and(sameKeys("n", "g"), EqSame.ofThePlansOwn(inner("g", "at"), inner("n", "at")))),
                landing, row("n", "c", "digest", inner("n", "at"), until, deletes == null ? new SqlExpr.IntLit(1)
                        : flag(not(is(inner("n", "gone")))), flag(starting)));
        SqlExpr before = SqlExpr.Call.of(SqlFn.LESS, inner("n", "kept_from"), inner("n", "at"));
        SqlExpr first = or(SqlExpr.Call.of(SqlFn.IS_NULL, inner("n", "prior")), SqlExpr.Call.of(SqlFn.LESS, inner("n", "prior"),
                inner("n", "kept_from")));
        SqlSelect left = select(cte("news", "n"), and(before, first), row("n", "k", "kept_digest", inner("n", "kept_from"),
                inner("n", "at"), new SqlExpr.IntLit(1), new SqlExpr.IntLit(1)));
        return SqlWith.prepend(List.of(news), SqlUnion.ofBranches(List.of(told, left), true));
    }

    /** Each of the file's rows with its date, the file's next and the one before of its key, beside the kept row that
     *  holds on its date. */
    private SqlSelect news(SqlExpr lands) {
        List<SqlExpr> keys = key.stream().map(k -> staged(k.name())).toList();
        List<SqlSelect.SortKey> byDate = List.of(SqlSelect.SortKey.asc(at()));
        List<SqlSelect.Projection> told = new ArrayList<>(ofTheFile());
        told.add(plain("next", SqlExpr.Call.of(SqlFn.COALESCE, new SqlExpr.WindowCall(new SqlAgg.ValueFn(SqlAgg.Fn.LEAD,
                List.of(at())), keys, byDate, null), never())));
        told.add(plain("prior", new SqlExpr.WindowCall(new SqlAgg.ValueFn(SqlAgg.Fn.LAG, List.of(at())), keys, byDate, null)));
        List<SqlSelect.Projection> values = new ArrayList<>(told.stream().map(p -> again(p, "f")).toList());
        for (int i = 0; i < own.size(); i++) {
            values.add(plain("k" + i, column("t", own.get(i))));
        }
        values.add(plain("kept_digest", kept(IngestWords.LAKE_DIGEST)));
        values.add(plain("kept_from", kept(IngestWords.LAKE_FROM)));
        values.add(plain("kept_until", kept(IngestWords.LAKE_THRU)));
        return select(new SqlSource.Join(new SqlSource.Subselect(select(file, lands, told), "f", null), read(kept, "t"),
                SqlSource.Join.Kind.LEFT, and(and(open(), after(kept(IngestWords.LAKE_THRU), earliest())), and(fromTheFile("f"),
                        covers(inner("f", "at"))))), null, values);
    }

    // ---- days on which nothing changed are one period

    /** News of one date, joined to what says the same beside it. Only the keys it changes are worked through: their rows,
     *  their days known and the news are put in order, each day is told by the last word on it, and a period goes from a
     *  day whose word differs from the day before to the next such day. */
    private SqlQuery joined(SqlExpr lands) {
        SqlDdl.CreateTable said = Objects.requireNonNull(this.said);
        List<SqlWith.Cte> all = new ArrayList<>();
        all.add(new SqlWith.Cte("news", news(lands), true));
        // the next day anything is known of each key, after each day the file tells
        SqlQuery known = SqlUnion.ofBranches(List.of(select(read(kept, "t"), and(open(), after(kept(IngestWords.LAKE_FROM),
                earliest())), Stream.concat(keptKeys().stream(), Stream.of(plain("day", kept(IngestWords.LAKE_FROM)))).toList()),
                saidOf(select(cte("news", "n"), null, keys("n")))), true);
        SqlExpr differs = or(SqlExpr.Call.of(SqlFn.IS_NULL, inner("n", "kept_from")), not(EqSame.ofThePlansOwn(inner("n",
                "kept_digest"), inner("n", "digest"))));
        SqlExpr changes = deletes == null ? differs : or(and(is(inner("n", "gone")), SqlExpr.Call.of(SqlFn.IS_NOT_NULL, inner(
                "n", "kept_from"))), and(not(is(inner("n", "gone"))), differs));
        SqlSelect next = select(new SqlSource.Join(cte("news", "n"), new SqlSource.Subselect(known, "k", null),
                SqlSource.Join.Kind.INNER, and(sameKeys("n", "k"), after(inner("k", "day"), inner("n", "at")))), changes,
                Stream.concat(Stream.concat(keyNames().map(k -> plain(k, inner("n", k))), Stream.of(plain("at", inner("n",
                        "at")))), Stream.of(plain("day", new SqlAgg.Reducer(SqlAgg.Fn.MIN, List.of(inner("k", "day")), false,
                                List.of())))).toList()).withGroupBy(Stream.concat(keyNames().map(k -> inner("n", k)), Stream.of(
                                        inner("n", "at"))).toList());
        SqlExpr until = SqlExpr.Call.of(SqlFn.LEAST, inner("n", "next"), SqlExpr.Call.of(SqlFn.COALESCE, inner("g", "day"),
                never()));
        all.add(new SqlWith.Cte("told", select(new SqlSource.Join(cte("news", "n"), new SqlSource.Subselect(next, "g", null),
                SqlSource.Join.Kind.LEFT, and(sameKeys("n", "g"), EqSame.ofThePlansOwn(inner("g", "at"), inner("n", "at")))),
                changes, Stream.concat(own("n", "c").stream(), Stream.of(plain("digest", inner("n", "digest")), plain("at",
                        inner("n", "at")), plain("until", until), plain("held", deletes == null ? new SqlExpr.IntLit(1)
                                : flag(not(is(inner("n", "gone"))))))).toList()), true));
        return periods(all);
    }

    /** What changes, of {@code all}, whose last is {@code told}: each key and day the news changes, whether the key is
     *  held from then on, and the day up to which nothing else is known. */
    private SqlQuery periods(List<SqlWith.Cte> all) {
        SqlSelect reach = select(cte("told", "n"), null, Stream.concat(keys("n").stream(), Stream.of(plain("least",
                new SqlAgg.Reducer(SqlAgg.Fn.MIN, List.of(inner("n", "at")), false, List.of())), plain("most",
                        new SqlAgg.Reducer(SqlAgg.Fn.MAX, List.of(inner("n", "until")), false, List.of())))).toList())
                .withGroupBy(keyNames().map(k -> inner("n", k)).toList());
        List<SqlSelect.Projection> keptRow = new ArrayList<>();
        for (int i = 0; i < own.size(); i++) {
            keptRow.add(plain("c" + i, column("t", own.get(i))));
        }
        keptRow.add(plain("digest", kept(IngestWords.LAKE_DIGEST)));
        keptRow.add(plain("kept_from", kept(IngestWords.LAKE_FROM)));
        keptRow.add(plain("kept_until", kept(IngestWords.LAKE_THRU)));
        all.add(new SqlWith.Cte("near", select(new SqlSource.Join(read(kept, "t"), new SqlSource.Subselect(reach, "r", null),
                SqlSource.Join.Kind.INNER, and(keptBeside("r"), and(SqlExpr.Call.of(SqlFn.GREATER_EQUAL, kept(
                        IngestWords.LAKE_THRU), inner("r", "least")), SqlExpr.Call.of(SqlFn.LESS_EQUAL, kept(
                                IngestWords.LAKE_FROM), inner("r", "most"))))), and(open(), SqlExpr.Call.of(SqlFn.GREATER_EQUAL,
                                        kept(IngestWords.LAKE_THRU), earliest())), keptRow), true));
        // every day something begins or ends, by whose word: the news, what goes on after it, a kept start, a kept end, and
        // where the news stops with nothing kept after it
        List<SqlQuery> words = List.of(
                word("told", null, null, inner("n", "at"), inner("n", "held"), 0),
                word("near", "told", and(SqlExpr.Call.of(SqlFn.LESS, inner("n", "kept_from"), inner("w", "until")), after(
                        inner("n", "kept_until"), inner("w", "until"))), inner("w", "until"), new SqlExpr.IntLit(1), 1),
                word("near", null, null, inner("n", "kept_from"), new SqlExpr.IntLit(1), 2),
                word("near", null, SqlExpr.Call.of(SqlFn.LESS, inner("n", "kept_until"), never()), inner("n", "kept_until"),
                        new SqlExpr.IntLit(0), 3),
                word("told", null, SqlExpr.Call.of(SqlFn.LESS, inner("n", "until"), never()), inner("n", "until"),
                        new SqlExpr.IntLit(0), 4));
        List<SqlExpr> keys = keyNames().map(k -> inner("e", k)).toList();
        List<SqlExpr> aDay = Stream.concat(keys.stream(), Stream.of(inner("e", "at"))).toList();
        List<SqlSelect.Projection> days = new ArrayList<>(own("e", "c"));
        for (String c : List.of("digest", "at", "held")) {
            days.add(plain(c, inner("e", c)));
        }
        days.add(plain("place", new SqlExpr.WindowCall(new SqlAgg.RankingFn(SqlAgg.Fn.ROW_NUMBER, List.of()), aDay, List.of(
                SqlSelect.SortKey.asc(inner("e", "rank"))), null)));
        for (String c : List.of("was_until", "was_digest")) {
            days.add(plain(c, new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.MAX, List.of(inner("e", c)), false, List.of()),
                    aDay, List.of(), null)));
        }
        SqlSelect ranked = select(new SqlSource.Subselect(SqlUnion.ofBranches(words, true), "e", null), null, days);
        List<SqlExpr> dKeys = keyNames().map(k -> inner("d", k)).toList();
        List<SqlSelect.SortKey> inOrder = List.of(SqlSelect.SortKey.asc(inner("d", "at")));
        List<SqlSelect.Projection> beside = new ArrayList<>(own("d", "c"));
        for (String c : List.of("digest", "at", "held", "was_until", "was_digest")) {
            beside.add(plain(c, inner("d", c)));
        }
        for (String c : List.of("held", "digest")) {
            beside.add(plain("before_" + c, new SqlExpr.WindowCall(new SqlAgg.ValueFn(SqlAgg.Fn.LAG, List.of(inner("d", c))),
                    dKeys, inOrder, null)));
        }
        SqlSelect ordered = select(new SqlSource.Subselect(ranked, "d", null), EqSame.ofThePlansOwn(inner("d", "place"),
                new SqlExpr.IntLit(1)), beside);
        SqlExpr stillNone = and(not(is(inner("d", "held"))), EqSame.ofThePlansOwn(inner("d", "before_held"),
                new SqlExpr.IntLit(0)));
        SqlExpr goesOn = !holds.joined() ? stillNone : or(and(is(inner("d", "held")), and(is(inner("d", "before_held")),
                EqSame.ofThePlansOwn(inner("d", "digest"), inner("d", "before_digest")))), stillNone);
        SqlExpr begins = new SqlExpr.Case(List.of(new SqlExpr.Case.When(goesOn, new SqlExpr.IntLit(0))), new SqlExpr.IntLit(1),
                SqlExpr.Reason.OPERATOR);
        List<SqlSelect.Projection> marked = new ArrayList<>(own("d", "c"));
        for (String c : List.of("digest", "at", "held", "was_until", "was_digest")) {
            marked.add(plain(c, inner("d", c)));
        }
        marked.add(plain("begins", begins));
        SqlSelect begun = select(new SqlSource.Subselect(ordered, "d", null), null, marked);
        List<SqlSelect.Projection> periods = new ArrayList<>(marked.stream().map(p -> again(p, "d")).toList());
        periods.add(plain("until", SqlExpr.Call.of(SqlFn.COALESCE, new SqlExpr.WindowCall(new SqlAgg.Reducer(SqlAgg.Fn.MIN,
                List.of(new SqlExpr.Case(List.of(new SqlExpr.Case.When(is(inner("d", "begins")), inner("d", "at"))), null,
                        SqlExpr.Reason.OPERATOR)), false, List.of()), dKeys, inOrder, new SqlExpr.WindowCall.Frame(
                                SqlExpr.WindowCall.Frame.Kind.ROWS, new SqlExpr.WindowCall.Frame.Bound.Following(
                                        SqlExpr.WindowCall.Frame.Bound.Offset.of(1)),
                                new SqlExpr.WindowCall.Frame.Bound.UnboundedFollowing())), never())));
        SqlSource timeline = new SqlSource.Subselect(select(new SqlSource.Subselect(begun, "d", null), null, periods), "n", null);
        SqlExpr isRow = and(is(inner("n", "held")), is(inner("n", "begins")));
        SqlExpr was = SqlExpr.Call.of(SqlFn.IS_NOT_NULL, inner("n", "was_until"));
        SqlExpr asItWas = and(isRow, and(was, and(EqSame.ofThePlansOwn(inner("n", "was_digest"), inner("n", "digest")),
                EqSame.ofThePlansOwn(inner("n", "was_until"), inner("n", "until")))));
        SqlExpr stays = new SqlExpr.Case(List.of(new SqlExpr.Case.When(asItWas, new SqlExpr.IntLit(1))), new SqlExpr.IntLit(0),
                SqlExpr.Reason.OPERATOR);
        return SqlWith.prepend(all, select(timeline, and(not(is(stays)), or(isRow, was)), row("n", "c", "digest", inner("n", "at"),
                inner("n", "until"), flag(isRow), flag(was))));
    }

    /** Each row of {@code of}, beside those of {@code beside} of its key where {@code where}, as a word on the day {@code
     *  at}: whether its key is {@code held} from then on. The lower the {@code rank}, the later the word. */
    private SqlSelect word(String of, @Nullable String beside, @Nullable SqlExpr where, SqlExpr at, SqlExpr held, int rank) {
        SqlSource rows = beside == null ? cte(of, "n") : new SqlSource.Join(cte(of, "n"), cte(beside, "w"),
                SqlSource.Join.Kind.INNER, and(sameKeys("n", "w"), Objects.requireNonNull(where)));
        List<SqlSelect.Projection> values = new ArrayList<>(own("n", "c"));
        values.add(plain("digest", inner("n", "digest")));
        values.add(plain("at", at));
        values.add(plain("held", held));
        values.add(plain("rank", new SqlExpr.IntLit(rank)));
        boolean start = rank == 2;
        values.add(plain("was_until", start ? inner("n", "kept_until") : none(SqlType.Scalar.TIMESTAMP)));
        values.add(plain("was_digest", start ? inner("n", "digest") : none(SqlType.Scalar.VARCHAR)));
        return select(rows, beside == null ? where : null, values);
    }

    // ---- everything that holds on a day

    /** The days the file is of, each with the partition it is of ({@code p0}, and its digest): its rows' own, or the one
     *  its delivery says, which a file with no rows is of too. */
    private SqlSelect days(@Nullable SqlExpr lands) {
        List<SqlSelect.Projection> values = new ArrayList<>();
        for (int i = 0; i < scope.size(); i++) {
            values.add(plain("p" + i, staged(scope.get(i).name())));
        }
        values.add(plain("about", scope.isEmpty() ? SqlExpr.Call.of(SqlFn.MD5, text("")) : keyDigest(scope.stream().map(c ->
                staged(c.name())).toList())));
        values.add(plain("at", at()));
        return day != null && scope.isEmpty() ? select(new SqlSource.Dual(), lands, values)
                : select(file, lands, values).withDistinct();
    }

    /** The kept rows {@code t} that hold on one of the file's days {@code d}, in its partition. */
    SqlSource holding() {
        return new SqlSource.Join(read(kept, "t"), new SqlSource.Subselect(days(null), "d", null), SqlSource.Join.Kind.INNER,
                keptInItsPartition(and(and(open(), covers(inner("d", "at"))), after(kept(IngestWords.LAKE_THRU),
                        earliest()))));
    }

    /** {@code where}, of a row whose columns {@code of} gives, which is in the partition the day {@code d} is of. */
    private SqlExpr inItsPartition(java.util.function.Function<SqlDdl.Column, SqlExpr> of, SqlExpr where) {
        SqlExpr all = where;
        for (int i = 0; i < scope.size(); i++) {
            all = and(all, EqSame.ofThePlansOwn(of.apply(scope.get(i)), inner("d", "p" + i)));
        }
        return all;
    }

    private SqlExpr keptInItsPartition(SqlExpr where) {
        return inItsPartition(c -> column("t", c), where);
    }

    /** All that holds on each of its days, up to the next one a file was landed for. A key is changed where its row is
     *  another than the one kept on that day, is new, or is not in the file. */
    private SqlQuery ofDays(SqlExpr lands) {
        List<SqlWith.Cte> all = new ArrayList<>();
        all.add(new SqlWith.Cte("day", days(lands), true));
        SqlSelect known = select(read(Objects.requireNonNull(said), "k"), and(ofThis(), after(column("k", DAY), earliest())),
                List.of(plain("about", column("k", ABOUT)), plain("at", column("k", DAY))));
        SqlQuery next = SqlUnion.ofBranches(List.of(select(cte("day", "d"), null, List.of(plain("about", inner("d", "about")),
                plain("at", inner("d", "at")))), known), true);
        List<SqlSelect.Projection> day = new ArrayList<>();
        for (int i = 0; i < scope.size(); i++) {
            day.add(plain("p" + i, inner("d", "p" + i)));
        }
        day.add(plain("at", inner("d", "at")));
        List<SqlExpr> each = Stream.concat(day.stream().map(SqlSelect.Projection::expr), Stream.of(inner("d", "about"))).toList();
        day.add(plain("until", SqlExpr.Call.of(SqlFn.COALESCE, new SqlAgg.Reducer(SqlAgg.Fn.MIN, List.of(inner("k", "at")),
                false, List.of()), never())));
        all.add(new SqlWith.Cte("days", select(new SqlSource.Join(cte("day", "d"), new SqlSource.Subselect(next, "k", null),
                SqlSource.Join.Kind.LEFT, and(EqSame.ofThePlansOwn(inner("k", "about"), inner("d", "about")), after(inner("k",
                        "at"), inner("d", "at")))), null, day).withGroupBy(each), true));
        List<SqlSelect.Projection> filed = new ArrayList<>(ofTheFile());
        filed.add(plain("until", inner("d", "until")));
        SqlSelect its = select(new SqlSource.Join(file, cte("days", "d"), SqlSource.Join.Kind.INNER, inItsPartition(c ->
                staged(c.name()), EqSame.ofThePlansOwn(inner("d", "at"), at()))), null, filed);
        List<SqlSelect.Projection> stood = new ArrayList<>(keptKeys());
        stood.add(plain("digest", kept(IngestWords.LAKE_DIGEST)));
        stood.add(plain("kept_from", kept(IngestWords.LAKE_FROM)));
        stood.add(plain("at", inner("d", "at")));
        stood.add(plain("until", inner("d", "until")));
        SqlSelect stands = select(new SqlSource.Join(read(kept, "t"), cte("days", "d"), SqlSource.Join.Kind.INNER,
                keptInItsPartition(covers(inner("d", "at")))), and(open(), after(kept(IngestWords.LAKE_THRU), earliest())), stood);
        SqlExpr none = SqlExpr.Call.of(SqlFn.IS_NULL, inner("n", "at"));
        SqlExpr differs = or(or(none, SqlExpr.Call.of(SqlFn.IS_NULL, inner("k", "at"))), not(EqSame.ofThePlansOwn(inner("n",
                "digest"), inner("k", "digest"))));
        if (!holds.joined()) {
            differs = or(differs, SqlExpr.Call.of(SqlFn.LESS, inner("k", "kept_from"), inner("k", "at")));
        }
        List<SqlSelect.Projection> told = new ArrayList<>();
        List<String> keys = keyNames().toList();
        for (int i = 0; i < own.size(); i++) {
            String c = "c" + i;
            told.add(plain(c, keys.contains(c) ? either(c) : inner("n", c)));
        }
        told.add(plain("digest", inner("n", "digest")));
        told.add(plain("at", either("at")));
        told.add(plain("until", either("until")));
        told.add(plain("held", flag(not(none))));
        all.add(new SqlWith.Cte("told", select(new SqlSource.Join(new SqlSource.Subselect(its, "n", null),
                new SqlSource.Subselect(stands, "k", null), SqlSource.Join.Kind.FULL, and(sameKeys("n", "k"),
                        EqSame.ofThePlansOwn(inner("n", "at"), inner("k", "at")))), differs, told), true));
        return periods(all);
    }

    /** What the file says of a column that is never empty, or else what is kept of it. */
    private static SqlExpr either(String column) {
        return SqlExpr.Call.of(SqlFn.COALESCE, inner("n", column), inner("k", column));
    }

    // ---- everything, on every day

    /** The periods the file says, as {@code n}: each row up to its key's next, days on which nothing changed joined where
     *  they are, or to the end it gives. */
    SqlSource periodsOfTheFile(@Nullable SqlExpr lands) {
        List<SqlSelect.Projection> filed = new ArrayList<>(ofTheFile());
        if (holds.thru() != null) {
            filed.add(plain("until", until()));
        } else if (holds.joined()) {
            filed.add(plain("prior", new SqlExpr.WindowCall(new SqlAgg.ValueFn(SqlAgg.Fn.LAG, List.of(staged(
                    IngestWords.LAKE_DIGEST))), key.stream().map(k -> staged(k.name())).toList(), List.of(SqlSelect.SortKey.asc(
                            at())), null)));
        }
        SqlSource its = new SqlSource.Subselect(select(file, lands, filed), "n", null);
        if (holds.thru() == null) {
            List<SqlSelect.Projection> values = new ArrayList<>(ofTheFile().stream().map(p -> again(p, "n")).toList());
            values.add(plain("until", SqlExpr.Call.of(SqlFn.COALESCE, new SqlExpr.WindowCall(new SqlAgg.ValueFn(SqlAgg.Fn.LEAD,
                    List.of(inner("n", "at"))), keyNames().map(k -> inner("n", k)).toList(), List.of(SqlSelect.SortKey.asc(
                            inner("n", "at"))), null), never())));
            its = new SqlSource.Subselect(select(its, holds.joined() ? or(SqlExpr.Call.of(SqlFn.IS_NULL, inner("n", "prior")),
                    not(EqSame.ofThePlansOwn(inner("n", "prior"), inner("n", "digest")))) : null, values), "n", null);
        }
        return its;
    }

    /** The whole of each partition the file has a row of, or of the table: each row up to its key's next, or to the end it
     *  gives. What is kept there and is not in the file just as it is, is closed. */
    private SqlSelect everything(@Nullable SqlExpr lands) {
        SqlSource its = periodsOfTheFile(lands);
        List<SqlSelect.Projection> stood = new ArrayList<>();
        for (int i = 0; i < own.size(); i++) {
            stood.add(plain("c" + i, column("t", own.get(i))));
        }
        stood.add(plain("digest", kept(IngestWords.LAKE_DIGEST)));
        stood.add(plain("at", kept(IngestWords.LAKE_FROM)));
        stood.add(plain("until", kept(IngestWords.LAKE_THRU)));
        SqlExpr where = lands == null ? open() : and(open(), lands);
        SqlSelect stands = select(read(kept, "t"), scope.isEmpty() ? where : and(where, new SqlExpr.Exists(select(file, same(
                scope, "s", "t"), List.of(one())))), stood);
        SqlExpr isNew = SqlExpr.Call.of(SqlFn.IS_NULL, inner("k", "at"));
        SqlExpr isGone = SqlExpr.Call.of(SqlFn.IS_NULL, inner("n", "at"));
        List<SqlSelect.Projection> values = new ArrayList<>();
        List<String> keys = keyNames().toList();
        for (int i = 0; i < own.size(); i++) {
            // of a row that is gone its key alone is asked; an empty value of the file's is one
            String c = "c" + i;
            values.add(plain(c, keys.contains(c) ? either(c) : inner("n", c)));
        }
        values.add(plain("digest", either("digest")));
        values.add(plain("starts", either("at")));
        values.add(plain("ends", either("until")));
        values.add(plain("adds", flag(not(isGone))));
        values.add(plain("closes", flag(not(isNew))));
        return select(new SqlSource.Join(its, new SqlSource.Subselect(stands, "k", null), SqlSource.Join.Kind.FULL, and(sameKeys(
                "n", "k"), EqSame.ofThePlansOwn(inner("n", "at"), inner("k", "at")))), or(or(isNew, isGone), or(not(
                        EqSame.ofThePlansOwn(inner("n", "digest"), inner("k", "digest"))), not(EqSame.ofThePlansOwn(inner("n",
                                "until"), inner("k", "until"))))), values);
    }

    // ---- both dates given

    /** Each row is the period it says, in place of the kept one of its key that starts when it does. */
    private SqlQuery asWritten(SqlExpr lands) {
        List<SqlSelect.Projection> told = new ArrayList<>(ofTheFile());
        told.add(plain("until", until()));
        SqlExpr alone = SqlExpr.Call.of(SqlFn.IS_NULL, kept(IngestWords.LAKE_FROM));
        SqlExpr differs = not(isJust(inner("n", "digest"), inner("n", "until")));
        SqlExpr changes = deletes == null ? or(alone, differs) : or(and(is(inner("n", "gone")), not(alone)), and(not(is(inner(
                "n", "gone"))), or(alone, differs)));
        return select(new SqlSource.Join(new SqlSource.Subselect(select(file, lands, told), "n", null), read(kept, "t"),
                SqlSource.Join.Kind.LEFT, and(and(open(), fromTheFile("n")), and(EqSame.ofThePlansOwn(kept(IngestWords.LAKE_FROM),
                        inner("n", "at")), after(kept(IngestWords.LAKE_THRU), earliest())))), changes, row("n", "c", "digest",
                                inner("n", "at"), inner("n", "until"), deletes == null ? new SqlExpr.IntLit(1) : flag(not(is(
                                        inner("n", "gone")))), flag(not(alone))));
    }

    /** The kept row {@code t}, which has a row's key and start, is just as that row says. */
    private static SqlExpr isJust(SqlExpr digest, SqlExpr until) {
        return and(EqSame.ofThePlansOwn(kept(IngestWords.LAKE_DIGEST), digest), EqSame.ofThePlansOwn(kept(
                IngestWords.LAKE_THRU), until));
    }

    /** The end a row of the file gives: none where it is empty or a date the file writes for none. */
    private SqlExpr until() {
        SqlExpr thru = new SqlExpr.Cast(staged(Objects.requireNonNull(holds.thru())), SqlType.Scalar.TIMESTAMP,
                SqlExpr.Reason.CARRIER);
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(SqlExpr.Call.of(SqlFn.LESS, thru, midnight(holds.never())), thru)),
                never(), SqlExpr.Reason.OPERATOR);
    }

    // ---- the pieces

    /** The file's own columns, its digest, its date and whether a row is marked deleted. */
    private List<SqlSelect.Projection> ofTheFile() {
        List<SqlSelect.Projection> told = new ArrayList<>();
        for (int i = 0; i < own.size(); i++) {
            told.add(plain("c" + i, staged(own.get(i).name())));
        }
        told.add(plain("digest", staged(IngestWords.LAKE_DIGEST)));
        told.add(plain("at", at()));
        if (deletes != null) {
            told.add(plain("gone", flag(gone())));
        }
        return told;
    }

    /** The date a row of the file starts on: its own, or its delivery's. */
    private SqlExpr at() {
        return day != null ? midnight(day) : new SqlExpr.Cast(staged(holds.from()), SqlType.Scalar.TIMESTAMP,
                SqlExpr.Reason.CARRIER);
    }

    /** The file's earliest date: a kept row that ended by then is none of its. */
    private SqlExpr earliest() {
        return day != null ? midnight(day) : began != null ? began : new SqlExpr.ScalarSubquery(begins(file));
    }

    /** The earliest date of {@code rows}, as {@code s}. */
    SqlSelect begins(SqlSource rows) {
        return select(rows, null, List.of(value("day", SqlType.Scalar.TIMESTAMP, new SqlAgg.Reducer(SqlAgg.Fn.MIN, List.of(
                at()), false, List.of()))));
    }

    private SqlExpr gone() {
        return HistoryPlanner.Batch.marked(Objects.requireNonNull(deletes));
    }

    private static SqlExpr midnight(String day) {
        return new SqlExpr.TimestampLit(day + "T00:00:00");
    }

    private static SqlExpr never() {
        return new SqlExpr.TimestampLit(IngestDefinition.NO_END);
    }

    private static SqlExpr none(SqlType type) {
        return new SqlExpr.Cast(new SqlExpr.NullLit(), type, SqlExpr.Reason.CARRIER);
    }

    /** The kept row {@code t} is one no batch has closed. */
    private static SqlExpr open() {
        return HistoryPlanner.Batch.open();
    }

    private static SqlExpr kept(String column) {
        return column("t", column);
    }

    /** The kept row {@code t} holds {@code on} a date. */
    private static SqlExpr covers(SqlExpr on) {
        return and(SqlExpr.Call.of(SqlFn.LESS_EQUAL, kept(IngestWords.LAKE_FROM), on), after(kept(IngestWords.LAKE_THRU), on));
    }

    /** The kept row {@code t} is one the file may change: any, where it says everything; or one that holds on its earliest
     *  date or after, or ends then, where what the file says may go on from it. */
    private SqlExpr reaches() {
        return says == Says.EVERYTHING ? new SqlExpr.BoolLit(true) : SqlExpr.Call.of(holds.joined() ? SqlFn.GREATER_EQUAL
                : SqlFn.GREATER, kept(IngestWords.LAKE_THRU), earliest());
    }

    private static SqlExpr digests(String alias) {
        return EqSame.ofThePlansOwn(column(alias, IngestWords.LAKE_DIGEST), staged(IngestWords.LAKE_DIGEST));
    }

    private static SqlExpr after(SqlExpr a, SqlExpr b) {
        return SqlExpr.Call.of(SqlFn.GREATER, a, b);
    }

    /** The days said of the keys of {@code of}, each with its key, after the file's earliest. */
    private SqlSelect saidOf(SqlSelect of) {
        SqlSource keys = new SqlSource.Subselect(of.withDistinct(), "u", null);
        SqlExpr its = keyDigest(keyNames().map(k -> inner("u", k)).toList());
        return select(new SqlSource.Join(keys, read(Objects.requireNonNull(said), "k"), SqlSource.Join.Kind.INNER, and(ofThis(),
                and(EqSame.ofThePlansOwn(column("k", ABOUT), its), after(column("k", DAY), earliest())))), null, Stream.concat(
                        keyNames().map(k -> plain(k, inner("u", k))), Stream.of(plain("day", column("k", DAY)))).toList());
    }

    private SqlExpr ofThis() {
        return EqSame.ofThePlansOwn(column("k", TABLE), text(name));
    }

    private SqlExpr about(String alias) {
        return keyDigest(key.stream().map(k -> (SqlExpr) SqlExpr.Column.physical(alias, k.name(), true)).toList());
    }

    /** One text for one key: each value's length before it, so that no two keys are written alike. */
    private static SqlExpr keyDigest(List<SqlExpr> key) {
        List<SqlExpr> parts = new ArrayList<>();
        for (SqlExpr k : key) {
            SqlExpr said = new SqlExpr.Cast(k, SqlType.Scalar.VARCHAR, SqlExpr.Reason.OPERATOR);
            parts.add(new SqlExpr.Cast(SqlExpr.Call.of(SqlFn.LENGTH, said), SqlType.Scalar.VARCHAR, SqlExpr.Reason.OPERATOR));
            parts.add(text(":"));
            parts.add(said);
        }
        return SqlExpr.Call.of(SqlFn.MD5, SqlExpr.Call.of(SqlFn.CONCAT, parts.toArray(SqlExpr[]::new)));
    }

    /** The names a key's columns have among a query's own ({@code c0}): their places among the dataset's. */
    private Stream<String> keyNames() {
        return key.stream().map(k -> "c" + own.indexOf(k));
    }

    private List<SqlSelect.Projection> keys(String alias) {
        return keyNames().map(k -> plain(k, inner(alias, k))).toList();
    }

    private List<SqlSelect.Projection> keptKeys() {
        return key.stream().map(k -> plain("c" + own.indexOf(k), column("t", k))).toList();
    }

    private SqlExpr sameKeys(String a, String b) {
        return keyNames().map(k -> EqSame.ofThePlansOwn(inner(a, k), inner(b, k))).reduce(HistoryPlanner.Batch::and)
                .orElseThrow();
    }

    /** The kept row {@code t} has the key of the file's row {@code alias}. */
    private SqlExpr fromTheFile(String alias) {
        return keptBeside(alias);
    }

    private SqlExpr keptBeside(String alias) {
        return key.stream().map(k -> EqSame.ofThePlansOwn(inner(alias, "c" + own.indexOf(k)), column("t", k))).reduce(
                HistoryPlanner.Batch::and).orElseThrow();
    }

    /** The staged row {@code a}, whose columns are named as they are written, and the kept row {@code b} have one key. */
    private static SqlExpr same(List<SqlDdl.Column> key, String a, String b) {
        return key.stream().map(k -> EqSame.ofThePlansOwn(SqlExpr.Column.physical(a, k.name(), true), column(b, k))).reduce(
                HistoryPlanner.Batch::and).orElseThrow();
    }

    private List<SqlSelect.Projection> own(String alias, String prefix) {
        List<SqlSelect.Projection> all = new ArrayList<>();
        for (int i = 0; i < own.size(); i++) {
            all.add(plain("c" + i, inner(alias, prefix + i)));
        }
        return all;
    }

    /** A row of {@link #changed}. */
    private List<SqlSelect.Projection> row(String alias, String prefix, String digest, SqlExpr from, SqlExpr thru, SqlExpr adds,
            SqlExpr closes) {
        List<SqlSelect.Projection> all = new ArrayList<>(own(alias, prefix));
        all.add(plain("digest", inner(alias, digest)));
        all.add(plain("starts", from));
        all.add(plain("ends", thru));
        all.add(plain("adds", adds));
        all.add(plain("closes", closes));
        return all;
    }

    private static SqlSource cte(String name, String alias) {
        return new SqlSource.Cte(name, alias, List.<OutputCol>of());
    }

    private static SqlExpr changes(String alias, String column) {
        return SqlExpr.Column.physical(alias, column, true);
    }

    private static SqlExpr column(String alias, SqlDdl.Column c) {
        return SqlExpr.Column.physical(alias, c.name(), c.declaredQuoted());
    }

    private static SqlExpr column(String alias, String name) {
        return SqlExpr.Column.physical(alias, name);
    }

    private static SqlSelect.Projection plain(String name, SqlExpr value) {
        return new SqlSelect.Projection(value, name, null);
    }

    /** {@code p}, a column of the query {@code of}, by the name it has there. */
    private static SqlSelect.Projection again(SqlSelect.Projection p, String of) {
        String name = Objects.requireNonNull(p.outputName());
        return plain(name, inner(of, name));
    }

    private static SqlDdl.ColumnType plain(SqlDdl.ColumnType.Kind kind) {
        return new SqlDdl.ColumnType.Plain(kind);
    }

    private static SqlExpr is(SqlExpr flag) {
        return EqSame.ofThePlansOwn(flag, new SqlExpr.IntLit(1));
    }

    private static SqlExpr flag(SqlExpr where) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(where, new SqlExpr.IntLit(1))), new SqlExpr.IntLit(0),
                SqlExpr.Reason.OPERATOR);
    }

    private static Set<String> quoted(SqlDdl.CreateTable table) {
        return quoted(table.columns());
    }

    private static Set<String> quoted(List<SqlDdl.Column> columns) {
        return new LinkedHashSet<>(columns.stream().filter(SqlDdl.Column::declaredQuoted).map(SqlDdl.Column::name).toList());
    }
}
