// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import com.legend.testbackend.StorelessRuntime;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The joins Snowflake and Databricks are given for values looked up by key ({@link LookupsAsJoins}). The answers are theirs to give. */
class LookupsAsJoinsTest {

    private static final String RATES = "#TDS{ccy:String[1], rate:Float[1], words:String[1]\nUSD, 1.0, 1\nEUR, 1.1, 2}#";
    private static final String OTHERS = RATES.replace("rate:", "x:").replace("words:", "other:");
    private static final String TRADES = "|#TDS{id:Integer[1], ccy:String[1], amount:Float[1]\n1, USD, 10.0\n2, EUR, 20.0}#";

    private static String planned(DatabaseType type, String query) {
        String model = StorelessRuntime.declaring("", type, "specification: LocalH2 { };\n  auth: DefaultH2");
        return Compiler.query(Compiler.compileModel(model), query).executionPlan(StorelessRuntime.RUNTIME).answerSql()
                .statement().replaceAll("\\s+", " ");
    }

    private static String lookup(String rows, String value) {
        return RATES + "->filter(r|" + rows + ")->map(r|" + value + ")->toOne()";
    }

    private static String rate() {
        return lookup("$r.ccy == $t.ccy", "$r.rate");
    }

    private static int joins(String sql) {
        return sql.split(" LEFT OUTER JOIN \\( ", -1).length - 1;
    }

    /** {@code sql}, Snowflake's, its literal rows and its errors by name. */
    private static String brief(String sql) {
        return sql.replaceAll("\\(VALUES .*?\\) AS \"_tds", "ROWS AS \"_tds").replaceAll("CAST\\(CHR\\(31\\) .*? AS [A-Z]+\\)", "ERROR");
    }

    @Test
    void aValueIsReadFromAJoinToItsRowsByKey() {
        assertEquals("SELECT \"_tds0\".\"id\" AS \"id\", CASE WHEN \"__l0\".\"n\" > 1 AND \"__l0\".\"k\" = \"_tds0\".\"ccy\" THEN ERROR"
                + " ELSE \"__l0\".\"rate\" END AS \"v\" FROM ROWS AS \"_tds0\"(\"id\", \"ccy\", \"amount\")"
                + " LEFT OUTER JOIN ( SELECT \"_tds1\".\"ccy\" AS \"k\", COUNT(*) AS \"n\", ANY_VALUE(\"_tds1\".\"rate\") AS \"rate\""
                + " FROM ROWS AS \"_tds1\"(\"ccy\", \"rate\", \"words\") GROUP BY \"_tds1\".\"ccy\" ) AS \"__l0\""
                + " ON \"__l0\".\"k\" = \"_tds0\".\"ccy\"",
                brief(planned(DatabaseType.Snowflake, TRADES + "->extend(~v: t|" + rate() + ")->select(~[id, v])")));
    }

    @Test
    void valuesOfTheSameRowsShareAJoin() {
        String two = TRADES + "->extend(~[v: t|" + rate() + ", w: t|" + lookup("$r.ccy == $t.ccy", "$r.words") + "])";
        String twice = TRADES + "->extend(~v: {t|let x = " + rate() + "; $x * $x;})";
        String others = TRADES + "->extend(~[v: t|" + rate() + ", w: t|" + lookup("$r.ccy == $t.ccy && ($r.rate > 1.0)", "$r.words") + "])";
        for (DatabaseType type : List.of(DatabaseType.Snowflake, DatabaseType.Databricks)) {
            assertEquals(1, joins(planned(type, two)), type.name());
            assertEquals(1, joins(planned(type, twice)), type.name());
            assertEquals(2, joins(planned(type, others)), type.name());
        }
    }

    /** The join has rows no trade asks for: it would fail for one of them. */
    @Test
    void whatMayFailIsWorkedOutForTheRowThatAsks() {
        String sql = planned(DatabaseType.Snowflake, TRADES + "->extend(~v: t|" + lookup("$r.ccy == $t.ccy", "$r.words->parseInteger() * $t.id") + ")");
        assertTrue(sql.matches(".* WHEN \"__l0\"\\.\"n\" <= 1 THEN \\(CASE .*CAST\\(\"__l0\"\\.\"words\" AS BIGINT\\).* END\\) \\* \"_tds0\"\\.\"id\" END AS \"v\" FROM .*"), sql);
        assertTrue(sql.contains(" ANY_VALUE(\"_tds1\".\"words\") AS \"words\""), sql);
    }

