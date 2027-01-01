// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.Compiler;
import com.legend.compiler.element.ModelContext;
import com.legend.executionplan.ExecutionPlan;
import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * WHICH QUERIES A PAGE SENDS TO SNOWFLAKE WITHOUT THE SETTINGS OF A SESSION OF LITE'S ({@link SnowflakeLoneStatements}):
 * those of a grid and of a class's own rows, and what keeps another from it, each by name. That they answer the same is
 * asked of the account ({@code exec.DeployedAccessPointsSnowflakeTest}).
 */
class SnowflakeLoneStatementsTest {

    private static final ModelContext MODEL = Compiler.compileModel("""
            ###Relational
            Database t::DB
            (
              Table TRADES ( ID VARCHAR(20) PRIMARY KEY, DESK VARCHAR(20), DAY DATE, SEEN TIMESTAMP, QTY BIGINT, PRICE DECIMAL(18, 6),
                PNL DOUBLE, DATA SEMISTRUCTURED, "note" VARCHAR(20) )
              Table DESKS ( NAME VARCHAR(20) PRIMARY KEY, HEAD VARCHAR(20) )
              Join Desk( TRADES.DESK = DESKS.NAME )
            )
            ###Pure
            Class t::Trade { id: String[1]; day: StrictDate[0..1]; qty: Integer[0..1]; head: String[0..1]; note: String[0..1]; }
            ###Mapping
            Mapping t::M
            (
              *t::Trade: Relational
              {
                ~primaryKey ( [t::DB]TRADES.ID )
                ~mainTable [t::DB]TRADES
                id: [t::DB]TRADES.ID, day: [t::DB]TRADES.DAY, qty: [t::DB]TRADES.QTY, head: [t::DB]@Desk | DESKS.HEAD,
                note: [t::DB]TRADES."note"
              }
            )
            ###Connection
            RelationalDatabaseConnection t::Cloud
            {
              store: t::DB; type: Snowflake;
              specification: Snowflake { name: 'lake'; account: 'acme'; warehouse: 'wh'; region: 'us-east-2'; };
              auth: SnowflakePublic { publicUserName: 'u'; privateKeyVaultReference: 'K'; passPhraseVaultReference: 'P'; };
            }
            ###Runtime
            Runtime t::RT { mappings: [ t::M ]; connections: [ t::DB: [ db: t::Cloud ] ]; }
            """);

    private static final String TRADES = "|#>{t::DB.TRADES}#";

    private static ExecutionPlan.Sql planned(String query) {
        return ((ExecutionPlan.TdsResult) Compiler.query(MODEL, query).plan("t::RT").plan().root()).sql();
    }

    private static List<String> keptBy(String query) {
        ExecutionPlan.Sql sql = planned(query);
        Snowflake dialect = new Snowflake();
        List<String> why = SnowflakeLoneStatements.keptBy(dialect.passed(Objects.requireNonNull(sql.tree())), dialect);
        assertEquals(why.isEmpty() ? Map.of("TIMEZONE", "UTC") : null, sql.alone(), query);
        return why;
    }

    @Test
    void aGridsClicksAndAClassesRowsGoAlone() {
        for (String query : List.of(
                TRADES + "->select(~[ID, DESK, DAY, SEEN, QTY, PRICE])->sort(descending(~QTY))->limit(1001)",
                TRADES + "->extend(~rows: r|'[ROOT]')->groupBy(~[rows], ~[n: r|$r : y|$y->size()])",
                TRADES + "->filter(t|($t.DESK->in(['a', 'b'])) && ($t.QTY > 5))->select(~[DESK])->distinct()->sort(ascending(~DESK))",
                TRADES + "->groupBy(~[DESK], ~[q: x|$x.QTY : y|$y->sum(), p: x|$x.PRICE : y|$y->sum(), m: x|$x.PNL : y|$y->median(),"
                        + " one: x|$x.ID : y|$y->uniqueValueOnly()])->sort(descending(~q))->limit(10)",
                TRADES + "->select(~[ID, DESK, QTY])->extend(over(~DESK, ascending(~ID), unbounded()->rows(0)),"
                        + " ~[sofar: {p,w,r|$r.QTY} : y|$y->sum()])->limit(5)",
                "|t::Trade.all()->filter(t|$t.qty > 5)->project(~[id: t|$t.id, head: t|$t.head])->sort(ascending(~head))->limit(1001)",
                TRADES + "->filter(t|$t.QTY > 1)->groupBy(~[DESK], ~[q: x|$x.QTY : y|$y->sum()])->filter(t|$t.q > 5)")) {
            assertEquals(List.of(), keptBy(query), query);
        }
        // the one setting beside it is a session of lite's own
        assertTrue(new Snowflake().sessionSetup().getFirst().contains(" TIMEZONE='UTC',"));
    }

