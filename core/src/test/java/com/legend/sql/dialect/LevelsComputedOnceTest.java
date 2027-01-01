// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlAgg;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlRewriter;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlSource.Join.Kind;
import com.legend.sql.SqlType;
import com.legend.sql.SqlUnion;
import com.legend.sql.SqlWith;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which levels a statement for Snowflake computes once ({@link LevelsComputedOnce}), and which it leaves to the
 * database. The answers are the cloud lane's: only Snowflake runs this form.
 */
class LevelsComputedOnceTest {

    private static final SqlSource.Table T = table("T", "t0");

    private static SqlSource.Table table(String name, String alias) {
        return new SqlSource.Table(name, alias, List.of(), false, Map.of(), NameQuoting.BARE);
    }

    private static SqlExpr col(String table, String name) {
        return SqlExpr.Column.derived(table, name);
    }

    /** {@code e} beside {@code others} ones: {@code others + 1} nodes more. */
    private static SqlExpr greatest(SqlExpr e, int others) {
        List<SqlExpr> args = new ArrayList<>(Collections.nCopies(others, new SqlExpr.IntLit(1)));
        args.add(0, e);
        return SqlExpr.Call.of(SqlFn.GREATEST, args.toArray(new SqlExpr[0]));
    }

    private static SqlExpr squared(String table, String name) {
        return SqlExpr.Call.of(SqlFn.TIMES, col(table, name), col(table, name));
    }

    private static SqlExpr plus(SqlExpr a, SqlExpr b) {
        return SqlExpr.Call.of(SqlFn.PLUS, a, b);
    }

    private static SqlAgg.Reducer sum(SqlExpr e) {
        return new SqlAgg.Reducer(SqlAgg.Fn.SUM, List.of(e), false, List.of());
    }

    private static SqlExpr equal(SqlExpr a, SqlExpr b) {
        return SqlExpr.Call.of(SqlFn.EQUAL, a, b);
    }

    private static SqlSelect.Projection as(SqlExpr e, String name) {
        return new SqlSelect.Projection(e, name, new OutputCol(name, SqlType.Scalar.DOUBLE, true));
    }

    private static SqlSelect select(SqlSource from, SqlSelect.Projection... ps) {
        return SqlSelect.starOf(from).withProjections(List.of(ps));
    }

    private static SqlSource level(SqlQuery q, String alias) {
        return new SqlSource.Subselect(q, alias, null);
    }

    private static SqlSource join(SqlSource left, SqlSource right, Kind kind, SqlExpr on) {
        return new SqlSource.Join(left, right, kind, on);
    }

    /** A level whose {@code v} is {@code nodes} nodes, {@code k} beside it. */
    private static SqlSelect computed(int nodes) {
        return select(T, as(greatest(col("t0", "X"), nodes - 2), "v"), as(col("t0", "K"), "k"));
    }

    /** {@code level}'s column {@code v} read twice, and its {@code k}. */
    private static SqlSelect read(SqlSource level) {
        return select(level, as(squared(level.alias(), "v"), "y"), as(col(level.alias(), "k"), "k"));
    }

    private static LevelsComputedOnce pass() {
        return new LevelsComputedOnce(n -> n.toUpperCase(java.util.Locale.ROOT));
    }

    /** The aliases of the levels {@code q} computes once. */
    private static List<String> once(SqlQuery q) {
        List<String> aliases = new ArrayList<>();
        new SqlRewriter() {
            @Override
            protected SqlSource source(SqlSource s) {
                if (s instanceof SqlSource.Unpivot up) {
                    aliases.add(up.alias());
                }
                return s;
            }
        }.rewrite(pass().rewriteRoot(q));
        return aliases;
    }

    // ── how a level is kept apart ──

    /** Without INCLUDE NULLS an outer join that pads the level's rows fails, or answers wrong. */
    @Test
    void aLevelReadTwiceCarriesAConstantAndTheConstantIsUnpivoted() {
        String sql = new Snowflake().render(select(level(computed(600), "t1"), as(squared("t1", "v"), "y")));
        assertTrue(sql.startsWith("SELECT \"t1\".\"v\" * \"t1\".\"v\" AS \"y\"\nFROM (\n  SELECT 1 AS \"__d\", "), sql);
        assertTrue(sql.endsWith(" AS \"v\"\n  FROM \"T\" AS \"t0\"\n)"
                + " UNPIVOT INCLUDE NULLS (\"__o\" FOR \"__c\" IN (\"__d\")) AS \"t1\""), sql);
    }

