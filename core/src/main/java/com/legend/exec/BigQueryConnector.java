// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.executionplan.AuthenticationSpec;
import com.legend.executionplan.ConnectionSpecification;
import com.legend.executionplan.DatabaseType;

import java.util.Properties;
import java.util.function.UnaryOperator;

/** BigQuery's sessions: a declared connection's project and dataset, signed in to by the credentials Google's own tools
 *  find, or a test harness's; a session handed to execution is checked against its driver's product name. Its driver is
 *  the one of whoever runs on it. */
final class BigQueryConnector implements DatabaseConnector {

    static final BigQueryConnector INSTANCE = new BigQueryConnector();

    private BigQueryConnector() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.BigQuery;
    }

    /** Google's BigQuery JDBC driver (measured, google-cloud-bigquery-jdbc 1.6.0). */
    @Override
    public String jdbcProduct() {
        return "Google BigQuery";
    }

    /** {@inheritDoc} The address legend-engine makes of them ({@code BigQueryManager.buildURL}), in a session, which a
     *  table of its own needs. */
    @Override
    public Sessions.Opening opening(com.legend.executionplan.Connection def) {
        return switch (def.specification()) {
            case ConnectionSpecification.BigQuery b -> new Sessions.Opening.Url(
                    "jdbc:bigquery://https://www.googleapis.com/bigquery/v2:443;ProjectId=" + part(def, b.projectId())
                            + ";DefaultDataset=" + part(def, b.defaultDataset()) + ";EnableSession=1;");
            default -> DatabaseConnector.refused(def);
        };
    }

    /** {@code named}, which the address holds as it is: one that would end its property is refused. */
    private static String part(com.legend.executionplan.Connection def, String named) {
        if (named.contains(";")) {
            throw new IllegalArgumentException("connection '" + def.qualifiedName() + "' names '" + named
                    + "', which is no project or dataset of BigQuery's");
        }
        return named;
    }

    /** {@inheritDoc} With the credentials the environment holds, which the driver looks for as every client of Google's
     *  does. */
    @Override
    public @Nullable Properties signsIn(AuthenticationSpec auth, UnaryOperator<String> secret) {
        if (!(auth instanceof AuthenticationSpec.GCPApplicationDefaultCredentials)) {
            return null;
        }
        Properties signed = new Properties();
        signed.setProperty("OAuthType", "3");
        return signed;
    }

    /** {@inheritDoc} No: {@code BigQuery} is a server. */
    @Override
    public boolean inProcess() {
        return false;
    }

    /** {@inheritDoc} No: BigQuery holds no transaction the platform opens across statements (none is kept in a turn). */
    @Override
    public boolean abortsTransactionOnError() {
        return false;
    }

    /** {@inheritDoc} No: its driver takes one, but one whose program dies, or is told to stop, holds the tables it changed
     *  against every other program until its session ends, hours later. A text that begins a transaction ends it too,
     *  whatever becomes of its program, so long as it is not told to stop ({@link #stopsAStatement}). */
    @Override
    public boolean takesTransactions() {
        return false;
    }

    /** {@inheritDoc} It refuses at once the second of two transactions that change one table, a change of a table's
     *  making that is the sixth in ten seconds, and a statement that is one too many its user sends in a second: that
     *  one before it has begun, where a request that asks after a statement already begun is not sent again. */
    @Override
    public boolean lostItsTurn(String refusal) {
        return refusal.contains("due to concurrent update") || refusal.contains("too many table update operations")
                || refusal.contains("too many api requests per user per method for this user_method (JobService.query)");
    }

    /** {@inheritDoc} No: a text stopped after it began a transaction does not run its own undoing, and the tables it
     *  changed are then held against every other program. Neither a rollback, which finds no transaction, nor the end of
     *  its session lets go of them. */
    @Override
    public boolean stopsAStatement() {
        return false;
    }

    /** {@inheritDoc} Yes: its {@code executeQuery} refuses a text of more than one statement. */
    @Override
    public boolean answersRowsAfterCounts() {
        return true;
    }

    /** {@inheritDoc} The dialect's {@code dropsDecimalTrailingZeros} until D72 (2026-10-30), carried: The driver hands an ARRAY as a java.sql.Array and a STRUCT as a java.sql.Struct (measured:
     *  BigQueryJsonArray, BigQueryJsonStruct), DATETIME and TIMESTAMP as java.sql.Timestamp, and NUMERIC and BIGNUMERIC
     *  as a BigDecimal with its trailing zeros dropped ({@code BIGNUMERIC '3.0'} reads 3, measured): the column's
     *  declared scale is the value's own, so the reader pads the digits back, never rounding. */
    @Override
    public DatabaseConnector.Decoding decoding() {
        return new DatabaseConnector.Decoding(true, true, false, false, false, true);
    }

    /** {@inheritDoc} 0: not run (the serving path's step 4 ran SQLite's, H2's, PostgreSQL's and MariaDB's drivers:
     *  docs/records/serving-path-2026-12-11/HOMEWORK.md 19). */
    @Override
    public int fetchRows() {
        return 0;
    }

    /** {@inheritDoc} No: it asks no fetch size ({@link #fetchRows}). */
    @Override
    public boolean fetchesInTransaction() {
        return false;
    }
}