    @Test
    void aValueReadAfterAGroupIsJoinedToTheGroups() {
        for (DatabaseType type : List.of(DatabaseType.Snowflake, DatabaseType.Databricks)) {
            String sql = planned(type, TRADES + "->groupBy(~[ccy], ~[s: t|$t.amount : y|$y->sum()])->filter(t|$t.s > " + rate() + ")")
                    .replace('`', '"');
            assertTrue(sql.matches("SELECT .* FROM \\( SELECT SUM\\(\"_tds0\"\\.\"amount\"\\) AS \"c0\", \"_tds0\"\\.\"ccy\" AS \"c1\" FROM .*"
                    + " GROUP BY \"_tds0\"\\.\"ccy\" \\) AS \"__g0\" LEFT OUTER JOIN .* ON \"__l1\"\\.\"k\" = \"__g0\"\\.\"c1\" WHERE \"__g0\"\\.\"c0\" > .*"), sql);
            // the group's sum inside the lookup is the group's
            sql = planned(type, TRADES + "->groupBy(~[ccy], ~[s: t|$t.amount : y|$y->sum()])->filter(t|" + lookup("$r.ccy == $t.ccy", "$r.rate * $t.s")
                    + " > 1.0)").replace('`', '"');
            assertTrue(sql.contains(" THEN \"__l1\".\"rate\" * \"__g0\".\"c0\" END > "), sql);
        }
    }

    /** The others found by {@code key}, for a trade. */
    private static String others(String filter) {
        return brief(planned(DatabaseType.Snowflake, TRADES + "->extend(~v: t|" + OTHERS + "->filter(q|" + filter + ")->map(q|$q.x)->toOne())"));
    }

    /** The last join's condition reads the first's value as it is: the trade's own value has the first's error, where there is
     *  a row to compare the key with. */
    @Test
    void aKeyThatIsLookedUpIsAJoinBefore() {
        String sql = others("$q.ccy == " + lookup("$r.ccy == $t.ccy", "$r.words"));
        assertEquals(3, joins(sql), sql);
        assertTrue(sql.endsWith(" LEFT OUTER JOIN ( SELECT COUNT(*) AS \"n\" FROM ROWS AS \"_tds1\"(\"ccy\", \"x\", \"other\") ) AS \"__l1\" ON TRUE"
                + " LEFT OUTER JOIN ( SELECT \"_tds1\".\"ccy\" AS \"k\", COUNT(*) AS \"n\", ANY_VALUE(\"_tds1\".\"x\") AS \"x\""
                + " FROM ROWS AS \"_tds1\"(\"ccy\", \"x\", \"other\") GROUP BY \"_tds1\".\"ccy\" ) AS \"__l2\" ON \"__l2\".\"k\" = \"__l0\".\"words\""), sql);
        assertTrue(sql.contains("CASE WHEN \"__l0\".\"n\" > 1 AND \"__l0\".\"k\" = \"_tds0\".\"ccy\" AND \"__l1\".\"n\" > 0 THEN ERROR"
                + " WHEN \"__l2\".\"n\" > 1 AND \"__l2\".\"k\" = \"__l0\".\"words\" AND (\"__l0\".\"n\" IS NULL OR \"__l0\".\"k\" = \"_tds0\".\"ccy\")"
                + " THEN ERROR ELSE \"__l2\".\"x\" END AS \"v\""), sql);
    }

    @Test
    void aKeyIsLookedUpWhereTheRowTakesItsBranch() {
        String sql = others("$q.ccy == if($t.id == 1, |'EUR', |" + lookup("$r.ccy == $t.ccy", "$r.words") + ")");
        assertTrue(sql.contains("CASE WHEN \"__l0\".\"n\" > 1 AND \"__l0\".\"k\" = \"_tds0\".\"ccy\" AND \"__l1\".\"n\" > 0"
                + " AND CASE WHEN \"_tds0\".\"id\" = 1 THEN FALSE ELSE TRUE END THEN ERROR"), sql);
    }

    /** Of two, the second is asked for where a row has the first. */
    @Test
    void keysAreLookedUpInTheirOrder() {
        String sql = others("($q.x > 1.0) && ($q.other == " + lookup("$r.ccy == $t.ccy", "$r.words") + ") && ($q.ccy == "
                + lookup("$r.words == $t.ccy", "$r.ccy") + ")");
        assertEquals(5, joins(sql), sql);
        assertTrue(sql.contains("CASE WHEN \"__l0\".\"n\" > 1 AND \"__l0\".\"k\" = \"_tds0\".\"ccy\" AND \"__l2\".\"n\" > 0 THEN ERROR"
                + " WHEN \"__l1\".\"n\" > 1 AND \"__l1\".\"k\" = \"_tds0\".\"ccy\" AND \"__l3\".\"n\" > 0 THEN ERROR"), sql);
        assertTrue(sql.contains(" AS \"__l3\" ON \"__l3\".\"k\" = \"__l0\".\"words\" LEFT OUTER JOIN "), sql);
    }

