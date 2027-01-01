// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.TypedQuery;
import com.legend.sql.SqlExpr;
import com.legend.sql.SqlFn;
import com.legend.sql.SqlQuery;
import com.legend.sql.SqlSource;

import java.util.Set;

/** Whether a query asks its database who is querying ({@code currentUserId()}), itself or by a view or an access point it
 *  reads: what a host asks before it sends one by a login that several people share, where the answer would be that login. */
public final class AsksWho {

    private AsksWho() {
    }

    public static boolean of(TypedQuery query, String runtime) {
        SqlQuery statement = PlanMaker.read(query, runtime, Set.of(), false).statement();
        if (statement == null) {
            throw new IllegalArgumentException("whether a query asks who is querying is told of one that a single statement"
                    + " answers");
        }
        boolean[] asks = new boolean[1];
        new com.legend.sql.SqlRewriter() {
            @Override
            protected SqlExpr expr(SqlExpr e) {
                asks[0] |= e instanceof SqlExpr.Call call && call.fn() == SqlFn.CURRENT_USER_FN;
                return e;
            }

            @Override
            protected SqlSource source(SqlSource s) {
                asks[0] |= s instanceof SqlSource.Deployed deployed && deployed.asksItsReader();
                return s;
            }
        }.rewrite(statement);
        return asks[0];
    }
}
