// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import org.apache.kerby.kerberos.kerb.KrbException;
import org.apache.kerby.kerberos.kerb.identity.backend.MemoryIdentityBackend;
import org.apache.kerby.kerberos.kerb.request.KdcClientRequest;
import org.apache.kerby.kerberos.kerb.server.KdcConfigKey;
import org.apache.kerby.kerberos.kerb.server.SimpleKdcServer;
import org.apache.kerby.kerberos.kerb.type.KerberosTime;
import org.apache.kerby.kerberos.kerb.type.ad.AuthorizationData;
import org.apache.kerby.kerberos.kerb.type.base.KrbMessageType;
import org.apache.kerby.kerberos.kerb.type.ticket.EncTicketPart;
import org.apache.kerby.kerberos.kerb.type.ticket.TicketFlag;
import org.ietf.jgss.GSSContext;
import org.ietf.jgss.GSSManager;
import org.ietf.jgss.GSSName;
import org.ietf.jgss.Oid;

import javax.security.auth.Subject;
import javax.security.auth.callback.Callback;
import javax.security.auth.callback.PasswordCallback;
import javax.security.auth.login.AppConfigurationEntry;
import javax.security.auth.login.Configuration;
import javax.security.auth.login.LoginContext;

import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * A COMPANY'S SIGN-IN, FOR A TEST: a Kerberos server (Apache Kerby, in this process; or MIT's own, {@link MitLoginServer})
 * that knows alice, bob, carol, lite's server and a database, and what its people do at their own machines.
 */
public class EmbeddedKerberos implements AutoCloseable {

    private static final String REALM = "LITE.TEST";

    /** Whose tickets are ended as they are made. */
    private static final String LATE = "late";

    /** Kerby hands a ticket on without marking it so, and the JDK's client refuses the answer: marked here. */
    public static final class Backend extends MemoryIdentityBackend {
        @Override
        public AuthorizationData getIdentityAuthorizationData(KdcClientRequest request, EncTicketPart ticket)
                throws KrbException {
            if (request.getMsgType() == KrbMessageType.TGS_REQ) {
                if (request.getServerEntry().getPrincipalName().startsWith("krbtgt/")
                        || request.getTgt().getEncPart().getFlags().isFlagSet(TicketFlag.FORWARDED)) {
                    ticket.getFlags().setFlag(TicketFlag.FORWARDED);
                }
                if (ticket.getCname().getName().startsWith(LATE)
                        && request.getServerEntry().getPrincipalName().startsWith("HTTP/")) {
                    ticket.setEndTime(new KerberosTime(System.currentTimeMillis()
                            - TimeUnit.HOURS.toMillis(1)));
                }
            }
            return super.getIdentityAuthorizationData(request, ticket);
        }
    }

    /** A service of the company's that is not lite's: its database. */
    public static final String ANOTHER_SERVICE = "postgres";

    final Path dir;
    /** Its Kerberos settings, as a file. */
    final Path conf;
    private final AutoCloseable loginServer;

    public EmbeddedKerberos(Path tmp) throws Exception {
        this(tmp, false);
    }

    /** {@code restricted}: its login server is MIT's and lets lite's account act for people towards the services it lists
     *  ({@link MitLoginServer}), which Kerby cannot. */
    EmbeddedKerberos(Path tmp, boolean restricted) throws Exception {
        dir = Files.createTempDirectory(tmp, "realm");
        int kdcPort = freePort();
        // a host is the name as it is written: MIT's library otherwise adds this machine's own DNS domain to `localhost`
        conf = Files.writeString(dir.resolve("krb5.conf"), """
                [libdefaults]
                 default_realm = LITE.TEST
                 forwardable = true
                 udp_preference_limit = 1
                 dns_lookup_kdc = false
                 dns_lookup_realm = false
                 rdns = false
                 dns_canonicalize_hostname = false
                 qualify_shortname = ""
                [realms]
                 LITE.TEST = {
                  kdc = localhost:KDC
                 }
                [domain_realm]
                 localhost = LITE.TEST
                """.replace("KDC", String.valueOf(kdcPort)));
        loginServer = restricted ? new MitLoginServer(dir, conf, kdcPort, freePort(), dir) : kerby(kdcPort);
        // once it has started: Kerby names a file of its own there
        System.setProperty("java.security.krb5.conf", conf.toString());
    }

    private AutoCloseable kerby(int kdcPort) throws Exception {
        SimpleKdcServer kdc = new SimpleKdcServer();
        kdc.setWorkDir(Files.createDirectory(dir.resolve("kdc")).toFile());
        kdc.setKdcHost("localhost");
        kdc.setKdcRealm(REALM);
        kdc.setAllowUdp(false);
        kdc.setAllowTcp(true);
        kdc.setKdcTcpPort(kdcPort);
        kdc.getBackendConfig().setString("kdc_identity_backend", Backend.class.getName());
        // Kerby asks for a proof of the password without naming the kind MIT's kinit gives, and kinit then gives none: it is
        // not asked for, and only who knows the password can open the ticket
        kdc.getKdcConfig().setBoolean(KdcConfigKey.PREAUTH_REQUIRED, false);
        kdc.init();
        kdc.start();
        for (String person : List.of("alice", "bob", "carol", LATE)) {
            kdc.createPrincipal(person, password(person));
        }
        kdc.createPrincipals("HTTP/localhost", "postgres/localhost");
        kdc.exportPrincipal("HTTP/localhost", dir.resolve("lite.keytab").toFile());
        kdc.exportPrincipal("postgres/localhost", dir.resolve("postgres.keytab").toFile());
        return kdc::stop;
    }