    /** The error of a lookup inside the row found is the trade's too: no join's condition has it. */
    @Test
    void noConditionOfAJoinFails() {
        String sql = others("$q.ccy == " + lookup("$r.ccy == $t.ccy", OTHERS + "->filter(q|$q.ccy == $r.words)->map(q|$q.other)->toOne()"));
        assertFalse(sql.substring(sql.lastIndexOf(" ON ")).contains("ERROR"), sql);
        assertTrue(sql.contains(" AND \"__l1\".\"n1\" > 1 AND \"__l1\".\"k1\" = \"__l1\".\"words\" AND \"__l1\".\"k\" = \"_tds0\".\"ccy\" THEN ERROR"), sql);
    }

    @Test
    void aLookupMayBeTheValueOfAnotherOfTheSameRows() {
        String same = lookup("$r.ccy == $t.ccy", lookup("$r.ccy == $t.ccy", "$r.words"));
        String sql = others("$q.ccy == " + same);
        assertEquals(3, joins(sql), sql);
        assertTrue(sql.endsWith(" ON \"__l2\".\"k\" = \"__l0\".\"words\""), sql);
    }

    /** A trade may be found by the desk's key with no desk of its own: that the desk's join has its row is not asked. */
    @Test
    void theErrorOfAKeyIsHeldToItsRowByWhatIsTrueOfAnyRow() {
        String sql = others("($t.amount > 5.0) && ($q.ccy == if($t.amount > 15.0, |" + lookup("$r.ccy == $t.ccy", "$r.words") + ", |'EUR'))");
        assertTrue(sql.matches(".* WHEN \"__l2\"\\.\"n\" > 1 AND \"_tds0\"\\.\"amount\" > CAST\\(5\\.0 [^=]* AND \"__l2\"\\.\"k\" = CASE WHEN .*"), sql);
        assertFalse(sql.contains("AND \"__l0\".\"k\" = \"_tds0\".\"ccy\" AND \"__l2\".\"k\""), sql);
        // the inner key is asked of by a trade whose own condition holds
        assertTrue(sql.contains("CASE WHEN \"__l0\".\"n\" > 1 AND \"__l0\".\"k\" = \"_tds0\".\"ccy\" AND \"_tds0\".\"amount\" > CAST(5.0 "), sql);
    }

    // ── written by hand ──

    private static SqlExpr column(String table, String name, SqlType type) {
        return SqlExpr.Column.of(table, name, type, true, OutputCol.Origin.DERIVED);
    }

    private static SqlSelect select(String table, SqlExpr value) {
        return SqlSelect.starOf(new SqlSource.Table(table, table, List.of(), false, Map.of(), NameQuoting.BARE)).withProjections(
                List.of(new SqlSelect.Projection(value, "x", new OutputCol("x", SqlType.Scalar.DOUBLE, true))));
    }

    private static SqlSelect found(SqlType inside, SqlType around) {
        return select("R", column("R", "x", SqlType.Scalar.DOUBLE)).withWhere(SqlExpr.Call.of(SqlFn.EQUAL,
                column("R", "k", inside), column("T", "k", around)));
    }

    private static String rendered(SqlSelect s) {
        return new Snowflake().render(s).replaceAll("\\s+", " ");
    }

    private static String byKey(SqlType inside, SqlType around) {
        return rendered(select("T", new SqlExpr.ScalarSubquery(found(inside, around))));
    }

    /** A star over all there is would have the joins' columns too. */
    @Test
    void aStarIsOverItsOwnSources() {
        SqlSelect all = SqlSelect.starOf(select("T", column("T", "x", SqlType.Scalar.DOUBLE)).from());
        String sql = rendered(all.withWhere(SqlExpr.Call.of(SqlFn.GREATER, new SqlExpr.ScalarSubquery(
                found(SqlType.Scalar.BIGINT, SqlType.Scalar.BIGINT)), new SqlExpr.IntLit(1))));
        assertTrue(sql.startsWith("SELECT \"T\".* FROM "), sql);
        assertEquals(1, joins(sql), sql);
    }

    @Test
    void ofDistinctValuesTheDistinctOnesAreCounted() {
        String sql = rendered(select("T", new SqlExpr.ScalarSubquery(found(SqlType.Scalar.BIGINT, SqlType.Scalar.BIGINT).withDistinct())));
        assertTrue(sql.contains("COUNT(*) AS \"n\", ANY_VALUE(\"R__d\".\"c1\") AS \"c1\" FROM ( SELECT DISTINCT \"R\".\"k\" AS \"c0\","
                + " \"R\".\"x\" AS \"c1\" FROM "), sql);
    }

