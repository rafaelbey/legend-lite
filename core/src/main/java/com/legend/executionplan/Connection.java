// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.executionplan;

import java.util.List;
import java.util.Objects;

/**
 * A CONNECTION AS THE PLAN DESCRIBES IT (docs/PLAN_AS_DATA_2026_11_07.md 2.6, the user's ruling of 2026-11-08: the plan
 * stops holding the model's {@code ConnectionDefinition} and holds its own, FAITHFUL): the definition's own fields --
 * its qualified name (every refusal names it), its store, the database it declares, its specification (each kept as its
 * own variant: {@code LocalH2} is not {@code InMemory}) and its authentication (each kept distinct: references, never a
 * secret -- a vault key or a {@code kind:key} reference read at open). Exec's connector renders the URL at open. The
 * planner copies it from the model's definition ({@code planner/ConnectionPlans}).
 *
 * <p>{@code queryTimeOutInSeconds}: the connection's, as declared, or null where it declares none. Exec bounds a run
 * that reaches the connection by it, from the run's start: the run is stopped at its deadline or at this, whichever
 * comes first (the serving path's follow-up, ruled by the user 2026-12-13: "1 - B yes"; register row
 * {@code connection-query-timeout-bounds-the-run}); 0 bounds nothing, as a driver's query timeout of 0 does, and a
 * negative one is refused when a run reaches it ({@code exec.PlanRunner.bound}).
 *
 * <p>{@code catalogs}: the catalogs its statements read and change tables in beside its own database, which whoever opens
 * it tells the database of.
 */
public record Connection(String qualifiedName, @com.legend.base.Nullable String storeName, DatabaseType databaseType,
        ConnectionSpecification specification, AuthenticationSpec authentication,
        @com.legend.base.Nullable Long queryTimeOutInSeconds, List<Catalog> catalogs) {

    public Connection {
        Objects.requireNonNull(qualifiedName, "Qualified name cannot be null");
        Objects.requireNonNull(databaseType, "Database type cannot be null");
        Objects.requireNonNull(specification, "Specification cannot be null");
        Objects.requireNonNull(authentication, "Authentication cannot be null");
        catalogs = List.copyOf(catalogs);
    }

    public Connection(String qualifiedName, @com.legend.base.Nullable String storeName, DatabaseType databaseType,
            ConnectionSpecification specification, AuthenticationSpec authentication,
            @com.legend.base.Nullable Long queryTimeOutInSeconds) {
        this(qualifiedName, storeName, databaseType, specification, authentication, queryTimeOutInSeconds, List.of());
    }

    /** This connection, its statements' tables in {@code catalog} too. */
    public Connection with(Catalog catalog) {
        return new Connection(qualifiedName, storeName, databaseType, specification, authentication, queryTimeOutInSeconds,
                java.util.stream.Stream.concat(catalogs.stream(), java.util.stream.Stream.of(catalog)).toList());
    }

    /** A catalog of Iceberg tables: the {@code name} its statements call it by, its address and the warehouse there, and
     *  what signs in, by the names of its secrets. {@code connection}: the model's connection that says so. A session is signed
     *  in to it by the one of {@code signsIn} that its runner has the values of, and then {@code attach}. */
    public record Catalog(String name, String connection, String uri, String warehouse,
            AuthenticationSpec authentication, List<SignIn> signsIn, String attach) {

        public Catalog {
            signsIn = List.copyOf(signsIn);
        }

        /** The statement that tells its database of it, once one has said who signs in. */
        public PlannedSql attached() {
            return PlannedSql.fromPlan(attach);
        }
    }

    /** A statement that says who signs in to a catalog, and what each {@code ?} of it stands for, in order: whoever runs it
     *  binds a value to each, which is in no plan. */
    public record SignIn(String statement, List<Value> values) {

        public SignIn {
            values = List.copyOf(values);
        }

        public PlannedSql planned() {
            return PlannedSql.fromPlan(statement);
        }

        /** What a value is: {@code id} and {@code secret}, the two that the catalog's {@code authentication} names; or
         *  {@code token}, one that somebody was given for it. */
        public enum Value { id, secret, token }
    }
}
