// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

/** The tests' session on the server's database for a runtime of a compiled model: the same session a query on that
 *  runtime executes on (a test that seeds tables before querying shares the database) -- the runtime's target planned,
 *  then opened by the server's source. {@code ConnectionResolver.session} until slice 5 (2026-11-09): the server reads
 *  no planner. The caller closes it. */
final class ServerSessions {

    private ServerSessions() {
    }

    static com.legend.exec.Sessions.Session session(com.legend.compiler.element.ModelContext ctx, String runtimeFqn) {
        return com.legend.exec.PlanSessions.PROJECT_DATABASES.open(com.legend.planner.PlanMaker.runtimeTarget(ctx, runtimeFqn));
    }

    /** {@link #session}, for a test that WRITES the database: a database file the runtime's URL reaches is opened as
     *  the server opens it for a plan that writes ({@code PlanSessions.shared().openToChange}: read-write, where a
     *  read holds it read-only, the serving path's D27, 2026-12-13); any other database is the one a query reads. */
    static com.legend.exec.Sessions.Session changing(com.legend.compiler.element.ModelContext ctx, String runtimeFqn) {
        com.legend.executionplan.ExecutionPlan.Target target = com.legend.planner.PlanMaker.runtimeTarget(ctx, runtimeFqn);
        boolean file = target.database() instanceof com.legend.executionplan.ExecutionPlan.Database.Declared d
                && com.legend.exec.Sessions.openingFor(d.connection()) instanceof com.legend.exec.Sessions.Opening.Url;
        return file ? com.legend.exec.PlanSessions.shared().openToChange(target)
                : com.legend.exec.PlanSessions.PROJECT_DATABASES.open(target);
    }
}
