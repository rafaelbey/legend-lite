// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;

/**
 * A LOGIN SERVER THAT LETS LITE'S ACCOUNT ACT FOR PEOPLE, FOR A TEST: MIT's own programs, its accounts in OpenLDAP
 * (tools/postgres/mit_kerberos.bzl). It lists one service for that account, {@code postgres/localhost}: the same Postgres
 * at {@code 127.0.0.1} is a service it knows and does not list. {@code carol} is marked as never to be acted for.
 */
final class MitLoginServer implements AutoCloseable {

    private static final String ADMINISTRATOR = "cn=admin,dc=lite";

    private final Path root;
    private final Path dir;
    private final Path conf;
    private final String directoryAt;
    private Process directory;
    private final int port;
    private Process kdc;

    /** Started, its accounts made, for the realm {@code conf} (a krb5.conf) names; the keys it gives in {@code keys}. */
    MitLoginServer(Path dir, Path conf, int kdcPort, int directoryPort, Path keys) throws Exception {
        root = Runfile.property("mit.kerberos.root").toRealPath().getParent();
        this.dir = Files.createDirectory(dir.resolve("mit"));
        this.conf = conf;
        this.port = kdcPort;
        directoryAt = "ldap://127.0.0.1:" + directoryPort;
        written();
        Files.writeString(this.dir.resolve("kdc.conf"), String.format(Locale.ROOT, """
                [kdcdefaults]
                 kdc_listen = ""
                 kdc_tcp_listen = 127.0.0.1:%d
                [realms]
                 LITE.TEST = {
                  database_module = ldap
                  key_stash_file = %s
                 }
                [dbmodules]
                 db_module_dir = %s
                 ldap = {
                  db_library = kldap
                  ldap_kerberos_container_dn = cn=krb,dc=lite
                  ldap_kdc_dn = %5$s
                  ldap_kadmind_dn = %5$s
                  ldap_service_password_file = %4$s
                  ldap_servers = %6$s
                 }
                [logging]
                 kdc = STDERR
                """, kdcPort, this.dir.resolve("stash"), root.resolve("usr/lib/x86_64-linux-gnu/krb5/plugins/kdb"),
                this.dir.resolve("password"), ADMINISTRATOR, directoryAt));
        ran("", "slapd", "-T", "add", "-f", file("slapd.conf"), "-l", file("top.ldif"));
        directory = directory(directoryPort);
        ran("secret\nsecret\n", "kdb5_ldap_util", "stashsrvpw", "-f", file("password"), ADMINISTRATOR);
        ran("", "kdb5_ldap_util", "-D", ADMINISTRATOR, "-w", "secret", "-H", directoryAt, "create", "-subtrees",
                "cn=krb,dc=lite", "-r", "LITE.TEST", "-s", "-P", "master");
        ran(String.format(Locale.ROOT, """
                addprinc -pw alice-password alice
                addprinc -pw bob-password bob
                addprinc -pw carol-password -allow_forwardable carol
                addprinc -randkey -maxlife "10 seconds" HTTP/localhost
                addprinc -randkey postgres/localhost
                addprinc -randkey postgres/127.0.0.1
                ktadd -k %1$s/lite.keytab HTTP/localhost
                ktadd -k %1$s/postgres.keytab postgres/localhost postgres/127.0.0.1
                """, keys), "kadmin.local");
        // the list is written in the directory: MIT's administrator has no command for it
        stopped(directory);
        ran("", "slapd", "-T", "modify", "-f", file("slapd.conf"), "-l", file("list.ldif"));
        directory = directory(directoryPort);
        kdc = kdc();
    }

    private Process kdc() throws Exception {
        Process started = started("krb5kdc", "-n");
        answers(started, port);
        return started;
    }

    void down() throws Exception {
        stopped(kdc);
    }

    void up() throws Exception {
        kdc = kdc();
    }

    /** It takes calls and answers none, until {@link #thawed}. */
    void frozen() throws Exception {
        signal("STOP");
    }

