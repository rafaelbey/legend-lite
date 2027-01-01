// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.lowering;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.legend.sql.NameQuoting;
import com.legend.sql.OutputCol;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlExpr.Call;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSelect;
import com.legend.sql.SqlSource;
import com.legend.sql.SqlType;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * {@link SidesInOrder}: an AND or an OR read as a value is a CASE where a side after the first can raise, and stays as
 * it is where none can, or where it is a test. {@code N} is a column of {@code T}; {@code 100 / N} raises where it
 * is 0.
 */
class SidesInOrderTest {

    private static final SqlSource T = new SqlSource.Table("T", "t", List.of(), false, Map.of(), NameQuoting.BARE);
    private static final SqlSource U = new SqlSource.Table("U", "u", List.of(), false, Map.of(), NameQuoting.BARE);
    private static final SqlExpr N = new SqlExpr.Column("t", "N");
    private static final SqlExpr FALSE = new SqlExpr.BoolLit(false);
    private static final SqlExpr TRUE = new SqlExpr.BoolLit(true);
    private static final SqlExpr NOT_ZERO = Call.of(SqlFn.NOT_EQUAL, N, new SqlExpr.IntLit(0));
    private static final SqlExpr ZERO = Call.of(SqlFn.EQUAL, N, new SqlExpr.IntLit(0));
    private static final SqlExpr SMALL = Call.of(SqlFn.LESS, N, new SqlExpr.IntLit(50));
    private static final SqlExpr RAISES = Call.of(SqlFn.GREATER,
            Call.of(SqlFn.DIVIDE, new SqlExpr.IntLit(100), N), new SqlExpr.IntLit(5));
    private static final SqlExpr RAISES_TOO = Call.of(SqlFn.LESS,
            Call.of(SqlFn.DIVIDE, new SqlExpr.IntLit(7), N), new SqlExpr.IntLit(3));

    @Test
    void anAndReadAsAValueTestsTheSidesBeforeTheOneThatCanRaise() {
        assertEquals(when(not(NOT_ZERO), FALSE, and(NOT_ZERO, RAISES)), asAValue(and(NOT_ZERO, RAISES)));
        assertEquals(when(not(and(NOT_ZERO, SMALL)), FALSE, and(NOT_ZERO, SMALL, RAISES)),
                asAValue(and(NOT_ZERO, SMALL, RAISES)));
        assertEquals(when(not(NOT_ZERO), FALSE, and(NOT_ZERO, RAISES, SMALL)),
                asAValue(and(NOT_ZERO, RAISES, SMALL)));
    }

    @Test
    void anOrReadAsAValueDoesToo() {
        assertEquals(when(ZERO, TRUE, or(ZERO, RAISES)), asAValue(or(ZERO, RAISES)));
    }

    @Test
    void eachSideThatCanRaiseIsBehindEverySideBeforeIt() {
        SqlExpr second = when(not(RAISES), FALSE, and(RAISES, RAISES_TOO));
        assertEquals(when(not(NOT_ZERO), FALSE, and(NOT_ZERO, second)), asAValue(and(NOT_ZERO, RAISES, RAISES_TOO)));
    }

    @Test
    void aChainIsOneListOfSidesHoweverItsPairsAreNested() {
        SqlExpr flat = asAValue(and(NOT_ZERO, RAISES, RAISES_TOO));
        assertEquals(flat, asAValue(and(and(NOT_ZERO, RAISES), RAISES_TOO)));
        assertEquals(flat, asAValue(and(NOT_ZERO, and(RAISES, RAISES_TOO))));
        assertEquals(flat, asAValue(and(new SqlExpr.Group(and(NOT_ZERO, RAISES)), RAISES_TOO)));
        // five sides, a pair at a time: every guard is written twice and the last side once
        SqlExpr pairs = and(and(and(and(NOT_ZERO, RAISES), RAISES_TOO), RAISES), RAISES_TOO);
        assertEquals(asAValue(and(NOT_ZERO, RAISES, RAISES_TOO, RAISES, RAISES_TOO)), asAValue(pairs));
        assertEquals(4, cases(asAValue(pairs)));
        // an OR inside an AND is a side of its own, with its own sides in order
        SqlExpr either = when(ZERO, TRUE, or(ZERO, RAISES));
        assertEquals(when(not(either), FALSE, and(either, RAISES_TOO)), asAValue(and(or(ZERO, RAISES), RAISES_TOO)));
        // and a nested chain that no later side of can raise is the chain it was
        SqlExpr quiet = and(and(SMALL, NOT_ZERO), ZERO);
        assertEquals(quiet, asAValue(quiet));
    }

