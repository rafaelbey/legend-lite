// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DatabaseType;
import com.legend.executionplan.ConnectionSpecification;


/** MariaDB's sessions: a server, reached by its coordinates through MariaDB Connector/J, which opens MySQL too
 *  (measured on MariaDB 11.4 and MySQL 8.4: one driver, one URL; {@link MySqlConnector}). */
class MariaDbConnector implements DatabaseConnector {

    static final MariaDbConnector INSTANCE = new MariaDbConnector();

    MariaDbConnector() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.MariaDB;
    }

    /** MariaDB Connector/J names the server it reached (measured, 3.5.10 on MariaDB 11.4). */
    @Override
    public String jdbcProduct() {
        return "MariaDB";
    }

    @Override
    public Sessions.Opening opening(com.legend.executionplan.Connection def) {
        if (def.specification() instanceof ConnectionSpecification.StaticDatasource(String host, int port,
                String database)) {
            return new Sessions.Opening.Url("jdbc:mariadb://" + host + ":" + port + "/" + database);
        }
        return DatabaseConnector.refused(def);
    }

    /** {@inheritDoc} A server that has not answered the handshake within {@link DatabaseConnector#OPENS_WITHIN} ends
     *  the open (the driver's {@code connectTimeout}, in milliseconds); its keepalive's times are in seconds. */
    @Override
    public java.util.Properties serverAccess() {
        java.util.Properties access = new java.util.Properties();
        access.setProperty("connectTimeout", String.valueOf(OPENS_WITHIN.toMillis()));
        access.setProperty("tcpKeepAlive", "true");
        access.setProperty("tcpKeepIdle", String.valueOf(ASKED_AFTER.toSeconds()));
        access.setProperty("tcpKeepInterval", String.valueOf(ASKED_EVERY.toSeconds()));
        access.setProperty("tcpKeepCount", String.valueOf(UNANSWERED));
        return access;
    }

    @Override
    public boolean inProcess() {
        return false;
    }

    /** {@inheritDoc} No: MariaDB and MySQL roll back the failed statement alone; the transaction goes on. */
    @Override
    public boolean abortsTransactionOnError() {
        return false;
    }

    /** {@inheritDoc} Yes: its driver takes autocommit off, a commit and a rollback. */
    @Override
    public boolean takesTransactions() {
        return true;
    }

    @Override
    public String storelessDeclaration() {
        throw new IllegalArgumentException(type() + " is a server: its storeless runtime declares the session's"
                + " coordinates (onServer)");
    }

    /** {@inheritDoc} 1,000: asked for a fetch size, MariaDB Connector/J reads the answer as a cursor, with no transaction
     *  and no property; 5,000,000 rows read under a heap of 96 MiB, the first row at 4 ms, where read whole they failed
     *  that heap and took 473 MiB of a larger one (the serving path's step 4,
     *  docs/records/serving-path-2026-12-11/HOMEWORK.md 19). */
    @Override
    public int fetchRows() {
        return 1_000;
    }

    /** {@inheritDoc} No: its driver reads by its fetch size in autocommit (HOMEWORK.md 19). */
    @Override
    public boolean fetchesInTransaction() {
        return false;
    }
}
