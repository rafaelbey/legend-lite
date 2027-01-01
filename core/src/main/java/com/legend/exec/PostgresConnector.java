// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.executionplan.DatabaseType;
import com.legend.executionplan.ConnectionSpecification;
import com.legend.result.Batch;


/** Postgres's sessions: a server, reached by its coordinates. */
final class PostgresConnector implements DatabaseConnector {

    static final PostgresConnector INSTANCE = new PostgresConnector();

    private PostgresConnector() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.Postgres;
    }

    /** {@inheritDoc} No: pgjdbc answers a column's type name by reading {@code pg_catalog} for a table's column
     *  (42.7.13: {@code getColumnTypeName} asks {@code isAutoIncrement}, to call an int8 a bigserial; read from
     *  the driver's classes by the audit of the serving path's phase 5, 2026-12-15, not measured on a server). What
     *  it reports {@code BIGINT} is an {@code int8} or an {@code oid}, each a signed 64-bit integer's value. */
    @Override
    public boolean namesResultTypes() {
        return false;
    }

    /** {@inheritDoc} Microseconds, all that a timestamp of its own holds. */
    @Override
    public Batch.Unit timestampUnit(String typeName) {
        return Batch.Unit.MICROSECOND;
    }

    @Override
    public String jdbcProduct() {
        return "PostgreSQL";
    }

    @Override
    public Sessions.Opening opening(com.legend.executionplan.Connection def) {
        if (def.specification() instanceof ConnectionSpecification.StaticDatasource(String host, int port,
                String database)) {
            // the model's words are the host and the name and nothing more: the driver reads its settings, another role
            // or another host among them, from the rest of the address
            if (!host.matches("[A-Za-z0-9._-]+|\\[[0-9A-Fa-f:.]+\\]")) {
                throw new com.legend.error.NotImplementedException("connection '" + def.qualifiedName() + "' names the"
                        + " host '" + host + "', which is no host's name");
            }
            return new Sessions.Opening.Url("jdbc:postgresql://" + host + ":" + port + "/"
                    + java.net.URLEncoder.encode(database, java.nio.charset.StandardCharsets.UTF_8));
        }
        return DatabaseConnector.refused(def);
    }

    /** {@inheritDoc} A login that has not answered within 10 seconds ends, the run's failure (PgJDBC's
     *  {@code loginTimeout}, in seconds; by default it waits forever: on the pool trial's network gone quiet,
     *  2026-12-13, results/29, an open was still waiting at 60 seconds, where HikariCP's, which sets it, ended at 5).
     *  The TCP connect's own bound is the driver's ({@code connectTimeout}: 10 seconds by default). Its keepalive's
     *  times are its sockets' ({@link KeepAliveSockets}); the driver has a switch for it alone, and turns it off on any
     *  socket where that is not set. */
    @Override
    public java.util.Properties serverAccess() {
        java.util.Properties access = new java.util.Properties();
        access.setProperty("loginTimeout", String.valueOf(OPENS_WITHIN.toSeconds()));
        access.setProperty("tcpKeepAlive", "true");
        access.setProperty("socketFactory", KeepAliveSockets.class.getName());
        return access;
    }

    /** {@inheritDoc} With a user and a password. */
    @Override
    public java.util.@com.legend.base.Nullable Properties signsIn(com.legend.executionplan.AuthenticationSpec auth,
            java.util.function.UnaryOperator<String> secret) {
        if (!(auth instanceof com.legend.executionplan.AuthenticationSpec.VaultUserNamePassword names)) {
            return null;
        }
        String base = names.baseVaultReference() == null ? "" : names.baseVaultReference();
        java.util.Properties signed = new java.util.Properties();
        signed.setProperty("user", secret.apply(base + names.userNameVaultReference()));
        signed.setProperty("password", secret.apply(base + names.passwordVaultReference()));
        return signed;
    }

    /** {@inheritDoc} By the ticket on the thread and no other sign-in, the session encrypted by Kerberos. The sign-in is
     *  bounded by its reads, never by {@code loginTimeout}: the driver keeps that by opening on a thread of its own,
     *  which has no ticket (Java 25: a thread takes none from the one that made it). */
    @Override
    public java.util.Properties callerAccess() {
        java.util.Properties access = serverAccess();
        access.remove("loginTimeout");
        access.setProperty("socketTimeout", String.valueOf(OPENS_WITHIN.toSeconds()));
        access.setProperty("jaasLogin", "false");
        access.setProperty("gssEncMode", "require");
        access.setProperty("requireAuth", "gss");
        return access;
    }

    @Override
    public String callerService(com.legend.executionplan.Connection def) {
        // the driver's own name for the service (its kerberosServerName), at the host opening() let through
        return "postgres/" + ((ConnectionSpecification.StaticDatasource) def.specification()).host();
    }

    /** {@inheritDoc} Yes: PostgreSQL's dialect leaves nothing on a session but what its transaction holds (a staged
     *  table is dropped within it), and its session statement (the time zone) holds once run as the connection opens
     *  ({@code ServerPoolPostgresTest} proves both). */
    @Override
    public boolean pooled() {
        return true;
    }

    @Override
    public String storelessDeclaration() {
        throw new IllegalArgumentException(type() + " is a server: its storeless runtime declares the session's"
                + " coordinates (onServer)");
    }

    /** {@inheritDoc} No: {@code Postgres} is a server. */
    @Override
    public boolean inProcess() {
        return false;
    }

    /** {@inheritDoc} Yes: Postgres aborts the transaction on a failed statement ("current transaction is aborted, commands ignored until end of transaction block"). */
    @Override
    public boolean abortsTransactionOnError() {
        return true;
    }

    /** {@inheritDoc} Yes: its driver takes autocommit off, a commit and a rollback. */
    @Override
    public boolean takesTransactions() {
        return true;
    }

    /** {@inheritDoc} 1,000: asked for a fetch size inside a transaction ({@link #fetchesInTransaction}), pgjdbc reads
     *  the answer as a cursor; 5,000,000 rows read under a heap of 96 MiB, where read whole they failed that heap and
     *  took 780 MiB of a larger one (the serving path's step 4,
     *  docs/records/serving-path-2026-12-11/HOMEWORK.md 19). */
    @Override
    public int fetchRows() {
        return 1_000;
    }

    /** {@inheritDoc} Yes: pgjdbc does not use a fetch size in autocommit (HOMEWORK.md 19), so a read of typed rows
     *  runs in a transaction of its own (the serving path's D10, ruled 2026-12-13). */
    @Override
    public boolean fetchesInTransaction() {
        return true;
    }
}