    void thawed() throws Exception {
        signal("CONT");
    }

    private void signal(String signal) throws Exception {
        if (new ProcessBuilder("sh", "-c", "kill -" + signal + " " + kdc.pid()).start().waitFor() != 0) {
            throw new IllegalStateException("kill -" + signal + " of krb5kdc");
        }
    }

    private String file(String name) {
        return dir.resolve(name).toString();
    }

    private void written() throws Exception {
        try (InputStream schema = new GZIPInputStream(Files.newInputStream(
                root.resolve("usr/share/doc/krb5-kdc-ldap/kerberos.schema.gz")))) {
            Files.copy(schema, dir.resolve("kerberos.schema"));
        }
        Files.createDirectory(dir.resolve("accounts"));
        Files.writeString(dir.resolve("slapd.conf"), String.format(Locale.ROOT, """
                include %1$s/etc/ldap/schema/core.schema
                include %1$s/etc/ldap/schema/cosine.schema
                include %2$s/kerberos.schema
                modulepath %1$s/usr/lib/ldap
                moduleload back_mdb
                database mdb
                maxsize 10485760
                suffix dc=lite
                rootdn %3$s
                rootpw secret
                directory %2$s/accounts
                """, root, dir, ADMINISTRATOR));
        Files.writeString(dir.resolve("top.ldif"), """
                dn: dc=lite
                objectClass: domain
                dc: lite
                """);
        Files.writeString(dir.resolve("list.ldif"), """
                dn: krbPrincipalName=HTTP/localhost@LITE.TEST,cn=LITE.TEST,cn=krb,dc=lite
                changetype: modify
                add: krbAllowedToDelegateTo
                krbAllowedToDelegateTo: postgres/localhost@LITE.TEST
                """);
    }

    private Process directory(int port) throws Exception {
        // a level of 0 keeps it this process's child
        Process started = started("slapd", "-d", "0", "-f", file("slapd.conf"), "-h", directoryAt);
        answers(started, port);
        return started;
    }

    private Process started(String program, String... arguments) throws Exception {
        List<String> command = new ArrayList<>(List.of(root.resolve("usr/sbin").resolve(program).toString()));
        command.addAll(List.of(arguments));
        ProcessBuilder b = new ProcessBuilder(command).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.appendTo(dir.resolve("log").toFile()));
        Path libraries = root.resolve("usr/lib/x86_64-linux-gnu");
        b.environment().put("LD_LIBRARY_PATH", libraries + ":" + libraries.resolve("krb5") + ":"
                + root.resolve("lib/x86_64-linux-gnu"));
        b.environment().put("KRB5_CONFIG", conf.toString());
        b.environment().put("KRB5_KDC_PROFILE", file("kdc.conf"));
        return b.start();
    }

    private void ran(String typed, String program, String... arguments) throws Exception {
        Process p = started(program, arguments);
        try (OutputStream in = p.getOutputStream()) {
            in.write(typed.getBytes(StandardCharsets.UTF_8));
        }
        if (!p.waitFor(30, TimeUnit.SECONDS) || p.exitValue() != 0) {
            p.destroyForcibly();
            throw new IllegalStateException(program + ": " + log());
        }
    }

    private void answers(Process server, int port) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
        while (true) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1000);
                return;
            } catch (java.io.IOException e) {
                if (!server.isAlive() || System.nanoTime() - end > 0) {
                    server.destroyForcibly();
                    throw new IllegalStateException("not started: " + log(), e);
                }
                Thread.sleep(20);
            }
        }
    }

    private static void stopped(Process p) throws Exception {
        p.destroy();
        if (!p.waitFor(10, TimeUnit.SECONDS)) {
            p.destroyForcibly().waitFor();
        }
    }

    String log() throws Exception {
        return Files.readString(dir.resolve("log"));
    }

    @Override
    public void close() throws Exception {
        stopped(kdc);
        stopped(directory);
    }
}
