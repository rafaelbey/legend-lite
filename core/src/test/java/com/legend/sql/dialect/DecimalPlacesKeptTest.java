// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.sql.dialect;

import com.legend.Compiler;
import com.legend.database.Databases;
import com.legend.testbackend.StorelessRuntime;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** {@link DecimalPlacesKept}: the statements of queries that take one of two decimals. What they answer, the list that every
 *  runner is held to holds (engine-client's typed-answers.json). */
class DecimalPlacesKeptTest {

    private static final String TOTALS = "#TDS\n k:String, x:Decimal, y:Decimal\n a, 1.5, 2.2525\n#"
            + "->groupBy(~[k], ~[x: r|$r.x : v|$v->sum(), y: r|$r.y : v|$v->sum()])";

    private static String statement(String query) {
        return Compiler.query(Compiler.compileModel(StorelessRuntime.with("", Databases.PLATFORM)), query)
                .executionPlan(StorelessRuntime.RUNTIME).answerSql().statement().replaceAll("\\s+", " ");
    }

    private static void says(String statement, String words) {
        assertTrue(statement.contains(words), statement);
    }

    @Test
    void aTotalIsReadWithThePlacesOfWhatItIsBeside() {
        says(statement("|" + TOTALS + "->extend(~m: r|if($r.k == 'a', |1.5004D, |$r.x->toOne()))"),
                "THEN 1.5004 ELSE CAST(t0.x AS DECIMAL(38, 4)) END AS m");
        says(statement("|" + TOTALS + "->extend(~m: r|$r.x->orElse($r.y->toOne()))"),
                "coalesce(CAST(t0.x AS DECIMAL(38, 4)), t0.y) AS m");
        says(statement("|" + TOTALS + "->extend(~m: r|[$r.x->toOne(), $r.y->toOne(), 0.00005D]->min())"),
                "list_min([CAST(t0.x AS DECIMAL(38, 5)), CAST(t0.y AS DECIMAL(38, 5)), 0.00005]) AS m");
    }

    @Test
    void soIsOneThatIsLookedForAndAListThatHasOne() {
        says(statement("|" + TOTALS + "->extend(~m: r|[2.2525D, 2.2549D]->contains($r.x->toOne()))"),
                "list_contains([2.2525, 2.2549], CAST(t0.x AS DECIMAL(38, 4)))");
        says(statement("|" + TOTALS + "->extend(~m: r|[2.2525D, 2.2549D]->indexOf($r.x->toOne()))"),
                "lambda x: x IS NOT NULL), CAST(t0.x AS DECIMAL(38, 4)))");
        says(statement("|" + TOTALS + "->filter(r|$r.x->in(" + TOTALS + "->select(~[y])))"),
                "CAST(SUM(_tds0.x) AS DECIMAL(38, 4)) IN (SELECT t0.y FROM");
        says(statement("|" + TOTALS + "->filter(r|0.00005D->lessThanAll(" + TOTALS + "->select(~[x])))"),
                "0.00005 < ALL (SELECT CAST(t0.x AS DECIMAL(38, 5)) FROM");
        says(statement("|" + TOTALS + "->extend(~m: r|[$r.x->toOne()]->add(0.00005D)->size())"),
                "list_append(CAST([t0.x] AS DECIMAL(38, 5)[]), 0.00005)");
        says(statement("|" + TOTALS + "->extend(~m: r|if($r.k == 'a', |[$r.x->toOne(), 1.0D], |[0.00005D, 0.00001D])->max())"),
                "THEN CAST([t0.x, 1.0] AS DECIMAL(38, 5)[]) ELSE [0.00005, 0.00001] END");
    }

    @Test
    void besideANumberThatTheRunHandsOverItHasThePlacesOfADecimalWhoseDigitsAreNotSaid() {
        for (String type : new String[] {"Decimal", "Number"}) {
            says(statement("{p: " + type + "[1]|" + TOTALS + "->extend(~m: r|if($r.k == 'a', |$p * 2, |$r.x->toOne()))}"),
                    "ELSE CAST(t0.x AS DECIMAL(38, 18)) END AS m");
        }
    }

    @Test
    void ofTwoTablesPutTogetherTheOneWithTotalsIsReadSo() {
        says(statement("|" + TOTALS + "->select(~[x])->concatenate(" + TOTALS + "->select(~[y])->rename(~y, ~x))"),
                "SELECT CAST(SUM(_tds0.x) AS DECIMAL(38, 4)) AS x FROM");
    }

    @Test
    void whatNeedsNoMoreThanADecimalHoldsIsLeftAsItIs() {
        for (String query : new String[] {"->extend(~m: r|if($r.k == 'a', |1.5D, |$r.x->toOne()))",
            "->extend(~m: r|if($r.k == 'a', |1.50045, |$r.x->toOne()))", "->extend(~m: r|if($r.k == 'a', |1, |$r.x->toOne()))",
            "->filter(r|$r.x > $r.y)", "->extend(~m: r|$r.x->toOne() + $r.y->toOne())", "->concatenate(" + TOTALS + ")"}) {
            String statement = statement("|" + TOTALS + query);
            assertFalse(statement.contains("AS DECIMAL(38"), statement);
        }
    }
}
