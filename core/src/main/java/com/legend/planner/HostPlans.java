// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.planner;

import com.legend.TypedQuery;
import com.legend.base.Nullable;
import com.legend.cache.Hash;
import com.legend.database.Databases;
import com.legend.executionplan.ExecutionPlan;
import com.legend.sql.SqlDml;
import com.legend.sql.SqlQuery;
import com.legend.sql.dialect.RenderedStatement;
import com.legend.sql.dialect.SqlDialect;

import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;

/**
 * A QUERY'S PLAN AS A HOST THAT HAS NO DRIVER OF JAVA'S TAKES IT, a page or Python by itself (docs/designs/
 * 2026-12-26-query-from-anywhere.md). Java's driver takes a value for each {@code ?}, and tells its session by itself how to
 * write a date and a double as text; what a page and Python send a statement with may do neither. So a statement that takes
 * values is there a second time, each value named once, rendered from the same tree by the same dialect; and its session
 * says what that driver would have said. A plan that Java runs has neither.
 */
public final class HostPlans {

    private HostPlans() {
    }

    /** {@code plan}, the one of {@code query} on {@code runtime}, for a host. */
    public static ExecutionPlan of(ExecutionPlan plan, TypedQuery query, @Nullable String runtime) {
        return new ExecutionPlan(plan.parameters(), switch (plan.root()) {
            case ExecutionPlan.TdsResult r -> new ExecutionPlan.TdsResult(r.shape(), r.columns(), handed(r.sql()));
            case ExecutionPlan.Keyed k -> new ExecutionPlan.Keyed(handed(k.keys()), k.keysOf(), k.admitted(), k.keyFields(),
                    k.outputs(), k.perKeyAt(), handed(k.body()), k.snapshot(), k.maxColumns(), k.shape());
            case ExecutionPlan.Sequence s -> new ExecutionPlan.Sequence(s.first(), steps(s.steps(), query, runtime), s.after());
            case ExecutionPlan.Update u -> u;
            case ExecutionPlan.Check c -> c;
            case ExecutionPlan.Effect e -> e;
            case ExecutionPlan.Load l -> l;
            case ExecutionPlan.Constant c -> c;
        }, plan.writes());
    }

    /** The steps of a plan of several, whose one session is told nothing more. A plan keeps no tree of a write: where one takes a
     *  value, the program is planned again for what it was rendered from. */
    private static List<ExecutionPlan.Node> steps(List<ExecutionPlan.Node> steps, TypedQuery query, @Nullable String runtime) {
        List<PlannedStep> planned = steps.stream().anyMatch(s -> s instanceof ExecutionPlan.Update u && takesAny(u.sql()))
                ? PlanMaker.read(query, runtime, Set.of(), false).steps() : List.of();
        return IntStream.range(0, steps.size()).mapToObj(i -> step(steps.get(i),
                i < planned.size() && planned.get(i) instanceof PlannedStep.Product p ? p.write() : null)).toList();
    }

    private static ExecutionPlan.Node step(ExecutionPlan.Node step, @Nullable SqlDml write) {
        return switch (step) {
            case ExecutionPlan.TdsResult r -> new ExecutionPlan.TdsResult(r.shape(), r.columns(), r.sql().handed(r.sql().target(), named(r.sql())));
            case ExecutionPlan.Check c -> new ExecutionPlan.Check(c.sql().handed(c.sql().target(), named(c.sql())));
            case ExecutionPlan.Update u when write != null -> new ExecutionPlan.Update(u.sql().handed(u.sql().target(),
                    named(u.sql(), dialect(u.sql()).renderNamed(write))), u.count());
            case ExecutionPlan.Node other -> other;
        };
    }

    private static ExecutionPlan.Sql handed(ExecutionPlan.Sql sql) {
        return sql.handed(Targets.telling(sql.target(), dialect(sql).landingSessionSetup()), named(sql));
    }

    private static SqlDialect dialect(ExecutionPlan.Sql sql) {
        return Databases.dialect(ConnectionPlans.model(sql.target().database().type()));
    }

    /** Whether {@code sql} takes a value that is not its own rows. */
    private static boolean takesAny(ExecutionPlan.Sql sql) {
        return sql.slots().stream().anyMatch(s -> !(s.binding() instanceof ExecutionPlan.Binding.Payload));
    }

    private static ExecutionPlan.@Nullable Named named(ExecutionPlan.Sql sql) {
        if (sql.tree() == null || !takesAny(sql)) {
            return null;
        }
        SqlQuery tree = DataSources.withPayloads(sql.tree(), sql.content());
        return DataSources.namesPayloads(tree) ? null : named(sql, dialect(sql).renderNamed(tree));
    }

    /** {@code sql}'s values as {@code again}, a render of the same with them named, has them. */
    private static ExecutionPlan.@Nullable Named named(ExecutionPlan.Sql sql, @Nullable RenderedStatement again) {
        if (again == null || again.named() == null) {
            return null;
        }
        if (!again.sql().equals(sql.statement())) {
            throw new IllegalStateException("a plan's statement and the one that it was rendered from are two: " + sql.statement()
                    + " and " + again.sql());
        }
        RenderedStatement.Named named = again.named();
        return new ExecutionPlan.Named(named.sql(), named.values().stream().<ExecutionPlan.Named.Value>map(v -> switch (v) {
            case RenderedStatement.Named.Value.Parameter p -> new ExecutionPlan.Named.Value.Parameter(p.name(), p.perKey(), p.typed());
            case RenderedStatement.Named.Value.Keys k -> new ExecutionPlan.Named.Value.Keys(k.cell());
            case RenderedStatement.Named.Value.Payload rows -> new ExecutionPlan.Named.Value.Payload(Hash.ofUtf8(rows.json()).hex());
        }).toList(), PlanMaker.regions(named.regions()));
    }
}
