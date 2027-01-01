// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.testing;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.ietf.jgss.GSSContext;
import org.ietf.jgss.GSSCredential;
import org.ietf.jgss.GSSException;
import org.ietf.jgss.GSSManager;
import org.ietf.jgss.Oid;

import javax.security.auth.Subject;
import javax.security.auth.kerberos.KeyTab;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.Signature;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A COMPANY'S TOKEN SERVICE, FOR A TEST ALONE (docs/designs/2026-12-24-server-auth-delegation.md, "Snowflake"): it takes the
 * Kerberos ticket a person's browser sends and gives the page a short token for Snowflake, which it signs with a key only
 * it holds. The tokens are all for the ONE user our Snowflake account has, whoever asks: it shows the way in, never two
 * people seeing different rows. It hands nothing on, keeps no ticket, and answers one page.
 */
public final class SnowflakeExchange implements AutoCloseable {

    /** How long a token lasts. */
    public static final int SECONDS = 600;

    /** The user every token is for, as Snowflake names them, and the key it knows them by. */
    public record TestUser(String account, String user, RSAPrivateCrtKey key) {

        public PublicKey known() throws GeneralSecurityException {
            return KeyFactory.getInstance("RSA").generatePublic(
                    new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent()));
        }

        /** {@code ACCOUNT.USER}, in capitals. */
        public String name() {
            return (account + "." + user).toUpperCase(Locale.ROOT);
        }
    }

    private final Subject service = new Subject();
    private final TestUser user;
    private final String page;
    private final HttpServer server;
    private final List<String> given = new CopyOnWriteArrayList<>();

    /** Started on this machine alone: {@code keytab}, its own Kerberos key; {@code page}, the one origin it answers. */
    public SnowflakeExchange(String keytab, TestUser user, String page) throws IOException {
        service.getPrivateCredentials().add(KeyTab.getUnboundInstance(new File(keytab)));
        this.user = user;
        this.page = page;
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/token", this::token);
        server.start();
    }

    public String address() {
        return "http://localhost:" + server.getAddress().getPort() + "/token";
    }

    /** Who has been given a token, by their ticket. */
    public List<String> given() {
        return List.copyOf(given);
    }

    private void token(HttpExchange asked) throws IOException {
        // the browser sends a person's ticket by itself, whichever page asks: another's is turned away unread
        if (!page.equals(asked.getRequestHeaders().getFirst("Origin")) || !"POST".equals(asked.getRequestMethod())) {
            answer(asked, 403, "this service answers one page");
            return;
        }
        asked.getResponseHeaders().set("Access-Control-Allow-Origin", page);
        asked.getResponseHeaders().set("Access-Control-Allow-Credentials", "true");
        String ticket = asked.getRequestHeaders().getFirst("Authorization");
        if (ticket == null || !ticket.startsWith("Negotiate ")) {
            asked.getResponseHeaders().set("WWW-Authenticate", "Negotiate");
            answer(asked, 401, "send a Kerberos ticket");
            return;
        }
        String person;
        try {
            person = person(Base64.getDecoder().decode(ticket.substring("Negotiate ".length()).strip()));
        } catch (IllegalArgumentException | CompletionException e) {
            answer(asked, 401, "this ticket is not one this service takes");
            return;
        }
        String token;
        try {
            token = signed();
        } catch (GeneralSecurityException e) {
            throw new IOException(e);
        }
        given.add(person);
        asked.getResponseHeaders().set("Content-Type", "application/json");
        asked.getResponseHeaders().set("Cache-Control", "no-store");
        answer(asked, 200, "{\"token\":\"" + token + "\",\"kind\":\"KEYPAIR_JWT\"}");
    }

    private String person(byte[] ticket) {
        return Subject.callAs(service, () -> {
            GSSManager kerberos = GSSManager.getInstance();
            GSSContext context = kerberos.createContext(kerberos.createCredential(null, GSSCredential.INDEFINITE_LIFETIME,
                    new Oid("1.3.6.1.5.5.2"), GSSCredential.ACCEPT_ONLY));
            try {
                context.acceptSecContext(ticket, 0, ticket.length);
                if (!context.isEstablished()) {
                    throw new GSSException(GSSException.DEFECTIVE_TOKEN);
                }
                return context.getSrcName().toString();
            } finally {
                context.dispose();
            }
        });
    }

    /** What Snowflake takes from who holds the user's key: the user, the key's print, and until when, signed. */
    private String signed() throws GeneralSecurityException {
        String print = Base64.getEncoder().encodeToString(
                MessageDigest.getInstance("SHA-256").digest(user.known().getEncoded()));
        long now = Instant.now().getEpochSecond();
        String said = part("{\"alg\":\"RS256\",\"typ\":\"JWT\"}") + "." + part("{\"iss\":\"" + user.name() + ".SHA256:"
                + print + "\",\"sub\":\"" + user.name() + "\",\"iat\":" + now + ",\"exp\":" + (now + SECONDS) + "}");
        Signature signature = Signature.getInstance("SHA256withRSA");
        signature.initSign(user.key());
        signature.update(said.getBytes(StandardCharsets.UTF_8));
        return said + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(signature.sign());
    }

    private static String part(String json) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static void answer(HttpExchange asked, int status, String body) throws IOException {
        try (asked) {
            asked.getRequestBody().readAllBytes();
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            asked.sendResponseHeaders(status, bytes.length);
            asked.getResponseBody().write(bytes);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