    @Test
    void aSmallStatementIsLeftAsItIs() {
        SqlSelect q = select(level(computed(300), "t1"), as(squared("t1", "v"), "y"));
        assertSame(q, pass().rewriteRoot(q), "299 nodes more");
        assertEquals(List.of("t1"), once(select(level(computed(301), "t1"), as(squared("t1", "v"), "y"))));
    }

    @Test
    void onlyALevelThatAddsMuchIsComputedOnce() {
        assertEquals(List.of(), once(select(level(computed(600), "t1"), as(col("t1", "v"), "y"))), "read once");
        SqlSelect small = select(level(computed(10), "t1"), as(squared("t1", "v"), "w"));
        SqlSelect large = select(level(small, "t2"), as(greatest(squared("t2", "w"), 600), "u"));
        assertEquals(List.of("t3"), once(select(level(large, "t3"), as(squared("t3", "u"), "y"))));
    }

    /** What a level holds it computes: a column nobody reads was never computed, and could raise. */
    @Test
    void aColumnNobodyReadsIsNotComputed() {
        SqlSelect inner = select(T, as(greatest(col("t0", "X"), 600), "v"), as(greatest(col("t0", "X"), 7), "unread"));
        SqlSelect.Projection y = as(squared("t1", "v"), "y");
        String sql = new Snowflake().render(select(level(inner, "t1"), y));
        assertTrue(sql.contains(") UNPIVOT ") && !sql.contains("unread"), sql);
        SqlQuery union = new SqlUnion(List.of(inner, inner), true, inner.outputs());
        String above = new Snowflake().render(select(level(union, "t1"), y));
        assertTrue(above.contains("SELECT 1 AS \"__d\", \"t1\".\"v\" AS \"v\"\n") && above.contains(" AS \"unread\""),
                "a union's columns go by position: a level above it lists what is read\n" + above);
        String distinct = new Snowflake().render(select(level(inner.withDistinct(), "t1"), y));
        assertTrue(distinct.contains("SELECT DISTINCT 1 AS \"__d\"") && distinct.contains(" AS \"unread\""),
                "a distinct row is all its columns\n" + distinct);
    }

    @Test
    void aStarIsWrittenOutWhereItsColumnsAreKnown() {
        SqlSource.Table bare = new SqlSource.Table("P", "t0", List.of(
                new OutputCol("day", SqlType.Scalar.DATE, true, OutputCol.Origin.PHYSICAL),
                new OutputCol("Close", SqlType.Scalar.DOUBLE, true, OutputCol.Origin.PHYSICAL_QUOTED)),
                false, Map.of(), NameQuoting.BARE);
        SqlSource computed = level(select(level(SqlSelect.starOf(bare), "t1"),
                as(greatest(SqlExpr.Column.of("t1", "Close", SqlType.Scalar.DOUBLE, true,
                        OutputCol.Origin.PHYSICAL_QUOTED), 600), "v"),
                as(SqlExpr.Column.of("t1", "day", SqlType.Scalar.DATE, true, OutputCol.Origin.PHYSICAL), "d")), "t2");
        String sql = new Snowflake().render(select(computed, as(squared("t2", "v"), "y"), as(col("t2", "d"), "d")));
        assertTrue(sql.contains("SELECT \"t0\".\"DAY\" AS \"DAY\", \"t0\".\"Close\" AS \"Close\"\n"), sql);
        assertTrue(sql.contains("\"t1\".\"DAY\" AS \"d\""), sql);
        SqlSelect unsaid = select(new SqlSource.Join(level(computed(600), "t1"), level(SqlSelect.starOf(T), "t2"),
                Kind.CROSS, null), as(squared("t1", "v"), "y"), as(col("t2", "Z"), "z"));
        assertSame(unsaid, pass().rewriteRoot(unsaid), "a star over a table that does not say its columns");
    }

