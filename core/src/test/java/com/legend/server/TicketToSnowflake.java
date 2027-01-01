// Copyright 2026 Legend Contributors
// SPDX-License-Identifier: Apache-2.0

package com.legend.server;

import com.legend.json.Json;
import com.legend.testing.EmbeddedKerberos;
import com.legend.testing.Runfile;
import com.legend.testing.SnowflakeExchange;
import com.sun.net.httpserver.HttpServer;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * THE WAY FROM A PERSON'S KERBEROS TICKET TO SNOWFLAKE, as a company has it (docs/designs/2026-12-24-server-auth-delegation.md,
 * "Snowflake"), on this machine: a login server, the token service ({@link SnowflakeExchange}), lite's server, which plans,
 * and a page (engine-client's test/snowflake-exchange-page.ts) a person opens in Firefox. Snowflake is the test's to say.
 */
final class TicketToSnowflake implements AutoCloseable {

    final EmbeddedKerberos company;
    final SnowflakeExchange exchange;
    private final Path tmp;
    private final Served.Carried lite;
    private final HttpServer pages;

    TicketToSnowflake(Path tmp, SnowflakeExchange.TestUser user) throws Exception {
        this.tmp = tmp;
        company = new EmbeddedKerberos(tmp);
        lite = Served.on(LegendHttpServer.LITE, LegendHttpServer.NO_SOURCES, Transport.Listen.DEFAULT_STALL,
                Transport.Listen.DEFAULT_KEEP_ALIVE, new Transport.Limits(4, 4, 64L << 20, Duration.ofSeconds(1),
                        Duration.ofMinutes(1)));
        lite.server().start();
        byte[] script = Files.readAllBytes(Runfile.property("snowflake.page"));
        pages = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        pages.createContext("/", page -> {
            boolean itsScript = page.getRequestURI().getPath().equals("/page.js");
            page.getResponseHeaders().set("Content-Type", itsScript ? "text/javascript" : "text/html");
            byte[] body = itsScript ? script : "<script type=module src=/page.js></script>".getBytes(StandardCharsets.UTF_8);
            page.sendResponseHeaders(200, body.length);
            page.getResponseBody().write(body);
            page.close();
        });
        pages.start();
        exchange = new SnowflakeExchange(company.keytab(), user, page("localhost"));
    }

    /** The page's origin where {@code host} is this machine. */
    String page(String host) {
        return "http://" + host + ":" + pages.getAddress().getPort();
    }

    /** The browser of someone whose machine has {@code environment}: it sends their ticket to this company's own sites, and
     *  hands it on to none. */
    Firefox browser(Map<String, String> environment, int proxy) throws Exception {
        Map<String, Object> settings = new HashMap<>();
        settings.put("network.negotiate-auth.trusted-uris", "http://localhost");
        settings.put("network.negotiate-auth.allow-non-fqdn", true);
        settings.put("network.negotiate-auth.using-native-gsslib", false);
        settings.put("network.negotiate-auth.gsslib", company.library().toString());
        settings.put("network.proxy.type", proxy);
        settings.put("network.dns.localDomains", "elsewhere.test");
        return new Firefox(tmp, environment, settings);
    }

    /** What the page open in {@code theirs} is answered when it lands its file in {@code schema} of the Snowflake account
     *  {@code specification} names, as JSON; or {@code refused: } and why. {@code standIn}: where Snowflake is, for this page;
     *  null for that account. */
    String land(Firefox theirs, @com.legend.base.Nullable String standIn, String specification, String schema)
            throws Exception {
        Map<String, Object> at = new LinkedHashMap<>();
        at.put("lite", "http://localhost:" + lite.transport().port());
        at.put("exchange", exchange.address());
        if (standIn != null) {
            at.put("standIn", standIn);
        }
        return theirs.script("""
                const [at, specification, schema, done] = arguments;
                const ready = () => globalThis.land === undefined ? setTimeout(ready, 20)
                    : globalThis.land(JSON.parse(at), specification, schema).then(
                        answer => done(JSON.stringify(answer)), why => done('refused: ' + (why?.message ?? why)));
                ready();
                """, Json.toCompact(at), specification, schema);
    }

    @Override
    public void close() throws Exception {
        exchange.close();
        pages.stop(0);
        lite.server().stop();
        company.close();
    }
}
