// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.base.Nullable;
import com.legend.caller.Caller;
import org.ietf.jgss.GSSContext;
import org.ietf.jgss.GSSCredential;
import org.ietf.jgss.GSSException;
import org.ietf.jgss.GSSManager;
import org.ietf.jgss.Oid;

import javax.security.auth.Subject;
import javax.security.auth.kerberos.KerberosTicket;
import javax.security.auth.kerberos.KeyTab;
import javax.security.auth.login.AppConfigurationEntry;
import javax.security.auth.login.Configuration;
import javax.security.auth.login.LoginContext;
import javax.security.auth.login.LoginException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * THE SERVER'S OWN KERBEROS KEY ({@code --kerberos-keytab}), which checks the ticket a request carries
 * ({@code Authorization: Negotiate}, SPNEGO). Alone it does nothing else: the server signs in nowhere with it. With the name of
 * the account it is of ({@code --kerberos-principal}) the server also signs in to the company's login server, which then
 * lets it act for a person who handed nothing on, towards the services it lists for that account (constrained delegation).
 */
final class KerberosKey implements AutoCloseable {

    private static final String SCHEME = "Negotiate ";

    private final Subject server = new Subject();
    private final @Nullable Account account;

    private KerberosKey(Path keytab, @Nullable Account account) {
        server.getPrivateCredentials().add(KeyTab.getUnboundInstance(keytab.toFile()));
        this.account = account;
    }

    /** The key {@code keytab} holds, a file that must be there; none for null. {@code principal}: the account it signs in
     *  as, which must work now; it signs in as none for null. */
    static @Nullable KerberosKey in(@Nullable String keytab, @Nullable String principal) {
        if (keytab == null) {
            if (principal != null) {
                throw new IllegalArgumentException("--kerberos-principal " + principal + " needs the key it signs in with:"
                        + " --kerberos-keytab FILE");
            }
            return null;
        }
        Path file = Path.of(keytab).toAbsolutePath();
        if (!Files.isRegularFile(file) || !Files.isReadable(file)) {
            throw new IllegalArgumentException("--kerberos-keytab " + keytab + ": no such file, or not one this server"
                    + " may read");
        }
        try {
            return new KerberosKey(file, principal == null ? null : new Account(file, principal));
        } catch (LoginException e) {
            throw new IllegalArgumentException("--kerberos-principal " + principal + ": the login server did not sign it in"
                    + " with the key of " + keytab + " (" + e.getMessage() + ")", e);
        }
    }

    /** Who sent {@code authorization}, a request's header: null where it carries no ticket; unproven where the ticket is
     *  forged, ended, sent twice, for another service or not handed on, which only a run that opens a database as them
     *  is refused for. {@code proof} is given the server's half, which a client that
     *  asks who it reached checks. */
    @Nullable Caller caller(@Nullable String authorization, Consumer<String> proof) {
        if (authorization == null || !authorization.regionMatches(true, 0, SCHEME, 0, SCHEME.length())) {
            return null;
        }
        Account.SignedIn own = account == null ? null : account.has.get();
        String signedOut = own == null ? null : own.signedOut();
        Subject as = own == null || signedOut != null ? server : own.subject();
        try {
            byte[] ticket = Base64.getDecoder().decode(authorization.substring(SCHEME.length()).strip());
            return Subject.callAs(as, () -> accepted(ticket, proof, signedOut));
        } catch (IllegalArgumentException | CompletionException e) {
            Throwable said = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
            return Caller.unproven("", "this request's Kerberos ticket is not one this server takes: it is forged, ended, was"
                    + " sent before or is for another service, or this server's key or clock is not right for it ("
                    + said.getMessage() + ")");
        }
    }