    /** A pass may write a level's column with no output: the level then says fewer columns than it has. */
    @Test
    void aLevelThatSaysSomeOfItsColumnsIsNotWrittenOut() {
        SqlSelect.Projection z = new SqlSelect.Projection(col("t0", "Z"), null, null);
        SqlSource partly = level(select(T, z, as(col("t0", "K"), "k")), "t2");
        SqlSource large = level(computed(600), "t1");
        SqlSelect star = select(new SqlSource.Join(large, partly, Kind.CROSS, null), as(squared("t1", "v"), "y"),
                new SqlSelect.Projection(new SqlExpr.Star("t2"), null, null));
        assertSame(star, pass().rewriteRoot(star));
        SqlSource above = level(select(partly, new SqlSelect.Projection(new SqlExpr.Star("t2"), null, null)), "t3");
        SqlSelect lateral = select(new SqlSource.Join(large, above, Kind.CROSS_LATERAL, null),
                as(squared("t1", "v"), "y"), new SqlSelect.Projection(new SqlExpr.Star("t3"), null, null));
        assertSame(lateral, pass().rewriteRoot(lateral), "through a star of a subquery that is not entered");
        SqlQuery with = new SqlWith(List.of(new SqlWith.Cte("W", computed(2), false)),
                select(T, z, as(greatest(col("t0", "X"), 600), "v")), false);
        assertEquals(List.of(), once(select(level(with, "t4"), as(squared("t4", "v"), "y"), as(col("t4", "Z"), "z"))));
    }

    @Test
    void aUnionsConstantStandsAboveIt() {
        SqlQuery union = new SqlUnion(List.of(computed(200), computed(200)), true, computed(200).outputs());
        String sql = new Snowflake().render(read(level(union, "t1")));
        assertTrue(sql.contains("SELECT 1 AS \"__d\", \"t1\".\"v\" AS \"v\", \"t1\".\"k\" AS \"k\"\n"), sql);
        assertTrue(sql.contains("  ) AS \"t1\"\n) UNPIVOT INCLUDE NULLS ("), sql);
    }

    // ── a level Snowflake cannot keep apart ──

    @Test
    void anOrderedLevelIsLeft() {
        List<SqlSelect.SortKey> byK = List.of(SqlSelect.SortKey.asc(col("t0", "K")));
        assertEquals(List.of(), once(read(level(computed(600).withOrderBy(byK), "t1"))));
        SqlSource sorted = level(computed(9).withOrderBy(byK), "t1");
        SqlSelect over = select(sorted, as(greatest(col("t1", "v"), 600), "v"), as(col("t1", "k"), "k"));
        assertEquals(List.of(), once(read(level(over, "t2"))), "in the order it reads its rows in");
        assertEquals(List.of("t2"), once(read(level(over.withGroupBy(List.of(col("t1", "k"))), "t2"))));
        SqlWith.Cte w = new SqlWith.Cte("W", computed(9).withOrderBy(byK), false);
        SqlSelect of = select(new SqlSource.Cte("W", "t1", w.query().outputs()), as(greatest(col("t1", "v"), 600), "v"),
                as(col("t1", "k"), "k"));
        assertEquals(List.of(), once(new SqlWith(List.of(w), read(level(of, "t2")), false)), "a WITH part's");
        SqlSelect two = (SqlSelect) ((SqlSource.Subselect) TWO).inner();
        SqlSource key = level(two.withOrderBy(List.of(SqlSelect.SortKey.asc(col("a", "x")))), "t1");
        assertEquals(List.of(), joined(join(key, C, Kind.INNER, equal(col("t1", "k"), col("c", "k")))), "a join's key");
    }

    /** Snowflake: "Unsupported subquery type cannot be evaluated", a correlated read through an UNPIVOT. */
    @Test
    void aLevelACorrelatedReadEntersIsLeft() {
        SqlSelect inner = select(level(computed(600), "t1"), as(squared("t1", "v"), "y"));
        assertEquals(List.of(), once(select(T, as(new SqlExpr.ScalarSubquery(inner), "y"))));
        assertEquals(List.of(), once(select(new SqlSource.Join(T, level(inner, "t2"), Kind.CROSS_LATERAL, null),
                as(squared("t2", "y"), "z"))));
    }