    @Test
    void aGuardThatIsNeverNullIsWrittenOnce() {
        SqlExpr held = Call.of(SqlFn.IS_NOT_NULL, N);
        SqlExpr none = Call.of(SqlFn.IS_NULL, N);
        assertEquals(when(held, RAISES, FALSE), asAValue(and(held, RAISES)));
        assertEquals(when(none, TRUE, RAISES), asAValue(or(none, RAISES)));
    }

    @Test
    void whereNoLaterSideCanRaiseItStaysAsItIs() {
        assertEquals(and(SMALL, NOT_ZERO), asAValue(and(SMALL, NOT_ZERO)));
        assertEquals(and(RAISES, NOT_ZERO), asAValue(and(RAISES, NOT_ZERO)));
        assertEquals(or(RAISES, ZERO), asAValue(or(RAISES, ZERO)));
    }

    @Test
    void itIsAValueUnderANotAndAsAnArgumentAndInACasesBranch() {
        SqlExpr written = when(not(NOT_ZERO), FALSE, and(NOT_ZERO, RAISES));
        assertEquals(not(written), asAValue(not(and(NOT_ZERO, RAISES))));
        assertEquals(Call.of(SqlFn.COALESCE, written, FALSE), asAValue(Call.of(SqlFn.COALESCE, and(NOT_ZERO, RAISES), FALSE)));
        assertEquals(branch(SMALL, written), asAValue(branch(SMALL, and(NOT_ZERO, RAISES))));
        SqlExpr inside = new SqlExpr.ScalarSubquery(select(and(NOT_ZERO, RAISES)));
        assertEquals(new SqlExpr.ScalarSubquery(select(written)), asAValue(inside));
    }

    @Test
    void aTestStaysAnAnd() {
        SqlExpr and = and(NOT_ZERO, RAISES);
        SqlSelect tested = (SqlSelect) SidesInOrder.of(select(N).withWhere(and).withHaving(and).withQualify(and));
        assertEquals(and, tested.where());
        assertEquals(and, tested.having());
        assertEquals(and, tested.qualify());
        SqlSource.Join joined = new SqlSource.Join(T, U, SqlSource.Join.Kind.INNER, and);
        assertEquals(and, ((SqlSource.Join) ((SqlSelect) SidesInOrder.of(SqlSelect.starOf(joined))).from()).on());
        assertEquals(branch(and, TRUE), asAValue(branch(and, TRUE)));
        assertEquals(and(SMALL, or(ZERO, RAISES)),
                ((SqlSelect) SidesInOrder.of(select(N).withWhere(and(SMALL, or(ZERO, RAISES))))).where());
    }

    @Test
    void aValueInsideATestIsWritten() {
        SqlExpr written = when(not(NOT_ZERO), FALSE, and(NOT_ZERO, RAISES));
        assertEquals(not(written), ((SqlSelect) SidesInOrder.of(select(N).withWhere(not(and(NOT_ZERO, RAISES))))).where());
        assertEquals(and(SMALL, Call.of(SqlFn.EQUAL, written, TRUE)), ((SqlSelect) SidesInOrder.of(
                select(N).withWhere(and(SMALL, Call.of(SqlFn.EQUAL, and(NOT_ZERO, RAISES), TRUE))))).where());
    }