    /** {@code signedOut}: why this server's account is not signed in, where it has one that is not. */
    private static Caller accepted(byte[] ticket, Consumer<String> proof, @Nullable String signedOut) throws GSSException {
        GSSManager kerberos = GSSManager.getInstance();
        GSSCredential key = kerberos.createCredential(null, GSSCredential.INDEFINITE_LIFETIME,
                new Oid("1.3.6.1.5.5.2"), GSSCredential.ACCEPT_ONLY);
        GSSContext context = kerberos.createContext(key);
        try {
            byte[] answer = context.acceptSecContext(ticket, 0, ticket.length);
            if (!context.isEstablished()) {
                throw new GSSException(GSSException.DEFECTIVE_TOKEN);
            }
            if (answer != null) {
                proof.accept(SCHEME + Base64.getEncoder().encodeToString(answer));
            }
            String principal = context.getSrcName().toString();
            if (context.getCredDelegState()) {
                return Caller.of(principal, context.getDelegCred());
            }
            if (signedOut != null) {
                return Caller.failed(principal, "this server's own account is not signed in to the company's login server, to"
                        + " ask for a ticket in the name of " + principal + ": " + signedOut);
            }
            return Caller.unproven(principal, "the ticket of " + principal + " was not handed on: ask for a forwardable one"
                    + " (kinit -f), let the client hand it on (curl --delegation always, or a browser's list of sites it"
                    + " delegates to), and have the login server trust this server's account to use it");
        } finally {
            context.dispose();
        }
    }

    /** The account is kept signed in from now on. */
    void start() {
        if (account != null) {
            account.keeper.start();
        }
    }

    /** The account is kept signed in no longer. */
    @Override
    public void close() {
        if (account != null) {
            account.keeper.interrupt();
        }
    }

    /** THE SERVER'S OWN ACCOUNT, kept signed in to the company's login server by a thread of its own, so that no request
     *  waits on that server for it: signed in again when half its ticket's life is over, and where that fails tried again
     *  within a minute. */
    private static final class Account {

        private static final long MINUTE = 60_000;

        /** Signed in until {@code ends}, in epoch milliseconds, with a ticket that lived {@code life}; {@code failed}: why it
         *  was not signed in again since. */
        private record SignedIn(Subject subject, long ends, long life, @Nullable String failed) {

            /** Why the account is not signed in, or null where it is. */
            @Nullable String signedOut() {
                return System.currentTimeMillis() < ends ? null : failed == null ? "its ticket has ended" : failed;
            }
        }

        private final Path keytab;
        private final String principal;
        private final AtomicReference<SignedIn> has = new AtomicReference<>();
        private final Thread keeper;

        Account(Path keytab, String principal) throws LoginException {
            this.keytab = keytab;
            this.principal = principal;
            SignedIn first = signIn();
            has.set(first);
            keeper = new Thread(() -> keep(first), "legend-kerberos-account");
            keeper.setDaemon(true);
        }

        private void keep(SignedIn first) {
            SignedIn last = first;
            long due = System.currentTimeMillis() + last.life() / 2;
            try {
                while (true) {
                    long wait = due - System.currentTimeMillis();
                    if (wait > 0) {
                        // a minute at most: a machine that slept wakes to a clock that did not
                        Thread.sleep(Math.min(wait, MINUTE));
                        continue;
                    }
                    long next;
                    try {
                        last = signIn();
                        next = last.life() / 2;
                    } catch (LoginException e) {
                        last = new SignedIn(last.subject(), last.ends(), last.life(), String.valueOf(e.getMessage()));
                        next = Math.min(MINUTE, last.life() / 2);
                        System.getLogger(Transport.REQUESTS).log(System.Logger.Level.ERROR, "--kerberos-principal "
                                + principal + " is not signed in again: " + e.getMessage());
                    }
                    has.set(last);
                    due = System.currentTimeMillis() + Math.max(next, 1000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private SignedIn signIn() throws LoginException {
            LoginContext login = new LoginContext("lite", new Subject(), null, new Configuration() {
                @Override
                public AppConfigurationEntry[] getAppConfigurationEntry(String name) {
                    return new AppConfigurationEntry[] {new AppConfigurationEntry(
                            "com.sun.security.auth.module.Krb5LoginModule",
                            AppConfigurationEntry.LoginModuleControlFlag.REQUIRED, Map.of("useKeyTab", "true", "keyTab",
                                    keytab.toString(), "principal", principal, "storeKey", "true", "isInitiator", "true",
                                    "doNotPrompt", "true"))};
                }
            });
            login.login();
            Subject subject = login.getSubject();
            long now = System.currentTimeMillis();
            long ends = subject.getPrivateCredentials(KerberosTicket.class).stream()
                    .mapToLong(t -> t.getEndTime().getTime()).min().orElse(now);
            return new SignedIn(subject, ends, ends - now, null);
        }
    }
}
