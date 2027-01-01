// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.testbackend.StorelessRuntime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** {@link KeysWrittenOnce}: the statements of queries whose keys take a value they are handed. What such queries answer on
 *  each database, {@code PlanCases} holds. */
class KeysWrittenOnceTest {

    private static final String ROWS = "#TDS\n v:Integer, name:String\n 1, b\n 2, c\n#";
    private static final String VALUES = "(VALUES (1, 'b'), (2, 'c')) AS _tds0(v, name)";

    private static String statement(String query) {
        return Compiler.query(Compiler.compileModel(StorelessRuntime.with("", Databases.PLATFORM)), query)
                .executionPlan(StorelessRuntime.RUNTIME).answerSql().statement().replaceAll("\\s+", " ");
    }

    @Test
    void aGroupingReadsItsKeyFromASelectBelow() {
        assertEquals("SELECT __k0.c0 AS k, SUM(__k0.c1) AS t FROM ( SELECT _tds0.v + ? AS c0, _tds0.v AS c1 FROM " + VALUES
                + " ) AS __k0 GROUP BY __k0.c0 ORDER BY __k0.c0 NULLS LAST", statement("{n: Integer[1]|" + ROWS
                + "->extend(~k: r|$r.v + $n)->groupBy(~k, ~t: r|$r.v : y|$y->sum())->sort(~k->ascending())}"));
    }

    @Test
    void whatElseItReadsIsReadThere_theOrderOfAJoinedTextToo() {
        assertEquals("SELECT __k0.c0 AS k, STRING_AGG(__k0.c1, ',' ORDER BY __k0.c2 ASC) AS s FROM ( SELECT t0.v + ? AS c0,"
                + " t0.name AS c1, t0.u_ord AS c2 FROM ( SELECT *, 0 AS u_ord FROM " + VALUES + " UNION ALL SELECT *, 1 AS u_ord"
                + " FROM (VALUES (1, 'a')) AS _tds1(v, name) ) AS t0 ) AS __k0 GROUP BY __k0.c0", statement("{n: Integer[1]|"
                + ROWS + "->concatenate(#TDS\n v:Integer, name:String\n 1, a\n#)->extend(~k: r|$r.v + $n)"
                + "->groupBy(~k, ~s: r|$r.name : y|$y->joinStrings(','))}"));
    }

    @Test
    void ofTwoKeysOneInsideTheOtherEachIsWrittenOnce() {
        assertEquals("SELECT __k0.c1 AS a, __k0.c0 AS b, SUM(__k0.c2) AS t FROM ( SELECT _tds0.v > ? AND _tds0.v < ? AS c0,"
                + " _tds0.v > ? AS c1, _tds0.v AS c2 FROM " + VALUES + " ) AS __k0 GROUP BY __k0.c1, __k0.c0",
                statement("{n: Integer[1], m: Integer[1]|" + ROWS + "->extend(~[a: r|$r.v > $n, b: r|($r.v > $n) && ($r.v < $m)])"
                        + "->groupBy(~[a, b], ~t: r|$r.v : y|$y->sum())}"));
    }

    @Test
    void distinctRowsAreSortedByTheNameOfWhatTheyShow() {
        assertEquals("SELECT DISTINCT _tds0.v + ? AS k FROM " + VALUES + " ORDER BY k NULLS LAST", statement("{n: Integer[1]|"
                + ROWS + "->extend(~k: r|$r.v + $n)->select(~k)->distinct()->sort(~k->ascending())}"));
        assertEquals("SELECT DISTINCT CAST(_tds0.v * ? AS DOUBLE) AS k FROM " + VALUES + " ORDER BY k NULLS LAST", statement(
                "{f: Float[1]|" + ROWS + "->extend(~k: r|$r.v * $f)->select(~k)->distinct()->sort(~k->ascending())}"));
    }
}