    /** Two whole numbers may equal one Float: grouped by them, the trade would come out twice. */
    @Test
    void aKeyOfTwoTypesIsNone() {
        assertEquals(1, joins(byKey(SqlType.Scalar.BIGINT, SqlType.Scalar.INTEGER)));
        assertEquals(1, joins(byKey(SqlType.Scalar.DOUBLE, SqlType.Scalar.DOUBLE)));
        assertEquals(0, joins(byKey(SqlType.Scalar.BIGINT, SqlType.Scalar.DOUBLE)));
        assertEquals(0, joins(byKey(new SqlType.Decimal(38, 30), SqlType.Scalar.BIGINT)));
        assertEquals(0, joins(byKey(SqlType.Scalar.VARCHAR, SqlType.Scalar.BIGINT)));
    }

    /** Lite writes the key's condition beside the window's, the group's or in the level below: each is a join all the same. */
    @Test
    void theRowsLookedInMayBeWorkedOutThemselves() {
        String latest = RATES + "->extend(over(~ccy, ~words->descending()), ~n: {p,w,r|$p->rowNumber($r)})->filter(r|$r.n == 1)";
        String totals = RATES + "->groupBy(~[ccy], ~[rate: r|$r.rate : y|$y->sum(), words: r|$r.words : y|$y->max()])";
        for (String value : List.of(
                latest + "->filter(r|$r.ccy == $t.ccy)->map(r|$r.rate)->toOne()",
                latest + "->filter(r|$r.ccy == $t.ccy)->map(r|$r.rate * $r.n)->toOne()",
                totals + "->filter(r|$r.ccy == $t.ccy)->map(r|$r.rate)->toOne()",
                RATES + "->filter(r|$r.ccy == $t.ccy)->join(" + RATES.replace("ccy:", "c2:").replace("rate:", "x:").replace("words:", "w2:")
                        + ", JoinKind.INNER, {a, b|$a.words == $b.w2})->map(r|$r.x)->toOne()")) {
            for (DatabaseType type : List.of(DatabaseType.Snowflake, DatabaseType.Databricks)) {
                String sql = planned(type, TRADES + "->extend(~v: t|" + value + ")");
                assertEquals(1, joins(sql.replace("LEFT JOIN", "LEFT OUTER JOIN")), type + " " + sql);
                assertFalse(sql.matches(".*[^NM] \\( ?SELECT.*"), type + " " + sql);
            }
        }
        String byLookup = totals + "->filter(r|$r.ccy == " + lookup("$r.ccy == $t.ccy", "$r.words") + ")->map(r|$r.rate)->toOne()";
        String more = RATES + "->filter(r|$r.ccy == $t.ccy)->distinct()->map(r|" + RATES.replace("rate:", "x:")
                + "->filter(q|$q.ccy == $r.words)->map(q|$q.x)->toOne())->toOne()";
        for (String value : List.of(byLookup, more)) {
            String sql = planned(DatabaseType.Snowflake, TRADES + "->extend(~v: t|" + value + ")");
            assertEquals(value.equals(byLookup) ? 3 : 2, joins(sql), sql);
            assertFalse(sql.contains("(SELECT"), sql);
        }
    }

    @Test
    void theOthersAreLeftAsTheyAre() {
        for (String query : List.of(
                // for the whole statement
                TRADES + "->extend(~v: t|" + lookup("$r.ccy == 'USD'", "$r.rate") + ")",
                // an aggregate already
                TRADES + "->extend(~v: t|" + RATES + "->filter(r|$r.ccy == $t.ccy)->size())",
                TRADES + "->extend(~v: t|" + RATES + "->filter(r|$r.ccy == $t.ccy)->map(r|$r.rate)->max())",
                // not by key alone
                TRADES + "->extend(~v: t|" + lookup("$r.ccy == $t.ccy && ($r.rate < $t.amount)", "$r.rate") + ")")) {
            for (DatabaseType type : List.of(DatabaseType.Snowflake, DatabaseType.Databricks)) {
                assertEquals(0, joins(planned(type, query)), type + " " + query);
            }
        }
    }

    @Test
    void noOtherDatabaseIsGivenAJoin() {
        for (DatabaseType type : Databases.relational()) {
            boolean joined = joins(planned(type, TRADES + "->extend(~v: t|" + rate() + ")").replace("LEFT JOIN", "LEFT OUTER JOIN")) == 1;
            assertEquals(type == DatabaseType.Snowflake || type == DatabaseType.Databricks, joined, type.name());
        }
        assertFalse(planned(DatabaseType.DuckDB, TRADES + "->extend(~v: t|" + rate() + ")").contains("__l0"));
    }
}
