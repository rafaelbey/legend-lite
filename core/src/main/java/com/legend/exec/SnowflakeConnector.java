// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.exec;

import com.legend.base.Nullable;
import com.legend.caller.DatabaseToken;
import com.legend.error.DataError;
import com.legend.error.ErrorKind;
import com.legend.executionplan.AuthenticationSpec;
import com.legend.executionplan.ConnectionSpecification;
import com.legend.executionplan.DatabaseType;
import com.legend.result.Batch;

import java.net.URLEncoder;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Properties;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

/** Snowflake's sessions: signed in to at its account's address, or a test harness's; a session handed to execution is
 *  checked against its driver's product name. */
final class SnowflakeConnector implements DatabaseConnector {

    static final SnowflakeConnector INSTANCE = new SnowflakeConnector();

    private SnowflakeConnector() {
    }

    @Override
    public DatabaseType type() {
        return DatabaseType.Snowflake;
    }

    @Override
    public String jdbcProduct() {
        return "Snowflake";
    }

    /** {@inheritDoc} The address legend-engine makes of the account's parts ({@code SnowflakeManager.buildURL}); one the
     *  model leaves out is not in it. */
    @Override
    public Sessions.Opening opening(com.legend.executionplan.Connection def) {
        return switch (def.specification()) {
            case ConnectionSpecification.Snowflake s -> new Sessions.Opening.Url(address(def.qualifiedName(), s));
            default -> DatabaseConnector.refused(def);
        };
    }

    private static String address(String connection, ConnectionSpecification.Snowflake s) {
        String type = s.accountType();
        List<@Nullable String> parts = type == null ? Arrays.asList(s.accountName(), s.region(), s.cloudType())
                : switch (type) {
                    case "VPS" -> Arrays.asList(s.accountName(), s.organization(), s.region(), s.cloudType(), "privatelink");
                    case "MultiTenant" -> Arrays.asList(s.accountName(), s.region(), "privatelink");
                    default -> throw new IllegalArgumentException("connection '" + connection
                            + "' names the account type " + type + ": Snowflake's are VPS and MultiTenant");
                };
        StringBuilder url = new StringBuilder("jdbc:snowflake://");
        for (String part : parts) {
            if (part != null) {
                // who signs in is known to the host it says: each part is a name, and nothing that makes it another site's
                if (!part.matches("[\\w-]+(\\.[\\w-]+)*")) {
                    throw new IllegalArgumentException("connection '" + connection + "': '" + part + "' is no part of a"
                            + " Snowflake account's address");
                }
                url.append(part).append('.');
            }
        }
        // the driver writes an underscore of the address as a hyphen unless it is told not to
        url.append("snowflakecomputing.com/?allowUnderscoresInHost=true");
        with(url, "db", s.databaseName());
        with(url, "warehouse", s.warehouseName());
        with(url, "role", s.role());
        return url.toString();
    }

    private static void with(StringBuilder url, String property, @Nullable String value) {
        if (value != null) {
            url.append('&').append(property).append('=').append(URLEncoder.encode(value, StandardCharsets.UTF_8));
        }
    }

    /** {@inheritDoc} Its rows sent as JSON: the driver reads the format it sends them in otherwise only in a Java started with
     *  an option for it. The driver does not look for the cloud it runs in, which it does at each cloud's own address and
     *  logs as failures wherever that is not. */
    @Override
    public Properties serverAccess() {
        Properties access = new Properties();
        access.setProperty("JDBC_QUERY_RESULT_FORMAT", "JSON");
        access.setProperty("disablePlatformDetection", "true");
        return access;
    }

    /** {@inheritDoc} With a user and the private key of the public one Snowflake holds for it, the key's text encrypted
     *  under a pass phrase. */
    @Override
    public @Nullable Properties signsIn(AuthenticationSpec auth, UnaryOperator<String> secret) {
        if (!(auth instanceof AuthenticationSpec.SnowflakePublic names)) {
            return null;
        }
        Properties signed = new Properties();
        signed.setProperty("user", names.publicUserName());
        signed.setProperty("private_key_base64", Base64.getEncoder().encodeToString(pem(secret.apply(
                names.privateKeyVaultReference())).getBytes(StandardCharsets.US_ASCII)));
        signed.setProperty("private_key_pwd", secret.apply(names.passPhraseVaultReference()));
        return signed;
    }

