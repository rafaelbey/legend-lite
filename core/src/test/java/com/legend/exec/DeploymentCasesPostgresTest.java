// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.model.ConnectionDefinition.DatabaseType;
import com.legend.testbackend.Fixture;
import com.legend.testbackend.TestBackends;
import com.legend.testing.EmbeddedPostgres;
import org.junit.jupiter.api.AfterEach;

import java.util.ArrayList;
import java.util.List;

/** {@link DeploymentCases} on a Postgres server, which is sent each file's bytes. */
class DeploymentCasesPostgresTest extends DeploymentCases {

    private final List<Sessions.Session> databases = new ArrayList<>();

    @AfterEach
    void drop() {
        databases.forEach(Sessions.Session::close);
    }

    @Override
    DatabaseType type() {
        return DatabaseType.Postgres;
    }

    /** {@inheritDoc} It names no user, so its driver signs in as the server's own, which the target's {@code user.name}
     *  says. */
    @Override
    String database() {
        databases.add(TestBackends.postgresToDeployOn());
        String name = Fixture.on(databases.getLast()).texts("SELECT current_database()").getFirst().getFirst();
        return "type: Postgres; specification: Static { name: '" + name + "'; host: '127.0.0.1'; port: "
                + EmbeddedPostgres.shared().port() + "; }; auth: Test;";
    }
}