    /** Snowflake: an internal error, a lateral subquery beside an UNPIVOT whose columns it reads. */
    @Test
    void aLevelALateralSubqueryReadsIsLeft() {
        SqlSelect reads = select(table("U", "u"), as(plus(col("u", "x"), col("t1", "k")), "s"));
        SqlSelect.Projection s = as(col("t2", "s"), "s");
        SqlSource large = new SqlSource.Join(level(computed(600), "t1"), level(reads, "t2"), Kind.CROSS_LATERAL, null);
        assertEquals(List.of(), once(select(large, as(squared("t1", "v"), "y"), s)));
        SqlSource key = join(new SqlSource.Join(TWO, level(reads, "t2"), Kind.CROSS_LATERAL, null), table("C", "c"),
                Kind.INNER, equal(col("t1", "k"), col("c", "k")));
        assertEquals(List.of("__j0"), once(select(key, as(col("c", "v"), "v"), s)), "the subquery beside it inside");
        SqlSource after = new SqlSource.Join(join(TWO, table("C", "c"), Kind.INNER, equal(col("t1", "k"),
                col("c", "k"))), level(reads, "t2"), Kind.CROSS_LATERAL, null);
        assertEquals(List.of(), once(select(after, as(col("c", "v"), "v"), s)));
    }

    // ── a join's key ──

    /** Two tables joined, {@code k} a sum of a column of each. */
    private static final SqlSource TWO = level(select(join(table("A", "a"), table("B", "b"), Kind.INNER,
            equal(col("a", "i"), col("b", "i"))), as(plus(col("a", "x"), col("b", "y")), "k"),
            as(col("a", "x"), "x")), "t1");

    private static final SqlSource.Table C = table("C", "c");

    private static List<String> joined(SqlSource join) {
        return once(select(join, as(col("t1", "x"), "x"), as(col("c", "v"), "v")));
    }

    @Test
    void aKeyWorkedOutFromTwoTablesIsAColumnOfALevelKeptApart() {
        SqlExpr on = equal(col("t1", "k"), col("c", "k"));
        assertEquals(List.of("t1"), joined(join(TWO, C, Kind.INNER, on)));
        assertEquals(List.of("t1"), joined(join(C, TWO, Kind.INNER, on)), "on either side");
        assertEquals(List.of(), joined(join(TWO, C, Kind.LEFT, on)), "an inner join's alone");
        assertEquals(List.of(), joined(join(TWO, C, Kind.INNER, equal(col("t1", "x"), col("c", "k")))), "one table's");
        assertEquals(List.of(), joined(join(TWO, C, Kind.INNER, SqlExpr.Call.of(SqlFn.AND, on,
                equal(col("t1", "x"), col("c", "x"))))), "beside a key from one table");
    }

    @Test
    void aKeyAddedUpInTheJoinItselfGetsALevel() {
        SqlSource tables = join(table("A", "a"), table("B", "b"), Kind.INNER, equal(col("a", "i"), col("b", "i")));
        String sql = new Snowflake().render(select(join(tables, C, Kind.INNER,
                equal(col("c", "k"), plus(col("a", "x"), col("b", "x")))),
                as(col("a", "x"), "x"), as(plus(col("b", "x"), col("c", "v")), "v")));
        assertEquals("""
                SELECT "__j0"."x" AS "x", "__j0"."x__1" + "c"."v" AS "v"
                FROM (
                  SELECT 1 AS "__d", "a"."x" + "b"."x" AS "__k", "a"."x" AS "x", "b"."x" AS "x__1"
                  FROM "A" AS "a"
                  JOIN "B" AS "b" ON "a"."i" = "b"."i"
                ) UNPIVOT INCLUDE NULLS ("__o" FOR "__c" IN ("__d")) AS "__j0"
                JOIN "C" AS "c" ON "c"."k" = "__j0"."__k"
                """, sql + "\n");
    }