    /** {@inheritDoc} One of the company's own sign-in service, and one a person makes on Snowflake's site. */
    @Override
    public List<String> tokenKinds() {
        return List.of("OAUTH", "PROGRAMMATIC_ACCESS_TOKEN");
    }

    /** {@inheritDoc} The token says who they are: no user is named beside it, and nobody's word taken for it. Their rows come
     *  in Arrow, the one format in which a Float has all its digits, and a time of day is read in the session's own zone,
     *  whatever the account says of either. */
    @Override
    public Properties tokenAccess(DatabaseToken token) {
        if (!ByteBuffer.class.getModule().isOpen("java.nio", SnowflakeConnector.class.getModule())) {
            String said = "Snowflake's driver reads a query's rows only in a Java that was started with"
                    + " --add-opens=java.base/java.nio=ALL-UNNAMED, and this one was not";
            throw DataError.database(ErrorKind.CONNECTION_ERROR, null, said, said, new IllegalStateException(said));
        }
        Properties signed = new Properties();
        signed.setProperty("authenticator", token.kind());
        signed.setProperty("token", token.token());
        signed.setProperty("JDBC_QUERY_RESULT_FORMAT", "ARROW");
        signed.setProperty("JDBC_USE_SESSION_TIMEZONE", "true");
        return signed;
    }

    /** {@inheritDoc} Snowflake numbers those from 390000. */
    @Override
    public boolean refusesWhoAsks(int errorCode) {
        return errorCode / 10_000 == 39;
    }

    /** {@code key} between the lines a key's file has: legend-engine takes a key without them too. */
    private static String pem(String key) {
        return key.contains("-----BEGIN ") ? key : "-----BEGIN ENCRYPTED PRIVATE KEY-----\n"
                + key.replaceAll("\\s", "").replaceAll("(.{64})", "$1\n") + "\n-----END ENCRYPTED PRIVATE KEY-----\n";
    }

    /** {@inheritDoc} No: {@code Snowflake} is a server. */
    @Override
    public boolean inProcess() {
        return false;
    }

    /** {@inheritDoc} No: Snowflake rolls back the failed statement alone; its transaction goes on. */
    @Override
    public boolean abortsTransactionOnError() {
        return false;
    }

    /** {@inheritDoc} Yes: its driver takes autocommit off, a commit and a rollback. */
    @Override
    public boolean takesTransactions() {
        return true;
    }

    /** {@inheritDoc} The dialect's {@code refetchesTimestampAsJavaTime} until D72 (2026-10-30), carried: No java.time re-fetch (measured 2026-10-11): its driver refuses getObject(int, LocalDateTime.class),
     *  "Type passed to getObject(int, Class) is unsupported". A timestamp cell keeps the driver's Timestamp;
     *  a BC date-time is designed, not built (docs/CLOUD_BACKENDS_PCT_2026_10_11.md §15). Nor does it bind one
     *  (measured 2026-11-07, the #TS island's Snowflake lane: setObject of a LocalDate is refused), so a date and a
     *  date-time parameter go as java.sql.Date and java.sql.Timestamp. */
    @Override
    public DatabaseConnector.Decoding decoding() {
        return new DatabaseConnector.Decoding(false, false, false, false, false, false);
    }

    /** {@inheritDoc} Microseconds: no count of 64 bits holds its nine digits in every year it has. A date-time of more
     *  digits is held as it is. */
    @Override
    public Batch.@Nullable Unit timestampUnit(String typeName) {
        return typeName.startsWith("TIMESTAMP") ? Batch.Unit.MICROSECOND : null;
    }

    /** Where Java's old calendar and today's part, the driver is out by days: about the end of February of a century's year
     *  that has no leap day today, and where the calendars change (4.4.0, each day of the years 1 to 2400 run through its
     *  readers). */
    private static final List<YearMonth> MISREAD = Stream.concat(
            Stream.of(100, 200, 300, 500, 600, 700, 900, 1000, 1100, 1300, 1400, 1500).flatMap(year -> Stream.of(
                    YearMonth.of(year, 2), YearMonth.of(year, 3))),
            Stream.of(YearMonth.of(1582, 9), YearMonth.of(1582, 10))).toList();

    @Override
    public List<YearMonth> monthsMisread() {
        return MISREAD;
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