    /** What a session could answer otherwise is written so that it does not, in a statement that goes alone; any other is as
     *  it was, since its session is set up first. */
    @Test
    void whatASessionDecidesIsWrittenForAnyOneInAStatementThatGoesAlone() {
        String day = TRADES + "->filter(t|($t.DAY >= %2026-12-10) && ($t.SEEN > %2026-12-10T09:30:00.5))->select(~[ID])";
        String clock = TRADES + "->select(~[ID, DAY])->extend(~[now: t|now(), today: t|today(), text: t|$t.DAY->toOne()->toString(),"
                + " monday: t|$t.DAY->toOne()->firstDayOfWeek()])";
        assertEquals(List.of(), keptBy(day));
        assertEquals(List.of(), keptBy(clock));
        says(planned(day), ">= TO_DATE('2026-12-10', 'YYYY-MM-DD')",
                "> TO_TIMESTAMP_NTZ('2026-12-10 09:30:00.500000000', 'YYYY-MM-DD HH24:MI:SS.FF9')");
        says(planned(clock), "SYSDATE() AS \"now\"", "CAST(SYSDATE() AS DATE) AS \"today\"",
                "TO_CHAR(\"t0\".\"DAY\", 'YYYY-MM-DD') AS \"text\"", "DAYOFWEEKISO(");
        String document = ", DATA])";
        assertEquals(List.of("a document answered, DATA"), keptBy(day.replace("])", document)));
        says(planned(day.replace("])", document)), ">= DATE '2026-12-10'", "> TIMESTAMP '2026-12-10T09:30:00.5'");
        says(planned(clock.replace("DAY])", "DAY" + document)), "current_date AS \"today\"", "DATE_TRUNC('week', ");
    }

    private static void says(ExecutionPlan.Sql sql, String... parts) {
        for (String part : parts) {
            assertTrue(sql.statement().contains(part), part + " in " + sql.statement());
        }
    }

    @Test
    void whatNeedsItsSessionIsKeptByName() {
        assertEquals(List.of("a document answered, DATA"), keptBy(TRADES + "->select(~[ID, DATA])"));
        assertEquals(List.of("a value handed to it"), keptBy("{n: Integer[1]|" + TRADES.substring(1) + "->filter(t|$t.QTY > $n)->select(~[ID])}"));
        assertEquals(List.of("a Dual"), keptBy("|1 + 1"));
        // names that an account may read in any case: a column kept in small letters, and two that are one there
        assertEquals(List.of("the name \"note\", which a session may read in capitals"),
                keptBy("|t::Trade.all()->project(~[id: t|$t.id, note: t|$t.note])"));
        assertEquals(List.of("the names QTY and qty, which a session may read as one"),
                keptBy(TRADES + "->select(~[ID, QTY])->extend(~[qty: t|$t.QTY->toOne() + 1])"));
    }