    /** Where an outer join pads the level, the key's column is null and its formula need not be. */
    @Test
    void theKeysColumnIsReadByItsJoinAlone() {
        SqlExpr key = SqlExpr.Call.of(SqlFn.COALESCE, plus(col("a", "x"), col("b", "x")), new SqlExpr.IntLit(0));
        SqlSource tables = join(table("A", "a"), table("B", "b"), Kind.INNER, equal(col("a", "i"), col("b", "i")));
        String sql = new Snowflake().render(select(join(T, join(tables, C, Kind.INNER, equal(col("c", "k"), key)),
                Kind.LEFT, equal(col("t0", "I"), col("c", "i"))), as(key, "k")));
        assertTrue(sql.startsWith("SELECT coalesce(\"__j0\".\"x\" + \"__j0\".\"x__1\", 0) AS \"k\"\n"), sql);
        assertTrue(sql.contains("ON \"c\".\"k\" = \"__j0\".\"__k\""), sql);
    }

    /** What the database cannot write into the join is one source: a group, a common table expression read twice. */
    @Test
    void aKeyFromAGroupOrACommonTableExpressionReadTwiceIsLeft() {
        SqlExpr on = equal(col("t2", "k"), col("c", "k"));
        SqlSelect grouped = select(TWO, as(col("t1", "k"), "k"), as(sum(col("t1", "x")), "x"))
                .withGroupBy(List.of(col("t1", "k")));
        SqlSelect.Projection x = as(col("t2", "x"), "x");
        assertEquals(List.of(), once(select(join(level(grouped, "t2"), C, Kind.INNER, on), x)));
        SqlSelect two = (SqlSelect) ((SqlSource.Subselect) TWO).inner();
        SqlSelect one = select(join(new SqlSource.Cte("W", "t2", two.outputs()), C, Kind.INNER, on), x);
        SqlWith.Cte w = new SqlWith.Cte("W", two, false);
        assertEquals(List.of("__j0"), once(new SqlWith(List.of(w), one, false)), "read once, it is written in");
        SqlSelect again = select(new SqlSource.Join(one.from(), new SqlSource.Cte("W", "t3", two.outputs()), Kind.CROSS,
                null), x, as(col("t3", "k"), "k"));
        assertEquals(List.of(), once(new SqlWith(List.of(w), again, false)));
    }

    @Test
    void aKeyIsLeftWhereItsSourcesNamesAreGivenAgain() {
        SqlSource tables = join(table("A", "a"), table("B", "b"), Kind.INNER, equal(col("a", "i"), col("b", "i")));
        SqlExpr on = equal(plus(col("a", "x"), col("b", "x")), col("c", "k"));
        SqlSelect.Projection v = as(col("c", "v"), "v");
        assertEquals(List.of("__j0"), once(select(join(tables, level(select(table("D", "d"), as(col("d", "z"), "k"),
                as(col("d", "v"), "v")), "c"), Kind.INNER, on), v)));
        assertEquals(List.of(), once(select(join(tables, level(select(table("D", "a"), as(col("a", "z"), "k"),
                as(col("a", "v"), "v")), "c"), Kind.INNER, on), v)), "beside it");
        SqlExpr exists = new SqlExpr.Exists(select(table("D", "b"), as(col("b", "z"), "z")));
        assertEquals(List.of(), once(select(join(tables, C, Kind.INNER, on), v).withWhere(exists)), "in a subquery");
    }

    /** A subquery may read the join's other side, which the level does not. */
    @Test
    void aKeyWithASubqueryInItIsLeft() {
        SqlSource tables = join(table("A", "a"), table("B", "b"), Kind.INNER, equal(col("a", "i"), col("b", "i")));
        SqlExpr most = new SqlExpr.ScalarSubquery(select(table("U", "u"), as(new SqlAgg.Reducer(SqlAgg.Fn.MAX,
                List.of(plus(col("u", "x"), col("c", "x"))), false, List.of()), "m")));
        assertEquals(List.of(), once(select(join(tables, C, Kind.INNER, equal(plus(plus(col("a", "x"), col("b", "x")),
                most), col("c", "k"))), as(col("c", "v"), "v"))));
        SqlExpr total = new SqlExpr.ScalarSubquery(select(table("U", "u"), as(sum(col("u", "x")), "s")));
        assertEquals(List.of(), once(select(join(C, level(computed(600), "t1"), Kind.INNER,
                equal(plus(col("c", "k"), total), col("t1", "k"))), as(squared("t1", "v"), "y"))),
                "its join's filter still passes the other side");
    }

