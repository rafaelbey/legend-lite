// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A COMPANY'S SIGN-IN AND ITS DATABASE, FOR A TEST: {@link EmbeddedKerberos}, and a Postgres that lets a person in by their
 * ticket alone, and its own administrator freely.
 */
public final class EmbeddedKerberosPostgres extends EmbeddedKerberos {

    private final Process postgres;
    private final int port;

    public EmbeddedKerberosPostgres(Path tmp) throws Exception {
        this(tmp, false);
    }

    /** The company whose login server is MIT's and lets lite's account act for people towards the services it lists
     *  ({@link MitLoginServer}), which Kerby cannot. */
    public static EmbeddedKerberosPostgres restricted(Path tmp) throws Exception {
        return new EmbeddedKerberosPostgres(tmp, true);
    }

    private EmbeddedKerberosPostgres(Path tmp, boolean restricted) throws Exception {
        super(tmp, restricted);
        port = freePort();
        postgres = postgres(conf);
    }

    public int port() {
        return port;
    }

    private Connection administrator() throws SQLException {
        return administrator("postgres");
    }

    private Connection administrator(String database) throws SQLException {
        return DriverManager.getConnection("jdbc:postgresql://127.0.0.1:" + port + "/" + database + "?user=postgres");
    }

    /** What {@code query} answers the database's administrator in {@code database}: each row's values as text, or null. */
    public List<List<String>> asked(String database, String query) throws SQLException {
        try (Connection c = administrator(database); Statement s = c.createStatement(); ResultSet r = s.executeQuery(query)) {
            List<List<String>> rows = new ArrayList<>();
            while (r.next()) {
                List<String> row = new ArrayList<>();
                for (int i = 1; i <= r.getMetaData().getColumnCount(); i++) {
                    row.add(r.getString(i));
                }
                rows.add(row);
            }
            return rows;
        }
    }

    /** {@code statements} run by the database's administrator: its people, its tables and what each may read. */
    public void change(String... statements) throws SQLException {
        changeIn("postgres", statements);
    }

    /** {@link #change} in {@code database}. */
    public void changeIn(String database, String... statements) throws SQLException {
        try (Connection c = administrator(database); Statement s = c.createStatement()) {
            for (String statement : statements) {
                s.execute(statement);
            }
        }
    }

    /** How many sessions the people have open. */
    public int sessions() throws SQLException {
        try (Connection c = administrator(); Statement s = c.createStatement(); ResultSet r = s.executeQuery(
                "SELECT count(*) FROM pg_stat_activity WHERE usename IN ('alice', 'bob', 'carol')")) {
            r.next();
            return r.getInt(1);
        }
    }

    /** What the database has written of who came to it. */
    public String log() throws Exception {
        return Files.readString(dir.resolve("postgres.log"), StandardCharsets.UTF_8);
    }

    private Process postgres(Path conf) throws Exception {
        Path pinned = Runfile.property("kerberos.postgres.root").toRealPath().getParent();
        Path bin = Files.createDirectories(dir.resolve("pg/bin"));
        Files.createSymbolicLink(dir.resolve("pg/lib"), pinned.resolve("lib"));
        Files.createSymbolicLink(dir.resolve("pg/share"), pinned.resolve("share"));
        for (String program : List.of("initdb", "postgres")) {
            installed(pinned.resolve("bin").resolve(program), bin.resolve(program));
        }
        Path log = dir.resolve("postgres.log");
        Path data = dir.resolve("data");
        Process made = run(conf, log, bin.resolve("initdb").toString(), "-D", data.toString(), "-A", "trust", "-U",
                "postgres", "-E", "UTF8", "--no-locale", "--no-sync");
        if (!made.waitFor(60, TimeUnit.SECONDS) || made.exitValue() != 0) {
            throw new IllegalStateException("initdb: " + Files.readString(log));
        }
        Files.writeString(data.resolve("postgresql.conf"), """

                listen_addresses = '127.0.0.1'
                port = PORT
                unix_socket_directories = ''
                fsync = off
                log_connections = on
                krb_server_keyfile = 'KEYTAB'
                """.replace("PORT", String.valueOf(port)).replace("KEYTAB", dir.resolve("postgres.keytab").toString()),
                StandardOpenOption.APPEND);
        Files.writeString(data.resolve("pg_hba.conf"), """
                host all postgres 127.0.0.1/32 trust
                hostgssenc all all 127.0.0.1/32 gss include_realm=0 krb_realm=LITE.TEST
                """);
        Process server = run(conf, log, bin.resolve("postgres").toString(), "-D", data.toString());
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60);
        while (!Files.readString(log).contains("ready to accept connections")) {
            if (!server.isAlive() || System.nanoTime() - end > 0) {
                server.destroyForcibly();
                throw new IllegalStateException("postgres: " + Files.readString(log));
            }
            Thread.sleep(20);
        }
        return server;
    }

    /** {@code program} of conda-forge's copied, the place its installer writes a folder's path in holding this one's:
     *  as long as before, ended by zeros. */
    private void installed(Path program, Path copy) throws Exception {
        String bytes = Files.readString(program, StandardCharsets.ISO_8859_1);
        String zones = dir.resolve("pg/share/zoneinfo").toString();
        Matcher built = Pattern.compile("/home/conda/[^\0]*_h_env_placehold[^\0]*/share/zoneinfo(?=\0)").matcher(bytes);
        String done = built.replaceAll(at -> Matcher.quoteReplacement(zones
                + "\0".repeat(at.group().length() - zones.length())));
        Files.writeString(copy, done, StandardCharsets.ISO_8859_1);
        if (!copy.toFile().setExecutable(true)) {
            throw new IllegalStateException("not made executable: " + copy);
        }
    }

    private Process run(Path conf, Path log, String... command) throws Exception {
        ProcessBuilder b = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        b.environment().put("KRB5_CONFIG", conf.toString());
        b.environment().put("KRB5RCACHEDIR", dir.toString());
        return b.start();
    }

    @Override
    public void close() throws Exception {
        postgres.destroy();
        if (!postgres.waitFor(10, TimeUnit.SECONDS)) {
            postgres.destroyForcibly();
        }
        super.close();
    }
}