    @Test
    void aTreeThatNoQueryOfTheseHoldsIsKeptByNameToo() {
        SqlExpr day = column("DAY", SqlType.Scalar.DATE);
        assertEquals(List.of(), kept(SqlExpr.Call.of(SqlFn.EQUAL, day, new SqlExpr.DateLit("2026-12-10"))));
        assertEquals(List.of("a text beside a date"), kept(SqlExpr.Call.of(SqlFn.EQUAL, day, new SqlExpr.StringLit("2026-12-10"))));
        assertEquals(List.of("the date -0044-03-15"), kept(SqlExpr.Call.of(SqlFn.EQUAL, day, new SqlExpr.DateLit("-0044-03-15"))));
        assertEquals(List.of("the date-time 2026-12-10T09"), kept(SqlExpr.Call.of(SqlFn.EQUAL, column("SEEN",
                SqlType.Scalar.TIMESTAMP), new SqlExpr.TimestampLit("2026-12-10T09"))));
        assertEquals(List.of("an instant"), kept(SqlExpr.Call.of(SqlFn.IS_NULL, column("AT", SqlType.Scalar.TIMESTAMPTZ))));
        assertEquals(List.of("a value of no known type"), kept(SqlExpr.Call.of(SqlFn.EQUAL, day, SqlExpr.Column.derived("t0", "x"))));
        SqlSource made = new SqlSource.Table("MADE", "t0", List.of(), true, Map.of(), NameQuoting.BARE);
        assertEquals(List.of("a table that a function makes"), SnowflakeLoneStatements.keptBy(one(made, null), new Snowflake()));
        SqlSource quoted = new SqlSource.Table("Trades", "t0", List.of(), false, Map.of(), new NameQuoting(false, true));
        assertEquals(List.of("the name \"Trades\", which a session may read in capitals"), SnowflakeLoneStatements.keptBy(one(quoted, null),
                new Snowflake()));
        SqlSource twice = new SqlSource.Join(table("t"), table("T"), SqlSource.Join.Kind.INNER, new SqlExpr.BoolLit(true));
        assertEquals(List.of("the names t and T, which a session may read as one"), SnowflakeLoneStatements.keptBy(one(twice, null),
                new Snowflake()));
    }

    /** A query inside another text, a load's or a refresh's, is as it was: that text's session is set up first. */
    @Test
    void aQueryInsideAnotherTextIsWrittenAsItWas() {
        SqlQuery query = one(table("t0"), SqlExpr.Call.of(SqlFn.EQUAL, column("DAY", SqlType.Scalar.DATE), new SqlExpr.DateLit("2026-12-10")));
        assertTrue(new Snowflake().renderAlone(query).sql().contains("= TO_DATE('2026-12-10', 'YYYY-MM-DD')"));
        for (String inside : List.of(new Snowflake().renderStatement(query).sql(), new Snowflake().renderInline(query))) {
            assertTrue(inside.contains("= DATE '2026-12-10'"), inside);
        }
    }

    /** No other database is sent a statement alone. */
    @Test
    void everyOtherDatabasesStatementsAreAsTheyWere() {
        SqlQuery query = one(table("t0"), null);
        assertNull(new DuckDb().renderAlone(query).alone());
        assertNull(new Postgres().renderAlone(query).alone());
        assertEquals(Map.of("TIMEZONE", "UTC"), new Snowflake().renderAlone(query).alone());
    }

    private static List<String> kept(SqlExpr where) {
        return SnowflakeLoneStatements.keptBy(one(table("t0"), where), new Snowflake());
    }

    private static SqlExpr column(String name, SqlType type) {
        return SqlExpr.Column.of("t0", name, type, true, OutputCol.Origin.PHYSICAL);
    }

    private static SqlSource table(String alias) {
        return new SqlSource.Table("TRADES", alias, List.of(), false, Map.of(), NameQuoting.BARE);
    }

    private static SqlSelect one(SqlSource from, @com.legend.base.Nullable SqlExpr where) {
        return new SqlSelect(List.of(new SqlSelect.Projection(new SqlExpr.IntLit(1), "one", new OutputCol("one",
                SqlType.Scalar.BIGINT, false))), false, from, where, List.of(), null, null, List.of(), null, null, List.of());
    }
}