    /** Snowflake: "'R' is an invalid Recursive CTE", a step that reads its own name in a subquery. */
    @Test
    void aRecursionsOwnRowIsNotMovedIntoALevel() {
        SqlSource step = join(join(new SqlSource.Cte("R", "r", List.of()), table("A", "a"), Kind.INNER,
                equal(col("r", "i"), col("a", "i"))), C, Kind.INNER, equal(plus(col("r", "i"), col("a", "x")),
                col("c", "k")));
        assertEquals(List.of(), once(recursion(select(step, as(col("c", "v"), "i")))));
        SqlSource large = join(new SqlSource.Cte("R", "r", List.of()), level(computed(600), "t1"), Kind.LEFT,
                equal(col("r", "i"), col("t1", "k")));
        SqlSource grouped = level(computed(600).withGroupBy(List.of(col("t0", "K"))), "t1");
        assertEquals(List.of(), once(recursion(select(large, as(squared("t1", "v"), "i")))));
        assertEquals(List.of("t1"), once(recursion(select(join(new SqlSource.Cte("R", "r", List.of()), grouped,
                Kind.INNER, equal(col("r", "i"), col("t1", "v"))), as(squared("t1", "v"), "i")))), "what it joins is");
    }

    private static SqlQuery recursion(SqlSelect step) {
        SqlQuery r = new SqlUnion(List.of(select(T, as(new SqlExpr.IntLit(1), "i")), step), true, List.of());
        return new SqlWith(List.of(new SqlWith.Cte("R", r, false)),
                select(new SqlSource.Cte("R", "r9", List.of()), as(col("r9", "i"), "i")), true);
    }

    // ── a join's filter ──

    /** {@code level}, read twice, joined to C by {@code key}: the large levels it leaves. */
    private static List<String> filtered(SqlSource level, SqlExpr key, Kind kind) {
        return once(select(join(C, level, kind, equal(col("c", "k"), key)), as(squared(level.alias(), "v"), "y")));
    }

    @Test
    void aLevelAJoinsFilterPassesToATableIsLeft() {
        SqlSource large = level(computed(600), "t1");
        assertEquals(List.of(), filtered(large, col("t1", "k"), Kind.INNER));
        assertEquals(List.of(), filtered(large, plus(col("t1", "k"), new SqlExpr.IntLit(1)), Kind.INNER), "computed");
        assertEquals(List.of(), filtered(large, col("t1", "k"), Kind.LEFT), "the side a left join drops rows of");
        assertEquals(List.of("t1"), filtered(large, col("t1", "k"), Kind.RIGHT), "the side it keeps");
        assertEquals(List.of("t1"), filtered(large, col("t1", "k"), Kind.FULL));
        SqlSource above = level(read(large), "t2");
        SqlExpr k = equal(col("c", "k"), col("t2", "k"));
        assertEquals(List.of(), once(select(join(C, above, Kind.INNER, k), as(col("t2", "y"), "y"))), "a join above");
        SqlSelect in = read(large).withWhere(new SqlExpr.InSubquery(col("t1", "k"), select(C, as(col("c", "k"), "k"))));
        assertEquals(List.of(), once(in));
        SqlSelect exists = read(large).withWhere(new SqlExpr.Exists(
                select(C, as(col("c", "k"), "k")).withWhere(equal(col("c", "k"), col("t1", "k")))));
        assertEquals(List.of(), once(exists));
        SqlSelect crossed = select(new SqlSource.Join(C, large, Kind.CROSS, null), as(squared("t1", "v"), "y"));
        assertEquals(List.of(), once(crossed.withWhere(equal(col("t1", "k"), col("c", "k")))));
        assertEquals(List.of("t1"), once(crossed.withWhere(equal(col("t1", "k"), new SqlExpr.IntLit(1)))),
                "a filter the program writes passes an UNPIVOT");
    }