    /** {@code work} while MIT's login server ({@link EmbeddedKerberosPostgres#restricted}) is down. */
    public void withNoLoginServer(java.util.concurrent.Callable<?> work) throws Exception {
        MitLoginServer mit = (MitLoginServer) loginServer;
        mit.down();
        try {
            work.call();
        } finally {
            mit.up();
        }
    }

    /** {@code work} while MIT's login server takes calls and answers none. */
    public void withFrozenLoginServer(java.util.concurrent.Callable<?> work) throws Exception {
        MitLoginServer mit = (MitLoginServer) loginServer;
        mit.frozen();
        try {
            work.call();
        } finally {
            mit.thawed();
        }
    }

    /** The file of the server's own key. */
    public String keytab() {
        return dir.resolve("lite.keytab").toString();
    }

    private static String password(String person) {
        return person + "-password";
    }

    static int freePort() throws Exception {
        try (ServerSocket s = new ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
            return s.getLocalPort();
        }
    }

    /** {@code person} signed in to the company, once a day. */
    public static Subject signIn(String person) throws Exception {
        return signIn(person, Map.of("principal", person + "@" + REALM, "refreshKrb5Config", "true"));
    }

    /** {@code person} signed in by kinit with a ticket that is not forwardable, which it gives where nothing asks for one
     *  that is. */
    public Subject signInNotForwardable(String person) throws Exception {
        String tickets = kinit(person, "-F").get("KRB5CCNAME").substring("FILE:".length());
        return signIn(person, Map.of("principal", person + "@" + REALM, "useTicketCache", "true", "ticketCache", tickets,
                "doNotPrompt", "true"));
    }

    private static Subject signIn(String person, Map<String, String> how) throws Exception {
        Configuration kerberos = new Configuration() {
            @Override
            public AppConfigurationEntry[] getAppConfigurationEntry(String name) {
                return new AppConfigurationEntry[] {new AppConfigurationEntry(
                        "com.sun.security.auth.module.Krb5LoginModule",
                        AppConfigurationEntry.LoginModuleControlFlag.REQUIRED,
                        how)};
            }
        };
        LoginContext login = new LoginContext("person", new Subject(), asked -> {
            for (Callback c : asked) {
                if (c instanceof PasswordCallback p) {
                    p.setPassword(password(person).toCharArray());
                }
            }
        }, kerberos);
        login.login();
        return login.getSubject();
    }

    /** The header {@code person}'s request carries for {@code service} on this machine, their ticket handed on or not. */
    public static String ticket(Subject person, String service, boolean handedOn) {
        return Subject.callAs(person, () -> {
            GSSManager kerberos = GSSManager.getInstance();
            GSSContext context = kerberos.createContext(kerberos.createName(service + "@localhost",
                    GSSName.NT_HOSTBASED_SERVICE), new Oid("1.3.6.1.5.5.2"), null, GSSContext.DEFAULT_LIFETIME);
            context.requestMutualAuth(true);
            context.requestCredDeleg(handedOn);
            try {
                return "Negotiate " + Base64.getEncoder().encodeToString(context.initSecContext(new byte[0], 0, 0));
            } finally {
                context.dispose();
            }
        });
    }

    /** {@code person} signed in as they are at their own machine, by {@code kinit}: the environment any program of theirs
     *  then runs in. */
    public Map<String, String> atTheirMachine(String person) throws Exception {
        return kinit(person, "-f");
    }

    private Map<String, String> kinit(String person, String forwardable) throws Exception {
        Path tickets = dir.resolve(person + forwardable + ".tickets");
        Map<String, String> theirs = Map.of("KRB5_CONFIG", dir.resolve("krb5.conf").toString(), "KRB5CCNAME",
                "FILE:" + tickets, "LD_LIBRARY_PATH", libraries().toString());
        Path log = dir.resolve("kinit.log");
        ProcessBuilder b = new ProcessBuilder(Runfile.property("kerberos.postgres.root").toRealPath().getParent()
                .resolve("bin/kinit").toString(), forwardable, person + "@" + REALM).redirectErrorStream(true)
                .redirectOutput(log.toFile());
        b.environment().putAll(theirs);
        Process kinit = b.start();
        try (java.io.OutputStream typed = kinit.getOutputStream()) {
            typed.write((password(person) + "\n").getBytes(StandardCharsets.UTF_8));
        }
        if (!kinit.waitFor(30, TimeUnit.SECONDS) || kinit.exitValue() != 0) {
            kinit.destroyForcibly();
            throw new IllegalStateException("kinit: " + Files.readString(log));
        }
        return theirs;
    }

    /** The one Kerberos library on a person's machine: a folder of the pinned one's files, which their programs search
     *  first. A program may load Kerberos by other libraries of this machine's too (a browser's desktop ones do), and two
     *  of it do not go together: the browser then sends no ticket and says nothing. */
    private Path libraries() throws Exception {
        Path one = dir.resolve("kerberos");
        if (!Files.isDirectory(one)) {
            Files.createDirectory(one);
            Path pinned = Runfile.property("kerberos.postgres.root").toRealPath().getParent().resolve("lib");
            for (String library : List.of("libgssapi_krb5.so.2", "libkrb5.so.3", "libk5crypto.so.3", "libkrb5support.so.0",
                    "libcom_err.so.3", "libkeyutils.so.1", "libcrypto.so.3")) {
                Files.createSymbolicLink(one.resolve(library), pinned.resolve(library).toRealPath());
            }
        }
        return one;
    }

    /** The library a browser of theirs signs in by. */
    public Path library() throws Exception {
        return libraries().resolve("libgssapi_krb5.so.2");
    }

    @Override
    public void close() throws Exception {
        loginServer.close();
    }
}
