// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.caller;

import com.legend.base.Nullable;
import org.ietf.jgss.GSSContext;
import org.ietf.jgss.GSSCredential;
import org.ietf.jgss.GSSException;
import org.ietf.jgss.GSSManager;
import org.ietf.jgss.GSSName;
import org.ietf.jgss.Oid;

import javax.security.auth.Subject;
import java.io.IOException;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;

/**
 * WHO A RUN IS FOR: a person's Kerberos name, and the ticket they handed on or the right to ask for one in their name, with
 * which exec opens the sessions of a connection that says {@code auth: DelegatedKerberos}; and their token for a database
 * that takes one, with which it opens those of a connection to it. A value its door makes for one request and closes after
 * it: the ticket is then gone. Its text names none of them.
 */
public final class Caller implements AutoCloseable {

    /** How Java writes the login server's answer that it will not give this account a ticket for this person at this
     *  service: Kerberos's KDC_ERR_BADOPTION, by its number. */
    private static final String MAY_NOT = "(13)";

    private final String principal;
    private final @Nullable GSSCredential ticket;
    private final @Nullable String unproven;
    private final @Nullable String failed;
    private final @Nullable DatabaseToken token;
    /** What the work done as them runs with: a ticket got for them once serves this caller again. */
    private final Subject subject = new Subject();

    private Caller(String principal, @Nullable GSSCredential ticket, @Nullable String unproven, @Nullable String failed,
            @Nullable DatabaseToken token) {
        this.principal = principal;
        this.ticket = ticket;
        this.unproven = unproven;
        this.failed = failed;
        this.token = token;
        if (ticket != null) {
            subject.getPrivateCredentials().add(ticket);
        }
    }

    /** {@code principal}, as Kerberos names them ({@code alice@EXAMPLE.COM}), and {@code ticket}, by which the login server
     *  is asked for one to each service in their name: the one they handed on, or this server's right to act for them. */
    public static Caller of(String principal, GSSCredential ticket) {
        return new Caller(principal, ticket, null, null, null);
    }

    /** Someone who sent a ticket no session can be opened with, and {@code why}: a run that opens none as them goes on.
     *  {@code principal} empty where the ticket does not say who they are. */
    public static Caller unproven(String principal, String why) {
        return new Caller(principal, null, why, null, null);
    }

    /** {@code principal}, who sent what they should, where this server cannot act for them, and {@code why}: a run that opens
     *  no session as them goes on, and one that does fails, no fault of theirs. */
    public static Caller failed(String principal, String why) {
        return new Caller(principal, null, null, why, null);
    }

    /** This caller with {@code token} too: in this one's place, and closed for it. */
    public Caller with(DatabaseToken token) {
        return new Caller(principal, ticket, unproven, failed, token);
    }

    /** Their token for {@code database}, or null where they sent none. */
    public @Nullable DatabaseToken token(String database) {
        return token != null && token.database().equals(database) ? token : null;
    }

    /** Whose the files are that this caller sends for a load, told from anybody else's: their name, or where no ticket says
     *  it, whoever holds this token, by a digest it cannot be read from. Null where neither is there. */
    public @Nullable String sender() {
        if (known()) {
            return principal;
        }
        return token == null ? null : token.database() + " token " + java.util.HexFormat.of().formatHex(sha256(token.token()));
    }

    private static byte[] sha256(String text) {
        try {
            return java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("every Java has SHA-256", e);
        }
    }

    /** Whether their ticket says who they are. */
    public boolean known() {
        return !principal.isEmpty();
    }

    /** Who they are, as Kerberos names them: what is kept for them is told by it from what is kept for anybody else. */
    public String principal() {
        return principal;
    }

    /** Why no session can be opened as them, or null where one can. */
    public @Nullable String unproven() {
        return unproven;
    }

    /** Why the login server lets nobody open a session as them at {@code service} ({@code postgres/db.example.com}), in its
     *  words and with what to look at; null where it gives the ticket.
     *  @throws IOException where there is none for a reason that is not theirs, in its words: the login server is down,
     *      or knows no such service */
    public @Nullable String refusedAt(String service) throws IOException {
        if (failed != null) {
            throw new IOException(failed);
        }
        try {
            return with(() -> {
                GSSManager kerberos = GSSManager.getInstance();
                GSSContext context = kerberos.createContext(kerberos.createName(service.replaceFirst("/", "@"),
                        GSSName.NT_HOSTBASED_SERVICE), new Oid("1.2.840.113554.1.2.2"), ticket, GSSContext.DEFAULT_LIFETIME);
                try {
                    context.initSecContext(new byte[0], 0, 0);
                    return null;
                } finally {
                    context.dispose();
                }
            });
        } catch (CompletionException e) {
            if (!(e.getCause() instanceof GSSException)) {
                throw e;
            }
            String words = String.valueOf(e.getCause().getMessage());
            String said = "the company's login server gave this server no ticket to " + service + " in the name of "
                    + principal + ": " + words;
            if (!words.contains(MAY_NOT)) {
                throw new IOException(said, e.getCause());
            }
            return said + ". Either " + service + " is not on the list of services this server's account may act for people"
                    + " towards, which an administrator sets, or the ticket of " + principal + " is not forwardable: ask for"
                    + " one that is (kinit -f), which a person marked as never to be acted for does not get";
        }
    }

    /** The database user they ask to be: their name without its realm. The database holds it against the ticket. */
    public String user() {
        int realm = principal.lastIndexOf('@');
        return realm < 0 ? principal : principal.substring(0, realm);
    }

    /** {@code work} done on this thread with their ticket, and no other: never the process's own. A
     *  thread {@code work} starts has none. Its failure is the {@link CompletionException}'s cause. */
    public <T> T with(Callable<T> work) {
        java.util.Objects.requireNonNull(ticket, "no ticket to act by");
        return Subject.callAs(subject, work);
    }

    @Override
    public void close() {
        if (ticket != null) {
            try {
                ticket.dispose();
            } catch (GSSException e) {
                // the ticket is this object's alone, and goes with it
            }
        }
    }

    @Override
    public String toString() {
        return "Caller";
    }
}