    @Test
    void aCopyOfAGroupKeyIsWrittenAsTheKeyIs() {
        SqlExpr key = and(NOT_ZERO, RAISES);
        SqlExpr written = when(not(NOT_ZERO), FALSE, and(NOT_ZERO, RAISES));
        SqlSelect grouped = select(key).withGroupBy(List.of(key));
        SqlSelect read = (SqlSelect) SidesInOrder.of(grouped.withHaving(key).withQualify(or(new SqlExpr.Group(key), SMALL)));
        assertEquals(List.of(written), read.groupBy());
        assertEquals(written, read.projections().get(0).expr());
        assertEquals(written, read.having());
        assertEquals(or(new SqlExpr.Group(written), SMALL), read.qualify());
        // in a CASE's test too, an if over the key
        SqlSelect branched = (SqlSelect) SidesInOrder.of(select(branch(key, TRUE)).withGroupBy(List.of(key)));
        assertEquals(branch(written, TRUE), branched.projections().get(0).expr());
        // a select's filter is read before it groups
        assertEquals(key, ((SqlSelect) SidesInOrder.of(select(N).withGroupBy(List.of(key)).withWhere(key))).where());
        // a test that is no key of its select stays the AND it was, in a select inside one that is grouped by it too
        SqlSelect inner = select(N).withWhere(key);
        SqlSelect outer = (SqlSelect) SidesInOrder.of(
                select(new SqlExpr.Exists(inner)).withGroupBy(List.of(key)).withHaving(SMALL));
        assertEquals(new SqlExpr.Exists(inner), outer.projections().get(0).expr());
        assertEquals(SMALL, outer.having());
    }

    /** The price of keeping a guard's NULL: a guard that is itself such a CASE is written twice, so the first side of
     *  {@code ((((a AND r1) OR r2) AND r3) OR r4)} doubles at each level. In a list's lambda nothing shares the
     *  copies; a form that writes such a guard once makes every count here 2. */
    @Test
    void aGuardThatIsItselfSuchACaseDoublesAtEachLevel() {
        SqlExpr nest = NOT_ZERO;
        for (int level = 1; level <= 8; level++) {
            nest = level % 2 == 1 ? and(nest, RAISES) : or(nest, RAISES);
            SqlExpr body = ((SqlExpr.Lambda) asAValue(new SqlExpr.Lambda(List.of("a"), nest))).body();
            assertEquals(1 << level, copies(body, NOT_ZERO), "levels: " + level);
        }
    }

    private static int copies(SqlExpr e, SqlExpr part) {
        int[] n = {0};
        LetBinding.mapExpr(e, x -> {
            if (x.equals(part)) {
                n[0]++;
            }
            return null;
        });
        return n[0];
    }

    private static int cases(SqlExpr e) {
        int[] n = {0};
        LetBinding.mapExpr(e, x -> {
            if (x instanceof SqlExpr.Case) {
                n[0]++;
            }
            return null;
        });
        return n[0];
    }

    private static SqlExpr asAValue(SqlExpr e) {
        return ((SqlSelect) SidesInOrder.of(select(e))).projections().get(0).expr();
    }

    private static SqlSelect select(SqlExpr e) {
        OutputCol v = new OutputCol("v", SqlType.Scalar.BOOLEAN, false);
        return new SqlSelect(List.of(new SqlSelect.Projection(e, "v", v)), false, T, null, List.of(), null, null,
                List.of(), null, null, List.of(v));
    }

    private static SqlExpr and(SqlExpr... sides) {
        return Call.of(SqlFn.AND, sides);
    }

    private static SqlExpr or(SqlExpr... sides) {
        return Call.of(SqlFn.OR, sides);
    }

    private static SqlExpr not(SqlExpr e) {
        return Call.of(SqlFn.NOT, e);
    }

    /** The CASE the rule writes. */
    private static SqlExpr when(SqlExpr test, SqlExpr then, SqlExpr otherwise) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(test, then)), otherwise, SqlExpr.Reason.OPERATOR);
    }

    /** A CASE of the query's own, an {@code if}. */
    private static SqlExpr branch(SqlExpr test, SqlExpr then) {
        return new SqlExpr.Case(List.of(new SqlExpr.Case.When(test, then)), FALSE, SqlExpr.Reason.USER);
    }
}