    @Test
    void aFilterThatStopsBelowTheLevelLeavesNothingToIt() {
        SqlExpr k = col("t1", "k");
        assertEquals(List.of(), filtered(level(over(k), "t2"), col("t2", "k"), Kind.INNER), "partitioned by the key");
        assertEquals(List.of("t2"), filtered(level(over(col("t1", "v")), "t2"), col("t2", "k"), Kind.INNER));
        SqlSelect grouped = computed(600).withGroupBy(List.of(col("t0", "K")));
        assertEquals(List.of(), filtered(level(grouped, "t2"), col("t2", "k"), Kind.INNER), "grouped by the key");
        assertEquals(List.of("t2"), filtered(level(grouped, "t2"), col("t2", "v"), Kind.INNER));
        assertEquals(List.of("t2"), filtered(level(computed(600).withLimit(9L), "t2"), col("t2", "k"), Kind.INNER));
        assertEquals(List.of("t1"), filtered(TWO_LARGE, plus(col("t1", "k"), col("t1", "z")), Kind.LEFT),
                "a key from two tables filters neither");
    }

    /** A large level over a window partitioned by {@code key}. */
    private static SqlSelect over(SqlExpr key) {
        SqlExpr rows = new SqlExpr.WindowCall(sum(col("t1", "v")), List.of(key), List.of(), null);
        return select(level(select(level(computed(9), "t1"), as(col("t1", "k"), "k"), as(plus(rows, col("t1", "v")),
                "n")), "t3"), as(greatest(col("t3", "n"), 600), "v"), as(col("t3", "k"), "k"));
    }

    private static final SqlSource TWO_LARGE = level(select(join(table("A", "a"), table("B", "b"), Kind.INNER,
            equal(col("a", "i"), col("b", "i"))), as(greatest(col("a", "x"), 600), "v"), as(col("a", "k"), "k"),
            as(col("b", "z"), "z")), "t1");

    @Test
    void bothSidesOfAJoinAreComputedOnce() {
        SqlSource left = level(computed(600), "t1");
        SqlSource right = level(computed(600), "t2");
        SqlExpr on = equal(col("t1", "v"), plus(col("t2", "v"), new SqlExpr.ScalarSubquery(select(C, as(col("c", "k"),
                "k")))));
        SqlSelect.Projection y = as(squared("t1", "v"), "y");
        SqlSelect.Projection z = as(squared("t2", "v"), "z");
        assertEquals(List.of("t1", "t2"), once(select(join(left, right, Kind.LEFT, on), y, z)));
        assertEquals(List.of("t1", "t2"), once(select(join(left, right, Kind.ASOF_LEFT, on), y, z)));
    }

    /** A common table expression read twice is computed once already: its columns are written into no reader. */
    @Test
    void aCommonTableExpressionReadOnceIsWrittenIntoItsReader() {
        SqlSource c1 = cte("t1");
        SqlSelect above = select(c1, as(squared("t1", "v"), "w"));
        SqlSelect body = select(level(above, "t2"), as(squared("t2", "w"), "y"));
        SqlWith.Cte c = new SqlWith.Cte("C", computed(600), false);
        assertEquals(List.of("t2"), once(new SqlWith(List.of(c), body, false)));
        SqlSelect twice = select(new SqlSource.Join(level(above, "t2"), cte("t3"), Kind.CROSS, null),
                as(squared("t2", "w"), "y"), as(col("t3", "k"), "k"));
        assertEquals(List.of(), once(new SqlWith(List.of(c), twice, false)));
    }

    private static SqlSource cte(String alias) {
        return new SqlSource.Cte("C", alias, computed(2).outputs());
    }

    @Test
    void aLargeLevelUnderOneKeptForAKeyIsComputedOnceToo() {
        SqlSelect inner = select(join(level(computed(600).withGroupBy(List.of(col("t0", "K"))), "t2"), table("B", "b"),
                Kind.LEFT, equal(col("t2", "v"), col("b", "i"))), as(plus(squared("t2", "v"), col("b", "y")), "k"));
        SqlQuery q = select(join(level(inner, "t1"), C, Kind.INNER, equal(col("t1", "k"), col("c", "k"))),
                as(col("c", "v"), "v"));
        assertEquals(List.of("t2", "t1"), once(q));
        assertFalse(new Snowflake().render(q).contains("__j"), "each in its place");
    }
}
